package com.receiptdesigner.render

import com.receiptdesigner.model.Cell
import com.receiptdesigner.model.Content
import com.receiptdesigner.model.Edges
import com.receiptdesigner.model.HAlign
import com.receiptdesigner.model.Item
import com.receiptdesigner.model.ReceiptData
import com.receiptdesigner.model.RowType
import com.receiptdesigner.model.Style
import com.receiptdesigner.model.VAlign
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** R1 to R3: rows, columns, spans, padding, borders. Lines of a known thickness stand in for content. */
@RunWith(RobolectricTestRunner::class)
class LayoutTest {
    private val renderer = Renderer(assets)

    @Test fun `the margin is blank on all four sides and changes nothing else`() {
        val solid = Cell(0, colSpan = 2, content = Content.Text("Rice 12,500"), style = Style(invert = true))
        val page = template(listOf(100, 236), row(solid), row(text("a"), text("b", 1), minHeight = 50))
        val with = renderer.render(page.copy(paperWidth = 384, margin = 24), ReceiptData())
        val without = renderer.render(page, ReceiptData())
        assertEquals(without.bitmap.height + 48, with.bitmap.height)
        for (y in 0 until with.bitmap.height) for (x in 0 until 384) {
            val inside = x in 24 until 360 && y in 24 until with.bitmap.height - 24
            assertEquals("$x $y", inside && without.bitmap[x - 24, y - 24], with.bitmap[x, y])
        }
        assertEquals(without.cells.map { it.copy(left = it.left + 24, top = it.top + 24, right = it.right + 24, bottom = it.bottom + 24) }, with.cells)
        assertEquals(0, renderer.render(page.copy(paperWidth = 384, margin = 24, rows = emptyList()), ReceiptData()).bitmap.height)
    }

    private fun line(column: Int, thickness: Int, style: Style = Style(), colSpan: Int = 1, rowSpan: Int = 1) =
        Cell(column, colSpan, rowSpan, Content.Line(thickness), style)

    private fun RenderResult.rect(row: Int, column: Int) = cells.single { it.row == row && it.column == column }
        .let { listOf(it.left, it.top, it.right, it.bottom) }

    @Test fun `columns and rows follow each other without gaps, and a row is as tall as its tallest cell`() {
        val result = renderer.render(
            template(
                listOf(50, 30, 48),
                row(line(0, 5), line(1, 20), line(2, 9)),
                row(line(0, 5, colSpan = 2), minHeight = 33),
                row(),
            ),
            ReceiptData(),
        )
        assertEquals(128 to 53, result.bitmap.width to result.bitmap.height)
        assertEquals(listOf(0, 0, 50, 20), result.rect(0, 0))
        assertEquals(listOf(50, 0, 80, 20), result.rect(0, 1))
        assertEquals(listOf(80, 0, 128, 20), result.rect(0, 2))
        assertEquals(listOf(0, 20, 80, 53), result.rect(1, 0))
        assertEquals(50 * 5, result.bitmap.count(0, 0, 50, 20))
        assertEquals(80 * 5, result.bitmap.count(top = 20))
    }

    @Test fun `text that needs more lines moves later rows down`() {
        fun top(words: String) = renderer.render(template(listOf(96), row(text(words)), row(line(0, 3))), ReceiptData()).rect(1, 0)[1]
        assertTrue(top("one two three four five") >= 2 * top("one"))
    }

    @Test fun `a merged cell adds what it lacks to its last row only`() {
        val short = renderer.render(
            template(listOf(40, 40), row(line(0, 90, rowSpan = 2), line(1, 10)), row(line(1, 20)), row(line(0, 7))), ReceiptData(),
        )
        assertEquals(listOf(0, 0, 40, 90), short.rect(0, 0))
        assertEquals(listOf(40, 0, 80, 10), short.rect(0, 1))
        assertEquals(listOf(40, 10, 80, 90), short.rect(1, 1))
        assertEquals(listOf(0, 90, 40, 97), short.rect(2, 0))
        val enough = renderer.render(
            template(listOf(40, 40), row(line(0, 9, rowSpan = 2), line(1, 10)), row(line(1, 20))), ReceiptData(),
        )
        assertEquals(30, enough.bitmap.height)
    }

    @Test fun `a repeat row is drawn once per item`() {
        val template = template(
            listOf(200), row(line(0, 4)), row(text("{item.name}"), type = RowType.REPEAT), row(line(0, 6)),
        )
        assertEquals(10, renderer.render(template, ReceiptData()).bitmap.height)
        val result = renderer.render(template, ReceiptData(items = listOf(Item("a"), Item("b\nb"), Item("c"))))
        val items = result.cells.filter { it.row == 1 }
        assertEquals(3, items.size)
        val lineHeight = items[0].bottom - items[0].top
        assertEquals(listOf(4, 4 + lineHeight, 4 + 3 * lineHeight), items.map { it.top })
        assertEquals(4 + 4 * lineHeight, result.rect(2, 0)[1])
    }

    @Test fun `borders are inside the cell and padding keeps content off them`() {
        val style = Style(borders = Edges(1, 2, 3, 4), padding = Edges(5, 6, 7, 8))
        val bitmap = renderer.render(template(listOf(40, 40, 40), row(line(1, 10, style))), ReceiptData()).bitmap
        assertEquals(2 + 6 + 10 + 8 + 4, bitmap.height)
        assertEquals(0, bitmap.count(right = 40) + bitmap.count(left = 80))
        val border = 40 * 30 - (40 - 4) * (30 - 6)
        assertEquals(border + (40 - 4 - 12) * 10, bitmap.count())
        assertEquals((40 - 4 - 12) * 10, bitmap.count(46, 8, 70, 18))
    }

    @Test fun `alignment places content at the chosen side`() {
        fun box(h: HAlign, v: VAlign): Pair<Int, Int> {
            val art = Content.PixelArt(8, 1, "/w==")
            val bitmap = renderer.render(
                template(listOf(40), row(Cell(0, content = art, style = Style(hAlign = h, vAlign = v)), minHeight = 21)), ReceiptData(),
            ).bitmap
            val at = (0 until 40 * 21).first { bitmap[it % 40, it / 40] }
            return at % 40 to at / 40
        }
        assertEquals(0 to 0, box(HAlign.LEFT, VAlign.TOP))
        assertEquals(16 to 10, box(HAlign.CENTER, VAlign.MIDDLE))
        assertEquals(32 to 20, box(HAlign.RIGHT, VAlign.BOTTOM))
    }

    @Test fun `padding or borders wider than the cell block printing and stay inside it`() {
        for (edges in listOf(Edges(50, 0, 50, 0), Edges(1200, 1200, 1200, 1200), Edges(20, 0, 20, 0))) {
            for (style in listOf(Style(borders = edges), Style(padding = edges), Style(padding = edges, invert = true))) {
                val result = renderer.render(template(listOf(40, 40, 40), row(text("x", 1, style))), ReceiptData())
                assertEquals(setOf(WarningKind.DOES_NOT_FIT), result.kinds)
                assertFalse(result.canPrint)
                assertEquals(0, result.bitmap.count(right = 40) + result.bitmap.count(left = 80))
            }
        }
    }

    @Test fun `invert turns the whole cell black with white content`() {
        val style = Style(invert = true, padding = Edges(2, 2, 2, 2))
        val bitmap = renderer.render(template(listOf(40, 40), row(line(0, 5, style))), ReceiptData()).bitmap
        assertEquals(40 * 9 - 36 * 5, bitmap.count())
        assertEquals(0, bitmap.count(2, 2, 38, 7))
    }

    @Test fun `an absurdly tall receipt is refused and cut`() {
        val tall = template(listOf(384), row(text("{item.name}"), type = RowType.REPEAT, minHeight = 4000))
        val result = renderer.render(tall, ReceiptData(items = List(2_000_000) { Item("x") }))
        assertEquals(RenderWarning(WarningKind.TOO_TALL), result.warnings.single())
        assertEquals(MAX_HEIGHT, result.bitmap.height)
        assertTrue(result.cells.all { it.top <= it.bottom && it.bottom <= MAX_HEIGHT })
        val atLimit = renderer.render(template(listOf(384), row(type = RowType.REPEAT, minHeight = 3000)), ReceiptData(items = List(10) { Item() }))
        assertTrue(atLimit.canPrint)
    }
}
