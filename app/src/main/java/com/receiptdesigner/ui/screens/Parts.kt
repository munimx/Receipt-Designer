package com.receiptdesigner.ui.screens

import android.content.Context
import android.text.format.DateUtils
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.receiptdesigner.R
import com.receiptdesigner.model.Limits
import com.receiptdesigner.model.latinDigits
import com.receiptdesigner.ui.IconAction

/** A message a view model wants shown; it has no Context that knows the current language. */
class UiText(@StringRes val id: Int, vararg val args: Any) {
    fun resolve(context: Context): String = context.getString(id, *args)
}

@Composable
fun text(message: UiText): String = stringResource(message.id, *message.args)

private val barInsets: WindowInsets
    @Composable get() = WindowInsets.systemBars.union(WindowInsets.displayCutout)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ScreenScaffold(
    title: String,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    snackbar: SnackbarHostState? = null,
    bottom: (@Composable ColumnScope.() -> Unit)? = null,
    fab: @Composable () -> Unit = {},
    content: @Composable (PaddingValues) -> Unit,
) = Scaffold(
    modifier = Modifier.imePadding(),
    topBar = {
        TopAppBar(
            title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = { if (onBack != null) IconAction(R.drawable.ic_arrow_back, R.string.back, onClick = onBack) },
            actions = actions,
            windowInsets = barInsets.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top),
        )
    },
    bottomBar = {
        // A phone on its side has no room for more than the field above its keyboard.
        val cramped = WindowInsets.isImeVisible && LocalConfiguration.current.screenHeightDp < 480
        if (bottom != null && !cramped) Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
            Column(
                Modifier.fillMaxWidth()
                    .windowInsetsPadding(barInsets.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)),
                content = bottom,
            )
        }
    },
    snackbarHost = { if (snackbar != null) SnackbarHost(snackbar) },
    floatingActionButton = fab,
    contentWindowInsets = barInsets,
    content = content,
)

/** Shows each new [message] once. */
@Composable
fun SnackbarHostState.Show(message: UiText?, onShown: () -> Unit) {
    val context = LocalContext.current
    LaunchedEffect(message) {
        if (message == null) return@LaunchedEffect
        showSnackbar(message.resolve(context), withDismissAction = true)
        onShown()
    }
}

@Composable
fun ConfirmDialog(title: String, text: String, @StringRes confirm: Int, onConfirm: () -> Unit, onDismiss: () -> Unit) =
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = { onDismiss(); onConfirm() }) { Text(stringResource(confirm)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )

/** The digits in typed text, whatever keyboard they came from. */
fun digits(typed: String) = latinDigits(typed).filter { it in '0'..'9' }

fun isPaperWidth(dots: Int?) = dots != null && dots in 8..Limits.MAX_PAPER_WIDTH && dots % 8 == 0

/** 58 mm, 80 mm or a typed width. [onWidth] gets null while the typed width is not usable. */
@Composable
fun PaperWidthChoice(initial: Int, onWidth: (Int?) -> Unit) {
    var custom by rememberSaveable { mutableStateOf(initial != 384 && initial != 576) }
    var choice by rememberSaveable { mutableStateOf(initial) }
    var typed by rememberSaveable { mutableStateOf(initial.toString()) }
    Column {
        for ((width, label) in listOf(384 to R.string.screens_paper_58, 576 to R.string.screens_paper_80)) {
            RadioRow(stringResource(label), selected = !custom && choice == width) {
                custom = false
                choice = width
                onWidth(width)
            }
        }
        RadioRow(stringResource(R.string.screens_paper_custom), selected = custom) {
            custom = true
            onWidth(typed.toIntOrNull().takeIf(::isPaperWidth))
        }
        if (custom) {
            val valid = isPaperWidth(typed.toIntOrNull())
            OutlinedTextField(
                value = typed,
                onValueChange = { new ->
                    typed = digits(new).take(4)
                    onWidth(typed.toIntOrNull().takeIf(::isPaperWidth))
                },
                label = { Text(stringResource(R.string.screens_paper_dots)) },
                supportingText = { Text(stringResource(R.string.screens_paper_custom_help, Limits.MAX_PAPER_WIDTH)) },
                isError = !valid,
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
fun RadioRow(text: String, selected: Boolean, onSelect: () -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(selected, role = Role.RadioButton, onClick = onSelect),
    verticalAlignment = Alignment.CenterVertically,
) {
    RadioButton(selected, onClick = null, Modifier.padding(end = 12.dp))
    Text(text)
}

fun dateTimeText(context: Context, millis: Long): String = DateUtils.formatDateTime(
    context, millis,
    DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR or DateUtils.FORMAT_ABBREV_MONTH or DateUtils.FORMAT_SHOW_TIME,
)
