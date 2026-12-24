package com.receiptdesigner.printer

import com.dantsu.escposprinter.EscPosPrinterCommands
import com.receiptdesigner.render.MonoBitmap
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface PrintState {
    data object Idle : PrintState
    data class Sending(val copy: Int, val copies: Int) : PrintState
    data object Sent : PrintState

    /** Paper moves by hand; [moving] once connected. [before] is the last job's result, which stays valid. */
    data class Feeding(val before: PrintState, val moving: Boolean = false) : PrintState

    /**
     * [partlyPrinted] is true if any image data may have reached the printer. [completeCopies] were
     * sent whole before the one that failed.
     */
    data class Failed(val error: PrintError, val partlyPrinted: Boolean, val completeCopies: Int = 0) : PrintState
}

/** True once the customer can hold a complete copy, so that its number must not be used again. */
val PrintState.receiptIsOut: Boolean
    get() = when (this) {
        PrintState.Idle -> false
        is PrintState.Sending -> copy > 1
        PrintState.Sent -> true
        is PrintState.Failed -> completeCopies > 0
        is PrintState.Feeding -> before.receiptIsOut
    }

/** The printer is in use, so nothing else can start. */
val PrintState.busy: Boolean get() = this is PrintState.Sending || this is PrintState.Feeding

/** The print job to tell the user about. */
val PrintState.job: PrintState get() = if (this is PrintState.Feeding) before else this

/**
 * 2 mm at a time, at 25 mm/s. Slower than any printer feeds, so that no steps pile up in it and the paper
 * stops when the finger lifts.
 */
private val FEED_STEP = receiptEnd(endFeed = 16, autoCut = false)
private const val FEED_STEP_MILLIS = 80L

/** Create once in the Application, so that a job outlives the screen that started it. */
class PrintService(dispatcher: CoroutineDispatcher = Dispatchers.IO) {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val _state = MutableStateFlow<PrintState>(PrintState.Idle)
    val state: StateFlow<PrintState> = _state.asStateFlow()

    /** What the job in [state] prints, for the user. */
    @Volatile var label = ""
        private set

    @Volatile private var transport: PrinterTransport? = null
    @Volatile private var cancelled = false
    @Volatile private var held = false
    @Volatile private var feedTransport: PrinterTransport? = null

    /**
     * Starts a job and returns at once; false if one is already running. [endFeed] is in dots.
     * Feed and cut follow every copy. A failed job is never retried.
     */
    fun print(
        bitmap: MonoBitmap,
        copies: Int,
        endFeed: Int,
        autoCut: Boolean,
        label: String = "",
        openTransport: () -> PrinterTransport,
    ): Boolean {
        require(copies >= 1)
        val strips = imageStrips(bitmap)
        val end = receiptEnd(endFeed, autoCut)
        val previous = _state.getAndUpdate { if (it.busy) it else PrintState.Sending(1, copies) }
        if (previous.busy) return false
        this.label = label
        cancelled = false
        scope.launch { _state.value = run(strips, copies, end, endMillis(endFeed, autoCut), openTransport) }
        return true
    }

    /** Clears a finished job's result once the user has seen it. */
    fun dismiss() = _state.update {
        when (it) {
            is PrintState.Sending -> it
            is PrintState.Feeding -> it.copy(before = PrintState.Idle)
            else -> PrintState.Idle
        }
    }

    /**
     * Moves paper until [stopFeeding]; false if the printer is in use. Success leaves the last job's result
     * in place, a failure replaces it and is shown under [label].
     */
    fun feed(label: String, openTransport: () -> PrinterTransport): Boolean {
        val previous = _state.getAndUpdate { if (it.busy) it else PrintState.Feeding(it) }
        if (previous.busy) return false
        held = true
        scope.launch {
            val error = runFeed(openTransport)
            if (error != null) this@PrintService.label = label
            _state.update { if (error == null) it.job else PrintState.Failed(error, partlyPrinted = false) }
        }
        return true
    }

    /** A printer that is out of paper may never take the last step, so the connection is closed after a second. */
    fun stopFeeding() {
        held = false
        val feeding = feedTransport ?: return
        scope.launch {
            delay(1_000)
            if (feedTransport === feeding) feeding.close()
        }
    }

    private suspend fun runFeed(openTransport: () -> PrinterTransport): PrintError? {
        try {
            val transport = openTransport()
            try {
                transport.connect()
                feedTransport = transport
                if (held) _state.update { (it as PrintState.Feeding).copy(moving = true) }
                while (held) {
                    transport.send(FEED_STEP)
                    delay(FEED_STEP_MILLIS)
                }
            } finally {
                feedTransport = null
                transport.close()
            }
            return null
        } catch (e: PrintException) {
            return e.error
        }
    }

    /**
     * Ends the running job, which then fails with [PrintError.CANCELLED]. The only way out when a printer
     * stops reading, because Android waits for it without a limit.
     */
    fun cancel() {
        if (_state.value !is PrintState.Sending) return
        cancelled = true
        val stuck = transport
        scope.launch { stuck?.close() }
    }

    private suspend fun run(
        strips: Sequence<ByteArray>,
        copies: Int,
        end: ByteArray,
        endMillis: Long,
        openTransport: () -> PrinterTransport,
    ): PrintState {
        var imageBytes = 0L
        var completeCopies = 0
        fun checkCancelled() { if (cancelled) throw PrintException(PrintError.CANCELLED) }
        try {
            val transport = openTransport().also { transport = it }
            try {
                checkCancelled()
                transport.connect()
                checkCancelled()
                transport.send(EscPosPrinterCommands.RESET_PRINTER)
                for (copy in 1..copies) {
                    if (copy > 1) delay(endMillis)
                    checkCancelled()
                    completeCopies = copy - 1
                    _state.value = PrintState.Sending(copy, copies)
                    for (strip in strips) {
                        // Counted first: a send that fails may still have delivered some of its rows.
                        imageBytes += strip.size
                        transport.send(strip)
                    }
                    if (end.isNotEmpty()) transport.send(end)
                }
                delay(drainMillis(imageBytes))
                // Printers ignore a zero byte, but sending it fails if the connection was lost meanwhile.
                transport.send(byteArrayOf(0))
            } finally {
                this.transport = null
                transport.close()
            }
            return PrintState.Sent
        } catch (e: PrintException) {
            val error = if (cancelled) PrintError.CANCELLED else e.error
            return PrintState.Failed(error, partlyPrinted = e.partlyPrinted || imageBytes > 0, completeCopies)
        }
    }
}

/**
 * Feed and cut are a few bytes but take real time. Unless each copy waits for them, the backlog of many
 * short copies outgrows [drainMillis] and the last ones are dropped.
 * shortcut: assumes 50 mm/s feed (400 dots/s) and a 1 s cut, raise them if a slower printer loses copies.
 */
internal fun endMillis(endFeed: Int, autoCut: Boolean): Long = endFeed * 5L / 2 + if (autoCut) 1_000 else 0

/**
 * Closing the socket drops what Android still holds, and flush() does not wait for it. The transport
 * has paced the data at 16 bytes per ms; this adds the difference to 11.5 per ms, plus a second.
 * shortcut: assumes the printer takes at least 11.5 KB/s (115200 baud), raise it if a slow one loses the end.
 */
internal fun drainMillis(imageBytes: Long): Long = 1_000 + imageBytes / 40
