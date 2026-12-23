package com.receiptdesigner.printer

import com.receiptdesigner.render.MonoBitmap
import java.io.ByteArrayOutputStream
import kotlin.random.Random
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

internal fun noise(width: Int, height: Int) =
    MonoBitmap(width, height, Random(width * 31 + height).nextBytes(width / 8 * height))

private class Decoded(val image: MonoBitmap, val stripRows: List<Int>, val end: ByteArray)

/** Reads ESC @, then GS v 0 blocks that follow each other without a gap; the rest is [Decoded.end]. */
private fun decode(bytes: ByteArray): Decoded {
    fun at(i: Int) = bytes[i].toInt() and 0xFF
    assertArrayEquals(byteArrayOf(0x1B, 0x40), bytes.copyOf(2))
    val rows = ByteArrayOutputStream()
    val stripRows = mutableListOf<Int>()
    var stride = 0
    var i = 2
    while (i + 8 <= bytes.size && at(i) == 0x1D && at(i + 1) == 0x76) {
        assertEquals(0x30, at(i + 2))
        assertEquals("normal size", 0, at(i + 3))
        stride = at(i + 4) + 256 * at(i + 5)
        val height = at(i + 6) + 256 * at(i + 7)
        rows.write(bytes, i + 8, stride * height)
        stripRows += height
        i += 8 + stride * height
    }
    return Decoded(MonoBitmap(stride * 8, stripRows.sum(), rows.toByteArray()), stripRows, bytes.copyOfRange(i, bytes.size))
}

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class EscPosTest {
    private fun printed(bitmap: MonoBitmap, endFeed: Int = 0, autoCut: Boolean = false): ByteArray {
        val transport = FakeTransport()
        runTest {
            val service = PrintService(StandardTestDispatcher(testScheduler))
            assertTrue(service.print(bitmap, 1, endFeed, autoCut) { transport })
            advanceUntilIdle()
            assertEquals(PrintState.Sent, service.state.value)
        }
        assertArrayEquals("only checks the connection", byteArrayOf(0), transport.sent.last())
        return transport.sent.dropLast(1).reduce(ByteArray::plus)
    }

    private fun roundTrip(width: Int) {
        for (height in listOf(1, 255, 256, 257, 5000)) {
            val bitmap = noise(width, height)
            val decoded = decode(printed(bitmap))
            assertTrue("$width x $height", bitmap == decoded.image)
            assertTrue(decoded.stripRows.dropLast(1).all { it == 256 } && decoded.stripRows.last() in 1..256)
            assertEquals("bytes after the image", 0, decoded.end.size)
        }
    }

    @Test fun `58 mm images arrive dot for dot with nothing between strips`() = roundTrip(384)

    @Test fun `80 mm images arrive dot for dot with nothing between strips`() = roundTrip(576)

    @Test fun `feed and cut come once at the very end and long feeds are split`() {
        val bitmap = noise(384, 600)
        val decoded = decode(printed(bitmap, endFeed = 600, autoCut = true))
        assertTrue(bitmap == decoded.image)
        assertArrayEquals(
            byteArrayOf(0x1B, 0x4A, -1, 0x1B, 0x4A, -1, 0x1B, 0x4A, 90, 0x1D, 0x56, 66, 0), decoded.end,
        )
        assertArrayEquals(byteArrayOf(0x1B, 0x4A, -1), receiptEnd(255, false))
        assertArrayEquals(byteArrayOf(0x1B, 0x4A, -1, 0x1B, 0x4A, 1), receiptEnd(256, false))
    }

    @Test fun `a width that is not a multiple of 8 is refused`() {
        val service = PrintService()
        assertThrows(IllegalArgumentException::class.java) {
            service.print(MonoBitmap(380, 10), 1, 0, false) { FakeTransport() }
        }
        assertEquals(PrintState.Idle, service.state.value)
    }
}
