package com.receiptdesigner.printer

import com.receiptdesigner.render.MonoBitmap

private const val HEIGHT = 480
private const val DIGIT_SCALE = 3
private const val DIGIT_ADVANCE = 4 * DIGIT_SCALE

/** 3 x 5 dots per digit, one row per character, 4 = leftmost dot. */
private val DIGITS = listOf(
    "75557", "26227", "71747", "71717", "55711", "74717", "74757", "71111", "75757", "75717",
)

/** From the top: a ruler in dots, density blocks, then lines that cross the strip seam at row 256. */
fun testPattern(width: Int): MonoBitmap {
    val image = MonoBitmap(width, HEIGHT)
    fun dot(x: Int, y: Int) { if (x in 0 until width && y in 0 until HEIGHT) image[x, y] = true }
    fun fill(xs: IntRange, ys: IntRange, black: (Int, Int) -> Boolean) {
        for (y in ys) for (x in xs) if (black(x, y)) dot(x, y)
    }
    fun labelWidth(number: Int) = number.toString().length * DIGIT_ADVANCE - DIGIT_SCALE
    fun label(number: Int, left: Int, top: Int) = number.toString().forEachIndexed { i, digit ->
        val x0 = left + i * DIGIT_ADVANCE
        fill(x0 until x0 + 3 * DIGIT_SCALE, top until top + 5 * DIGIT_SCALE) { x, y ->
            DIGITS[digit - '0'][(y - top) / DIGIT_SCALE].digitToInt() shr (2 - (x - x0) / DIGIT_SCALE) and 1 == 1
        }
    }

    fill(0 until width, 0 until HEIGHT) { x, y -> x == 0 || y == 0 || x == width - 1 || y == HEIGHT - 1 }

    for (x in 0 until width step 10) {
        val length = if (x % 100 == 0) 24 else if (x % 50 == 0) 16 else 8
        fill(x..x, 0 until length) { _, _ -> true }
    }
    // The right end is labelled with the full width; a hundred too close to it goes unlabelled.
    val endLabel = width - 4 - labelWidth(width)
    label(width, endLabel, 28)
    for (x in 0 until width step 100) {
        val left = maxOf(4, x - labelWidth(x) / 2)
        if (left + labelWidth(x) + DIGIT_ADVANCE <= endLabel) label(x, left, 28)
    }

    val densities = listOf<Pair<Int, (Int, Int) -> Boolean>>(
        25 to { x, y -> x % 2 == 0 && y % 2 == 0 },
        50 to { x, y -> (x + y) % 2 == 0 },
        75 to { x, y -> x % 2 == 0 || y % 2 == 0 },
        100 to { _, _ -> true },
    )
    val block = width / 4
    densities.forEachIndexed { i, (percent, black) ->
        label(percent, i * block + 4, 56)
        fill(i * block until (i + 1) * block, 80 until 160, black)
    }

    fill(0 until width, 176 until HEIGHT) { x, y -> x % 32 == 0 || (x + y) % 32 == 0 }
    return image
}
