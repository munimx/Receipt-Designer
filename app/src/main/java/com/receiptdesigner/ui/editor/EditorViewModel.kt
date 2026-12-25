package com.receiptdesigner.ui.editor

import android.os.Bundle
import android.os.SystemClock
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.receiptdesigner.R
import com.receiptdesigner.model.Cell
import com.receiptdesigner.model.Content
import com.receiptdesigner.model.GridRange
import com.receiptdesigner.model.InvalidTemplateException
import com.receiptdesigner.model.ReceiptData
import com.receiptdesigner.model.Template
import com.receiptdesigner.model.cellAt
import com.receiptdesigner.model.expand
import com.receiptdesigner.model.problems
import com.receiptdesigner.model.resizeColumn
import com.receiptdesigner.model.setRowHeight
import com.receiptdesigner.render.RenderResult
import com.receiptdesigner.render.sampleData
import com.receiptdesigner.storage.Repository
import java.io.IOException
import kotlin.math.min
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

const val UNDO_STEPS = 100
const val AUTOSAVE_MILLIS = 500L

/** A pause in typing longer than this starts a new undo step. */
const val TYPING_PAUSE_MILLIS = 1_000L

/** Dots per tile: one bitmap for a long receipt could exceed what Android can draw. */
const val TILE_ROWS = 1024

/** Whole rows or columns, chosen in a header. They stay exact, while a range of cells grows over merged cells. */
enum class Lines { ROWS, COLUMNS }

class Message(@param:StringRes val id: Int, vararg val args: Any)

/** A finished render of [template] with one item, as shown by the grid. */
class GridImage(val template: Template, val result: RenderResult) {
    val tiles: List<ImageBitmap> = (0 until result.bitmap.height step TILE_ROWS).map {
        result.bitmap.toBitmap(it, min(TILE_ROWS, result.bitmap.height - it)).asImageBitmap()
    }
}

class EditorViewModel(
    private val id: String,
    private val repository: Repository,
    private val render: (Template, ReceiptData) -> RenderResult,
    /** Outlives this screen, so that the last edit is always written. */
    private val saveScope: CoroutineScope,
    private val handle: SavedStateHandle,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val now: () -> Long = SystemClock::uptimeMillis,
) : ViewModel() {
    /** Null until loaded. Compose state, so a text field sees its own edit in the same frame. */
    var template by mutableStateOf<Template?>(null)
        private set
    private val current = MutableStateFlow<Template?>(null)

    var loadError by mutableStateOf<Message?>(null)
        private set

    var selection by mutableStateOf(handle.get<IntArray>("selection")?.toRange())
        private set

    /** Set when [selection] was made in a header. */
    var lines by mutableStateOf(handle.get<String>("lines")?.let(Lines::valueOf))
        private set

    var grid by mutableStateOf<GridImage?>(null)
        private set
    var preview by mutableStateOf<RenderResult?>(null)
        private set

    private val chosenCase = MutableStateFlow(PreviewCase.valueOf(handle["case"] ?: PreviewCase.SAMPLE.name))
    var previewCase by mutableStateOf(chosenCase.value)
        private set

    /** Open while a cell is being drawn. */
    var pixels by mutableStateOf<PixelCanvas?>(null)
        private set
    private var pixelRange: GridRange? = null

    var importing by mutableStateOf(false)
        private set

    private val undoSteps = ArrayDeque<Template>()
    private val redoSteps = ArrayDeque<Template>()
    var canUndo by mutableStateOf(false)
        private set
    var canRedo by mutableStateOf(false)
        private set
    private var lastKey: Any? = null
    private var lastEditAt = 0L

    /** The template before the drag in progress. */
    private var dragStart: Template? = null

    private var saved: Template? = null
    private val saving = Mutex()
    private var autosave: Job? = null

    private val messageChannel = Channel<Message>(Channel.BUFFERED)
    val messages = messageChannel.receiveAsFlow()

    init {
        // A drawing that was open when Android ended the app. Read before the provider below can replace it.
        handle.get<Bundle>("pixels")?.let { bundle ->
            pixelRange = bundle.getIntArray("range")?.toRange()
            pixels = PixelCanvas.restore(bundle)
        }
        viewModelScope.launch { load() }
        viewModelScope.launch(dispatcher) {
            // A StateFlow keeps only the newest value, so edits made during a render skip straight to the last.
            current.filterNotNull().collect { t ->
                // The margin is no part of the grid.
                val inside = t.copy(paperWidth = t.contentWidth, margin = 0)
                showing { grid = GridImage(t, render(inside, sampleData(t).let { it.copy(items = it.items.take(1)) })) }
            }
        }
        viewModelScope.launch(dispatcher) {
            combine(current.filterNotNull(), chosenCase, ::Pair).conflate().collect { (t, case) ->
                showing { preview = render(t, case.data(t)) }
            }
        }
        handle.setSavedStateProvider("pixels") {
            val range = pixelRange
            Bundle().apply {
                pixels?.save(this)
                if (range != null) putIntArray("range", range.toArray())
            }
        }
    }

    private suspend fun load() {
        val loaded = try {
            repository.template(id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: InvalidTemplateException) {
            loadError = Message(R.string.editor_plain, e.message.orEmpty())
            return
        } catch (e: Exception) { // whatever the database throws
            loadError = Message(R.string.editor_load_failed)
            return
        }
        if (loaded == null) {
            loadError = Message(R.string.editor_missing)
            return
        }
        saved = loaded
        show(loaded)
    }

    private fun showing(draw: () -> Unit) = try {
        draw()
    } catch (_: OutOfMemoryError) {
        say(R.string.editor_too_big)
    }

    fun say(@StringRes id: Int, vararg args: Any) { messageChannel.trySend(Message(id, *args)) }

    private fun show(next: Template) {
        template = next
        current.value = next
        selection?.let { select(it, lines) }
    }

    // Selection

    fun select(range: GridRange?, lines: Lines? = null) {
        val t = template ?: return
        val inside = range?.let(t::clip)
        val next = when (lines) {
            null -> inside?.let(t::expand)
            Lines.ROWS -> inside?.copy(left = 0, right = t.columns.lastIndex)
            Lines.COLUMNS -> inside?.copy(top = 0, bottom = t.rows.lastIndex)
        }
        if (next == selection && lines == this.lines) return
        selection = next
        this.lines = lines
        handle["selection"] = next?.toArray()
        handle["lines"] = lines?.name
        lastKey = null
    }

    // Edits and history

    /**
     * Applies one change. Null from [change] means it is not possible: nothing happens and this is false.
     * Edits with the same [key] in quick succession share an undo step.
     */
    fun edit(key: Any? = null, change: (Template) -> Template?): Boolean {
        endDrag()
        val old = template ?: return false
        val next = change(old) ?: return false
        if (next == old) return true
        next.problems().firstOrNull()?.let {
            say(R.string.editor_plain, it)
            return false
        }
        val time = now()
        if (key == null || key != lastKey || time - lastEditAt > TYPING_PAUSE_MILLIS) remember(old)
        lastKey = key
        lastEditAt = time
        show(next)
        saveSoon()
        return true
    }

    /** [property] names what is edited, so that a burst of typing in it is one undo step. */
    fun editCells(range: GridRange, property: String? = null, change: (Cell) -> Cell): Boolean =
        edit(property?.let { it to range }) { t -> if (t.clip(range) == range) t.changeCells(range, change) else null }

    private fun remember(old: Template) {
        undoSteps.addLast(old)
        if (undoSteps.size > UNDO_STEPS) undoSteps.removeFirst()
        redoSteps.clear()
        updateButtons()
    }

    fun undo() = step(undoSteps, redoSteps)
    fun redo() = step(redoSteps, undoSteps)

    private fun step(from: ArrayDeque<Template>, to: ArrayDeque<Template>) {
        endDrag()
        val old = template ?: return
        val next = from.removeLastOrNull() ?: return
        to.addLast(old)
        lastKey = null
        show(next)
        updateButtons()
        saveSoon()
    }

    private fun updateButtons() {
        canUndo = undoSteps.isNotEmpty()
        canRedo = redoSteps.isNotEmpty()
    }

    /** One step of dragging the right edge of a column; [endDrag] makes the whole drag one undo step. */
    fun dragColumn(index: Int, width: Int) = drag { it.resizeColumn(index, width) }

    fun dragRow(index: Int, height: Int) = drag { it.setRowHeight(index, height) }

    private fun drag(change: (Template) -> Template?) {
        // Always from the start, so a neighbour squeezed on the way gets its dots back.
        val start = dragStart ?: template?.also { dragStart = it } ?: return
        val next = change(start) ?: return
        if (next == template) return
        show(next)
        saveSoon()
    }

    fun endDrag() {
        val start = dragStart ?: return
        dragStart = null
        lastKey = null
        if (start != template) remember(start)
    }

    // Saving

    private fun saveSoon() {
        autosave?.cancel()
        autosave = viewModelScope.launch {
            delay(AUTOSAVE_MILLIS)
            save()
        }
    }

    /** Writes the latest edit even if this screen closes meanwhile. True once everything is stored. */
    fun save(): Deferred<Boolean> = saveScope.async {
        saving.withLock {
            val latest = template
            if (latest == null || latest === saved) return@withLock true
            try {
                // A deleted template must stay deleted.
                if (repository.templates.first().any { it.id == id }) repository.save(latest)
                saved = latest
                true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) { // whatever the database throws, such as a full disk
                say(R.string.editor_save_failed)
                false
            }
        }
    }

    override fun onCleared() { save() }

    // Preview

    fun choose(case: PreviewCase) {
        previewCase = case
        chosenCase.value = case
        handle["case"] = case.name
    }

    // Pictures and drawings

    fun setImage(range: GridRange, load: suspend () -> Content.Image) {
        viewModelScope.launch {
            importing = true
            try {
                val before = current.filterNotNull().first() // the picker may return to a restarted app
                val image = load()
                val target = template!!.find(range, before)
                if (target == null) say(R.string.editor_picture_target) else editCells(target) { it.copy(content = image) }
            } catch (e: IOException) {
                say(R.string.editor_plain, e.message.orEmpty())
            } finally {
                importing = false
            }
        }
    }

    fun openPixels(range: GridRange) {
        val t = template ?: return
        val art = t.cellsIn(range).common { it.content } as? Content.PixelArt
        pixelRange = range
        pixels = if (art != null) PixelCanvas(art) else {
            val room = contentRoom(range)
            PixelCanvas(room.first, room.second)
        }
    }

    /** Dots inside the padding and borders of the first cell in the range; a height to draw in if it has none yet. */
    fun contentRoom(range: GridRange): Pair<Int, Int> {
        val t = template ?: return 8 to 8
        val (row, cell) = (range.top..range.bottom).firstNotNullOfOrNull { r ->
            t.rows[r].cells.firstOrNull { range.holds(r, it) }?.let { r to it }
        } ?: (range.top to Cell(range.left))
        val style = cell.style
        val width = t.columns.subList(cell.column, cell.column + cell.colSpan).sum() -
            style.run { padding.left + padding.right + borders.left + borders.right }
        val rect = grid?.takeIf { it.template === t }?.result?.cells?.firstOrNull { it.row == row && it.column == cell.column }
        val height = (rect?.let { it.bottom - it.top } ?: t.rows[row].minHeight) -
            style.run { padding.top + padding.bottom + borders.top + borders.bottom }
        return width.coerceIn(PIXEL_SIDE) to (if (height < 8) 64 else height.coerceIn(PIXEL_SIDE))
    }

    /** The cell the drawing belongs to. */
    fun pixelRoom() = pixelRange?.let(::contentRoom)

    fun closePixels(save: Boolean) {
        val canvas = pixels ?: return
        val range = pixelRange
        if (save && range != null) editCells(range) { it.copy(content = canvas.toContent()) }
        pixels = null
        pixelRange = null
    }
}

private fun GridRange.toArray() = intArrayOf(top, left, bottom, right)
private fun IntArray.toRange() = GridRange(this[0], this[1], this[2], this[3])

private fun GridRange.holds(row: Int, cell: Cell) =
    contains(row, cell.column) && contains(row + cell.rowSpan - 1, cell.column + cell.colSpan - 1)

private fun Template.hasBlank(range: GridRange) =
    (range.top..range.bottom).any { r -> (range.left..range.right).any { cellAt(r, it) == null } }

/** Every cell that lies completely in the range, plus one default cell if any slot is blank. */
fun Template.cellsIn(range: GridRange): List<Cell> {
    val cells = (range.top..range.bottom).flatMap { r -> rows[r].cells.filter { range.holds(r, it) } }
    return if (hasBlank(range)) cells + Cell(range.left) else cells
}

/**
 * Where the cells that [range] named in [before] are now, or null if they are gone or hold something else.
 * shortcut: columns have no ids, so a moved column is noticed only by its content; give them ids if that matters.
 */
private fun Template.find(range: GridRange, before: Template): GridRange? {
    if (before.clip(range) != range || columns.size != before.columns.size) return null
    val ids = before.rows.slice(range.top..range.bottom).map { it.id }
    val top = rows.indexOfFirst { it.id == ids.first() }
    if (top < 0 || rows.drop(top).take(ids.size).map { it.id } != ids) return null
    val now = range.copy(top = top, bottom = top + ids.lastIndex)
    fun Template.contents(range: GridRange) = cellsIn(range).map { it.content }.toSet()
    return now.takeIf { contents(now) == before.contents(range) }
}

/** Changes what [cellsIn] lists; blank slots become cells. A merged cell that reaches out of the range is left alone. */
fun Template.changeCells(range: GridRange, change: (Cell) -> Cell): Template = copy(rows = rows.mapIndexed { r, row ->
    if (r !in range.top..range.bottom) return@mapIndexed row
    val blanks = (range.left..range.right).filter { cellAt(r, it) == null }.map { Cell(it) }
    row.copy(cells = (row.cells + blanks).sortedBy { it.column }.map { cell ->
        if (range.holds(r, cell)) change(cell).copy(column = cell.column, colSpan = cell.colSpan, rowSpan = cell.rowSpan) else cell
    })
})

/** The value all cells share, or null when they differ. */
fun <T : Any> List<Cell>.common(get: (Cell) -> T): T? = map(get).distinct().singleOrNull()
