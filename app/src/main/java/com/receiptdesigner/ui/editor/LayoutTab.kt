package com.receiptdesigner.ui.editor

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.receiptdesigner.R
import com.receiptdesigner.model.AUTO_SIZE
import com.receiptdesigner.model.Content
import com.receiptdesigner.model.Cell
import com.receiptdesigner.model.GridRange
import com.receiptdesigner.model.Limits
import com.receiptdesigner.model.MIN_COLUMN_WIDTH
import com.receiptdesigner.model.Row
import com.receiptdesigner.model.RowType
import com.receiptdesigner.model.Template
import com.receiptdesigner.model.cellAt
import com.receiptdesigner.model.deleteColumn
import com.receiptdesigner.model.deleteRow
import com.receiptdesigner.model.insertColumn
import com.receiptdesigner.model.insertRow
import com.receiptdesigner.model.merge
import com.receiptdesigner.model.moveColumn
import com.receiptdesigner.model.moveRow
import com.receiptdesigner.model.resizeColumn
import com.receiptdesigner.model.setRowHeight
import com.receiptdesigner.model.setRowType
import com.receiptdesigner.model.split

/** Rows, columns and merging for the selection. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LayoutTab(vm: EditorViewModel, template: Template, range: GridRange) {
    val columnsFirst = vm.lines == Lines.COLUMNS
    if (columnsFirst) ColumnSection(vm, template, range)
    RowSection(vm, template, range)
    if (!columnsFirst) ColumnSection(vm, template, range)

    SectionTitle(stringResource(R.string.editor_cells_title))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Action(R.string.editor_merge, R.drawable.ic_cell_merge) { vm.mergeCells(range) }
        Action(R.string.editor_split, R.drawable.ic_splitscreen) { vm.splitCells(range) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RowSection(vm: EditorViewModel, template: Template, range: GridRange) {
    val rows = range.top..range.bottom
    val oneRow = rows.first == rows.last
    SectionTitle(
        if (oneRow) stringResource(R.string.editor_row_title, rows.first + 1)
        else stringResource(R.string.editor_rows_title, rows.first + 1, rows.last + 1),
    )
    NumberField(
        stringResource(R.string.editor_row_height), rows.map { template.rows[it].minHeight }.distinct().singleOrNull(), 0..Limits.MAX_ROW_HEIGHT, steps = true,
    ) { height -> vm.edit("height" to range) { t -> rows.fold(t) { next, r -> next.setRowHeight(r, height) } } }
    Hint(stringResource(R.string.editor_row_height_hint))
    ToggleChip(
        stringResource(R.string.editor_repeats), rows.map { template.rows[it].type == RowType.REPEAT }.distinct().singleOrNull(),
    ) { on ->
        val type = if (on) RowType.REPEAT else RowType.STATIC
        if (!vm.edit { t -> rows.fold(t as Template?) { next, r -> next?.setRowType(r, type) } }) vm.say(R.string.editor_no_repeat)
    }
    Hint(stringResource(R.string.editor_repeats_hint))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Action(R.string.editor_insert_above, R.drawable.ic_add) { vm.insertRow(rows.first) }
        Action(R.string.editor_insert_below, R.drawable.ic_add) { vm.insertRow(rows.last + 1) }
        Action(R.string.editor_move_up, R.drawable.ic_arrow_upward, rows.first > 0) { vm.moveRows(range, -1) }
        Action(R.string.editor_move_down, R.drawable.ic_arrow_downward, rows.last < template.rows.lastIndex) { vm.moveRows(range, 1) }
        Action(if (oneRow) R.string.editor_delete_row else R.string.editor_delete_rows, R.drawable.ic_delete) {
            vm.edit { t -> rows.reversed().fold(t) { next, r -> next.deleteRow(r) } }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColumnSection(vm: EditorViewModel, template: Template, range: GridRange) {
    val columns = range.left..range.right
    val oneColumn = columns.first == columns.last
    SectionTitle(
        if (oneColumn) stringResource(R.string.editor_column_title, columnName(columns.first))
        else stringResource(R.string.editor_columns_title, columnName(columns.first), columnName(columns.last)),
    )
    when {
        !oneColumn -> Hint(stringResource(R.string.editor_one_column_hint))
        template.columns.size == 1 -> Hint(stringResource(R.string.editor_only_column_hint, template.contentWidth))
        else -> {
            val index = columns.first
            val neighbour = if (index < template.columns.lastIndex) index + 1 else index - 1
            val most = template.columns[index] + template.columns[neighbour] - MIN_COLUMN_WIDTH
            NumberField(stringResource(R.string.editor_column_width), template.columns[index], MIN_COLUMN_WIDTH..most, steps = true) { width ->
                vm.edit("width" to range) { it.resizeColumn(index, width) }
            }
            Hint(stringResource(R.string.editor_column_width_hint, columnName(neighbour), MIN_COLUMN_WIDTH, most))
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Action(R.string.editor_insert_left, R.drawable.ic_add) { vm.insertColumn(columns.first) }
        Action(R.string.editor_insert_right, R.drawable.ic_add) { vm.insertColumn(columns.last + 1) }
        Action(R.string.editor_move_left, R.drawable.ic_arrow_back, columns.first > 0) { vm.moveColumns(range, -1) }
        Action(R.string.editor_move_right, R.drawable.ic_arrow_forward, columns.last < template.columns.lastIndex) { vm.moveColumns(range, 1) }
        Action(if (oneColumn) R.string.editor_delete_column else R.string.editor_delete_columns, R.drawable.ic_delete) {
            val done = vm.edit { t -> columns.reversed().fold(t as Template?) { next, c -> next?.deleteColumn(c) } }
            if (!done) vm.say(R.string.editor_no_delete_column)
        }
    }
}

@Composable
fun Action(name: Int, @DrawableRes icon: Int, enabled: Boolean = true, onClick: () -> Unit) =
    OutlinedButton(onClick, enabled = enabled, contentPadding = ButtonDefaults.ButtonWithIconContentPadding) {
        Icon(painterResource(icon), null, Modifier.size(ButtonDefaults.IconSize))
        Text("  " + stringResource(name))
    }

fun EditorViewModel.insertRow(at: Int) {
    if (template!!.rows.size >= Limits.MAX_ROWS) return say(R.string.editor_too_many_rows, Limits.MAX_ROWS)
    if (edit { it.insertRow(at, Row()) }) select(GridRange(at, 0, at, 0), Lines.ROWS)
}

fun EditorViewModel.insertColumn(at: Int) {
    val before = template!!
    if (!edit { it.insertColumn(at) }) return say(R.string.editor_no_insert_column, before.columns.size + 1)
    select(GridRange(0, at, 0, at), Lines.COLUMNS)
    val size = template!!.autoSizeDots
    val automatic = before.rows.any { row -> row.cells.any { it.content is Content.Text && it.style.sizeDots == AUTO_SIZE } }
    if (automatic && size < before.autoSizeDots) say(R.string.editor_auto_smaller, before.columns.size + 1, size)
}

/** Moves the selected rows past the one beside them. */
fun EditorViewModel.moveRows(range: GridRange, by: Int) {
    val moved = if (by < 0) edit { it.moveRow(range.top - 1, range.bottom) } else edit { it.moveRow(range.bottom + 1, range.top) }
    if (moved) select(range.copy(top = range.top + by, bottom = range.bottom + by), lines) else say(R.string.editor_no_move)
}

fun EditorViewModel.moveColumns(range: GridRange, by: Int) {
    val moved = if (by < 0) edit { it.moveColumn(range.left - 1, range.right) } else edit { it.moveColumn(range.right + 1, range.left) }
    if (moved) select(range.copy(left = range.left + by, right = range.right + by), lines) else say(R.string.editor_no_move)
}

fun EditorViewModel.mergeCells(range: GridRange) {
    val t = template!!
    if (edit { it.merge(range) }) return
    val single = t.cellAt(range.top, range.left)?.second ?: Cell(range.left)
    val alone = range.top + single.rowSpan - 1 == range.bottom && range.left + single.colSpan - 1 == range.right
    say(if (alone) R.string.editor_no_merge_one else R.string.editor_no_merge_repeat)
}

fun EditorViewModel.splitCells(range: GridRange) {
    // One step for every merged cell in the selection.
    val done = edit { t ->
        val merged = (range.top..range.bottom).flatMap { r ->
            t.rows[r].cells.filter { it.column in range.left..range.right && (it.colSpan > 1 || it.rowSpan > 1) }.map { r to it.column }
        }
        if (merged.isEmpty()) null else merged.fold(t as Template?) { next, (r, c) -> next?.split(r, c) }
    }
    if (!done) say(R.string.editor_no_split)
}
