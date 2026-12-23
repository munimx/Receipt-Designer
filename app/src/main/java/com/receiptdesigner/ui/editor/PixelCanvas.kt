package com.receiptdesigner.ui.editor

import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.receiptdesigner.model.Content
import com.receiptdesigner.model.Limits
import com.receiptdesigner.render.MonoBitmap
import java.util.Base64
import kotlin.math.abs
import kotlin.math.min

val PIXEL_SIDE = 1..Limits.MAX_PIXEL_SIDE

/** The drawing open in the pixel editor, with its own undo history. */
class PixelCanvas private constructor(private var dots: MonoBitmap, private val original: MonoBitmap) {
    constructor(width: Int, height: Int) : this(MonoBitmap(width, height), MonoBitmap(width, height))
    constructor(art: Content.PixelArt) : this(art.toDots(), art.toDots())

    /** Same dots as [dots]; changed in place, so read [version] when drawing it. */
    var image: Bitmap by mutableStateOf(mutable(dots))
        private set
    var version by mutableIntStateOf(0)
        private set

    val width get() = image.width
    val height get() = image.height

    private val undoSteps = ArrayDeque<MonoBitmap>()
    private val redoSteps = ArrayDeque<MonoBitmap>()
    var canUndo by mutableStateOf(false)
        private set
    var canRedo by mutableStateOf(false)
        private set
    private var strokeStart: MonoBitmap? = null

    val changed get() = dots != original

    operator fun get(x: Int, y: Int) = dots[x, y]

    fun beginStroke() { strokeStart = dots.copy() }

    /** Colours every dot on the way, so a fast drag leaves no gaps. Dots outside are ignored. */
    fun line(fromX: Int, fromY: Int, toX: Int, toY: Int, black: Boolean) {
        val dx = abs(toX - fromX)
        val dy = -abs(toY - fromY)
        val stepX = if (fromX < toX) 1 else -1
        val stepY = if (fromY < toY) 1 else -1
        var x = fromX
        var y = fromY
        var error = dx + dy
        while (true) {
            if (x in 0 until width && y in 0 until height) {
                dots[x, y] = black
                image.setPixel(x, y, if (black) Color.BLACK else Color.WHITE)
            }
            if (x == toX && y == toY) break
            val twice = 2 * error
            if (twice >= dy) { error += dy; x += stepX }
            if (twice <= dx) { error += dx; y += stepY }
        }
        version++
    }

    fun endStroke() {
        val start = strokeStart ?: return
        strokeStart = null
        if (start != dots) remember(start)
    }

    /** Takes back a stroke that turned out to be the first finger of a pinch. */
    fun cancelStroke() {
        show(strokeStart ?: return)
        strokeStart = null
    }

    fun clear() = replace(MonoBitmap(width, height))

    /** Keeps the drawing at the top left; what no longer fits is cut off. */
    fun resize(width: Int, height: Int) {
        val next = MonoBitmap(width, height)
        for (y in 0 until min(height, dots.height)) for (x in 0 until min(width, dots.width)) if (dots[x, y]) next[x, y] = true
        replace(next)
    }

    fun undo() = step(undoSteps, redoSteps)
    fun redo() = step(redoSteps, undoSteps)

    private fun step(from: ArrayDeque<MonoBitmap>, to: ArrayDeque<MonoBitmap>) {
        endStroke()
        val next = from.removeLastOrNull() ?: return
        to.addLast(dots)
        show(next)
        updateButtons()
    }

    private fun replace(next: MonoBitmap) {
        endStroke()
        if (next == dots) return
        remember(dots)
        show(next)
    }

    private fun remember(old: MonoBitmap) {
        undoSteps.addLast(old)
        if (undoSteps.size > UNDO_STEPS) undoSteps.removeFirst()
        redoSteps.clear()
        updateButtons()
    }

    private fun updateButtons() {
        canUndo = undoSteps.isNotEmpty()
        canRedo = redoSteps.isNotEmpty()
    }

    private fun show(next: MonoBitmap) {
        dots = next
        image = mutable(next)
        version++
    }

    fun toContent() = Content.PixelArt(dots.width, dots.height, Base64.getEncoder().encodeToString(dots.bits))

    /** At most twice 180 KB, which fits in the state Android keeps for a closed app. */
    fun save(to: Bundle) {
        to.putIntArray("size", intArrayOf(dots.width, dots.height, original.width, original.height))
        to.putByteArray("dots", dots.bits.copyOf())
        to.putByteArray("original", original.bits)
    }

    companion object {
        fun restore(from: Bundle): PixelCanvas? {
            val size = from.getIntArray("size") ?: return null
            val dots = from.getByteArray("dots") ?: return null
            val original = from.getByteArray("original") ?: return null
            return PixelCanvas(MonoBitmap(size[0], size[1], dots), MonoBitmap(size[2], size[3], original))
        }

        private fun Content.PixelArt.toDots() = MonoBitmap(width, height, Base64.getDecoder().decode(bits))
        private fun MonoBitmap.copy() = MonoBitmap(width, height, bits.copyOf())
        private fun mutable(dots: MonoBitmap) = dots.toBitmap().copy(Bitmap.Config.ARGB_8888, true)
    }
}
