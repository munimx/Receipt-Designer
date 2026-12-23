package com.receiptdesigner.ui.editor

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.receiptdesigner.R
import com.receiptdesigner.model.Field
import com.receiptdesigner.model.FieldType
import com.receiptdesigner.model.Limits
import com.receiptdesigner.model.Template
import com.receiptdesigner.ui.IconAction
import java.time.LocalDate

private const val MAX_LABEL = 100
private const val MILLIS_PER_DAY = 86_400_000L

private val FieldType.label get() = when (this) {
    FieldType.TEXT -> R.string.editor_type_text
    FieldType.NUMBER -> R.string.editor_type_number
    FieldType.MONEY -> R.string.editor_type_money
    FieldType.DATE -> R.string.editor_type_date
}

/** The values this template asks for: one list for the receipt and one for every item. */
@Composable
fun FieldsPage(vm: EditorViewModel, template: Template, onClose: () -> Unit) {
    /** Null: the list. A key: that field. "" or "item.": a new field. */
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    val open = editing
    if (open != null && (open == "" || open == ITEM_PREFIX || template.fields.any { it.key == open })) {
        key(open) { FieldForm(vm, template, open) { editing = null } }
        return
    }
    BackHandler(onBack = onClose)
    Column(Modifier.fillMaxSize()) {
        PageBar(stringResource(R.string.editor_fields), onClose)
        LazyColumn {
            for (ofItem in listOf(false, true)) {
                item {
                    Column(Modifier.padding(16.dp, 16.dp, 16.dp, 4.dp)) {
                        SectionTitle(stringResource(if (ofItem) R.string.editor_item_fields else R.string.editor_receipt_fields))
                        Hint(stringResource(if (ofItem) R.string.editor_item_fields_hint else R.string.editor_receipt_fields_hint))
                    }
                }
                items(template.fields.filter { it.isItem == ofItem }, { it.key }) { field ->
                    Column(
                        Modifier.fillMaxWidth().clickable { editing = field.key }.heightIn(min = 56.dp).padding(16.dp, 8.dp),
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(field.label.ifBlank { field.key }, style = MaterialTheme.typography.bodyLarge)
                        val type = stringResource(field.type.label)
                        Hint("{${field.key}}  " + if (field.required) stringResource(R.string.editor_type_required, type) else type)
                    }
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                }
                item {
                    TextButton(
                        {
                            if (template.fields.size < Limits.MAX_FIELDS) editing = if (ofItem) ITEM_PREFIX else ""
                            else vm.say(R.string.editor_too_many_fields, Limits.MAX_FIELDS)
                        }, Modifier.padding(horizontal = 4.dp),
                    ) { Text(stringResource(if (ofItem) R.string.editor_add_item_field else R.string.editor_add_receipt_field)) }
                }
            }
        }
    }
}

@Composable
fun PageBar(title: String, onClose: () -> Unit, actions: @Composable () -> Unit = {}) = Row(
    Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically,
) {
    IconAction(R.drawable.ic_arrow_back, R.string.back, onClick = onClose)
    Text(title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
    actions()
}

/** [opened] is the key of an existing field, or just its prefix for a new one. */
@Composable
private fun FieldForm(vm: EditorViewModel, template: Template, opened: String, onClose: () -> Unit) {
    val old = template.fields.firstOrNull { it.key == opened }
    val prefix = if (opened.startsWith(ITEM_PREFIX)) ITEM_PREFIX else ""
    var label by rememberSaveable { mutableStateOf(old?.label.orEmpty()) }
    var name by rememberSaveable { mutableStateOf(old?.key.orEmpty().removePrefix(prefix)) }
    // A new field's key follows its label until the user types one.
    var ownName by rememberSaveable { mutableStateOf(old != null) }
    var type by rememberSaveable { mutableStateOf(old?.type ?: FieldType.TEXT) }
    var default by rememberSaveable { mutableStateOf(old?.let { typedDefault(it.type, it.default) }.orEmpty()) }
    var required by rememberSaveable { mutableStateOf(old?.required == true) }
    var tried by rememberSaveable { mutableStateOf(false) }
    var asking by rememberSaveable { mutableStateOf<String?>(null) }

    val problem = template.keyProblem(prefix + name, old?.key)
    val raw = rawDefault(type, default)
    val changed = label != old?.label.orEmpty() || name != old?.key.orEmpty().removePrefix(prefix) ||
        type != (old?.type ?: FieldType.TEXT) || raw != old?.default.orEmpty() || required != (old?.required == true)
    fun close() { if (changed) asking = "discard" else onClose() }
    fun save() {
        tried = true
        if (problem != null || raw == null) return
        val field = Field(prefix + name, label.trim().ifBlank { name }, type, raw, required)
        if (vm.edit { it.putField(old?.key, field) }) onClose()
    }
    BackHandler(onBack = ::close)

    Column(Modifier.fillMaxSize()) {
        PageBar(stringResource(if (old == null) R.string.editor_new_field else R.string.editor_edit_field), ::close) {
            if (old != null) IconAction(R.drawable.ic_delete, R.string.editor_delete_field) { asking = "delete" }
            Button(::save) { Text(stringResource(R.string.save)) }
        }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(16.dp)) {
            OutlinedTextField(
                label, {
                    label = it.take(MAX_LABEL)
                    if (!ownName) name = suggestKey(label)
                },
                Modifier.fillMaxWidth(), singleLine = true,
                label = { Text(stringResource(R.string.editor_field_label)) },
                supportingText = { Text(stringResource(R.string.editor_field_label_hint)) },
            )
            val showProblem = problem != null && (tried || name.isNotEmpty())
            OutlinedTextField(
                name, { name = it.trim().take(MAX_LABEL); ownName = true },
                Modifier.fillMaxWidth(), singleLine = true,
                label = { Text(stringResource(R.string.editor_field_key)) },
                prefix = if (prefix.isEmpty()) null else { { Text(prefix) } },
                isError = showProblem,
                supportingText = {
                    Text(if (showProblem) stringResource(problem) else stringResource(R.string.editor_field_key_hint, prefix + name.ifEmpty { "key" }))
                },
            )
            ChoiceChips(stringResource(R.string.editor_field_type), FieldType.entries, type, { stringResource(it.label) }) {
                type = it
                if (rawDefault(it, default) == null) default = ""
            }
            DefaultValue(type, default, wrong = raw == null) { default = it }
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(required, role = Role.Switch) { required = it },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.editor_required))
                    Hint(stringResource(R.string.editor_required_hint))
                }
                Switch(required, null)
            }
        }
    }

    if (asking != null) {
        val deleting = asking == "delete"
        val uses = if (deleting) template.usesOf(opened) else 0
        AlertDialog(
            onDismissRequest = { asking = null },
            title = { Text(stringResource(if (deleting) R.string.editor_delete_field_ask else R.string.editor_discard_ask)) },
            text = if (uses == 0) null else { { Text(pluralStringResource(R.plurals.editor_field_uses, uses, uses)) } },
            confirmButton = {
                TextButton({
                    if (deleting) vm.edit { t -> t.copy(fields = t.fields.filter { it.key != opened }) }
                    onClose()
                }) { Text(stringResource(if (deleting) R.string.delete else R.string.editor_discard)) }
            },
            dismissButton = { TextButton({ asking = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DefaultValue(type: FieldType, value: String, wrong: Boolean, onChange: (String) -> Unit) {
    if (type != FieldType.DATE) {
        OutlinedTextField(
            value, { onChange(it.take(Limits.MAX_TEXT)) }, Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.editor_default)) },
            prefix = if (type == FieldType.MONEY) { { Text("Rs ") } } else null,
            isError = wrong,
            supportingText = {
                Text(stringResource(when {
                    !wrong -> R.string.editor_default_hint
                    type == FieldType.MONEY -> R.string.editor_default_money
                    else -> R.string.editor_default_number
                }))
            },
            singleLine = type != FieldType.TEXT, maxLines = 4,
            keyboardOptions = KeyboardOptions(keyboardType = if (type == FieldType.TEXT) KeyboardType.Text else KeyboardType.Number),
        )
        return
    }
    var picking by rememberSaveable { mutableStateOf(false) }
    Column {
        Text(stringResource(R.string.editor_default), style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // Shown the way it prints.
            OutlinedButton({ picking = true }) { Text(if (value.isEmpty()) stringResource(R.string.editor_pick_date) else value.split("-").reversed().joinToString("-")) }
            if (value.isNotEmpty()) TextButton({ onChange("") }) { Text(stringResource(R.string.editor_clear)) }
        }
    }
    if (picking) {
        val start = (if (value.isEmpty() || wrong) LocalDate.now() else LocalDate.parse(value)).toEpochDay() * MILLIS_PER_DAY
        val state = rememberDatePickerState(start)
        DatePickerDialog(
            onDismissRequest = { picking = false },
            confirmButton = {
                TextButton({
                    state.selectedDateMillis?.let { onChange(LocalDate.ofEpochDay(it / MILLIS_PER_DAY).toString()) }
                    picking = false
                }) { Text(stringResource(R.string.ok)) }
            },
            dismissButton = { TextButton({ picking = false }) { Text(stringResource(R.string.cancel)) } },
        ) { DatePicker(state, Modifier.verticalScroll(rememberScrollState())) }
    }
}
