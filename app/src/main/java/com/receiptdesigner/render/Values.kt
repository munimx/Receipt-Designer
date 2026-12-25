package com.receiptdesigner.render

import com.receiptdesigner.model.Field
import com.receiptdesigner.model.FieldType
import com.receiptdesigner.model.Item
import com.receiptdesigner.model.PAISA_PER_RUPEE
import com.receiptdesigner.model.ReceiptData
import com.receiptdesigner.model.Template
import com.receiptdesigner.model.formatMoney
import com.receiptdesigner.model.subtotal
import java.time.DateTimeException
import java.time.LocalDate

/** Longer text is cut and reported as DOES_NOT_FIT; at ordinary sizes it exceeds [MAX_HEIGHT] anyway. */
internal const val MAX_TEXT_CHARS = 20_000

/** The dot in items.count keeps it apart from every field a user can make. */
private val PLACEHOLDER = Regex("\\{((?:item\\.)?[A-Za-z][A-Za-z0-9_]*|items\\.count)\\}")
private val BUILT_IN_AMOUNTS = setOf("subtotal", "items.count", "item.qty", "item.price", "item.total")
private val INTEGER = Regex("-?[0-9]+")
private val DECIMAL = Regex("-?[0-9]+(\\.[0-9]+)?")
private val TIME = Regex("([01][0-9]|2[0-3]):[0-5][0-9]")

private const val DIGIT = "[0-9\u0660-\u0669\u06F0-\u06F9]"

/** Dates and phone numbers: digit groups joined by a mark, or by spaces when they start with 0 or +. */
private val DIGIT_GROUPS = Regex(
    "(?<![\\p{L}\\p{Nd}])(?:(?:\\+|[0\u06F0])$DIGIT++(?:[- ]$DIGIT++)++|\\+?$DIGIT++(?:[-/:.]$DIGIT++)++)(?![A-Za-z])",
)

internal typealias Warn = (WarningKind, String) -> Unit

/** Fills placeholders from the data of one receipt. */
internal class Values(private val template: Template, private val data: ReceiptData) {
    private val fields = template.fields.associateBy { it.key }
    private val reportedMissing = mutableSetOf<String>()

    fun isAmount(text: String): Boolean = PLACEHOLDER.findAll(text).any {
        val key = it.groupValues[1]
        key in BUILT_IN_AMOUNTS || fields[key]?.type == FieldType.MONEY
    }

    /**
     * With [isolate], each value keeps its own direction (Unicode FSI and PDI marks). Otherwise a date
     * or phone number after an Urdu word would print with its parts swapped: 2026-12-23.
     */
    fun expand(text: String, item: Item?, isolate: Boolean, warn: Warn): String {
        val expanded = fill(text, item, isolate, warn)
        return if (isolate) isolateDigitGroups(expanded) else expanded
    }

    private fun fill(text: String, item: Item?, isolate: Boolean, warn: Warn): String = buildString {
        var from = 0
        for (match in PLACEHOLDER.findAll(text)) {
            if (length > MAX_TEXT_CHARS) return@buildString
            append(text, from, match.range.first)
            val key = match.groupValues[1]
            val value = value(key, item, warn)
            if (value == null) warn(WarningKind.UNKNOWN_FIELD, key)
            // One past the limit is enough for the layout to notice.
            val shown = (value ?: match.value).take(MAX_TEXT_CHARS + 1)
            if (isolate) appendIsolated(shown) else append(shown)
            from = match.range.last + 1
        }
        append(text, from, text.length)
    }

    /** After an Urdu word, plain Unicode order would turn 0300-1234567 into 1234567-0300. */
    private fun isolateDigitGroups(text: String): String = DIGIT_GROUPS.replace(text) {
        if (followsLatin(text, it.range.first)) it.value else "\u2066${it.value}\u2069"
    }

    /** Digits after a Latin word already read left to right, and must stay attached to that word. */
    private fun followsLatin(text: String, before: Int): Boolean {
        var depth = 0
        for (i in before - 1 downTo 0) when (text[i]) {
            '\n' -> return false
            '\u2069' -> depth++
            '\u2066', '\u2067', '\u2068' -> if (--depth < 0) return false
            else -> if (depth == 0) when (Character.getDirectionality(text[i])) {
                Character.DIRECTIONALITY_LEFT_TO_RIGHT -> return true
                Character.DIRECTIONALITY_RIGHT_TO_LEFT, Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> return false
            }
        }
        return false
    }

    private fun StringBuilder.appendIsolated(value: String) {
        // Isolates and overrides inside a value could end ours early and reverse the text after it.
        val clean = value.filterNot { it in '\u2066'..'\u2069' || it == '\u202D' || it == '\u202E' }
        val core = clean.trim()
        if (core.isEmpty()) { append(clean); return }
        // Spaces around the value stay outside the marks, where the layout can drop them at a line end.
        val start = clean.indexOf(core)
        append(clean, 0, start).append('\u2068').append(core).append('\u2069').append(clean, start + core.length, clean.length)
    }

    /** Required fields that are missing but were not reported at any cell. */
    fun reportUnplacedMissing(warn: Warn) {
        for (field in template.fields) {
            if (!field.required || field.key in reportedMissing) continue
            val missing =
                if (field.key.startsWith("item.")) data.items.any { raw(field, it).isNullOrBlank() }
                else raw(field, null).isNullOrBlank()
            if (missing) warn(WarningKind.MISSING_REQUIRED, field.label)
        }
    }

    private fun raw(field: Field, item: Item?): String? =
        if (field.key.startsWith("item.")) item?.extra?.get(field.key.removePrefix("item."))
        else data.values[field.key]

    /** Null when no such field exists here. */
    private fun value(key: String, item: Item?, warn: Warn): String? {
        if (key.startsWith("item.") && item == null) return null
        return when (key) {
            "receiptNo" -> data.receiptNo
            "date" -> date(data.date, key, warn)
            "time" -> data.time.also {
                if (it.isNotEmpty() && !it.matches(TIME)) warn(WarningKind.INVALID_VALUE, key)
            }
            "subtotal" -> money(data.subtotal, key, warn)
            "items.count" -> data.items.size.toString()
            "item.name" -> item!!.name
            "item.qty" -> item!!.qty.toString()
            "item.price" -> money(item!!.price, key, warn)
            "item.total" -> money(item!!.total, key, warn)
            else -> fields[key]?.let { fieldValue(it, item, warn) }
        }
    }

    private fun fieldValue(field: Field, item: Item?, warn: Warn): String {
        val given = raw(field, item)
        if (field.required && given.isNullOrBlank()) {
            reportedMissing += field.key
            warn(WarningKind.MISSING_REQUIRED, field.label)
            return ""
        }
        val raw = given ?: field.default
        if (raw.isBlank()) return ""
        return when (field.type) {
            FieldType.TEXT -> raw
            FieldType.NUMBER -> raw.also {
                if (!it.matches(DECIMAL)) warn(WarningKind.INVALID_VALUE, field.label)
            }
            FieldType.MONEY -> {
                val paisa = raw.takeIf { it.matches(INTEGER) }?.toLongOrNull()
                if (paisa == null) raw.also { warn(WarningKind.INVALID_VALUE, field.label) }
                else money(paisa, field.label, warn)
            }
            FieldType.DATE -> date(raw, field.label, warn)
        }
    }

    /** Only whole rupees are printable: formatMoney would silently drop the paisa. */
    private fun money(paisa: Long?, name: String, warn: Warn): String {
        if (paisa == null || paisa % PAISA_PER_RUPEE != 0L) warn(WarningKind.INVALID_VALUE, name)
        return if (paisa == null) "?" else formatMoney(paisa)
    }

    /** ISO yyyy-MM-dd shown as dd-MM-yyyy, built from the digits so that no locale is involved. */
    private fun date(iso: String, name: String, warn: Warn): String {
        if (iso.isEmpty()) return ""
        val valid = iso.length == 10 && try { LocalDate.parse(iso); true } catch (_: DateTimeException) { false }
        if (!valid) return iso.also { warn(WarningKind.INVALID_VALUE, name) }
        return "${iso.substring(8)}-${iso.substring(5, 7)}-${iso.substring(0, 4)}"
    }
}
