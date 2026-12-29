package com.visteon.connect.bluetooth.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.os.Build
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import java.util.UUID

/** [status] is the GATT/ATT status when the stack reported one; [fatal] means retrying won't help. */
class GattException(message: String, val status: Int? = null, val fatal: Boolean = false) : Exception(message)

internal sealed interface GattEvent {
    data class Notification(val characteristic: UUID, val value: ByteArray) : GattEvent
    data class Disconnected(val status: Int) : GattEvent
}

/**
 * Coroutine wrapper around one [BluetoothGatt] connection.
 *
 * Android allows only one outstanding GATT operation per connection, so every operation goes
 * through [op], which serializes with a mutex, waits for the matching callback, and times out.
 * Notifications and disconnects arrive on [events] (unbounded, so nothing is lost between steps).
 */
@SuppressLint("MissingPermission") // the repository checks BLUETOOTH_CONNECT before creating a client
internal class GattClient(private val context: Context, private val device: BluetoothDevice) {

    val events = Channel<GattEvent>(Channel.UNLIMITED)

    private val opLock = Mutex()
    @Volatile private var pending: CompletableDeferred<Any?>? = null
    @Volatile private var gatt: BluetoothGatt? = null
    private val connected = CompletableDeferred<Unit>()

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                connected.complete(Unit)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                val err = GattException(describe(status), status)
                connected.completeExceptionally(err)
                pending?.completeExceptionally(err)
                events.trySend(GattEvent.Disconnected(status))
            }
        }

        @Deprecated("Legacy GATT callback")
        @Suppress("DEPRECATION")
        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) =
            finish(status, c.value?.copyOf() ?: byteArrayOf())
        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray, status: Int) =
            finish(status, value.copyOf())

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) = finish(status, mtu)
        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) = finish(status, Unit)
        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) = finish(status, Unit)
        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) = finish(status, Unit)

        // API 33+: value delivered as a parameter.
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            events.trySend(GattEvent.Notification(c.uuid, value.copyOf()))
        }

        // API ≤ 32: value read from the characteristic object.
        @Deprecated("Deprecated in Java")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            events.trySend(GattEvent.Notification(c.uuid, c.value?.copyOf() ?: ByteArray(0)))
        }
    }

    /**
     * Opens the connection. With [autoConnect] the OS waits in the background, at low power, for the
     * device to come into range, so [timeoutMs] should be null. Direct connects should time out.
     */
    suspend fun connect(autoConnect: Boolean, timeoutMs: Long?) {
        @Suppress("DEPRECATION") // the replacement API is newer than minSdk 26; this overload works on all levels
        gatt = device.connectGatt(context, autoConnect, callback, BluetoothDevice.TRANSPORT_LE)
            ?: throw GattException("Bluetooth stack refused the connection")
        if (timeoutMs == null) connected.await() else withTimeout(timeoutMs) { connected.await() }
    }

    suspend fun requestMtu(mtu: Int): Int = op { it.requestMtu(mtu) } as Int

    suspend fun discoverServices(): List<BluetoothGattService> {
        op(timeoutMs = 15_000) { it.discoverServices() }
        return gatt?.services.orEmpty()
    }

    suspend fun subscribe(c: BluetoothGattCharacteristic) {
        val cccd=c.getDescriptor(UUID.fromString("00002902-0000-1000-8000-00805f9b34fb"))
            ?: throw GattException("No CCCD")
        op { g ->
            if (!g.setCharacteristicNotification(c,true)) return@op false
            val bytes=BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            if (Build.VERSION.SDK_INT >= 33) {
                g.writeDescriptor(cccd,bytes)==BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                cccd.value=bytes
                @Suppress("DEPRECATION")
                g.writeDescriptor(cccd)
            }
        }
    }

    suspend fun read(c: BluetoothGattCharacteristic): ByteArray = op { it.readCharacteristic(c) } as ByteArray

    fun service(uuid: UUID): BluetoothGattService? = gatt?.getService(uuid)

    suspend fun write(c: BluetoothGattCharacteristic, bytes: ByteArray, withResponse: Boolean) {
        val type = if (withResponse) BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT else BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        op { g ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                g.writeCharacteristic(c, bytes, type) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                c.writeType = type
                @Suppress("DEPRECATION")
                c.value = bytes
                @Suppress("DEPRECATION")
                g.writeCharacteristic(c)
            }
        }
    }

    fun close() {
        val g = gatt ?: return
        gatt = null
        runCatching { g.disconnect() }
        runCatching { g.close() }
        val err = GattException("Connection closed")
        pending?.completeExceptionally(err)
        connected.completeExceptionally(err)
        events.close()
    }

    private suspend fun op(timeoutMs: Long = 10_000, start: (BluetoothGatt) -> Boolean): Any? = opLock.withLock {
        val g = gatt ?: throw GattException("Not connected")
        val d = CompletableDeferred<Any?>()
        pending = d
        try {
            if (!start(g)) throw GattException("Bluetooth operation could not start")
            try { withTimeout(timeoutMs) { d.await() } }
            catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                // Never let a late callback complete a different ATT operation.
                events.trySend(GattEvent.Disconnected(8))
                throw GattException("Bluetooth operation timed out",8)
            }
        } finally {
            pending = null
        }
    }

    private fun finish(status: Int, value: Any?) {
        val d = pending ?: return
        if (status == BluetoothGatt.GATT_SUCCESS) d.complete(value) else d.completeExceptionally(GattException(describeAtt(status), status))
    }

    companion object {

        /**
         * The link could not be authenticated or encrypted with the existing bond. Retrying makes Android
         * start pairing again, so the caller must stop. 0x05/0x0F: ATT and HCI authentication/encryption,
         * 0x06: HCI key missing, 0x89: Android GATT_AUTH_FAIL. Not 0x08: that is ATT authorization (the Pi
         * still checking its allow-list) or an HCI timeout, and both are worth retrying.
         */
        fun isSecurityFailure(status: Int?): Boolean = status == 0x05 || status == 0x06 || status == 0x0F || status == 0x89

        /** Status of a GATT operation (write, MTU, discovery): ATT error codes. */
        fun describeAtt(status: Int): String = when (status) {
            0x03 -> "Write not permitted"
            0x05 -> "Insufficient authentication (not paired)"
            0x08 -> "Not authorized by the cluster"
            0x0D -> "Invalid length"
            0x0F -> "Insufficient encryption (not paired)"
            133 -> "GATT error 133"
            0x89 -> "Bluetooth authentication failed"
            else -> "GATT status $status"
        }

        /** Status of a connection-state change: HCI disconnect reasons. */
        fun describe(status: Int): String = when (status) {
            BluetoothGatt.GATT_SUCCESS -> "Disconnected"
            8 -> "Connection timed out (out of range?)"
            19 -> "Disconnected by the cluster"
            6 -> "Pairing key missing"
            22 -> "Connection terminated by the phone"
            0x89 -> "Bluetooth authentication failed"
            62 -> "Connection failed to establish"
            133 -> "Connection failed (GATT error 133)"
            BluetoothGatt.GATT_INSUFFICIENT_AUTHENTICATION, BluetoothGatt.GATT_INSUFFICIENT_ENCRYPTION -> "Cluster requires pairing"
            else -> "Bluetooth error $status"
        }
    }
}
