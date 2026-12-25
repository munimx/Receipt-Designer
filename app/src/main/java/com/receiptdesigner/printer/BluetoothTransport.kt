package com.receiptdesigner.printer

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.dantsu.escposprinter.connection.DeviceConnection
import java.io.IOException
import java.util.UUID

data class PairedPrinter(val name: String, val address: String)

sealed interface PairedPrinters {
    /** Every paired device that can speak classic Bluetooth, likely printers first. */
    data class Found(val printers: List<PairedPrinter>) : PairedPrinters
    data object BluetoothOff : PairedPrinters
    data object NoPermission : PairedPrinters
    data object NoAdapter : PairedPrinters
}

private fun adapter(context: Context): BluetoothAdapter? =
    context.getSystemService(BluetoothManager::class.java)?.adapter

// Permission comes before the off check because asking the user to turn Bluetooth on also needs it.
@SuppressLint("MissingPermission")
fun pairedPrinters(context: Context): PairedPrinters {
    val adapter = adapter(context) ?: return PairedPrinters.NoAdapter
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
        context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
    ) return PairedPrinters.NoPermission
    if (!adapter.isEnabled) return PairedPrinters.BluetoothOff
    return try {
        PairedPrinters.Found(
            adapter.bondedDevices.orEmpty()
                .filter { it.type != BluetoothDevice.DEVICE_TYPE_LE }
                .sortedWith(compareBy({ !it.looksLikePrinter() }, { it.name ?: it.address }))
                .map { PairedPrinter(it.name ?: it.address, it.address) },
        )
    } catch (_: SecurityException) {
        PairedPrinters.NoPermission
    }
}

// Many cheap printers do not report the imaging class, so this only orders the list.
@SuppressLint("MissingPermission")
private fun BluetoothDevice.looksLikePrinter() =
    bluetoothClass?.majorDeviceClass == BluetoothClass.Device.Major.IMAGING ||
        name?.contains("print", ignoreCase = true) == true

class BluetoothTransport(private val context: Context, private val address: String) : PrinterTransport {
    @Volatile private var connection: SppConnection? = null

    override fun connect() {
        when (val paired = pairedPrinters(context)) {
            PairedPrinters.NoAdapter -> throw PrintException(PrintError.NO_PRINTER)
            PairedPrinters.NoPermission -> throw PrintException(PrintError.NO_PERMISSION)
            PairedPrinters.BluetoothOff -> throw PrintException(PrintError.BLUETOOTH_OFF)
            is PairedPrinters.Found ->
                if (paired.printers.none { it.address == address }) throw PrintException(PrintError.NO_PRINTER)
        }
        try {
            val connection = SppConnection(adapter(context)!!.getRemoteDevice(address))
            this.connection = connection
            connection.connect()
        } catch (e: SecurityException) {
            throw PrintException(PrintError.NO_PERMISSION, cause = e)
        } catch (e: Exception) { // Some vendor Bluetooth stacks throw more than IOException here.
            // connect() blocks for seconds, long enough for the user to turn Bluetooth off.
            val on = adapter(context)?.isEnabled == true
            throw PrintException(if (on) PrintError.UNREACHABLE else PrintError.BLUETOOTH_OFF, cause = e)
        }
    }

    /**
     * The library sleeps 1 ms per 16 bytes after each write. That is kept: it paces printers with a
     * small buffer. It also swallows thread interrupts, which is harmless because nothing interrupts us.
     */
    override fun send(bytes: ByteArray) {
        try {
            val connection = connection ?: throw IOException("not connected")
            connection.write(bytes)
            connection.send()
        } catch (e: Exception) {
            throw PrintException(PrintError.CONNECTION_LOST, cause = e)
        }
    }

    override fun received(): Int = try {
        connection?.received() ?: 0
    } catch (e: Exception) {
        throw PrintException(PrintError.CONNECTION_LOST, cause = e)
    }

    override fun close() {
        connection?.disconnect() // not forgotten, as it may be connecting and then needs a second close
    }
}

/**
 * Replaces the library's BluetoothConnection, whose connect() calls cancelDiscovery(). That needs
 * BLUETOOTH_SCAN on Android 12+, which this app does not request because it never scans.
 */
@SuppressLint("MissingPermission")
private class SppConnection(private val device: BluetoothDevice) : DeviceConnection() {
    @Volatile private var socket: BluetoothSocket? = null

    override fun connect() = apply {
        val socket = device.createRfcommSocketToServiceRecord(SPP).also { socket = it }
        socket.connect()
        outputStream = socket.outputStream
    }

    fun received(): Int {
        val input = socket?.inputStream ?: return 0
        return input.available().also { if (it > 0) input.read(ByteArray(it)) }
    }

    override fun disconnect() = apply {
        outputStream = null
        runCatching { socket?.close() }
    }

    private companion object {
        val SPP: UUID = UUID.fromString("00001101-0000-1000-8000-00805f9b34fb")
    }
}
