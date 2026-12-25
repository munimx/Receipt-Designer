package com.receiptdesigner.ui.screens

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import android.view.WindowManager
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.receiptdesigner.R
import com.receiptdesigner.app
import com.receiptdesigner.storage.MAX_NAME
import com.receiptdesigner.storage.TemplateSummary
import com.receiptdesigner.storage.freeName
import com.receiptdesigner.ui.IconAction
import kotlinx.coroutines.flow.catch

@Composable
fun TemplateListScreen(onEdit: (String) -> Unit, onFill: (String) -> Unit, onHistory: () -> Unit, onPrinter: () -> Unit) {
    val context = LocalContext.current
    val app = context.app
    val vm = viewModel<TemplateListViewModel>(factory = viewModelFactory { initializer { TemplateListViewModel(app) } })
    val settings by remember { app.repository.printerSettings.catch {} }.collectAsStateWithLifecycle(null)
    val printing by app.printer.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    snackbar.Show(vm.message) { vm.message = null }

    // Saved, because Android may close the app while a dialog or the file picker is open.
    var creating by rememberSaveable { mutableStateOf(false) }
    var renaming by rememberSaveable { mutableStateOf<String?>(null) }
    var duplicating by rememberSaveable { mutableStateOf<String?>(null) }
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }
    var exporting by rememberSaveable { mutableStateOf<String?>(null) }

    val importer = rememberLauncherForActivityResult(OpenDocument()) { uri -> if (uri != null) vm.import(uri) }
    val exporter = rememberLauncherForActivityResult(CreateDocument("application/json")) { uri ->
        exporting?.let { id -> if (uri != null) vm.export(id, uri) }
        exporting = null
    }
    fun pickFile(launch: () -> Unit) =
        try { launch() } catch (_: ActivityNotFoundException) { vm.message = UiText(R.string.screens_no_file_picker) }
    // File managers often report JSON as something else, so every type is offered and the content is checked.
    val import = { pickFile { importer.launch(arrayOf("*/*")) } }

    LaunchedEffect(vm.created) {
        vm.created?.let { vm.created = null; onEdit(it) }
    }

    val templates = vm.templates
    ScreenScaffold(
        title = stringResource(R.string.screens_templates),
        actions = {
            IconAction(R.drawable.ic_file_open, R.string.screens_import, onClick = import)
            IconAction(R.drawable.ic_history, R.string.screens_history, onClick = onHistory)
            IconAction(R.drawable.ic_settings_bluetooth, R.string.screens_printer, onClick = onPrinter)
        },
        snackbar = snackbar,
        bottom = printStatusBar(printing, app.printer.label, app.printer::dismiss, onPrinter),
        fab = {
            if (!templates.isNullOrEmpty()) ExtendedFloatingActionButton(onClick = { creating = true }) {
                Icon(painterResource(R.drawable.ic_add), null, Modifier.padding(end = 12.dp))
                Text(stringResource(R.string.screens_new_template))
            }
        },
    ) { padding ->
        when {
            templates == null -> Loading(Modifier.padding(padding))
            templates.isEmpty() -> Column(
                Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
                Arrangement.spacedBy(12.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
            ) {
                Text(stringResource(R.string.screens_no_templates), style = MaterialTheme.typography.titleLarge)
                Text(stringResource(R.string.screens_no_templates_help), textAlign = TextAlign.Center)
                Button(onClick = { creating = true }) { Text(stringResource(R.string.screens_new_template)) }
                TextButton(onClick = import) { Text(stringResource(R.string.screens_import)) }
            }
            else -> LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    top = padding.calculateTopPadding(),
                    // Room to scroll the last row clear of the button.
                    bottom = padding.calculateBottomPadding() + 88.dp,
                ),
            ) {
                item {
                    Text(
                        stringResource(R.string.screens_tap_to_fill),
                        Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                items(templates, key = { it.id }) { template ->
                    TemplateRow(
                        template,
                        onFill = { onFill(template.id) },
                        onEdit = { onEdit(template.id) },
                        onRename = { renaming = template.id },
                        onDuplicate = { duplicating = template.id },
                        onExport = {
                            exporting = template.id
                            pickFile { exporter.launch(exportFileName(template.name)) }
                        },
                        onDelete = { deleting = template.id },
                    )
                    HorizontalDivider()
                }
            }
        }
    }

    val width = settings?.paperWidth
    if (creating && width != null) NewTemplateDialog(width, onCreate = vm::create, onDismiss = { creating = false })
    templates?.find { it.id == renaming }?.let { template ->
        NameDialog(
            R.string.screens_rename_title, R.string.screens_rename, template.name,
            onName = { vm.rename(template.id, it) }, onDismiss = { renaming = null },
        )
    }
    templates?.find { it.id == duplicating }?.let { template ->
        NameDialog(
            R.string.screens_duplicate_title, R.string.screens_duplicate, freeName(template.name, templates.map { it.name }),
            onName = { vm.duplicate(template.id, it) }, onDismiss = { duplicating = null },
        )
    }
    templates?.find { it.id == deleting }?.let { template ->
        ConfirmDialog(
            title = stringResource(R.string.screens_delete_title, template.name),
            text = stringResource(R.string.screens_delete_text),
            confirm = R.string.delete,
            onConfirm = { vm.delete(template) },
            onDismiss = { deleting = null },
        )
    }
}

@Composable
fun Loading(modifier: Modifier = Modifier) =
    Box(modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }

@Composable
private fun TemplateRow(
    template: TemplateSummary,
    onFill: () -> Unit,
    onEdit: () -> Unit,
    onRename: () -> Unit,
    onDuplicate: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
) = Row(
    Modifier.fillMaxWidth()
        .clickable(onClickLabel = stringResource(R.string.screens_fill_and_print), onClick = onFill)
        .padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Icon(painterResource(R.drawable.ic_print), null, tint = MaterialTheme.colorScheme.primary)
    Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
        Text(template.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(
            stringResource(R.string.screens_changed, dateTimeText(LocalContext.current, template.updatedAt)),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    IconAction(R.drawable.ic_edit, R.string.screens_edit_design, onClick = onEdit)
    Box {
        var open by remember { mutableStateOf(false) }
        IconAction(R.drawable.ic_more_vert, R.string.screens_more) { open = true }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            @Composable
            fun Entry(@StringRes label: Int, @DrawableRes icon: Int, action: () -> Unit) = DropdownMenuItem(
                text = { Text(stringResource(label)) },
                leadingIcon = { Icon(painterResource(icon), null) },
                onClick = { open = false; action() },
            )
            Entry(R.string.screens_rename, R.drawable.ic_title, onRename)
            Entry(R.string.screens_duplicate, R.drawable.ic_content_copy, onDuplicate)
            Entry(R.string.screens_export, R.drawable.ic_download, onExport)
            Entry(R.string.delete, R.drawable.ic_delete, onDelete)
        }
    }
}

@Composable
private fun NewTemplateDialog(printerWidth: Int, onCreate: (String, Int) -> Unit, onDismiss: () -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    var width by rememberSaveable { mutableStateOf<Int?>(printerWidth) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.screens_new_template)) },
        text = {
            // Android 8 would lay the keyboard over the buttons.
            val window = (LocalView.current.parent as? DialogWindowProvider)?.window
            SideEffect { window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE) }
            Column(Modifier.verticalScroll(rememberScrollState())) {
                NameField(name) { name = it }
                Text(
                    stringResource(R.string.screens_paper_width),
                    Modifier.padding(top = 16.dp),
                    style = MaterialTheme.typography.titleSmall,
                )
                PaperWidthChoice(printerWidth) { width = it }
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank() && width != null, onClick = { onCreate(name, width!!); onDismiss() }) {
                Text(stringResource(R.string.screens_create))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun NameDialog(@StringRes title: Int, @StringRes confirm: Int, proposed: String, onName: (String) -> Unit, onDismiss: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(proposed) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(title)) },
        text = { NameField(name) { name = it } },
        confirmButton = {
            TextButton(enabled = name.isNotBlank(), onClick = { onName(name); onDismiss() }) {
                Text(stringResource(confirm))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun NameField(name: String, onName: (String) -> Unit) = OutlinedTextField(
    value = name,
    onValueChange = { onName(it.take(MAX_NAME)) },
    label = { Text(stringResource(R.string.screens_template_name)) },
    singleLine = true,
    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
    modifier = Modifier.fillMaxWidth(),
)
