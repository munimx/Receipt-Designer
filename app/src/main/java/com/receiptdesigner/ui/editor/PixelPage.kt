package com.receiptdesigner.ui.editor

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.receiptdesigner.R
import com.receiptdesigner.ui.IconAction
import kotlin.math.floor
import kotlin.math.roundToInt

/** A second finger that lands this soon after the first meant to pinch, not to draw. */
private const val PINCH_MILLIS = 250L

/** Full-screen drawing of single dots. [room] is the space the cell has for it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PixelPage(canvas: PixelCanvas, room: Pair<Int, Int>?, onClose: (save: Boolean) -> Unit) {
    var erasing by rememberSaveable { mutableStateOf(false) }
    var sizing by rememberSaveable { mutableStateOf(false) }
    var discarding by rememberSaveable { mutableStateOf(false) }
    val viewport = rememberSaveable(saver = Viewport.Saver) { Viewport(fitHeight = true) }
    fun cancel() { if (canvas.changed) discarding = true else onClose(false) }
    BackHandler(onBack = ::cancel)

    Column(Modifier.fillMaxSize()) {
        PageBar(stringResource(R.string.editor_draw_title), ::cancel) {
            TextButton(::cancel) { Text(stringResource(R.string.cancel)) }
            Button({ onClose(true) }) { Text(stringResource(R.string.save)) }
        }
        DotArea(canvas, viewport, erasing, Modifier.weight(1f).fillMaxWidth())
        FlowRow(
            Modifier.fillMaxWidth().padding(8.dp, 4.dp), Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally), itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            MarkedChip(stringResource(R.string.editor_draw), !erasing, R.drawable.ic_edit) { erasing = false }
            MarkedChip(stringResource(R.string.editor_erase), erasing, R.drawable.ic_ink_eraser) { erasing = true }
            IconAction(R.drawable.ic_undo, R.string.editor_undo, canvas.canUndo, canvas::undo)
            IconAction(R.drawable.ic_redo, R.string.editor_redo, canvas.canRedo, canvas::redo)
            val middle = Offset(viewport.window.width / 2, viewport.window.height / 2)
            IconAction(R.drawable.ic_zoom_out, R.string.editor_zoom_out) { viewport.zoomBy(1 / 1.5f, middle) }
            IconAction(R.drawable.ic_zoom_in, R.string.editor_zoom_in) { viewport.zoomBy(1.5f, middle) }
            TextButton({ sizing = true }) { Text(stringResource(R.string.editor_draw_size, canvas.width, canvas.height)) }
            TextButton(canvas::clear) { Text(stringResource(R.string.editor_clear)) }
        }
    }

    if (sizing) SizeDialog(canvas, room) { sizing = false }
    if (discarding) AlertDialog(
        onDismissRequest = { discarding = false },
        title = { Text(stringResource(R.string.editor_discard_ask)) },
        confirmButton = { TextButton({ onClose(false) }) { Text(stringResource(R.string.editor_discard)) } },
        dismissButton = { TextButton({ discarding = false }) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun DotArea(canvas: PixelCanvas, viewport: Viewport, erasing: Boolean, modifier: Modifier) =
    BoxWithConstraints(modifier.clipToBounds().background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
        val erase by rememberUpdatedState(erasing)
        val density = LocalDensity.current
        viewport.layout(
            Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat()),
            Size(canvas.width.toFloat(), canvas.height.toFloat()), with(density) { 40.dp.toPx() },
        )
        val lines = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
        val bitmap = canvas.image
        val image = remember(bitmap) { bitmap.asImageBitmap() }
        val description = stringResource(R.string.editor_draw_area, canvas.width, canvas.height)
        Canvas(
            Modifier.fillMaxSize().semantics { contentDescription = description }.pointerInput(canvas, viewport) {
                fun dot(position: Offset) = viewport.toDots(position).let { IntOffset(floor(it.x).toInt(), floor(it.y).toInt()) }
                awaitEachGesture {
                    val down = awaitFirstDown()
                    var last = dot(down.position)
                    canvas.beginStroke()
                    canvas.line(last.x, last.y, last.x, last.y, !erase)
                    var drawing = true
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val pressed = event.changes.filter { it.pressed }
                            if (pressed.isEmpty()) {
                                // The system took the finger, for example for its back gesture.
                                if (event.changes.any { it.isConsumed }) canvas.cancelStroke()
                                break
                            }
                            if (pressed.size > 1 && drawing) {
                                drawing = false
                                if (pressed.maxOf { it.uptimeMillis } - down.uptimeMillis < PINCH_MILLIS) canvas.cancelStroke() else canvas.endStroke()
                            }
                            if (drawing) {
                                val change = pressed[0]
                                for (point in change.historical.map { it.position } + change.position) {
                                    val next = dot(point)
                                    if (next != last) canvas.line(last.x, last.y, next.x, next.y, !erase)
                                    last = next
                                }
                            } else {
                                val zoom = event.calculateZoom()
                                if (zoom != 1f) viewport.zoomBy(zoom, event.calculateCentroid(useCurrent = true))
                                viewport.panBy(event.calculatePan())
                            }
                            event.changes.forEach { it.consume() }
                        }
                    } finally { canvas.endStroke() }
                }
            },
        ) {
            canvas.version // redraw after each change of the dots
            val scale = viewport.scale
            val corner = viewport.toPixels(Offset.Zero)
            val left = corner.x.roundToInt()
            val top = corner.y.roundToInt()
            val right = (corner.x + canvas.width * scale).roundToInt()
            val bottom = (corner.y + canvas.height * scale).roundToInt()
            drawImage(image, dstOffset = IntOffset(left, top), dstSize = IntSize(right - left, bottom - top), filterQuality = FilterQuality.None)
            if (scale >= 6.dp.toPx()) {
                val from = viewport.toDots(Offset.Zero)
                val to = viewport.toDots(Offset(size.width, size.height))
                for (x in from.x.toInt().coerceAtLeast(0)..to.x.toInt().coerceAtMost(canvas.width)) {
                    drawLine(lines, Offset(corner.x + x * scale, top.toFloat()), Offset(corner.x + x * scale, bottom.toFloat()))
                }
                for (y in from.y.toInt().coerceAtLeast(0)..to.y.toInt().coerceAtMost(canvas.height)) {
                    drawLine(lines, Offset(left.toFloat(), corner.y + y * scale), Offset(right.toFloat(), corner.y + y * scale))
                }
            }
        }
        // Lines may start at the edge of the screen without going back. 200 dp is all that Android allows.
        Box(Modifier.align(Alignment.Center).fillMaxWidth().height(200.dp).systemGestureExclusion())
    }

@Composable
private fun SizeDialog(canvas: PixelCanvas, room: Pair<Int, Int>?, onClose: () -> Unit) {
    var width by rememberSaveable { mutableStateOf(canvas.width.toString()) }
    var height by rememberSaveable { mutableStateOf(canvas.height.toString()) }
    fun valid(text: String) = text.toIntOrNull()?.let { it in PIXEL_SIDE } == true
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.editor_size_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                FieldRow {
                    for ((label, value, set) in listOf(
                        Triple(R.string.editor_width_dots, width) { it: String -> width = it },
                        Triple(R.string.editor_height_dots, height) { it: String -> height = it },
                    )) OutlinedTextField(
                        value, { text -> if (text.length <= 5 && text.all { it in '0'..'9' }) set(text) }, Modifier.weight(1f),
                        label = { Text(stringResource(label)) }, singleLine = true, isError = !valid(value),
                        supportingText = if (valid(value)) null else { { Text(stringResource(R.string.editor_between, PIXEL_SIDE.first, PIXEL_SIDE.last)) } },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                }
                if (room != null) Hint(stringResource(R.string.editor_size_room, room.first))
                Hint(stringResource(R.string.editor_size_hint))
            }
        },
        confirmButton = {
            TextButton({ canvas.resize(width.toInt(), height.toInt()); onClose() }, enabled = valid(width) && valid(height)) { Text(stringResource(R.string.ok)) }
        },
        dismissButton = { TextButton(onClose) { Text(stringResource(R.string.cancel)) } },
    )
}
