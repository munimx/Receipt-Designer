package com.receiptdesigner.printer

import com.dantsu.escposprinter.EscPosPrinterCommands
import com.receiptdesigner.render.MonoBitmap

private const val STRIP_ROWS = 256

/** The image as raster commands that print directly below each other. */
internal fun imageStrips(bitmap: MonoBitmap): Sequence<ByteArray> {
    require(bitmap.width % 8 == 0) { "Width ${bitmap.width} is not a multiple of 8" }
    return (0 until bitmap.height step STRIP_ROWS).asSequence().map { top ->
        val strip = bitmap.toBitmap(top, minOf(STRIP_ROWS, bitmap.height - top))
        EscPosPrinterCommands.bitmapToBytes(strip, false).also { strip.recycle() }
    }
}

/** What follows one finished receipt; empty when there is no feed and no cut. */
internal fun receiptEnd(endFeed: Int, autoCut: Boolean): ByteArray {
    require(endFeed >= 0)
    var bytes = byteArrayOf()
    // ESC J takes one byte.
    for (fed in 0 until endFeed step 255) bytes += byteArrayOf(0x1B, 0x4A, minOf(255, endFeed - fed).toByte())
    // GS V 66 0 moves the last row past the blade first; the library's GS V 1 would cut through it.
    if (autoCut) bytes += byteArrayOf(0x1D, 0x56, 66, 0)
    return bytes
}
