package com.jaryan.zaoti.ble


data class DeviceQueryState(
    val protocolType: String,
    val randomNumber: String,
    val state: Int,
    val devType: Int,
    val a1: Int
)

internal object DeviceQueryParser {

    fun requestData(): ByteArray = byteArrayOf(0)

    fun parse(payload: ByteArray): DeviceQueryState? {
        if (payload.isEmpty() || payload[0].toInt() and 0xFF != 0x80) return null
        val state = when {
            payload.size == 28 -> DeviceQueryState(
                protocolType = "",
                randomNumber = BleFrame.toHex(payload.copyOfRange(21, 23)),
                state = payload[19].toInt() and 0xFF,
                devType = payload[23].toInt() and 0xFF,
                a1 = payload[24].toInt() and 0xFF
            )
            payload.size >= 31 -> DeviceQueryState(
                protocolType = String.format("%02X", payload[19].toInt() and 0xFF),
                randomNumber = BleFrame.toHex(payload.copyOfRange(24, 28)),
                state = payload[28].toInt() and 0xFF,
                devType = payload[29].toInt() and 0xFF,
                a1 = payload[30].toInt() and 0xFF
            )
            else -> null
        }
        return state
    }
}
