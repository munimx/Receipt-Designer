package com.receiptdesigner.ui.screens

import androidx.lifecycle.ViewModelStore
import com.receiptdesigner.App
import com.receiptdesigner.model.Field
import com.receiptdesigner.model.FieldType
import com.receiptdesigner.model.Item
import com.receiptdesigner.model.ReceiptData
import com.receiptdesigner.model.Template
import com.receiptdesigner.printer.NoScanAdapter
import com.receiptdesigner.printer.PrintError
import com.receiptdesigner.printer.PrintState
import com.receiptdesigner.storage.Repository
import java.io.IOException
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The real app, database and Bluetooth code; only the Bluetooth radio is Robolectric's. */
@RunWith(RobolectricTestRunner::class)
@Config(application = App::class, shadows = [NoScanAdapter::class, PrinterSocket::class])
class FillViewModelTest {
    private val app = theApp()
    private val template = app.saved(shopTemplate())
    private val store = ViewModelStore()

    @Before fun pair() = app.pairPrinter()

    private fun open(repo: Repository = app.repository, of: Template = template) =
        FillViewModel(app, of.id, repo).also { vm -> store.put("fill", vm); waitFor("the form") { vm.template != null } }

    /** Opens the form as after closing and starting the app again. */
    private fun reopen(): FillViewModel { store.clear(); return open() }

    private fun FillViewModel.type(key: String, typed: String) {
        val field = (template!!.receiptFields() + template!!.itemFields()).first { it.key == key }
        set(field, field.raw(typed, 100)!!)
    }

    private fun FillViewModel.addItem(name: String, qty: String, price: String) {
        editItem(-1)
        type(ITEM_NAME, name); type(ITEM_QTY, qty); type(ITEM_PRICE, price)
        saveItem(another = false)
    }

    private fun FillViewModel.showPreview() { openPreview(); waitFor("the preview") { preview != null } }

    private fun FillViewModel.printed() {
        print(1, app.settings())
        waitFor("the end of the job") { !printing }
    }

    /** Holds the printer in connect() until the latch opens. */
    private fun hold() = CountDownLatch(1).also { gate -> PrinterSocket.beforeConnect = { gate.await() } }

    @Test fun `typing is stored without leaving the form`() {
        val vm = open()
        vm.type("customer", "Al")
        vm.type("customer", "Ali")
        waitFor("autosave") { app.draft(template)?.values?.get("customer") == "Ali" }
    }

    @Test fun `everything typed comes back, even a half-typed item and a wrong amount`() {
        var vm = open()
        vm.type("shop", "")
        vm.type("advance", "12.5")
        vm.addItem("Tea", "2", "150")
        vm.editItem(-1)
        vm.type(ITEM_NAME, "Sug")
        vm.type(ITEM_QTY, "")
        vm.type(ITEM_PRICE, "9.")
        val typed = vm.data
        vm = reopen()
        assertEquals(typed, vm.data)
        assertEquals("emptied, not back to its default", "", vm.data.values["shop"])
        assertEquals(-1, vm.editing)
        assertEquals("9.", vm.data.values[ITEM_PRICE])
        assertEquals(listOf(Item("Tea", 2, 15000, mapOf("size" to "M"))), vm.data.items)
    }

    @Test fun `a failed save is reported and tried again`() {
        var full = true
        val vm = open(object : Repository by app.repository {
            override suspend fun saveDraft(templateId: String, data: ReceiptData) =
                if (full) throw IOException("The disk is full.") else app.repository.saveDraft(templateId, data)
        })
        vm.type("customer", "Ali")
        vm.flush()
        waitFor("a message") { vm.message != null }
        assertEquals("Could not save. The disk is full.", vm.message!!.resolve(app))
        full = false
        vm.flush()
        waitFor("the draft") { app.draft(template)?.values?.get("customer") == "Ali" }
    }

    @Test fun `editing, removing and undoing items`() {
        val vm = open()
        for (name in listOf("A", "B", "C")) vm.addItem(name, "1", "10")
        vm.editItem(1)
        assertFalse(vm.itemChanged)
        vm.type(ITEM_QTY, "0")
        assertTrue(vm.itemChanged)
        vm.saveItem(another = false)
        assertEquals("a quantity of 0 is refused", 1, vm.editing)
        assertEquals(ITEM_QTY, vm.focus)
        vm.type(ITEM_QTY, "5")
        vm.saveItem(another = false)
        assertEquals(listOf(1L, 5L, 1L), vm.data.items.map { it.qty })

        vm.removeItem(1)
        vm.type("customer", "Typed after removing")
        vm.undoRemove()
        assertEquals(listOf("A", "B", "C"), vm.data.items.map { it.name })
        assertEquals("Typed after removing", vm.data.values["customer"])
        vm.undoRemove()
        assertEquals("undone once only", 3, vm.data.items.size)

        vm.editItem(0)
        vm.type(ITEM_NAME, "Z")
        vm.closeItem()
        assertEquals("A", vm.data.items[0].name)
    }

    @Test fun `a missing required field or paisa stops the preview and gets the keyboard`() {
        val vm = open()
        assertTrue(vm.touched.isEmpty())
        vm.type("shop", " ")
        vm.openPreview()
        assertFalse(vm.previewing)
        assertEquals("shop", vm.focus)
        assertTrue("shop" in vm.touched)
        vm.type("shop", "S")
        vm.type("advance", "10.50")
        vm.openPreview()
        assertEquals("advance", vm.focus)
        vm.type("advance", "10")
        vm.showPreview()
    }

    @Test fun `what is shown is what is stored, and the draft does not come back`() {
        val vm = open()
        vm.addItem("Tea", "2", "150")
        vm.type("customer", "Ali") // its autosave is still pending when the job starts
        vm.showPreview()
        val shown = vm.preview!!
        assertEquals("1", shown.data.receiptNo)
        vm.printed()
        assertTrue(vm.sent)
        val entry = app.historyEntries().single()
        val (storedTemplate, storedData) = runBlocking { app.repository.historyReceipt(entry.id)!! }
        assertEquals(shown.template, storedTemplate)
        assertEquals(shown.data, storedData)
        assertEquals(shown.result.bitmap, app.renderer.render(storedTemplate, storedData).bitmap)
        assertEquals(2, app.nextNumber())

        vm.closePreview()
        vm.flush()
        store.clear()
        waitFor("time to pass") { true }
        Thread.sleep(600)
        waitFor("late writes") { true }
        assertNull(app.draft(template))
        assertEquals("", open().data.values["customer"])
    }

    @Test fun `printing the sent receipt once more adds nothing, a new receipt takes the next number`() {
        val vm = open()
        vm.type("customer", "Ali")
        vm.showPreview()
        vm.printed()
        app.printer.dismiss()
        vm.print(1, app.settings())
        waitFor("the second job") { app.printer.state.value == PrintState.Sent }
        assertEquals(1, app.historyEntries().size)
        assertEquals(2, app.nextNumber())

        vm.reset()
        assertEquals(PrintState.Idle, app.printer.state.value)
        assertEquals(template.withDefaults(ReceiptData()), vm.data)
        vm.type("customer", "Next")
        vm.showPreview()
        assertEquals("2", vm.data.receiptNo)
        vm.printed()
        assertEquals(listOf("2", "1"), app.historyEntries().map { it.receiptNo })
        assertEquals(3, app.nextNumber())
    }

    @Test fun `editing a sent receipt makes a new one`() {
        val vm = open()
        vm.showPreview()
        vm.printed()
        vm.closePreview()
        assertTrue(vm.sent)
        vm.type("customer", "Someone else")
        assertFalse(vm.sent)
        vm.showPreview()
        assertEquals("2", vm.data.receiptNo)
    }

    @Test fun `a failed job keeps draft and number, and history stays empty`() {
        val vm = open()
        vm.type("customer", "Ali")
        vm.showPreview()
        PrinterSocket.connectError = IOException()
        vm.printed()
        assertEquals(PrintState.Failed(PrintError.UNREACHABLE, false), app.printer.state.value)
        assertFalse(vm.sent)
        assertEquals("Ali", app.draft(template)!!.values["customer"])
        assertEquals(1, app.nextNumber())
        assertTrue(app.historyEntries().isEmpty())

        PrinterSocket.connectError = null
        PrinterSocket.failAfterBytes = 1000
        vm.printed()
        assertEquals(PrintState.Failed(PrintError.CONNECTION_LOST, true), app.printer.state.value)
        assertEquals(1, app.nextNumber())

        PrinterSocket.failAfterBytes = Int.MAX_VALUE
        vm.printed()
        assertTrue(vm.sent)
        assertEquals("1", app.historyEntries().single().receiptNo)
    }

    @Test fun `the next receipt typed while this one is being sent is not lost`() {
        val vm = open()
        vm.type("customer", "First")
        vm.showPreview()
        val gate = hold()
        vm.print(1, app.settings())
        vm.closePreview()
        vm.type("customer", "Second")
        store.clear() // and the screen is even closed before the job ends
        gate.countDown()
        waitFor("the end of the job") { !vm.printing }
        assertEquals("Second", open().data.values["customer"])
        val stored = runBlocking { app.repository.historyReceipt(app.historyEntries().single().id)!! }.second
        assertEquals("First", stored.values["customer"])
    }

    @Test fun `a form opened again during its job waits and then starts clean`() {
        var vm = open()
        vm.type("customer", "Ali")
        vm.showPreview()
        val gate = hold()
        vm.print(1, app.settings())
        store.clear()
        vm = FillViewModel(app, template.id)
        repeat(5) { waitFor("time to pass") { true } }
        assertNull(vm.template)
        gate.countDown()
        waitFor("the form") { vm.template != null }
        assertEquals("", vm.data.values["customer"])
        assertFalse(vm.previewing)
        assertEquals(1, app.historyEntries().size)
    }

    @Test fun `two receipts never share a number`() {
        val other = app.saved(shopTemplate("Other"))
        val vm = open()
        vm.showPreview()
        val gate = hold()
        vm.print(1, app.settings())
        val second = FillViewModel(app, other.id).also { waitFor("the form") { it.template != null } }
        second.openPreview()
        repeat(5) { waitFor("time to pass") { true } }
        assertNull(second.preview)
        gate.countDown()
        waitFor("the preview") { second.preview != null }
        assertEquals("2", second.preview!!.data.receiptNo)
    }

    @Test fun `a preview restored after the app was closed gets the number of today`() {
        var vm = open()
        vm.showPreview()
        waitFor("autosave") { app.draft(template)?.receiptNo == "1" }
        runBlocking { app.repository.advanceReceiptNo() }
        vm = reopen()
        waitFor("the preview") { vm.preview != null }
        assertEquals("2", vm.preview!!.data.receiptNo)
    }

    @Test fun `the form follows a template that is saved after it opened`() {
        val vm = open()
        vm.type("customer", "Ali")
        app.saved(template.copy(name = "Renamed", fields = template.fields + Field("extra", default = "E")))
        waitFor("the new template") { vm.template!!.name == "Renamed" }
        assertEquals("Ali", vm.data.values["customer"])
        assertEquals("E", vm.data.values["extra"])
    }

    @Test fun `a deleted template is explained`() {
        val vm = FillViewModel(app, "gone")
        waitFor("the error") { vm.loadError != null }
        assertNotNull(vm.loadError!!.resolve(app))
    }

    @Test fun `a printer that stops reading can be given up, and blocks nothing after that`() {
        val other = app.saved(shopTemplate("Other"))
        val vm = open()
        vm.type("customer", "Ali")
        vm.showPreview()
        PrinterSocket.stuckAfterBytes = 1000
        vm.print(1, app.settings())
        waitFor("the first bytes") { PrinterSocket.received.size() > 0 }
        val second = FillViewModel(app, other.id).also { waitFor("the form") { it.template != null } }
        second.openPreview()
        app.printer.cancel()
        waitFor("the end of the job") { !vm.printing }
        assertEquals(PrintState.Failed(PrintError.CANCELLED, partlyPrinted = true), app.printer.state.value)
        assertFalse(vm.sent)
        assertEquals("Ali", app.draft(template)!!.values["customer"])
        waitFor("the other preview") { second.preview != null }
        assertEquals("1", second.preview!!.data.receiptNo)
    }

    @Test fun `a receipt whose first copy is out keeps its number when the second fails`() {
        val vm = open()
        vm.type("customer", "Ali")
        vm.showPreview()
        vm.printed()
        val oneCopy = PrinterSocket.received.size()
        vm.reset()
        vm.type("customer", "Bilal")
        vm.showPreview()
        PrinterSocket.failAfterBytes = PrinterSocket.received.size() + oneCopy + 10
        vm.print(2, app.settings())
        waitFor("the end of the job") { !vm.printing }
        assertEquals(PrintState.Failed(PrintError.CONNECTION_LOST, true, completeCopies = 1), app.printer.state.value)
        assertTrue(vm.sent)
        assertEquals(listOf("2", "1"), app.historyEntries().map { it.receiptNo })
        assertEquals(3, app.nextNumber())
        assertNull(app.draft(template))

        PrinterSocket.failAfterBytes = Int.MAX_VALUE
        vm.print(1, app.settings())
        waitFor("the second try") { app.printer.state.value == PrintState.Sent }
        assertEquals("no second entry", 2, app.historyEntries().size)
        assertEquals("Receipt no. 2", app.printer.label)
    }

    // The template changes while a receipt is half filled

    private fun editFields(change: (Field) -> Field) = app.saved(template.copy(fields = template.fields.map(change)))

    /** Types with [fill], closes the form, changes the fields and opens it again. */
    private fun afterEdit(fill: FillViewModel.() -> Unit, change: (Field) -> Field): FillViewModel {
        val vm = open()
        vm.fill()
        vm.flush()
        waitFor("the draft") { app.draft(template) == vm.data }
        store.clear()
        editFields(change)
        return open()
    }

    @Test fun `an amount stays the same when its field changes between number and money`() {
        val weight = afterEdit({ type("weight", "500"); type("advance", "700") }) {
            when (it.key) {
                "weight" -> it.copy(type = FieldType.MONEY)
                "advance" -> it.copy(type = FieldType.NUMBER)
                else -> it
            }
        }
        assertEquals("50000", weight.data.values["weight"])
        assertEquals("700", weight.data.values["advance"])
    }

    @Test fun `a number that is no whole amount is marked when its field becomes money`() {
        val vm = afterEdit({ type("weight", "2.5") }) { if (it.key == "weight") it.copy(type = FieldType.MONEY) else it }
        vm.openPreview()
        assertEquals("weight", vm.focus)
    }

    @Test fun `extra fields of items follow a new type and a new key`() {
        val vm = afterEdit({
            addItem("Tea", "1", "10")
            editItem(-1)
            type("item.size", "7")
        }) { if (it.key == "item.size") it.copy(key = "item.pack", type = FieldType.MONEY, default = "") else it }
        assertEquals("M", vm.data.items.single().extra["pack"])
        assertEquals("700", vm.data.values["item.pack"])
        assertNull(vm.data.values["item.size"])
    }

    @Test fun `a renamed field keeps what was typed`() {
        val vm = afterEdit({ type("customer", "Ali") }) { if (it.key == "customer") it.copy(key = "buyer") else it }
        assertEquals("Ali", vm.data.values["buyer"])
    }

    @Test fun `a corrected default reaches a form where it was not typed over`() {
        val change = { it: Field -> if (it.key == "shop") it.copy(default = "New shop") else it }
        assertEquals("New shop", afterEdit({ type("customer", "Ali") }, change).data.values["shop"])
    }

    @Test fun `a new required item field with a default does not block items already added`() {
        val vm = open()
        vm.addItem("Tea", "1", "10")
        app.saved(template.copy(fields = template.fields + Field("item.unit", default = "pc", required = true)))
        waitFor("the new template") { vm.template!!.fields.size > template.fields.size }
        assertEquals("pc", vm.data.items.single().extra["unit"])
        vm.showPreview()
        assertTrue(vm.preview!!.result.canPrint)
    }
}
