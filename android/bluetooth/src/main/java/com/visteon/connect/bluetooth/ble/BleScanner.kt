package com.visteon.connect.bluetooth.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.os.ParcelUuid
import android.os.SystemClock
import com.visteon.connect.domain.model.ClusterDevice
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import java.util.UUID

/**
 * Hardware-filtered BLE scan for the cluster: matches the advertised name OR the service UUID
 * (Android combines filters with OR). Filtering in the controller keeps scanning cheap.
 * Runs only while collected; the caller bounds the duration.
 */
internal class BleScanner(private val adapter: BluetoothAdapter) {

    @SuppressLint("MissingPermission") // caller checks BLUETOOTH_SCAN (31+) / location (≤30)
    fun scan(deviceName: String, serviceUuid: UUID?): Flow<ClusterDevice> = callbackFlow {
        val scanner = adapter.bluetoothLeScanner ?: throw IllegalStateException("Bluetooth is off")
        val filters = buildList {
            if (deviceName.isNotBlank()) add(ScanFilter.Builder().setDeviceName(deviceName).build())
            serviceUuid?.let { add(ScanFilter.Builder().setServiceUuid(ParcelUuid(it)).build()) }
        }
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
            .build()
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                trySend(result.toDevice(serviceUuid))
            }

            override fun onBatchScanResults(results: MutableList<ScanResult>) {
                results.forEach { trySend(it.toDevice(serviceUuid)) }
            }

            override fun onScanFailed(errorCode: Int) {
                val reason = when (errorCode) {
                    SCAN_FAILED_ALREADY_STARTED -> "a scan is already running"
                    SCAN_FAILED_APPLICATION_REGISTRATION_FAILED -> "too many scans started. Wait 30 seconds and try again"
                    SCAN_FAILED_FEATURE_UNSUPPORTED -> "not supported on this device"
                    else -> "error $errorCode"
                }
                close(IllegalStateException("Bluetooth scan failed: $reason"))
            }
        }
        scanner.startScan(filters, settings, callback)
        awaitClose { runCatching { scanner.stopScan(callback) } }
    }

    private fun ScanResult.toDevice(serviceUuid: UUID?) = ClusterDevice(
        address = device.address,
        name = scanRecord?.deviceName,
        rssi = rssi,
        advertisesService = serviceUuid != null && scanRecord?.serviceUuids?.any { it.uuid == serviceUuid } == true,
        lastSeenMs = SystemClock.elapsedRealtime(),
    )
}
