package com.receiptdesigner.render

import com.receiptdesigner.model.Cell
import com.receiptdesigner.model.Content
import com.receiptdesigner.model.Field
import com.receiptdesigner.model.FieldType
import com.receiptdesigner.model.Item
import com.receiptdesigner.model.ReceiptData
import com.receiptdesigner.model.RowType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Placeholders and R11. */
@RunWith(RobolectricTestRunner::class)
class ValuesTest {
    private val renderer = Renderer(assets)
    private val fields = listOf(
        Field("shop", "Shop name", required = true),
        Field("note", "Note"),
        Field("greeting", "Greeting", default = "Salam"),
        Field("paid", "Paid", FieldType.MONEY),
        Field("count", "Count", FieldType.NUMBER),
        Field("due", "Due", FieldType.DATE),
        Field("item.size", "Size", required = true),
        Field("item.off", "Discount", FieldType.MONEY),
    )
    private val data = ReceiptData(
        values = mapOf("shop" to "Madina"), date = "2026-12-03", time = "09:05", receiptNo = "7",
        items = listOf(Item("Tea", 3, 125_000, mapOf("size" to "L"))),
    )

    private fun fill(text: String, data: ReceiptData = this.data, item: Item? = data.items.firstOrNull()): Pair<String, List<Pair<WarningKind, String>>> {
        val warnings = mutableListOf<Pair<WarningKind, String>>()
        val template = template(listOf(384), row(), fields = fields)
        val filled = Values(template, data).expand(text, item, isolate = false) { kind, detail -> warnings += kind to detail }
        return filled to warnings
    }

    private fun shows(expected: String, text: String, data: ReceiptData = this.data) =
        assertEquals(expected to emptyList<Any>(), fill(text, data))

    @Test fun `placeholders are filled and formatted`() {
        shows("Madina 7 03-12-2026 09:05", "{shop} {receiptNo} {date} {time}")
        shows("3 x 1,250 = 3,750 L Tea", "{item.qty} x {item.price} = {item.total} {item.size} {item.name}")
        shows("3,750", "{subtotal}")
        shows("1", "{items.count}")
        shows("0", "{items.count}", data.copy(items = emptyList()))
        shows("12,500|1.5|31-01-2027", "{paid}|{count}|{due}", data.copy(values = mapOf("paid" to "1250000", "count" to "1.5", "due" to "2027-01-31")))
        shows("Salam", "{greeting}")
        shows("", "{note}{paid}{count}{due}{item.off}")
        shows("-5", "{paid}", data.copy(values = mapOf("paid" to "-500")))
    }

    @Test fun `braces that are not placeholders stay, and values are not filled again`() {
        shows("{ } {} {a b} {Madina} {1x} {item.} }{", "{ } {} {a b} {{shop}} {1x} {item.} }{")
        shows("{note}", "{shop}", data.copy(values = mapOf("shop" to "{note}")))
    }

    @Test fun `unknown and misplaced placeholders are reported`() {
        assertEquals("{nope}" to listOf(WarningKind.UNKNOWN_FIELD to "nope"), fill("{nope}"))
        assertEquals(listOf(WarningKind.UNKNOWN_FIELD to "item.nope"), fill("{item.nope}").second)
        val static = renderer.render(template(listOf(384), row(text("x"), minHeight = 5), row(text("{item.name}")), fields = fields), data)
        assertTrue(RenderWarning(WarningKind.UNKNOWN_FIELD, 1, 0, "item.name") in static.warnings)
        assertFalse(static.canPrint)
    }

    @Test fun `invalid values are reported`() {
        fun invalid(text: String, data: ReceiptData) = assertTrue(text, fill(text, data).second.any { it.first == WarningKind.INVALID_VALUE })
        for (v in listOf("12.5", "abc", "1,000", "99999999999999999999", "1250", "۱۰۰")) invalid("{paid}", data.copy(values = mapOf("paid" to v)))
        for (v in listOf("23-12-2026", "2026-02-30", "2026-1-1", "+12026-01-01")) {
            invalid("{due}", data.copy(values = mapOf("due" to v)))
            invalid("{date}", data.copy(date = v))
        }
        invalid("{count}", data.copy(values = mapOf("count" to "two")))
        invalid("{time}", data.copy(time = "25:00"))
        val huge = data.copy(items = listOf(Item("x", Long.MAX_VALUE, 200)))
        invalid("{item.total}", huge)
        invalid("{subtotal}", huge)
    }

    @Test fun `a missing required field blocks printing and names the cell`() {
        val placed = template(listOf(384), row(text("a")), row(text("{shop}")), fields = fields.take(3))
        assertEquals(
            listOf(RenderWarning(WarningKind.MISSING_REQUIRED, 1, 0, "Shop name")),
            renderer.render(placed, ReceiptData(values = mapOf("shop" to "  "))).warnings,
        )
        assertTrue(renderer.render(placed, data).canPrint)
        val unplaced = template(listOf(384), row(text("a")), fields = fields.take(3))
        val result = renderer.render(unplaced, ReceiptData())
        assertEquals(listOf(RenderWarning(WarningKind.MISSING_REQUIRED, detail = "Shop name")), result.warnings)
        assertFalse(result.canPrint)
    }

    @Test fun `required item fields are checked for every item`() {
        val items = listOf(Item("a", extra = mapOf("size" to "S")), Item("b"), Item("c"))
        val placed = template(listOf(384), row(text("{item.size}"), type = RowType.REPEAT), fields = fields)
        val expected = RenderWarning(WarningKind.MISSING_REQUIRED, 0, 0, "Size")
        assertEquals(listOf(expected), renderer.render(placed, data.copy(items = items)).warnings)
        val unplaced = template(listOf(384), row(text("x"), type = RowType.REPEAT), fields = fields)
        assertEquals(listOf(expected.copy(row = null, column = null)), renderer.render(unplaced, data.copy(items = items)).warnings)
        assertTrue(renderer.render(placed, data.copy(items = items.take(1))).canPrint)
        assertTrue(renderer.render(placed, data.copy(items = emptyList())).canPrint)
    }

    @Test fun `a code is empty without complaint only when an optional field is`() {
        for (content in listOf(Content.Qr("{note}"), Content.Barcode("{note}"))) {
            val result = renderer.one(content, 384)
            // "note" is unknown to this template without fields, so give it one.
            assertEquals(setOf(WarningKind.UNKNOWN_FIELD), result.kinds)
            val known = renderer.render(template(listOf(384), row(Cell(0, content = content)), fields = fields.drop(1).take(1)), ReceiptData())
            assertEquals(emptyList<RenderWarning>(), known.warnings)
            assertEquals(0, known.bitmap.count())
        }
        for (content in listOf(Content.Qr(""), Content.Barcode(""))) {
            assertEquals(setOf(WarningKind.CODE_INVALID), renderer.one(content, 384).kinds)
        }
    }

    @Test fun `stress and sample data suit any template`() {
        val template = template(listOf(384), row(text("{item.off}"), type = RowType.REPEAT), fields = fields)
        for (d in listOf(stressData(template), sampleData(template))) {
            assertEquals(emptyList<RenderWarning>(), renderer.render(template, d).warnings)
            assertTrue(d.items.all { it.price % 100 == 0L })
        }
        val stress = stressData(template)
        assertEquals(50, stress.items.size)
        assertEquals(60, stress.items[0].name.length)
        assertTrue(stress.items.any { it.extra["off"] == "" })
        assertEquals("", stress.values["greeting"])
    }
}
