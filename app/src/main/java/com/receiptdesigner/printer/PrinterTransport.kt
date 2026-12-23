package com.receiptdesigner.printer

/** A connection that takes raw ESC/POS bytes. All calls block; never call from the main thread. */
interface PrinterTransport {
    /** Throws [PrintException]. */
    fun connect()

    /** Sends all of [bytes] before returning. Throws [PrintException]. */
    fun send(bytes: ByteArray)

    /** Never throws. */
    fun close()
}

enum class PrintError { BLUETOOTH_OFF, NO_PERMISSION, NO_PRINTER, UNREACHABLE, CONNECTION_LOST }

/** [partlyPrinted] is true once any image data was sent; such a job is never retried automatically. */
class PrintException(val error: PrintError, val partlyPrinted: Boolean = false, cause: Throwable? = null) :
    Exception(error.name, cause)
