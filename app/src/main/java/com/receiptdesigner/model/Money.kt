package com.receiptdesigner.model

const val PAISA_PER_RUPEE = 100L

/** Whole rupees with thousands separators. Amounts are always whole rupees; see [parseRupees]. */
fun formatMoney(paisa: Long): String = groupDigits((paisa / PAISA_PER_RUPEE).toString())

/** Arabic, Urdu and other digits as 0 to 9; everything else stays. */
fun latinDigits(text: String): String = String(CharArray(text.length) { i -> text[i].digitToIntOrNull()?.digitToChar() ?: text[i] })

/** Parses typed whole rupees into paisa. Returns null for paisa, negatives, junk or overflow. */
fun parseRupees(text: String): Long? {
    val digits = latinDigits(text).trim().replace(",", "")
    if (digits.isEmpty() || digits.any { it !in '0'..'9' }) return null
    val rupees = digits.toLongOrNull() ?: return null
    return try { Math.multiplyExact(rupees, PAISA_PER_RUPEE) } catch (_: ArithmeticException) { null }
}

/** What a field shows for its raw value. Amounts that are not whole rupees show as they were typed. */
fun Field.shown(raw: String): String {
    if (type != FieldType.MONEY || raw.isEmpty() || raw.any { it !in '0'..'9' }) return raw
    val paisa = raw.toLongOrNull() ?: return raw
    val rupees = (paisa / PAISA_PER_RUPEE).toString()
    val rest = paisa % PAISA_PER_RUPEE
    return if (rest == 0L) rupees else "$rupees." + rest.toString().padStart(2, '0')
}

private fun groupDigits(number: String): String {
    val sign = if (number.startsWith("-")) "-" else ""
    return sign + number.removePrefix("-").reversed().chunked(3).joinToString(",").reversed()
}
