package com.receiptdesigner.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.receiptdesigner.R
import com.receiptdesigner.render.MonoBitmap
import com.receiptdesigner.ui.ReceiptImage
import kotlin.math.roundToInt

const val MAX_ZOOM = 8f

/** Rows per drawn piece. One texture for a long receipt can exceed what Android will draw. */
private const val PIECE = 1024

/** Zoom and position of a receipt on screen. */
class ViewerState {
    var zoom by mutableFloatStateOf(1f)
        private set

    /** The dot at the middle of the view, so that zooming and resizing keep the place. */
    private var center by mutableStateOf(Offset.Zero)
    private var paper = Size.Zero
    private var view = Size.Zero
    private var fit = 1f

    val scale get() = fit * zoom
    val left get() = view.width / 2 - center().x * scale
    val top get() = view.height / 2 - center().y * scale

    fun measure(paper: Size, view: Size, fit: Float) {
        this.paper = paper
        this.view = view
        this.fit = fit
    }

    private fun center(at: Offset = center, scale: Float = this.scale): Offset {
        val half = Offset(view.width / 2 / scale, view.height / 2 / scale)
        return Offset(
            if (half.x * 2 >= paper.width) paper.width / 2 else at.x.coerceIn(half.x, paper.width - half.x),
            if (half.y * 2 >= paper.height) half.y else at.y.coerceIn(half.y, paper.height - half.y),
        )
    }

    /** Returns how far the paper really moved. */
    fun pan(by: Offset): Offset {
        val old = center()
        center = center(old - by / scale)
        return (old - center) * scale
    }

    fun zoomBy(factor: Float, around: Offset = Offset(view.width / 2, view.height / 2)) {
        val new = (zoom * factor).coerceIn(1f, MAX_ZOOM)
        val fromMiddle = around - Offset(view.width / 2, view.height / 2)
        val dot = center() + fromMiddle / scale
        zoom = new
        center = center(dot - fromMiddle / scale)
    }
}

/** The receipt at full width; two fingers zoom, one finger moves it. */
@Composable
fun ReceiptViewer(bitmap: MonoBitmap, state: ViewerState, modifier: Modifier = Modifier) {
    val description = stringResource(R.string.receipt_preview, bitmap.width, bitmap.height)
    BoxWithConstraints(modifier.background(MaterialTheme.colorScheme.surfaceVariant).clipToBounds()) {
        val view = Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
        val widest = with(LocalDensity.current) { 420.dp.toPx() }
        state.measure(
            Size(bitmap.width.toFloat(), bitmap.height.toFloat()), view, minOf(view.width, widest) / bitmap.width,
        )
        val pieces = remember(bitmap) {
            (0 until bitmap.height step PIECE).map { top ->
                val rows = minOf(PIECE, bitmap.height - top)
                if (rows == bitmap.height) bitmap
                else MonoBitmap(bitmap.width, rows, bitmap.bits.copyOfRange(top * bitmap.stride, (top + rows) * bitmap.stride))
            }
        }
        val scale = state.scale
        val top = state.top
        // Whole pixels, so that two pieces share an edge without a seam.
        fun edge(piece: Int) = (top + minOf(piece * PIECE, bitmap.height) * scale).roundToInt()
        val visible = pieces.indices.filter { edge(it + 1) > 0 && edge(it) < view.height }
        Layout(
            content = { visible.forEach { key(it) { ReceiptImage(pieces[it]) } } },
            modifier = Modifier
                .clearAndSetSemantics { contentDescription = description }
                .pointerInput(state) {
                    awaitEachGesture {
                        do {
                            // Seen before the scrolling below, which must not react to a pinch.
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val centroid = event.calculateCentroid()
                            if (event.changes.count { it.pressed } > 1 && centroid.isSpecified) {
                                state.zoomBy(event.calculateZoom(), centroid)
                                state.pan(event.calculatePan())
                                event.changes.forEach { it.consume() }
                            }
                        } while (event.changes.any { it.pressed })
                    }
                }
                .scrollable(rememberScrollableState { state.pan(Offset(0f, it)).y }, Orientation.Vertical)
                .scrollable(rememberScrollableState { state.pan(Offset(it, 0f)).x }, Orientation.Horizontal),
        ) { images, constraints ->
            val width = (bitmap.width * scale).roundToInt()
            val placed = images.zip(visible) { image, i ->
                image.measure(Constraints.fixed(width, maxOf(1, edge(i + 1) - edge(i))))
            }
            layout(constraints.maxWidth, constraints.maxHeight) {
                placed.zip(visible) { image, i -> image.place(state.left.roundToInt(), edge(i)) }
            }
        }
    }
}
