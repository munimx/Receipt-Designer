package com.receiptdesigner.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.receiptdesigner.App
import com.receiptdesigner.R
import com.receiptdesigner.app
import com.receiptdesigner.printer.job
import com.receiptdesigner.storage.HistoryEntry
import com.receiptdesigner.storage.Repository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch

@Composable
fun HistoryScreen(onBack: () -> Unit, onOpen: (Long) -> Unit) {
    val context = LocalContext.current
    val app = context.app
    var error by remember { mutableStateOf<UiText?>(null) }
    val history by remember {
        app.repository.history.catch { error = UiText(R.string.screens_load_failed, it.message.orEmpty()) }
    }.collectAsStateWithLifecycle(null)
    val title = stringResource(R.string.screens_history)
    error?.let { return MessageScreen(title, text(it), onBack) }
    val entries = history
    ScreenScaffold(title, onBack) { padding ->
        when {
            entries == null -> Loading(Modifier.padding(padding))
            entries.isEmpty() -> Text(stringResource(R.string.screens_no_history), Modifier.padding(padding).padding(16.dp))
            else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
                item {
                    Text(
                        stringResource(R.string.screens_history_help),
                        Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                items(entries, key = { it.id }) { entry ->
                    HistoryRow(entry) { onOpen(entry.id) }
                    HorizontalDivider()
                }
            }
        }
    }
}

@Composable
private fun HistoryRow(entry: HistoryEntry, onOpen: () -> Unit) = Column(
    Modifier.fillMaxWidth()
        .clickable(onClickLabel = stringResource(R.string.screens_open_receipt), onClick = onOpen)
        .padding(horizontal = 16.dp, vertical = 12.dp),
) {
    Text(entry.templateName, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
    Text(
        stringResource(R.string.screens_history_line, entry.receiptNo, dateTimeText(LocalContext.current, entry.sentAt)),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

class ReprintViewModel(private val app: App, id: Long, repo: Repository = app.repository) : ViewModel() {
    var preview by mutableStateOf<Preview?>(null)
        private set
    var error by mutableStateOf<UiText?>(null)
        private set

    init {
        viewModelScope.launch {
            try {
                val stored = repo.historyReceipt(id)
                if (stored == null) error = UiText(R.string.screens_receipt_gone)
                else preview = Preview.of(app.renderer, stored.first, stored.second)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = UiText(R.string.screens_load_failed, e.message.orEmpty())
            }
        }
    }

    override fun onCleared() = app.printer.dismiss()
}

@Composable
fun ReprintScreen(historyId: Long, onBack: () -> Unit, onPrinter: () -> Unit) {
    val app = LocalContext.current.app
    val vm = viewModel<ReprintViewModel>(factory = viewModelFactory { initializer { ReprintViewModel(app, historyId) } })
    val state by app.printer.state.collectAsStateWithLifecycle()
    val settings by remember { app.repository.printerSettings.catch {} }.collectAsStateWithLifecycle(null)
    vm.error?.let { return MessageScreen(stringResource(R.string.screens_reprint), text(it), onBack) }
    PreviewScreen(
        title = vm.preview?.let { stringResource(R.string.screens_reprint_number, it.data.receiptNo) }.orEmpty(),
        preview = vm.preview,
        settings = settings,
        state = state,
        again = true,
        onBack = onBack,
        onPrinter = onPrinter,
        onPrint = { copies, printer -> vm.preview!!.run { app.print(result.bitmap, copies, printer, data.receiptNo) } },
        status = { PrintStatus(state.job, app.printer.label, app.printer::dismiss, onPrinter) },
    )
}
