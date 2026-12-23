package com.receiptdesigner.ui.screens

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import com.receiptdesigner.R
import com.receiptdesigner.model.Field
import com.receiptdesigner.model.FieldType
import com.receiptdesigner.model.Limits
import com.receiptdesigner.model.shown
import com.receiptdesigner.ui.IconAction
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

@Composable
private fun Field.title(): String {
    val name = when (key) {
        ITEM_NAME -> stringResource(R.string.screens_item_name)
        ITEM_QTY -> stringResource(R.string.screens_quantity)
        ITEM_PRICE -> stringResource(R.string.screens_price)
        else -> label.ifBlank { key }
    }
    return if (required) stringResource(R.string.screens_required, name) else name
}

/** One labelled input. [touched] decides whether an empty or unfinished value is already an error. */
@Composable
fun FieldInput(
    field: Field,
    raw: String,
    touched: Boolean,
    takeFocus: Boolean,
    onFocusTaken: () -> Unit,
    onRaw: (String) -> Unit,
    onLeave: () -> Unit,
    onDone: (() -> Unit)? = null,
) {
    val focusRequester = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    if (takeFocus) LaunchedEffect(field.key) {
        focusRequester.requestFocus()
        onFocusTaken()
    }
    val modifier = Modifier.fillMaxWidth().focusRequester(focusRequester).onFocusChanged {
        if (focused && !it.isFocused) onLeave()
        focused = it.isFocused
    }
    // Paisa are refused at once; other values may still be incomplete while they are typed.
    val error = field.error(raw)?.takeIf { touched || field.type == FieldType.MONEY && raw.isNotBlank() }
    val support: (@Composable () -> Unit)? = error?.let { { Text(stringResource(it)) } }

    if (field.type == FieldType.DATE) {
        DateInput(field, raw, modifier, support, onRaw)
        return
    }

    val shown = field.shown(raw)
    var edit by remember { mutableStateOf(TextFieldValue(shown, TextRange(shown.length))) }
    val value = if (edit.text == shown) edit else TextFieldValue(shown, TextRange(shown.length))
    val number = field.type != FieldType.TEXT
    // Numbers are replaced more often than corrected. One frame later, so a tap does not undo it.
    if (number && focused) LaunchedEffect(field.key) { edit = value.copy(selection = TextRange(0, value.text.length)) }

    OutlinedTextField(
        value = value,
        onValueChange = { new ->
            val newRaw = if (new.text == shown) raw else field.raw(new.text, Limits.MAX_TEXT)
            if (newRaw != null) {
                edit = new
                if (newRaw != raw) onRaw(newRaw)
            }
        },
        modifier = modifier,
        label = { Text(field.title()) },
        prefix = if (field.type == FieldType.MONEY) ({ Text(stringResource(R.string.screens_rupees)) }) else null,
        isError = error != null,
        supportingText = support,
        singleLine = '\n' !in shown,
        keyboardOptions = KeyboardOptions(
            capitalization = if (number) KeyboardCapitalization.None else KeyboardCapitalization.Sentences,
            keyboardType = when {
                field.type == FieldType.TEXT -> KeyboardType.Text
                field.type == FieldType.MONEY || field.key == ITEM_QTY -> KeyboardType.Number
                else -> KeyboardType.Decimal
            },
            imeAction = if (onDone == null) ImeAction.Next else ImeAction.Done,
        ),
        keyboardActions = KeyboardActions(onDone = { onDone?.invoke() }),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DateInput(
    field: Field,
    raw: String,
    modifier: Modifier,
    support: (@Composable () -> Unit)?,
    onRaw: (String) -> Unit,
) {
    var picking by rememberSaveable { mutableStateOf(false) }
    val interactions = remember { MutableInteractionSource() }
    LaunchedEffect(interactions) {
        interactions.interactions.collect { if (it is PressInteraction.Release) picking = true }
    }
    val date = parseDate(raw)
    OutlinedTextField(
        // Day first, as it prints.
        value = date?.run { "%02d-%02d-%04d".format(java.util.Locale.ROOT, dayOfMonth, monthValue, year) } ?: raw,
        onValueChange = {},
        readOnly = true,
        modifier = modifier,
        label = { Text(field.title()) },
        trailingIcon = { IconAction(R.drawable.ic_calendar_today, R.string.screens_choose_date) { picking = true } },
        isError = support != null,
        supportingText = support,
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
        interactionSource = interactions,
    )
    if (!picking) return
    val state = rememberDatePickerState(
        (date ?: LocalDate.now()).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
    )
    DatePickerDialog(
        onDismissRequest = { picking = false },
        confirmButton = {
            TextButton(
                enabled = state.selectedDateMillis != null,
                onClick = {
                    onRaw(Instant.ofEpochMilli(state.selectedDateMillis!!).atZone(ZoneOffset.UTC).toLocalDate().toString())
                    picking = false
                },
            ) { Text(stringResource(R.string.ok)) }
        },
        dismissButton = {
            if (raw.isNotEmpty()) TextButton(onClick = { onRaw(""); picking = false }) {
                Text(stringResource(R.string.screens_clear_date))
            }
            TextButton(onClick = { picking = false }) { Text(stringResource(R.string.cancel)) }
        },
    ) { DatePicker(state, Modifier.verticalScroll(rememberScrollState())) }
}
