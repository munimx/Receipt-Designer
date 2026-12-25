package com.receiptdesigner.storage

import com.receiptdesigner.model.Cell
import com.receiptdesigner.model.Content
import com.receiptdesigner.model.DEFAULT_MARGIN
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
internal const val STARTERS_VERSION = 4

/** The one saved last is on top of the list. */
internal fun starterTemplates() = listOf(simpleToken(), restaurantBill(), shopSale(), invoice(), medicalStore())

/** The new look of a starter from app 1.0 to 1.2 with the same id and name, or null if [old] is anything else. */
internal fun newStarterFor(old: Template): Template? {
    val content = old.copy(id = "", name = "", rows = old.rows.map { it.copy(id = "") }).toJson()
    val hash = MessageDigest.getInstance("SHA-256").digest(content.encodeToByteArray())
        .joinToString("") { "%02x".format(it) }
    return when (hash) {
        "da83d8bb9d1f0d74dc8d76211c09ecca0cc509da58bab5c4579ee38982f39249",
        "4e8d636a9cd8bb3db123e3156c46f637d4ced1172d91788ee4a8837d2b687626" -> shopSale()
        "e19caeee21fa189f7c723bd928da7606309868d328dcd483f21e03c662adc8b1",
        "821a4459c71a68dca35c5528b85ea8ebb716bde26c7e795f075da0764b01d8c3" -> restaurantBill()
        "b01469489e488ae561a0c08f27e5a519d04a4ca3080dbeaf96e8f4a68418974c",
        "24c69c96fe002469baa2fa4767de804b23b798c9e9ac0fdbd2a7ae2f34dd0987" -> simpleToken()
        "165751626d5fb47fb5777bc848fc390ea1d7a7bd6ef6e88e1a93cc32aced75f2" -> // Its texts change too, so one with another name belongs to somebody.
            return if (old.name == "Medical store") invoice().copy(id = old.id) else null
        else -> null
    }?.copy(id = old.id, name = old.name)
}

internal fun invoice() = Template(
    name = "Invoice",
    paperWidth = 384,
    margin = DEFAULT_MARGIN,
    columns = listOf(50, 200, 70),
    fields = listOf(
        Field("store", "Store name", default = "STORE NAME", required = true),
        Field("address", "Address", default = "Shop number, Market"),
        Field("area", "Area", default = "Block, Town"),
        Field("phone", "Phone", default = "Phone: 0000-0000000"),
        Field("customer", "Customer", default = "Walk-in customer"),
        Field("note", "Note at the end", default = "Thank you for your business!"),
    ),
    rows = listOf(
        full("{store}", CENTER, 3),
        full("{address}", CENTER, 3),
        full("{area}", CENTER, 3),
        full("{phone}", CENTER, 3),
        line(3),
        blank(),
        full("Invoice #: {receiptNo}", span = 3),
        full("Date: {date}", span = 3),
        blank(),
        full("Customer: {customer}", span = 3),
        line(3),
        blank(),
        Row(cells = listOf(cell(0, 1, "Qty", HEAD), cell(1, 1, "Item", HEAD), cell(2, 1, "Amount", HEAD.copy(hAlign = HAlign.RIGHT)))),
        line(3),
        Row(
            type = RowType.REPEAT,
            cells = listOf(
                cell(0, 1, "{item.qty}", TEXT.copy(overflow = Overflow.SHRINK, padding = Edges(right = 10))),
                cell(1, 1, "{item.name}", NAME), cell(2, 1, "{item.total}", NUMBER),
            ),
        ),
        line(3),
        full("TOTAL: {subtotal}", RIGHT.copy(overflow = Overflow.SHRINK), 3),
        line(3),
        blank(),
        full("{note}", span = 3),
        line(3),
    ),
)

internal fun medicalStore() = Template(
    name = "Medical store",
    paperWidth = 384,
    margin = DEFAULT_MARGIN,
    columns = listOf(132, 36, 64, 88),
    fields = listOf(
        Field("store", "Store name", default = "MEDICAL STORE", required = true),
        Field("address", "Address, first line", default = "Shop number, Road"),
        Field("area", "Address, second line", default = "Area, City"),
        Field("license", "License number", default = "00-000-0000-00000P"),
        Field("customer", "Customer", default = "Walk-in customer"),
    ),
    rows = listOf(
        full("{store}", CENTER.copy(bold = true, sizeDots = 40, overflow = Overflow.SHRINK, minSizeDots = 28)),
        full("{address}", CENTER),
        full("{area}", CENTER),
        full("Lic # {license}", CENTER),
        blank(),
        Row(cells = listOf(cell(0, 1, "No. {receiptNo}", TEXT), cell(1, 3, "{date} {time}", RIGHT))),
        full("M/s: {customer}"),
        rule(),
    ) + itemTable(rule(), "Item Name") + listOf(
        rule(),
        full("Total items: {items.count}"),
        Row(cells = listOf(cell(0, 2, "Gross Total:", RIGHT.copy(bold = true)), cell(2, 2, "{subtotal}", NUMBER.copy(bold = true)))),
    ),
)

private fun shopSale() = Template(
    name = "Shop sale",
    paperWidth = 384,
    margin = DEFAULT_MARGIN,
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
    margin = DEFAULT_MARGIN,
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
    margin = DEFAULT_MARGIN,
    columns = listOf(160, 160),
    fields = listOf(
        Field("shop", "Shop name", default = "Shop name", required = true),
        Field("counter", "Counter", default = "1"),
    ),
    rows = listOf(
        full("{shop}", CENTER.copy(bold = true), 2),
        line(2),
        full("Your number", CENTER, 2),
        full("{receiptNo}", CENTER.copy(bold = true, sizeDots = 160, overflow = Overflow.SHRINK, minSizeDots = 28), 2),
        full("Counter {counter}", CENTER, 2),
        line(2),
        Row(cells = listOf(cell(0, 1, "{date}", TEXT), cell(1, 1, "{time}", RIGHT))),
        full("Thank you for waiting!", CENTER, 2),
    ),
)

// Name, quantity, price, total.
private val ITEM_COLUMNS = listOf(120, 36, 68, 96)

private val TEXT = Style()
private val CENTER = Style(hAlign = HAlign.CENTER)
private val RIGHT = Style(hAlign = HAlign.RIGHT)
// Shrinks, so that a heading stays whole when more columns are added.
private val HEAD = Style(overflow = Overflow.SHRINK)
private val NAME = Style(padding = Edges(right = 6))
// The left padding keeps large amounts in neighbouring columns apart.
private val NUMBER = RIGHT.copy(overflow = Overflow.SHRINK, padding = Edges(left = 8))

private fun cell(column: Int, span: Int, text: String, style: Style) =
    Cell(column, colSpan = span, content = Content.Text(text), style = style)

private fun full(text: String, style: Style = TEXT, span: Int = 4) = Row(cells = listOf(cell(0, span, text, style)))

private fun blank() = Row(minHeight = 31)

private fun line(span: Int = 4) = Row(
    cells = listOf(
        Cell(0, colSpan = span, content = Content.Line(dashed = true), style = Style(padding = Edges(top = 22, bottom = 7))),
    ),
)

/** A solid line across all four columns. */
private fun rule() = Row(cells = listOf(Cell(0, colSpan = 4, content = Content.Line(), style = Style(padding = Edges(top = 6, bottom = 6)))))

private fun itemTable(divider: Row = line(), nameHeading: String = "Item") = listOf(
    Row(
        cells = listOf(nameHeading, "Qty", "Price", "Total").mapIndexed { c, name ->
            cell(c, 1, name, if (c == 0) HEAD else HEAD.copy(hAlign = HAlign.RIGHT))
        },
    ),
    divider,
    Row(
        type = RowType.REPEAT,
        cells = listOf(
            cell(0, 1, "{item.name}", NAME), cell(1, 1, "{item.qty}", NUMBER),
            cell(2, 1, "{item.price}", NUMBER), cell(3, 1, "{item.total}", NUMBER),
        ),
    ),
)

private fun total() = Row(
    cells = listOf(
        cell(0, 1, "TOTAL", TEXT.copy(bold = true)), cell(1, 3, "{subtotal}", NUMBER.copy(bold = true)),
    ),
)
