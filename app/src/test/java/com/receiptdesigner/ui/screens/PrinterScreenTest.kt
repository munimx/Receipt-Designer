package com.receiptdesigner.ui.screens

import android.Manifest.permission.BLUETOOTH_CONNECT
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.Lifecycle
import com.receiptdesigner.App
import com.receiptdesigner.MainActivity
import com.receiptdesigner.printer.NoScanAdapter
import com.receiptdesigner.printer.PrintState
import com.receiptdesigner.storage.PrinterSettings
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = App::class,
    shadows = [NoScanAdapter::class, PrinterSocket::class],
    qualifiers = "w400dp-h800dp-xhdpi",
)
class PrinterScreenTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    private val app get() = theApp()
    private val adapter get() = shadowOf(app.getSystemService(BluetoothManager::class.java).adapter)

    @Before fun pair() {
        app.pairPrinter()
        runBlocking { app.repository.savePrinterSettings(PrinterSettings()) }
    }

    private fun open() { rule.shows("Templates"); rule.tapIcon("Printer") }

    private fun answer(granted: Boolean, askAgain: Boolean) {
        rule.waitForIdle()
        shadowOf(app.packageManager).setShouldShowRequestPermissionRationale(BLUETOOTH_CONNECT, askAgain)
        rule.activityRule.scenario.onActivity { activity ->
            val request = shadowOf(activity).lastRequestedPermission!!
            assertEquals(listOf(BLUETOOTH_CONNECT), request.requestedPermissions.toList())
            if (granted) shadowOf(app).grantPermissions(BLUETOOTH_CONNECT)
            // Android clears this when its prompt closes; without it the next request is refused.
            ReflectionHelpers.setField(Activity::class.java, activity, "mHasCurrentPermissionsRequest", false)
            activity.onRequestPermissionsResult(
                request.requestCode, request.requestedPermissions,
                intArrayOf(if (granted) PackageManager.PERMISSION_GRANTED else PackageManager.PERMISSION_DENIED),
            )
        }
    }

    private fun started(): Intent? = shadowOf(rule.activity).nextStartedActivity

    @Test fun `explains the permission, takes no for an answer and offers another way`() {
        shadowOf(app).denyPermissions(BLUETOOTH_CONNECT)
        open()
        rule.shows("the app needs permission to connect to Bluetooth devices")
        rule.tap("Allow Bluetooth")
        answer(granted = false, askAgain = true)
        rule.shows("Without this permission")
        rule.onNodeWithText("Open app settings").assertDoesNotExist()
        rule.tap("Try again")
        answer(granted = false, askAgain = false)
        rule.shows("tap Permissions and allow Nearby devices")
        while (started() != null) { // the permission prompts
        }
        rule.tap("Open app settings")
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, started()!!.action)

        // Allowed over there; coming back is enough.
        rule.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        shadowOf(app).grantPermissions(BLUETOOTH_CONNECT)
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        rule.shows("MTP-II")
    }

    @Test fun `allowing shows the printers`() {
        shadowOf(app).denyPermissions(BLUETOOTH_CONNECT)
        open()
        rule.tap("Allow Bluetooth")
        answer(granted = true, askAgain = false)
        rule.shows("MTP-II")
    }

    @Test fun `printing without the permission leads here`() {
        app.pairPrinter()
        shadowOf(app).denyPermissions(BLUETOOTH_CONNECT)
        app.saved(shopTemplate())
        rule.tap("Test shop")
        rule.tap("Preview")
        rule.shows("Copies")
        rule.tap("Print")
        rule.shows("The app may not use Bluetooth")
        rule.tap("Printer settings")
        rule.shows("Allow Bluetooth")
    }

    @Test fun `Bluetooth off, then on without leaving the screen`() {
        adapter.setEnabled(false)
        open()
        rule.shows("Bluetooth is off.")
        rule.onNodeWithText("Turn on Bluetooth").performClick()
        assertEquals(BluetoothAdapter.ACTION_REQUEST_ENABLE, started()!!.action)
        adapter.setEnabled(true)
        app.sendBroadcast(Intent(BluetoothAdapter.ACTION_STATE_CHANGED))
        rule.shows("MTP-II")
    }

    @Test fun `a chosen printer and its settings are remembered`() {
        open()
        rule.shows("Choose a printer first.")
        rule.onNodeWithText("Print test page").performScrollTo().assertIsNotEnabled()
        rule.onNodeWithText("MTP-II").performScrollTo().assertIsNotSelected().performClick().assertIsSelected()
        rule.onNodeWithText("Other width").performScrollTo().performClick()
        rule.field("Width in dots").performScrollTo().performTextReplacement("512")
        rule.field("Width in dots").performTextReplacement("513")
        rule.field("Blank paper above").performScrollTo().performTextReplacement("20")
        rule.waitUntil("the gap", 10_000) { app.settings().tearGapMm == 20 }
        // Typed one after the other, as on a phone: 9 must not stay behind.
        for (typed in listOf("9", "96")) rule.field("Blank paper above").performTextReplacement(typed)
        rule.shows("From 0 to 50 mm")
        rule.onNodeWithText("Cut the paper", substring = true).performScrollTo().performClick()
        val expected = PrinterSettings(PRINTER, "MTP-II", paperWidth = 512, tearGapMm = 15, autoCut = true)
        rule.waitUntil("the settings", 10_000) { app.settings() == expected }
        rule.shows("The last number of the ruler is 512.")
        rule.onNodeWithText("Print test page").performScrollTo().assertIsEnabled().performClick()
        rule.shows("Sent to printer")
        assertTrue(PrinterSocket.received.size() > 512 / 8 * 480)
        assertTrue("a test print is not a receipt", app.historyEntries().isEmpty())
        assertEquals(1, app.nextNumber())
    }

    private fun feedButton() = rule.shows("Hold to feed paper").let { rule.onNodeWithTag(FEED_BUTTON).performScrollTo() }

    /** ESC J 8, which moves the paper 1 mm. Nothing else may move it. */
    private fun steps(): Int {
        val bytes = PrinterSocket.received.toByteArray()
        var steps = 0
        var i = 0
        while (i < bytes.size) i += when (bytes[i].toInt() to bytes[i + 1].toInt()) {
            0x1B to 0x40 -> 2
            0x1D to 0x72 -> 3
            0x1B to 0x4A -> 3.also { assertEquals(8, bytes[i + 2].toInt()); steps++ }
            else -> throw AssertionError("byte $i of ${bytes.toList()}")
        }
        return steps
    }

    @Test fun `the printer is connected before the button is pressed, and let go with the screen`() {
        app.pairPrinter()
        PrinterSocket.answers = true
        var connects = 0
        PrinterSocket.beforeConnect = { connects++ }
        open()
        val button = feedButton()
        rule.waitUntil("a connection", 10_000) { PrinterSocket.received.size() >= 7 } // asked, and reset again
        repeat(2) {
            val before = steps()
            button.performTouchInput { down(center) }
            rule.waitUntil("some paper", 10_000) { steps() >= before + 3 }
            button.performTouchInput { up() }
            rule.shows("Hold to feed paper")
        }
        assertEquals(1, connects)
        rule.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        rule.waitUntil("a new connection", 10_000) { connects == 2 }
    }

    @Test fun `paper moves only while the button is held, even if the finger drifts`() {
        app.pairPrinter()
        open()
        val button = feedButton()
        assertEquals(0, steps())
        button.performTouchInput { down(center) }
        rule.waitUntil("some paper", 10_000) { steps() >= 2 }
        rule.shows("let go to stop")
        rule.onNodeWithText("Print test page").assertIsNotEnabled()
        repeat(10) { button.performTouchInput { moveBy(Offset(0f, 30f)) } }
        val drifted = steps()
        rule.waitUntil("more paper", 10_000) { steps() >= drifted + 2 }
        button.performTouchInput { up() }
        rule.shows("Hold to feed paper")
        val stopped = steps()
        Thread.sleep(400)
        assertEquals(stopped, steps())
        rule.onNodeWithText("Print test page").assertIsEnabled()
    }

    @Test fun `closing the screen under the finger stops the paper`() {
        app.pairPrinter()
        open()
        feedButton().performTouchInput { down(center) }
        rule.waitUntil("some paper", 10_000) { steps() >= 1 }
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.shows("Templates")
        rule.waitUntil("the end", 10_000) { app.printer.state.value == PrintState.Idle }
    }

    @Test fun `a printer that does not answer is reported when feeding`() {
        app.pairPrinter()
        PrinterSocket.connectError = IOException("off")
        open()
        feedButton().performTouchInput { down(center) }
        rule.shows("Paper feed: The printer does not answer")
        rule.onNodeWithTag(FEED_BUTTON).performTouchInput { up() }
        assertEquals(0, steps())
    }

    @Test fun `a printer that is no longer paired is pointed out`() {
        app.pairPrinter()
        adapter.setBondedDevices(emptySet())
        open()
        rule.shows("MTP-II is chosen but no longer paired")
        rule.shows("it is usually 0000 or 1234")
        rule.onNodeWithText("Open Bluetooth settings").performScrollTo().performClick()
        assertEquals(Settings.ACTION_BLUETOOTH_SETTINGS, started()!!.action)
    }
}
