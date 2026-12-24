package com.receiptdesigner.ui.screens

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.keepScreenOn
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.receiptdesigner.R
import com.receiptdesigner.app
import com.receiptdesigner.printer.PrintError
import com.receiptdesigner.printer.PrintState
import com.receiptdesigner.printer.job

/**
 * What a print job is doing or how it ended, in plain words. Never says "printed": only the paper shows
 * that. Pass [PrintState.job], as feeding has its own button. [label] says what was printed, because the result can appear on the screen of another receipt.
 */
@Composable
fun PrintStatus(
    state: PrintState,
    label: String,
    onDismiss: (() -> Unit)?,
    onPrinter: (() -> Unit)? = null,
    onNewReceipt: (() -> Unit)? = null,
) {
    if (state == PrintState.Idle) return
    val failed = state is PrintState.Failed
    val printer = LocalContext.current.app.printer
    Surface(
        // Android may pause the app, and with it the printer, once the screen is off.
        if (state is PrintState.Sending) Modifier.fillMaxWidth().keepScreenOn() else Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.run { if (failed) errorContainer else secondaryContainer },
    ) {
        Column {
            if (state is PrintState.Sending) LinearProgressIndicator(Modifier.fillMaxWidth())
            Row(
                Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }
                    .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
                Arrangement.spacedBy(12.dp),
            ) {
                val icon = when (state) {
                    is PrintState.Failed -> R.drawable.ic_error
                    PrintState.Sent -> R.drawable.ic_check
                    else -> R.drawable.ic_print
                }
                Icon(painterResource(icon), null)
                Column {
                    val title = statusTitle(state)
                    Text(if (label.isEmpty()) title else stringResource(R.string.screens_job_status, label, title), style = MaterialTheme.typography.titleSmall)
                    statusHelp(state)?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                    if (state is PrintState.Failed && state.partlyPrinted) {
                        Text(stringResource(R.string.screens_partly_printed), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            FlowRow(Modifier.fillMaxWidth().padding(horizontal = 4.dp), Arrangement.End) {
                val colors = ButtonDefaults.textButtonColors(contentColor = LocalContentColor.current)
                @Composable
                fun Action(@StringRes label: Int, action: () -> Unit) =
                    TextButton(onClick = action, colors = colors) { Text(stringResource(label)) }
                if (state is PrintState.Sending) {
                    Action(R.string.screens_stop_printing, printer::cancel)
                    return@FlowRow
                }
                if (failed && onPrinter != null) Action(R.string.screens_printer_settings, onPrinter)
                if (onDismiss != null) Action(R.string.screens_close, onDismiss)
                if (onNewReceipt != null) Action(R.string.screens_new_receipt, onNewReceipt)
            }
        }
    }
}

/** For screens that only watch a job started elsewhere. */
fun printStatusBar(state: PrintState, label: String, onDismiss: () -> Unit, onPrinter: (() -> Unit)?): (@Composable ColumnScope.() -> Unit)? =
    if (state.job == PrintState.Idle) null else ({ PrintStatus(state.job, label, onDismiss, onPrinter) })

@Composable
private fun statusTitle(state: PrintState): String = when (state) {
    PrintState.Idle, is PrintState.Feeding -> ""
    is PrintState.Sending -> stringResource(R.string.screens_sending, state.copy, state.copies)
    PrintState.Sent -> stringResource(R.string.screens_sent)
    is PrintState.Failed -> stringResource(
        when (state.error) {
            PrintError.BLUETOOTH_OFF -> R.string.screens_fail_bluetooth_off
            PrintError.NO_PERMISSION -> R.string.screens_fail_permission
            PrintError.NO_PRINTER -> R.string.screens_fail_no_printer
            PrintError.UNREACHABLE -> R.string.screens_fail_unreachable
            PrintError.CONNECTION_LOST -> R.string.screens_fail_lost
            PrintError.CANCELLED -> R.string.screens_fail_cancelled
        },
    )
}

@Composable
private fun statusHelp(state: PrintState): String? = when (state) {
    PrintState.Idle, is PrintState.Feeding -> null
    is PrintState.Sending -> stringResource(R.string.screens_sending_help)
    PrintState.Sent -> stringResource(R.string.screens_sent_help)
    is PrintState.Failed -> stringResource(
        when (state.error) {
            PrintError.BLUETOOTH_OFF -> R.string.screens_fail_bluetooth_off_help
            PrintError.NO_PERMISSION -> R.string.screens_fail_permission_help
            PrintError.NO_PRINTER -> R.string.screens_fail_no_printer_help
            PrintError.UNREACHABLE -> R.string.screens_fail_unreachable_help
            PrintError.CONNECTION_LOST -> R.string.screens_fail_lost_help
            PrintError.CANCELLED -> R.string.screens_fail_cancelled_help
        },
    )
}
