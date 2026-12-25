package com.receiptdesigner.storage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.media.ExifInterface
import android.net.Uri
import com.receiptdesigner.model.Content
import com.receiptdesigner.model.InvalidTemplateException
import com.receiptdesigner.model.Limits
import com.receiptdesigner.model.Template
import com.receiptdesigner.model.newId
import com.receiptdesigner.model.templateFromJson
import com.receiptdesigner.model.toJson
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer
import java.util.Base64
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val MAX_PICTURE_BYTES = 50 * 1024 * 1024
private const val MAX_PICTURE_PIXELS = 200_000_000L
private const val MAX_STORED_SIDE = 576

/** Throws [IOException] with a message for the user if the file was not written completely. */
suspend fun exportTemplate(context: Context, uri: Uri, template: Template) = withContext(Dispatchers.IO) {
    val bytes = template.toJson().encodeToByteArray()
    if (bytes.size > Limits.MAX_IMPORT_BYTES) throw IOException("This template is too large to export. Remove an image.")
    try {
        val stream = context.contentResolver.openOutputStream(uri, "wt") ?: throw FileNotFoundException()
        stream.use { it.write(bytes) }
    } catch (e: IOException) {
        throw IOException("The template could not be saved to this file.", e)
    } catch (e: RuntimeException) { // SecurityException and whatever else the file's provider throws
        throw IOException("The template could not be saved to this file.", e)
    }
}

/** Reads a template under a new id. Throws only [InvalidTemplateException]. */
suspend fun importTemplate(context: Context, uri: Uri): Template = withContext(Dispatchers.IO) {
    try {
        val bytes = ByteArrayOutputStream()
        if (!copyLimited(context, uri, bytes, Limits.MAX_IMPORT_BYTES)) {
            throw InvalidTemplateException("This file is too large to be a receipt template.")
        }
        // Unlike String(bytes), a decoder reports invalid UTF-8.
        val text = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes.toByteArray())).toString()
        val template = templateFromJson(text)
        if ((template.fields.flatMap { listOf(it.key, it.label, it.default) } + template.name)
                .any { it.length > Limits.MAX_TEXT }
        ) {
            throw InvalidTemplateException("A name in this template is too long.")
        }
        for (row in template.rows) for (cell in row.cells) (cell.content as? Content.Image)?.let(::checkImage)
        template.copy(id = newId(), name = template.name.trim().ifEmpty { "Imported template" })
    } catch (e: InvalidTemplateException) {
        throw e
    } catch (e: CharacterCodingException) {
        throw InvalidTemplateException("This is not a valid receipt template file.", e)
    } catch (e: IOException) {
        throw InvalidTemplateException("This file could not be read.", e)
    } catch (e: RuntimeException) { // SecurityException and whatever else the file's provider throws
        throw InvalidTemplateException("This file could not be read.", e)
    } catch (e: OutOfMemoryError) { // 8 MB of tiny JSON values takes far more once parsed
        throw InvalidTemplateException("This file is too large to be a receipt template.", e)
    }
}

private fun checkImage(image: Content.Image) {
    val png = try { Base64.getDecoder().decode(image.png) } catch (_: IllegalArgumentException) { ByteArray(0) }
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(png, 0, png.size, bounds)
    if (bounds.outMimeType != "image/png" || bounds.outWidth <= 0 || bounds.outHeight <= 0) {
        throw InvalidTemplateException("An image in this template is damaged.")
    }
    if (max(bounds.outWidth, bounds.outHeight) > Limits.MAX_PIXEL_SIDE) {
        throw InvalidTemplateException("An image in this template is too large.")
    }
}

/**
 * Turns a chosen picture into a small upright grey PNG. Throws [IOException] with a message for
 * the user if it is unreadable or too large.
 */
suspend fun importImage(context: Context, uri: Uri): Content.Image = withContext(Dispatchers.IO) {
    val file = File.createTempFile("picture", null, context.cacheDir)
    try {
        val complete = try {
            file.outputStream().use { copyLimited(context, uri, it, MAX_PICTURE_BYTES) }
        } catch (e: RuntimeException) { // SecurityException and whatever else the file's provider throws
            throw IOException(e)
        }
        if (!complete) throw PictureTooLarge()
        Content.Image(Base64.getEncoder().encodeToString(shrinkPicture(file)))
    } catch (e: PictureTooLarge) {
        throw e
    } catch (e: IOException) {
        throw IOException("This picture could not be read.", e)
    } catch (e: OutOfMemoryError) {
        throw PictureTooLarge()
    } finally {
        file.delete()
    }
}

private class PictureTooLarge : IOException("This picture is too large.")

private fun shrinkPicture(file: File): ByteArray {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, options)
    if (options.outWidth <= 0 || options.outHeight <= 0) throw IOException()
    if (options.outWidth.toLong() * options.outHeight > MAX_PICTURE_PIXELS) throw PictureTooLarge()
    options.inJustDecodeBounds = false
    options.inSampleSize = sampleSize(options.outWidth, options.outHeight)
    val picture = BitmapFactory.decodeFile(file.path, options) ?: throw IOException()

    val matrix = uprightMatrix(file)
    val upright = RectF(0f, 0f, picture.width.toFloat(), picture.height.toFloat()).also { matrix.mapRect(it) }
    val scale = min(1f, MAX_STORED_SIDE / max(upright.width(), upright.height()))
    val width = max(1, (upright.width() * scale).roundToInt())
    val height = max(1, (upright.height() * scale).roundToInt())
    matrix.postTranslate(-upright.left, -upright.top)
    matrix.postScale(width / upright.width(), height / upright.height())

    val result = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val grey = Paint(Paint.FILTER_BITMAP_FLAG).apply {
        colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })
    }
    Canvas(result).apply { drawColor(Color.WHITE) }.drawBitmap(picture, matrix, grey)
    // At most 576 x 576 dots, so even pure noise stays below Limits.MAX_IMAGE_CHARS.
    return ByteArrayOutputStream().also { result.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
}

/** The largest power of two that still leaves enough dots for a [MAX_STORED_SIDE] result. */
internal fun sampleSize(width: Int, height: Int): Int =
    Integer.highestOneBit(max(1, max(width, height) / MAX_STORED_SIDE))

private fun uprightMatrix(file: File) = Matrix().apply {
    val orientation = try {
        ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    } catch (_: IOException) { // a format without EXIF
        ExifInterface.ORIENTATION_NORMAL
    }
    when (orientation) {
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> setScale(-1f, 1f)
        ExifInterface.ORIENTATION_ROTATE_180 -> setRotate(180f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> setScale(1f, -1f)
        ExifInterface.ORIENTATION_TRANSPOSE -> { setRotate(90f); postScale(-1f, 1f) }
        ExifInterface.ORIENTATION_ROTATE_90 -> setRotate(90f)
        ExifInterface.ORIENTATION_TRANSVERSE -> { setRotate(-90f); postScale(-1f, 1f) }
        ExifInterface.ORIENTATION_ROTATE_270 -> setRotate(-90f)
    }
}

/** False if the file holds more than [limit] bytes; the size a provider reports is not trusted. */
private fun copyLimited(context: Context, uri: Uri, to: OutputStream, limit: Int): Boolean {
    val stream = context.contentResolver.openInputStream(uri) ?: throw FileNotFoundException()
    stream.use {
        val buffer = ByteArray(64 * 1024)
        var total = 0
        while (true) {
            val count = it.read(buffer)
            if (count < 0) return true
            total += count
            if (total > limit) return false
            to.write(buffer, 0, count)
        }
    }
}
