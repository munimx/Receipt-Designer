package com.receiptdesigner.render

import android.graphics.Bitmap
import android.graphics.Color

/**
 * A pure black-and-white image. This is the single source for both preview and print, so the two
 * cannot differ. [bits] holds rows packed 8 dots per byte, most significant bit first, 1 = black.
 */
class MonoBitmap(val width: Int, val height: Int, val bits: ByteArray = ByteArray((width + 7) / 8 * height)) {
    val stride: Int = (width + 7) / 8

    init { require(bits.size == stride * height) }

    operator fun get(x: Int, y: Int): Boolean = bits[y * stride + (x shr 3)].toInt() and (0x80 shr (x and 7)) != 0

    operator fun set(x: Int, y: Int, black: Boolean) {
        val i = y * stride + (x shr 3)
        val mask = 0x80 shr (x and 7)
        bits[i] = (if (black) bits[i].toInt() or mask else bits[i].toInt() and mask.inv()).toByte()
    }

    /** Rows [top] until [top] + [rows] as an Android bitmap of only opaque black and white. */
    fun toBitmap(top: Int = 0, rows: Int = height): Bitmap {
        val pixels = IntArray(width * rows)
        for (y in 0 until rows) for (x in 0 until width) {
            pixels[y * width + x] = if (this[x, top + y]) Color.BLACK else Color.WHITE
        }
        return Bitmap.createBitmap(pixels, width, rows, Bitmap.Config.ARGB_8888)
    }

    override fun equals(other: Any?) =
        other is MonoBitmap && width == other.width && height == other.height && bits.contentEquals(other.bits)

    override fun hashCode() = bits.contentHashCode()
}
