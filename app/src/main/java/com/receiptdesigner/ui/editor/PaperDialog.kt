package com.receiptdesigner.ui.editor

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.receiptdesigner.R
import com.receiptdesigner.model.Limits
import com.receiptdesigner.model.MIN_COLUMN_WIDTH
import com.receiptdesigner.model.Template
import com.receiptdesigner.model.withPaper
import com.receiptdesigner.ui.screens.PaperWidthChoice

@Composable
fun PaperDialog(vm: EditorViewModel, template: Template, onClose: () -> Unit) {
    var width by rememberSaveable { mutableStateOf<Int?>(template.paperWidth) } // null while the typed one is not usable
    var margin by rememberSaveable { mutableStateOf(template.margin) }
    var marginWrong by remember { mutableStateOf(false) }
    val least = template.columns.size * MIN_COLUMN_WIDTH + 2 * margin
    val tooNarrow = width?.let { it < least } == true
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.editor_paper)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Hint(stringResource(R.string.editor_paper_hint))
                PaperWidthChoice(template.paperWidth) { width = it }
                NumberField(stringResource(R.string.editor_margin), margin, 0..Limits.MAX_MARGIN, steps = true, onWrong = { marginWrong = it }) { margin = it }
                Hint(stringResource(R.string.editor_margin_hint))
                if (tooNarrow) Text(stringResource(R.string.editor_paper_columns, template.columns.size, least))
            }
        },
        confirmButton = {
            TextButton({ if (vm.edit { it.withPaper(width!!, margin) }) onClose() }, enabled = width != null && !tooNarrow && !marginWrong) {
                Text(stringResource(R.string.ok))
            }
        },
        dismissButton = { TextButton(onClose) { Text(stringResource(R.string.cancel)) } },
    )
}
