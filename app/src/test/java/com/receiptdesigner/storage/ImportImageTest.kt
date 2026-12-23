package com.receiptdesigner.storage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.core.app.ApplicationProvider
import com.receiptdesigner.model.Limits
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.util.Base64
import kotlin.math.abs
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ImportImageTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val files = TestFiles.install()

    @After fun `no temporary file is left`() = assertEquals(emptyList<String>(), context.cacheDir.list()!!.filter { it.startsWith("picture") })

    private fun Bitmap.encoded(format: Bitmap.CompressFormat = Bitmap.CompressFormat.PNG) =
        ByteArrayOutputStream().also { compress(format, 95, it) }.toByteArray()

    private fun import(bytes: ByteArray): Bitmap = runBlocking {
        val png = importImage(context, files.put("p", bytes)).png
        assertTrue(png.length <= Limits.MAX_IMAGE_CHARS)
        Base64.getDecoder().decode(png).let { BitmapFactory.decodeByteArray(it, 0, it.size) }
    }

    private fun assertFails(name: String, message: String) {
        val e = assertThrows(name, IOException::class.java) { runBlocking { importImage(context, files.uri(name)) } }
        assertEquals(message, e.message)
    }

    private fun assertGrey(what: String, expected: Int, color: Int) {
        assertEquals(what, Color.red(color), Color.green(color))
        assertEquals(what, Color.red(color), Color.blue(color))
        assertTrue("$what: expected $expected, was ${Color.red(color)}", abs(expected - Color.red(color)) < 12)
    }

    @Test fun `large pictures shrink to 576 dots and small ones keep their size`() {
        fun size(w: Int, h: Int) = import(Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).encoded()).run { width to height }
        assertEquals(576 to 432, size(4000, 3000))
        assertEquals(288 to 576, size(500, 1000))
        assertEquals(576 to 1, size(3000, 1))
        assertEquals(100 to 50, size(100, 50))
    }

    @Test fun `a 100 megapixel photo is never decoded in full`() {
        assertEquals(16, sampleSize(12_000, 9_000))
        assertEquals(2, sampleSize(100, 1_152))
        assertEquals(1, sampleSize(1_151, 100))
        assertEquals(1, sampleSize(1, 1))
    }

    @Test fun `transparency becomes white and colour becomes grey`() {
        val source = Bitmap.createBitmap(20, 10, Bitmap.Config.ARGB_8888)
        Canvas(source).drawRect(0f, 0f, 10f, 10f, Paint().apply { color = Color.RED })
        val result = import(source.encoded())
        assertGrey("red", 54, result.getPixel(3, 5))
        assertEquals(Color.WHITE, result.getPixel(15, 5))
    }

    @Test fun `noise stays within the stored size limit`() {
        val random = Random(1)
        val pixels = IntArray(576 * 576) { random.nextInt() or (0xFF shl 24) }
        import(Bitmap.createBitmap(pixels, 576, 576, Bitmap.Config.ARGB_8888).encoded())
    }

    @Test fun `every EXIF orientation is turned upright`() {
        val greys = listOf(0, 80, 160, 240) // top left, top right, bottom right, bottom left
        val source = Bitmap.createBitmap(80, 40, Bitmap.Config.ARGB_8888)
        val spots = listOf(0 to 0, 40 to 0, 40 to 20, 0 to 20)
        for ((grey, spot) in greys.zip(spots)) {
            Canvas(source).drawRect(
                spot.first.toFloat(), spot.second.toFloat(), spot.first + 40f, spot.second + 20f,
                Paint().apply { color = Color.rgb(grey, grey, grey) },
            )
        }
        val jpeg = source.encoded(Bitmap.CompressFormat.JPEG)
        // Which stored corner must appear at the top left, top right, bottom right, bottom left.
        val expected = mapOf(
            1 to listOf(0, 1, 2, 3), 2 to listOf(1, 0, 3, 2), 3 to listOf(2, 3, 0, 1), 4 to listOf(3, 2, 1, 0),
            5 to listOf(0, 3, 2, 1), 6 to listOf(3, 0, 1, 2), 7 to listOf(2, 1, 0, 3), 8 to listOf(1, 2, 3, 0),
        )
        for ((orientation, corners) in expected) {
            val result = import(jpeg.withOrientation(orientation))
            val (w, h) = if (orientation < 5) 80 to 40 else 40 to 80
            assertEquals(w to h, result.width to result.height)
            val at = listOf(w / 4 to h / 4, w * 3 / 4 to h / 4, w * 3 / 4 to h * 3 / 4, w / 4 to h * 3 / 4)
            for (i in 0..3) {
                assertGrey("orientation $orientation corner $i", greys[corners[i]], result.getPixel(at[i].first, at[i].second))
            }
        }
    }

    /** Inserts a minimal EXIF block holding only the orientation tag. */
    private fun ByteArray.withOrientation(value: Int): ByteArray {
        val tiff = byteArrayOf(0x4D, 0x4D, 0, 42, 0, 0, 0, 8, 0, 1, 1, 0x12, 0, 3, 0, 0, 0, 1, 0, value.toByte(), 0, 0, 0, 0, 0, 0)
        val body = "Exif".toByteArray() + byteArrayOf(0, 0) + tiff
        return copyOf(2) + byteArrayOf(0xFF.toByte(), 0xE1.toByte(), 0, (body.size + 2).toByte()) + body + copyOfRange(2, size)
    }

    @Test fun `unreadable pictures give a clear error`() {
        val png = Bitmap.createBitmap(20, 10, Bitmap.Config.ARGB_8888).encoded()
        files.put("text", "hello".toByteArray())
        files.put("empty", ByteArray(0))
        files.put("cut", png.copyOf(20))
        for (name in listOf("text", "empty", "cut", "denied", "broken", "missing", "null")) {
            assertFails(name, "This picture could not be read.")
        }
    }

    @Test fun `oversized pictures are refused before decoding`() {
        val png = Bitmap.createBitmap(20, 10, Bitmap.Config.ARGB_8888).encoded()
        files.put("bomb", png.withPngSize(100_000, 100_000))
        assertFails("bomb", "This picture is too large.")
        files.put("heavy", png)
        RandomAccessFile(files.file("heavy"), "rw").use { it.setLength(51L * 1024 * 1024) }
        assertFails("heavy", "This picture is too large.")
    }
}
