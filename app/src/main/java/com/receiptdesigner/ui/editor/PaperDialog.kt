package com.receiptdesigner.ui.editor

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.receiptdesigner.R
import com.receiptdesigner.model.Limits
import com.receiptdesigner.model.MIN_COLUMN_WIDTH
import com.receiptdesigner.model.Template
import com.receiptdesigner.model.withPaperWidth

private const val CUSTOM = 0

@Composable
fun PaperDialog(vm: EditorViewModel, template: Template, onClose: () -> Unit) {
    var choice by rememberSaveable { mutableIntStateOf(template.paperWidth.takeIf { it == 384 || it == 576 } ?: CUSTOM) }
    var typed by rememberSaveable { mutableStateOf(template.paperWidth.toString()) }
    val width = if (choice == CUSTOM) typed.toIntOrNull() ?: 0 else choice
    val least = template.columns.size * MIN_COLUMN_WIDTH
    val problem = when {
        width % 8 != 0 || width !in 8..Limits.MAX_PAPER_WIDTH -> stringResource(R.string.editor_paper_invalid, Limits.MAX_PAPER_WIDTH)
        width < least -> stringResource(R.string.editor_paper_columns, template.columns.size, least)
        else -> null
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.editor_paper)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Hint(stringResource(R.string.editor_paper_hint))
                Column(Modifier.selectableGroup()) {
                    for (option in listOf(384, 576, CUSTOM)) Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(choice == option, role = Role.RadioButton) { choice = option },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(choice == option, null)
                        Text("  " + stringResource(when (option) {
                            384 -> R.string.editor_paper_58
                            576 -> R.string.editor_paper_80
                            else -> R.string.editor_paper_custom
                        }))
                    }
                }
                if (choice == CUSTOM) OutlinedTextField(
                    typed, { text -> if (text.length <= 5 && text.all { it in '0'..'9' }) typed = text },
                    label = { Text(stringResource(R.string.editor_paper_width)) },
                    isError = problem != null, supportingText = problem?.let { { Text(it) } }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                ) else if (problem != null) Text(problem)
            }
        },
        confirmButton = {
            TextButton({ if (vm.edit { it.withPaperWidth(width) }) onClose() }, enabled = problem == null) { Text(stringResource(R.string.ok)) }
        },
        dismissButton = { TextButton(onClose) { Text(stringResource(R.string.cancel)) } },
    )
}
