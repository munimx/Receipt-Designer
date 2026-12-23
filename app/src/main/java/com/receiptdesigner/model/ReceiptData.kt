package com.receiptdesigner.model

import kotlinx.serialization.Serializable

/**
 * Everything a render needs besides the template. Date, time and number are passed in, never read
 * from the clock, so the same input always gives the same bitmap (R7).
 */
@Serializable
data class ReceiptData(
    /** Raw values by field key. Money is integer paisa as digits; date is ISO yyyy-MM-dd. */
    val values: Map<String, String> = emptyMap(),
    val items: List<Item> = emptyList(),
    /** ISO yyyy-MM-dd. */
    val date: String = "",
    /** HH:mm. */
    val time: String = "",
    val receiptNo: String = "",
)

@Serializable
data class Item(
    val name: String = "",
    val qty: Long = 1,
    /** Unit price in paisa. */
    val price: Long = 0,
    /** Raw values of user-defined item fields, keyed without the "item." prefix. */
    val extra: Map<String, String> = emptyMap(),
) {
    /** Null when the product does not fit in a Long. */
    val total: Long? get() = multiplyOrNull(qty, price)
}

val ReceiptData.subtotal: Long?
    get() = items.fold(0L as Long?) { sum, item ->
        val total = item.total
        if (sum == null || total == null) null
        else try { Math.addExact(sum, total) } catch (_: ArithmeticException) { null }
    }

private fun multiplyOrNull(a: Long, b: Long): Long? =
    try { Math.multiplyExact(a, b) } catch (_: ArithmeticException) { null }

/**
 * Keeps a half-filled receipt meaning the same after its template was edited from [old] to [new]:
 * values follow a renamed key, a changed type (500 stays 500 between number and money) and a
 * corrected default that was not typed over. Items already in the list get the default of a new field.
 */
fun ReceiptData.follow(old: Template, new: Template): ReceiptData {
    if (old.fields == new.fields) return this
    val before = new.fields.withIndex().associate { (i, field) ->
        // A renamed field keeps its place in the list.
        val renamed = old.fields.getOrNull(i)?.takeIf { was ->
            old.fields.size == new.fields.size && was.isItem == field.isItem &&
                new.fields.none { it.key == was.key } && old.fields.none { it.key == field.key }
        }
        field to (old.fields.find { it.key == field.key } ?: renamed)
    }
    fun Field.convert(raw: String, was: Field): String {
        if (type == was.type) return raw
        val typed = was.shown(raw)
        return if (type == FieldType.MONEY) parseRupees(typed)?.toString() ?: typed else typed
    }

    val next = values.toMutableMap()
    val editingItem = values.keys.any { it.startsWith(ITEM_PREFIX) }
    for ((field, was) in before) {
        val raw = was?.let { values[it.key] }
        if (was != null && was.key != field.key) next -= was.key
        if (raw != null) next[field.key] = if (raw == was.default) field.default else field.convert(raw, was)
        else if (field.isItem && editingItem) next[field.key] = field.default
    }
    return copy(values = next, items = items.map { item ->
        val extra = item.extra.toMutableMap()
        for ((field, was) in before) if (field.isItem) {
            val raw = was?.let { item.extra[it.key.removePrefix(ITEM_PREFIX)] }
            if (was != null && was.key != field.key) extra -= was.key.removePrefix(ITEM_PREFIX)
            extra[field.key.removePrefix(ITEM_PREFIX)] = if (raw == null) field.default else field.convert(raw, was)
        }
        item.copy(extra = extra)
    })
}

private const val ITEM_PREFIX = "item."
private val Field.isItem get() = key.startsWith(ITEM_PREFIX)
