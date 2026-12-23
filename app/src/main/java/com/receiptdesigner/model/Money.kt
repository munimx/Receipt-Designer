package com.receiptdesigner.model

const val PAISA_PER_RUPEE = 100L

/** Whole rupees with thousands separators. Amounts are always whole rupees; see [parseRupees]. */
fun formatMoney(paisa: Long): String = groupDigits((paisa / PAISA_PER_RUPEE).toString())

/** Parses typed whole rupees into paisa. Returns null for paisa, negatives, junk or overflow. */
fun parseRupees(text: String): Long? {
    val digits = text.trim().replace(",", "")
    if (digits.isEmpty() || digits.any { it !in '0'..'9' }) return null
    val rupees = digits.toLongOrNull() ?: return null
    return try { Math.multiplyExact(rupees, PAISA_PER_RUPEE) } catch (_: ArithmeticException) { null }
}

private fun groupDigits(number: String): String {
    val sign = if (number.startsWith("-")) "-" else ""
    return sign + number.removePrefix("-").reversed().chunked(3).joinToString(",").reversed()
}
