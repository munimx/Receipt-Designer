package com.receiptdesigner.ui.editor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.test.core.app.ApplicationProvider
import com.receiptdesigner.R
import com.receiptdesigner.model.Content
import com.receiptdesigner.model.Field
import com.receiptdesigner.model.FieldType
import com.receiptdesigner.model.Row
import com.receiptdesigner.model.RowType
import com.receiptdesigner.model.formatMoney
import com.receiptdesigner.model.problems
import com.receiptdesigner.model.subtotal
import com.receiptdesigner.render.Renderer
import com.receiptdesigner.render.WarningKind
import com.receiptdesigner.render.sampleData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class EditorLogicTest {
    private val renderer = Renderer(ApplicationProvider.getApplicationContext<android.content.Context>().assets)

    @Test fun `column names go on after Z`() =
        assertEquals(listOf("A", "Z", "AA", "AZ", "BA"), listOf(0, 25, 26, 51, 52).map(::columnName))

    @Test fun `low rows get room in the editor and keep their printed height`() {
        val t = template(
            Row(cells = listOf(textCell(0, "tall", rowSpan = 2), textCell(1, "x"))), Row(minHeight = 100), Row(), Row(minHeight = 7),
            Row(cells = listOf(textCell(2, "end"))),
        )
        val result = renderer.render(t, sampleData(t))
        val grid = GridGeometry(t, result.cells, 40)
        assertEquals(result.bitmap.height, grid.paperTops.last())
        assertEquals(listOf(100, 0, 7), listOf(1, 2, 3).map(grid::rowHeight))
        assertEquals(listOf(100, 40, 40), listOf(1, 2, 3).map { grid.tops[it + 1] - grid.tops[it] })
        for (rect in result.cells) assertEquals("row ${rect.row}", rect.top, grid.paperTops[rect.row])
        assertEquals(2, grid.rowAt(grid.tops[2] + 1f))
        assertNull(grid.rowAt(grid.height.toFloat()))
        assertEquals(2, grid.columnAt(256f))
        assertNull(grid.columnAt(384f))
        assertEquals("the paper's own edge cannot be dragged", 1, grid.columnEdgeAt(380f, 200f))
    }

    @Test fun `zoom keeps the dot under the fingers and stays within the content`() {
        val view = Viewport()
        view.layout(Size(768f, 1000f), Size(384f, 5000f), 40f)
        assertEquals(2f, view.scale)
        val focus = Offset(300f, 400f)
        val dot = view.toDots(focus)
        view.zoomBy(3f, focus)
        assertEquals(6f, view.scale)
        assertEquals(0f, (view.toDots(focus) - dot).getDistance(), 0.01f)
        view.panBy(Offset(99999f, 99999f))
        assertEquals(Offset.Zero, view.origin)
        view.reveal(Rect(300f, 2000f, 340f, 2030f))
        assertTrue(view.toPixels(Offset(300f, 2000f)).run { x >= 0 && y >= 0 })
        assertTrue(view.toPixels(Offset(340f, 2030f)).run { x <= 768.1f && y <= 1000.1f })
    }

    @Test fun `a renamed key is followed in every kind of cell and nowhere else`() {
        val t = template(
            Row(cells = listOf(textCell(0, "{shop} {shop2} shop"), textCell(1, "{shop}").copy(content = Content.Qr("x{shop}")))),
            Row(type = RowType.REPEAT, cells = listOf(textCell(0, "{shop}").copy(content = Content.Barcode("{shop}{item.shop}")))),
        ).copy(fields = listOf(Field("shop"), Field("shop2"), Field("item.shop")))
        val next = t.putField("shop", Field("store", "Store"))
        assertEquals("{store} {shop2} shop", next.text(0, 0))
        assertEquals("x{store}", next.text(0, 1))
        assertEquals("{store}{item.shop}", next.text(1, 0))
        assertEquals(listOf("store", "shop2", "item.shop"), next.fields.map { it.key })
        assertEquals(3, t.usesOf("shop"))
        assertEquals(emptyList<String>(), next.problems())
    }

    @Test fun `key problems are told apart`() {
        val t = template(Row()).copy(fields = listOf(Field("shop"), Field("item.batch")))
        assertEquals(R.string.editor_key_empty, t.keyProblem("item.", null))
        assertEquals(R.string.editor_key_invalid, t.keyProblem("shop name", null))
        assertEquals(R.string.editor_key_invalid, t.keyProblem("1st", null))
        assertEquals(R.string.editor_key_reserved, t.keyProblem("subtotal", null))
        assertEquals(R.string.editor_key_reserved, t.keyProblem("item.price", null))
        assertEquals(R.string.editor_key_taken, t.keyProblem("shop", null))
        assertEquals(R.string.editor_key_taken, t.keyProblem("item.batch", "item.x"))
        assertNull(t.keyProblem("shop", "shop"))
        assertNull(t.keyProblem("item.shop", null))
    }

    @Test fun `defaults are stored raw and shown as typed`() {
        assertEquals("150000", rawDefault(FieldType.MONEY, "1,500"))
        assertNull(rawDefault(FieldType.MONEY, "12.50"))
        assertEquals("1500", typedDefault(FieldType.MONEY, "150000"))
        assertEquals("2.5", rawDefault(FieldType.NUMBER, " 2.5 "))
        assertNull(rawDefault(FieldType.NUMBER, "2,5"))
        assertEquals("2026-12-23", rawDefault(FieldType.DATE, "2026-12-23"))
        assertNull(rawDefault(FieldType.DATE, "2026-02-30"))
        assertEquals("", rawDefault(FieldType.DATE, ""))
    }

    @Test fun `keys are suggested from the label`() {
        assertEquals("shopName", suggestKey("Shop name"))
        assertEquals("taxNo2", suggestKey("2 Tax No. 2"))
        assertEquals("", suggestKey("دکان"))
    }

    @Test fun `item values are offered only in repeating rows`() {
        val t = template(Row()).copy(fields = listOf(Field("shop"), Field("item.batch")))
        assertFalse(t.insertable(repeating = false).any { it.key.startsWith("item.") })
        val repeating = t.insertable(repeating = true).map { it.key }
        assertTrue(repeating.containsAll(listOf("item.name", "item.total", "item.batch", "shop", "subtotal")))
    }

    @Test fun `each stress case renders what it promises`() {
        val t = template(
            Row(cells = listOf(textCell(0, "{shop} {note}"), textCell(1, "{subtotal}", colSpan = 2))),
            Row(type = RowType.REPEAT, cells = listOf(textCell(0, "{item.name}"), textCell(1, "{item.total}", colSpan = 2))),
        ).copy(fields = listOf(Field("shop", required = true), Field("note", default = "usual")))
        for (case in PreviewCase.entries) {
            val warnings = renderer.render(t, case.data(t)).warnings
            assertFalse("$case: $warnings", warnings.any { it.kind == WarningKind.INVALID_VALUE || it.kind == WarningKind.MISSING_REQUIRED })
        }
        assertTrue(PreviewCase.LONG_NAME.data(t).items.maxOf { it.name.length } >= 58)
        assertTrue(formatMoney(PreviewCase.LARGE_TOTAL.data(t).subtotal!!).length > 20)
        assertEquals(50, PreviewCase.MANY_ITEMS.data(t).items.size)
        assertEquals(50, PreviewCase.ALL.data(t).items.size)
        assertEquals(mapOf("shop" to "shop", "note" to ""), PreviewCase.EMPTY_FIELDS.data(t).values)
    }

    @Test fun `a fast stroke leaves no gaps and is one undo step`() {
        val canvas = PixelCanvas(40, 20)
        canvas.beginStroke()
        canvas.line(0, 0, 39, 13, true)
        canvas.line(39, 13, 60, 13, true) // leaves the drawing
        canvas.endStroke()
        var y = 0
        for (x in 0 until 40) {
            val next = (0 until 20).first { canvas[x, it] }
            assertTrue(next - y in 0..1)
            y = next
        }
        canvas.undo()
        assertFalse(canvas.changed)
        assertFalse(canvas.canUndo)
        canvas.redo()
        assertTrue(canvas[39, 13])
    }

    @Test fun `a new size keeps the drawing and undo brings back what was cut`() {
        val canvas = PixelCanvas(20, 10)
        canvas.line(0, 0, 19, 0, true)
        canvas.resize(9, 30)
        assertEquals(9 to 30, canvas.width to canvas.height)
        assertTrue((0..8).all { canvas[it, 0] })
        val art = canvas.toContent()
        assertEquals(emptyList<String>(), template(Row(cells = listOf(textCell(0, "").copy(content = art)))).problems())
        canvas.undo()
        assertTrue(canvas[19, 0])
    }

    @Test fun `the first finger of a pinch draws nothing`() {
        val canvas = PixelCanvas(20, 10)
        canvas.beginStroke()
        canvas.line(3, 3, 5, 5, true)
        canvas.cancelStroke()
        assertFalse(canvas.changed)
        assertFalse(canvas.canUndo)
    }
}
