package com.receiptdesigner.ui.editor

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.splineBasedDecay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import com.receiptdesigner.R
import com.receiptdesigner.model.Content
import com.receiptdesigner.model.GridRange
import com.receiptdesigner.model.RowType
import com.receiptdesigner.model.Template
import com.receiptdesigner.model.cellAt
import com.receiptdesigner.model.rangeOf
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private val HEADER = 48.dp
private val MIN_ROW = 32.dp
/** How far from an edge or corner a finger may land and still take hold of it. */
private val REACH = 24.dp
private val MAX_DOT = 12.dp

private enum class Zone(val lines: Lines?) { COLUMNS(Lines.COLUMNS), ROWS(Lines.ROWS), BODY(null) }

/** What the finger that is down is doing. */
private enum class Drag { UNDECIDED, PAN, SELECT, COLUMN_EDGE, ROW_EDGE }

/** The template to scale: what prints, with headers, grid lines and the selection drawn over it. */
@Composable
fun GridView(vm: EditorViewModel, viewport: Viewport, modifier: Modifier = Modifier) = BoxWithConstraints(modifier) {
    val image = vm.grid ?: return@BoxWithConstraints
    val density = LocalDensity.current
    val header = with(density) { HEADER.toPx() }
    val reach = with(density) { REACH.toPx() }
    val window = Size(constraints.maxWidth - header, constraints.maxHeight - header)
    val maxScale = with(density) { MAX_DOT.toPx() }
    val fit = min(maxScale, window.width / image.template.contentWidth)
    val minRow = with(density) { ceil(MIN_ROW.toPx() / fit).toInt() }
    val geometry = remember(image, minRow) { GridGeometry(image.template, image.result.cells, minRow) }
    viewport.layout(window, Size(geometry.width.toFloat(), geometry.height.toFloat()), maxScale)

    var dragLabel by remember { mutableStateOf<Pair<Drag, Int>?>(null) }
    var fingerDown by remember { mutableStateOf(false) }
    LaunchedEffect(vm.selection, viewport.window) {
        val range = vm.selection?.let(geometry::clip)
        if (range != null && !fingerDown) viewport.reveal(geometry.rectOf(range))
    }

    val latest by rememberUpdatedState(geometry)
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val decay = remember(density) { splineBasedDecay<Offset>(density) }
    val gestures = Modifier.pointerInput(vm, viewport) {
        var fling: Job? = null
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            fling?.cancel()
            val start = down.position
            val origin = Offset(header, header)
            fun dots(position: Offset) = viewport.toDots(position - origin)
            val zone = when {
                start.y < header -> Zone.COLUMNS
                start.x < header -> Zone.ROWS
                else -> Zone.BODY
            }
            val at = dots(start)
            val near = reach / viewport.scale
            // The middle half of a header is never an edge, so that a small one can still be scrolled and held.
            val columnEdge = if (zone == Zone.COLUMNS && start.x >= header) {
                latest.columnEdgeAt(at.x, min(near, latest.columnAt(at.x)?.let { latest.template.columns[it] / 4f } ?: near))
            } else null
            val rowEdge = if (zone == Zone.ROWS && start.y >= header) {
                latest.rowEdgeAt(at.y, min(near, latest.rowAt(at.y)?.let { (latest.tops[it + 1] - latest.tops[it]) / 4f } ?: near))
            } else null
            val edgeStart = columnEdge?.let { latest.template.columns[it] } ?: rowEdge?.let { latest.rowHeight(it) } ?: 0

            var lines = zone.lines
            /** The slots from [anchor] to the finger. */
            fun rangeTo(anchor: Offset, position: Offset): GridRange? {
                val grid = latest
                if (grid.template.rows.isEmpty()) return null
                fun column(x: Float) = grid.columnAt(x.coerceIn(0f, grid.width - 0.5f))!!
                fun row(y: Float) = grid.rowAt(y.coerceIn(0f, grid.height - 0.5f))!!
                val b = dots(position)
                val columns = if (lines == Lines.ROWS) 0 to grid.template.columns.lastIndex else column(anchor.x) to column(b.x)
                val rows = if (lines == Lines.COLUMNS) 0 to grid.template.rows.lastIndex else row(anchor.y) to row(b.y)
                return GridRange(
                    min(rows.first, rows.second), min(columns.first, columns.second),
                    max(rows.first, rows.second), max(columns.first, columns.second),
                )
            }

            // Taking hold of a handle continues the selection from its other corner.
            val held = vm.selection?.let(latest::clip)?.let(latest::rectOf)?.takeIf { zone == Zone.BODY }
            val anchor = when {
                held == null -> at
                (at - held.bottomRight).getDistance() <= near -> held.topLeft + Offset(1f, 1f)
                (at - held.topLeft).getDistance() <= near -> held.bottomRight - Offset(1f, 1f)
                else -> at
            }

            lines = if (anchor != at) vm.lines else zone.lines
            var drag = Drag.UNDECIDED
            var pinched = false
            var position = start
            var waited = 0L
            val speed = VelocityTracker()
            fingerDown = true
            try {
                while (true) {
                    val patience = when (drag) {
                        // A finger resting on an edge is about to drag it.
                        Drag.UNDECIDED -> if (columnEdge != null || rowEdge != null) Long.MAX_VALUE else max(1, viewConfiguration.longPressTimeoutMillis - waited)
                        Drag.SELECT -> 16L
                        else -> Long.MAX_VALUE
                    }
                    val event: PointerEvent? = withTimeoutOrNull(patience) { awaitPointerEvent() }
                    if (event == null) {
                        if (drag == Drag.UNDECIDED) {
                            val range = if (zone != Zone.BODY || latest.contains(at)) rangeTo(anchor, position) else null
                            if (range == null) drag = Drag.PAN else {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                vm.select(range, lines)
                                drag = Drag.SELECT
                            }
                        } else {
                            // Held near the border: keep scrolling so that the range can grow beyond the window.
                            fun push(p: Float, from: Float, to: Float) = when {
                                p < from + reach -> -reach / 3
                                p > to - reach -> reach / 3
                                else -> 0f
                            }
                            val push = Offset(
                                if (zone == Zone.ROWS) 0f else push(position.x, header, size.width.toFloat()),
                                if (zone == Zone.COLUMNS) 0f else push(position.y, header, size.height.toFloat()),
                            )
                            if (push != Offset.Zero) {
                                viewport.panBy(-push)
                                vm.select(rangeTo(anchor, position), lines)
                            }
                        }
                        continue
                    }
                    val pressed = event.changes.filter { it.pressed }
                    if (pressed.isEmpty()) {
                        if (drag == Drag.UNDECIDED) {
                            lines = zone.lines
                            vm.select(rangeTo(at, start)?.takeIf { zone != Zone.BODY || latest.contains(at) }, lines)
                        }
                        break
                    }
                    waited = event.changes[0].uptimeMillis - down.uptimeMillis
                    position = pressed[0].position
                    if (pressed.size > 1) {
                        vm.endDrag()
                        dragLabel = null
                        drag = Drag.PAN
                        pinched = true
                    } else if (drag == Drag.UNDECIDED && (position - start).getDistance() > viewConfiguration.touchSlop) {
                        val moved = position - start
                        drag = when {
                            columnEdge != null && abs(moved.x) >= abs(moved.y) -> Drag.COLUMN_EDGE
                            rowEdge != null && abs(moved.y) >= abs(moved.x) -> Drag.ROW_EDGE
                            anchor != at -> Drag.SELECT
                            else -> Drag.PAN
                        }
                    }
                    when (drag) {
                        Drag.UNDECIDED -> Unit
                        Drag.PAN -> {
                            val zoom = event.calculateZoom()
                            if (zoom != 1f) viewport.zoomBy(zoom, event.calculateCentroid(useCurrent = true) - origin)
                            viewport.panBy(event.calculatePan())
                            speed.addPosition(event.changes[0].uptimeMillis, position)
                        }
                        Drag.SELECT -> vm.select(rangeTo(anchor, position), lines)
                        Drag.COLUMN_EDGE -> {
                            vm.dragColumn(columnEdge!!, edgeStart + ((position.x - start.x) / viewport.scale).roundToInt())
                            dragLabel = drag to columnEdge
                        }
                        Drag.ROW_EDGE -> {
                            vm.dragRow(rowEdge!!, edgeStart + ((position.y - start.y) / viewport.scale).roundToInt())
                            dragLabel = drag to rowEdge
                        }
                    }
                    event.changes.forEach { it.consume() }
                }
            } finally { // also when the gesture is cancelled, for example by rotating the phone
                fingerDown = false
                dragLabel = null
                vm.endDrag()
            }
            if (drag == Drag.PAN && !pinched) {
                val velocity = speed.calculateVelocity()
                fling = scope.launch {
                    var last = Offset.Zero
                    AnimationState(
                        typeConverter = Offset.VectorConverter, initialValue = Offset.Zero,
                        initialVelocity = Offset(velocity.x, velocity.y),
                    ).animateDecay(decay) {
                        viewport.panBy(value - last)
                        last = value
                    }
                }
            }
        }
    }

    GridCanvas(vm, image, geometry, viewport, header, Modifier.fillMaxSize().then(gestures))
    GridSemantics(vm, geometry, viewport, header)
    vm.selection?.let(geometry::clip)?.let(geometry::rectOf)?.let { held ->
        for (corner in listOf(held.topLeft, held.bottomRight)) HandleGuard(corner, viewport, header)
    }
    dragLabel?.let { (kind, index) ->
        val t = vm.template ?: return@let
        val text = if (kind == Drag.COLUMN_EDGE) {
            stringResource(R.string.editor_drag_column, columnName(index), t.columns[index], columnName(index + 1), t.columns[index + 1])
        } else {
            val height = t.rows.getOrNull(index)?.minHeight ?: 0
            val real = geometry.rowHeight(min(index, geometry.template.rows.lastIndex))
            if (real > height && image.template === t) stringResource(R.string.editor_drag_row_content, index + 1, real)
            else stringResource(R.string.editor_drag_row, index + 1, height)
        }
        Surface(
            Modifier.align(Alignment.TopCenter).padding(top = HEADER + 8.dp),
            shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.inverseSurface,
        ) { Text(text, Modifier.padding(12.dp, 8.dp), style = MaterialTheme.typography.labelLarge) }
    }
}

/** Keeps the system's back gesture off a selection handle at the edge of the screen. Only there: Android allows 200 dp. */
@Composable
private fun HandleGuard(corner: Offset, viewport: Viewport, header: Float) {
    val shown by remember(corner, header) {
        derivedStateOf { viewport.toPixels(corner).let { it.x in 0f..viewport.window.width + 1 && it.y in 0f..viewport.window.height + 1 } }
    }
    if (shown) Box(
        Modifier.offset { (viewport.toPixels(corner) + Offset(header, header)).round() - IntOffset(REACH.roundToPx(), REACH.roundToPx()) }
            .size(REACH * 2).systemGestureExclusion(),
    )
}

private fun GridGeometry.contains(dots: Offset) = columnAt(dots.x) != null && rowAt(dots.y) != null

fun GridGeometry.rectOf(range: GridRange) = Rect(
    columnEdges[range.left].toFloat(), tops[range.top].toFloat(),
    columnEdges[range.right + 1].toFloat(), tops[range.bottom + 1].toFloat(),
)

@Composable
private fun GridCanvas(
    vm: EditorViewModel, image: GridImage, geometry: GridGeometry, viewport: Viewport, header: Float, modifier: Modifier,
) {
    val colors = MaterialTheme.colorScheme
    // The paper is white in dark mode too, so what is drawn on it needs the darker of the two.
    val accent = if (colors.primary.luminance() < colors.primaryContainer.luminance()) colors.primary else colors.primaryContainer
    val measurer = rememberTextMeasurer(cacheSize = 256)
    val label = MaterialTheme.typography.labelMedium
    val small = MaterialTheme.typography.labelSmall
    val repeat = painterResource(R.drawable.ic_repeat)
    Canvas(modifier.clipToBounds()) {
        val scale = viewport.scale
        val origin = viewport.toPixels(Offset.Zero) + Offset(header, header)
        fun x(dots: Int) = origin.x + dots * scale
        fun y(dots: Int) = origin.y + dots * scale
        val template = geometry.template
        val rows = geometry.visibleRows(viewport)
        val line = 1.dp.toPx()
        val selection = vm.selection?.let(geometry::clip)

        clipRect(header, header) {
            for (r in rows) {
                // Not paper: room added so that a low row can be seen and tapped.
                drawRect(colors.surfaceContainerHighest, Offset(x(0), y(geometry.tops[r])), Size(geometry.width * scale, y(geometry.tops[r + 1]) - y(geometry.tops[r])))
                drawPaper(image, geometry.paperTops[r], geometry.paperTops[r + 1], Offset(x(0), y(geometry.tops[r])), scale)
            }
            val grid = colors.outline.copy(alpha = 0.55f)
            for (r in rows) for (c in template.columns.indices) {
                val covering = template.cellAt(r, c)
                val range = covering?.let { (start, cell) -> template.rangeOf(start, cell) }
                val right = x(geometry.columnEdges[c + 1])
                val bottom = y(geometry.tops[r + 1])
                if (range == null || range.right == c) drawLine(grid, Offset(right, y(geometry.tops[r])), Offset(right, bottom), line)
                if (range == null || range.bottom == r) drawLine(grid, Offset(x(geometry.columnEdges[c]), bottom), Offset(right, bottom), line)
            }
            if (selection != null) {
                val rect = geometry.rectOf(selection)
                val topLeft = Offset(origin.x + rect.left * scale, origin.y + rect.top * scale)
                val area = Size(rect.width * scale, rect.height * scale)
                drawRect(accent.copy(alpha = 0.14f), topLeft, area)
                drawRect(accent, topLeft, area, style = Stroke(2.5.dp.toPx()))
                for (corner in listOf(topLeft, topLeft + Offset(area.width, area.height))) {
                    drawCircle(Color.White, 8.dp.toPx(), corner)
                    drawCircle(accent, 6.dp.toPx(), corner)
                }
            }
        }

        fun head(topLeft: Offset, size: Size, chosen: Boolean) {
            drawRect(if (chosen) colors.primaryContainer else colors.surfaceContainerHigh, topLeft, size)
            drawRect(colors.outlineVariant, topLeft, size, style = Stroke(line))
        }
        fun text(text: String, style: TextStyle, color: Color, center: Offset, room: Float) {
            val laid = measurer.measure(text, style, maxLines = 1, softWrap = false)
            if (laid.size.width <= room) drawText(laid, color, center - Offset(laid.size.width / 2f, laid.size.height / 2f))
        }
        clipRect(left = header, bottom = header) {
            for (c in template.columns.indices) {
                val left = x(geometry.columnEdges[c])
                val width = template.columns[c] * scale
                if (left > size.width || left + width < header) continue
                val chosen = selection != null && c in selection.left..selection.right
                head(Offset(left, 0f), Size(width, header), chosen)
                val color = if (chosen) colors.onPrimaryContainer else colors.onSurface
                text(columnName(c), label, color, Offset(left + width / 2, header * 0.3f), width)
                text(template.columns[c].toString(), small, color, Offset(left + width / 2, header * 0.7f), width)
                if (c < template.columns.lastIndex) {
                    drawLine(colors.outline, Offset(left + width, header * 0.25f), Offset(left + width, header * 0.75f), 3.dp.toPx())
                }
            }
        }
        clipRect(top = header, right = header) {
            for (r in rows) {
                val top = y(geometry.tops[r])
                val height = y(geometry.tops[r + 1]) - top
                val chosen = selection != null && r in selection.top..selection.bottom
                head(Offset(0f, top), Size(header, height), chosen)
                val color = if (chosen) colors.onPrimaryContainer else colors.onSurface
                val repeats = template.rows[r].type == RowType.REPEAT
                text("${r + 1}", label, color, Offset(header * if (repeats) 0.3f else 0.5f, top + height / 2), header)
                if (repeats) {
                    val icon = 18.dp.toPx()
                    translate(header * 0.72f - icon / 2, top + (height - icon) / 2) {
                        with(repeat) { draw(Size(icon, icon), colorFilter = ColorFilter.tint(color)) }
                    }
                }
                drawLine(colors.outline, Offset(header * 0.3f, top + height), Offset(header * 0.7f, top + height), 3.dp.toPx())
            }
        }
        head(Offset.Zero, Size(header, header), false)
    }
}

/** Draws the dots from [top] to [bottom] of the receipt, unsmoothed. */
private fun DrawScope.drawPaper(image: GridImage, top: Int, bottom: Int, at: Offset, scale: Float) {
    val bitmap = image.result.bitmap
    // Whole pixels, or a hairline would show between two pieces.
    fun edge(dots: Int) = (at.y + (dots - top) * scale).roundToInt()
    val left = at.x.roundToInt()
    val width = (at.x + bitmap.width * scale).roundToInt() - left
    var from = top
    while (from < min(bottom, bitmap.height)) {
        val tile = from / TILE_ROWS
        val to = minOf(bottom, bitmap.height, (tile + 1) * TILE_ROWS)
        drawImage(
            image.tiles[tile],
            srcOffset = IntOffset(0, from - tile * TILE_ROWS), srcSize = IntSize(bitmap.width, to - from),
            dstOffset = IntOffset(left, edge(from)), dstSize = IntSize(width, edge(to) - edge(from)),
            filterQuality = FilterQuality.None,
        )
        from = to
    }
}

private fun GridGeometry.visibleRows(viewport: Viewport): IntRange {
    if (template.rows.isEmpty()) return IntRange.EMPTY
    val first = rowAt(viewport.origin.y.coerceIn(0f, height - 0.5f))!!
    val last = rowAt((viewport.origin.y + viewport.window.height / viewport.scale).coerceIn(0f, height - 0.5f))!!
    return first..last
}

/** Invisible boxes over the visible cells and headers, so that a screen reader can find and select them. */
@Composable
private fun GridSemantics(vm: EditorViewModel, geometry: GridGeometry, viewport: Viewport, header: Float) {
    val template = geometry.template
    val rows by remember(geometry) { derivedStateOf { geometry.visibleRows(viewport) } }
    val ranges = remember(geometry, rows) {
        template.columns.indices.map { GridRange(0, it, template.rows.lastIndex, it) to Zone.COLUMNS }.filter { template.rows.isNotEmpty() } +
            rows.map { GridRange(it, 0, it, template.columns.lastIndex) to Zone.ROWS } +
            rows.flatMap { r -> template.columns.indices.map { c -> template.cellAt(r, c)?.let { (start, cell) -> template.rangeOf(start, cell) } ?: GridRange(r, c, r, c) } }
                .distinct().map { it to Zone.BODY }
    }
    Layout(
        content = { for ((range, zone) in ranges) key(range, zone) { SlotSemantics(vm, template, range, zone) } },
        modifier = Modifier.fillMaxSize().clipToBounds(),
    ) { boxes, constraints ->
        val scale = viewport.scale
        val placed = boxes.mapIndexed { i, box ->
            val (range, zone) = ranges[i]
            val rect = geometry.rectOf(range)
            val width = if (zone == Zone.ROWS) header else rect.width * scale
            val height = if (zone == Zone.COLUMNS) header else rect.height * scale
            box.measure(Constraints.fixed(width.roundToInt(), height.roundToInt())) to Offset(rect.left, rect.top)
        }
        layout(constraints.maxWidth, constraints.maxHeight) {
            placed.forEachIndexed { i, (box, dots) ->
                val zone = ranges[i].second
                val pixels = viewport.toPixels(dots) + Offset(header, header)
                box.place(
                    if (zone == Zone.ROWS) 0 else pixels.x.roundToInt(),
                    if (zone == Zone.COLUMNS) 0 else pixels.y.roundToInt(),
                )
            }
        }
    }
}

/** A function of its own so that scrolling composes only the rows that come into view. */
@Composable
private fun SlotSemantics(vm: EditorViewModel, template: Template, range: GridRange, zone: Zone) {
    val name = when (zone) {
        Zone.COLUMNS -> stringResource(R.string.editor_column_header, columnName(range.left), template.columns[range.left])
        Zone.ROWS -> stringResource(
            if (template.rows[range.top].type == RowType.REPEAT) R.string.editor_row_header_repeating else R.string.editor_row_header, range.top + 1,
        )
        Zone.BODY -> stringResource(
            R.string.editor_cell_named, rangeName(GridRange(range.top, range.left, range.top, range.left)), describe(template, range),
        )
    }
    Box(Modifier.semantics {
        contentDescription = name
        selected = vm.selection == range && vm.lines == zone.lines
        onClick { vm.select(range, zone.lines); true }
    })
}

@Composable
private fun describe(template: Template, range: GridRange): String {
    val content = template.rows[range.top].cells.firstOrNull { it.column == range.left }?.content ?: Content.Empty
    val typed = content.typed()
    return if (content is Content.Text && !typed.isNullOrBlank()) typed.take(80) else stringResource(content.kind.label)
}
