package com.receiptdesigner.render

import com.receiptdesigner.model.Field
import com.receiptdesigner.model.FieldType
import com.receiptdesigner.model.Item
import com.receiptdesigner.model.PAISA_PER_RUPEE
import com.receiptdesigner.model.ReceiptData
import com.receiptdesigner.model.Template

private fun Template.itemFields() = fields.filter { it.key.startsWith("item.") }
private fun Template.receiptFields() = fields.filterNot { it.key.startsWith("item.") }
private fun Field.extraKey() = key.removePrefix("item.")

/** An ordinary receipt for the editor preview. */
fun sampleData(template: Template): ReceiptData {
    fun value(field: Field) = field.default.ifBlank {
        when (field.type) {
            FieldType.TEXT -> field.label.ifBlank { field.key }
            FieldType.NUMBER -> "3"
            FieldType.MONEY -> (500 * PAISA_PER_RUPEE).toString()
            FieldType.DATE -> "2026-12-23"
        }
    }
    val extra = template.itemFields().associate { it.extraKey() to value(it) }
    fun item(name: String, qty: Long, rupees: Long) = Item(name, qty, rupees * PAISA_PER_RUPEE, extra)
    return ReceiptData(
        values = template.receiptFields().associate { it.key to value(it) },
        items = listOf(
            item("Basmati Rice 5 kg", 1, 1850),
            item("Tapal Danedar 450 g", 2, 720),
            item("چینی 1 کلو", 3, 150),
            item("Cooking Oil 1 L", 2, 545),
        ),
        date = "2026-12-23",
        time = "14:35",
        receiptNo = "1042",
    )
}

/** Worst-case data (P4): what still looks right with this will look right with a real receipt. */
fun stressData(template: Template): ReceiptData {
    /** Every other optional field is left empty. */
    fun values(fields: List<Field>, turn: Int) = fields.withIndex().associate { (i, field) ->
        field to if (!field.required && (i + turn) % 2 == 0) "" else when (field.type) {
            FieldType.TEXT -> "A rather long ${field.label.ifBlank { field.key }.take(40)} طویل متن"
            FieldType.NUMBER -> "9999999999"
            FieldType.MONEY -> (999_999_999_999 * PAISA_PER_RUPEE).toString()
            FieldType.DATE -> "2026-12-23"
        }
    }
    val names = listOf(
        "Extra Long Grain Premium Basmati Rice Family Pack 10 Kg Gold",
        "Soap",
        "اعلیٰ معیار کا خالص دیسی گھی بڑا خاندانی پیک",
        "Shan Biryani مصالحہ 60 g",
    )
    return ReceiptData(
        values = values(template.receiptFields(), 0).mapKeys { it.key.key },
        items = List(50) { i ->
            Item(
                name = names[i % names.size],
                qty = if (i == 0) 10 else 1L + i * 7 % 120,
                // The first total alone nearly fills a Long.
                price = (if (i == 0) 9_000_000_000_000_000 else 15L + i * i * 311) * PAISA_PER_RUPEE,
                extra = values(template.itemFields(), i).mapKeys { it.key.extraKey() },
            )
        },
        date = "2026-12-23",
        time = "23:59",
        receiptNo = "9999999999",
    )
}
