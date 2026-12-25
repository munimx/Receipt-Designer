package com.receiptdesigner.printer

import com.dantsu.escposprinter.EscPosPrinterCommands
import com.receiptdesigner.render.MonoBitmap
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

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
 * 1 mm at a time, at no more than 12.5 mm/s. What was sent cannot be taken back, so the paper runs on after the
 * finger lifts by whatever the printer still has to do. At 25 mm/s a real printer fell behind.
 * shortcut: a printer that never answers [ASK_STATUS] is assumed to keep up, slow this down if one runs on.
 */
private val FEED_STEP = receiptEnd(endFeed = 8, autoCut = false)
private const val FEED_STEP_MILLIS = 80L

/** GS r 1: the printer sends one byte when it gets to this command, so a slow one is not sent more steps. */
private val ASK_STATUS = byteArrayOf(0x1D, 0x72, 1)
private const val PROBE_MILLIS = 500L
private const val ANSWER_MILLIS = 1_000L
private const val POLL_MILLIS = 5L

/** How often a waiting connection is used, so that Bluetooth does not doze off and a loss is noticed. */
private const val KEEP_AWAKE_MILLIS = 2_000L
private const val RETRY_MILLIS = 5_000L

/** Printers need a moment between two connections. */
private const val RECONNECT_MILLIS = 500L

/** Create once in the Application, so that a job outlives the screen that started it. */
class PrintService(dispatcher: CoroutineDispatcher = Dispatchers.IO) {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val _state = MutableStateFlow<PrintState>(PrintState.Idle)
    val state: StateFlow<PrintState> = _state.asStateFlow()

    /** What the job in [state] prints, for the user. */
    @Volatile var label = ""
        private set

    /** An open connection. [answers] tells whether the printer reports its status, null until it was asked. */
    private class Link(val address: String, val transport: PrinterTransport, @Volatile var answers: Boolean? = null)

    /** Held while the printer is connected to or written to. */
    private val lock = Mutex()
    @Volatile private var link: Link? = null
    /** The printer to stay connected to between jobs, so that feeding starts at once. */
    @Volatile private var wanted: String? = null
    private var warming: Job? = null
    @Volatile private var closing: Job? = null

    @Volatile private var transport: PrinterTransport? = null
    @Volatile private var cancelled = false
    @Volatile private var held = false
    private var feeding: Job? = null
    @Volatile private var feedTransport: PrinterTransport? = null

    /**
     * Starts a job and returns at once; false if one is already running. [endFeed] is in dots.
     * Feed and cut follow every copy. A failed job is never retried. [address] tells whether a connection that
     * is open already leads to the same printer.
     */
    fun print(
        bitmap: MonoBitmap,
        copies: Int,
        endFeed: Int,
        autoCut: Boolean,
        label: String = "",
        address: String = "",
        openTransport: () -> PrinterTransport,
    ): Boolean {
        require(copies >= 1)
        val strips = imageStrips(bitmap)
        val end = receiptEnd(endFeed, autoCut)
        val previous = _state.getAndUpdate { if (it.busy) it else PrintState.Sending(1, copies) }
        if (previous.busy) return false
        this.label = label
        cancelled = false
        scope.launch { _state.value = run(strips, copies, end, endMillis(endFeed, autoCut), address, openTransport) }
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
    fun feed(label: String, address: String = "", openTransport: () -> PrinterTransport): Boolean {
        val previous = _state.getAndUpdate { if (it.busy) it else PrintState.Feeding(it) }
        if (previous.busy) return false
        held = true
        feeding = scope.launch {
            val error = runFeed(address, openTransport)
            if (error != null) this@PrintService.label = label
            _state.update { if (error == null) it.job else PrintState.Failed(error, partlyPrinted = false) }
        }
        return true
    }

    /** A printer that is out of paper may never take the last step, so the connection is closed after a second. */
    fun stopFeeding() {
        held = false
        val stopping = feeding ?: return
        scope.launch {
            delay(1_000)
            // Not the next hold, which may use the same connection.
            if (stopping.isActive) (feedTransport ?: link?.transport)?.close()
        }
    }

    /**
     * Connects to a printer ahead of time and stays connected until [release]. Failures are not reported: a job
     * that finds no connection opens its own, and says what is wrong.
     */
    fun prepare(address: String, openTransport: () -> PrinterTransport) {
        if (wanted == address) return
        release()
        wanted = address
        warming = scope.launch {
            while (true) {
                var ready = true
                // A running job keeps the connection awake by itself.
                if (lock.tryLock()) try {
                    val link = connected(address, openTransport)
                    if (link.answers == null) probe(link) else link.transport.send(EscPosPrinterCommands.RESET_PRINTER)
                } catch (_: PrintException) {
                    ready = false
                    drop()
                } finally {
                    // Released at a moment when there was nothing to close yet.
                    if (wanted != address && !_state.value.busy) drop()
                    lock.unlock()
                }
                delay(if (ready) KEEP_AWAKE_MILLIS else RETRY_MILLIS)
            }
        }
    }

    /** Lets go of the printer, so that another phone can use it. A running job is finished first. */
    fun release() {
        wanted = null
        warming?.cancel()
        warming = null
        if (_state.value.busy) {
            // The job may already have decided to keep the connection.
            scope.launch { lock.withLock { if (wanted == null) drop() } }
            return
        }
        val open = transport ?: return
        link = null
        transport = null
        closing = scope.launch { open.close() }
    }

    /** The open connection if it leads to [address], or a new one. */
    private suspend fun connected(address: String, openTransport: () -> PrinterTransport): Link {
        link?.let { if (it.address == address) return it }
        drop()
        closing?.join() // most printers take only one connection at a time
        val opened = openTransport().also { transport = it }
        opened.connect()
        if (transport !== opened) { // released meanwhile
            opened.close()
            throw PrintException(PrintError.CONNECTION_LOST)
        }
        return Link(address, opened).also { link = it }
    }

    private fun drop() {
        val open = transport
        link = null
        transport = null
        open?.close()
    }

    /** ESC @ also wipes the letter that a printer without this command would otherwise print. */
    private suspend fun probe(link: Link) {
        link.transport.received()
        link.transport.send(EscPosPrinterCommands.RESET_PRINTER + ASK_STATUS)
        link.answers = answered(link, PROBE_MILLIS)
        link.transport.send(EscPosPrinterCommands.RESET_PRINTER)
    }

    /**
     * Android takes data for seconds after a printer went away, and a receipt lost like that would count as sent.
     * So a connection that waited is only printed on if the printer answers.
     */
    private suspend fun alive(): Boolean = try {
        val link = link
        link?.answers == true && run {
            link.transport.received()
            link.transport.send(ASK_STATUS)
            answered(link, PROBE_MILLIS)
        }
    } catch (_: PrintException) {
        false
    }

    private suspend fun answered(link: Link, within: Long, waiting: () -> Boolean = { true }): Boolean {
        repeat((within / POLL_MILLIS).toInt()) {
            if (!waiting()) return false
            if (link.transport.received() > 0) return true
            delay(POLL_MILLIS)
        }
        return false
    }

    private suspend fun runFeed(address: String, openTransport: () -> PrinterTransport): PrintError? = lock.withLock {
        try {
            val reused = link
            while (held) {
                val link = connected(address, openTransport)
                feedTransport = link.transport
                try {
                    if (held && link.answers == null) probe(link)
                    if (held) step(link)
                } catch (e: PrintException) {
                    // The printer was switched off and on while the connection waited.
                    if (link !== reused || !held) throw e
                    drop()
                }
            }
            if (wanted != address) drop()
            null
        } catch (e: PrintException) {
            drop()
            e.error
        } finally {
            feedTransport = null
        }
    }

    private suspend fun step(link: Link) {
        _state.update { if (it is PrintState.Feeding) it.copy(moving = true) else it }
        // A late answer must not count for this step, but it shows that the printer does answer.
        if (link.transport.received() > 0) link.answers = true
        val asks = link.answers == true
        link.transport.send(if (asks) FEED_STEP + ASK_STATUS else FEED_STEP)
        delay(FEED_STEP_MILLIS)
        // Without an answer, as when the paper is out, steps go on so slowly that they cannot pile up.
        if (asks) answered(link, ANSWER_MILLIS) { held }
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
        address: String,
        openTransport: () -> PrinterTransport,
    ): PrintState {
        var imageBytes = 0L
        var completeCopies = 0
        fun checkCancelled() { if (cancelled) throw PrintException(PrintError.CANCELLED) }
        return lock.withLock {
            try {
                checkCancelled()
                val again = link != null && !alive()
                if (again) {
                    drop()
                    delay(RECONNECT_MILLIS)
                }
                checkCancelled()
                val transport = try {
                    connected(address, openTransport).transport
                } catch (e: PrintException) {
                    if (!again || cancelled || e.error != PrintError.UNREACHABLE) throw e
                    // The printer may not have noticed yet that the connection before has ended.
                    drop()
                    delay(2 * RECONNECT_MILLIS)
                    checkCancelled()
                    connected(address, openTransport).transport
                }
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
                if (wanted != address) drop()
                PrintState.Sent
            } catch (e: PrintException) {
                drop()
                val error = if (cancelled) PrintError.CANCELLED else e.error
                PrintState.Failed(error, partlyPrinted = e.partlyPrinted || imageBytes > 0, completeCopies)
            }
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
