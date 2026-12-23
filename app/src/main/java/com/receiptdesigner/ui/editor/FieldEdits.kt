package com.receiptdesigner.ui.editor

import androidx.annotation.StringRes
import com.receiptdesigner.R
import com.receiptdesigner.model.Content
import com.receiptdesigner.model.Field
import com.receiptdesigner.model.FieldType
import com.receiptdesigner.model.PAISA_PER_RUPEE
import com.receiptdesigner.model.RESERVED_KEYS
import com.receiptdesigner.model.Template
import com.receiptdesigner.model.isValidFieldKey
import com.receiptdesigner.model.parseRupees
import java.time.DateTimeException
import java.time.LocalDate

const val ITEM_PREFIX = "item."
private val NUMBER = Regex("-?[0-9]+(\\.[0-9]+)?")

val Field.isItem get() = key.startsWith(ITEM_PREFIX)

/** What is wrong with [key] for a new field, or for the field now called [oldKey]. Null when it is fine. */
@StringRes
fun Template.keyProblem(key: String, oldKey: String?): Int? = when {
    key.removePrefix(ITEM_PREFIX).isEmpty() -> R.string.editor_key_empty
    key in RESERVED_KEYS || key == "item" -> R.string.editor_key_reserved
    !isValidFieldKey(key) -> R.string.editor_key_invalid
    key != oldKey && fields.any { it.key == key } -> R.string.editor_key_taken
    else -> null
}

/** Adds [field], or replaces the one called [oldKey] and follows a new key in every cell. */
fun Template.putField(oldKey: String?, field: Field): Template {
    if (oldKey == null) return copy(fields = fields + field)
    val replaced = copy(fields = fields.map { if (it.key == oldKey) field else it })
    return if (oldKey == field.key) replaced else replaced.mapText { it.replace("{$oldKey}", "{${field.key}}") }
}

/** Number of cells that show the field. */
fun Template.usesOf(key: String): Int = rows.sumOf { row -> row.cells.count { "{$key}" in it.content.typed().orEmpty() } }

/** The text the user typed into this content, or null for a kind that has none. */
fun Content.typed(): String? = when (this) {
    is Content.Text -> text
    is Content.Qr -> value
    is Content.Barcode -> value
    else -> null
}

fun Content.withTyped(text: String): Content = when (this) {
    is Content.Text -> Content.Text(text)
    is Content.Qr -> Content.Qr(text)
    is Content.Barcode -> copy(value = text)
    else -> this
}

private fun Template.mapText(change: (String) -> String) = copy(rows = rows.map { row ->
    row.copy(cells = row.cells.map { cell -> cell.content.typed()?.let { cell.copy(content = cell.content.withTyped(change(it))) } ?: cell })
})

/** Turns a typed default into its stored form, or null if it is not valid for the type. */
fun rawDefault(type: FieldType, typed: String): String? = when {
    typed.isBlank() -> ""
    type == FieldType.TEXT -> typed
    type == FieldType.NUMBER -> typed.trim().takeIf { it.matches(NUMBER) }
    type == FieldType.MONEY -> parseRupees(typed)?.toString()
    else -> typed.takeIf { isIsoDate(it) }
}

fun typedDefault(type: FieldType, raw: String): String {
    val paisa = if (type == FieldType.MONEY) raw.toLongOrNull() else null
    return if (paisa != null && paisa % PAISA_PER_RUPEE == 0L) (paisa / PAISA_PER_RUPEE).toString() else raw
}

private fun isIsoDate(text: String) =
    text.length == 10 && try { LocalDate.parse(text); true } catch (_: DateTimeException) { false }

/** A key made from a label: "Shop name" becomes "shopName". Empty when the label has no Latin letters. */
fun suggestKey(label: String): String {
    val words = Regex("[A-Za-z0-9]+").findAll(label).map { it.value }.toList().dropWhile { !it[0].isLetter() }
    return words.mapIndexed { i, word -> if (i == 0) word.replaceFirstChar(Char::lowercase) else word.replaceFirstChar(Char::uppercase) }
        .joinToString("").take(40)
}
