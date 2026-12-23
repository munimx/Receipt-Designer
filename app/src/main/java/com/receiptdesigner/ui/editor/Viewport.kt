package com.receiptdesigner.ui.editor

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import kotlin.math.max
import kotlin.math.min

/**
 * Zoom and scroll position of a drawing measured in dots. Kept relative to the size that fits the
 * window, so a rotated screen still shows the same place.
 */
@Stable
class Viewport(private val fitHeight: Boolean = false, zoom: Float = 1f, x: Float = 0f, y: Float = 0f) {
    /** 1 fits the window. */
    var zoom by mutableFloatStateOf(zoom)
        private set

    /** The dot shown at the top left corner. */
    var origin by mutableStateOf(Offset(x, y))
        private set

    /** Window size in pixels. */
    var window by mutableStateOf(Size.Zero)
        private set
    private var content = Size(1f, 1f)
    private var maxScale = 1f

    /** Pixels per dot when zoom is 1. */
    var fit by mutableFloatStateOf(1f)
        private set
    val scale get() = fit * zoom

    fun layout(window: Size, content: Size, maxScale: Float) {
        if (window.width < 1 || window.height < 1 || content.width < 1) return
        if (window == this.window && content == this.content && maxScale == this.maxScale) return
        this.window = window
        this.content = content
        this.maxScale = maxScale
        fit = min(maxScale, if (fitHeight) min(window.width / content.width, window.height / content.height) else window.width / content.width)
        zoomBy(1f, Offset.Zero)
    }

    fun panBy(pixels: Offset) { origin = limit(origin - pixels / scale) }

    /** Keeps the dot under [focus] in place. */
    fun zoomBy(factor: Float, focus: Offset) {
        val dot = toDots(focus)
        zoom = (zoom * factor).coerceIn(if (fitHeight) 1f else 0.5f, max(1f, maxScale / fit))
        origin = limit(dot - focus / scale)
    }

    fun toDots(pixels: Offset) = origin + pixels / scale
    fun toPixels(dots: Offset) = (dots - origin) * scale

    /** Scrolls just enough to show [dots]; a part is enough when it is larger than the window. */
    fun reveal(dots: Rect) {
        fun shift(from: Float, to: Float, start: Float, size: Float) = when {
            to - from > size -> if (to > start && from < start + size) 0f else from - start
            from < start -> from - start
            to > start + size -> to - start - size
            else -> 0f
        }
        origin = limit(
            origin + Offset(
                shift(dots.left, dots.right, origin.x, window.width / scale),
                shift(dots.top, dots.bottom, origin.y, window.height / scale),
            ),
        )
    }

    private fun limit(wanted: Offset): Offset {
        val shown = window / scale
        val spareX = content.width - shown.width
        // The grid scrolls a little past its end, which leaves blank space to tap.
        val spareY = content.height - shown.height + if (fitHeight) 0f else shown.height / 4
        return Offset(
            if (spareX < 0) spareX / 2 else wanted.x.coerceIn(0f, spareX),
            if (spareY < 0) (if (fitHeight) spareY / 2 else 0f) else wanted.y.coerceIn(0f, spareY),
        )
    }

    companion object {
        val Saver = listSaver<Viewport, Float>(
            save = { listOf(if (it.fitHeight) 1f else 0f, it.zoom, it.origin.x, it.origin.y) },
            restore = { Viewport(it[0] == 1f, it[1], it[2], it[3]) },
        )
    }
}
