package com.receiptdesigner.ui.editor

import androidx.annotation.StringRes
import com.receiptdesigner.R
import com.receiptdesigner.model.ReceiptData
import com.receiptdesigner.model.Template
import com.receiptdesigner.render.sampleData
import com.receiptdesigner.render.stressData

/** What the preview is filled with. Each stress case changes one thing of the ordinary receipt (P4). */
enum class PreviewCase(@param:StringRes val label: Int) {
    SAMPLE(R.string.editor_case_sample),
    LONG_NAME(R.string.editor_case_long_name),
    LARGE_TOTAL(R.string.editor_case_large_total),
    MANY_ITEMS(R.string.editor_case_many_items),
    EMPTY_FIELDS(R.string.editor_case_empty_fields),
    ALL(R.string.editor_case_all);

    fun data(template: Template): ReceiptData {
        val sample = sampleData(template)
        return when (this) {
            SAMPLE -> sample
            LONG_NAME -> stressData(template).items.let { long ->
                sample.copy(items = sample.items.mapIndexed { i, item -> if (i % 2 == 0) item.copy(name = long[i].name) else item })
            }
            LARGE_TOTAL -> stressData(template).items[0].let { large ->
                sample.copy(items = listOf(sample.items[0].copy(qty = large.qty, price = large.price)) + sample.items.drop(1))
            }
            MANY_ITEMS -> sample.copy(items = List(50) { sample.items[it % sample.items.size] })
            EMPTY_FIELDS -> {
                val required = template.fields.filter { it.required }.map { it.key }.toSet()
                fun clear(values: Map<String, String>, prefix: String) =
                    values.mapValues { (key, value) -> if (prefix + key in required) value else "" }
                sample.copy(
                    values = clear(sample.values, ""),
                    items = sample.items.map { it.copy(extra = clear(it.extra, "item.")) },
                )
            }
            ALL -> stressData(template)
        }
    }
}
