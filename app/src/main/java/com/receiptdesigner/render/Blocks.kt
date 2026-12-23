package com.receiptdesigner.render

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import com.google.zxing.EncodeHintType
import com.google.zxing.WriterException
import com.google.zxing.oned.Code128Writer
import com.google.zxing.oned.Code39Writer
import com.google.zxing.oned.EAN13Writer
import com.google.zxing.oned.EAN8Writer
import com.google.zxing.oned.ITFWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.zxing.qrcode.encoder.Encoder
import com.receiptdesigner.model.BarcodeFormat
import com.receiptdesigner.model.Content
import java.nio.ByteBuffer
import java.util.Base64
import java.util.zip.CRC32
import kotlin.math.max
import kotlin.math.min

private const val QR_QUIET_MODULES = 4
private const val QR_MIN_MODULE = 3
/** 1 mm; bigger wastes paper without scanning better. */
private const val QR_MAX_MODULE = 8
private const val BAR_QUIET_MODULES = 10
private const val BAR_MIN_MODULE = 2
private const val BAR_MAX_MODULE = 4
private const val MAX_IMAGE_PIXELS = 16_000_000L

/** The finished dots of one cell's content, and what went wrong making them. */
internal class Block(val bits: MonoBitmap, val warnings: List<Pair<WarningKind, String>> = emptyList()) {
    companion object {
        val EMPTY = Block(MonoBitmap(0, 0))
        fun failed(kind: WarningKind) = Block(MonoBitmap(0, 0), listOf(kind to ""))
    }
}

internal fun lineBlock(line: Content.Line, width: Int): Block {
    val bits = MonoBitmap(width, line.thickness)
    val dash = if (line.dashed) max(6, line.thickness * 3) else width
    for (x in 0 until width step dash + dash / 2) bits.fill(x, 0, x + dash, line.thickness)
    return Block(bits)
}

internal fun pixelArtBlock(art: Content.PixelArt, width: Int): Block {
    val bits = MonoBitmap(art.width, art.height, Base64.getDecoder().decode(art.bits))
    return Block(bits, if (art.width > width) listOf(WarningKind.DOES_NOT_FIT to "") else emptyList())
}

internal fun qrBlock(value: String, width: Int): Block {
    if (value.hasLoneSurrogate()) return Block.failed(WarningKind.CODE_INVALID)
    // Plain ASCII needs no charset marker, which some scanners show as junk.
    val hints = if (value.all { it.code < 0x80 }) null else mapOf(EncodeHintType.CHARACTER_SET to "UTF-8")
    val matrix = try {
        Encoder.encode(value, ErrorCorrectionLevel.M, hints).matrix
    } catch (_: WriterException) {
        return Block.failed(WarningKind.CODE_INVALID)
    }
    val modules = matrix.width + 2 * QR_QUIET_MODULES
    val module = min(QR_MAX_MODULE, width / modules)
    if (module < QR_MIN_MODULE) return Block.failed(WarningKind.CODE_DOES_NOT_FIT)
    val bits = MonoBitmap(modules * module, modules * module)
    for (y in 0 until matrix.height) for (x in 0 until matrix.width) if (matrix.get(x, y).toInt() == 1) {
        val left = (x + QR_QUIET_MODULES) * module
        val top = (y + QR_QUIET_MODULES) * module
        bits.fill(left, top, left + module, top + module)
    }
    return Block(bits)
}

private fun String.hasLoneSurrogate() = codePoints().anyMatch { it in 0xD800..0xDFFF }

internal fun barcodeBlock(barcode: Content.Barcode, width: Int): Block {
    val pattern = barPattern(barcode.format, barcode.value) ?: return Block.failed(WarningKind.CODE_INVALID)
    val modules = pattern.size + 2 * BAR_QUIET_MODULES
    val module = min(BAR_MAX_MODULE, width / modules)
    if (module < BAR_MIN_MODULE) return Block.failed(WarningKind.CODE_DOES_NOT_FIT)
    val bits = MonoBitmap(modules * module, barcode.height)
    pattern.forEachIndexed { i, black ->
        val left = (i + BAR_QUIET_MODULES) * module
        if (black) bits.fill(left, 0, left + module, barcode.height)
    }
    return Block(bits)
}

/** Null when the format cannot hold exactly this value. */
private fun barPattern(format: BarcodeFormat, value: String): BooleanArray? {
    val allowed = when (format) {
        BarcodeFormat.CODE_128 -> "[\\x00-\\x7F]+"
        // Lower case would be encoded as two characters that most scanners do not join again.
        BarcodeFormat.CODE_39 -> "[0-9A-Z. $/+%-]+"
        BarcodeFormat.EAN_13 -> "[0-9]{12,13}"
        BarcodeFormat.EAN_8 -> "[0-9]{7,8}"
        BarcodeFormat.UPC_A -> "[0-9]{11,12}"
        BarcodeFormat.ITF -> "([0-9]{2})+"
    }
    if (!Regex(allowed).matches(value)) return null
    return try {
        when (format) {
            BarcodeFormat.CODE_128 -> Code128Writer().encode(value)
            BarcodeFormat.CODE_39 -> Code39Writer().encode(value)
            BarcodeFormat.EAN_13 -> EAN13Writer().encode(value)
            BarcodeFormat.EAN_8 -> EAN8Writer().encode(value)
            BarcodeFormat.UPC_A -> EAN13Writer().encode("0$value") // UPC-A is EAN-13 with a leading zero
            BarcodeFormat.ITF -> ITFWriter().encode(value)
        }
    } catch (_: IllegalArgumentException) { // too long, or a wrong check digit
        null
    }
}

internal fun imageBlock(png: String, width: Int): Block {
    val source = decodePng(png) ?: return Block.failed(WarningKind.IMAGE_UNREADABLE)
    val w = min(source.width, width)
    // One row over the limit is enough for the receipt to be refused as too tall.
    val h = (source.height.toLong() * w / source.width).coerceIn(1, MAX_HEIGHT + 1L).toInt()
    val grey = boxAverage(source, w, h)
    source.recycle()
    return Block(dither(grey, w, h))
}

private fun decodePng(base64: String): Bitmap? {
    val bytes = try { Base64.getMimeDecoder().decode(base64) } catch (_: IllegalArgumentException) { return null }
    if (!isWholePng(bytes)) return null
    val options = BitmapFactory.Options().apply {
        inScaled = false
        inPremultiplied = false
        inPreferredConfig = Bitmap.Config.ARGB_8888
        inPreferredColorSpace = ColorSpace.get(ColorSpace.Named.SRGB)
    }
    return try { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) } catch (_: OutOfMemoryError) { null }
}

/** Android decodes a damaged PNG to a partly blank picture without an error, so check it first. */
private fun isWholePng(bytes: ByteArray): Boolean {
    val data = ByteBuffer.wrap(bytes)
    if (bytes.size < 33 || data.getLong(0) != -0x76afb1b8f2f5e5f6L || data.getInt(12) != 0x49484452) return false
    val w = data.getInt(16).toLong()
    val h = data.getInt(20).toLong()
    if (w < 1 || h < 1 || w * h > MAX_IMAGE_PIXELS) return false
    var at = 8
    while (bytes.size - at >= 12) {
        val length = data.getInt(at)
        if (length < 0 || length > bytes.size - at - 12) return false
        val crc = CRC32().apply { update(bytes, at + 4, length + 4) }.value.toInt()
        if (crc != data.getInt(at + 8 + length)) return false
        if (data.getInt(at + 4) == 0x49454E44) return true // IEND
        at += 12 + length
    }
    return false
}

/** Average brightness (0..255, over white) of the source pixels behind each output dot. */
private fun boxAverage(source: Bitmap, w: Int, h: Int): IntArray {
    val out = IntArray(w * h)
    val row = IntArray(source.width)
    val sums = LongArray(w)
    for (y in 0 until h) {
        sums.fill(0)
        val y0 = (y.toLong() * source.height / h).toInt()
        val y1 = max(y0 + 1, ((y + 1L) * source.height / h).toInt())
        for (sy in y0 until y1) {
            source.getPixels(row, 0, source.width, 0, sy, source.width, 1)
            for (x in 0 until w) for (sx in x * source.width / w until (x + 1) * source.width / w) {
                val p = row[sx]
                val luma = (299 * (p shr 16 and 255) + 587 * (p shr 8 and 255) + 114 * (p and 255)) / 1000
                sums[x] += (255 - (p ushr 24) * (255 - luma) / 255).toLong()
            }
        }
        for (x in 0 until w) {
            val count = ((x + 1) * source.width / w - x * source.width / w) * (y1 - y0)
            out[y * w + x] = (sums[x] / count).toInt()
        }
    }
    return out
}

/** Floyd-Steinberg. Changes [grey]. */
private fun dither(grey: IntArray, w: Int, h: Int): MonoBitmap {
    val bits = MonoBitmap(w, h)
    for (y in 0 until h) for (x in 0 until w) {
        val value = grey[y * w + x]
        val black = value < 128
        if (black) bits[x, y] = true
        val error = if (black) value else value - 255
        fun spread(dx: Int, dy: Int, weight: Int) {
            if (x + dx in 0 until w && y + dy < h) grey[(y + dy) * w + x + dx] += error * weight / 16
        }
        spread(1, 0, 7); spread(-1, 1, 3); spread(0, 1, 5); spread(1, 1, 1)
    }
    return bits
}

/** Fills the part of the rectangle that lies inside [clip]. */
internal fun MonoBitmap.fill(left: Int, top: Int, right: Int, bottom: Int, clip: Box = box) {
    for (y in max(top, clip.top) until min(bottom, clip.bottom)) {
        for (x in max(left, clip.left) until min(right, clip.right)) this[x, y] = true
    }
}

/** Draws the black dots of [source], in black or white, and only inside [clip]. */
internal fun MonoBitmap.draw(source: MonoBitmap, left: Int, top: Int, black: Boolean = true, clip: Box = box) {
    for (y in max(0, clip.top - top) until min(source.height, clip.bottom - top)) {
        for (i in 0 until source.stride) {
            val byte = source.bits[y * source.stride + i].toInt() and 0xFF
            if (byte == 0) continue
            for (bit in 0..7) if (byte and (0x80 shr bit) != 0) {
                val sx = i * 8 + bit
                val x = left + sx
                if (sx < source.width && x >= clip.left && x < clip.right) this[x, top + y] = black
            }
        }
    }
}

internal class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    fun intersect(o: Box) = Box(max(left, o.left), max(top, o.top), min(right, o.right), min(bottom, o.bottom))
}

internal val MonoBitmap.box get() = Box(0, 0, width, height)
