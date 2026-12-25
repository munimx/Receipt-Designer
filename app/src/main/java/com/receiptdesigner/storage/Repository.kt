package com.receiptdesigner.storage

import androidx.room.ColumnInfo
import com.receiptdesigner.model.ReceiptData
import com.receiptdesigner.model.Template
import kotlinx.coroutines.flow.Flow

private const val DOTS_PER_MM = 8

const val MAX_NAME = 60

// Two digits at most: "Rates 2026" is followed by "Rates 2026 2", not by "Rates 2027".
private val NUMBERED = Regex("(.*\\S) ([1-9][0-9]?)")

/** [name], or with the next free number after it when it is taken: Invoice, Invoice 2, Invoice 3. */
fun freeName(name: String, taken: Collection<String>): String {
    fun isFree(name: String) = taken.none { it.equals(name, ignoreCase = true) }
    if (isFree(name)) return name
    val (base, number) = NUMBERED.matchEntire(name)?.destructured ?: return numbered(name, 2, ::isFree)
    return numbered(base, number.toInt() + 1, ::isFree)
}

private fun numbered(base: String, from: Int, isFree: (String) -> Boolean): String =
    generateSequence(from) { it + 1 }.map { base.take(MAX_NAME - 1 - "$it".length).trimEnd() + " $it" }.first(isFree)

data class TemplateSummary(val id: String, val name: String, val updatedAt: Long)

data class HistoryEntry(val id: Long, val templateName: String, val receiptNo: String, val sentAt: Long)

/** The chosen printer. [address] is empty until one is picked. */
data class PrinterSettings(
    val address: String = "",
    val name: String = "",
    val paperWidth: Int = 384,
    /** From the print head to the tear bar or cutter. This much paper is always blank above a receipt. */
    @ColumnInfo(name = "endFeed") val tearGapMm: Int = 15,
    val autoCut: Boolean = false,
) {
    /**
     * Dots to feed after a receipt, so that as much paper is blank below it as above. Tearing by hand needs
     * the gap twice: once to reach the bar, once as the margin. The cut command does the first part itself.
     */
    val endFeed: Int get() = tearGapMm * DOTS_PER_MM * if (autoCut) 1 else 2
}

/** Everything the app keeps on the phone. Suspend functions are main-safe. */
interface Repository {
    val templates: Flow<List<TemplateSummary>>
    /** Null when missing. Throws InvalidTemplateException if the stored JSON is unusable. */
    suspend fun template(id: String): Template?
    /**
     * The template's draft follows renamed fields, changed types and corrected defaults. A new name that another
     * template has gets a number. Returns the name it was saved under, as [duplicate] does.
     */
    suspend fun save(template: Template): String
    suspend fun rename(id: String, name: String)
    /** Copies under a new id. */
    suspend fun duplicate(id: String, newName: String): String
    /** Also removes the template's draft. History keeps its own copies. */
    suspend fun delete(id: String)

    /** The half-filled form for a template. */
    suspend fun draft(templateId: String): ReceiptData?
    suspend fun saveDraft(templateId: String, data: ReceiptData)
    suspend fun clearDraft(templateId: String)

    /** Newest first, at most 50. */
    val history: Flow<List<HistoryEntry>>
    /** Stores snapshots so a reprint is identical, and drops all but the newest 50. */
    suspend fun addHistory(template: Template, data: ReceiptData, sentAt: Long)
    suspend fun historyReceipt(id: Long): Pair<Template, ReceiptData>?

    val printerSettings: Flow<PrinterSettings>
    suspend fun savePrinterSettings(settings: PrinterSettings)

    /** The number the next receipt will carry, starting at 1. */
    val nextReceiptNo: Flow<Long>
    /** Moves the counter on, once a receipt was sent. */
    suspend fun advanceReceiptNo()

    /** Adds the starter templates on first launch only. */
    suspend fun seedStarters()
}
