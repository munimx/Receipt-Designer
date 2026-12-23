package com.receiptdesigner.printer

import android.Manifest
import android.app.Application
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.ContextWrapper
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import java.io.IOException
import java.util.UUID
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowBluetoothAdapter
import org.robolectric.shadows.ShadowBluetoothSocket

/** Like Android 12+, where this call needs a permission the app does not hold. */
@Implements(BluetoothAdapter::class)
class NoScanAdapter : ShadowBluetoothAdapter() {
    @Implementation
    override fun cancelDiscovery(): Boolean = throw SecurityException("Need android.permission.BLUETOOTH_SCAN")
}

/** Robolectric's own setConnectException does not affect connect(). */
@Implements(BluetoothSocket::class)
class FailingSocket : ShadowBluetoothSocket() {
    @Implementation
    override fun connect() {
        beforeConnect()
        connectError?.let { throw it }
        super.connect()
    }

    companion object {
        var connectError: Exception? = null
        var beforeConnect: () -> Unit = {}
    }
}

private const val PRINTER = "00:11:22:33:44:55"

@RunWith(RobolectricTestRunner::class)
@Config(shadows = [NoScanAdapter::class, FailingSocket::class])
class BluetoothTransportTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val adapter = app.getSystemService(BluetoothManager::class.java).adapter
    private val transport = BluetoothTransport(app, PRINTER)

    // Any RFCOMM socket of the device: Robolectric hands out the same one each time.
    private fun socket() = shadowOf(adapter.getRemoteDevice(PRINTER).createRfcommSocketToServiceRecord(UUID(0, 0)))

    private fun device(
        address: String,
        name: String?,
        type: Int = BluetoothDevice.DEVICE_TYPE_CLASSIC,
        deviceClass: Int? = null,
    ) = adapter.getRemoteDevice(address).also {
        shadowOf(it).setName(name)
        shadowOf(it).setType(type)
        if (deviceClass != null) {
            shadowOf(it).setBluetoothClass(
                BluetoothClass::class.java.getDeclaredConstructor(Int::class.java)
                    .apply { isAccessible = true }.newInstance(deviceClass),
            )
        }
    }

    @Before fun pairPrinter() {
        FailingSocket.connectError = null
        FailingSocket.beforeConnect = {}
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        shadowOf(adapter).setEnabled(true)
        shadowOf(adapter).setBondedDevices(setOf(device(PRINTER, "MTP-II")))
    }

    private fun assertFails(error: PrintError, block: () -> Unit) =
        assertEquals(error, assertThrows(PrintException::class.java, block).error)

    @Test fun `connects without the scan permission, sends all bytes and closes`() {
        transport.connect()
        val bytes = ByteArray(500) { it.toByte() }
        transport.send(bytes)
        val received = ByteArray(500)
        assertEquals(500, socket().outputStreamSink.read(received))
        assertArrayEquals(bytes, received)
        val socket = adapter.getRemoteDevice(PRINTER).createRfcommSocketToServiceRecord(UUID(0, 0))
        transport.close()
        assertFalse(socket.isConnected)
        transport.close()
        assertFails(PrintError.CONNECTION_LOST) { transport.send(bytes) }
    }

    @Test fun `Bluetooth off`() {
        shadowOf(adapter).setEnabled(false)
        assertFails(PrintError.BLUETOOTH_OFF) { transport.connect() }
        assertEquals(PairedPrinters.BluetoothOff, pairedPrinters(app))
    }

    @Test fun `permission missing, even while Bluetooth is off`() {
        shadowOf(app).denyPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        shadowOf(adapter).setEnabled(false)
        assertFails(PrintError.NO_PERMISSION) { transport.connect() }
        assertEquals(PairedPrinters.NoPermission, pairedPrinters(app))
    }

    @Test fun `a SecurityException from the system never escapes`() {
        FailingSocket.connectError = SecurityException()
        assertFails(PrintError.NO_PERMISSION) { transport.connect() }

        // Granted according to the check, refused by the system.
        shadowOf(app).denyPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        shadowOf(adapter.getRemoteDevice(PRINTER)).setShouldThrowSecurityExceptions(true)
        val granted = object : ContextWrapper(app) {
            override fun checkSelfPermission(permission: String) = PackageManager.PERMISSION_GRANTED
        }
        assertEquals(PairedPrinters.NoPermission, pairedPrinters(granted))
    }

    @Test @Config(sdk = [30]) fun `before Android 12 no runtime permission is needed`() {
        shadowOf(app).denyPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        transport.connect()
    }

    @Test fun `address no longer paired`() {
        shadowOf(adapter).setBondedDevices(emptySet())
        assertFails(PrintError.NO_PRINTER) { transport.connect() }
        assertEquals(PairedPrinters.Found(emptyList()), pairedPrinters(app))
    }

    @Test fun `printer switched off before connecting`() {
        for (error in listOf(IOException("read failed, socket might closed or timeout"), NullPointerException())) {
            FailingSocket.connectError = error
            assertFails(PrintError.UNREACHABLE) { transport.connect() }
            transport.close()
        }
    }

    @Test fun `Bluetooth turned off while connecting`() {
        FailingSocket.beforeConnect = { shadowOf(adapter).setEnabled(false) }
        FailingSocket.connectError = IOException("read failed, socket might closed or timeout")
        assertFails(PrintError.BLUETOOTH_OFF) { transport.connect() }
    }

    @Test fun `printer switched off while sending`() {
        transport.connect()
        socket().outputStreamSink.close()
        assertFails(PrintError.CONNECTION_LOST) { transport.send(ByteArray(10)) }
        transport.close()
    }

    @Test fun `lists every classic device, likely printers first`() {
        val dual = BluetoothDevice.DEVICE_TYPE_DUAL
        shadowOf(adapter).setBondedDevices(
            linkedSetOf(
                device("00:00:00:00:00:01", "Buds", deviceClass = BluetoothClass.Device.Major.AUDIO_VIDEO),
                device("00:00:00:00:00:02", null),
                device("00:00:00:00:00:03", "Watch", type = BluetoothDevice.DEVICE_TYPE_LE),
                device("00:00:00:00:00:04", "Thermal Printer", type = dual),
                device("00:00:00:00:00:05", "PT-210", deviceClass = BluetoothClass.Device.Major.IMAGING),
            ),
        )
        assertEquals(
            listOf("PT-210", "Thermal Printer", "00:00:00:00:00:02", "Buds"),
            (pairedPrinters(app) as PairedPrinters.Found).printers.map { it.name },
        )
    }

    @Test fun `a phone without Bluetooth`() {
        ShadowBluetoothAdapter.setIsBluetoothSupported(false)
        assertEquals(PairedPrinters.NoAdapter, pairedPrinters(app))
        assertFails(PrintError.NO_PRINTER) { transport.connect() }
    }
}
