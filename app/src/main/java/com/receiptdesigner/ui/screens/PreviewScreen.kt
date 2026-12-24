package com.receiptdesigner.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import androidx.compose.ui.unit.sp
import com.receiptdesigner.R
import com.receiptdesigner.model.ReceiptData
import com.receiptdesigner.model.Template
import com.receiptdesigner.printer.PrintState
import com.receiptdesigner.printer.busy
import com.receiptdesigner.render.RenderResult
import com.receiptdesigner.render.Renderer
import com.receiptdesigner.storage.PrinterSettings
import com.receiptdesigner.ui.IconAction
import com.receiptdesigner.ui.warningText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A finished render together with exactly what it was made from. */
class Preview(val template: Template, val data: ReceiptData, val result: RenderResult) {
    companion object {
        suspend fun of(renderer: Renderer, template: Template, data: ReceiptData) =
            withContext(Dispatchers.Default) { Preview(template, data, renderer.render(template, data)) }
    }
}

/** Why Print is disabled, or null if it can go ahead. */
fun blockReason(preview: Preview, settings: PrinterSettings, copies: Int?): UiText? {
    val width = preview.template.paperWidth
    return when {
        preview.result.bitmap.height == 0 -> UiText(R.string.screens_block_empty)
        !preview.result.canPrint -> UiText(R.string.screens_block_problems)
        width > settings.paperWidth -> UiText(R.string.screens_block_too_wide, width, settings.paperWidth)
        settings.address.isEmpty() -> UiText(R.string.screens_block_no_printer)
        copies == null || copies !in 1..99 -> UiText(R.string.screens_block_copies)
        else -> null
    }
}

/** The step before printing, for new receipts and for reprints. [preview] is null while it is being made. */
@Composable
fun PreviewScreen(
    title: String,
    preview: Preview?,
    settings: PrinterSettings?,
    state: PrintState,
    again: Boolean,
    onBack: () -> Unit,
    onPrinter: () -> Unit,
    onPrint: (copies: Int, settings: PrinterSettings) -> Unit,
    status: @Composable ColumnScope.() -> Unit,
) {
    val viewer = remember { ViewerState() }
    var copies by rememberSaveable { mutableStateOf("1") }
    ScreenScaffold(
        title = title,
        onBack = onBack,
        actions = {
            if ((preview?.result?.bitmap?.height ?: 0) == 0) return@ScreenScaffold
            IconAction(R.drawable.ic_zoom_out, R.string.screens_zoom_out, enabled = viewer.zoom > 1f) { viewer.zoomBy(1 / 1.5f) }
            IconAction(R.drawable.ic_zoom_in, R.string.screens_zoom_in, enabled = viewer.zoom < MAX_ZOOM) { viewer.zoomBy(1.5f) }
        },
        bottom = status,
    ) { padding ->
        if (preview == null || settings == null) {
            Loading(Modifier.padding(padding))
            return@ScreenScaffold
        }
        val image = @Composable { modifier: Modifier ->
            if (preview.result.bitmap.height > 0) ReceiptViewer(preview.result.bitmap, viewer, modifier)
            else Box(modifier, Alignment.Center) { Text(stringResource(R.string.screens_empty_receipt)) }
        }
        val controls = @Composable { modifier: Modifier ->
            Controls(preview, settings, state, again, copies, { copies = it }, onPrinter, onPrint, modifier)
        }
        BoxWithConstraints(Modifier.padding(padding).fillMaxSize()) {
            val height = maxHeight
            if (maxWidth >= 600.dp) Row {
                image(Modifier.weight(1f).fillMaxHeight())
                controls(Modifier.width(320.dp).fillMaxHeight())
            } else Column {
                image(Modifier.weight(1f).fillMaxWidth())
                controls(Modifier.fillMaxWidth().heightIn(max = height * 0.65f))
            }
        }
    }
}

@Composable
private fun Controls(
    preview: Preview,
    settings: PrinterSettings,
    state: PrintState,
    again: Boolean,
    copies: String,
    onCopies: (String) -> Unit,
    onPrinter: () -> Unit,
    onPrint: (Int, PrinterSettings) -> Unit,
    modifier: Modifier,
) = Column(modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
    val count = copies.toIntOrNull()
    val reason = blockReason(preview, settings, count)
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), Arrangement.spacedBy(4.dp)) {
        // Blocking ones first: they are what has to be fixed.
        for (warning in preview.result.warnings.sortedByDescending { it.kind.blocksPrinting }) {
            Notice(warningText(warning), blocking = warning.kind.blocksPrinting)
        }
        if (preview.template.paperWidth < settings.paperWidth) {
            Notice(stringResource(R.string.screens_narrower, preview.template.paperWidth, settings.paperWidth), blocking = false)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (settings.address.isEmpty()) stringResource(R.string.screens_no_printer_chosen)
                else stringResource(R.string.screens_printer_named, settings.name),
                Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            TextButton(onClick = onPrinter) {
                Text(stringResource(if (settings.address.isEmpty()) R.string.screens_choose_printer else R.string.screens_change))
            }
        }
        Row(Modifier.fillMaxWidth(), Arrangement.End, Alignment.CenterVertically) {
            val focus = LocalFocusManager.current
            IconAction(R.drawable.ic_remove, R.string.screens_fewer_copies, enabled = (count ?: 0) > 1) {
                onCopies((count!! - 1).toString())
            }
            OutlinedTextField(
                value = copies,
                onValueChange = { new -> onCopies(digits(new).take(2)) },
                label = { Text(stringResource(R.string.screens_copies)) },
                isError = count !in 1..99,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(textAlign = TextAlign.Center),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
                // Grows with the 12 sp label, or large type breaks it in two.
                modifier = Modifier.width(with(LocalDensity.current) { max(104.dp, 12.sp.toDp() * 4 + 40.dp) }),
            )
            IconAction(R.drawable.ic_add, R.string.screens_more_copies, enabled = (count ?: 0) < 99) {
                onCopies(((count ?: 0) + 1).toString())
            }
        }
        if (settings.address.isNotEmpty()) FeedButton(state, settings.address)
    }
    if (reason != null) Text(
        text(reason),
        Modifier.padding(top = 4.dp),
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodyMedium,
    )
    Button(
        onClick = { onPrint(count!!, settings) },
        enabled = reason == null && !state.busy,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 52.dp),
    ) {
        Icon(painterResource(R.drawable.ic_print), null, Modifier.padding(end = 8.dp))
        Text(stringResource(if (again) R.string.screens_print_again else R.string.screens_print))
    }
}

@Composable
private fun Notice(text: String, blocking: Boolean) = Row(
    Modifier.fillMaxWidth().padding(vertical = 4.dp),
    Arrangement.spacedBy(12.dp),
) {
    val colors = MaterialTheme.colorScheme
    Icon(
        painterResource(if (blocking) R.drawable.ic_error else R.drawable.ic_warning),
        contentDescription = stringResource(if (blocking) R.string.screens_must_fix else R.string.screens_warning),
        tint = if (blocking) colors.error else colors.tertiary,
    )
    Text(text, style = MaterialTheme.typography.bodyMedium)
}
