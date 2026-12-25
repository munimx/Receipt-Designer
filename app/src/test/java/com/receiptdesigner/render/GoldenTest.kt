package com.receiptdesigner.render

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.receiptdesigner.model.BarcodeFormat
import com.receiptdesigner.model.Cell
import com.receiptdesigner.model.Content
import com.receiptdesigner.model.Edges
import com.receiptdesigner.model.Field
import com.receiptdesigner.model.FieldType
import com.receiptdesigner.model.FontId
import com.receiptdesigner.model.HAlign
import com.receiptdesigner.model.Overflow
import com.receiptdesigner.model.ReceiptData
import com.receiptdesigner.model.RowType
import com.receiptdesigner.model.Style
import com.receiptdesigner.model.Template
import com.receiptdesigner.model.VAlign
import com.receiptdesigner.storage.starterTemplates
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Exact dots against reference pictures. Rewrite them with -PupdateGolden and look at every one. */
@RunWith(RobolectricTestRunner::class)
class GoldenTest {
    private val renderer = Renderer(assets)

    private fun check(name: String, result: RenderResult) {
        val file = File("src/test/resources/golden/$name.png")
        if (System.getProperty("updateGolden") == "true") {
            file.parentFile!!.mkdirs()
            file.outputStream().use { result.bitmap.toBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        assertTrue("$file is missing", file.exists())
        val expected = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inScaled = false })
        val actual = result.bitmap.toBitmap()
        assertEquals("size", expected.width to expected.height, actual.width to actual.height)
        val differing = (0 until actual.height).sumOf { y ->
            (0 until actual.width).count { x -> expected.getPixel(x, y) != actual.getPixel(x, y) }
        }
        assertEquals("$name: differing dots", 0, differing)
    }

    @Test fun `shop receipt 58 mm`() = shop(384, "shop-384")
    @Test fun `shop receipt 80 mm`() = shop(576, "shop-576")

    private fun shop(paper: Int, name: String) {
        val template = shopTemplate(paper)
        val result = renderer.render(template, sampleData(template))
        assertEquals(emptyList<RenderWarning>(), result.warnings)
        check(name, result)
    }

    @Test fun `fifty stress items`() {
        val template = shopTemplate(384)
        val result = renderer.render(template, stressData(template))
        assertEquals(emptyList<RenderWarning>(), result.warnings)
        check("stress-384", result)
    }

    @Test fun `starters`() {
        for (template in starterTemplates()) {
            val result = renderer.render(template, sampleData(template))
            assertEquals(template.name, emptyList<RenderWarning>(), result.warnings)
            check("starter-" + template.name.lowercase().replace(' ', '-'), result)
            assertEquals(template.name, emptyList<RenderWarning>(), renderer.render(template, stressData(template)).warnings)
        }
    }

    @Test fun `mixed English and Urdu`() {
        val lines = listOf(
            "بسم اللہ الرحمن الرحیم",
            "خریداری کا شکریہ، دوبارہ تشریف لائیں",
            "کل رقم: Rs 12,500 صرف",
            "Total (کل رقم) is 12,500",
            "فون 0300-1234567 پر رابطہ کریں",
            "تاریخ ۲۳-۱۲-۲۰۲۶ وقت ۱۴:۳۵",
            "تاریخ {date} فون {phone}",
            "مُحَمَّد پِیٹر ڈاکٹر گھی ٹھنڈا",
        )
        for (font in listOf(FontId.SANS, FontId.NASTALIQ)) {
            val rows = lines.map { row(text(it, style = SANS_24.copy(font = font, sizeDots = 30, hAlign = HAlign.RIGHT))) } +
                row(text(lines[1] + " " + lines[3], style = SANS_24.copy(font = font, bold = true, hAlign = HAlign.CENTER, borders = Edges(2, 2, 2, 2))))
            val result = renderer.render(
                template(listOf(384), *rows.toTypedArray(), fields = listOf(Field("phone"))),
                ReceiptData(date = "2026-12-23", values = mapOf("phone" to "0300-1234567")),
            )
            assertEquals(emptyList<RenderWarning>(), result.warnings)
            check("urdu-${font.name.lowercase()}", result)
        }
    }

    @Test fun `all styles`() {
        val sample = "Agjpq کچھ 123"
        val variants = listOf(
            "plain" to SANS_24, "bold" to SANS_24.copy(bold = true), "italic" to SANS_24.copy(italic = true),
            "underline" to SANS_24.copy(underline = true), "invert" to SANS_24.copy(invert = true, padding = Edges(4, 4, 4, 4)),
            "all" to SANS_24.copy(bold = true, italic = true, underline = true, invert = true),
            "border" to SANS_24.copy(borders = Edges(1, 2, 3, 4), padding = Edges(6, 6, 6, 6)),
            "center" to SANS_24.copy(hAlign = HAlign.CENTER), "right" to SANS_24.copy(hAlign = HAlign.RIGHT),
            "clip" to SANS_24.copy(overflow = Overflow.CLIP, sizeDots = 48),
            "shrink" to SANS_24.copy(overflow = Overflow.SHRINK, sizeDots = 48, minSizeDots = 10),
        )
        val rows = FontId.entries.flatMap { font ->
            variants.map { (label, style) -> row(text(label, style = SANS_24.copy(sizeDots = 18)), text(sample, 1, style.copy(font = font))) }
        } + listOf(
            row(
                text("top", style = SANS_24.copy(vAlign = VAlign.TOP)),
                text("mid", 1, SANS_24.copy(vAlign = VAlign.MIDDLE, hAlign = HAlign.CENTER, borders = Edges(1, 1, 1, 1))),
                minHeight = 80,
            ),
            row(text("bottom", style = SANS_24.copy(vAlign = VAlign.BOTTOM)), text("unsupported: 你😀x", 1), minHeight = 80),
            row(Cell(0, 2, content = Content.Line(3))),
            row(minHeight = 8),
            row(Cell(0, 2, content = Content.Line(2, dashed = true))),
        )
        val result = renderer.render(template(listOf(120, 200), *rows.toTypedArray()), ReceiptData())
        assertEquals(setOf(WarningKind.CLIPPED, WarningKind.UNSUPPORTED_CHARACTER), result.kinds)
        check("styles", result)
    }

    @Test fun codes() {
        val center = SANS_24.copy(hAlign = HAlign.CENTER, padding = Edges(0, 4, 0, 4))
        fun cell(content: Content) = row(Cell(0, content = content, style = center))
        val result = renderer.render(
            template(
                listOf(576),
                cell(Content.Qr("https://example.com/r/1042")),
                cell(Content.Barcode("RD-1042", BarcodeFormat.CODE_128)),
                cell(Content.Barcode("RD-1042", BarcodeFormat.CODE_39)),
                cell(Content.Barcode("4006381333931", BarcodeFormat.EAN_13)),
                cell(Content.Barcode("96385074", BarcodeFormat.EAN_8)),
                cell(Content.Barcode("036000291452", BarcodeFormat.UPC_A)),
                cell(Content.Barcode("12345678", BarcodeFormat.ITF)),
            ),
            ReceiptData(),
        )
        assertEquals(emptyList<RenderWarning>(), result.warnings)
        check("codes", result)
    }
}

internal fun shopTemplate(paper: Int): Template {
    val columns = listOf(paper * 2 / 5 / 8 * 8, 48, 80).let { it + (paper - it.sum()) }
    val money = SANS_24.copy(hAlign = HAlign.RIGHT, overflow = Overflow.SHRINK, padding = Edges(left = 10))
    val head = SANS_24.copy(bold = true, sizeDots = 20, borders = Edges(top = 2, bottom = 2), padding = Edges(top = 4, bottom = 4))
    val item = SANS_24.copy(sizeDots = 22, padding = Edges(top = 2, bottom = 2))
    return template(
        columns,
        row(text("{shop}", colSpan = 4, style = SANS_24.copy(sizeDots = 40, bold = true, hAlign = HAlign.CENTER))),
        row(text("{tagline}", colSpan = 4, style = SANS_24.copy(font = FontId.NASTALIQ, hAlign = HAlign.CENTER))),
        row(text("Receipt {receiptNo}", colSpan = 2), text("{date} {time}", 2, SANS_24.copy(sizeDots = 20, hAlign = HAlign.RIGHT), 2)),
        row(text("Customer: {customer}", colSpan = 4)),
        row(
            text("Item", 0, head), text("Qty", 1, head.copy(hAlign = HAlign.RIGHT)),
            text("Price", 2, head.copy(hAlign = HAlign.RIGHT)), text("Total", 3, head.copy(hAlign = HAlign.RIGHT)),
        ),
        row(
            text("{item.name}", 0, item), text("{item.qty}", 1, money.copy(sizeDots = 22)),
            text("{item.price}", 2, money.copy(sizeDots = 22)), text("{item.total}", 3, money.copy(sizeDots = 22)),
            type = RowType.REPEAT,
        ),
        row(
            text("TOTAL Rs", colSpan = 2, style = SANS_24.copy(bold = true, sizeDots = 30, borders = Edges(top = 2))),
            text("{subtotal}", 2, money.copy(bold = true, sizeDots = 30, borders = Edges(top = 2)), 2),
        ),
        row(text("Received"), text("{paid}", 1, money, 3)),
        row(text("شکریہ! Thank you", colSpan = 4, style = SANS_24.copy(hAlign = HAlign.CENTER, invert = true, padding = Edges(4, 4, 4, 4)))),
        fields = listOf(
            Field("shop", "Shop", default = "Madina Store", required = true),
            Field("tagline", "Tagline", default = "معیار ہماری پہچان"),
            Field("customer", "Customer"),
            Field("paid", "Received", FieldType.MONEY, required = true),
        ),
    )
}
