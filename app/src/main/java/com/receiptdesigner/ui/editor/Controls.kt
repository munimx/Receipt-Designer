package com.receiptdesigner.ui.editor

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.receiptdesigner.R
import com.receiptdesigner.model.AUTO_SIZE
import com.receiptdesigner.model.latinDigits

@Composable
fun SectionTitle(text: String) =
    Text(text, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)

/** The label of a property, marked when the selected cells differ. */
@Composable
fun propertyLabel(label: String, mixed: Boolean) = if (mixed) stringResource(R.string.editor_label_mixed, label) else label

/**
 * One choice out of several; [selected] is null when the cells differ. A tick marks the choice, so it
 * does not depend on colour.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T : Any> ChoiceChips(
    label: String, options: List<T>, selected: T?, name: @Composable (T) -> String, onSelect: (T) -> Unit,
) = Column {
    Text(propertyLabel(label, selected == null), style = MaterialTheme.typography.labelLarge)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (option in options) MarkedChip(name(option), option == selected) { onSelect(option) }
    }
}

/** [on] is null when the cells differ; tapping then switches it on for all. */
@Composable
fun ToggleChip(label: String, on: Boolean?, onChange: (Boolean) -> Unit) =
    if (on == null) MarkedChip(propertyLabel(label, true), false, R.drawable.ic_remove) { onChange(true) }
    else MarkedChip(label, on) { onChange(!on) }

@Composable
fun MarkedChip(label: String, selected: Boolean, @DrawableRes icon: Int? = null, onClick: () -> Unit) {
    val shown = if (selected) R.drawable.ic_check else icon
    FilterChip(
        selected = selected, onClick = onClick, label = { Text(label) },
        leadingIcon = shown?.let { { Icon(painterResource(it), null, Modifier.size(FilterChipDefaults.IconSize)) } },
    )
}

/**
 * A whole number that is applied as soon as it is within [range]. Until then the field explains the
 * limits and the value is what it was before typing. [value] is null when the selected cells differ.
 */
@Composable
fun NumberField(
    label: String, value: Int?, range: IntRange, modifier: Modifier = Modifier, steps: Boolean = false,
    /** What to show for [AUTO_SIZE]. */
    auto: Int? = null, onWrong: (Boolean) -> Unit = {}, onChange: (Int) -> Unit,
) {
    val shown = if (value == AUTO_SIZE && auto != null) auto else value
    val actual = shown?.toString()
    var focused by remember { mutableStateOf(false) }
    var typed by remember { mutableStateOf(actual.orEmpty()) }
    var before by remember { mutableStateOf(value) }
    var sent by remember { mutableStateOf(value) }
    fun send(number: Int) {
        if (number == sent) return // not [value]: a second key can come before the next composition
        sent = number
        onChange(number)
    }
    // Undo or a step button changed the value under the cursor.
    LaunchedEffect(value) {
        if (value != sent) {
            typed = actual.orEmpty()
            before = value
            sent = value
        }
    }
    val wrong = focused && (if (typed.isEmpty()) value != null else typed.toIntOrNull()?.let { it in range } != true)
    LaunchedEffect(wrong) { onWrong(wrong) }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        if (steps) StepButton(R.drawable.ic_remove, R.string.editor_less, label, shown != null && shown > range.first) { onChange(shown!! - 1) }
        OutlinedTextField(
            value = if (focused) typed else actual ?: stringResource(R.string.editor_mixed),
            onValueChange = { new ->
                val text = latinDigits(new)
                if (text.length > 5 || text.any { it !in '0'..'9' }) return@OutlinedTextField
                typed = text
                // "500" passes through "50": when it ends up out of range, that must not stay behind.
                (text.toIntOrNull()?.takeIf { it in range } ?: before)?.let(::send)
            },
            label = { Text(label, maxLines = 1) },
            isError = wrong,
            supportingText = if (wrong) { { Text(stringResource(R.string.editor_between, range.first, range.last)) } } else null,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.weight(1f).onFocusChanged {
                if (it.isFocused && !focused) {
                    typed = actual.orEmpty()
                    before = value
                }
                focused = it.isFocused
            },
        )
        if (steps) StepButton(R.drawable.ic_add, R.string.editor_more, label, shown != null && shown < range.last) { onChange(shown!! + 1) }
    }
}

@Composable
private fun StepButton(@DrawableRes icon: Int, name: Int, label: String, enabled: Boolean, onClick: () -> Unit) =
    IconButton(onClick, enabled = enabled) { Icon(painterResource(icon), stringResource(name, label)) }

/** Fields of equal width side by side. */
@Composable
fun FieldRow(content: @Composable RowScope.() -> Unit) =
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), content = content)
