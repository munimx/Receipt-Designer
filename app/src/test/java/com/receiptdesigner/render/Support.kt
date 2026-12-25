package com.receiptdesigner.render

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.receiptdesigner.model.Cell
import com.receiptdesigner.model.Content
import com.receiptdesigner.model.Field
import com.receiptdesigner.model.FontId
import com.receiptdesigner.model.ReceiptData
import com.receiptdesigner.model.Row
import com.receiptdesigner.model.RowType
import com.receiptdesigner.model.Style
import com.receiptdesigner.model.Template
import com.receiptdesigner.model.problems
import org.junit.Assert.assertEquals

internal val assets get() = ApplicationProvider.getApplicationContext<Context>().assets

/** The defaults of app 1.0 and 1.1: templates made with them must keep their look dot for dot. */
internal val SANS_24 = Style(font = FontId.SANS, sizeDots = 24)

internal fun text(text: String, column: Int = 0, style: Style = SANS_24, colSpan: Int = 1, rowSpan: Int = 1) =
    Cell(column, colSpan, rowSpan, Content.Text(text), style)

internal fun row(vararg cells: Cell, type: RowType = RowType.STATIC, minHeight: Int = 0) =
    Row(type = type, minHeight = minHeight, cells = cells.toList())

internal fun template(columns: List<Int>, vararg rows: Row, fields: List<Field> = emptyList()) =
    Template(paperWidth = columns.sum(), columns = columns, rows = rows.toList(), fields = fields)
        .also { assertEquals(emptyList<String>(), it.problems()) }

/** One cell filling a one-column paper. */
internal fun Renderer.one(content: Content, width: Int, style: Style = SANS_24, data: ReceiptData = ReceiptData()) =
    render(template(listOf(width), row(Cell(0, content = content, style = style))), data)

internal val RenderResult.kinds get() = warnings.map { it.kind }.toSet()

/** Black dots in the rectangle. */
internal fun MonoBitmap.count(left: Int = 0, top: Int = 0, right: Int = width, bottom: Int = height): Int =
    (top until bottom).sumOf { y -> (left until right).count { x -> this[x, y] } }

/** Number of separate horizontal bands of ink. */
internal fun MonoBitmap.bands(): Int {
    val inked = (0 until height).map { count(top = it, bottom = it + 1) > 0 }
    return inked.indices.count { inked[it] && (it == 0 || !inked[it - 1]) }
}
