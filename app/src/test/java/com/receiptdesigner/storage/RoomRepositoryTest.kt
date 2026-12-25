package com.receiptdesigner.storage

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.receiptdesigner.model.Cell
import com.receiptdesigner.model.Content
import com.receiptdesigner.model.Item
import com.receiptdesigner.model.ReceiptData
import com.receiptdesigner.model.Row
import com.receiptdesigner.model.Template
import com.receiptdesigner.model.problems
import com.receiptdesigner.model.templateFromJson
import com.receiptdesigner.model.toJson
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RoomRepositoryTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private var db = AppDatabase.open(context)
    private var repo = RoomRepository(db)
    private val data = ReceiptData(
        mapOf("shop" to "کریانہ"), listOf(Item("Tea \uD83C\uDF75", 2, 500, mapOf("size" to "L"))), "2026-12-23", "10:30", "7",
    )

    @After fun close() = db.close()

    private fun reopen() {
        db.close()
        db = AppDatabase.open(context)
        repo = RoomRepository(db)
    }

    private fun template(name: String, text: String = "x") = Template(
        name = name, paperWidth = 384, columns = listOf(384), rows = listOf(Row(cells = listOf(Cell(0, content = Content.Text(text))))),
    )

    @Test fun `everything survives a restart`() = runBlocking {
        val t = template("A")
        val printer = PrinterSettings("00:11", "Printer", 576, 40, true)
        repo.save(t)
        repo.saveDraft(t.id, data)
        repo.addHistory(t, data, 99)
        repo.savePrinterSettings(printer)
        repo.advanceReceiptNo()
        reopen()
        assertEquals(t, repo.template(t.id))
        assertEquals(data, repo.draft(t.id))
        assertEquals(printer, repo.printerSettings.first())
        assertEquals(2L, repo.nextReceiptNo.first())
        val entry = repo.history.first().single()
        assertEquals(HistoryEntry(entry.id, "A", "7", 99), entry)
        assertEquals(t to data, repo.historyReceipt(entry.id))
    }

    @Test fun `as much paper is left below a receipt as above, and version 1 settings carry over`() = runBlocking {
        assertEquals(240, PrinterSettings(tearGapMm = 15).endFeed)
        assertEquals("the cutter reaches the first 15 mm itself", 120, PrinterSettings(tearGapMm = 15, autoCut = true).endFeed)
        // Old dots and cutter to new mm.
        for ((old, mm) in listOf((96 to 0) to 15, (0 to 0) to 0, (160 to 0) to 10, (1000 to 0) to 50, (96 to 1) to 12, (1000 to 1) to 50)) {
            repo.savePrinterSettings(PrinterSettings("00:11", "Printer"))
            db.close()
            SQLiteDatabase.openDatabase(context.getDatabasePath("receipts.db").path, null, SQLiteDatabase.OPEN_READWRITE).use {
                it.execSQL("UPDATE settings SET printer_endFeed = ${old.first}, printer_autoCut = ${old.second}")
                it.version = 1 // the tables are the same
            }
            reopen()
            assertEquals(PrinterSettings("00:11", "Printer", 384, mm, old.second == 1), repo.printerSettings.first())
        }
    }

    @Test fun `defaults before anything is stored`() = runBlocking {
        assertEquals(PrinterSettings(), repo.printerSettings.first())
        assertEquals(1L, repo.nextReceiptNo.first())
        assertNull(repo.template("none"))
        assertNull(repo.draft("none"))
        assertNull(repo.historyReceipt(1))
    }

    @Test fun `a template larger than a cursor window is stored whole`() = runBlocking {
        val image = Content.Image("A".repeat(1_900_000))
        val t = template("Big").let { it.copy(rows = List(3) { Row(cells = listOf(Cell(0, content = image))) }) }
        repo.save(t)
        repo.addHistory(t, data, 1)
        assertEquals(t, repo.template(t.id))
        assertEquals(t, repo.historyReceipt(repo.history.first().single().id)!!.first)
    }

    @Test fun `a document that exactly fills its chunks is read back`() = runBlocking {
        val t = template("A")
        repo.save(t)
        val empty = ReceiptData(receiptNo = "")
        val overhead = """{"receiptNo":""}""".length
        val exact = empty.copy(receiptNo = "9".repeat(CHUNK_BYTES - overhead))
        repo.saveDraft(t.id, exact)
        assertEquals(exact, repo.draft(t.id))
    }

    @Test fun `half an emoji does not damage the stored template`() = runBlocking {
        val t = template("A", "cut \uD83C")
        repo.save(t)
        assertEquals(template("A", "cut ?").rows[0].cells, repo.template(t.id)!!.rows[0].cells)
    }

    @Test fun `a name that is taken gets the next number`() = runBlocking {
        val first = template("Invoice")
        assertEquals("Invoice", repo.save(first))
        assertEquals("Invoice 2", repo.save(template("Invoice")))
        assertEquals("invoice 3", repo.duplicate(first.id, "invoice 2"))
        val other = template("Other")
        repo.save(other)
        repo.rename(other.id, "Invoice")
        assertEquals("Invoice 4", repo.template(other.id)!!.name)
        assertEquals("the name inside the template and in the list agree", "Invoice 4", repo.templates.first().single { it.id == other.id }.name)

        assertEquals("saving again changes no name", "Invoice", repo.save(first.copy(rows = emptyList())))
        assertEquals("INVOICE", repo.save(first.copy(name = "INVOICE")))
    }

    @Test fun `two templates that already share a name keep it`() = runBlocking {
        val twins = List(2) { template("Twin") }
        for (t in twins) db.dao().putTemplate(TemplateRow(t.id, t.name, 1, t.toJson().encodeToByteArray()))
        for (t in twins) assertEquals("Twin", repo.save(t))
    }

    @Test fun `numbers go up, stay short and leave years alone`() {
        assertEquals("Shop", freeName("Shop", listOf("Shops")))
        assertEquals("Shop 4", freeName("Shop 2", listOf("Shop", "shop 2", "Shop 3")))
        assertEquals("Rates 2026 2", freeName("Rates 2026", listOf("Rates 2026")))
        assertEquals("7 2", freeName("7", listOf("7")))
        assertEquals("Room 100", freeName("Room 99", listOf("Room 99")))
        val long = "x".repeat(MAX_NAME)
        assertEquals("x".repeat(MAX_NAME - 2) + " 2", freeName(long, listOf(long)))
    }

    @Test fun `rename and duplicate`() = runBlocking {
        val t = template("Old")
        repo.save(t)
        repo.rename(t.id, "New")
        assertEquals("Copy", repo.duplicate(t.id, "Copy"))
        val copyId = repo.templates.first().single { it.id != t.id }.id
        assertEquals(t.copy(name = "New"), repo.template(t.id))
        assertEquals(t.copy(id = copyId, name = "Copy"), repo.template(copyId))
        assertEquals(setOf("New", "Copy"), repo.templates.first().map { it.name }.toSet())
        assertThrows(NoSuchElementException::class.java) { runBlocking { repo.duplicate("none", "x") } }
        repo.rename("none", "x")
        assertEquals(2, repo.templates.first().size)
    }

    @Test fun `draft lifecycle`() = runBlocking {
        val t = template("A")
        repo.save(t)
        repo.saveDraft(t.id, ReceiptData())
        repo.saveDraft(t.id, data)
        repo.save(t.copy(name = "B"))
        assertEquals("saving the template keeps the draft", data, repo.draft(t.id))
        repo.clearDraft(t.id)
        assertNull(repo.draft(t.id))
    }

    @Test fun `delete removes the draft but not history`() = runBlocking {
        val t = template("A")
        repo.save(t)
        repo.saveDraft(t.id, data)
        repo.addHistory(t, data, 1)
        repo.delete(t.id)
        assertNull(repo.template(t.id))
        assertNull(repo.draft(t.id))
        repo.saveDraft(t.id, data) // a late autosave
        assertNull(repo.draft(t.id))
        assertEquals(t to data, repo.historyReceipt(repo.history.first().single().id))
    }

    @Test fun `history keeps the newest 50 even when the clock goes back`() = runBlocking {
        val t = template("A")
        for (n in 1..53) repo.addHistory(t, data.copy(receiptNo = "$n"), sentAt = 1000L - n)
        assertEquals((53 downTo 4).map { "$it" }, repo.history.first().map { it.receiptNo })
        val rows = withContext(Dispatchers.IO) {
            db.query("SELECT count(*) FROM history", null).use { it.moveToFirst(); it.getInt(0) }
        }
        assertEquals(50, rows)
    }

    @Test fun `concurrent advances are all counted`() = runBlocking {
        List(20) { async(Dispatchers.Default) { repo.advanceReceiptNo() } }.awaitAll()
        repo.savePrinterSettings(PrinterSettings(name = "P"))
        assertEquals(21L, repo.nextReceiptNo.first())
    }

    @Test fun `starters are added once even when seeded concurrently`() = runBlocking {
        List(10) { async(Dispatchers.Default) { repo.seedStarters() } }.awaitAll()
        val seeded = repo.templates.first()
        assertEquals(setOf("Medical store", "Invoice", "Shop sale", "Restaurant bill", "Simple token"), seeded.map { it.name }.toSet())
        assertEquals(5, seeded.size)
        seeded.forEach { repo.delete(it.id) }
        reopen()
        repo.seedStarters()
        assertTrue(repo.templates.first().isEmpty())
    }

    private fun starters(version: String) =
        Json.parseToJsonElement(File("src/test/resources/starters-$version.json").readText()).jsonArray.map { templateFromJson(it.toString()) }

    private fun Template.isNew() = starterTemplates().any { new -> new.rows.map { it.cells } == rows.map { it.cells } }

    @Test fun `an update refreshes only starters that nobody edited`() = runBlocking {
        val (shop, restaurant, token) = starters("1.1")
        val edited = restaurant.copy(rows = restaurant.rows.drop(1))
        val typed = ReceiptData(values = mapOf("shop" to "Madina Store"))
        for (t in listOf(shop, edited, token.copy(name = "Queue"))) repo.save(t)
        repo.saveDraft(shop.id, typed)
        db.dao().putSettings(SettingsRow(nextReceiptNo = 7, startersSeeded = 1))
        repeat(2) { repo.seedStarters() }

        assertEquals(listOf("Invoice", "Medical store", "Queue", "Restaurant bill", "Shop sale"), repo.templates.first().map { it.name }.sorted())
        assertTrue(repo.template(shop.id)!!.isNew())
        assertTrue(repo.template(token.id)!!.isNew())
        assertEquals(edited, repo.template(edited.id))
        assertEquals(typed, repo.draft(shop.id))
        assertEquals(7L, repo.nextReceiptNo.first())
    }

    @Test fun `the medical store of 1_2 becomes a general invoice`() = runBlocking {
        val old = starters("1.2")
        val medical = old.single { it.name == "Medical store" }
        val mine = medical.copy(id = "mine", name = "My shop", fields = medical.fields.map { it.copy(default = "My own") })
        val renamed = medical.copy(id = "renamed", name = "City Pharmacy")
        for (t in old + mine + renamed) repo.save(t)
        repo.saveDraft(medical.id, ReceiptData(values = mapOf("store" to "City", "license" to "77"), items = listOf(Item("Tea", 1, 100))))
        db.dao().putSettings(SettingsRow(startersSeeded = 2))
        repo.seedStarters()

        assertEquals(listOf("City Pharmacy", "Invoice", "Medical store", "My shop", "Restaurant bill", "Shop sale", "Simple token"), repo.templates.first().map { it.name }.sorted())
        assertEquals("Invoice", repo.template(medical.id)!!.name)
        for (t in old) assertTrue(t.name, repo.template(t.id)!!.isNew())
        assertEquals(mine, repo.template("mine"))
        assertEquals(renamed, repo.template("renamed"))
        val draft = repo.draft(medical.id)!!
        assertEquals("City", draft.values["store"])
        assertNull("the license must not turn up in another field", draft.values.filterKeys { it != "license" }.values.find { it == "77" })
        assertEquals("Tea", draft.items.single().name)
    }

    @Test fun `an update from 1_3 only adds the medical store, once`() = runBlocking {
        // Imported on purpose after the starters were renewed, so it is not one of them.
        val imported = starters("1.2").single { it.name == "Medical store" }
        val mine = invoice().copy(id = "mine", name = "Mine")
        for (t in listOf(imported, mine)) repo.save(t)
        db.dao().putSettings(SettingsRow(startersSeeded = 3))
        repeat(2) { repo.seedStarters() }

        val now = repo.templates.first()
        assertEquals(listOf("Medical store", "Medical store 2", "Mine"), now.map { it.name }.sorted())
        assertEquals(imported, repo.template(imported.id))
        assertEquals(mine, repo.template("mine"))
        assertTrue(repo.template(now.single { it.id != imported.id && it.id != "mine" }.id)!!.isNew())
    }

    @Test fun `each old starter turns into its own successor`() {
        for (version in listOf("1.1", "1.2")) for (t in starters(version)) {
            val new = newStarterFor(t)!!
            assertEquals(if (t.name == "Medical store") "Invoice" else t.name, new.name)
            if (t.name != "Medical store") assertEquals(t.fields, new.fields)
            assertEquals(t.id, new.id)
            assertNull(newStarterFor(new))
        }
    }

    @Test fun `starters are valid and use only known placeholders`() {
        val builtIn = setOf("subtotal", "date", "time", "receiptNo", "items.count", "item.name", "item.qty", "item.price", "item.total")
        for (t in starterTemplates()) {
            assertEquals(t.name, emptyList<String>(), t.problems())
            assertEquals(384, t.paperWidth)
            assertEquals(32, t.margin)
            val used = t.rows.flatMap { it.cells }.mapNotNull { (it.content as? Content.Text)?.text }
                .flatMap { text -> Regex("\\{([^}]*)\\}").findAll(text).map { it.groupValues[1] } }.toSet()
            assertEquals(t.name, emptySet<String>(), used - builtIn - t.fields.map { it.key }.toSet())
            assertEquals(t.name, emptySet<String>(), t.fields.map { it.key }.toSet() - used)
        }
    }
}
