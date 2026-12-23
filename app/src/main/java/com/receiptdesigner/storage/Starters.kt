package com.receiptdesigner.storage

import com.receiptdesigner.model.Cell
import com.receiptdesigner.model.Content
import com.receiptdesigner.model.Edges
import com.receiptdesigner.model.Field
import com.receiptdesigner.model.HAlign
import com.receiptdesigner.model.Overflow
import com.receiptdesigner.model.Row
import com.receiptdesigner.model.RowType
import com.receiptdesigner.model.Style
import com.receiptdesigner.model.Template
import com.receiptdesigner.model.VAlign

internal fun starterTemplates() = listOf(shopSale(), restaurantBill(), simpleToken())

// Name, quantity, price, total: 384 dots.
private val ITEM_COLUMNS = listOf(140, 48, 88, 108)

private fun shopSale() = Template(
    name = "Shop sale",
    paperWidth = 384,
    columns = ITEM_COLUMNS,
    fields = listOf(
        Field("shop", "Shop name", default = "Shop name", required = true),
        Field("address", "Address", default = "Street, City"),
        Field("phone", "Phone", default = "0000-0000000"),
        Field("customer", "Customer", default = "Walk-in customer"),
    ),
    rows = listOf(
        title("{shop}"),
        centered("{address}"),
        centered("Phone: {phone}"),
        line(),
        pair("Receipt no. {receiptNo}", "{date}  {time}"),
        full("Customer: {customer}"),
    ) + itemTable() + listOf(
        line(),
        total(),
        line(),
        centered("Thank you for shopping with us!", bold = true),
    ),
)

private fun restaurantBill() = Template(
    name = "Restaurant bill",
    paperWidth = 384,
    columns = ITEM_COLUMNS,
    fields = listOf(
        Field("restaurant", "Restaurant name", default = "Restaurant name", required = true),
        Field("phone", "Phone", default = "0000-0000000"),
        Field("table", "Table number", default = "1", required = true),
        Field("server", "Served by", default = "Staff"),
    ),
    rows = listOf(
        title("{restaurant}"),
        centered("Phone: {phone}"),
        Row(cells = listOf(cell(0, 4, "TABLE {table}", HEADLINE.copy(sizeDots = 32, invert = true, padding = Edges(8, 4, 8, 4))))),
        pair("Bill no. {receiptNo}", "{date}  {time}"),
        full("Served by: {server}"),
    ) + itemTable() + listOf(
        line(),
        total(),
        line(),
        centered("Thank you, please come again!", bold = true),
    ),
)

private fun simpleToken() = Template(
    name = "Simple token",
    paperWidth = 384,
    columns = listOf(192, 192),
    fields = listOf(
        Field("shop", "Shop name", default = "Shop name", required = true),
        Field("counter", "Counter", default = "1"),
    ),
    rows = listOf(
        Row(cells = listOf(cell(0, 2, "{shop}", HEADLINE.copy(sizeDots = 32)))),
        line(2),
        Row(cells = listOf(cell(0, 2, "Your number", TEXT.copy(hAlign = HAlign.CENTER, sizeDots = 26)))),
        Row(
            cells = listOf(cell(0, 2, "{receiptNo}", HEADLINE.copy(sizeDots = 120, minSizeDots = 32))),
        ),
        Row(cells = listOf(cell(0, 2, "Counter {counter}", HEADLINE.copy(sizeDots = 30)))),
        line(2),
        Row(cells = listOf(cell(0, 1, "{date}", TEXT), cell(1, 1, "{time}", TEXT.copy(hAlign = HAlign.RIGHT)))),
        Row(cells = listOf(cell(0, 2, "Thank you for waiting!", TEXT.copy(hAlign = HAlign.CENTER)))),
    ),
)

private val TEXT = Style(sizeDots = 22, padding = Edges(2, 2, 2, 2))
// The wider left padding keeps large amounts in neighbouring columns apart.
private val NUMBER = TEXT.copy(
    hAlign = HAlign.RIGHT, overflow = Overflow.SHRINK, minSizeDots = 14, padding = Edges(8, 2, 2, 2),
)
private val HEADLINE = TEXT.copy(bold = true, hAlign = HAlign.CENTER, overflow = Overflow.SHRINK, minSizeDots = 22)

private fun cell(column: Int, span: Int, text: String, style: Style) =
    Cell(column, colSpan = span, content = Content.Text(text), style = style)

private fun title(text: String) = Row(cells = listOf(cell(0, 4, text, HEADLINE.copy(sizeDots = 40))))

private fun full(text: String) = Row(cells = listOf(cell(0, 4, text, TEXT)))

private fun centered(text: String, bold: Boolean = false) =
    Row(cells = listOf(cell(0, 4, text, TEXT.copy(hAlign = HAlign.CENTER, bold = bold))))

private fun pair(left: String, right: String) = Row(
    cells = listOf(
        cell(0, 2, left, TEXT.copy(overflow = Overflow.SHRINK)),
        cell(2, 2, right, TEXT.copy(hAlign = HAlign.RIGHT, overflow = Overflow.SHRINK)),
    ),
)

private fun line(span: Int = 4) = Row(
    cells = listOf(
        Cell(0, colSpan = span, content = Content.Line(dashed = true), style = Style(padding = Edges(0, 6, 0, 6))),
    ),
)

private fun itemTable(): List<Row> {
    val header = TEXT.copy(sizeDots = 20, bold = true, borders = Edges(top = 2, bottom = 2), padding = Edges(2, 4, 2, 4))
    val headerRight = header.copy(hAlign = HAlign.RIGHT)
    return listOf(
        Row(
            minHeight = 32,
            cells = listOf(
                cell(0, 1, "Item", header), cell(1, 1, "Qty", headerRight),
                cell(2, 1, "Price", headerRight), cell(3, 1, "Total", headerRight),
            ),
        ),
        Row(
            type = RowType.REPEAT,
            cells = listOf(
                cell(0, 1, "{item.name}", TEXT), cell(1, 1, "{item.qty}", NUMBER),
                cell(2, 1, "{item.price}", NUMBER), cell(3, 1, "{item.total}", NUMBER),
            ),
        ),
    )
}

private fun total() = Row(
    cells = listOf(
        cell(0, 1, "TOTAL", TEXT.copy(sizeDots = 30, bold = true, overflow = Overflow.SHRINK, vAlign = VAlign.MIDDLE)),
        cell(1, 3, "{subtotal}", NUMBER.copy(sizeDots = 36, bold = true, vAlign = VAlign.MIDDLE)),
    ),
)
