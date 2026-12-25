package com.receiptdesigner.ui.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.receiptdesigner.R
import com.receiptdesigner.model.AUTO_SIZE
import com.receiptdesigner.model.Edges
import com.receiptdesigner.model.FontId
import com.receiptdesigner.model.GridRange
import com.receiptdesigner.model.HAlign
import com.receiptdesigner.model.Limits
import com.receiptdesigner.model.Overflow
import com.receiptdesigner.model.Style
import com.receiptdesigner.model.Template
import com.receiptdesigner.model.VAlign

private val SIZE = Limits.MIN_SIZE_DOTS..Limits.MAX_SIZE_DOTS

/** Every value of [Style]. A change touches only its own property, so the other differences stay. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StyleTab(vm: EditorViewModel, template: Template, range: GridRange) {
    val cells = remember(template, range) { template.cellsIn(range) }
    fun <T : Any> common(get: (Style) -> T): T? = cells.common { get(it.style) }
    fun set(property: String? = null, change: (Style) -> Style) = vm.editCells(range, property) { it.copy(style = change(it.style)) }

    val auto = template.autoSizeDots
    ToggleChip(stringResource(R.string.editor_auto_size), common { it.sizeDots == AUTO_SIZE }) { on -> set { it.copy(sizeDots = if (on) AUTO_SIZE else auto) } }
    Hint(stringResource(R.string.editor_auto_size_hint, auto))
    NumberField(stringResource(R.string.editor_size), common { it.sizeDots }, SIZE, steps = true, auto = auto) { v ->
        set("size") { it.copy(sizeDots = v) }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ToggleChip(stringResource(R.string.editor_bold), common { it.bold }) { v -> set { it.copy(bold = v) } }
        ToggleChip(stringResource(R.string.editor_italic), common { it.italic }) { v -> set { it.copy(italic = v) } }
        ToggleChip(stringResource(R.string.editor_underline), common { it.underline }) { v -> set { it.copy(underline = v) } }
        ToggleChip(stringResource(R.string.editor_invert), common { it.invert }) { v -> set { it.copy(invert = v) } }
    }
    ChoiceChips(stringResource(R.string.editor_halign), HAlign.entries, common { it.hAlign }, {
        stringResource(when (it) { HAlign.LEFT -> R.string.editor_left; HAlign.CENTER -> R.string.editor_center; HAlign.RIGHT -> R.string.editor_right })
    }) { v -> set { it.copy(hAlign = v) } }
    ChoiceChips(stringResource(R.string.editor_valign), VAlign.entries, common { it.vAlign }, {
        stringResource(when (it) { VAlign.TOP -> R.string.editor_top; VAlign.MIDDLE -> R.string.editor_middle; VAlign.BOTTOM -> R.string.editor_bottom })
    }) { v -> set { it.copy(vAlign = v) } }
    ChoiceChips(stringResource(R.string.editor_font), FontId.entries, common { it.font }, {
        stringResource(when (it) { FontId.RECEIPT -> R.string.editor_receipt_font; FontId.SANS -> R.string.editor_sans; FontId.MONO -> R.string.editor_mono; FontId.NASTALIQ -> R.string.editor_nastaliq })
    }) { v -> set { it.copy(font = v) } }

    val overflow = common { it.overflow }
    ChoiceChips(stringResource(R.string.editor_overflow), Overflow.entries, overflow, {
        stringResource(when (it) { Overflow.WRAP -> R.string.editor_wrap; Overflow.SHRINK -> R.string.editor_shrink; Overflow.CLIP -> R.string.editor_clip })
    }) { v -> set { it.copy(overflow = v) } }
    Hint(stringResource(R.string.editor_overflow_hint))
    NumberField(stringResource(R.string.editor_min_size), common { it.minSizeDots }, SIZE, steps = true) { v -> set("minSize") { it.copy(minSizeDots = v) } }

    EdgeFields(stringResource(R.string.editor_padding), "padding", ::common, { it.padding }) { property, change ->
        set(property) { it.copy(padding = change(it.padding)) }
    }
    EdgeFields(stringResource(R.string.editor_borders), "borders", ::common, { it.borders }) { property, change ->
        set(property) { it.copy(borders = change(it.borders)) }
    }
}

@Composable
private fun EdgeFields(
    title: String, name: String, common: ((Style) -> Int) -> Int?, edges: (Style) -> Edges, set: (String, (Edges) -> Edges) -> Unit,
) {
    val limits = 0..Limits.MAX_PAPER_WIDTH
    SectionTitle(title)
    FieldRow {
        NumberField(stringResource(R.string.editor_left), common { edges(it).left }, limits, Modifier.weight(1f)) { v -> set("$name left") { it.copy(left = v) } }
        NumberField(stringResource(R.string.editor_right), common { edges(it).right }, limits, Modifier.weight(1f)) { v -> set("$name right") { it.copy(right = v) } }
        NumberField(stringResource(R.string.editor_top), common { edges(it).top }, limits, Modifier.weight(1f)) { v -> set("$name top") { it.copy(top = v) } }
        NumberField(stringResource(R.string.editor_bottom), common { edges(it).bottom }, limits, Modifier.weight(1f)) { v -> set("$name bottom") { it.copy(bottom = v) } }
    }
}
