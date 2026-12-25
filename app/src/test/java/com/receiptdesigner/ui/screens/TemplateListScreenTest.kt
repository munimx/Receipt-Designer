package com.receiptdesigner.ui.screens

import android.net.Uri
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import com.receiptdesigner.App
import com.receiptdesigner.MainActivity
import com.receiptdesigner.model.problems
import com.receiptdesigner.printer.NoScanAdapter
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
// In a wider window a dialog with a text field, even the plainest, never lets Robolectric become idle.
@Config(
    application = App::class,
    shadows = [NoScanAdapter::class, PrinterSocket::class],
    qualifiers = "w320dp-h800dp-xhdpi",
)
class TemplateListScreenTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    private val app get() = theApp()

    @Before fun pair() = app.pairPrinter(paperWidth = 576)

    private fun names() = runBlocking { app.repository.templates.first() }.map { it.name }

    /** The newest template is on top. */
    private fun menu(entry: String) {
        rule.onAllNodesWithContentDescription("More actions").onFirst().performClick()
        rule.tap(entry)
    }

    @Test fun `a new template takes the printer's width and is valid`() {
        rule.tap("New template")
        rule.shows("Paper width")
        rule.onNodeWithText("Create").assertIsNotEnabled()
        rule.field("Template name").performTextInput(" Bakery ")
        rule.tap("Other width")
        rule.field("Width in dots").performTextReplacement("100")
        rule.onNodeWithText("Create").assertIsNotEnabled()
        rule.tap("80 mm (576 dots)")
        rule.activityRule.scenario.recreate()
        rule.shows("Create")
        rule.onNodeWithText("Create").assertIsEnabled().performClick()
        rule.waitUntil(10_000) { "Bakery" in names() }
        val made = runBlocking { app.repository.template(app.repository.templates.first().first { it.name == "Bakery" }.id)!! }
        assertEquals(576, made.paperWidth)
        assertEquals(emptyList<String>(), made.problems())
    }

    @Test fun `rename, duplicate and delete`() {
        val template = app.saved(shopTemplate("Mine"))
        rule.shows("Mine")
        menu("Rename")
        rule.field("Template name").performTextReplacement("Ours")
        rule.tap("Rename")
        rule.shows("Ours")
        menu("Duplicate")
        rule.shows("Duplicate template")
        rule.field("Template name").assertTextContains("Ours 2")
        rule.field("Template name").performTextReplacement(" ours ")
        rule.onAllNodesWithText("Duplicate").onLast().performClick()
        rule.shows("Made \"ours 2\".")
        runBlocking { app.repository.delete(app.repository.templates.first().first { it.name == "ours 2" }.id) }
        rule.gone("ours 2")
        menu("Delete")
        rule.shows("Delete \"Ours\"?")
        rule.tap("Cancel")
        assertTrue("Ours" in names())
        menu("Delete")
        rule.shows("Delete \"Ours\"?")
        rule.tap("Delete")
        rule.shows("Deleted \"Ours\".")
        assertNull(runBlocking { app.repository.template(template.id) })
    }

    @Test fun `with no templates there is still a way on`() {
        rule.shows("Shop sale")
        runBlocking { app.repository.templates.first().forEach { app.repository.delete(it.id) } }
        rule.shows("No templates yet")
        rule.onNodeWithText("Import a template").assertIsEnabled()
        rule.tap("New template")
        rule.shows("Paper width")
    }

    @Test fun `export and import report how it went`() {
        val vm = TemplateListViewModel(app)
        val template = app.saved(shopTemplate("Mine"))
        val file = File(app.cacheDir, "t.json")
        fun result() = vm.message!!.resolve(app).also { vm.message = null }

        vm.export(template.id, Uri.fromFile(file))
        waitFor("export") { vm.message != null }
        assertEquals("Template exported.", result())
        vm.import(Uri.fromFile(file))
        waitFor("import") { vm.message != null }
        assertEquals("Imported \"Mine 2\".", result())
        assertTrue(names().containsAll(listOf("Mine", "Mine 2")))
        file.writeText("hello")
        vm.import(Uri.fromFile(file))
        waitFor("import") { vm.message != null }
        assertEquals("Import failed. This is not a valid receipt template file.", result())
        vm.export("gone", Uri.fromFile(file))
        waitFor("export") { vm.message != null }
        assertEquals("Export failed. This template no longer exists.", result())
    }
}
