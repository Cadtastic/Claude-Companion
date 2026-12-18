package dev.companion.hardware.trackers

import android.os.ParcelUuid
import java.util.UUID

/** Converts between 16-bit Bluetooth SIG UUIDs and their full 128-bit form on the base UUID. */
internal object BleUuids {
    private val BASE: UUID = UUID.fromString("00000000-0000-1000-8000-00805F9B34FB")
    private val BASE_LSB: Long = BASE.leastSignificantBits
    private const val BASE_MSB_LOW = 0x1000L

    fun from16(short: Int): ParcelUuid = ParcelUuid(UUID((short.toLong() shl 32) or BASE_MSB_LOW, BASE_LSB))

    /** The 16-bit value of [uuid], or null when it is not on the base UUID. */
    fun to16(uuid: ParcelUuid): Int? {
        val value = uuid.uuid
        val msb = value.mostSignificantBits
        if (value.leastSignificantBits != BASE_LSB || msb and 0xFFFFFFFFL != BASE_MSB_LOW) return null
        val high = msb ushr 32
        return if (high in 0..0xFFFF) high.toInt() else null
    }
}
