package com.receiptdesigner.ui.editor

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selectableGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.receiptdesigner.R
import com.receiptdesigner.model.GridRange
import com.receiptdesigner.ui.ReceiptImage
import com.receiptdesigner.ui.warningText

private const val FEW_WARNINGS = 3

/** Exactly what will print, filled with example data, and everything that is wrong with it. */
@Composable
fun PreviewPane(vm: EditorViewModel, onShowCell: () -> Unit, modifier: Modifier = Modifier) = Column(modifier) {
    Row(
        Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp).semantics { selectableGroup() },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // The chosen one may be beyond the edge when this pane opens again.
        val chosen = remember { BringIntoViewRequester() }
        LaunchedEffect(Unit) { chosen.bringIntoView() }
        for (case in PreviewCase.entries) Box(if (case == vm.previewCase) Modifier.bringIntoViewRequester(chosen) else Modifier) {
            MarkedChip(stringResource(case.label), case == vm.previewCase) { vm.choose(case) }
        }
    }
    val result = vm.preview ?: return@Column
    var all by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp, 0.dp, 16.dp, 16.dp)) {
        val warnings = result.warnings
        Text(
            if (warnings.isEmpty()) stringResource(R.string.editor_no_warnings)
            else pluralStringResource(R.plurals.editor_warnings, warnings.size, warnings.size),
            Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.titleSmall,
        )
        for (warning in if (all) warnings else warnings.take(FEW_WARNINGS)) {
            val row = warning.row
            val column = warning.column
            val blocks = warning.kind.blocksPrinting
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).then(
                    if (row == null || column == null) Modifier
                    else Modifier.clickable(onClickLabel = stringResource(R.string.editor_show_cell)) {
                        vm.select(GridRange(row, column, row, column))
                        onShowCell()
                    },
                ),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    painterResource(if (blocks) R.drawable.ic_error else R.drawable.ic_warning),
                    stringResource(if (blocks) R.string.editor_blocks_printing else R.string.editor_only_warning),
                    tint = if (blocks) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary,
                )
                val text = warningText(warning.copy(row = null, column = null))
                val cell = if (row == null || column == null) null else rangeName(GridRange(row, column, row, column))
                Text(if (cell == null) text else stringResource(R.string.editor_cell_named, cell, text), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                if (row != null) Icon(painterResource(R.drawable.ic_arrow_forward), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (warnings.size > FEW_WARNINGS) TextButton({ all = !all }) {
            Text(if (all) stringResource(R.string.editor_fewer_warnings) else stringResource(R.string.editor_all_warnings, warnings.size))
        }
        ReceiptImage(result.bitmap, Modifier.fillMaxWidth())
    }
}
