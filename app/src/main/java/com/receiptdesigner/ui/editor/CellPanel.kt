package com.receiptdesigner.ui.editor

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.receiptdesigner.R
import com.receiptdesigner.model.BarcodeFormat
import com.receiptdesigner.model.Content
import com.receiptdesigner.model.Field
import com.receiptdesigner.model.GridRange
import com.receiptdesigner.model.Limits
import com.receiptdesigner.model.RowType
import com.receiptdesigner.model.Template
import com.receiptdesigner.storage.importImage
import com.receiptdesigner.ui.warningText

enum class ContentKind(@param:StringRes val label: Int) {
    TEXT(R.string.editor_kind_text), IMAGE(R.string.editor_kind_image), QR(R.string.editor_kind_qr),
    BARCODE(R.string.editor_kind_barcode), LINE(R.string.editor_kind_line), PIXELS(R.string.editor_kind_pixels),
    EMPTY(R.string.editor_kind_empty),
}

val Content.kind get() = when (this) {
    Content.Empty -> ContentKind.EMPTY
    is Content.Text -> ContentKind.TEXT
    is Content.Image -> ContentKind.IMAGE
    is Content.Qr -> ContentKind.QR
    is Content.Barcode -> ContentKind.BARCODE
    is Content.Line -> ContentKind.LINE
    is Content.PixelArt -> ContentKind.PIXELS
}

/** Everything about the selected cells. Folding it away leaves the tabs, and more room for the grid. */
@Composable
fun CellPanel(
    vm: EditorViewModel, template: Template, range: GridRange, onFields: () -> Unit, modifier: Modifier = Modifier,
    folded: Boolean = false, onFold: ((Boolean) -> Unit)? = null,
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Surface(modifier, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    rangeName(range, vm.lines), Modifier.padding(start = 12.dp).width(56.dp),
                    style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                PrimaryTabRow(tab, Modifier.weight(1f), containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                    listOf(R.string.editor_tab_content, R.string.editor_tab_style, R.string.editor_tab_layout).forEachIndexed { i, name ->
                        Tab(tab == i, { tab = i; onFold?.invoke(false) }, Modifier.height(48.dp)) {
                            // Without the padding of a text tab, which cuts the label on a small phone.
                            Text(stringResource(name), style = MaterialTheme.typography.titleSmall, maxLines = 1, softWrap = false)
                        }
                    }
                }
                if (onFold != null) IconButton({ onFold(!folded) }) {
                    Icon(
                        painterResource(R.drawable.ic_editor_expand_more), stringResource(if (folded) R.string.editor_unfold else R.string.editor_fold),
                        Modifier.rotate(if (folded) 180f else 0f),
                    )
                }
            }
            // A new selection starts at the top and with fresh text fields.
            if (!folded) key(range, vm.lines, tab) {
                Column(
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp, 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (tab < 2 && template.cellsIn(range).isEmpty()) Text(stringResource(R.string.editor_only_merged)) else when (tab) {
                        0 -> ContentTab(vm, template, range, onFields)
                        1 -> StyleTab(vm, template, range)
                        else -> LayoutTab(vm, template, range)
                    }
                }
            }
        }
    }
}

@Composable
private fun ContentTab(vm: EditorViewModel, template: Template, range: GridRange, onFields: () -> Unit) {
    val cells = remember(template, range) { template.cellsIn(range) }
    val kind = cells.common { it.content.kind }
    val context = LocalContext.current.applicationContext
    val picker = rememberLauncherForActivityResult(PickVisualMedia()) { uri ->
        if (uri != null) vm.setImage(range) { importImage(context, uri) }
    }
    fun pick() = picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))
    fun set(property: String, change: (Content) -> Content) =
        vm.editCells(range, property) { it.copy(content = change(it.content)) }

    ChoiceChips(stringResource(R.string.editor_contains), ContentKind.entries, kind, { stringResource(it.label) }) { chosen ->
        when (chosen) {
            kind -> Unit
            ContentKind.IMAGE -> pick()
            ContentKind.PIXELS -> vm.openPixels(range)
            // Text, QR and barcode keep what was typed.
            else -> vm.editCells(range) { cell ->
                val typed = cell.content.typed().orEmpty()
                cell.copy(content = when (chosen) {
                    ContentKind.TEXT -> Content.Text(typed)
                    ContentKind.QR -> Content.Qr(typed)
                    ContentKind.BARCODE -> Content.Barcode(typed)
                    ContentKind.LINE -> Content.Line()
                    else -> Content.Empty
                })
            }
        }
    }
    if (vm.importing) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        CircularProgressIndicator(Modifier.size(24.dp))
        Text(stringResource(R.string.editor_importing))
    }

    if (kind == ContentKind.TEXT || kind == ContentKind.QR || kind == ContentKind.BARCODE) {
        val label = when (kind) {
            ContentKind.TEXT -> R.string.editor_text
            ContentKind.QR -> R.string.editor_qr_value
            else -> R.string.editor_barcode_value
        }
        val inserts = remember(template, range) { template.insertable((range.top..range.bottom).all { template.rows[it].type == RowType.REPEAT }) }
        PlaceholderField(stringResource(label), cells.common { it.content.typed()!! }, inserts, onFields) { text, property ->
            set(property) { it.withTyped(text) }
        }
    }
    // A code that cannot be printed only looks blank in the grid, so say why right here.
    vm.grid?.result?.warnings.orEmpty().filter { warning ->
        val row = warning.row
        val column = warning.column
        row != null && column != null && range.contains(row, column)
    }.map { warningText(it.copy(row = null, column = null)) }.distinct().forEach {
        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
    }
    when (kind) {
        ContentKind.BARCODE -> {
            val format = cells.common { (it.content as Content.Barcode).format }
            ChoiceChips(stringResource(R.string.editor_format), BarcodeFormat.entries, format, { stringResource(it.names.first) }) { chosen ->
                vm.editCells(range) { it.copy(content = (it.content as Content.Barcode).copy(format = chosen)) }
            }
            if (format != null) Hint(stringResource(format.names.second))
            NumberField(
                stringResource(R.string.editor_bar_height), cells.common { (it.content as Content.Barcode).height }, 8..Limits.MAX_ROW_HEIGHT, steps = true,
            ) { value -> set("height") { (it as Content.Barcode).copy(height = value) } }
        }
        ContentKind.LINE -> {
            NumberField(
                stringResource(R.string.editor_thickness), cells.common { (it.content as Content.Line).thickness }, 1..Limits.MAX_SIZE_DOTS, steps = true,
            ) { value -> set("thickness") { (it as Content.Line).copy(thickness = value) } }
            ToggleChip(stringResource(R.string.editor_dashed), cells.common { (it.content as Content.Line).dashed }) { on ->
                vm.editCells(range) { it.copy(content = (it.content as Content.Line).copy(dashed = on)) }
            }
        }
        ContentKind.IMAGE -> OutlinedButton(::pick, enabled = !vm.importing) { Text(stringResource(R.string.editor_change_picture)) }
        ContentKind.PIXELS -> {
            (cells.common { it.content } as? Content.PixelArt)?.let { Hint(stringResource(R.string.editor_art_size, it.width, it.height)) }
            OutlinedButton({ vm.openPixels(range) }) { Text(stringResource(R.string.editor_edit_drawing)) }
        }
        else -> Unit
    }
}

@Composable
fun Hint(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** Name, and what it accepts. */
private val BarcodeFormat.names get() = when (this) {
    BarcodeFormat.CODE_128 -> R.string.editor_code128 to R.string.editor_code128_hint
    BarcodeFormat.CODE_39 -> R.string.editor_code39 to R.string.editor_code39_hint
    BarcodeFormat.EAN_13 -> R.string.editor_ean13 to R.string.editor_ean13_hint
    BarcodeFormat.EAN_8 -> R.string.editor_ean8 to R.string.editor_ean8_hint
    BarcodeFormat.UPC_A -> R.string.editor_upca to R.string.editor_upca_hint
    BarcodeFormat.ITF -> R.string.editor_itf to R.string.editor_itf_hint
}

/** A key that can be typed between braces; [name] is a resource for built-in ones. */
class Insertable(val key: String, val label: String, @param:StringRes val name: Int? = null)

/** Values of one item exist only in a repeating row. */
fun Template.insertable(repeating: Boolean): List<Insertable> {
    val (item, receipt) = fields.partition { it.isItem }
    fun fields(list: List<Field>) = list.map { Insertable(it.key, it.label.ifBlank { it.key }) }
    val ofItem = listOf(
        Insertable("item.name", "", R.string.editor_item_name), Insertable("item.qty", "", R.string.editor_item_qty),
        Insertable("item.price", "", R.string.editor_item_price), Insertable("item.total", "", R.string.editor_item_total),
    ) + fields(item)
    return (if (repeating) ofItem else emptyList()) + fields(receipt) + listOf(
        Insertable("receiptNo", "", R.string.editor_receipt_no), Insertable("date", "", R.string.editor_date),
        Insertable("time", "", R.string.editor_time), Insertable("items.count", "", R.string.editor_item_count),
        Insertable("subtotal", "", R.string.editor_subtotal),
    )
}

/** Text that may hold {placeholders}. [value] is null when the cells differ; typing then replaces them all. */
@Composable
private fun PlaceholderField(label: String, value: String?, inserts: List<Insertable>, onFields: () -> Unit, onChange: (text: String, property: String) -> Unit) {
    val text = value.orEmpty()
    var field by remember { mutableStateOf(TextFieldValue(text, TextRange(text.length))) }
    // Each keystroke is in the template before the next frame, so a difference means undo, redo or a refusal.
    if (field.text != text) field = TextFieldValue(text, TextRange(text.length))
    var choosing by rememberSaveable { mutableStateOf(false) }

    OutlinedTextField(
        value = field,
        onValueChange = {
            if (it.text.length <= Limits.MAX_TEXT) {
                val typed = it.text != field.text
                field = it
                if (typed) onChange(it.text, "text")
            }
        },
        label = { Text(propertyLabel(label, value == null)) },
        supportingText = when {
            value == null -> { { Text(stringResource(R.string.editor_mixed_text)) } }
            text.length >= Limits.MAX_TEXT - 100 -> { { Text(stringResource(R.string.editor_text_limit, text.length, Limits.MAX_TEXT)) } }
            else -> null
        },
        maxLines = 4,
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedButton({ choosing = true }) { Text(stringResource(R.string.editor_insert_field)) }
    if (choosing) AlertDialog(
        onDismissRequest = { choosing = false },
        title = { Text(stringResource(R.string.editor_insert_field)) },
        text = {
            LazyColumn(Modifier.heightIn(max = 400.dp)) {
                items(inserts, { it.key }) { insert ->
                    Column(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable {
                        choosing = false
                        val key = "{${insert.key}}"
                        if (field.text.length + key.length <= Limits.MAX_TEXT) {
                            val at = field.selection.min
                            val next = field.text.replaceRange(at, field.selection.max, key)
                            field = TextFieldValue(next, TextRange(at + key.length))
                            onChange(next, "insert ${insert.key} $at")
                        }
                    }.padding(vertical = 6.dp), verticalArrangement = Arrangement.Center) {
                        Text(insert.name?.let { stringResource(it) } ?: insert.label, style = MaterialTheme.typography.bodyLarge)
                        Hint("{${insert.key}}")
                    }
                }
            }
        },
        confirmButton = { TextButton({ choosing = false }) { Text(stringResource(R.string.cancel)) } },
        dismissButton = { TextButton({ choosing = false; onFields() }) { Text(stringResource(R.string.editor_manage_fields)) } },
    )
}
