package com.receiptdesigner.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.receiptdesigner.R
import com.receiptdesigner.app
import com.receiptdesigner.model.Field
import com.receiptdesigner.model.Item
import com.receiptdesigner.model.formatMoney
import com.receiptdesigner.model.subtotal
import com.receiptdesigner.printer.PrintState
import com.receiptdesigner.printer.job
import com.receiptdesigner.ui.IconAction
import kotlinx.coroutines.flow.catch

@Composable
fun FillScreen(templateId: String, onBack: () -> Unit, onPrinter: () -> Unit) {
    val app = LocalContext.current.app
    val vm = viewModel<FillViewModel>(factory = viewModelFactory { initializer { FillViewModel(app, templateId) } })
    val state by app.printer.state.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { vm.flush() }

    val status: @Composable ColumnScope.() -> Unit = {
        PrintStatus(
            // A sent receipt keeps offering the next one, even if another screen closed the result.
            if (vm.sent && state.job == PrintState.Idle) PrintState.Sent else state.job,
            label = if (state.job == PrintState.Idle) "" else app.printer.label,
            // Not before history and receipt number have caught up with the job.
            onDismiss = app.printer::dismiss.takeUnless { vm.printing || vm.sent && state !is PrintState.Failed },
            onPrinter = onPrinter,
            onNewReceipt = vm::reset.takeIf { vm.sent },
        )
    }
    val template = vm.template
    val error = vm.loadError
    when {
        error != null -> MessageScreen(stringResource(R.string.screens_fill_title), text(error), onBack)
        template == null -> ScreenScaffold("", onBack, bottom = status) { Loading(Modifier.padding(it)) }
        vm.previewing -> {
            val settings by remember { app.repository.printerSettings.catch {} }.collectAsStateWithLifecycle(null)
            BackHandler { vm.closePreview() }
            PreviewScreen(
                title = stringResource(R.string.screens_receipt_number, vm.data.receiptNo),
                preview = vm.preview,
                settings = settings,
                state = state,
                again = vm.sent,
                onBack = vm::closePreview,
                onPrinter = onPrinter,
                onPrint = vm::print,
                status = status,
            )
        }
        vm.editing != null -> ItemScreen(vm)
        else -> FormScreen(vm, template.name, state, onBack, status)
    }
}

@Composable
fun MessageScreen(title: String, text: String, onBack: () -> Unit) = ScreenScaffold(title, onBack) {
    Text(text, Modifier.padding(it).padding(16.dp))
}

@Composable
private fun VmField(vm: FillViewModel, field: Field, onDone: (() -> Unit)? = null) = key(field.key) {
    FieldInput(
        field = field,
        raw = vm.data.values[field.key].orEmpty(),
        touched = field.key in vm.touched,
        takeFocus = vm.focus == field.key,
        onFocusTaken = { vm.focus = null },
        onRaw = { vm.set(field, it) },
        onLeave = { vm.touch(field.key) },
        onDone = onDone,
    )
}

@Composable
private fun FormScreen(
    vm: FillViewModel,
    title: String,
    state: PrintState,
    onBack: () -> Unit,
    status: @Composable ColumnScope.() -> Unit,
) {
    val snackbar = remember { SnackbarHostState() }
    snackbar.Show(vm.message) { vm.message = null }
    vm.removed?.let { removed ->
        val text = stringResource(R.string.screens_item_removed, removed.second.name)
        val undo = stringResource(R.string.screens_undo)
        LaunchedEffect(removed) {
            if (snackbar.showSnackbar(text, undo) == SnackbarResult.ActionPerformed) vm.undoRemove() else vm.forgetRemoved()
        }
    }
    var restarting by rememberSaveable { mutableStateOf(false) }
    if (restarting) ConfirmDialog(
        title = stringResource(R.string.screens_start_again_title),
        text = stringResource(R.string.screens_start_again_text),
        confirm = R.string.screens_start_again,
        onConfirm = vm::reset,
        onDismiss = { restarting = false },
    )
    val template = vm.template!!
    val items = vm.data.items
    val fields = template.receiptFields()
    val usesItems = template.usesItems()
    val focus = LocalFocusManager.current
    ScreenScaffold(
        title = title,
        onBack = onBack,
        actions = { IconAction(R.drawable.ic_refresh, R.string.screens_start_again) { restarting = true } },
        snackbar = snackbar,
        bottom = {
            status()
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                Arrangement.spacedBy(16.dp),
                Alignment.CenterVertically,
            ) {
                if (usesItems) Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.screens_subtotal), style = MaterialTheme.typography.bodySmall)
                    val total = vm.data.subtotal
                    Text(
                        if (total == null) stringResource(R.string.screens_total_too_large) else rupees(total),
                        style = MaterialTheme.typography.titleMedium,
                        color = if (total == null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                    )
                }
                Button(
                    onClick = { focus.clearFocus(); vm.openPreview() },
                    // The number of the next receipt is not known until this one was sent.
                    enabled = state !is PrintState.Sending && !vm.printing,
                    modifier = Modifier.weight(1f).heightIn(min = 52.dp),
                ) { Text(stringResource(R.string.screens_preview)) }
            }
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            Arrangement.spacedBy(8.dp),
        ) {
            fields.forEachIndexed { i, field ->
                VmField(vm, field, onDone = if (i == fields.lastIndex) ({ focus.clearFocus() }) else null)
            }
            if (!usesItems && fields.isEmpty()) Text(stringResource(R.string.screens_nothing_to_fill))
            if (usesItems) {
                Text(
                    stringResource(R.string.screens_items),
                    Modifier.padding(top = 8.dp),
                    style = MaterialTheme.typography.titleMedium,
                )
                if (items.isEmpty()) Text(
                    stringResource(R.string.screens_no_items),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                items.forEachIndexed { i, item ->
                    ItemRow(item, onEdit = { vm.editItem(i) }, onRemove = { vm.removeItem(i) })
                    HorizontalDivider()
                }
                OutlinedButton(onClick = { vm.editItem(-1) }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Icon(painterResource(R.drawable.ic_add), null, Modifier.padding(end = 8.dp))
                    Text(stringResource(R.string.screens_add_item))
                }
            }
        }
    }
}

@Composable
private fun rupees(paisa: Long) = stringResource(R.string.screens_amount, formatMoney(paisa))

@Composable
private fun ItemRow(item: Item, onEdit: () -> Unit, onRemove: () -> Unit) = Row(
    Modifier.fillMaxWidth()
        .clickable(onClickLabel = stringResource(R.string.screens_edit_item), onClick = onEdit)
        .padding(vertical = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Text(item.name, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(
            stringResource(R.string.screens_quantity_times_price, item.qty, formatMoney(item.price)),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    Text(
        item.total?.let { formatMoney(it) } ?: stringResource(R.string.screens_total_too_large),
        Modifier.padding(start = 12.dp),
        style = MaterialTheme.typography.bodyLarge,
    )
    IconAction(R.drawable.ic_close, R.string.screens_remove_item, onClick = onRemove)
}

@Composable
private fun ItemScreen(vm: FillViewModel) {
    val new = vm.editing!! < 0
    var discarding by rememberSaveable { mutableStateOf(false) }
    // Otherwise the form behind takes over the keyboard for its first field.
    val focus = LocalFocusManager.current
    val close = { focus.clearFocus(); vm.closeItem() }
    val leave = { if (vm.itemChanged) discarding = true else close() }
    BackHandler(onBack = leave)
    if (discarding) ConfirmDialog(
        title = stringResource(R.string.screens_discard_title),
        text = stringResource(R.string.screens_discard_text),
        confirm = R.string.screens_discard,
        onConfirm = close,
        onDismiss = { discarding = false },
    )
    val snackbar = remember { SnackbarHostState() }
    snackbar.Show(vm.message) { vm.message = null }
    ScreenScaffold(
        title = stringResource(if (new) R.string.screens_add_item else R.string.screens_edit_item),
        onBack = leave,
        snackbar = snackbar,
        bottom = {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(8.dp)) {
                if (new) OutlinedButton(onClick = { focus.clearFocus(); vm.saveItem(another = false) }, Modifier.weight(1f).heightIn(min = 52.dp)) {
                    Text(stringResource(R.string.screens_save_item))
                }
                Button(onClick = { if (!new) focus.clearFocus(); vm.saveItem(another = new) }, Modifier.weight(1f).heightIn(min = 52.dp)) {
                    Text(stringResource(if (new) R.string.screens_save_and_next else R.string.screens_save_item))
                }
            }
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            Arrangement.spacedBy(8.dp),
        ) {
            if (new && vm.data.items.isNotEmpty()) Text(
                stringResource(
                    R.string.screens_items_so_far, vm.data.items.size,
                    vm.data.subtotal?.let { rupees(it) } ?: stringResource(R.string.screens_total_too_large),
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val fields = vm.template!!.itemFields()
            fields.forEachIndexed { i, field ->
                VmField(vm, field, onDone = if (i == fields.lastIndex) ({ if (!new) focus.clearFocus(); vm.saveItem(another = new) }) else null)
            }
        }
    }
}
