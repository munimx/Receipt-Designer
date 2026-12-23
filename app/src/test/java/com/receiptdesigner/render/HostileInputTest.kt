package com.receiptdesigner.render

import com.receiptdesigner.model.Field
import com.receiptdesigner.model.FieldType
import com.receiptdesigner.model.FontId
import com.receiptdesigner.model.HAlign
import com.receiptdesigner.model.Overflow
import com.receiptdesigner.model.ReceiptData
import com.receiptdesigner.model.Style
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Values that once broke the renderer. */
@RunWith(RobolectricTestRunner::class)
class HostileInputTest {
    private val renderer = Renderer(assets)
    private val fields = listOf(Field("name"), Field("paid", type = FieldType.MONEY))

    private fun show(text: String, name: String = "", style: Style = Style(), width: Int = 384) = renderer.render(
        template(listOf(width, 1200 - width), row(text(text, style = style)), fields = fields),
        ReceiptData(values = mapOf("name" to name, "paid" to "1250000")),
    )

    @Test fun `a value cannot reverse the text after it`() {
        val expected = show("{name} Rs {paid} of 5,000", "Tea").bitmap
        for (name in listOf("Tea\u2069\u202E", "Tea\u202E\u2066", "\u202ETea", "Tea\u2066", "\u2067Tea\u2069\u202D")) {
            assertEquals(expected, show("{name} Rs {paid} of 5,000", name).bitmap)
        }
        val lastLine = show("{name} Rs 5,000", "a\nTea").bitmap
        assertEquals(lastLine, show("{name} Rs 5,000", "a\n\u202ETea").bitmap)
    }

    @Test fun `spaces after a value do not move it or add a line`() {
        for (align in HAlign.entries) for (width in 40..60) {
            val style = Style(hAlign = align)
            assertEquals("$align $width", show("{name}", "Rice", style, width).bitmap, show("{name}", "Rice   ", style, width).bitmap)
        }
        assertEquals(show("{name}\nkg", "Rice", width = 60).bitmap, show("{name} kg", "Rice  ", width = 60).bitmap)
    }

    @Test fun `every kind of line end separates words`() {
        val expected = show("a\nb").bitmap
        for (end in listOf("\u000B", "\u000C", "\u0085", "\u2028", "\u2029", "\r", "\r\n")) assertEquals(expected, show("a${end}b").bitmap)
    }

    @Test fun `Sindhi letters keep their body in the Nastaliq font`() {
        for (bold in listOf(false, true)) for (letter in "ڰڱڲڳڴ") {
            val style = Style(FontId.NASTALIQ, sizeDots = 40, bold = bold)
            val body = show("گ", style = style.copy(font = FontId.SANS)).bitmap.count()
            assertTrue("$letter", show("$letter", style = style).bitmap.count() > body * 3 / 4)
            assertEquals(show("س${letter}س", style = style.copy(font = FontId.SANS)).bitmap, show("س${letter}س", style = style).bitmap)
        }
    }

    @Test fun `marks of no bundled font wrap like letters`() {
        val result = show("a" + "\u0941".repeat(30), width = 100)
        assertEquals(setOf(WarningKind.UNSUPPORTED_CHARACTER), result.kinds)
        assertTrue(result.bitmap.bands() >= 5)
        // One line of these would need more than 11 GB.
        assertFalse(show("{name}", "a" + "\u0941".repeat(19_000), Style(sizeDots = 400)).canPrint)
    }

    @Test fun `thousands of lines at the largest size are refused quickly`() {
        val start = System.nanoTime()
        for (overflow in Overflow.entries) {
            val result = show("{name}", "\n".repeat(19_000) + "W", Style(sizeDots = 400, overflow = overflow), 1192)
            assertTrue(WarningKind.TOO_TALL in result.kinds)
        }
        assertTrue((System.nanoTime() - start) / 1e9 < 20) // once over two minutes
    }
}
