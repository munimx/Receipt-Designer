package com.receiptdesigner.render

import com.receiptdesigner.model.BarcodeFormat
import com.receiptdesigner.model.Cell
import com.receiptdesigner.model.Content
import com.receiptdesigner.model.Edges
import com.receiptdesigner.model.Field
import com.receiptdesigner.model.FieldType
import com.receiptdesigner.model.FontId
import com.receiptdesigner.model.HAlign
import com.receiptdesigner.model.Item
import com.receiptdesigner.model.Overflow
import com.receiptdesigner.model.ReceiptData
import com.receiptdesigner.model.RowType
import com.receiptdesigner.model.Style
import com.receiptdesigner.model.VAlign
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PropertyTest {
    private val renderer = Renderer(assets)

    @Test fun `R3 no style, font, overflow or width lets ink out of the content box`() {
        val texts = listOf("fjWgÅ 12,500,000", "ککگ چھّٹیاں jکچھ", "你W")
        var drawn = 0
        for (font in FontId.entries) for (overflow in Overflow.entries) for (align in HAlign.entries)
            for (width in listOf(8, 11, 30, 90)) for (look in 0..3) for (text in texts) {
                val edges = if (look and 1 != 0) Edges(1, 2, 1, 3) else Edges()
                val style = Style(
                    font, if (width > 20) 26 else 14, bold = look and 1 != 0, italic = look and 2 != 0, underline = look and 2 != 0,
                    hAlign = align, vAlign = VAlign.entries[look % 3], padding = edges, overflow = overflow, minSizeDots = 9,
                )
                val result = renderer.render(
                    template(listOf(40, width, 200 - width), row(minHeight = 9), row(text(text, 1, style)), row(minHeight = 9)), ReceiptData(),
                )
                val rect = result.cells.single()
                val inside = result.bitmap.count(
                    40 + edges.left, 9 + edges.top, 40 + width - edges.right, rect.bottom - edges.bottom,
                )
                assertEquals("$text $width $style", inside, result.bitmap.count())
                if (inside > 0) drawn++
            }
        assertTrue(drawn > 1200)
    }

    @Test fun `any valid template with any data renders without an exception`() {
        val random = Random(42)
        val strings = listOf(
            "", " ", "\n", "\n\n x", "\uD800", "a\uDC00b", "x".repeat(100_000), "ا".repeat(30_000), "a b ".repeat(20_000), "\u0301",
            "\u202E\u2066\u2069", "{", "{shop}", "👨‍👩‍👧", "\u200D\u200C", "ab\u0301\u0301ک\u0651", "\u0000\t\r",
        )
        fun edges() = if (random.nextInt(3) > 0) Edges() else Edges(random.nextInt(60), random.nextInt(60), random.nextInt(60), random.nextInt(60))
        repeat(250) {
            val columns = List(random.nextInt(1, 5)) { random.nextInt(8, 120) }.let { it + (8 - it.sum() % 8 + 8) }
            fun content(): Content = when (random.nextInt(9)) {
                0 -> Content.Empty
                1 -> Content.Qr(listOf("{shop}", "", "{item.name}", "x").random(random))
                2 -> Content.Barcode("{shop}", BarcodeFormat.entries.random(random), 8)
                3 -> Content.Line(random.nextInt(1, 30), random.nextBoolean())
                4 -> Content.PixelArt(9, 1, "//8=")
                5 -> Content.Image("AAAA")
                else -> Content.Text(listOf("{shop}", "{item.name} {item.size}", "{subtotal}", "{item.total}", "{date}{paid}", strings.random(random).take(4000)).random(random))
            }
            val rows = List(random.nextInt(5)) {
                val cells = columns.indices.filter { random.nextInt(3) > 0 }.map { c ->
                    Cell(c, content = content(), style = Style(
                        FontId.entries.random(random), random.nextInt(6, 60), random.nextBoolean(), random.nextBoolean(), random.nextBoolean(),
                        random.nextBoolean(), HAlign.entries.random(random), VAlign.entries.random(random), edges(), edges(),
                        Overflow.entries.random(random), random.nextInt(6, 60),
                    ))
                }
                row(*cells.toTypedArray(), type = RowType.entries.random(random), minHeight = random.nextInt(20))
            }
            fun long() = listOf(0L, -1L, 100L, -12_300L, Long.MIN_VALUE, Long.MAX_VALUE).random(random)
            fun string() = strings.random(random)
            val fields = listOf(Field("shop"), Field("paid", type = FieldType.MONEY, required = random.nextBoolean()), Field("item.size", type = FieldType.DATE))
            val data = ReceiptData(
                mapOf("shop" to string(), "paid" to string()), List(random.nextInt(4)) { Item(string(), long(), long(), mapOf("size" to string())) },
                string(), string(), string(),
            )
            val result = renderer.render(template(columns, *rows.toTypedArray(), fields = fields), data)
            assertTrue(result.bitmap.height <= MAX_HEIGHT)
            assertTrue(result.cells.all { it.top <= it.bottom && it.bottom <= result.bitmap.height })
        }
    }

    @Test fun `R7 same input, same dots, whatever the phone language and thread`() {
        val template = shopTemplate(384)
        val data = stressData(template)
        val expected = renderer.render(template, data)
        assertEquals(expected.bitmap, renderer.render(template, data).bitmap)
        val before = Locale.getDefault()
        try {
            for (tag in listOf("ur-PK", "ar-EG-u-nu-arab", "tr-TR", "fa-IR")) {
                Locale.setDefault(Locale.forLanguageTag(tag))
                val result = Renderer(assets).render(template, data)
                assertEquals(tag, expected.bitmap, result.bitmap)
                assertEquals(expected.warnings, result.warnings)
                assertEquals(expected.cells, result.cells)
            }
        } finally {
            Locale.setDefault(before)
        }
        val shared = Renderer(assets)
        val pool = Executors.newFixedThreadPool(4)
        val all = pool.invokeAll(List(8) { Callable { shared.render(template, data).bitmap } }).map { it.get() }
        pool.shutdown()
        assertTrue(all.all { it == expected.bitmap })
    }

    @Test fun `P2 a receipt of 2000 dots is quick`() {
        val template = shopTemplate(384)
        val items = List(17) { Item("Item number $it with a name", 1L + it, 100L * (it * 37 + 1)) }
        val data = sampleData(template).copy(items = items)
        repeat(5) { Renderer(assets).render(template, data) } // warm up
        fun millis(block: () -> Unit) = System.nanoTime().let { block(); (System.nanoTime() - it) / 1e6 }
        val cold = Renderer(assets).also { it.render(template, sampleData(template)) }
        val height = cold.render(template, sampleData(template).copy(items = items.map { it.copy(name = it.name + "x") })).bitmap.height
        val fresh = List(5) { val r = Renderer(assets); millis { r.render(template, data) } }.sorted()[2]
        val first = List(5) { i -> millis { cold.render(template, data.copy(items = items.map { it.copy(name = "$i ${it.name}", price = it.price + 100 * i) })) } }.sorted()[2]
        val again = List(5) { millis { cold.render(template, data) } }.sorted()[2]
        println("TIMING $height dots: new renderer %.1f ms, new data %.1f ms, unchanged %.1f ms".format(Locale.ROOT, fresh, first, again))
        assertTrue(height in 1900..2400)
        assertTrue("$first ms", first < 300)
    }
}
