package com.receiptdesigner.ui.screens

import android.view.View
import android.view.ViewGroup
import androidx.core.view.children
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.geometry.Offset
import com.receiptdesigner.App
import com.receiptdesigner.MainActivity
import com.receiptdesigner.model.Cell
import com.receiptdesigner.model.Content
import com.receiptdesigner.model.Row
import com.receiptdesigner.model.Template
import com.receiptdesigner.printer.FakeTransport
import com.receiptdesigner.printer.NoScanAdapter
import com.receiptdesigner.printer.PrintError
import com.receiptdesigner.printer.testPattern
import java.util.concurrent.CountDownLatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(
    application = App::class,
    shadows = [NoScanAdapter::class, PrinterSocket::class],
    qualifiers = "w400dp-h800dp-xhdpi",
)
class FillScreenTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    private val app get() = theApp()

    @Before fun pair() = app.pairPrinter()

    private fun open(template: Template = shopTemplate()) {
        app.saved(template)
        rule.tap(template.name)
        rule.shows("Preview")
    }

    private fun openPreview(template: Template = shopTemplate()) {
        open(template)
        rule.tap("Preview")
        rule.shows("Copies")
    }

    private fun printButton() = rule.onNodeWithText("Print")

    @Test fun `items are typed with the keyboard alone`() {
        open()
        rule.onNodeWithText("Add item").performScrollTo().performClick()
        for (name in listOf("Tea", "Sugar")) {
            rule.field("Item name").performTextInput(name)
            rule.field("Item name").performImeAction()
            // The 1 is selected, so typing replaces it.
            rule.field("Quantity").performTextInput("2")
            rule.field("Quantity").performImeAction()
            rule.field("Price").performTextInput("150")
            rule.field("Price").performImeAction()
            rule.field("Size").assertTextContains("M")
            rule.field("Size").performImeAction()
            rule.shows("Items so far")
            rule.onNodeWithText("Fill this in.", useUnmergedTree = true).assertDoesNotExist()
        }
        rule.shows("Items so far: 2. Subtotal: Rs 600")
        rule.tap("Save")
        rule.shows("Fill this in.")
    }

    @Test fun `required and paisa errors appear beside the field, only when due`() {
        open()
        rule.field("Shop").performTextReplacement("")
        rule.onNodeWithText("Fill this in.", useUnmergedTree = true).assertDoesNotExist()
        rule.field("Shop").performImeAction()
        rule.shows("Fill this in.")
        rule.field("Advance").performTextInput("12.5")
        rule.shows("Whole rupees only")
        rule.field("Advance").performTextReplacement("1,250")
        rule.gone("Whole rupees only")
        rule.field("Advance").assertTextContains("1250")
    }

    @Test fun `start again asks first`() {
        open()
        rule.field("Customer").performTextInput("Ali")
        rule.tapIcon("Start again")
        rule.shows("Everything typed")
        rule.tap("Cancel")
        rule.field("Customer").assertTextContains("Ali")
        rule.tapIcon("Start again")
        rule.shows("Everything typed")
        rule.tap("Start again")
        rule.gone("Ali")
    }

    @Test fun `prints, survives rotation and offers a new receipt`() {
        openPreview()
        rule.onNodeWithContentDescription("Receipt preview, 384", substring = true).assertExists()
        rule.shows("Printer: MTP-II")
        rule.tapIcon("One copy more")
        val gate = CountDownLatch(1)
        PrinterSocket.beforeConnect = { gate.await() }
        printButton().performClick()
        rule.shows("Sending copy 1 of 2")
        printButton().assertIsNotEnabled()
        rule.shows("Keep this app open")
        fun View.lit(): Boolean = keepScreenOn || this is ViewGroup && children.any { it.lit() }
        assertTrue("the screen stays on", rule.runOnIdle { rule.activity.window.decorView.lit() })
        rule.activityRule.scenario.recreate()
        rule.shows("Receipt no. 1: Sending copy 1 of 2")
        rule.shows("Copies")
        printButton().assertIsNotEnabled()
        gate.countDown()
        rule.shows("New receipt")
        rule.shows("Sent to printer")
        rule.shows("Check that the paper came out complete.")
        rule.onNodeWithText("Print again").assertIsEnabled()
        rule.activityRule.scenario.recreate()
        rule.shows("Copies")
        rule.field("Copies").assertTextContains("2")
        rule.tap("New receipt")
        rule.shows("Preview")
        rule.gone("Sent to printer")
        assertEquals(1, app.historyEntries().size)
        assertEquals(2, app.nextNumber())
    }

    @Test fun `every way to fail is explained, and only a tap tries again`() {
        openPreview()
        val texts = mapOf(
            PrintError.BLUETOOTH_OFF to "Bluetooth is off",
            PrintError.NO_PERMISSION to "The app may not use Bluetooth",
            PrintError.NO_PRINTER to "The printer is not paired with this phone",
            PrintError.UNREACHABLE to "The printer does not answer",
            PrintError.CONNECTION_LOST to "The connection to the printer was lost",
            PrintError.CANCELLED to "Printing was stopped",
        )
        for (error in PrintError.entries) {
            val transport = FakeTransport(connectError = error)
            app.printer.print(testPattern(384), 1, 0, false) { transport }
            rule.shows(texts.getValue(error))
            rule.onNodeWithText("Part of it may", substring = true).assertDoesNotExist()
            printButton().assertIsEnabled()
            rule.tap("Close")
            rule.gone(texts.getValue(error))
            // The connection that waited for the feed button had to go first, and that may take a second try.
            assertTrue(transport.connects in 1..if (error == PrintError.UNREACHABLE) 2 else 1)
        }
        app.printer.print(testPattern(384), 1, 0, false) { FakeTransport(failAfterSends = 2) }
        rule.shows("Part of it may already be on paper. Printing again starts from the top.")
        rule.tap("Printer settings")
        rule.shows("Paired devices")
    }

    @Test fun `print is refused with a reason`() {
        openPreview(shopTemplate().copy(paperWidth = 576, columns = listOf(576)))
        rule.shows("This template is 576 dots wide, but the printer's paper is only 384.")
        printButton().assertIsNotEnabled()
        app.pairPrinter(paperWidth = 640)
        rule.shows("This template is 576 dots wide and the paper is 640. It prints at the left edge.")
        printButton().assertIsEnabled()
        for (wrong in listOf("0", "")) {
            rule.field("Copies").performTextReplacement(wrong)
            rule.shows("Copies must be from 1 to 99.")
            printButton().assertIsNotEnabled()
        }
        rule.field("Copies").performTextReplacement("99")
        rule.onNodeWithContentDescription("One copy more").assertIsNotEnabled()
        printButton().assertIsEnabled()
    }

    @Test fun `an empty receipt cannot print`() {
        openPreview(Template(name = "Empty", paperWidth = 384, columns = listOf(384), rows = emptyList()))
        rule.shows("There is nothing to print.")
        printButton().assertIsNotEnabled()
    }

    @Test fun `two fingers zoom and one finger moves the receipt`() {
        val state = ViewerState()
        state.measure(androidx.compose.ui.geometry.Size(384f, 5000f), androidx.compose.ui.geometry.Size(800f, 1000f), 2f)
        assertEquals("cannot be pulled below its top", Offset.Zero, state.pan(Offset(0f, 50f)))
        assertEquals(Offset(0f, -300f), state.pan(Offset(0f, -300f)))
        val before = (Offset(100f, 200f).y - state.top) / state.scale
        state.zoomBy(2f, Offset(400f, 200f))
        assertEquals("the dot under the fingers stays there", before, (200f - state.top) / state.scale, 0.01f)
        state.zoomBy(0.001f)
        assertEquals(1f, state.zoom, 0f)
        state.pan(Offset(0f, -1e6f))
        assertEquals("its end stops at the bottom", 1000f, state.top + 5000 * state.scale, 0.1f)

        openPreview()
        rule.onNodeWithContentDescription("Zoom out").assertIsNotEnabled()
        rule.onNodeWithContentDescription("Receipt preview", substring = true).performTouchInput {
            pinch(center - Offset(20f, 0f), center - Offset(150f, 0f), center + Offset(20f, 0f), center + Offset(150f, 0f))
        }
        rule.onNodeWithContentDescription("Zoom out").assertIsEnabled()
    }

    /** What was printed, without the commands that check a waiting connection before and after. */
    private fun printed(): List<Byte> {
        var bytes = PrinterSocket.received.toByteArray().toList()
        val idle = listOf(listOf<Byte>(0x1B, 0x40), listOf<Byte>(0x1D, 0x72, 1))
        while (true) bytes = bytes.drop((idle.find { bytes.take(it.size) == it } ?: break).size)
        while (true) bytes = bytes.dropLast((idle.find { bytes.takeLast(it.size) == it } ?: break).size)
        return bytes
    }

    @Test fun `a receipt sent again from history changes nothing`() {
        openPreview()
        printButton().performClick()
        rule.shows("New receipt")
        val first = printed()
        PrinterSocket.received.reset()
        rule.tapIcon("Back")
        rule.tapIcon("Back")
        rule.shows("Tap a template")
        rule.tapIcon("History")
        rule.tap("Test shop")
        rule.shows("Print no. 1 again")
        rule.tap("Print again")
        rule.shows("Sent to printer")
        assertTrue("the same bytes", first.size > 1_000 && first == printed())
        assertEquals(1, app.historyEntries().size)
        assertEquals(2, app.nextNumber())
    }

    @Test fun `a stuck printer can be stopped, and a test page is not taken for the receipt`() {
        openPreview()
        PrinterSocket.stuckAfterBytes = 100
        printButton().performClick()
        rule.tap("Stop printing")
        rule.shows("Printing was stopped")
        assertEquals(1, app.nextNumber())

        app.pairPrinter()
        app.print(testPattern(384), 1, app.settings())
        rule.shows("Test page: Sent to printer")
        rule.onNodeWithText("New receipt").assertDoesNotExist()
    }

    @Test fun `a problem names the cell as the editor does`() {
        val broken = shopTemplate().run { copy(rows = rows + Row(cells = listOf(Cell(0, content = Content.Text("{nothing}"))))) }
        openPreview(broken)
        rule.shows("A5: There is no field called")
    }
}
