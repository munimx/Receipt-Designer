package com.receiptdesigner.render

import android.content.res.AssetManager
import android.util.LruCache
import com.receiptdesigner.model.AUTO_SIZE
import com.receiptdesigner.model.Cell
import com.receiptdesigner.model.Content
import com.receiptdesigner.model.HAlign
import com.receiptdesigner.model.Item
import com.receiptdesigner.model.Overflow
import com.receiptdesigner.model.ReceiptData
import com.receiptdesigner.model.RowType
import com.receiptdesigner.model.Style
import com.receiptdesigner.model.Template
import com.receiptdesigner.model.VAlign
import kotlin.math.max
import kotlin.math.min

enum class WarningKind(val blocksPrinting: Boolean) {
    /** Text was cut at the cell edge (overflow = clip). */
    CLIPPED(false),
    /** A character is in none of the bundled fonts. [RenderWarning.detail] is the character. */
    UNSUPPORTED_CHARACTER(false),
    /** A placeholder names no known field. [RenderWarning.detail] is the key. */
    UNKNOWN_FIELD(true),
    /** [RenderWarning.detail] is the field label. */
    MISSING_REQUIRED(true),
    /** The cell is too small to show its content even at the smallest size. */
    DOES_NOT_FIT(true),
    CODE_DOES_NOT_FIT(true),
    /** The value cannot be encoded in this barcode format or QR. */
    CODE_INVALID(true),
    IMAGE_UNREADABLE(true),
    /** A raw value is not valid for its type, or a total overflowed. */
    INVALID_VALUE(true),
    /** Row spans, heights or the whole receipt exceed what can be printed. */
    TOO_TALL(true),
}

/** [row] indexes Template.rows and [column] the cell's first column; both null for the whole receipt. */
data class RenderWarning(val kind: WarningKind, val row: Int? = null, val column: Int? = null, val detail: String = "")

/** Pixel rectangle of a template cell in the output; repeat rows yield one per item. */
data class CellRect(val row: Int, val column: Int, val left: Int, val top: Int, val right: Int, val bottom: Int)

class RenderResult(
    val bitmap: MonoBitmap,
    val warnings: List<RenderWarning>,
    val cells: List<CellRect>,
) {
    val canPrint: Boolean get() = warnings.none { it.kind.blocksPrinting }
}

/** Taller receipts are refused: 30000 dots is almost 4 metres of paper. */
internal const val MAX_HEIGHT = 30_000
private const val CACHE_BYTES = 8 * 1024 * 1024

/** Pure apart from reading the bundled fonts once. Thread-safe. */
class Renderer(private val assets: AssetManager) {
    private val fonts = Fonts(assets)

    /** Finished cell contents, so that an edit redraws only what it changed. */
    private val blocks = object : LruCache<BlockKey, Block>(CACHE_BYTES) {
        override fun sizeOf(key: BlockKey, value: Block) = value.bits.bits.size + 1024
    }

    /** [content] has its placeholders filled in already. */
    private data class BlockKey(val content: Content, val style: Style, val width: Int, val amount: Boolean)

    private class Placed(val row: Int, val cell: Cell, val left: Int, val right: Int, val top: Int, val block: Block) {
        var bottom = 0
        val needed = block.bits.height + cell.style.run { padding.top + padding.bottom + borders.top + borders.bottom }
    }

    fun render(template: Template, data: ReceiptData): RenderResult {
        val warnings = LinkedHashSet<RenderWarning>()
        val values = Values(template, data)
        val edges = template.columns.runningFold(template.margin, Int::plus)
        val placed = mutableListOf<Placed>()
        /** Cells whose last row is still to come. */
        val open = mutableListOf<Placed>()
        var y = template.margin

        rows@ for ((r, row) in template.rows.withIndex()) {
            for (item in if (row.type == RowType.REPEAT) data.items else listOf(null)) {
                if (y > MAX_HEIGHT) break@rows
                for (cell in row.cells) {
                    val left = edges[cell.column]
                    val right = edges[cell.column + cell.colSpan]
                    val warn: Warn = { kind, detail -> warnings += RenderWarning(kind, r, cell.column, detail) }
                    open += Placed(r, cell, left, right, y, block(cell, right - left, values, item, template.autoSizeDots, warn))
                }
                val ending = open.filter { it.row + it.cell.rowSpan - 1 == r }
                y += max(row.minHeight, ending.maxOfOrNull { it.top + it.needed - y } ?: 0)
                ending.forEach { it.bottom = y }
                open -= ending.toSet()
                placed += ending
            }
        }
        if (y > template.margin) y += template.margin else y = 0 // an empty receipt has no height
        open.forEach { it.bottom = y } // only when the receipt was cut short
        placed += open
        values.reportUnplacedMissing { kind, detail -> warnings += RenderWarning(kind, detail = detail) }
        if (y > MAX_HEIGHT) warnings += RenderWarning(WarningKind.TOO_TALL)

        val page = MonoBitmap(template.paperWidth, min(y, MAX_HEIGHT))
        val shown = placed.filter { it.top <= page.height }
        shown.forEach { page.draw(it) }
        return RenderResult(page, warnings.toList(), shown.map {
            CellRect(it.row, it.cell.column, it.left, it.top, it.right, min(it.bottom, page.height))
        })
    }

    private fun block(cell: Cell, cellWidth: Int, values: Values, item: Item?, autoSize: Int, warn: Warn): Block {
        val style = cell.style.run { if (sizeDots == AUTO_SIZE) copy(sizeDots = autoSize) else this }
        val width = cellWidth - style.run { padding.left + padding.right + borders.left + borders.right }
        val content = when (val c = cell.content) {
            is Content.Text -> Content.Text(values.expand(c.text, item, isolate = true, warn))
            is Content.Qr -> Content.Qr(values.expand(c.value, item, isolate = false, warn))
            is Content.Barcode -> c.copy(value = values.expand(c.value, item, isolate = false, warn))
            else -> c
        }
        if (width < 0 || width == 0 && content != Content.Empty) {
            warn(WarningKind.DOES_NOT_FIT, "")
            return Block.EMPTY
        }
        val code = (content as? Content.Qr)?.value ?: (content as? Content.Barcode)?.value
        if (code == "") {
            // Nothing typed into the template is a mistake; an optional field left empty is not.
            if (cell.content == content) warn(WarningKind.CODE_INVALID, "")
            return Block.EMPTY
        }
        // R6: amounts are never clipped, and shrink before they wrap.
        val amount = cell.content is Content.Text && values.isAmount(cell.content.text)
        val clipped = amount && style.overflow == Overflow.CLIP
        val key = BlockKey(content, if (clipped) style.copy(overflow = Overflow.SHRINK) else style, width, amount)
        val block = blocks.get(key) ?: make(key).also { blocks.put(key, it) }
        block.warnings.forEach { (kind, detail) -> warn(kind, detail) }
        return block
    }

    private fun make(key: BlockKey): Block = when (val content = key.content) {
        Content.Empty -> Block.EMPTY
        is Content.Text -> TextLayout(fonts, key.style, key.width, keepNumbers = key.amount).layout(content.text)
        is Content.Image -> imageBlock(content.png, key.width)
        is Content.Qr -> qrBlock(content.value, key.width)
        is Content.Barcode -> barcodeBlock(content, key.width)
        is Content.Line -> lineBlock(content, key.width)
        is Content.PixelArt -> pixelArtBlock(content, key.width)
    }

    private fun MonoBitmap.draw(placed: Placed) {
        val style = placed.cell.style
        val (left, top, right, bottom) = style.borders
        val cell = Box(placed.left, placed.top, placed.right, placed.bottom).intersect(box)
        // Scanners need dark bars on a light ground.
        val invert = style.invert && placed.cell.content !is Content.Qr && placed.cell.content !is Content.Barcode
        if (invert) {
            fill(cell.left, cell.top, cell.right, cell.bottom)
        } else {
            fill(placed.left, placed.top, placed.left + left, placed.bottom, cell)
            fill(placed.left, placed.top, placed.right, placed.top + top, cell)
            fill(placed.right - right, placed.top, placed.right, placed.bottom, cell)
            fill(placed.left, placed.bottom - bottom, placed.right, placed.bottom, cell)
        }

        val content = Box(
            placed.left + left + style.padding.left, placed.top + top + style.padding.top,
            placed.right - right - style.padding.right, placed.bottom - bottom - style.padding.bottom,
        )
        val bits = placed.block.bits
        val freeWidth = content.right - content.left - bits.width
        val freeHeight = content.bottom - content.top - bits.height
        val x = when (style.hAlign) {
            HAlign.LEFT -> 0
            HAlign.CENTER -> max(0, freeWidth / 2)
            HAlign.RIGHT -> max(0, freeWidth)
        }
        val y = when (style.vAlign) {
            VAlign.TOP -> 0
            VAlign.MIDDLE -> freeHeight / 2
            VAlign.BOTTOM -> freeHeight
        }
        draw(bits, content.left + x, content.top + y, black = !invert, clip = content.intersect(cell))
    }
}
