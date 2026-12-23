package com.receiptdesigner.storage

import androidx.room.withTransaction
import com.receiptdesigner.model.AppJson
import com.receiptdesigner.model.ReceiptData
import com.receiptdesigner.model.Template
import com.receiptdesigner.model.newId
import com.receiptdesigner.model.templateFromJson
import com.receiptdesigner.model.toJson
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

class RoomRepository(private val db: AppDatabase) : Repository {
    private val dao = db.dao()

    override val templates: Flow<List<TemplateSummary>> = dao.templates()

    override suspend fun template(id: String): Template? =
        transaction { read { dao.templateChunk(id, it) } }?.let { offMain { templateFromJson(it) } }

    override suspend fun save(template: Template) = offMain {
        dao.putTemplate(
            TemplateRow(template.id, template.name, System.currentTimeMillis(), template.toJson().encodeToByteArray()),
        )
    }

    override suspend fun rename(id: String, name: String) = transaction {
        template(id)?.let { save(it.copy(name = name)) } ?: Unit
    }

    override suspend fun duplicate(id: String, newName: String): String = transaction {
        val source = template(id) ?: throw NoSuchElementException("This template no longer exists.")
        val copy = source.copy(id = newId(), name = newName)
        save(copy)
        copy.id
    }

    override suspend fun delete(id: String) = transaction {
        dao.deleteTemplate(id)
        dao.deleteDraft(id)
    }

    override suspend fun draft(templateId: String): ReceiptData? =
        transaction { read { dao.draftChunk(templateId, it) } }?.let { offMain { dataFromJson(it) } }

    override suspend fun saveDraft(templateId: String, data: ReceiptData) =
        offMain { dao.putDraft(templateId, data.toBytes()) }

    override suspend fun clearDraft(templateId: String) = dao.deleteDraft(templateId)

    override val history: Flow<List<HistoryEntry>> = dao.history()

    override suspend fun addHistory(template: Template, data: ReceiptData, sentAt: Long) = offMain {
        val row = HistoryRow(
            templateName = template.name,
            receiptNo = data.receiptNo,
            sentAt = sentAt,
            template = template.toJson().encodeToByteArray(),
            data = data.toBytes(),
        )
        transaction {
            dao.addHistory(row)
            dao.pruneHistory()
        }
    }

    override suspend fun historyReceipt(id: Long): Pair<Template, ReceiptData>? {
        val (template, data) = transaction {
            read { dao.historyTemplateChunk(id, it) } to read { dao.historyDataChunk(id, it) }
        }
        if (template == null || data == null) return null
        return offMain { templateFromJson(template) to dataFromJson(data) }
    }

    override val printerSettings: Flow<PrinterSettings> =
        dao.settings().map { (it ?: SettingsRow()).printer }.distinctUntilChanged()

    override suspend fun savePrinterSettings(settings: PrinterSettings) =
        updateSettings { it.copy(printer = settings) }

    override val nextReceiptNo: Flow<Long> =
        dao.settings().map { (it ?: SettingsRow()).nextReceiptNo }.distinctUntilChanged()

    override suspend fun advanceReceiptNo() = updateSettings { it.copy(nextReceiptNo = it.nextReceiptNo + 1) }

    override suspend fun seedStarters() = transaction {
        if (dao.currentSettings()?.startersSeeded != true) {
            starterTemplates().forEach { save(it) }
            updateSettings { it.copy(startersSeeded = true) }
        }
    }

    private suspend fun updateSettings(change: (SettingsRow) -> SettingsRow) =
        transaction { dao.putSettings(change(dao.currentSettings() ?: SettingsRow())) }

    private suspend fun <T> transaction(block: suspend () -> T): T = db.withTransaction { block() }

    private suspend fun <T> offMain(block: suspend () -> T): T = withContext(Dispatchers.Default) { block() }

    /** Joins the pieces of one stored document. Call inside a transaction so they belong together. */
    private suspend fun read(chunk: suspend (start: Int) -> ByteArray?): String? {
        val all = ByteArrayOutputStream()
        do {
            val part = chunk(all.size() + 1) ?: return null // SQL counts from 1
            all.write(part)
        } while (part.size == CHUNK_BYTES)
        return all.toByteArray().decodeToString()
    }

    private fun ReceiptData.toBytes() = AppJson.encodeToString(ReceiptData.serializer(), this).encodeToByteArray()

    private fun dataFromJson(json: String) = AppJson.decodeFromString(ReceiptData.serializer(), json)
}
