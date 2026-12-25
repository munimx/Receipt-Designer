package com.receiptdesigner.model

/*
 * Every grid operation of the editor. Each returns a valid template, or null when the operation is
 * not possible (for example it would cut a merged cell in half).
 */

/** Grid slots from [top] to [bottom] and [left] to [right], all inclusive. */
data class GridRange(val top: Int, val left: Int, val bottom: Int, val right: Int) {
    fun contains(row: Int, column: Int) = row in top..bottom && column in left..right
}

fun Template.rangeOf(row: Int, cell: Cell) =
    GridRange(row, cell.column, row + cell.rowSpan - 1, cell.column + cell.colSpan - 1)

/** The cell covering a slot with the row it starts in, or null for a blank slot. */
fun Template.cellAt(row: Int, column: Int): Pair<Int, Cell>? {
    for (r in row downTo 0) rows[r].cells.forEach { if (rangeOf(r, it).contains(row, column)) return r to it }
    return null
}

/** Grows a range until it cuts no merged cell. */
fun Template.expand(range: GridRange): GridRange {
    var result = range
    while (true) {
        var next = result
        for (r in result.top..result.bottom) for (c in result.left..result.right) {
            val (start, cell) = cellAt(r, c) ?: continue
            val covered = rangeOf(start, cell)
            next = GridRange(
                minOf(next.top, covered.top), minOf(next.left, covered.left),
                maxOf(next.bottom, covered.bottom), maxOf(next.right, covered.right),
            )
        }
        if (next == result) return result
        result = next
    }
}

/** Sets a column's width, taking the dots from its neighbour (R1). The width is limited to what fits. */
fun Template.resizeColumn(index: Int, width: Int): Template? {
    if (columns.size < 2) return null
    val neighbour = if (index < columns.lastIndex) index + 1 else index - 1
    val both = columns[index] + columns[neighbour]
    val new = width.coerceIn(MIN_COLUMN_WIDTH, both - MIN_COLUMN_WIDTH)
    return copy(columns = columns.toMutableList().also { it[index] = new; it[neighbour] = both - new })
}

/**
 * Inserts a column before [at] with an equal share of the paper, taken from all others in proportion. At the edge
 * of the grid, merged cells there grow over it. Its cells look like those beside it. Null if there is no room.
 */
fun Template.insertColumn(at: Int): Template? {
    if (contentWidth < (columns.size + 1) * MIN_COLUMN_WIDTH) return null
    val width = contentWidth / (columns.size + 1)
    val beside = if (at > 0) at - 1 else 0
    fun blankLike(twin: Cell) = twin.copy(
        column = at, content = Content.Empty,
        // The new column can be narrower than the padding.
        style = twin.style.run {
            if (padding.left + padding.right + borders.left + borders.right < width) this
            else copy(padding = padding.copy(left = 0, right = 0))
        },
    )
    return copy(
        columns = columns.scaledTo(contentWidth - width).toMutableList().also { it.add(at, width) },
        rows = rows.map { row ->
            val twin = row.cells.find { it.column == beside && it.colSpan == 1 && it.rowSpan == 1 }
            val moved = row.cells.map { cell ->
                val end = cell.column + cell.colSpan
                when {
                    cell.colSpan > 1 && (at in cell.column + 1 until end || at == end && at == columns.size || at == 0 && cell.column == 0) ->
                        cell.copy(colSpan = cell.colSpan + 1)
                    cell.column >= at -> cell.copy(column = cell.column + 1)
                    else -> cell
                }
            }
            row.copy(cells = (moved + listOfNotNull(twin?.let(::blankLike))).sortedBy { it.column })
        },
    )
}

/** Deletes a column; the others share its width in proportion. */
fun Template.deleteColumn(index: Int): Template? {
    if (columns.size < 2) return null
    return copy(
        columns = columns.filterIndexed { c, _ -> c != index }.scaledTo(contentWidth),
        rows = mapCells { cell ->
            when {
                cell.column > index -> cell.copy(column = cell.column - 1)
                cell.column + cell.colSpan <= index -> cell
                cell.colSpan > 1 -> cell.copy(colSpan = cell.colSpan - 1)
                else -> null
            }
        },
    )
}

fun Template.moveColumn(from: Int, to: Int): Template? {
    if (to !in columns.indices) return null
    val moved = minOf(from, to)..maxOf(from, to)
    // A merged cell may stay only if all the movement happens inside it.
    fun movable(cell: Cell): Boolean {
        val span = cell.column until cell.column + cell.colSpan
        return cell.colSpan == 1 || span.last < moved.first || span.first > moved.last ||
            (moved.first >= span.first && moved.last <= span.last)
    }
    if (rows.any { row -> !row.cells.all(::movable) }) return null
    val order = columns.indices.toMutableList().also { it.add(to, it.removeAt(from)) }
    return copy(
        columns = order.map { columns[it] },
        rows = mapCells { if (it.colSpan == 1) it.copy(column = order.indexOf(it.column)) else it },
    )
}

/** Inserts [row] before [at]. Merged cells that cross the gap grow over it. */
fun Template.insertRow(at: Int, row: Row = Row()): Template? {
    val crossing = at in rows.indices && at > 0 && columns.indices.any { c ->
        cellAt(at, c)?.let { (start, _) -> start < at } == true
    }
    if (crossing && (row.type == RowType.REPEAT || row.cells.isNotEmpty())) return null
    if (rows.size >= Limits.MAX_ROWS) return null
    val grown = rows.mapIndexed { r, old ->
        old.copy(cells = old.cells.map { if (r < at && r + it.rowSpan > at) it.copy(rowSpan = it.rowSpan + 1) else it })
    }
    return copy(rows = grown.toMutableList().also { it.add(at, row) })
}

/** Deletes a row. A merged cell that starts there keeps its content and moves down one row. */
fun Template.deleteRow(index: Int): Template {
    val result = rows.mapIndexed { r, row ->
        when {
            r < index -> row.copy(cells = row.cells.map {
                if (r + it.rowSpan > index) it.copy(rowSpan = it.rowSpan - 1) else it
            })
            r == index + 1 -> {
                val orphans = rows[index].cells.filter { it.rowSpan > 1 }.map { it.copy(rowSpan = it.rowSpan - 1) }
                row.copy(cells = (row.cells + orphans).sortedBy { it.column })
            }
            else -> row
        }
    }
    return copy(rows = result.filterIndexed { r, _ -> r != index })
}

fun Template.moveRow(from: Int, to: Int): Template? {
    if (to !in rows.indices) return null
    val moved = minOf(from, to)..maxOf(from, to)
    val cutsMerge = rows.withIndex().any { (r, row) -> row.cells.any { it.rowSpan > 1 && r <= moved.last && r + it.rowSpan > moved.first } }
    if (cutsMerge) return null
    return copy(rows = rows.toMutableList().also { it.add(to, it.removeAt(from)) })
}

fun Template.setRowHeight(index: Int, minHeight: Int): Template =
    updateRow(index) { it.copy(minHeight = minHeight.coerceIn(0, Limits.MAX_ROW_HEIGHT)) }

fun Template.setRowType(index: Int, type: RowType): Template? {
    val merged = columns.indices.any { c -> cellAt(index, c)?.second?.let { it.rowSpan > 1 } == true }
    return if (type == RowType.REPEAT && merged) null else updateRow(index) { it.copy(type = type) }
}

/** Merges the range into one cell that keeps the first non-empty content, reading order. */
fun Template.merge(range: GridRange): Template? {
    val area = expand(range)
    if (area.top == area.bottom && area.left == area.right) return null
    if (area.top != area.bottom && (area.top..area.bottom).any { rows[it].type == RowType.REPEAT }) return null
    val inside = (area.top..area.bottom).flatMap { r -> rows[r].cells.filter { area.contains(r, it.column) }.sortedBy { it.column } }
    val source = inside.firstOrNull { it.content != Content.Empty } ?: inside.firstOrNull() ?: Cell(area.left)
    val merged = source.copy(
        column = area.left, colSpan = area.right - area.left + 1, rowSpan = area.bottom - area.top + 1,
    )
    return copy(rows = rows.mapIndexed { r, row ->
        val kept = row.cells.filterNot { area.contains(r, it.column) }
        row.copy(cells = if (r == area.top) (kept + merged).sortedBy { it.column } else kept)
    })
}

/** Splits the merged cell covering a slot. Its content stays in the top left cell. */
fun Template.split(row: Int, column: Int): Template? {
    val (start, cell) = cellAt(row, column) ?: return null
    if (cell.colSpan == 1 && cell.rowSpan == 1) return null
    return updateRow(start) { r -> r.copy(cells = r.cells.map { if (it === cell) it.copy(colSpan = 1, rowSpan = 1) else it }) }
}

/** Rescales columns to a new paper width and margin, or null when the columns cannot fit. */
fun Template.withPaper(width: Int, margin: Int = this.margin): Template? {
    if (width % 8 != 0 || width > Limits.MAX_PAPER_WIDTH || margin !in 0..Limits.MAX_MARGIN) return null
    if (width - 2 * margin < columns.size * MIN_COLUMN_WIDTH) return null
    return copy(paperWidth = width, margin = margin, columns = columns.scaledTo(width - 2 * margin))
}

/** Every column keeps the minimum; what is above it grows or shrinks in proportion. */
private fun List<Int>.scaledTo(width: Int): List<Int> {
    val spare = width - size * MIN_COLUMN_WIDTH
    // All at the minimum: equal shares.
    val shares = map { it - MIN_COLUMN_WIDTH }.let { old -> if (old.sum() == 0) old.map { 1 } else old }
    val edges = shares.runningFold(0L, Long::plus).map { (spare * it / shares.sum()).toInt() }
    return edges.zipWithNext { left, right -> MIN_COLUMN_WIDTH + right - left }
}

private fun Template.updateRow(index: Int, change: (Row) -> Row) =
    copy(rows = rows.mapIndexed { r, row -> if (r == index) change(row) else row })

private fun Template.mapCells(change: (Cell) -> Cell?) =
    rows.map { row -> row.copy(cells = row.cells.mapNotNull(change)) }
