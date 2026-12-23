package com.receiptdesigner.render

import android.graphics.Bitmap
import android.graphics.Color
import com.google.zxing.BinaryBitmap
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.Result
import com.google.zxing.common.HybridBinarizer
import com.receiptdesigner.model.BarcodeFormat
import com.receiptdesigner.model.Cell
import com.receiptdesigner.model.Content
import com.receiptdesigner.model.Edges
import com.receiptdesigner.model.HAlign
import com.receiptdesigner.model.ReceiptData
import com.receiptdesigner.model.Style
import java.io.ByteArrayOutputStream
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** R10 and the image half of R8. */
@RunWith(RobolectricTestRunner::class)
class CodesAndImagesTest {
    private val renderer = Renderer(assets)

    private fun scan(mono: MonoBitmap): Result {
        val bitmap = mono.toBitmap()
        val pixels = IntArray(mono.width * mono.height)
        bitmap.getPixels(pixels, 0, mono.width, 0, 0, mono.width, mono.height)
        return MultiFormatReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(mono.width, mono.height, pixels))))
    }

    @Test fun `QR codes scan, also when the cell is inverted`() {
        for (value in listOf("1042", "https://example.com/r/1042", "رسید نمبر 1042 é")) {
            for (style in listOf(Style(), Style(invert = true, hAlign = HAlign.RIGHT))) {
                val result = renderer.one(Content.Qr(value), 384, style)
                assertEquals(emptyList<RenderWarning>(), result.warnings)
                assertEquals(value, scan(result.bitmap).text)
            }
        }
    }

    @Test fun `barcodes scan`() {
        val values = mapOf(
            BarcodeFormat.CODE_128 to "RD-1042/a", BarcodeFormat.CODE_39 to "RD-1042", BarcodeFormat.EAN_13 to "4006381333931",
            BarcodeFormat.EAN_8 to "96385074", BarcodeFormat.UPC_A to "036000291452", BarcodeFormat.ITF to "12345678",
        )
        assertEquals(BarcodeFormat.entries.toSet(), values.keys)
        for ((format, value) in values) {
            val result = renderer.one(Content.Barcode(value, format), 576)
            assertEquals(format.name, emptyList<RenderWarning>(), result.warnings)
            assertEquals(64, result.bitmap.height)
            val scanned = scan(result.bitmap)
            assertEquals(value, scanned.text.padStart(value.length, '0'))
            if (format != BarcodeFormat.UPC_A) assertEquals(format.name, scanned.barcodeFormat.name)
        }
    }

    @Test fun `QR modules are whole dots with a quiet zone, and too narrow a cell blocks printing`() {
        // 21 modules and 2 x 4 quiet ones: 29. At 3 dots each that is 87.
        for ((width, module) in listOf(88 to 3, 120 to 4, 144 to 4, 384 to 8)) {
            val bitmap = renderer.one(Content.Qr("1042"), width).bitmap
            assertEquals(29 * module, bitmap.height)
            assertEquals(0, bitmap.count(bottom = 4 * module) + bitmap.count(right = 4 * module) + bitmap.count(top = 25 * module))
            for (y in 0 until 29 * module) for (x in 0 until 29 * module) {
                assertEquals(bitmap[x / module * module, y / module * module], bitmap[x, y])
            }
        }
        val result = renderer.one(Content.Qr("1042"), 80)
        assertEquals(listOf(RenderWarning(WarningKind.CODE_DOES_NOT_FIT, 0, 0)), result.warnings)
        assertEquals(0, result.bitmap.count())
        assertFalse(result.canPrint)
    }

    @Test fun `barcode modules are at least two dots`() {
        // EAN-8 has 67 modules, 87 with quiet zones: 174 dots.
        val bitmap = renderer.one(Content.Barcode("96385074", BarcodeFormat.EAN_8), 176).bitmap
        assertEquals(0, bitmap.count(right = 20) + bitmap.count(left = 154))
        assertTrue(bitmap[20, 0] && bitmap[21, 0] && !bitmap[22, 0])
        val narrow = renderer.one(Content.Barcode("96385074", BarcodeFormat.EAN_8), 168)
        assertEquals(setOf(WarningKind.CODE_DOES_NOT_FIT), narrow.kinds)
    }

    @Test fun `values a code cannot hold block printing`() {
        val bad = listOf(
            BarcodeFormat.EAN_13 to "4006381333930", BarcodeFormat.EAN_13 to "123", BarcodeFormat.EAN_8 to "9638507a",
            BarcodeFormat.UPC_A to "1", BarcodeFormat.ITF to "123", BarcodeFormat.CODE_39 to "abc", BarcodeFormat.CODE_128 to "é",
            BarcodeFormat.CODE_39 to "X".repeat(200), BarcodeFormat.EAN_8 to "۹۶۳۸۵۰۷۴",
        )
        for ((format, value) in bad) {
            assertEquals("$format $value", setOf(WarningKind.CODE_INVALID), renderer.one(Content.Barcode(value, format), 1200).kinds)
        }
        assertEquals(setOf(WarningKind.CODE_INVALID), renderer.one(Content.Qr("x".repeat(3000)), 1200).kinds)
        assertEquals(setOf(WarningKind.CODE_INVALID), renderer.one(Content.Qr("a\uD800"), 1200).kinds)
    }

    private fun png(width: Int, height: Int, color: (Int, Int) -> Int): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        for (y in 0 until height) for (x in 0 until width) bitmap.setPixel(x, y, color(x, y))
        return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    private fun image(bytes: ByteArray) = Content.Image(Base64.getEncoder().encodeToString(bytes))

    @Test fun `images shrink to the cell but never grow, and keep their shape`() {
        val wide = renderer.one(image(png(400, 100) { _, _ -> Color.BLACK }), 200).bitmap
        assertEquals(50, wide.height)
        assertEquals(200 * 50, wide.count())
        val small = renderer.one(image(png(30, 10) { _, _ -> Color.BLACK }), 200).bitmap
        assertEquals(10 to 300, small.height to small.count())
    }

    @Test fun `greys are dithered to their share of black and transparency is white`() {
        for (grey in listOf(0, 64, 128, 200, 255)) {
            val black = renderer.one(image(png(200, 200) { _, _ -> Color.rgb(grey, grey, grey) }), 200).bitmap.count()
            assertEquals((255 - grey) / 255.0, black / 40000.0, 0.02)
        }
        assertEquals(0, renderer.one(image(png(40, 40) { _, _ -> Color.TRANSPARENT }), 40).bitmap.count())
        val half = renderer.one(image(png(200, 200) { _, _ -> Color.argb(128, 0, 0, 0) }), 200).bitmap.count()
        assertEquals(0.5, half / 40000.0, 0.02)
        // Pure black and white art stays exact at its own size.
        val art = renderer.one(image(png(40, 40) { x, y -> if ((x + y) % 3 == 0) Color.BLACK else Color.WHITE }), 40).bitmap
        for (y in 0 until 40) for (x in 0 until 40) assertEquals((x + y) % 3 == 0, art[x, y])
    }

    @Test fun `damaged images block printing`() {
        val good = png(60, 60) { x, y -> Color.rgb(x * 4, y * 4, 0) }
        val flipped = good.copyOf().also { it[good.size / 2] = (it[good.size / 2] + 1).toByte() }
        val huge = good.copyOf().also { it[16] = 0x7F }
        val bad = listOf(
            image(ByteArray(0)), image(good.copyOf(good.size / 2)), image(flipped), image(huge), Content.Image("not base64 !"),
            image("GIF89a".toByteArray() + ByteArray(50)),
        )
        for (content in bad) assertEquals(setOf(WarningKind.IMAGE_UNREADABLE), renderer.one(content, 200).kinds)
        assertTrue(renderer.one(image(good), 200).canPrint)
    }

    @Test fun `pixel art is copied dot for dot and must fit`() {
        val art = Content.PixelArt(10, 2, Base64.getEncoder().encodeToString(byteArrayOf(0x81.toByte(), 0x40, 0x01, 0x80.toByte())))
        val bitmap = renderer.one(art, 16).bitmap
        assertEquals(setOf(0 to 0, 7 to 0, 9 to 0, 7 to 1, 8 to 1), buildSet {
            for (y in 0 until 2) for (x in 0 until 16) if (bitmap[x, y]) add(x to y)
        })
        val narrow = renderer.render(template(listOf(8, 8), row(Cell(0, content = art, style = Style(padding = Edges(right = 3))))), ReceiptData())
        assertEquals(setOf(WarningKind.DOES_NOT_FIT), narrow.kinds)
        assertEquals(0, narrow.bitmap.count(left = 5))
    }
}
