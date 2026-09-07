package com.attodevices.treatdispenser

import java.util.UUID

/**
 * The GATT service the firmware publishes, mirroring
 * `esp32/components/ble_remote` in the treat-dispenser repository.
 *
 * One random base UUID with the last byte identifying the service and its
 * characteristics. Both characteristics need an encrypted link, so nothing
 * here works until the phone is bonded.
 */
object DispenserProtocol {
    val SERVICE_UUID: UUID = UUID.fromString("ffc50e4e-afd5-4edd-86a1-b41c94120001")
    val COMMAND_UUID: UUID = UUID.fromString("ffc50e4e-afd5-4edd-86a1-b41c94120002")
    val STATUS_UUID: UUID = UUID.fromString("ffc50e4e-afd5-4edd-86a1-b41c94120003")

    /** Park the drum on the home magnet. */
    const val COMMAND_HOME: Byte = 0x01

    /** Turn the drum on to the next magnet, dispensing a treat. */
    const val COMMAND_ADVANCE: Byte = 0x02

    private const val STATE_BUSY = 0x01

    /** How the dispenser's last move ended. */
    enum class Result {
        NONE,
        OK,
        TIMEOUT,
        HOME_NOT_FOUND,
        FAILED,
        UNKNOWN,
    }

    /** The four bytes of the status characteristic. */
    data class Status(
        val busy: Boolean,
        val lastCommand: Byte,
        val lastResult: Result,
        val atHome: Boolean,
    )

    /**
     * Parse a status notification or read. Returns null for anything that is
     * not the four bytes the firmware sends, so a truncated packet cannot be
     * mistaken for an idle dispenser.
     */
    fun parseStatus(value: ByteArray): Status? {
        if (value.size < 4) {
            return null
        }

        return Status(
            busy = value[0].toInt() == STATE_BUSY,
            lastCommand = value[1],
            lastResult = when (value[2].toInt()) {
                0x00 -> Result.NONE
                0x01 -> Result.OK
                0x02 -> Result.TIMEOUT
                0x03 -> Result.HOME_NOT_FOUND
                0x04 -> Result.FAILED
                else -> Result.UNKNOWN
            },
            atHome = value[3].toInt() != 0,
        )
    }
}
