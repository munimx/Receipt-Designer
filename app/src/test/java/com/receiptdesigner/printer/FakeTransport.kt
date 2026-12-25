package com.receiptdesigner.printer

/** Records what a printer would receive. Fails at connect, or at the send after [failAfterSends] good ones. */
class FakeTransport(
    private val connectError: PrintError? = null,
    private val failAfterSends: Int = Int.MAX_VALUE,
    private val onSend: () -> Unit = {},
    private val onClose: () -> Unit = {},
    /** Bytes the printer has answered since it was last asked. */
    private val onReceived: () -> Int = { 0 },
) : PrinterTransport {
    val sent = mutableListOf<ByteArray>()
    var connects = 0
    var closes = 0

    override fun connect() {
        connects++
        connectError?.let { throw PrintException(it) }
    }

    override fun send(bytes: ByteArray) {
        onSend()
        if (sent.size == failAfterSends) throw PrintException(PrintError.CONNECTION_LOST)
        sent += bytes
    }

    override fun received() = onReceived()

    override fun close() {
        closes++
        onClose()
    }
}
