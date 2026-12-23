package com.receiptdesigner.ui.screens

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.receiptdesigner.App
import com.receiptdesigner.R
import com.receiptdesigner.model.Field
import com.receiptdesigner.model.Item
import com.receiptdesigner.model.ReceiptData
import com.receiptdesigner.model.Template
import com.receiptdesigner.model.follow
import com.receiptdesigner.printer.PrintState
import com.receiptdesigner.printer.receiptIsOut
import com.receiptdesigner.storage.PrinterSettings
import com.receiptdesigner.storage.Repository
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Work that outlives its screen, by template: draft writes and the end of a print job. A form opened
 * again waits for it, or it would load a draft that is about to change. Main thread only.
 */
private val writes = mutableMapOf<String, Job>()
private val prints = mutableMapOf<String, Job>()

class FillViewModel(
    private val app: App,
    private val templateId: String,
    private val repo: Repository = app.repository,
) : ViewModel() {
    /** Null until the form is ready. */
    var template by mutableStateOf<Template?>(null)
        private set

    /** The whole form, exactly as the draft keeps it. With a receipt number it is frozen for the preview. */
    var data by mutableStateOf(ReceiptData())
        private set
    var loadError by mutableStateOf<UiText?>(null)
        private set
    var message by mutableStateOf<UiText?>(null)

    /** Fields the user has left, or tried to print with. */
    var touched by mutableStateOf(emptySet<String>())
        private set

    /** The field that should get the keyboard next. */
    var focus by mutableStateOf<String?>(null)

    /** Null while there is nothing up to date to show. */
    var preview by mutableStateOf<Preview?>(null)
        private set

    /** From Print until history, receipt number and draft are up to date. */
    var printing by mutableStateOf(false)
        private set

    /** True while the form still holds a receipt that is out: at least one copy was sent complete. */
    var sent by mutableStateOf(false)
        private set
    var removed by mutableStateOf<Pair<Int, Item>?>(null)
        private set

    /** The form as storage has it, or as it need not be stored. Null forces the next write. */
    private var saved: ReceiptData? = null
    private var autosave: Job? = null
    private var previewJob: Job? = null

    val previewing get() = data.receiptNo.isNotEmpty()

    /** Position of the item being edited, -1 for a new one, null for none. */
    val editing get() = data.values[EDITING]?.toIntOrNull()

    init {
        viewModelScope.launch {
            prints[templateId]?.join()
            writes[templateId]?.join()
            // The editor may still be saving when this screen opens, so follow the stored template.
            repo.templates.map { list -> list.find { it.id == templateId }?.updatedAt }.distinctUntilChanged()
                .catch { loadError = UiText(R.string.screens_load_failed, it.message.orEmpty()) }
                .collect { load() }
        }
    }

    private suspend fun load() {
        val first = template == null
        val loaded = try {
            repo.template(templateId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            loadError = UiText(R.string.screens_load_failed, e.message.orEmpty())
            return
        }
        if (loaded == null) {
            loadError = UiText(R.string.screens_template_gone)
            return
        }
        loadError = null
        if (first) {
            val draft = try {
                repo.draft(templateId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                message = UiText(R.string.screens_draft_damaged)
                null
            }
            // Saved in between: then the draft belongs to a newer template than this one.
            if (repo.template(templateId) != loaded) return load()
            data = loaded.withDefaults(draft ?: ReceiptData())
            if ((editing ?: -1) >= data.items.size) data = data.withoutEditing()
            saved = draft ?: data
        } else {
            data = loaded.withDefaults(data.follow(template!!, loaded))
        }
        template = loaded
        // A preview restored later gets a fresh time and number; both may have moved on.
        if (previewing) freeze()
    }

    private fun change(new: ReceiptData) {
        data = new
        sent = false
        autosave?.cancel()
        autosave = viewModelScope.launch {
            delay(400)
            flush()
        }
    }

    fun set(field: Field, raw: String) = change(data.copy(values = data.values + (field.key to raw)))

    fun touch(key: String) {
        // After "Save, add next" the last field of the old item loses the keyboard; the new item is not wrong yet.
        if (!isItemKey(key) || itemChanged) touched += key
    }

    /** Stores the form now. */
    fun flush() {
        val now = data
        if (template == null || now == saved) return
        saved = now
        write { repo.saveDraft(templateId, now) }
    }

    private fun write(work: suspend () -> Unit) {
        val before = writes[templateId]
        writes[templateId] = app.scope.launch {
            before?.join()
            try {
                work()
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    saved = null
                    message = UiText(R.string.screens_save_failed, e.message.orEmpty())
                }
            }
        }
    }

    /** "Start again" and "New receipt". */
    fun reset() {
        val template = template ?: return
        autosave?.cancel()
        previewJob?.cancel()
        preview = null
        data = template.withDefaults(ReceiptData())
        saved = data
        sent = false
        touched = emptySet()
        focus = null
        removed = null
        write { repo.clearDraft(templateId) }
        app.printer.dismiss()
    }

    // Items

    private fun itemValues(index: Int): Map<String, String> {
        val item = data.items.getOrNull(index)
        return template!!.itemFields().associate { field ->
            field.key to when (field.key) {
                ITEM_NAME -> item?.name.orEmpty()
                ITEM_QTY -> (item?.qty ?: 1).toString()
                ITEM_PRICE -> item?.price?.toString().orEmpty()
                else -> item?.extra?.get(field.key.removePrefix("item.")) ?: field.default
            }
        }
    }

    private fun ReceiptData.withoutEditing() = copy(values = values.filterKeys { !isItemKey(it) })

    private fun open(from: ReceiptData, index: Int) {
        touched = touched.filterNot(::isItemKey).toSet()
        focus = ITEM_NAME
        change(from.copy(values = from.withoutEditing().values + itemValues(index) + (EDITING to index.toString())))
    }

    /** [index] -1 starts a new item. */
    fun editItem(index: Int) = open(data, index)

    /** True if leaving the item now would lose something that was typed. */
    val itemChanged get() = editing?.let { itemValues(it) != data.values.filterKeys { key -> key.startsWith("item.") } } == true

    fun closeItem() = change(data.withoutEditing())

    fun saveItem(another: Boolean) {
        val index = editing ?: return
        val fields = template!!.itemFields()
        if (!check(fields)) return
        val values = data.values
        val item = Item(
            name = values.getValue(ITEM_NAME).trim(),
            qty = values.getValue(ITEM_QTY).toLong(),
            price = values.getValue(ITEM_PRICE).toLong(),
            extra = fields.drop(3).associate { it.key.removePrefix("item.") to values[it.key].orEmpty() },
        )
        val items = if (index < 0) data.items + item else data.items.toMutableList().also { it[index] = item }
        val new = data.copy(items = items).withoutEditing()
        removed = null // its place in the list may have changed
        if (another) open(new, -1) else change(new)
    }

    fun removeItem(index: Int) {
        removed = index to data.items[index]
        change(data.copy(items = data.items.filterIndexed { i, _ -> i != index }))
    }

    fun undoRemove() {
        val (index, item) = removed ?: return
        removed = null
        change(data.copy(items = data.items.toMutableList().also { it.add(index, item) }))
    }

    fun forgetRemoved() { removed = null }

    /** Marks every problem and moves to the first one. */
    private fun check(fields: List<Field>): Boolean {
        val wrong = fields.firstOrNull { it.error(data.values[it.key].orEmpty()) != null } ?: return true
        touched += fields.map { it.key }
        focus = wrong.key
        return false
    }

    // Preview and print

    fun openPreview() {
        if (check((template ?: return).receiptFields())) freeze()
    }

    /** Takes date, time and number once, so that what is shown is what is sent and kept in history. */
    private fun freeze() {
        previewJob?.cancel()
        preview = null
        previewJob = viewModelScope.launch {
            // A receipt that is still being sent has not moved the number on yet.
            prints.values.toList().joinAll()
            val number = try {
                repo.nextReceiptNo.first()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = UiText(R.string.screens_load_failed, e.message.orEmpty())
                change(data.copy(date = "", time = "", receiptNo = ""))
                return@launch
            }
            val now = LocalDateTime.now().truncatedTo(ChronoUnit.MINUTES)
            removed = null
            change(data.copy(date = now.toLocalDate().toString(), time = now.toLocalTime().toString(), receiptNo = number.toString()))
            val template = template!!
            preview = Preview.of(app.renderer, template, template.printable(data))
        }
    }

    fun closePreview() {
        previewJob?.cancel()
        preview = null
        val wasSent = sent
        change(data.copy(date = "", time = "", receiptNo = ""))
        if (wasSent) {
            sent = true
            saved = data
        }
    }

    fun print(copies: Int, settings: PrinterSettings) {
        val shown = preview ?: return
        if (sent) { // the same receipt once more: it is in history already
            app.print(shown.result.bitmap, copies, settings, shown.data.receiptNo)
            return
        }
        flush()
        if (printing || !app.printReceipt(shown.template, shown.data, shown.result.bitmap, copies, settings)) return
        printing = true
        prints[templateId] = app.scope.launch {
            val ok = app.printer.state.first { it !is PrintState.Sending }.receiptIsOut
            if (ok) awaitRecorded(shown.data.receiptNo.toLong())
            withContext(Dispatchers.Main) {
                printing = false
                if (ok) finish(shown.data)
            }
        }
    }

    /** App moves the number on, stores the history, then clears the draft. */
    private suspend fun awaitRecorded(number: Long) {
        writes[templateId]?.join()
        withTimeoutOrNull(5_000) {
            try {
                repo.nextReceiptNo.first { it > number }
                while (repo.draft(templateId) != null) delay(20)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) { // finish() clears or rewrites the draft in any case
            }
        }
    }

    private fun finish(printed: ReceiptData) {
        val now = template!!.printable(data)
        if (data.values.containsKey(EDITING) || now.values != printed.values || now.items != printed.items) {
            // The next receipt was begun while this one was being sent, and its draft was just cleared.
            saved = null
            flush()
        } else {
            autosave?.cancel()
            saved = data
            sent = true
            write { repo.clearDraft(templateId) }
        }
    }

    override fun onCleared() {
        flush()
        if (!printing) app.printer.dismiss()
    }
}
