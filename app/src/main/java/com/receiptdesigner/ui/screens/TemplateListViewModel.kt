package com.receiptdesigner.ui.screens

import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.receiptdesigner.App
import com.receiptdesigner.R
import com.receiptdesigner.model.DEFAULT_MARGIN
import com.receiptdesigner.model.MIN_COLUMN_WIDTH
import com.receiptdesigner.model.Row
import com.receiptdesigner.model.Template
import com.receiptdesigner.storage.Repository
import com.receiptdesigner.storage.TemplateSummary
import com.receiptdesigner.storage.exportTemplate
import com.receiptdesigner.storage.importTemplate
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

const val MAX_NAME = 60

/** An empty grid that is ready to type into. */
fun blankTemplate(name: String, paperWidth: Int): Template {
    // Very narrow paper has no room for the whole margin.
    val margin = minOf(DEFAULT_MARGIN, (paperWidth - MIN_COLUMN_WIDTH) / 8)
    val width = paperWidth - 2 * margin
    val columns = minOf(3, width / MIN_COLUMN_WIDTH)
    return Template(
        name = name,
        paperWidth = paperWidth,
        margin = margin,
        columns = List(columns) { (it + 1) * width / columns - it * width / columns },
        rows = List(6) { Row(minHeight = 36) },
    )
}

/** A name every file system accepts. */
fun exportFileName(templateName: String): String =
    templateName.replace(Regex("[^\\p{L}\\p{M}\\p{N} _-]+"), " ").trim().take(MAX_NAME).trim().ifEmpty { "template" } + ".json"

class TemplateListViewModel(private val app: App, private val repo: Repository = app.repository) : ViewModel() {
    /** Null until loaded. */
    var templates by mutableStateOf<List<TemplateSummary>?>(null)
        private set
    var message by mutableStateOf<UiText?>(null)

    /** A template that was just made and should be opened. */
    var created by mutableStateOf<String?>(null)

    init {
        viewModelScope.launch {
            repo.templates
                .catch { message = UiText(R.string.screens_load_failed, it.message.orEmpty()) }
                .collect { templates = it }
        }
    }

    fun create(name: String, paperWidth: Int) = change(R.string.screens_save_failed) {
        val template = blankTemplate(name.trim(), paperWidth)
        repo.save(template)
        withContext(Dispatchers.Main) { created = template.id }
        null
    }

    fun rename(id: String, name: String) = change(R.string.screens_save_failed) { repo.rename(id, name.trim()); null }

    fun duplicate(id: String, newName: String) = change(R.string.screens_save_failed) {
        repo.duplicate(id, newName)
        UiText(R.string.screens_duplicated, newName)
    }

    fun delete(template: TemplateSummary) = change(R.string.screens_delete_failed) {
        repo.delete(template.id)
        UiText(R.string.screens_deleted, template.name)
    }

    fun import(uri: Uri) = change(R.string.screens_import_failed) {
        val template = importTemplate(app, uri)
        repo.save(template)
        UiText(R.string.screens_imported, template.name)
    }

    fun export(id: String, uri: Uri) = change(R.string.screens_export_failed) {
        exportTemplate(app, uri, repo.template(id) ?: throw IOException(app.getString(R.string.screens_template_gone)))
        UiText(R.string.screens_exported)
    }

    private fun change(@StringRes failure: Int, work: suspend () -> UiText?) {
        app.scope.launch {
            val result = try {
                work()
            } catch (e: Exception) { // a bad file, a full disk, a template that has just gone
                UiText(failure, e.message.orEmpty())
            }
            if (result != null) withContext(Dispatchers.Main) { message = result }
        }
    }
}
