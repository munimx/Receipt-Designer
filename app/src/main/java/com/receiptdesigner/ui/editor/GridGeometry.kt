package com.receiptdesigner.ui.editor

import com.receiptdesigner.model.GridRange
import com.receiptdesigner.model.Template
import com.receiptdesigner.render.CellRect
import kotlin.math.abs
import kotlin.math.max

/** "A", "B", ... "Z", "AA". */
fun columnName(index: Int): String =
    (if (index >= 26) columnName(index / 26 - 1) else "") + ('A' + index % 26)

fun rangeName(range: GridRange, lines: Lines? = null): String {
    fun span(first: String, last: String) = if (first == last) first else "$first:$last"
    if (lines == Lines.ROWS) return span("${range.top + 1}", "${range.bottom + 1}")
    if (lines == Lines.COLUMNS) return span(columnName(range.left), columnName(range.right))
    val first = columnName(range.left) + (range.top + 1)
    val last = columnName(range.right) + (range.bottom + 1)
    return span(first, last)
}

/**
 * Where the editor shows each row and column, in dots. Rows lower than [minRow] get that much room so
 * they can be seen and tapped; the part beyond the real height is never drawn as paper.
 * [cells] must come from a render with exactly one item, so each cell has one rectangle.
 */
class GridGeometry(val template: Template, cells: List<CellRect>, minRow: Int) {
    val columnEdges: List<Int> = template.columns.runningFold(0, Int::plus)

    /** Row edges in the printed output. */
    val paperTops = IntArray(template.rows.size + 1)

    /** Row edges in the editor. */
    val tops = IntArray(template.rows.size + 1)

    init {
        val rects = cells.associateBy { it.row to it.column }
        val bottoms = arrayOfNulls<Int>(template.rows.size)
        template.rows.forEachIndexed { r, row ->
            for (cell in row.cells) rects[r to cell.column]?.let { bottoms[r + cell.rowSpan - 1] = it.bottom }
        }
        template.rows.forEachIndexed { r, row ->
            // The height of a row in which no cell ends is its minimum height.
            paperTops[r + 1] = max(paperTops[r], bottoms[r] ?: (paperTops[r] + row.minHeight))
            tops[r + 1] = tops[r] + max(rowHeight(r), minRow)
        }
    }

    val width get() = columnEdges.last()
    val height get() = tops.last()

    /** The height that prints. */
    fun rowHeight(row: Int) = paperTops[row + 1] - paperTops[row]

    fun columnAt(x: Float): Int? = template.columns.indices.firstOrNull { x >= columnEdges[it] && x < columnEdges[it + 1] }

    fun rowAt(y: Float): Int? {
        if (y < 0 || y >= height) return null
        // The last row that starts at or above y.
        var low = 0
        var high = template.rows.size
        while (high - low > 1) {
            val middle = (low + high) / 2
            if (tops[middle] <= y) low = middle else high = middle
        }
        return low
    }

    /** The column whose right edge is closest to [x], if within [reach]. The paper's own edge cannot move. */
    fun columnEdgeAt(x: Float, reach: Float): Int? =
        (0 until template.columns.lastIndex).minByOrNull { abs(columnEdges[it + 1] - x) }
            ?.takeIf { abs(columnEdges[it + 1] - x) <= reach }

    /** The row whose bottom edge is closest to [y], if within [reach]. */
    fun rowEdgeAt(y: Float, reach: Float): Int? =
        template.rows.indices.minByOrNull { abs(tops[it + 1] - y) }?.takeIf { abs(tops[it + 1] - y) <= reach }

    /** The range limited to this grid, or null when the grid has no rows. */
    fun clip(range: GridRange) = template.clip(range)
}

fun Template.clip(range: GridRange): GridRange? {
    if (rows.isEmpty()) return null
    return GridRange(
        range.top.coerceIn(rows.indices), range.left.coerceIn(columns.indices),
        range.bottom.coerceIn(rows.indices), range.right.coerceIn(columns.indices),
    )
}
