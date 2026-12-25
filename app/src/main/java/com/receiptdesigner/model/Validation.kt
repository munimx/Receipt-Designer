package com.receiptdesigner.model

import java.util.Base64

object Limits {
    const val MAX_PAPER_WIDTH = 1200
    const val MAX_MARGIN = 80
    const val MAX_ROWS = 500
    const val MAX_FIELDS = 200
    const val MAX_TEXT = 4_000
    const val MAX_ROW_HEIGHT = 4_000
    const val MAX_SIZE_DOTS = 400
    const val MIN_SIZE_DOTS = 6
    const val MAX_PIXEL_SIDE = 1200
    /** Base64 characters of one stored image. */
    const val MAX_IMAGE_CHARS = 2_000_000
    const val MAX_IMPORT_BYTES = 8 * 1024 * 1024
}

private val FIELD_KEY = Regex("(item\\.)?[A-Za-z][A-Za-z0-9_]*")
val RESERVED_KEYS = setOf(
    "subtotal", "date", "time", "receiptNo", "item.name", "item.qty", "item.price", "item.total",
)

fun isValidFieldKey(key: String): Boolean = key.matches(FIELD_KEY) && key !in RESERVED_KEYS && key != "item"

/** Reasons this template cannot be used; empty when valid. Editor operations must keep it empty. */
fun Template.problems(): List<String> = buildList {
    if (paperWidth !in 8..Limits.MAX_PAPER_WIDTH || paperWidth % 8 != 0) {
        add("Paper width must be a multiple of 8, up to ${Limits.MAX_PAPER_WIDTH} dots.")
    }
    if (margin !in 0..Limits.MAX_MARGIN) add("The margin can be at most ${Limits.MAX_MARGIN} dots.")
    if (columns.isEmpty() || columns.any { it !in MIN_COLUMN_WIDTH..Limits.MAX_PAPER_WIDTH }) {
        add("Every column must be at least $MIN_COLUMN_WIDTH dots wide.")
    } else if (columns.sumOf { it.toLong() } != contentWidth.toLong()) {
        add("Column widths must add up to the paper width without its margins.")
    }
    if (rows.size > Limits.MAX_ROWS) add("A template can have at most ${Limits.MAX_ROWS} rows.")
    if (rows.map { it.id }.toSet().size != rows.size) add("Two rows have the same id.")
    if (fields.size > Limits.MAX_FIELDS) add("A template can have at most ${Limits.MAX_FIELDS} fields.")
    if (fields.map { it.key }.toSet().size != fields.size) add("Two fields have the same key.")
    fields.firstOrNull { !isValidFieldKey(it.key) }?.let { add("\"${it.key.take(40)}\" is not a valid field key.") }
    if (isNotEmpty()) return@buildList

    val taken = Array(rows.size) { BooleanArray(columns.size) }
    rows.forEachIndexed { r, row ->
        if (row.minHeight !in 0..Limits.MAX_ROW_HEIGHT) add("Row ${r + 1} has an invalid height.")
        for (cell in row.cells) {
            val where = "Row ${r + 1}, column ${cell.column + 1}"
            // Compare by subtraction so huge spans in a hostile file cannot overflow.
            if (cell.column !in columns.indices || cell.colSpan !in 1..columns.size - cell.column ||
                cell.rowSpan !in 1..rows.size - r
            ) {
                add("$where reaches outside the grid."); continue
            }
            val spanned = r until r + cell.rowSpan
            if (cell.rowSpan > 1 && spanned.any { rows[it].type == RowType.REPEAT }) {
                add("$where is merged across a repeating row.")
            }
            for (y in spanned) for (x in cell.column until cell.column + cell.colSpan) {
                if (taken[y][x]) { add("$where overlaps another cell."); return@buildList }
                taken[y][x] = true
            }
            cell.style.problem()?.let { add("$where: $it") }
            cell.content.problem()?.let { add("$where: $it") }
        }
    }
}

private fun Style.problem(): String? = when {
    sizeDots != AUTO_SIZE && sizeDots !in Limits.MIN_SIZE_DOTS..Limits.MAX_SIZE_DOTS ||
        minSizeDots !in Limits.MIN_SIZE_DOTS..Limits.MAX_SIZE_DOTS -> "text size is out of range."
    listOf(padding, borders).any { e ->
        listOf(e.left, e.top, e.right, e.bottom).any { it !in 0..Limits.MAX_PAPER_WIDTH }
    } -> "padding or border is out of range."
    else -> null
}

private fun Content.problem(): String? = when (this) {
    Content.Empty -> null
    is Content.Text -> "text is too long.".takeIf { text.length > Limits.MAX_TEXT }
    is Content.Qr -> "QR text is too long.".takeIf { value.length > Limits.MAX_TEXT }
    is Content.Barcode -> "barcode is out of range."
        .takeIf { value.length > Limits.MAX_TEXT || height !in 8..Limits.MAX_ROW_HEIGHT }
    is Content.Line -> "line thickness is out of range.".takeIf { thickness !in 1..Limits.MAX_SIZE_DOTS }
    is Content.Image -> "image is too large.".takeIf { png.length > Limits.MAX_IMAGE_CHARS }
    is Content.PixelArt -> "pixel art is damaged.".takeIf {
        width !in 1..Limits.MAX_PIXEL_SIDE || height !in 1..Limits.MAX_PIXEL_SIDE ||
            decodedSize(bits) != (width + 7) / 8 * height
    }
}

private fun decodedSize(base64: String): Int =
    try { Base64.getDecoder().decode(base64).size } catch (_: IllegalArgumentException) { -1 }
