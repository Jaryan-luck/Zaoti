package com.jaryan.zaoti.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

sealed interface BleConnectResult {
    data object Ready : BleConnectResult

    /**
      水控设备有FF00/FF01/FF02
     **/
    data object NoService : BleConnectResult

    data class Failed(val reason: String) : BleConnectResult
}


@SuppressLint("MissingPermission")
class BleController(private val context: Context) {

    companion object {
        private const val TAG = "BleController"

        val SERVICE_UUID: UUID = UUID.fromString("0000FF00-0000-1000-8000-00805F9B34FB")
        val NOTIFY_UUID: UUID = UUID.fromString("0000FF01-0000-1000-8000-00805F9B34FB")
        val WRITE_UUID: UUID = UUID.fromString("0000FF02-0000-1000-8000-00805F9B34FB")
        val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

        private const val CHUNK = 20

        /** 分片之间要留点时间，写太快设备会丢 */
        private const val CHUNK_GAP_MS = 20L

        const val CMD_QUERY = 0x23
        const val CMD_RATE = 0x21
        const val CMD_CLOSE = 0x22
        const val CMD_COLLECT = 0x85
        const val CMD_WRITE_BACK = 0x86

        private const val ACK_OK = 0x80

        private const val ACK_ALREADY_CLOSED = 0x81

        const val DEFAULT_TIMEOUT_MS = 8_000L
    }

    private val adapter: BluetoothAdapter? =
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
    private var gatt: BluetoothGatt? = null
    private var writeChar: BluetoothGattCharacteristic? = null
    private val incoming = Channel<Pair<Int, ByteArray>>(Channel.UNLIMITED)
    private val rxBuf = java.io.ByteArrayOutputStream()
    private var notifySignal: CompletableDeferred<Boolean>? = null
    private var writeSignal: CompletableDeferred<Boolean>? = null

    @Volatile private var ready = false
    @Volatile private var sawNoService = false

    val isReady: Boolean get() = ready
    val isBluetoothOn: Boolean get() = adapter?.isEnabled == true

    private fun normalizeMac(raw: String): String? {
        val plain = raw.replace(":", "").replace("-", "").uppercase()
        if (plain.length != 12 || !plain.all { it in "0123456789ABCDEF" }) return null
        return plain.chunked(2).joinToString(":")
    }

    suspend fun connect(mac: String, timeoutMs: Long = 15_000L): BleConnectResult {
        val a = adapter ?: return BleConnectResult.Failed("本机没有蓝牙适配器")
        if (!a.isEnabled) return BleConnectResult.Failed("蓝牙未开启")

        val normalized = normalizeMac(mac)
            ?: return BleConnectResult.Failed("设备地址无效").also {
                Log.e(TAG, "BLE 连接失败：MAC 格式不对（$mac）", null)
            }

        val device = try {
            a.getRemoteDevice(normalized)
        } catch (t: Throwable) {
            Log.e(TAG, "BLE 连接失败：$normalized", t)
            return BleConnectResult.Failed("设备地址无效")
        }

        // 先清干净，避免上一次的残留状态影响这一次
        disconnect()
        ready = false
        sawNoService = false
        val notifyDone = CompletableDeferred<Boolean>()
        notifySignal = notifyDone

        return try {
            withTimeout(timeoutMs) {
                gatt = device.connectGatt(context, false, callback)
                if (notifyDone.await()) BleConnectResult.Ready
                else if (sawNoService) BleConnectResult.NoService
                else BleConnectResult.Failed("连接中断")
            }
        } catch (_: TimeoutCancellationException) {
            Log.w(TAG, "BLE 连接超时（${timeoutMs}ms）：$mac")
            if (sawNoService) BleConnectResult.NoService
            else BleConnectResult.Failed("连接超时，请靠近设备后重试")
        } catch (t: Throwable) {
            Log.e(TAG, "BLE 连接异常", t)
            BleConnectResult.Failed("蓝牙连接异常")
        } finally {
            notifySignal = null
            if (sawNoService || !ready) disconnect()
        }
    }

    fun disconnect() {
        ready = false
        runCatching { gatt?.disconnect() }
        runCatching { gatt?.close() }
        gatt = null
        writeChar = null
        synchronized(rxBuf) { rxBuf.reset() }
        // 把还挂着的等待都放掉
        notifySignal?.takeIf { !it.isCompleted }?.complete(false)
        writeSignal?.takeIf { !it.isCompleted }?.complete(false)
    }


    private suspend fun sendAndAwait(
        cmd: Int,
        data: ByteArray = ByteArray(0),
        replyCmd: Int = cmd,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS
    ): ByteArray? {
        if (!ready) { Log.w(TAG, "BLE 未就绪，丢弃命令 0x${cmd.toString(16)}"); return null }

        drainIncoming()

        if (!write(BleFrame.cmdToWire(cmd, data))) return null
        return try {
            withTimeout(timeoutMs) {
                while (true) {
                    val (got, payload) = incoming.receive()
                    if (got == replyCmd) {
                        return@withTimeout payload
                    }
                    Log.i(TAG, "BLE 丢弃非期望帧 cmd=0x${got.toString(16)}")
                }
                @Suppress("UNREACHABLE_CODE") null
            }
        } catch (_: TimeoutCancellationException) {
            Log.w(TAG, "BLE 等应答超时 cmd=0x${cmd.toString(16)}（${timeoutMs}ms）")
            null
        }
    }

    suspend fun query(timeoutMs: Long = DEFAULT_TIMEOUT_MS): DeviceQueryState? {
        val p = sendAndAwait(CMD_QUERY, data = DeviceQueryParser.requestData(), timeoutMs = timeoutMs)
            ?: return null
        return DeviceQueryParser.parse(p).also { state ->
            if (state == null) Log.w(TAG, "无法解析状态应答：${p.size}B")
        }
    }

    suspend fun writeRate(downData: ByteArray, timeoutMs: Long = DEFAULT_TIMEOUT_MS): Boolean {
        val p = sendAndAwait(CMD_RATE, downData, timeoutMs = timeoutMs) ?: return false
        val ok = p.isNotEmpty() && (p[0].toInt() and 0xFF) == ACK_OK
        if (!ok) Log.w(TAG, "BLE 0x21 写费率未获成功应答：${BleFrame.toHex(p)}")
        return ok
    }

    suspend fun closeValve(timeoutMs: Long = DEFAULT_TIMEOUT_MS): Boolean {
        val p = sendAndAwait(CMD_CLOSE, data = byteArrayOf(0), timeoutMs = timeoutMs) ?: return false
        if (p.isEmpty()) return false
        val code = p[0].toInt() and 0xFF
        if (code == ACK_ALREADY_CLOSED) {
            Log.i(TAG, "BLE 0x22 应答 0x81：设备已处于关阀状态")
            return true
        }
        if (code != ACK_OK) {
            Log.w(TAG, "BLE 0x22 关阀未获成功应答：${BleFrame.toHex(p)}")
        }
        return code == ACK_OK
    }

    suspend fun collect(timeoutMs: Long = DEFAULT_TIMEOUT_MS): ByteArray? =
        sendAndAwait(CMD_COLLECT, data = byteArrayOf(0), timeoutMs = timeoutMs)

    suspend fun writeBack(data: ByteArray, timeoutMs: Long = DEFAULT_TIMEOUT_MS): Boolean {
        val p = sendAndAwait(CMD_WRITE_BACK, data, timeoutMs = timeoutMs) ?: return false
        val ok = p.isNotEmpty() && (p[0].toInt() and 0xFF) == ACK_OK
        if (!ok) Log.w(TAG, "BLE 0x86 写回未获成功应答：${BleFrame.toHex(p)}")
        return ok
    }

    // 调试用
    suspend fun sendRaw(
        cmd: Int,
        data: ByteArray = ByteArray(0),
        timeoutMs: Long = DEFAULT_TIMEOUT_MS
    ): ByteArray? = sendAndAwait(cmd, data, timeoutMs = timeoutMs)

    fun dumpServices(): List<String> {
        val g = gatt ?: return emptyList()
        val out = mutableListOf<String>()
        for (s in g.services) {
            out.add("svc ${s.uuid}")
            for (c in s.characteristics) {
                out.add("    char ${c.uuid} props=0x%02X".format(c.properties))
            }
        }
        return out
    }

    private fun drainIncoming() {
        while (true) {
            val r = incoming.tryReceive()
            if (r.isFailure) break
            Log.i(TAG, "BLE 丢弃残留帧 cmd=0x${r.getOrNull()?.first?.toString(16)}")
        }
    }

    private suspend fun write(wire: ByteArray): Boolean {
        val c = writeChar ?: run { Log.w(TAG, "BLE 写入失败：特征未就绪"); return false }
        val g = gatt ?: return false

        var offset = 0
        while (offset < wire.size) {
            val len = minOf(CHUNK, wire.size - offset)
            val chunk = wire.copyOfRange(offset, offset + len)
            val signal = CompletableDeferred<Boolean>()
            writeSignal = signal

            val accepted = try {
                writeChunk(g, c, chunk)
            } catch (t: Throwable) {
                Log.e(TAG, "BLE 写入异常", t)
                writeSignal = null
                return false
            }
            if (!accepted) {
                Log.w(TAG, "BLE 分片未被接受（offset=$offset）")
                writeSignal = null
                return false
            }
            val ok = try {
                withTimeout(3_000L) { signal.await() }
            } catch (_: TimeoutCancellationException) {
                Log.w(TAG, "BLE 分片写入超时（offset=$offset）")
                writeSignal = null
                return false
            }
            writeSignal = null
            if (!ok) return false

            offset += len
            if (offset < wire.size) kotlinx.coroutines.delay(CHUNK_GAP_MS)
        }
        return true
    }

    private fun writeChunk(
        g: BluetoothGatt,
        c: BluetoothGattCharacteristic,
        chunk: ByteArray
    ): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        g.writeCharacteristic(c, chunk, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) ==
            android.bluetooth.BluetoothStatusCodes.SUCCESS
    } else {
        @Suppress("DEPRECATION")
        c.value = chunk
        @Suppress("DEPRECATION")
        c.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        @Suppress("DEPRECATION")
        g.writeCharacteristic(c)
    }

    private val callback = object : BluetoothGattCallback() {

        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> {
                    Log.i(TAG, "BLE 已连接，开始发现服务")
                    runCatching { g.discoverServices() }
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    Log.w(TAG, "BLE 已断开（status=$status）")
                    ready = false
                    notifySignal?.takeIf { !it.isCompleted }?.complete(false)
                }
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                Log.w(TAG, "BLE 服务发现失败 status=$status")
                notifySignal?.takeIf { !it.isCompleted }?.complete(false)
                return
            }
            val svc = g.getService(SERVICE_UUID)
            val notify = svc?.getCharacteristic(NOTIFY_UUID)
            val write = svc?.getCharacteristic(WRITE_UUID)
            if (svc == null || notify == null || write == null) {
                Log.w(TAG, "BLE 未找到 FF00/FF01/FF02 特征——这台设备没有水控协议，不是蓝牙表")
                sawNoService = true
                notifySignal?.takeIf { !it.isCompleted }?.complete(false)
                return
            }
            writeChar = write
            runCatching { g.setCharacteristicNotification(notify, true) }

            val cccd = notify.getDescriptor(CCCD_UUID)
            if (cccd == null) {
                Log.w(TAG, "BLE 未找到 CCCD 描述符")
                notifySignal?.takeIf { !it.isCompleted }?.complete(false)
                return
            }
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    g.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                } else {
                    @Suppress("DEPRECATION")
                    cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    @Suppress("DEPRECATION")
                    g.writeDescriptor(cccd)
                }
            }.onFailure {
                Log.e(TAG, "BLE 开启通知失败", it)
                notifySignal?.takeIf { !it.isCompleted }?.complete(false)
            }
        }

        override fun onDescriptorWrite(
            g: BluetoothGatt,
            descriptor: BluetoothGattDescriptor,
            status: Int
        ) {
            val ok = status == BluetoothGatt.GATT_SUCCESS
            ready = ok
            Log.i(TAG, "BLE 通知开启${if (ok) "成功，可以发命令" else "失败 status=$status"}")
            notifySignal?.takeIf { !it.isCompleted }?.complete(ok)
        }

        override fun onCharacteristicWrite(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int
        ) {
            writeSignal?.takeIf { !it.isCompleted }?.complete(status == BluetoothGatt.GATT_SUCCESS)
        }

        override fun onCharacteristicChanged(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic
        ) {
            val bytes = characteristic.value ?: return
            appendAndDispatch(bytes)
        }
    }

    private fun appendAndDispatch(bytes: ByteArray) {
        val frames = mutableListOf<ByteArray>()
        synchronized(rxBuf) {
            rxBuf.write(bytes)
            val all = rxBuf.toByteArray()
            var start = 0
            for (i in all.indices) {
                if (all[i].toInt() and 0xFF == BleFrame.WIRE_END) {
                    frames += all.copyOfRange(start, i + 1)
                    start = i + 1
                }
            }
            rxBuf.reset()
            if (start < all.size) rxBuf.write(all, start, all.size - start)
        }
        for (f in frames) {
            val frame = BleFrame.parseWire(f)
            if (frame == null) {
                Log.w(TAG, "BLE 收到非法帧：${BleFrame.toHex(f)}")
                continue
            }
            val cmd = BleFrame.cmdOf(frame)
            val payload = BleFrame.payloadOf(frame) ?: ByteArray(0)
            Log.i(TAG, "BLE 收帧 cmd=0x${cmd.toString(16)} payload=${BleFrame.toHex(payload)}")
            incoming.trySend(cmd to payload)
        }
    }
}
