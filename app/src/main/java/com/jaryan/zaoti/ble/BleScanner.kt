package com.jaryan.zaoti.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 扫 **/
data class NearbyDevice(
    val name: String,
    val mac: String,
    val rssi: Int
)

@SuppressLint("MissingPermission")
class BleScanner(context: Context) {

    companion object {
        private const val TAG = "BleScanner"
        const val NAME_KEY = "KLCXKJ-Water"
        const val SCAN_TIMEOUT_MS = 10_000L
    }

    private val adapter =
        (context.applicationContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
    private val handler = Handler(Looper.getMainLooper())

    private val _devices = MutableStateFlow<List<NearbyDevice>>(emptyList())
    val devices: StateFlow<List<NearbyDevice>> = _devices.asStateFlow()

    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning.asStateFlow()

    private var stopRunnable: Runnable? = null

    val isBluetoothOn: Boolean get() = adapter?.isEnabled == true

    private val callback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val device = result.device
            val record = result.scanRecord
            val name = record?.deviceName ?: device.name ?: ""
            val services = record?.serviceUuids?.map { it.uuid }.orEmpty()
            val looksLikeWater = name.contains(NAME_KEY, ignoreCase = true) ||
                services.contains(BleController.SERVICE_UUID)
            if (!looksLikeWater) return

            val item = NearbyDevice(
                name = name.ifEmpty { "未命名水控设备" },
                mac = device.address,
                rssi = result.rssi
            )
            val next = _devices.value.toMutableList()
            val idx = next.indexOfFirst { it.mac == item.mac }
            if (idx >= 0) next[idx] = item else next.add(item)
            _devices.value = next.sortedByDescending { it.rssi }
        }

        override fun onScanFailed(errorCode: Int) {
            Log.w(TAG, "扫描失败 errorCode=$errorCode")
            stopInternal()
        }
    }

    fun start(timeoutMs: Long = SCAN_TIMEOUT_MS) {
        if (_scanning.value) return
        val scanner = adapter?.bluetoothLeScanner ?: return
        _devices.value = emptyList()
        _scanning.value = true
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        val started = runCatching { scanner.startScan(null, settings, callback) }.isSuccess
        if (!started) {
            _scanning.value = false
            return
        }
        stopRunnable = Runnable { stopInternal() }.also { handler.postDelayed(it, timeoutMs) }
    }

    fun stop() = stopInternal()

    private fun stopInternal() {
        stopRunnable?.let(handler::removeCallbacks)
        stopRunnable = null
        if (!_scanning.value) return
        _scanning.value = false
        runCatching { adapter?.bluetoothLeScanner?.stopScan(callback) }
    }
}
