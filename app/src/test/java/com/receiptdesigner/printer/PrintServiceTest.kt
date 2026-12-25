package com.receiptdesigner.printer

import java.util.concurrent.CountDownLatch
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class PrintServiceTest {
    private val receipt = noise(384, 600) // three strips

    private fun TestScope.service() = PrintService(StandardTestDispatcher(testScheduler))

    private fun failure(transport: FakeTransport): PrintState {
        lateinit var state: PrintState
        runTest {
            val service = service()
            service.print(receipt, 2, 100, true) { transport }
            advanceUntilIdle()
            state = service.state.value
        }
        assertEquals("no retry", 1, transport.connects)
        assertEquals("closed", 1, transport.closes)
        return state
    }

    @Test fun `failing to connect prints nothing`() {
        for (error in PrintError.entries) {
            val transport = FakeTransport(connectError = error)
            assertEquals(PrintState.Failed(error, partlyPrinted = false), failure(transport))
            assertEquals(0, transport.sent.size)
        }
    }

    @Test fun `losing the printer before the image is not a partial print`() =
        assertEquals(
            PrintState.Failed(PrintError.CONNECTION_LOST, partlyPrinted = false),
            failure(FakeTransport(failAfterSends = 0)),
        )

    @Test fun `losing the printer from the first strip on is a partial print and is not retried`() {
        for (sends in 1..9) {
            val transport = FakeTransport(failAfterSends = sends)
            // One reset, then three strips and the end of the receipt for each copy.
            val complete = if (sends >= 5) 1 else 0
            assertEquals(PrintState.Failed(PrintError.CONNECTION_LOST, partlyPrinted = true, complete), failure(transport))
            assertEquals(sends, transport.sent.size)
        }
    }

    @Test fun `every copy is complete, on one connection with one reset`() = runTest {
        val service = service()
        val states = mutableListOf<PrintState>()
        val transport = FakeTransport(onSend = { states += service.state.value })
        service.print(receipt, 2, 10, true) { transport }
        advanceUntilIdle()
        val copy = imageStrips(receipt).toList() + receiptEnd(10, true)
        val expected = listOf(byteArrayOf(0x1B, 0x40)) + copy + copy + byteArrayOf(0)
        assertArrayEquals(expected.reduce(ByteArray::plus), transport.sent.reduce(ByteArray::plus))
        assertEquals(List(5) { PrintState.Sending(1, 2) } + List(5) { PrintState.Sending(2, 2) }, states)
        assertEquals(PrintState.Sent, service.state.value)
        assertEquals(1, transport.connects)
        assertEquals(1, transport.closes)
    }

    @Test fun `the connection stays open long enough to drain, and the job is not sent before that`() = runTest {
        val service = service()
        var lastStrip = 0L
        var sends = 0
        var closed = 0L
        val transport = FakeTransport(
            onSend = { if (++sends <= 4) lastStrip = currentTime },
            onClose = {
                closed = currentTime
                assertEquals(PrintState.Sending(1, 1), service.state.value)
            },
        )
        service.print(receipt, 1, 0, false) { transport }
        advanceUntilIdle()
        assertEquals(PrintState.Sent, service.state.value)
        // 600 rows of 48 bytes: the time 115200 baud needs beyond the transport's own pacing.
        val bytes = 600 * 48
        assertTrue(closed - lastStrip >= bytes / 11.52 - bytes / 16.0)
    }

    @Test fun `many short copies leave the printer time to feed and cut each one`() = runTest {
        val service = service()
        var closed = 0L
        val transport = FakeTransport(onClose = { closed = currentTime })
        service.print(noise(576, 100), 20, 80, true) { transport }
        advanceUntilIdle()
        assertEquals(PrintState.Sent, service.state.value)
        // 115200 baud, 400 dots/s of feed and 1 s per cut; the transport itself paces 16 bytes per ms.
        val bytes = 20 * 100 * 72
        val needed = bytes / 11.52 + 19 * (80 / 0.4 + 1_000)
        val open = bytes / 16.0 + closed
        assertTrue("open for $open ms, needs $needed ms", open >= needed)
    }

    @Test fun `only one of many simultaneous requests is accepted`() {
        repeat(300) {
            val gate = CountDownLatch(1)
            val service = PrintService()
            val accepted = AtomicInteger()
            val opened = AtomicInteger()
            val barrier = CyclicBarrier(8)
            List(8) {
                thread {
                    barrier.await()
                    val ok = service.print(receipt, 1, 0, false) {
                        opened.incrementAndGet()
                        gate.await()
                        FakeTransport(connectError = PrintError.UNREACHABLE)
                    }
                    if (ok) accepted.incrementAndGet()
                }
            }.forEach { it.join() }
            gate.countDown()
            runBlocking { withTimeout(10_000) { service.state.first { it is PrintState.Failed } } }
            assertEquals(1, accepted.get())
            assertEquals(1, opened.get())
        }
    }

    @Test fun `print returns at once and works on another thread`() {
        val gate = CountDownLatch(1)
        val service = PrintService()
        var worker: Thread? = null
        assertTrue(
            service.print(receipt, 1, 0, false) {
                worker = Thread.currentThread()
                gate.await()
                FakeTransport(connectError = PrintError.UNREACHABLE)
            },
        )
        assertEquals(PrintState.Sending(1, 1), service.state.value)
        gate.countDown()
        runBlocking { withTimeout(10_000) { service.state.first { it is PrintState.Failed } } }
        assertNotEquals(Thread.currentThread(), worker)
    }

    @Test fun `a running job refuses another and cannot be dismissed, a finished one allows both`() = runTest {
        val service = service()
        assertTrue(service.print(receipt, 1, 0, false) { FakeTransport(failAfterSends = 2) })
        assertFalse(service.print(receipt, 3, 0, false) { throw AssertionError("opened") })
        service.dismiss()
        assertEquals(PrintState.Sending(1, 1), service.state.value)
        advanceUntilIdle()
        assertTrue(service.print(receipt, 1, 0, false) { FakeTransport() })
        advanceUntilIdle()
        assertEquals(PrintState.Sent, service.state.value)
        service.dismiss()
        assertEquals(PrintState.Idle, service.state.value)
    }

    @Test fun `a connection lost while the printer still works on the end is not reported as sent`() {
        // Reset, three strips, the end; then the byte that checks the connection.
        val transport = FakeTransport(failAfterSends = 5)
        runTest {
            val service = service()
            service.print(receipt, 1, 100, true) { transport }
            advanceUntilIdle()
            assertEquals(PrintState.Failed(PrintError.CONNECTION_LOST, partlyPrinted = true), service.state.value)
        }
    }

    private val step = byteArrayOf(0x1B, 0x4A, 8)
    private val ask = byteArrayOf(0x1D, 0x72, 1)
    private fun FakeTransport.steps() = sent.count { it.take(3) == step.toList() }

    @Test fun `feeding moves paper from connecting until it is let go, and keeps the last result`() = runTest {
        val service = service()
        service.print(receipt, 1, 0, false, "Receipt") { FakeTransport() }
        advanceUntilIdle()
        val transport = FakeTransport()
        assertTrue(service.feed("Feed") { transport })
        assertEquals(PrintState.Feeding(PrintState.Sent), service.state.value)
        assertTrue(service.state.value.receiptIsOut)
        advanceTimeBy(500 + 810) // it does not answer the first question
        assertEquals(PrintState.Feeding(PrintState.Sent, moving = true), service.state.value)
        assertFalse(service.print(receipt, 1, 0, false) { throw AssertionError("opened") })
        assertFalse(service.feed("Feed") { throw AssertionError("opened") })
        service.stopFeeding()
        advanceUntilIdle()
        assertEquals(11, transport.steps())
        assertEquals(byteArrayOf(0x1B, 0x40).toList() + ask.toList(), transport.sent[0].toList())
        assertArrayEquals("wipes what a printer took for text", byteArrayOf(0x1B, 0x40), transport.sent[1])
        assertTrue("not asked again", transport.sent.drop(2).all { it.contentEquals(step) })
        assertEquals(1, transport.closes)
        assertEquals(PrintState.Sent, service.state.value)
        assertEquals("Receipt", service.label)

        // Let go before it was connected: nothing moves. Dismissed meanwhile: the old result does not return.
        val late = FakeTransport()
        service.feed("Feed") { late }
        service.stopFeeding()
        service.dismiss()
        advanceUntilIdle()
        assertEquals(0, late.sent.size)
        assertEquals(PrintState.Idle, service.state.value)
    }

    @Test fun `a printer that answers gets a step only when it is done with the one before`() = runTest {
        val service = service()
        var answerAt = Long.MAX_VALUE
        var slow = 0L
        val transport = FakeTransport(
            onSend = { answerAt = currentTime + slow },
            onReceived = { if (currentTime >= answerAt) 1.also { answerAt = Long.MAX_VALUE } else 0 },
        )
        service.prepare("A") { transport }
        advanceTimeBy(100)
        slow = 300
        service.feed("Feed", "A") { throw AssertionError("connected again") }
        runCurrent()
        assertEquals("at once", 1, transport.steps())
        advanceTimeBy(290)
        assertEquals("the printer is still busy", 1, transport.steps())
        advanceTimeBy(100)
        assertEquals(2, transport.steps())
        service.stopFeeding()
        advanceTimeBy(1_500)
        assertEquals("nothing after letting go", 2, transport.steps())
        assertEquals("still connected", 0, transport.closes)
        service.release()
        advanceUntilIdle()
        assertEquals(1, transport.closes)
    }

    @Test fun `a connection made ahead serves every job until it is released`() = runTest {
        val service = service()
        val transport = FakeTransport(onReceived = { 1 })
        service.prepare("A") { transport }
        service.prepare("A") { throw AssertionError("twice") }
        advanceTimeBy(600)
        repeat(3) { // pressing again within a second must not be cut off by the hold before
            service.feed("Feed", "A") { throw AssertionError("connected again") }
            runCurrent()
            assertEquals(PrintState.Feeding(PrintState.Idle, moving = true), service.state.value)
            advanceTimeBy(400)
            service.stopFeeding()
            advanceTimeBy(100)
        }
        advanceTimeBy(2_000)
        assertEquals(0, transport.closes)
        service.print(receipt, 1, 0, false, "Test", "A") { throw AssertionError("connected again") }
        runCurrent()
        service.release()
        assertEquals("the job is finished first", 0, transport.closes)
        advanceUntilIdle()
        assertEquals(PrintState.Sent, service.state.value)
        assertEquals(1, transport.closes)
    }

    @Test fun `a receipt is not sent to a printer that may be gone`() = runTest {
        val service = service()
        val old = FakeTransport() // takes everything, answers nothing
        val refused = FakeTransport(connectError = PrintError.UNREACHABLE)
        val fresh = FakeTransport()
        val printers = ArrayDeque(listOf(old, refused, fresh))
        service.prepare("A") { printers.removeFirst() }
        advanceTimeBy(600)
        val before = old.sent.size
        service.print(receipt, 1, 0, false, "Test", "A") { printers.removeFirst() }
        advanceTimeBy(10_000)
        assertEquals(PrintState.Sent, service.state.value)
        assertEquals(before, old.sent.size)
        assertEquals(1, old.closes)
        assertTrue(fresh.sent.size >= 4)
        service.release()
        advanceUntilIdle()
        assertEquals(1, fresh.closes)
    }

    @Test fun `without paper the steps do not pile up, and answers count again later`() = runTest {
        val service = service()
        var answers = true
        val transport = FakeTransport(onReceived = { if (answers) 1 else 0 })
        service.prepare("A") { transport }
        advanceTimeBy(600)
        answers = false
        service.feed("Feed", "A") { throw AssertionError("connected again") }
        advanceTimeBy(5_000)
        assertTrue("${transport.steps()}", transport.steps() in 4..5)
        service.stopFeeding()
        advanceTimeBy(100)
        assertEquals("stops at once", PrintState.Idle, service.state.value)
        answers = true
        val before = transport.steps()
        service.feed("Feed", "A") { throw AssertionError("connected again") }
        advanceTimeBy(810)
        service.stopFeeding()
        advanceTimeBy(100)
        assertEquals(11, transport.steps() - before)
        service.release()
        advanceUntilIdle()
    }

    @Test fun `letting go while connecting is not an error`() = runTest {
        val service = service()
        val transport = FakeTransport()
        service.feed("Feed") { transport.also { service.stopFeeding() } }
        advanceUntilIdle()
        assertEquals(PrintState.Idle, service.state.value)
        assertEquals("nothing sent", 0, transport.sent.size)
        assertEquals(1, transport.closes)
    }

    @Test fun `a waiting connection that is stuck does not block the app`() {
        val stuck = CountDownLatch(1)
        val closed = CountDownLatch(1)
        val service = PrintService()
        service.prepare("A") {
            object : PrinterTransport {
                override fun connect() = Unit
                override fun send(bytes: ByteArray) {
                    stuck.countDown()
                    closed.await()
                    throw PrintException(PrintError.CONNECTION_LOST)
                }
                override fun close() = closed.countDown()
            }
        }
        stuck.await()
        service.feed("Feed", "A") { FakeTransport() }
        service.stopFeeding()
        runBlocking { withTimeout(10_000) { service.state.first { !it.busy } } }
        service.release()
    }

    @Test fun `another printer gets its own connection`() = runTest {
        val service = service()
        val a = FakeTransport()
        val b = FakeTransport(onSend = { assertEquals("one at a time", 1, a.closes) })
        service.prepare("A") { a }
        advanceTimeBy(600)
        service.feed("Feed", "B") { b }
        advanceTimeBy(600)
        service.stopFeeding()
        advanceTimeBy(100)
        assertTrue(b.steps() > 0)
        assertEquals(0, a.steps())
        assertEquals(1, b.closes)
        service.release()
        advanceUntilIdle()
    }

    @Test fun `a printer that is off is tried again quietly, and a lost one is reconnected on a press`() = runTest {
        val service = service()
        val off = FakeTransport(connectError = PrintError.UNREACHABLE)
        val lost = FakeTransport(failAfterSends = 2)
        val back = FakeTransport()
        val printers = ArrayDeque(listOf(off, lost, back))
        service.prepare("A") { printers.removeFirst() }
        advanceTimeBy(4_000)
        assertEquals(PrintState.Idle, service.state.value)
        assertEquals(1, off.closes)
        advanceTimeBy(1_600)
        assertEquals(1, lost.connects)
        service.feed("Feed", "A") { printers.removeFirst() }
        advanceTimeBy(700)
        service.stopFeeding()
        advanceTimeBy(100)
        assertEquals(PrintState.Idle, service.state.value)
        assertEquals(1, lost.closes)
        assertTrue(back.steps() > 0)
        service.release()
        advanceUntilIdle()
        assertEquals(1, back.closes)
    }

    @Test fun `a printer released while it connects is closed`() {
        val connecting = CountDownLatch(1)
        val closed = CountDownLatch(1)
        val service = PrintService()
        service.prepare("A") {
            object : PrinterTransport {
                override fun connect() {
                    connecting.countDown()
                    closed.await()
                }
                override fun send(bytes: ByteArray) = throw AssertionError("released")
                override fun close() = closed.countDown()
            }
        }
        connecting.await()
        service.release()
        val next = FakeTransport()
        service.print(receipt, 1, 0, false, "Test", "A") { next }
        val end = runBlocking { withTimeout(10_000) { service.state.first { !it.busy } } }
        assertEquals(PrintState.Sent, end)
        assertEquals(1, next.closes)
    }

    @Test fun `letting go ends a feed that the printer no longer takes`() {
        val stuck = CountDownLatch(1)
        val closed = CountDownLatch(1)
        val service = PrintService()
        service.feed("Feed") {
            object : PrinterTransport {
                override fun connect() = Unit
                override fun send(bytes: ByteArray) {
                    stuck.countDown()
                    closed.await()
                    throw PrintException(PrintError.CONNECTION_LOST)
                }
                override fun close() = closed.countDown()
            }
        }
        stuck.await()
        service.stopFeeding()
        val end = runBlocking { withTimeout(10_000) { service.state.first { !it.busy } } }
        assertEquals(PrintState.Failed(PrintError.CONNECTION_LOST, partlyPrinted = false), end)
    }

    @Test fun `losing the printer while feeding is reported and not a partial print`() = runTest {
        val service = service()
        val transport = FakeTransport(failAfterSends = 3)
        service.feed("Feed") { transport }
        advanceUntilIdle()
        assertEquals(PrintState.Failed(PrintError.CONNECTION_LOST, partlyPrinted = false), service.state.value)
        assertEquals("Feed", service.label)
        assertEquals(1, transport.closes)
        assertFalse("the feed is over", service.state.value.busy)
    }

    @Test fun `a job can be stopped before and between copies`() = runTest {
        val service = service()
        service.cancel() // nothing runs yet
        service.print(receipt, 2, 100, true, "Test") { FakeTransport() }
        service.cancel()
        advanceUntilIdle()
        assertEquals(PrintState.Failed(PrintError.CANCELLED, partlyPrinted = false), service.state.value)

        var sends = 0
        service.print(receipt, 2, 100, true, "Test") { FakeTransport(onSend = { if (++sends == 5) service.cancel() }) }
        advanceUntilIdle()
        assertEquals(PrintState.Failed(PrintError.CANCELLED, partlyPrinted = true), service.state.value)
        assertEquals("Test", service.label)

        assertTrue(service.print(receipt, 1, 0, false) { FakeTransport() })
        advanceUntilIdle()
        assertEquals("the next job starts afresh", PrintState.Sent, service.state.value)
    }
}
