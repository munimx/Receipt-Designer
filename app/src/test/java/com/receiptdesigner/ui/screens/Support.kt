package com.receiptdesigner.ui.screens

import android.Manifest
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.os.Looper
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.rules.ActivityScenarioRule
import com.receiptdesigner.App
import com.receiptdesigner.MainActivity
import com.receiptdesigner.model.Cell
import com.receiptdesigner.model.Content
import com.receiptdesigner.model.Field
import com.receiptdesigner.model.FieldType
import com.receiptdesigner.model.Row
import com.receiptdesigner.model.RowType
import com.receiptdesigner.model.Template
import com.receiptdesigner.storage.PrinterSettings
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowBluetoothSocket

/** The printer at the other end of the radio. Robolectric's own socket blocks after 1 KB that nobody reads. */
@Implements(BluetoothSocket::class)
class PrinterSocket : ShadowBluetoothSocket() {
    /** Not shared: the job of the test before may close its socket late. */
    private val closed = CountDownLatch(1)

    @Implementation
    override fun connect() {
        beforeConnect()
        connectError?.let { throw it }
    }

    @Implementation
    override fun getOutputStream(): OutputStream = object : OutputStream() {
        override fun write(b: Int) = write(byteArrayOf(b.toByte()))
        override fun write(b: ByteArray, off: Int, len: Int) {
            if (received.size() + len > stuckAfterBytes) {
                closed.await()
                throw IOException("Broken pipe")
            }
            if (received.size() + len > failAfterBytes) throw IOException("switched off")
            received.write(b, off, len)
        }
    }

    /** Answers GS r 1 if [answers]. */
    @Implementation
    override fun getInputStream(): InputStream = object : InputStream() {
        override fun available() = if (answers) asked() - answered else 0
        override fun read(): Int = 0.also { answered++ }
    }
    private var answered = asked()

    private fun asked() = received.toByteArray().let { all ->
        (0..all.size - ASK.size).count { all.copyOfRange(it, it + ASK.size).contentEquals(ASK) }
    }

    @Implementation
    override fun close() = closed.countDown()

    companion object {
        /** Out of paper: takes no more, and says nothing until the socket is closed. */
        var stuckAfterBytes = Int.MAX_VALUE
        var connectError: Exception? = null
        var beforeConnect: () -> Unit = {}
        var failAfterBytes = Int.MAX_VALUE
        val received = ByteArrayOutputStream()
        var answers = false
        private val ASK = byteArrayOf(0x1D, 0x72, 1)

        fun reset() {
            connectError = null
            beforeConnect = {}
            failAfterBytes = Int.MAX_VALUE
            received.reset()
            answers = false
            stuckAfterBytes = Int.MAX_VALUE
        }
    }
}

const val PRINTER = "00:11:22:33:44:55"

fun theApp(): App = ApplicationProvider.getApplicationContext()

private fun textRow(text: String, type: RowType = RowType.STATIC) =
    Row(type = type, cells = listOf(Cell(0, content = Content.Text(text))))

/** One field of every kind, an extra item field and everything the app fills in itself. */
fun shopTemplate(name: String = "Test shop") = Template(
    name = name,
    paperWidth = 384,
    columns = listOf(384),
    fields = listOf(
        Field("shop", "Shop", default = "My shop", required = true),
        Field("customer", "Customer"),
        Field("weight", "Weight", FieldType.NUMBER),
        Field("advance", "Advance", FieldType.MONEY),
        Field("due", "Due date", FieldType.DATE),
        Field("item.size", "Size", default = "M"),
    ),
    rows = listOf(
        textRow("{shop} {receiptNo} {date} {time}"),
        textRow("{customer} {weight} {advance} {due}"),
        textRow("{item.name} {item.size} {item.total}", RowType.REPEAT),
        textRow("{subtotal}"),
    ),
)

fun App.saved(template: Template): Template = template.also { runBlocking { repository.save(it) } }

/** A paired printer that takes everything it is sent, unless [PrinterSocket] says otherwise. */
fun App.pairPrinter(paperWidth: Int = 384) {
    PrinterSocket.reset()
    shadowOf(this).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
    val adapter = getSystemService(BluetoothManager::class.java).adapter
    shadowOf(adapter).setEnabled(true)
    val device = adapter.getRemoteDevice(PRINTER)
    shadowOf(device).setName("MTP-II")
    shadowOf(device).setType(BluetoothDevice.DEVICE_TYPE_CLASSIC)
    shadowOf(adapter).setBondedDevices(setOf(device))
    runBlocking { repository.savePrinterSettings(PrinterSettings(PRINTER, "MTP-II", paperWidth)) }
}

fun App.settings() = runBlocking { repository.printerSettings.first() }
fun App.draft(template: Template) = runBlocking { repository.draft(template.id) }
fun App.nextNumber() = runBlocking { repository.nextReceiptNo.first() }
fun App.historyEntries() = runBlocking { repository.history.first() }

/** Runs the main thread and background work until [condition] holds. */
fun waitFor(what: String, condition: () -> Boolean) {
    val end = System.currentTimeMillis() + 15_000
    while (!condition()) {
        check(System.currentTimeMillis() < end) { "Timed out waiting for: $what" }
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(50))
        Thread.sleep(5)
    }
}

typealias AppRule = AndroidComposeTestRule<ActivityScenarioRule<MainActivity>, MainActivity>

/** Waits until [text] is part of something on screen. Background work is real here, so it takes a moment. */
fun AppRule.shows(text: String) = waitUntil("\"$text\" on screen", 15_000) {
    onAllNodes(hasText(text, substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
}

fun AppRule.gone(text: String) = waitUntil("\"$text\" gone", 15_000) {
    onAllNodes(hasText(text, substring = true), useUnmergedTree = true).fetchSemanticsNodes().isEmpty()
}

fun AppRule.field(label: String) = onNode(hasSetTextAction() and hasText(label, substring = true))
fun AppRule.tap(text: String) { shows(text); onNodeWithText(text).performClick() }
fun AppRule.tapIcon(description: String) = onNodeWithContentDescription(description).performClick()
