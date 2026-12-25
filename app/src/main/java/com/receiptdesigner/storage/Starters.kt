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
import com.receiptdesigner.model.toJson
import java.security.MessageDigest

/** Raise it when the starters change, and extend `updateStarters` for phones that have the old ones. */
internal const val STARTERS_VERSION = 2

/** The one saved last is on top of the list. */
internal fun starterTemplates() = listOf(simpleToken(), restaurantBill(), shopSale(), medicalStore())

/** The new look of a starter from app 1.0 or 1.1 with the same id and name, or null if [old] is anything else. */
internal fun newStarterFor(old: Template): Template? {
    val content = old.copy(id = "", name = "", rows = old.rows.map { it.copy(id = "") }).toJson()
    val hash = MessageDigest.getInstance("SHA-256").digest(content.encodeToByteArray())
        .joinToString("") { "%02x".format(it) }
    return when (hash) {
        "a3015d8b1bc1d6f1e3e250150125affca19235c8c3c003af33da42c6b49a172b" -> shopSale()
        "6bd57e982781cf6933bfa0cb5e8193a1fb0a32678d22b5f9376333660fbc1577" -> restaurantBill()
        "059e7941bd146d93e4571953f72f9ef2bcd81bcc97ed8d589f2524e1f1bcddf1" -> simpleToken()
        else -> null
    }?.copy(id = old.id, name = old.name)
}

// Widths are multiples of 12 dots, the width of one letter.

internal fun medicalStore() = Template(
    name = "Medical store",
    paperWidth = 384,
    columns = listOf(60, 240, 84),
    fields = listOf(
        Field("store", "Store name", default = "MEDICAL STORE", required = true),
        Field("address", "Address", default = "Shop number, Market"),
        Field("area", "Area", default = "Block, Town"),
        Field("license", "License number", default = "00-000-0000-000000P"),
        Field("customer", "Customer", default = "Walk-in customer"),
    ),
    rows = listOf(
        full("{store}", CENTER, 3),
        full("{address}", CENTER, 3),
        full("{area}", CENTER, 3),
        line(3),
        blank(),
        full("Lic# {license}", span = 3),
        full("Invoice #: {receiptNo}", span = 3),
        full("Date: {date}", span = 3),
        blank(),
        full("Customer: {customer}", span = 3),
        line(3),
        blank(),
        Row(cells = listOf(cell(0, 1, "Qty", TEXT), cell(1, 1, "Medicine", TEXT), cell(2, 1, "Amount", RIGHT))),
        line(3),
        Row(
            type = RowType.REPEAT,
            cells = listOf(
                cell(0, 1, "{item.qty}", TEXT.copy(overflow = Overflow.SHRINK, padding = Edges(right = 12))),
                cell(1, 1, "{item.name}", TEXT), cell(2, 1, "{item.total}", NUMBER),
            ),
        ),
        line(3),
        full("TOTAL: {subtotal}", RIGHT.copy(overflow = Overflow.SHRINK), 3),
        line(3),
        blank(),
        full("No return of loose items,\nfridge items and vaccines.", span = 3),
        blank(),
        full("Returns must be claimed\nwithin 5 days.", span = 3),
        line(3),
    ),
)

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
        full("{shop}", CENTER.copy(bold = true)),
        full("{address}", CENTER),
        full("Phone: {phone}", CENTER),
        line(),
        full("Receipt no: {receiptNo}"),
        full("Date: {date}  {time}"),
        full("Customer: {customer}"),
        line(),
    ) + itemTable() + listOf(
        line(),
        total(),
        line(),
        full("Thank you for shopping with us!", CENTER),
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
        full("{restaurant}", CENTER.copy(bold = true)),
        full("Phone: {phone}", CENTER),
        full("TABLE {table}", CENTER.copy(bold = true, invert = true, padding = Edges(8, 4, 8, 4))),
        full("Bill no: {receiptNo}"),
        full("Date: {date}  {time}"),
        full("Served by: {server}"),
        line(),
    ) + itemTable() + listOf(
        line(),
        total(),
        line(),
        full("Thank you, please come again!", CENTER),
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
        full("{shop}", CENTER.copy(bold = true), 2),
        line(2),
        full("Your number", CENTER, 2),
        full("{receiptNo}", CENTER.copy(bold = true, sizeDots = 160, overflow = Overflow.SHRINK, minSizeDots = 34), 2),
        full("Counter {counter}", CENTER, 2),
        line(2),
        Row(cells = listOf(cell(0, 1, "{date}", TEXT), cell(1, 1, "{time}", RIGHT))),
        full("Thank you for waiting!", CENTER, 2),
    ),
)

// Name, quantity, price, total.
private val ITEM_COLUMNS = listOf(132, 48, 84, 120)

private val TEXT = Style()
private val CENTER = Style(hAlign = HAlign.CENTER)
private val RIGHT = Style(hAlign = HAlign.RIGHT)
// The left padding keeps large amounts in neighbouring columns apart.
private val NUMBER = RIGHT.copy(overflow = Overflow.SHRINK, padding = Edges(left = 12))

private fun cell(column: Int, span: Int, text: String, style: Style) =
    Cell(column, colSpan = span, content = Content.Text(text), style = style)

private fun full(text: String, style: Style = TEXT, span: Int = 4) = Row(cells = listOf(cell(0, span, text, style)))

private fun blank() = Row(minHeight = 36)

private fun line(span: Int = 4) = Row(
    cells = listOf(
        Cell(0, colSpan = span, content = Content.Line(dashed = true), style = Style(padding = Edges(top = 17, bottom = 17))),
    ),
)

private fun itemTable() = listOf(
    Row(cells = listOf(cell(0, 1, "Item", TEXT), cell(1, 1, "Qty", RIGHT), cell(2, 1, "Price", RIGHT), cell(3, 1, "Total", RIGHT))),
    line(),
    Row(
        type = RowType.REPEAT,
        cells = listOf(
            cell(0, 1, "{item.name}", TEXT), cell(1, 1, "{item.qty}", NUMBER),
            cell(2, 1, "{item.price}", NUMBER), cell(3, 1, "{item.total}", NUMBER),
        ),
    ),
)

private fun total() = Row(
    cells = listOf(
        cell(0, 1, "TOTAL", TEXT.copy(bold = true)), cell(1, 3, "{subtotal}", NUMBER.copy(bold = true)),
    ),
)
