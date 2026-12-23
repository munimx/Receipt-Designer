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

    /** [partlyPrinted] is true if any image data may have reached the printer. */
    data class Failed(val error: PrintError, val partlyPrinted: Boolean) : PrintState
}

/** Create once in the Application, so that a job outlives the screen that started it. */
class PrintService(dispatcher: CoroutineDispatcher = Dispatchers.IO) {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val _state = MutableStateFlow<PrintState>(PrintState.Idle)
    val state: StateFlow<PrintState> = _state.asStateFlow()

    /**
     * Starts a job and returns at once; false if one is already running. [endFeed] is in dots.
     * Feed and cut follow every copy. A failed job is never retried.
     */
    fun print(
        bitmap: MonoBitmap,
        copies: Int,
        endFeed: Int,
        autoCut: Boolean,
        openTransport: () -> PrinterTransport,
    ): Boolean {
        require(copies >= 1)
        val strips = imageStrips(bitmap)
        val end = receiptEnd(endFeed, autoCut)
        val previous = _state.getAndUpdate { it as? PrintState.Sending ?: PrintState.Sending(1, copies) }
        if (previous is PrintState.Sending) return false
        scope.launch { _state.value = run(strips, copies, end, endMillis(endFeed, autoCut), openTransport) }
        return true
    }

    /** Clears a finished job's result once the user has seen it. */
    fun dismiss() = _state.update { it as? PrintState.Sending ?: PrintState.Idle }

    private suspend fun run(
        strips: Sequence<ByteArray>,
        copies: Int,
        end: ByteArray,
        endMillis: Long,
        openTransport: () -> PrinterTransport,
    ): PrintState {
        var imageBytes = 0L
        try {
            val transport = openTransport()
            try {
                transport.connect()
                transport.send(EscPosPrinterCommands.RESET_PRINTER)
                for (copy in 1..copies) {
                    if (copy > 1) delay(endMillis)
                    _state.value = PrintState.Sending(copy, copies)
                    for (strip in strips) {
                        // Counted first: a send that fails may still have delivered some of its rows.
                        imageBytes += strip.size
                        transport.send(strip)
                    }
                    if (end.isNotEmpty()) transport.send(end)
                }
                delay(drainMillis(imageBytes))
            } finally {
                transport.close()
            }
            return PrintState.Sent
        } catch (e: PrintException) {
            return PrintState.Failed(e.error, partlyPrinted = e.partlyPrinted || imageBytes > 0)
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
