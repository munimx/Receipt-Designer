package com.receiptdesigner.printer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TestPatternTest {
    @Test fun `borders are the outermost dots`() {
        for (width in listOf(8, 384, 408, 576)) {
            val p = testPattern(width)
            assertEquals(width, p.width)
            assertTrue((0 until width).all { p[it, 0] && p[it, p.height - 1] })
            assertTrue((0 until p.height).all { p[0, it] && p[width - 1, it] })
        }
    }

    @Test fun `side borders are one dot wide`() {
        val p = testPattern(384)
        // Rows between the density blocks and the lines hold nothing else.
        for (y in 160 until 176) assertEquals(listOf(0, 383), (0 until 384).filter { p[it, y] })
    }

    @Test fun `ruler ticks stand at every tenth dot`() {
        val p = testPattern(576)
        assertEquals((0 until 576).filter { it % 10 == 0 || it == 575 }, (0 until 576).filter { p[it, 4] })
        assertEquals((0 until 576).filter { it % 100 == 0 || it == 575 }, (0 until 576).filter { p[it, 20] })
    }

    @Test fun `density blocks have exactly the labelled share of black`() {
        val p = testPattern(384)
        listOf(25, 50, 75, 100).forEachIndexed { i, percent ->
            // Skip the outer columns, which hold the border.
            val xs = i * 96 + 2 until (i + 1) * 96 - 2
            val black = (80 until 160).sumOf { y -> xs.count { x -> p[x, y] } }
            assertEquals(percent * xs.count() * 80, black * 100)
        }
    }

    @Test fun `diagonals and verticals run through the strip seam`() {
        val p = testPattern(384)
        for (y in 200 until 312) for (x in 1 until 383) {
            assertEquals("$x,$y", x % 32 == 0 || (x + y) % 32 == 0, p[x, y])
        }
    }
}
