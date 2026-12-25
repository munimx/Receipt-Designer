package com.receiptdesigner.ui.editor

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.receiptdesigner.R
import com.receiptdesigner.app
import com.receiptdesigner.model.GridRange
import com.receiptdesigner.model.Template
import com.receiptdesigner.ui.IconAction
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

@Composable
fun EditorScreen(templateId: String, onBack: () -> Unit, onFill: () -> Unit) {
    val app = LocalContext.current.app
    EditorScreen(
        viewModel { EditorViewModel(templateId, app.repository, app.renderer::render, app.scope, createSavedStateHandle()) }, onBack, onFill,
    )
}

@Composable
fun EditorScreen(vm: EditorViewModel, onBack: () -> Unit, onFill: () -> Unit) {
    val snackbar = remember { SnackbarHostState() }
    val resources = LocalResources.current
    LaunchedEffect(vm) { vm.messages.collectLatest { snackbar.showSnackbar(resources.getString(it.id, *it.args)) } }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { vm.save() }

    val scope = rememberCoroutineScope()
    val notSaved = stringResource(R.string.editor_save_failed)
    val leaveAnyway = stringResource(R.string.editor_leave_anyway)
    fun leave(go: () -> Unit) {
        scope.launch {
            val stored = vm.save().await()
            if (stored || snackbar.showSnackbar(notSaved, leaveAnyway, duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed) go()
        }
    }
    BackHandler { leave(onBack) }

    val viewport = rememberSaveable(saver = Viewport.Saver) { Viewport() }
    var showFields by rememberSaveable { mutableStateOf(false) }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Box(Modifier.safeDrawingPadding()) {
            val template = vm.template
            val error = vm.loadError
            val pixels = vm.pixels
            when {
                error != null -> Column(
                    Modifier.fillMaxSize().padding(24.dp), Arrangement.spacedBy(16.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
                ) {
                    Text(stringResource(error.id, *error.args), textAlign = TextAlign.Center)
                    Button(onBack) { Text(stringResource(R.string.back)) }
                }
                template == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                pixels != null -> PixelPage(pixels, vm.pixelRoom(), vm::closePixels)
                showFields -> FieldsPage(vm, template) { showFields = false }
                else -> Workspace(vm, template, viewport, { leave(onBack) }, { leave(onFill) }, { showFields = true }, snackbar)
            }
            if (template == null || pixels != null || showFields) SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
        }
    }
}

@Composable
private fun Workspace(
    vm: EditorViewModel, template: Template, viewport: Viewport,
    onBack: () -> Unit, onFill: () -> Unit, onFields: () -> Unit, snackbar: SnackbarHostState,
) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val height = maxHeight
    val typing = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    /** The panel stands beside the grid instead of below it. */
    val beside = maxWidth >= 600.dp
    /** Grid and preview are both visible. */
    val both = maxWidth >= 840.dp
    var previewing by rememberSaveable { mutableStateOf(false) }
    var showPaper by rememberSaveable { mutableStateOf(false) }

    val tools = @Composable { modifier: Modifier ->
        if (!both) ViewSwitch(previewing, vm.preview?.warnings?.size ?: 0, modifier) { previewing = it }
        IconAction(R.drawable.ic_undo, R.string.editor_undo, vm.canUndo, vm::undo)
        IconAction(R.drawable.ic_redo, R.string.editor_redo, vm.canRedo, vm::redo)
        TemplateMenu(onFields) { showPaper = true }
    }
    Column {
        Row(Modifier.padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconAction(R.drawable.ic_arrow_back, R.string.back, onClick = onBack)
            Text(
                template.name, Modifier.weight(1f).padding(end = 8.dp),
                style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            if (beside) tools(Modifier.width(240.dp).padding(horizontal = 8.dp))
            Button(onFill, contentPadding = ButtonDefaults.ButtonWithIconContentPadding) {
                Icon(painterResource(R.drawable.ic_print), null)
                Text("  " + stringResource(R.string.editor_fill_print), maxLines = 1)
            }
        }
        // On a small phone the keyboard leaves too little room for a second bar.
        if (!beside && !(typing && height < 420.dp)) {
            Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) { tools(Modifier.weight(1f)) }
        }

        val grid = @Composable { modifier: Modifier ->
            Box(modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
                if (template.rows.isEmpty()) {
                    Button({ vm.insertRow(0) }, Modifier.align(Alignment.Center)) { Text(stringResource(R.string.editor_add_row)) }
                } else GridView(vm, viewport, Modifier.fillMaxSize())
            }
        }
        val preview = @Composable { modifier: Modifier -> PreviewPane(vm, { previewing = false }, modifier) }
        val selection = vm.selection?.let(template::clip)
        val messages = @Composable { SnackbarHost(snackbar, Modifier.align(Alignment.CenterHorizontally)) }

        if (beside) Row(Modifier.weight(1f)) {
            Box(Modifier.weight(1f).fillMaxHeight()) {
                if (previewing && !both) preview(Modifier.fillMaxSize()) else grid(Modifier.fillMaxSize())
                SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
            }
            if (both) preview(Modifier.weight(1f).fillMaxHeight())
            if (selection != null && (both || !previewing)) {
                VerticalDivider()
                CellPanel(vm, template, selection, onFields, Modifier.width(320.dp).fillMaxHeight())
            }
        } else if (previewing) {
            preview(Modifier.weight(1f))
            messages()
        } else {
            grid(Modifier.weight(1f).fillMaxWidth())
            messages()
            if (selection == null) {
                if (template.rows.isNotEmpty()) StartBar({ vm.insertRow(template.rows.size) }) { vm.insertColumn(template.columns.size) }
            } else PanelBelow(vm, template, selection, height * if (typing) 0.55f else 0.48f, onFields)
        }
    }
    if (showPaper) PaperDialog(vm, template) { showPaper = false }
}

/** Shown while nothing is selected. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StartBar(onAddRow: () -> Unit, onAddColumn: () -> Unit) = Column(Modifier.fillMaxWidth().padding(16.dp, 8.dp)) {
    Text(stringResource(R.string.editor_start_hint), style = MaterialTheme.typography.bodyMedium)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Action(R.string.editor_add_row, R.drawable.ic_add, onClick = onAddRow)
        Action(R.string.editor_add_column, R.drawable.ic_add, onClick = onAddColumn)
    }
}

@Composable
private fun PanelBelow(vm: EditorViewModel, template: Template, selection: GridRange, height: Dp, onFields: () -> Unit) {
    var folded by rememberSaveable { mutableStateOf(false) }
    CellPanel(
        vm, template, selection, onFields,
        if (folded) Modifier.fillMaxWidth() else Modifier.fillMaxWidth().height(height), folded, { folded = it },
    )
}

@Composable
private fun ViewSwitch(previewing: Boolean, warnings: Int, modifier: Modifier, onChange: (Boolean) -> Unit) =
    SingleChoiceSegmentedButtonRow(modifier) {
        SegmentedButton(!previewing, { onChange(false) }, SegmentedButtonDefaults.itemShape(0, 2)) {
            Text(stringResource(R.string.editor_grid), maxLines = 1)
        }
        SegmentedButton(
            previewing, { onChange(true) }, SegmentedButtonDefaults.itemShape(1, 2),
            icon = {
                if (warnings > 0 && !previewing) {
                    Icon(painterResource(R.drawable.ic_warning), pluralStringResource(R.plurals.editor_warnings, warnings, warnings), tint = MaterialTheme.colorScheme.tertiary)
                } else SegmentedButtonDefaults.Icon(previewing)
            },
        ) { Text(stringResource(R.string.editor_preview), maxLines = 1) }
    }

@Composable
private fun TemplateMenu(onFields: () -> Unit, onPaper: () -> Unit) = Box {
    var open by remember { mutableStateOf(false) }
    IconAction(R.drawable.ic_more_vert, R.string.editor_more_actions) { open = true }
    DropdownMenu(open, { open = false }) {
        DropdownMenuItem({ Text(stringResource(R.string.editor_fields)) }, { open = false; onFields() })
        DropdownMenuItem({ Text(stringResource(R.string.editor_paper)) }, { open = false; onPaper() })
    }
}
