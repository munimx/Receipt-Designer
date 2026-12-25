package com.receiptdesigner.ui.screens

import com.receiptdesigner.R
import com.receiptdesigner.model.Cell
import com.receiptdesigner.model.Content
import com.receiptdesigner.model.DEFAULT_MARGIN
import com.receiptdesigner.model.Field
import com.receiptdesigner.model.FieldType
import com.receiptdesigner.model.ReceiptData
import com.receiptdesigner.model.Row
import com.receiptdesigner.model.RowType
import com.receiptdesigner.model.Template
import com.receiptdesigner.model.shown
import com.receiptdesigner.model.problems
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FormFieldsTest {
    private val money = Field("m", type = FieldType.MONEY)
    private val number = Field("n", type = FieldType.NUMBER)
    private val quantity = Field(ITEM_QTY, type = FieldType.NUMBER, required = true)

    @Test fun `money is kept as paisa, and what is not whole rupees stays as typed and wrong`() {
        for ((typed, raw) in mapOf("1850" to "185000", "1,850" to "185000", "0" to "0", "" to "")) {
            assertEquals(raw, money.raw(typed, 100))
            assertNull(typed, money.error(raw))
        }
        for (typed in listOf("12.5", "12.", "-5", "12a", ".")) {
            assertEquals(typed, money.raw(typed, 100))
            assertEquals(typed, money.shown(typed))
            assertEquals(R.string.screens_error_money, money.error(typed))
        }
        assertEquals("1850", money.shown("185000"))
        // A default with paisa from an imported template is shown for what it is, not rounded.
        assertEquals("12.05", money.shown("1205"))
        assertEquals(R.string.screens_error_money, money.error("1205"))
        assertNull("too long to be an amount", money.raw("1234567890123456", 100))
        assertNull(money.error(money.raw("999999999999999", 100)!!))
    }

    @Test fun `numbers and quantities`() {
        for (good in listOf("2.5", "-1", "0", "007", "")) assertNull(good, number.error(good))
        for (bad in listOf("1.", ".5", "1e5", "1,5", "two")) assertEquals(R.string.screens_error_number, number.error(bad))
        for (good in listOf("1", "999999999")) assertNull(quantity.error(good))
        for (bad in listOf("0", "-1", "1.5", "x")) assertEquals(R.string.screens_error_quantity, quantity.error(bad))
        assertEquals(R.string.screens_error_required, quantity.error(" "))
    }

    @Test fun `dates and required fields`() {
        val date = Field("d", type = FieldType.DATE)
        assertNull(date.error("2026-12-23"))
        assertEquals(R.string.screens_error_date, date.error("2026-02-30"))
        assertNull(Field("t").error(""))
        assertEquals(R.string.screens_error_required, Field("t", required = true).error(" "))
    }

    @Test fun `the items part shows only when something uses it`() {
        fun template(text: String, type: RowType = RowType.STATIC, fields: List<Field> = emptyList()) = Template(
            paperWidth = 384, columns = listOf(384), fields = fields,
            rows = listOf(Row(type = type, cells = listOf(Cell(0, content = Content.Text(text))))),
        )
        assertFalse(template("{itemCount} {shop}", fields = listOf(Field("itemCount"))).usesItems())
        assertTrue(template("{subtotal}").usesItems())
        assertTrue(template("{items.count}").usesItems())
        assertTrue(template("x", RowType.REPEAT).usesItems())
        assertTrue(template("x", fields = listOf(Field("item.size"))).usesItems())
    }

    @Test fun `every default is written out, and an emptied field stays empty`() {
        val template = shopTemplate()
        assertEquals("My shop", template.withDefaults(ReceiptData()).values["shop"])
        assertEquals("", template.withDefaults(ReceiptData(mapOf("shop" to ""))).values["shop"])
        assertEquals(template.receiptFields().map { it.key }.toSet(), template.withDefaults(ReceiptData()).values.keys)
    }

    @Test fun `new grids are valid at every paper width`() {
        for (width in 8..1200 step 8) assertEquals(emptyList<String>(), blankTemplate("x", width).problems())
        assertEquals(listOf(106, 107, 107), blankTemplate("x", 384).columns)
        assertEquals(DEFAULT_MARGIN, blankTemplate("x", 384).margin)
        assertEquals(6, blankTemplate("x", 384).rows.size)
    }

    @Test fun `export file names`() {
        assertEquals("Shop sale.json", exportFileName("Shop sale"))
        assertEquals("a b c.json", exportFileName("../a/b:c?"))
        assertEquals("دکان.json", exportFileName("دکان"))
        assertEquals("template.json", exportFileName("///"))
    }

    @Test fun `digits of any keyboard are accepted`() {
        for (typed in listOf("۱۵۰", "١٥٠", "150")) {
            assertEquals("15000", money.raw(typed, 100))
            assertEquals("150", quantity.raw(typed, 100))
            assertEquals("150", digits(typed))
        }
        assertEquals("text stays as typed", "۱۵۰", Field("t").raw("۱۵۰", 100))
    }

    @Test fun `a date the picker cannot show is no date`() {
        for (iso in listOf("+999999999-12-31", "+12026-12-24", "-2026-12-24")) assertNull(parseDate(iso))
        assertEquals(R.string.screens_error_date, Field("d", type = FieldType.DATE).error("+999999999-12-31"))
    }
}
