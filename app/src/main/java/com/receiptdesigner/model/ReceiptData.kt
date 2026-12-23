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
