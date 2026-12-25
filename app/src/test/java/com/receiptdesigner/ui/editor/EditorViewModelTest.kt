package com.receiptdesigner.ui.editor

import android.os.Bundle
import androidx.lifecycle.SavedStateHandle
import com.receiptdesigner.R
import com.receiptdesigner.model.AUTO_SIZE
import com.receiptdesigner.model.Content
import com.receiptdesigner.model.GridRange
import com.receiptdesigner.model.Limits
import com.receiptdesigner.model.Row
import com.receiptdesigner.model.RowType
import com.receiptdesigner.model.Template
import com.receiptdesigner.model.deleteRow
import com.receiptdesigner.model.problems
import com.receiptdesigner.model.insertColumn
import com.receiptdesigner.render.MonoBitmap
import com.receiptdesigner.render.RenderResult
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class EditorViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val scope = TestScope(dispatcher)
    private var clock = 0L
    private val rendered = mutableListOf<Template>()

    @Before fun main() = Dispatchers.setMain(dispatcher)
    @After fun reset() = Dispatchers.resetMain()

    private fun open(repo: FakeRepository, handle: SavedStateHandle = SavedStateHandle()) = EditorViewModel(
        "t", repo, { t, _ -> rendered += t; RenderResult(MonoBitmap(8, 1), emptyList(), emptyList()) }, scope, handle, dispatcher, { clock },
    )

    private fun cell(row: Int, column: Int) = GridRange(row, column, row, column)
    private fun EditorViewModel.type(range: GridRange, text: String) = editCells(range, "text") { it.copy(content = Content.Text(text)) }

    private fun test(start: Template = titled(), block: suspend TestScope.(EditorViewModel, FakeRepository) -> Unit) = scope.runTest {
        val repo = FakeRepository(start)
        val vm = open(repo)
        runCurrent()
        block(vm, repo)
    }

    @Test fun `a burst of typing is one undo step and a pause starts another`() = test { vm, _ ->
        for (text in listOf("ax", "axy", "axyz")) { clock += 200; vm.type(cell(1, 0), text) }
        clock += TYPING_PAUSE_MILLIS + 1
        vm.type(cell(1, 0), "axyz!")
        vm.undo()
        assertEquals("axyz", vm.template!!.text(1, 0))
        vm.undo()
        assertEquals("a", vm.template!!.text(1, 0))
        assertFalse(vm.canUndo)
        vm.redo(); vm.redo()
        assertEquals("axyz!", vm.template!!.text(1, 0))
        assertFalse(vm.canRedo)
    }

    @Test fun `typing in two cells or two properties is two steps`() = test { vm, _ ->
        vm.type(cell(1, 0), "1")
        vm.type(cell(1, 1), "2")
        vm.editCells(cell(1, 1), "size") { it.copy(style = it.style.copy(sizeDots = 30)) }
        vm.undo()
        assertEquals("2", vm.template!!.text(1, 1))
        vm.undo()
        assertEquals("b", vm.template!!.text(1, 1))
        assertEquals("1", vm.template!!.text(1, 0))
    }

    @Test fun `typing after an undo does not join the undone burst`() = test { vm, _ ->
        vm.type(cell(1, 0), "1")
        vm.type(cell(1, 0), "12")
        vm.undo()
        vm.type(cell(1, 0), "x")
        assertFalse(vm.canRedo)
        vm.undo()
        assertEquals("a", vm.template!!.text(1, 0))
    }

    @Test fun `keeps one hundred steps`() = test { vm, _ ->
        repeat(120) { vm.edit { t -> t.copy(name = "n$it") } }
        var steps = 0
        while (vm.canUndo) { vm.undo(); steps++ }
        assertEquals(UNDO_STEPS, steps)
        assertEquals("n19", vm.template!!.name)
    }

    @Test fun `a drag is one step and the neighbour gets its dots back`() = test { vm, _ ->
        vm.dragColumn(0, 240)
        vm.dragColumn(0, 500)
        assertEquals(listOf(248, 8, 128), vm.template!!.columns)
        vm.dragColumn(0, 100)
        assertEquals(listOf(100, 156, 128), vm.template!!.columns)
        vm.endDrag()
        vm.undo()
        assertEquals(listOf(128, 128, 128), vm.template!!.columns)
        assertFalse(vm.canUndo)
    }

    @Test fun `a drag that ends where it began is no step`() = test { vm, _ ->
        vm.dragRow(1, 50)
        vm.dragRow(1, 0)
        vm.endDrag()
        assertFalse(vm.canUndo)
    }

    @Test fun `undo during a drag takes back the drag`() = test { vm, _ ->
        vm.dragColumn(0, 200)
        vm.undo()
        assertEquals(listOf(128, 128, 128), vm.template!!.columns)
        vm.endDrag()
        assertFalse(vm.canUndo)
    }

    @Test fun `autosave waits for a pause and stores the last edit`() = test { vm, repo ->
        vm.type(cell(1, 0), "1")
        advanceTimeBy(AUTOSAVE_MILLIS - 100)
        vm.type(cell(1, 0), "12")
        advanceTimeBy(AUTOSAVE_MILLIS - 100)
        assertEquals(0, repo.saves)
        advanceTimeBy(200)
        runCurrent()
        assertEquals("12", repo.stored.value["t"]!!.text(1, 0))
        assertEquals(1, repo.saves)
        assertTrue(vm.save().await())
        assertEquals("nothing new to write", 1, repo.saves)
    }

    @Test fun `leaving stores an edit that autosave had not reached`() = test { vm, repo ->
        vm.type(cell(1, 0), "last")
        vm.save()
        runCurrent()
        assertEquals("last", repo.stored.value["t"]!!.text(1, 0))
    }

    @Test fun `undo is saved too`() = test { vm, repo ->
        vm.type(cell(1, 0), "1")
        advanceUntilIdle()
        vm.undo()
        advanceUntilIdle()
        assertEquals("a", repo.stored.value["t"]!!.text(1, 0))
    }

    @Test fun `a late save does not bring a deleted template back`() = test { vm, repo ->
        vm.type(cell(1, 0), "1")
        repo.delete("t")
        assertTrue(vm.save().await())
        advanceUntilIdle()
        assertEquals(emptyMap<String, Template>(), repo.stored.value)
    }

    @Test fun `a failed save says so and the next one tries again`() = test { vm, repo ->
        repo.broken = true
        vm.type(cell(1, 0), "1")
        assertFalse(vm.save().await())
        assertEquals(R.string.editor_save_failed, vm.messages.first().id)
        repo.broken = false
        assertTrue(vm.save().await())
        assertEquals("1", repo.stored.value["t"]!!.text(1, 0))
    }

    @Test fun `a missing template is explained`() = scope.runTest {
        val vm = open(FakeRepository())
        runCurrent()
        assertEquals(R.string.editor_missing, vm.loadError!!.id)
        assertNull(vm.template)
    }

    @Test fun `an edit that would make the template invalid is refused with the reason`() = test { vm, _ ->
        val before = vm.template
        assertFalse(vm.type(cell(1, 0), "x".repeat(Limits.MAX_TEXT + 1)))
        assertEquals(before, vm.template)
        assertFalse(vm.canUndo)
        assertEquals(R.string.editor_plain, vm.messages.first().id)
    }

    @Test fun `a range of cells grows over merged cells but a column stays one column`() = test { vm, _ ->
        vm.select(GridRange(0, 1, 1, 1))
        assertEquals(GridRange(0, 0, 1, 2), vm.selection)
        vm.select(cell(1, 1), Lines.COLUMNS)
        assertEquals(GridRange(0, 1, 2, 1), vm.selection)
        vm.editCells(vm.selection!!) { it.copy(style = it.style.copy(bold = true)) }
        val bold = vm.template!!.rows.flatMap { row -> row.cells.filter { it.style.bold }.map { it.content.typed() } }
        assertEquals("the merged title is not part of the column", listOf("b", "e"), bold)
    }

    @Test fun `editing one property of many cells keeps their other differences`() = test { vm, _ ->
        vm.editCells(cell(1, 0)) { it.copy(style = it.style.copy(sizeDots = 40)) }
        val row = GridRange(1, 0, 1, 2)
        assertNull(vm.template!!.cellsIn(row).common { it.style.sizeDots })
        vm.editCells(row) { it.copy(style = it.style.copy(italic = true)) }
        assertEquals(listOf(40, AUTO_SIZE, AUTO_SIZE), vm.template!!.rows[1].cells.map { it.style.sizeDots })
        assertEquals(true, vm.template!!.cellsIn(row).common { it.style.italic })
    }

    @Test fun `a blank slot becomes a cell when edited`() = test(template(Row(), columns = listOf(100, 100))) { vm, _ ->
        vm.type(cell(0, 1), "new")
        assertEquals("new", vm.template!!.text(0, 1))
        assertEquals(1, vm.template!!.rows[0].cells.size)
    }

    @Test fun `the selection stays inside the grid after undo`() = test { vm, _ ->
        vm.insertRow(3)
        assertEquals(GridRange(3, 0, 3, 2), vm.selection)
        vm.undo()
        assertEquals(2, vm.selection!!.top)
    }

    @Test fun `operations that are not possible say why`() = test(
        template(
            Row(cells = listOf(textCell(0, "tall", rowSpan = 2), textCell(1, "x"))), Row(),
            Row(type = RowType.REPEAT, cells = listOf(textCell(0, "{item.name}"))), columns = listOf(8, 8),
        ),
    ) { vm, _ ->
        val before = vm.template
        suspend fun says(id: Int, action: () -> Unit) {
            action()
            assertEquals(id, vm.messages.first().id)
            assertEquals(before, vm.template)
        }
        says(R.string.editor_no_move) { vm.moveRows(GridRange(2, 0, 2, 1), -1) }
        says(R.string.editor_no_insert_column) { vm.insertColumn(1) }
        says(R.string.editor_no_merge_one) { vm.mergeCells(cell(0, 1)) }
        says(R.string.editor_no_merge_repeat) { vm.mergeCells(GridRange(1, 1, 2, 1)) }
        says(R.string.editor_no_split) { vm.splitCells(cell(0, 1)) }
        assertEquals(emptyList<String>(), vm.template!!.problems())
    }

    @Test fun `adding a column says when it makes the text smaller`() = test { vm, _ ->
        vm.insertColumn(3)
        assertEquals(GridRange(0, 3, 2, 3), vm.selection)
        assertEquals(Lines.COLUMNS, vm.lines)
        val message = vm.messages.first()
        assertEquals(R.string.editor_auto_smaller, message.id)
        assertEquals(listOf<Any>(4, vm.template!!.autoSizeDots), message.args.toList())
    }

    @Test fun `moving rows takes the selection along`() = test { vm, _ ->
        vm.select(cell(1, 0), Lines.ROWS)
        vm.moveRows(vm.selection!!, 1)
        assertEquals("a", vm.template!!.text(2, 0))
        assertEquals(GridRange(2, 0, 2, 2), vm.selection)
        assertEquals(Lines.ROWS, vm.lines)
    }

    @Test fun `split undoes merge in one step each`() = test { vm, _ ->
        vm.mergeCells(GridRange(1, 0, 2, 1))
        assertEquals("a", vm.template!!.text(1, 0))
        vm.splitCells(GridRange(1, 0, 2, 1))
        assertEquals(1, vm.template!!.rows[1].cells.first().colSpan)
        vm.undo(); vm.undo()
        assertEquals(titled().rows.map { it.cells }, vm.template!!.rows.map { it.cells })
    }

    @Test fun `only the newest edit is rendered after a burst`() = test { vm, _ ->
        rendered.clear()
        repeat(20) { vm.type(cell(1, 0), "$it") }
        runCurrent()
        assertEquals(setOf("19"), rendered.map { it.text(1, 0) }.toSet())
        assertEquals("19", vm.grid!!.template.text(1, 0))
    }

    @Test fun `a picture arrives in the cells it was chosen for`() = test { vm, _ ->
        val picture = CompletableDeferred<Content.Image>()
        vm.setImage(cell(1, 1)) { picture.await() }
        runCurrent()
        assertTrue(vm.importing)
        vm.select(cell(2, 2))
        picture.complete(Content.Image("AA=="))
        runCurrent()
        assertFalse(vm.importing)
        assertEquals(Content.Image("AA=="), vm.template!!.rows[1].cells[1].content)
        vm.setImage(cell(1, 1)) { throw IOException("This picture could not be read.") }
        val message = async { vm.messages.first() }
        runCurrent()
        assertEquals("This picture could not be read.", message.await().args[0])
    }

    @Test fun `a picture follows its cell and never replaces another`() = test { vm, _ ->
        fun import(meanwhile: () -> Unit) {
            val picture = CompletableDeferred<Content.Image>()
            vm.setImage(cell(2, 0)) { picture.await() }
            runCurrent()
            meanwhile()
            picture.complete(Content.Image("AA=="))
            runCurrent()
        }
        import { vm.insertRow(1) }
        assertEquals("a", vm.template!!.text(2, 0))
        assertEquals(Content.Image("AA=="), vm.template!!.rows[3].cells[0].content)
        vm.undo(); vm.undo()

        for (change in listOf<() -> Unit>(
            { vm.edit { it.deleteRow(2) } }, { vm.edit { it.insertColumn(0) } }, { vm.moveColumns(cell(2, 0), 1) }, { vm.type(cell(2, 0), "typed") },
        )) {
            val message = async { vm.messages.first() }
            var changed: Template? = null
            import { change(); changed = vm.template }
            assertEquals(changed, vm.template)
            assertEquals(R.string.editor_picture_target, message.await().id)
            vm.undo()
            assertEquals("d", vm.template!!.text(2, 0))
        }
    }

    @Test fun `an open drawing and the selection survive the end of the process`() = scope.runTest {
        val repo = FakeRepository(titled())
        val handle = SavedStateHandle()
        val vm = open(repo, handle)
        runCurrent()
        vm.select(cell(1, 1))
        vm.openPixels(cell(1, 1))
        vm.pixels!!.run { beginStroke(); line(0, 0, 3, 0, true); endStroke() }

        @Suppress("RestrictedApi")
        val state: Bundle = handle.savedStateProvider().saveState()
        @Suppress("RestrictedApi")
        val restored = SavedStateHandle.createHandle(state, null)
        val again = open(repo, restored)
        // Android may save once more before the template is loaded.
        @Suppress("RestrictedApi")
        restored.savedStateProvider().saveState()
        runCurrent()
        assertEquals(cell(1, 1), again.selection)
        assertTrue(again.pixels!!.changed)
        again.closePixels(save = true)
        val art = again.template!!.rows[1].cells[1].content as Content.PixelArt
        assertEquals(128, art.width)
        assertEquals("f", again.template!!.text(2, 2))
        assertTrue(PixelCanvas(art)[3, 0])
        assertFalse(PixelCanvas(art)[4, 0])
        again.undo()
        assertEquals("b", again.template!!.text(1, 1))
    }

    @Test fun `cancelling a drawing changes nothing`() = test { vm, _ ->
        vm.openPixels(cell(1, 1))
        assertNotNull(vm.pixels)
        vm.pixels!!.clear()
        vm.closePixels(save = false)
        assertEquals(titled().rows.map { it.cells }, vm.template!!.rows.map { it.cells })
        assertFalse(vm.canUndo)
    }
}
