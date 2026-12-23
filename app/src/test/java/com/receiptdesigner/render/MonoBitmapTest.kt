package com.receiptdesigner.render

import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MonoBitmapTest {
    @Test fun `a strip of the Android bitmap holds the same dots`() {
        val mono = MonoBitmap(10, 6)
        mono[9, 4] = true
        mono[3, 2] = true
        mono[3, 2] = false
        val strip = mono.toBitmap(top = 3, rows = 2)
        for (y in 0 until 2) for (x in 0 until 10) {
            assertEquals(if (x == 9 && y == 1) Color.BLACK else Color.WHITE, strip.getPixel(x, y))
        }
    }
}
