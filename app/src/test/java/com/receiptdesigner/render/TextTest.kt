package com.receiptdesigner.render

import com.receiptdesigner.model.Edges
import com.receiptdesigner.model.Field
import com.receiptdesigner.model.FieldType
import com.receiptdesigner.model.FontId
import com.receiptdesigner.model.HAlign
import com.receiptdesigner.model.Item
import com.receiptdesigner.model.Overflow
import com.receiptdesigner.model.ReceiptData
import com.receiptdesigner.model.RowType
import com.receiptdesigner.model.Style
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** R4 to R6, R8, R9. */
@RunWith(RobolectricTestRunner::class)
class TextTest {
    private val renderer = Renderer(assets)
    private val wrap = SANS_24

    private fun show(text: String, width: Int, style: Style = wrap) =
        renderer.render(template(listOf(width, 1200 - width), row(text(text, style = style))), ReceiptData())

    private fun RenderResult.sameDots(other: RenderResult) = bitmap == other.bitmap

    /** Ink width of a text on one line. */
    private fun inkWidth(text: String, style: Style = wrap): Int {
        val bitmap = show(text, 1192, style.copy(hAlign = HAlign.CENTER)).bitmap
        val inked = (0 until bitmap.width).filter { bitmap.count(it, 0, it + 1) > 0 }
        return inked.last() - inked.first() + 1
    }

    @Test fun `wrap breaks between words and breaks a word only when it is wider than the cell`() {
        val word = inkWidth("BASMATI")
        // One dot of room decides: at exactly the ink width the word stays whole.
        assertEquals(1, show("BASMATI", word).bitmap.bands())
        assertEquals(2, show("BASMATI", word - 1).bitmap.bands())
        assertTrue(show("RICE BASMATI", word).sameDots(show("RICE\nBASMATI", word)))
        assertTrue(show("a BASMATI b", word).sameDots(show("a\nBASMATI\nb", word)))
        // Leading spaces do not force a break inside a word that fits.
        assertEquals(1, show("     BASMATI", word).bitmap.bands())
        assertEquals(1, show("            TEA B", inkWidth("TEA B")).bitmap.bands())
    }

    @Test fun `a word wider than the cell keeps every letter`() {
        val style = SANS_24.copy(font = FontId.MONO)
        assertTrue(show("ABCDEFGH", 45, style).sameDots(show("ABC\nDEF\nGH", 45, style)))
        // The long word starts on its own line and following words go on after its last piece.
        assertTrue(show("A ABCDE F", 45, style).sameDots(show("A\nABC\nDE\nF", 45, style)))
    }

    @Test fun `32 letters of the receipt font fill a 58 mm line`() {
        val style = Style(sizeDots = 34, overflow = Overflow.CLIP)
        for (bold in listOf(false, true)) {
            assertEquals(emptyList<RenderWarning>(), show("M".repeat(32), 384, style.copy(bold = bold)).warnings)
            // Every letter starts exactly 12 dots after the one before it, so columns line up.
            val line = show("H".repeat(32), 384, style.copy(bold = bold)).bitmap
            for (x in 12 until 384) for (y in 0 until line.height) assertEquals(line[x - 12, y], line[x, y])
        }
        assertEquals(setOf(WarningKind.CLIPPED), show("M".repeat(33), 384, style).kinds)
    }

    @Test fun `new lines are kept, blank ones too`() {
        val one = show("a", 100).bitmap.height
        assertEquals(3 * one, show("a\n\nb", 100).bitmap.height)
        assertTrue(show("a\r\nb\rc", 100).sameDots(show("a\nb\nc", 100)))
        assertEquals(0, show("", 100).bitmap.height)
    }

    @Test fun `shrink takes the largest size that fits and then wraps at the smallest`() {
        val text = "12,500,000"
        val style = Style(sizeDots = 40, minSizeDots = 12, overflow = Overflow.SHRINK)
        for (size in listOf(39, 30, 22, 13)) {
            val width = inkWidth(text, Style(sizeDots = size))
            val largest = (12..40).last { inkWidth(text, Style(sizeDots = it)) <= width }
            assertTrue("$size", show(text, width, style).sameDots(show(text, width, Style(sizeDots = largest))))
        }
        val narrow = inkWidth(text, Style(sizeDots = 12)) - 4
        assertTrue(show(text, narrow, style).sameDots(show(text, narrow, Style(sizeDots = 12))))
        assertEquals(2, show(text, narrow, style).bitmap.bands())
        // It never wraps between words while a smaller size would do.
        assertEquals(1, show("TAPAL DANEDAR", inkWidth("TAPAL DANEDAR", Style(sizeDots = 20)), style).bitmap.bands())
        // A smallest size above the size means no shrinking.
        assertTrue(show(text, 60, style.copy(sizeDots = 20, minSizeDots = 30)).sameDots(show(text, 60, Style(sizeDots = 20))))
    }

    @Test fun `clip cuts at the edge and warns, only when something is lost`() {
        val clip = wrap.copy(overflow = Overflow.CLIP)
        val width = inkWidth("Basmati Rice")
        assertEquals(emptyList<RenderWarning>(), show("Basmati Rice", width, clip).warnings)
        val cut = show("Basmati Rice", 90, clip)
        assertEquals(listOf(RenderWarning(WarningKind.CLIPPED, 0, 0)), cut.warnings)
        assertTrue(cut.canPrint)
        val whole = show("Basmati Rice", 600, clip).bitmap
        assertEquals(whole.height, cut.bitmap.height)
        for (y in 0 until whole.height) for (x in 0 until 1200) assertEquals(x < 90 && whole[x, y], cut.bitmap[x, y])
    }

    @Test fun `clipped Urdu keeps its beginning, on the right`() {
        val text = "خریداری کا شکریہ"
        val clip = wrap.copy(overflow = Overflow.CLIP)
        val whole = show(text, 1192, clip.copy(hAlign = HAlign.RIGHT)).bitmap
        val cut = show(text, 60, clip).bitmap
        assertTrue(cut.count(0, 0, 60) > 50)
        for (y in 0 until cut.height) for (x in 0 until 60) assertEquals(whole[1132 + x, y], cut[x, y])
    }

    @Test fun `amounts are never clipped`() {
        val fields = listOf(Field("paid", type = FieldType.MONEY), Field("item.off", type = FieldType.MONEY), Field("note"))
        val clip = Style(sizeDots = 40, minSizeDots = 12, overflow = Overflow.CLIP)
        val data = ReceiptData(
            values = mapOf("paid" to "123456789000", "note" to "1,234,567,890"),
            items = listOf(Item("n", 1_234_567_890, 100, mapOf("off" to "123456789000"))),
        )
        fun shown(text: String, style: Style) = renderer.render(
            template(listOf(100, 28), row(text(text, style = style), type = RowType.REPEAT), fields = fields), data,
        )
        for (key in listOf("paid", "item.off", "subtotal", "item.qty", "item.total")) {
            val result = shown("{$key}", clip)
            assertEquals(key, emptyList<RenderWarning>(), result.warnings)
            assertEquals(key, shown("{$key}", clip.copy(overflow = Overflow.SHRINK)).bitmap, result.bitmap)
        }
        assertEquals(setOf(WarningKind.CLIPPED), shown("{note}", clip).kinds)
        val many = data.copy(items = List(120) { data.items[0] })
        fun total(overflow: Overflow) = renderer.render(
            template(listOf(100, 28), row(text("{items.count}{items.count}{items.count}", style = clip.copy(overflow = overflow)))), many,
        )
        assertEquals("the number of items", total(Overflow.SHRINK).bitmap, total(Overflow.CLIP).bitmap)
        // Not even one digit fits: refused, not cut.
        assertEquals(setOf(WarningKind.DOES_NOT_FIT), renderer.render(
            template(listOf(8, 8), row(text("{paid}", style = clip.copy(minSizeDots = 40))), fields = fields), data,
        ).kinds)
    }

    @Test fun `a wrapped amount shrinks before it is split`() {
        fun shown(text: String, style: Style, paid: String = "12345600") = renderer.render(
            template(listOf(80), row(text(text, style = style)), fields = listOf(Field("paid", type = FieldType.MONEY))),
            ReceiptData(values = mapOf("paid" to paid)),
        ).bitmap
        val wrap = Style(sizeDots = 40, minSizeDots = 12)
        assertEquals(shown("{paid}", wrap.copy(overflow = Overflow.SHRINK)), shown("{paid}", wrap))
        assertEquals("words may still wrap", 2, shown("Rs {paid}", wrap).bands())
        assertEquals("a short amount keeps its size", shown("5", wrap), shown("{paid}", wrap, "500"))
    }

    @Test fun `typed phone numbers and dates keep their order after Urdu words`() {
        fun shown(text: String, phone: String = "") = renderer.render(
            template(listOf(384), row(text(text)), fields = listOf(Field("phone"))), ReceiptData(values = mapOf("phone" to phone)),
        ).bitmap
        for (number in listOf("0300-1234567", "0300 1234567", "+92 300 1234567", "23-12-2026", "۲۳-۱۲-۲۰۲۶", "۰۳۰۰ ۱۲۳۴۵۶۷")) {
            val ordered = shown("فون {phone} پر", number)
            assertEquals(number, ordered, shown("فون $number پر"))
            assertEquals("$number inside a value", shown("فون \u2066$number\u2069 پر"), shown("{phone}", "فون $number پر"))
        }
        // After a Latin word the plain order is already right, and the word keeps its place.
        assertEquals(shown("فون {phone}", "Tel 0300-1234567"), shown("فون Tel 0300-1234567"))
    }

    @Test fun `ink is whole in the tightest cell that holds it`() {
        for (font in FontId.entries) for (style in listOf(
            Style(font), Style(font, bold = true, italic = true, sizeDots = 40), Style(font, italic = true, sizeDots = 13),
        )) for (text in listOf("fjW", "Åjgّ", "گھٹیہ", "لِلّٰہ", "ککککگ", "کچھ", "ے")) {
            val roomy = renderer.render(
                template(listOf(800), row(text(text, style = style.copy(padding = Edges(300, 200, 300, 200))))), ReceiptData(),
            ).bitmap
            val width = inkWidth(text, style).coerceAtLeast(8)
            val tight = show(text, width, style)
            assertEquals("$text $style", emptyList<RenderWarning>(), tight.warnings)
            assertEquals("$text $style", roomy.count(), tight.bitmap.count(0, 0, width))
            assertEquals("$text $style", roomy.count(), tight.bitmap.count())
        }
    }

    @Test fun `lines never overlap`() {
        for (font in FontId.entries) {
            val style = Style(font = font, sizeDots = 30)
            val words = listOf("کچھ", "ڈاکٹر", "Åjg", "پیچ")
            val one = words.sumOf { show(it, 90, style).bitmap.count() }
            assertEquals(one, show(words.joinToString("\n"), 90, style).bitmap.count())
        }
    }

    @Test fun `stacked marks far above a letter are drawn whole or refused`() {
        val result = show("a" + "\u0301".repeat(60) + "b", 100)
        val line = show("ab", 100)
        assertTrue(!result.canPrint || result.bitmap.count() > line.bitmap.count() + 60 * 4)
    }

    @Test fun `Urdu letters are joined and run from right to left`() {
        // Joined: one word has fewer separate strokes than its letters drawn apart (ZWNJ between them).
        val joined = show("سلسلہ", 300).bitmap
        val apart = show("س\u200Cل\u200Cس\u200Cل\u200Cہ", 300).bitmap
        assertNotEquals(joined, apart)
        assertTrue(inkRuns(joined) < inkRuns(apart))

        // Right to left: the first word stands at the right.
        val both = show("ا سسسس", 300, wrap.copy(hAlign = HAlign.RIGHT)).bitmap
        val alef = show("ا", 300, wrap.copy(hAlign = HAlign.RIGHT)).bitmap
        for (y in 0 until alef.height) for (x in 294 until 300) assertEquals(alef[x, y], both[x, y])
    }

    private fun inkRuns(b: MonoBitmap) = (0 until b.width).count { b.count(it, 0, it + 1) > 0 && b.count(it - 1 + (if (it == 0) 1 else 0), 0, it) == 0 }

    @Test fun `field values keep their own direction inside Urdu text`() {
        val style = Style(sizeDots = 34, hAlign = HAlign.RIGHT)
        val result = renderer.render(
            template(listOf(384), row(text("ا {date}", style = style))), ReceiptData(date = "2026-12-23"),
        ).bitmap
        val expected = show("23-12-2026", 300, style).bitmap
        val inked = (0 until 384).filter { result.count(it, 0, it + 1) > 0 }
        val inkedDate = (0 until 1200).filter { expected.count(it, 0, it + 1) > 0 }
        // The date's own columns appear unchanged at the left of the ink.
        val top = (0 until result.height).first { result.count(0, it, inked.first() + 60, it + 1) > 0 }
        val topDate = (0 until expected.height).first { expected.count(0, it, 1200, it + 1) > 0 }
        for (y in 0 until 17) for (x in 0..inkedDate.last() - inkedDate.first()) {
            assertEquals(expected[inkedDate.first() + x, topDate + y], result[inked.first() + x, top + y])
        }
    }

    @Test fun `characters of no bundled font are boxed and reported, control characters are not`() {
        val result = show("x你😀你\uD800y", 300)
        assertEquals(listOf("你", "😀", "\uFFFD"), result.warnings.map { it.detail })
        assertEquals(setOf(WarningKind.UNSUPPORTED_CHARACTER), result.kinds)
        assertTrue(result.canPrint)
        assertTrue(result.bitmap.count() > show("xy", 300).bitmap.count() + 100)

        val invisible = "a\u200E\u200F\u202A\u202C\u2066\u2069\u200D\u200C\uFE0F\u0007\uFEFF\u00AD\u200Bb"
        assertEquals(emptyList<RenderWarning>(), show(invisible, 300).warnings)
        assertTrue(show(invisible, 300).sameDots(show("ab", 300)))
        assertEquals(emptyList<RenderWarning>(), show("a\tb\nc\u3000d", 300).warnings)
    }

    @Test fun `every character of the bundled fonts is drawn by them`() {
        val fonts = Fonts(assets)
        for (font in FontId.entries) for (bold in listOf(false, true)) for (face in fonts.faces(font, bold)) {
            assertTrue(face.coverage['1'.code] && face.ascent > 0.8f && face.descent > 0.18f)
            assertFalse(face.coverage[0x4F60])
        }
        assertTrue(fonts.faces(FontId.SANS, false)[1].coverage['ے'.code])
        assertFalse(fonts.faces(FontId.SANS, false)[0].coverage['ے'.code])
    }

    @Test fun `underline runs below the text and stays in the cell`() {
        val plain = show("Rice", 200)
        val lined = show("Rice", 200, wrap.copy(underline = true))
        val row = (0 until lined.bitmap.height).maxBy { lined.bitmap.count(0, it, 200, it + 1) }
        assertTrue(lined.bitmap.count(0, row, 200, row + 1) > 35)
        assertTrue(lined.bitmap.count() > plain.bitmap.count())
        assertEquals(plain.bitmap.height, lined.bitmap.height)
    }
}
