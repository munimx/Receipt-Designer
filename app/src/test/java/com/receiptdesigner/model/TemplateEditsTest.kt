package com.receiptdesigner.model

import com.receiptdesigner.ui.editor.changeCells
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class TemplateEditsTest {
    private fun text(column: Int, s: String, colSpan: Int = 1, rowSpan: Int = 1) =
        Cell(column, colSpan, rowSpan, Content.Text(s))

    /** Text of every slot; merged cells repeat their text, blanks are dots. */
    private fun Template.grid() = rows.indices.map { r ->
        columns.indices.joinToString("") { c -> (cellAt(r, c)?.second?.content as? Content.Text)?.text ?: "." }
    }

    private val t = Template(
        paperWidth = 384, columns = listOf(100, 100, 184),
        rows = listOf(
            Row("1", cells = listOf(text(0, "a"), text(1, "b"), text(2, "c"))),
            Row("2", cells = listOf(text(0, "M", colSpan = 2, rowSpan = 2), text(2, "d"))),
            Row("3", cells = listOf(text(2, "e"))),
            Row("4", RowType.REPEAT, cells = listOf(text(0, "x"), text(1, "y"), text(2, "z"))),
        ),
    )

    @Test fun `resizing takes dots from the neighbour and respects the minimum`() {
        assertEquals(listOf(150, 50, 184), t.resizeColumn(0, 150)!!.columns)
        assertEquals(listOf(192, 8, 184), t.resizeColumn(0, 9999)!!.columns)
        assertEquals(listOf(100, 84, 200), t.resizeColumn(2, 200)!!.columns)
        assertNull(Template(paperWidth = 384, columns = listOf(384), rows = emptyList()).resizeColumn(0, 100))
    }

    @Test fun `inserting inside a merged cell grows it`() {
        assertEquals(listOf("a.bc", "MMMd", "MMMe", "x.yz"), t.insertColumn(1)!!.grid())
        assertEquals(listOf("abc", "MMd", "MM.", "MMe", "xyz"), t.insertRow(2)!!.grid())
        assertNull(t.insertRow(2, Row(type = RowType.REPEAT)))
    }

    @Test fun `deleting the first row or column of a merged cell keeps its content`() {
        assertEquals(listOf("abc", "MMe", "xyz"), t.deleteRow(1).grid())
        assertEquals(listOf("bc", "Md", "Me", "yz"), t.deleteColumn(0)!!.grid())
    }

    @Test fun `a new column gets an equal share and gives it back`() {
        val more = t.insertColumn(3)!!
        assertEquals(96, more.columns[3])
        assertEquals(listOf(75, 75, 138), more.columns.take(3))
        assertEquals(384, more.columns.sum())
        assertEquals(384, more.deleteColumn(3)!!.columns.sum())
        for ((old, back) in t.columns.zip(more.deleteColumn(3)!!.columns)) assertEquals(old.toFloat(), back.toFloat(), 2f)
        assertNull(Template(paperWidth = 24, columns = listOf(8, 8, 8), rows = emptyList()).insertColumn(0))
    }

    @Test fun `a new column at the edge widens merged cells and looks like the column beside it`() {
        val right = Style(hAlign = HAlign.RIGHT, bold = true)
        val table = Template(
            paperWidth = 384, columns = listOf(192, 192),
            rows = listOf(
                Row(cells = listOf(text(0, "T", colSpan = 2))),
                Row(type = RowType.REPEAT, cells = listOf(text(0, "a"), text(1, "b").copy(style = right))),
            ),
        )
        val last = table.insertColumn(2)!!
        assertEquals(listOf("TTT", "ab."), last.grid())
        assertEquals(Cell(2, style = right), last.rows[1].cells[2])
        assertEquals(listOf("TTT", ".ab"), table.insertColumn(0)!!.grid())

        val indented = table.changeCells(GridRange(1, 1, 1, 1)) { it.copy(style = right.copy(padding = Edges(left = 128, top = 3))) }
        assertEquals(Edges(top = 3), indented.insertColumn(2)!!.rows[1].cells[2].style.padding)
    }

    @Test fun `automatic text gets smaller with more columns, and larger on wider paper`() {
        fun size(paper: Int, columns: Int) = Template(
            paperWidth = paper, margin = DEFAULT_MARGIN, columns = List(columns) { (paper - 64) / columns }, rows = emptyList(),
        ).autoSizeDots
        assertEquals(listOf(28, 28, 28, 23, 20, 18, 16, 16, 16), (1..9).map { size(384, it) })
        assertEquals(listOf(34, 34, 34, 34, 32, 29, 25, 23, 21), (1..9).map { size(576, it) })
    }

    @Test fun `moving never cuts a merged cell`() {
        assertEquals(listOf("bac", "MMd", "MMe", "yxz"), t.moveColumn(0, 1)!!.grid())
        assertNull(t.moveColumn(0, 2))
        assertNull(t.moveRow(0, 1))
        assertEquals(listOf("xyz", "abc"), t.deleteRow(2).deleteRow(1).moveRow(1, 0)!!.grid())
    }

    @Test fun `merge expands over partly selected merges and split undoes it`() {
        val merged = t.merge(GridRange(0, 1, 1, 1))!!
        assertEquals(listOf("aac", "aad", "aae", "xyz"), merged.grid())
        assertEquals(listOf("a.c", "..d", "..e", "xyz"), merged.split(2, 1)!!.grid())
        assertNull(t.merge(GridRange(2, 0, 3, 0)))
        assertNotNull(t.merge(GridRange(3, 0, 3, 2)))
    }

    @Test fun `editing fills blanks but cannot move cells`() {
        val edited = t.split(1, 0)!!.changeCells(GridRange(1, 0, 2, 1)) {
            it.copy(column = 9, colSpan = 5, content = Content.Text("n"))
        }
        assertEquals(listOf("abc", "nnd", "nne", "xyz"), edited.grid())
    }

    @Test fun `paper width and margin rescale columns exactly`() {
        assertEquals(t, t.withPaper(384))
        for (width in listOf(24, 384, 576, 832)) assertEquals(width, t.withPaper(width)!!.columns.sum())
        for (margin in listOf(1, 24, 80)) t.withPaper(384, margin)!!.let {
            assertEquals(384 - 2 * margin, it.columns.sum())
            assertEquals(emptyList<String>(), it.problems())
        }
        assertNull(t.withPaper(16))
        assertNull(t.withPaper(380))
        assertNull(t.withPaper(24, 1))
        assertNull(t.withPaper(384, 81))
    }

    @Test fun `random edits always leave a valid template`() {
        val random = Random(7)
        repeat(300) {
            var now = t.withPaper(384, random.nextInt(0, 81))!!
            repeat(60) { step ->
                val r = random.nextInt(now.rows.size.coerceAtLeast(1))
                val c = random.nextInt(now.columns.size)
                val r2 = random.nextInt(now.rows.size.coerceAtLeast(1))
                val c2 = random.nextInt(now.columns.size)
                val range = GridRange(minOf(r, r2), minOf(c, c2), maxOf(r, r2), maxOf(c, c2))
                val op = random.nextInt(12)
                val next = if (now.rows.isEmpty()) now.insertRow(0) else when (op) {
                    0 -> now.insertColumn(random.nextInt(now.columns.size + 1))
                    1 -> now.deleteColumn(c)
                    2 -> now.moveColumn(c, c2)
                    3 -> now.insertRow(random.nextInt(now.rows.size + 1), Row(type = RowType.entries.random(random)))
                    4 -> now.deleteRow(r)
                    5 -> now.moveRow(r, r2)
                    6, 7 -> now.merge(range)
                    8 -> now.split(r, c)
                    9 -> now.changeCells(range) { it.copy(content = Content.Text("q")) }
                    10 -> now.setRowType(r, RowType.entries.random(random))
                    else -> now.resizeColumn(c, random.nextInt(-50, 700))
                }
                if (next != null) {
                    assertEquals("step $step op $op on ${now.grid()}", emptyList<String>(), next.problems())
                    now = next
                }
            }
        }
    }
}
