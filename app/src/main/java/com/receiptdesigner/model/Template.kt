package com.receiptdesigner.model

import java.util.UUID
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

const val SCHEMA_VERSION = 3
const val MIN_COLUMN_WIDTH = 8

/** 4 mm. */
const val DEFAULT_MARGIN = 32

/** A [Style.sizeDots] that follows [Template.autoSizeDots]. */
const val AUTO_SIZE = 0

fun newId(): String = UUID.randomUUID().toString()

/** All sizes are integers in printer dots (203 dpi). */
@Serializable
data class Template(
    val id: String = newId(),
    val name: String = "",
    val schemaVersion: Int = SCHEMA_VERSION,
    val paperWidth: Int,
    /** Blank dots on all four sides of the receipt. */
    val margin: Int = 0,
    /** Column widths. Always sum to [contentWidth]. */
    val columns: List<Int>,
    val rows: List<Row>,
    /** Keys starting with "item." describe extra per-item fields; all others are receipt fields. */
    val fields: List<Field> = emptyList(),
) {
    val contentWidth: Int get() = paperWidth - 2 * margin

    /**
     * The size of text that has none of its own: the more columns share the paper, the smaller. Up to three
     * columns get 32 letters of the receipt font on a line, and each further one makes room for 6 more.
     */
    val autoSizeDots: Int get() {
        val letters = 32 + 6 * (columns.size - 3).coerceAtLeast(0)
        return (contentWidth * 1000 / (RECEIPT_LETTER * letters)).coerceIn(16, 34)
    }
}

/** Width of a letter of [FontId.RECEIPT] in thousandths of the size. */
private const val RECEIPT_LETTER = 353

@Serializable
enum class RowType {
    @SerialName("static") STATIC,
    @SerialName("repeat") REPEAT,
}

@Serializable
data class Row(
    val id: String = newId(),
    val type: RowType = RowType.STATIC,
    val minHeight: Int = 0,
    /** Grid slots with no cell are blank. Slots covered by another cell's span have no cell. */
    val cells: List<Cell> = emptyList(),
)

@Serializable
data class Cell(
    val column: Int,
    val colSpan: Int = 1,
    val rowSpan: Int = 1,
    val content: Content = Content.Empty,
    val style: Style = Style(),
)

/** JSON form is an object with one key naming the type, e.g. {"text": "{shop}"}; {} is empty. */
@Serializable(with = ContentSerializer::class)
sealed interface Content {
    data object Empty : Content

    /** May contain {placeholders}. */
    data class Text(val text: String) : Content

    /** [png] is a base64 PNG, already limited in size on import. */
    @Serializable
    data class Image(val png: String) : Content

    /** May contain {placeholders}. */
    data class Qr(val value: String) : Content

    /** [value] may contain {placeholders}. [height] is the bar height. */
    @Serializable
    data class Barcode(
        val value: String,
        val format: BarcodeFormat = BarcodeFormat.CODE_128,
        val height: Int = 64,
    ) : Content

    /** Horizontal rule across the cell. */
    @Serializable
    data class Line(val thickness: Int = 2, val dashed: Boolean = false) : Content

    /** [bits] is base64 of rows packed 8 dots per byte, most significant bit first, 1 = black. */
    @Serializable
    data class PixelArt(val width: Int, val height: Int, val bits: String) : Content
}

@Serializable
enum class BarcodeFormat { CODE_128, CODE_39, EAN_13, EAN_8, UPC_A, ITF }

@Serializable
enum class FontId {
    /** Narrow, with letters of equal width: 12 dots each at size 34, so 32 on a 58 mm line. */
    @SerialName("receipt") RECEIPT,
    @SerialName("sans") SANS,
    @SerialName("mono") MONO,
    @SerialName("nastaliq") NASTALIQ,
}

@Serializable
enum class HAlign {
    @SerialName("left") LEFT,
    @SerialName("center") CENTER,
    @SerialName("right") RIGHT,
}

@Serializable
enum class VAlign {
    @SerialName("top") TOP,
    @SerialName("middle") MIDDLE,
    @SerialName("bottom") BOTTOM,
}

@Serializable
enum class Overflow {
    @SerialName("wrap") WRAP,
    @SerialName("shrink") SHRINK,
    @SerialName("clip") CLIP,
}

/** Four edge sizes in dots. */
@Serializable
data class Edges(val left: Int = 0, val top: Int = 0, val right: Int = 0, val bottom: Int = 0)

@Serializable
data class Style(
    // Files leave out what equals these defaults: a change needs a new SCHEMA_VERSION and a migration.
    val font: FontId = FontId.RECEIPT,
    val sizeDots: Int = AUTO_SIZE,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    /** White on black. */
    val invert: Boolean = false,
    val hAlign: HAlign = HAlign.LEFT,
    val vAlign: VAlign = VAlign.TOP,
    val padding: Edges = Edges(),
    /** Border thickness per edge, drawn inside the cell rectangle. */
    val borders: Edges = Edges(),
    val overflow: Overflow = Overflow.WRAP,
    /** Smallest size that shrinking may reach. */
    val minSizeDots: Int = 16,
)

@Serializable
enum class FieldType {
    @SerialName("text") TEXT,
    @SerialName("number") NUMBER,
    @SerialName("money") MONEY,
    @SerialName("date") DATE,
}

@Serializable
data class Field(
    val key: String,
    val label: String = key,
    val type: FieldType = FieldType.TEXT,
    /** Raw value, in the same form as [ReceiptData.values]. */
    val default: String = "",
    val required: Boolean = false,
)
