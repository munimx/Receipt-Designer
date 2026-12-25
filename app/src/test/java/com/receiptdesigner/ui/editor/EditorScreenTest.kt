package com.receiptdesigner.ui.editor

import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.lifecycle.SavedStateHandle
import com.receiptdesigner.model.Field
import com.receiptdesigner.model.FieldType
import com.receiptdesigner.model.Row
import com.receiptdesigner.model.RowType
import com.receiptdesigner.model.Template
import com.receiptdesigner.render.Renderer
import com.receiptdesigner.render.sampleData
import com.receiptdesigner.ui.AppTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The real screen and renderer on a repository in memory. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-420dpi")
class EditorScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private var left = 0
    private var filled: Template? = null

    private val start = titled().let {
        it.copy(rows = it.rows + Row(type = RowType.REPEAT, cells = listOf(textCell(0, "{item.name}"))), fields = listOf(Field("shop", "Shop"), Field("due", "Due", FieldType.DATE, "2026-12-23")))
    }

    @Before fun show() {
        val renderer = Renderer(compose.activity.assets)
        // Robolectric aborts the whole test run when its native code is first used by two threads at once.
        renderer.render(start, sampleData(start))
        val vm = EditorViewModel("t", repository, renderer::render, scope, SavedStateHandle())
        compose.setContent { AppTheme { EditorScreen(vm, { left++ }, { filled = stored() }) } }
        waitFor("B2: b")
    }

    private val repository = FakeRepository(start)
    private val scope = CoroutineScope(Dispatchers.Default)
    private fun stored() = repository.stored.value.getValue("t")
    private fun waitFor(description: String) = compose.waitUntil(20_000) {
        runCatching { compose.onNodeWithContentDescription(description).assertExists() }.isSuccess
    }
    private fun tap(text: String) = compose.onNodeWithText(text).performClick()
    private fun tapCell(description: String) = compose.onNodeWithContentDescription(description).performTouchInput { click() }

    @Test fun `typing is kept when the selection changes and stored before leaving`() {
        tapCell("B2: b")
        compose.onNode(hasSetTextAction()).performTextInput("etter")
        tapCell("C2: c")
        waitFor("B2: better")
        compose.onNode(hasSetTextAction()).performTextReplacement("last letters")
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitUntil(10_000) { left == 1 }
        assertEquals("better", stored().text(1, 1))
        assertEquals("last letters", stored().text(1, 2))
    }

    @Test fun `the system back button stores the last letters`() {
        tapCell("B2: b")
        compose.onNode(hasSetTextAction()).performTextReplacement("typed")
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitUntil(10_000) { left == 1 }
        assertEquals("typed", stored().text(1, 1))
    }

    @Test fun `fill and print sees the last edit`() {
        tapCell("B2: b")
        compose.onNode(hasSetTextAction()).performTextReplacement("printed")
        compose.onNodeWithText("Fill and print", substring = true).performClick()
        compose.waitUntil(10_000) { filled != null }
        assertEquals("printed", filled!!.text(1, 1))
    }

    @Test fun `undo puts the old text back into the field`() {
        compose.onNodeWithContentDescription("Undo").assertIsNotEnabled()
        tapCell("B2: b")
        compose.onNode(hasSetTextAction()).performTextReplacement("other")
        compose.onNodeWithContentDescription("Undo").performClick()
        compose.onNode(hasSetTextAction() and hasText("b")).assertExists()
    }

    @Test fun `dragging a column edge moves dots between the neighbours`() {
        val header = compose.onNodeWithContentDescription("Column A, 128 dots wide")
        header.performTouchInput {
            down(Offset(right - 2f, centerY))
            repeat(10) { moveBy(Offset(-10f, 0f)) }
            up()
        }
        compose.waitUntil(10_000) { runCatching { compose.onNodeWithContentDescription("Column A, 128 dots wide").assertDoesNotExist() }.isSuccess }
        compose.onNodeWithContentDescription("Undo").performClick()
        waitFor("Column A, 128 dots wide")
        compose.onNodeWithContentDescription("Undo").assertIsNotEnabled()
    }

    @Test fun `a column is added with one tap and removed by undo`() {
        compose.onNodeWithText("Add column", substring = true).performClick()
        waitFor("Column D, 96 dots wide")
        compose.onNodeWithContentDescription("Undo").performClick()
        waitFor("Column A, 128 dots wide")
        compose.onNodeWithContentDescription("Undo").assertIsNotEnabled()
    }

    @Test fun `a size that is taken back leaves the text automatic`() {
        tapCell("B2: b")
        tap("Style")
        val size = compose.onNode(hasSetTextAction() and hasText("Text size in dots"))
        size.performScrollTo().performTextReplacement("50")
        compose.onNodeWithText("Automatic size").assertIsNotSelected()
        size.performTextReplacement("500")
        compose.onNodeWithText("Automatic size").assertIsSelected()
    }

    @Test fun `holding and dragging selects a range`() {
        compose.onNodeWithContentDescription("A2: a").performTouchInput {
            down(center)
            advanceEventTime(700)
            moveBy(Offset(1f, 0f))
            moveBy(Offset(width.toFloat(), height.toFloat()))
            up()
        }
        compose.onNodeWithText("A2:B3").assertIsDisplayed()
    }

    @Test fun `a number outside the limits is explained and not applied`() {
        compose.onNodeWithContentDescription("Column B, 128 dots wide").performTouchInput { click() }
        tap("Layout")
        val field = compose.onNode(hasSetTextAction() and hasText("Width in dots"))
        field.performClick()
        field.performTextReplacement("50")
        waitFor("Column B, 50 dots wide")
        field.performTextReplacement("500")
        compose.onNodeWithText("8 to 248").assertExists()
        waitFor("Column B, 128 dots wide")
    }

    @Test fun `keys faster than the screen leave no half typed number behind`() {
        compose.onNodeWithContentDescription("Column B, 128 dots wide").performTouchInput { click() }
        tap("Layout")
        val field = compose.onNode(hasSetTextAction() and hasText("Width in dots"))
        field.performClick()
        val type = field.fetchSemanticsNode().config[SemanticsActions.SetText].action!!
        compose.runOnIdle { listOf("5", "50", "500").forEach { type(AnnotatedString(it)) } }
        compose.waitForIdle()
        compose.onNodeWithText("8 to 248").assertExists()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitUntil(10_000) { left == 1 }
        assertEquals(listOf(128, 128, 128), stored().columns)
    }

    @Test fun `renaming a field changes the cells that show it`() {
        tapCell("B2: b")
        tap("Insert field")
        tap("Shop")
        waitFor("B2: b{shop}")
        compose.onNodeWithContentDescription("Fields and paper").performClick()
        tap("Fields")
        tap("Shop")
        compose.onNode(hasSetTextAction() and hasText("Key")).performTextReplacement("date")
        tap("Save")
        compose.onNodeWithText("The app already uses this key. Choose another.").assertIsDisplayed()
        compose.onNode(hasSetTextAction() and hasText("Key")).performTextReplacement("store")
        tap("Save")
        compose.onNodeWithContentDescription("Back").performClick()
        waitFor("B2: b{store}")
    }

    @Test fun `tapping a warning shows its cell`() {
        tapCell("B2: b")
        compose.onNode(hasSetTextAction()).performTextReplacement("{nothing}")
        tap("Preview")
        val warning = compose.onNodeWithText("B2: There is no field called \"nothing\".")
        compose.waitUntil(10_000) { runCatching { warning.assertExists() }.isSuccess }
        compose.onNodeWithText("1 problem").assertIsDisplayed()
        warning.performClick()
        waitFor("B2: {nothing}")
        compose.onNodeWithText("B2").assertIsDisplayed()
    }

    @Test fun `a drawing goes into the cell`() {
        tapCell("B2: b")
        tap("Drawing")
        compose.onNodeWithContentDescription("Drawing area", substring = true).performTouchInput {
            down(center); moveBy(Offset(100f, 0f)); up()
        }
        tap("Save")
        waitFor("B2: Drawing")
        compose.onNodeWithText("Edit drawing").assertExists()
    }

    @Test fun `the middle of a row number scrolls and selects, its edge resizes`() {
        val undo = compose.onNodeWithContentDescription("Undo")
        val row = compose.onNodeWithContentDescription("Row 2")
        row.performTouchInput { down(center); repeat(10) { moveBy(Offset(0f, 12f)) }; up() }
        undo.assertIsNotEnabled()
        row.performTouchInput { down(center); advanceEventTime(900); moveBy(Offset(0f, 1f)); moveBy(Offset(0f, height.toFloat())); up() }
        compose.onNodeWithText("2:3").assertIsDisplayed()
        undo.assertIsNotEnabled()
        row.performTouchInput { down(Offset(centerX, bottom - 2f)); repeat(10) { moveBy(Offset(0f, 12f)) }; up() }
        undo.performClick()
        undo.assertIsNotEnabled()
    }

    private fun excluded() = (compose.onNodeWithContentDescription("Back").fetchSemanticsNode().root as ViewRootForTest).view.systemGestureExclusionRects

    @Test fun `a selection handle at the edge of the screen is kept from the back gesture`() {
        assertEquals(0, excluded().size)
        compose.onNodeWithContentDescription("Row 2").performTouchInput { click() }
        compose.waitForIdle()
        val corner = compose.onNodeWithContentDescription("C2: c").fetchSemanticsNode().boundsInRoot.bottomRight
        assertTrue("${excluded()} around $corner", excluded().any { it.contains(corner.x.toInt() - 40, corner.y.toInt() + 40) && it.contains(corner.x.toInt() - 40, corner.y.toInt() - 40) })
    }

    @Test fun `a stroke the system takes over leaves no dot`() {
        tapCell("B2: b")
        tap("Drawing")
        val area = compose.onNodeWithContentDescription("Drawing area", substring = true)
        area.performTouchInput { down(center); moveBy(Offset(100f, 0f)); cancel() }
        compose.onNodeWithContentDescription("Undo").assertIsNotEnabled()
        val middle = area.fetchSemanticsNode().boundsInRoot.center.y.toInt()
        assertTrue("${excluded()}", excluded().any { it.contains(1, middle) && it.contains(1070, middle) })
        compose.onNodeWithContentDescription("Back").performClick()
        waitFor("B2: b")
    }

    @Test @Config(qualifiers = "w891dp-h411dp-land-420dpi") fun `every day can be reached in landscape`() {
        compose.onNodeWithContentDescription("Fields and paper").performClick()
        tap("Fields")
        tap("Due")
        compose.onNodeWithText("23-12-2026").performScrollTo().performClick()
        val first = compose.onNodeWithText("December 1,", substring = true)
        first.performScrollTo().assertIsDisplayed().performClick()
        first.assertIsSelected()
    }

    @Test @Config(fontScale = 2f) fun `the name of the selection is not cut at a large font size`() {
        compose.onNodeWithContentDescription("A2: a").performTouchInput {
            down(center); advanceEventTime(700); moveBy(Offset(1f, 0f)); moveBy(Offset(width.toFloat(), 0f)); up()
        }
        val text = compose.onNodeWithText("A2:B2")
        val layouts = mutableListOf<TextLayoutResult>()
        text.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(layouts)
        assertFalse(layouts.single().hasVisualOverflow)
    }
}
