package com.receiptdesigner.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelTest {
    private val sample = """
        {"schemaVersion": 1, "paperWidth": 384, "columns": [200, 64, 120],
         "fields": [{"key": "shop", "type": "text", "required": true}],
         "rows": [
           {"type": "static", "cells": [{"column": 0, "colSpan": 3, "content": {"text": "{shop}"},
             "style": {"sizeDots": 32, "hAlign": "center", "overflow": "shrink", "minSizeDots": 20}}]},
           {"type": "repeat", "cells": [
             {"column": 0, "content": {"text": "{item.name}"}, "style": {"overflow": "wrap"}},
             {"column": 1, "content": {"text": "{item.qty}"}, "style": {"hAlign": "right"}},
             {"column": 2, "content": {"text": "{item.total}"}, "style": {"hAlign": "right"}}]}]}
    """

    private fun base(rows: List<Row> = listOf(Row(), Row())) =
        Template(paperWidth = 384, columns = listOf(200, 184), rows = rows)

    @Test fun `the document's sample parses with defaults`() {
        val t = templateFromJson(sample)
        assertEquals(Content.Text("{shop}"), t.rows[0].cells[0].content)
        assertEquals(HAlign.CENTER, t.rows[0].cells[0].style.hAlign)
        val name = t.rows[1].cells[0].style
        assertEquals(FontId.SANS to 24, name.font to name.sizeDots) // the defaults of version 1
        assertEquals(32, t.rows[0].cells[0].style.sizeDots)
        assertEquals(Edges(), name.padding)
        assertEquals("shop", t.fields[0].label)
    }

    @Test fun `older templates get a margin unless it would spoil them`() {
        val old = templateFromJson(sample)
        assertEquals(32, old.margin)
        assertEquals(320, old.columns.sum())
        assertEquals(old, templateFromJson(old.toJson()))

        fun version2(content: Content, style: String = "{}") = templateFromJson(
            base(listOf(Row(cells = listOf(Cell(0, colSpan = 2, content = content))))).toJson()
                .replace("\"schemaVersion\":3", "\"schemaVersion\":2").replace("\"colSpan\":2,", "\"colSpan\":2,\"style\":$style,"),
        )
        fun art(width: Int) = Content.PixelArt(width, 1, java.util.Base64.getEncoder().encodeToString(ByteArray((width + 7) / 8)))
        assertEquals(32, version2(art(320)).margin)
        assertEquals(0, version2(art(321)).margin)
        assertEquals(0, version2(Content.Barcode("1")).margin)
        assertEquals(0, version2(Content.Qr("1")).margin)
        // 34 was the default size of version 2, and so was not in the file.
        assertEquals(AUTO_SIZE, version2(Content.Text("a")).rows[0].cells[0].style.sizeDots)
        assertEquals(34, version2(Content.Text("a"), """{"font":"sans"}""").rows[0].cells[0].style.sizeDots)
    }

    @Test fun `every content type survives a round trip`() {
        val contents = listOf(
            Content.Empty, Content.Text("a"), Content.Image("AAAA"), Content.Qr("q"),
            Content.Barcode("123", BarcodeFormat.CODE_39, 40), Content.Line(3, true), Content.PixelArt(8, 1, "/w=="),
        )
        val t = base(contents.map { Row(cells = listOf(Cell(0, content = it))) })
        assertEquals(t, templateFromJson(t.toJson()))
        assertTrue(t.toJson().contains("\"schemaVersion\":3"))
        assertEquals(FontId.RECEIPT to AUTO_SIZE, templateFromJson(t.toJson()).rows[0].cells[0].style.run { font to sizeDots })
    }

    @Test fun `bad files are rejected with InvalidTemplateException only`() {
        val bad = listOf(
            "", "nonsense", "[]", "null", "{}", """{"schemaVersion":{}}""", """{"schemaVersion":"x"}""",
            sample.replace("\"schemaVersion\": 1", "\"schemaVersion\": 4"),
            sample.replace("\"schemaVersion\": 1", "\"schemaVersion\": 3, \"margin\": -1"),
            sample.replace("\"schemaVersion\": 1", "\"schemaVersion\": 3, \"margin\": 24"),
            sample.replace("{\"overflow\": \"wrap\"}", "[]"),
            sample.replace("[200, 64, 120]", "[200, 64, 121]"),
            sample.replace("[200, 64, 120]", "[380, 2, 2]"),
            sample.replace("\"colSpan\": 3", "\"colSpan\": 2147483647"),
            sample.replace("{\"text\": \"{shop}\"}", "{\"text\": \"a\", \"qr\": \"b\"}"),
            "[".repeat(200_000),
        )
        for (json in bad) assertThrows(json.take(80), InvalidTemplateException::class.java) { templateFromJson(json) }
    }

    @Test fun `overlaps and merges across repeat rows are invalid`() {
        assertTrue(base(listOf(Row(cells = listOf(Cell(0, colSpan = 2), Cell(1))))).problems().isNotEmpty())
        assertTrue(base(listOf(Row(cells = listOf(Cell(0, rowSpan = 2))), Row(type = RowType.REPEAT))).problems().isNotEmpty())
        assertEquals(emptyList<String>(), base(listOf(Row(cells = listOf(Cell(0, rowSpan = 2))), Row(cells = listOf(Cell(1))))).problems())
    }

    @Test fun `money is whole rupees only`() {
        assertEquals("1,234,567", formatMoney(123_456_700))
        assertEquals("0", formatMoney(0))
        assertEquals(12_500_00L, parseRupees(" 12,500 "))
        for (bad in listOf("", "99.50", "-5", "abc", "99999999999999999999", "92233720368547759")) assertNull(bad, parseRupees(bad))
    }

    @Test fun `totals detect overflow`() {
        assertEquals(600L, ReceiptData(items = listOf(Item(qty = 2, price = 100), Item(qty = 4, price = 100))).subtotal)
        assertNull(ReceiptData(items = listOf(Item(qty = Long.MAX_VALUE, price = 2))).subtotal)
    }
}
