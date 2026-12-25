package com.receiptdesigner.ui.editor

import com.receiptdesigner.model.Cell
import com.receiptdesigner.model.Content
import com.receiptdesigner.model.ReceiptData
import com.receiptdesigner.model.Row
import com.receiptdesigner.model.Template
import com.receiptdesigner.model.problems
import com.receiptdesigner.storage.HistoryEntry
import com.receiptdesigner.storage.PrinterSettings
import com.receiptdesigner.storage.Repository
import com.receiptdesigner.storage.TemplateSummary
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import org.junit.Assert.assertEquals

/** Keeps templates in memory, and refuses to store an invalid one. */
class FakeRepository(vararg start: Template) : Repository {
    val stored = MutableStateFlow(start.associateBy { it.id })
    var saves = 0
    var broken = false

    override val templates: Flow<List<TemplateSummary>> =
        stored.map { all -> all.values.map { TemplateSummary(it.id, it.name, 0) } }

    override suspend fun template(id: String) = stored.value[id]
    override suspend fun save(template: Template): String {
        if (broken) throw IOException("disk full")
        assertEquals(emptyList<String>(), template.problems())
        saves++
        stored.value += template.id to template
        return template.name
    }
    override suspend fun delete(id: String) { stored.value -= id }

    override suspend fun rename(id: String, name: String) = error("unused")
    override suspend fun duplicate(id: String, newName: String) = error("unused")
    override suspend fun draft(templateId: String) = error("unused")
    override suspend fun saveDraft(templateId: String, data: ReceiptData) = error("unused")
    override suspend fun clearDraft(templateId: String) = error("unused")
    override val history: Flow<List<HistoryEntry>> = emptyFlow()
    override suspend fun addHistory(template: Template, data: ReceiptData, sentAt: Long) = error("unused")
    override suspend fun historyReceipt(id: Long) = error("unused")
    override val printerSettings: Flow<PrinterSettings> = emptyFlow()
    override suspend fun savePrinterSettings(settings: PrinterSettings) = error("unused")
    override val nextReceiptNo: Flow<Long> = emptyFlow()
    override suspend fun advanceReceiptNo() = error("unused")
    override suspend fun seedStarters() = error("unused")
}

fun textCell(column: Int, text: String, colSpan: Int = 1, rowSpan: Int = 1) = Cell(column, colSpan, rowSpan, Content.Text(text))

fun template(vararg rows: Row, columns: List<Int> = listOf(128, 128, 128)) =
    Template(id = "t", name = "Test", paperWidth = columns.sum(), columns = columns, rows = rows.toList())

/** A title merged over all columns, then two rows of three cells. */
fun titled() = template(
    Row(cells = listOf(textCell(0, "title", colSpan = 3))),
    Row(cells = listOf(textCell(0, "a"), textCell(1, "b"), textCell(2, "c"))),
    Row(cells = listOf(textCell(0, "d"), textCell(1, "e"), textCell(2, "f"))),
)

fun Template.text(row: Int, column: Int) = rows[row].cells.first { it.column == column }.content.typed()
