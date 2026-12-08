package com.example.bluetooth

import java.util.UUID

object BluetoothConstants {
    val SERVICE_UUID: UUID = UUID.fromString("0000ffe0-0000-1000-8000-00805f9b34fb")
    val CHARACTERISTIC_UUID: UUID = UUID.fromString("0000ffe1-0000-1000-8000-00805f9b34fb")
    val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    const val RFCOMM_SERVICE_NAME = "BlueChat"
    const val DEFAULT_MTU = 23
    const val TARGET_MTU = 512
    const val ATT_OVERHEAD = 3
    const val MIN_PAYLOAD_SIZE = DEFAULT_MTU - ATT_OVERHEAD // 20 bytes
    const val MAX_RECONNECT_ATTEMPTS = 3
    const val MAX_MESSAGE_LENGTH = 500
}
