package com.receiptdesigner.ui.screens

import androidx.annotation.StringRes
import com.receiptdesigner.R
import com.receiptdesigner.model.Content
import com.receiptdesigner.model.Field
import com.receiptdesigner.model.FieldType
import com.receiptdesigner.model.PAISA_PER_RUPEE
import com.receiptdesigner.model.ReceiptData
import com.receiptdesigner.model.RowType
import com.receiptdesigner.model.Template
import com.receiptdesigner.model.parseRupees
import java.time.DateTimeException
import java.time.LocalDate

/** Keeps every typed amount far inside a Long. */
private const val MAX_AMOUNT_CHARS = 15
private val DIGITS = Regex("[0-9]+")
private val DECIMAL = Regex("-?[0-9]+(\\.[0-9]+)?")

const val ITEM_NAME = "item.name"
const val ITEM_QTY = "item.qty"
const val ITEM_PRICE = "item.price"

/**
 * The half-typed item lives in the draft with everything else, under its "item." keys, so it survives
 * too. This key, which no field can have, holds its position in the list, or -1 for a new one.
 */
const val EDITING = "item"

fun isItemKey(key: String) = key == EDITING || key.startsWith("item.")

fun Template.receiptFields() = fields.filterNot { isItemKey(it.key) }

fun Template.itemFields() = listOf(
    Field(ITEM_NAME, required = true),
    Field(ITEM_QTY, type = FieldType.NUMBER, required = true),
    Field(ITEM_PRICE, type = FieldType.MONEY, required = true),
) + fields.filter { isItemKey(it.key) }

fun Template.usesItems(): Boolean = fields.any { isItemKey(it.key) } || rows.any { row ->
    row.type == RowType.REPEAT || row.cells.any { cell ->
        val text = when (val content = cell.content) {
            is Content.Text -> content.text
            is Content.Qr -> content.value
            is Content.Barcode -> content.value
            else -> ""
        }
        "{item." in text || "{subtotal}" in text
    }
}

/** An absent key would mean "use the default" and an empty string "left empty", so every key is set. */
fun Template.withDefaults(data: ReceiptData) =
    data.copy(values = receiptFields().associate { it.key to it.default } + data.values)

/** Without the half-typed item, and without values of fields the template no longer has. */
fun Template.printable(data: ReceiptData): ReceiptData {
    val keys = receiptFields().map { it.key }.toSet()
    return data.copy(values = data.values.filterKeys { it in keys })
}

/** What a field shows for its raw value. Amounts that are not whole rupees show as they were typed. */
fun Field.shown(raw: String): String {
    if (type != FieldType.MONEY || !raw.matches(DIGITS)) return raw
    val paisa = raw.toLongOrNull() ?: return raw
    val rupees = (paisa / PAISA_PER_RUPEE).toString()
    val rest = paisa % PAISA_PER_RUPEE
    return if (rest == 0L) rupees else "$rupees." + rest.toString().padStart(2, '0')
}

/** The raw value for typed text, or null when the text is too long to accept. */
fun Field.raw(typed: String, maxText: Int): String? = when {
    type == FieldType.MONEY && typed.length > MAX_AMOUNT_CHARS -> null
    type == FieldType.MONEY -> parseRupees(typed)?.toString() ?: typed
    key == ITEM_QTY && typed.length > 9 -> null
    typed.length > maxText -> null
    else -> typed
}

@StringRes
fun Field.error(raw: String): Int? = when {
    raw.isBlank() -> if (required) R.string.screens_error_required else null
    key == ITEM_QTY -> if (raw.matches(DIGITS) && (raw.toLongOrNull() ?: 0) >= 1) null else R.string.screens_error_quantity
    else -> when (type) {
        FieldType.TEXT -> null
        FieldType.NUMBER -> if (raw.matches(DECIMAL)) null else R.string.screens_error_number
        FieldType.MONEY ->
            if (raw.matches(DIGITS) && raw.toLongOrNull()?.rem(PAISA_PER_RUPEE) == 0L) null else R.string.screens_error_money
        FieldType.DATE -> if (parseDate(raw) != null) null else R.string.screens_error_date
    }
}

fun parseDate(iso: String): LocalDate? = try { LocalDate.parse(iso) } catch (_: DateTimeException) { null }
