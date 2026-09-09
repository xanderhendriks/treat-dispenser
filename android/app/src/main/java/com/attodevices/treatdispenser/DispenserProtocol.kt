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
    val TIME_UUID: UUID = UUID.fromString("ffc50e4e-afd5-4edd-86a1-b41c94120004")
    val SCHEDULE_UUID: UUID = UUID.fromString("ffc50e4e-afd5-4edd-86a1-b41c94120005")

    /** Park the drum on the home magnet. */
    const val COMMAND_HOME: Byte = 0x01

    /** Turn the drum on to the next magnet, dispensing a treat. */
    const val COMMAND_ADVANCE: Byte = 0x02

    /** Turn the drum back to the previous magnet, dispensing nothing. */
    const val COMMAND_RETREAT: Byte = 0x03

    /**
     * Adding a drum slot number to this parks that slot at the opening, so 0x10
     * to 0x13 cover the four slots. Slot 0 is the home slot, which makes 0x10
     * another way of writing [COMMAND_HOME].
     *
     * The firmware needs a calibrated drum to tell its slots apart and answers
     * [Result.NO_MAP] when it has none, so these are not interchangeable with
     * next and previous, which work on any drum.
     */
    const val COMMAND_SLOT_BASE: Byte = 0x10

    /** Slots on the drum, matching DISPENSER_SLOT_COUNT in the firmware. */
    const val SLOT_COUNT = 4

    /** The home slot, so that slot numbering in the app matches the firmware. */
    const val SLOT_HOME = 0

    /**
     * The command byte that parks [slot] at the opening.
     *
     * @throws IllegalArgumentException for a slot the drum does not have, which
     *         would otherwise be written as an opcode the firmware rejects.
     */
    fun commandForSlot(slot: Int): Byte {
        require(slot in 0 until SLOT_COUNT) { "No slot $slot on a $SLOT_COUNT slot drum" }

        return (COMMAND_SLOT_BASE + slot).toByte()
    }

    private const val STATE_BUSY = 0x01

    private const val CLOCK_PRESENT = 0x01
    private const val CLOCK_VALID = 0x02

    /*
     * Stands in both for the next feeding time when the firmware has none armed
     * and for the drum slot when it is not on one it can name.
     */
    private const val SLOT_NONE = 0xff

    /** How the dispenser's last move ended. */
    enum class Result {
        NONE,
        OK,
        TIMEOUT,

        /** A full drum went by without the slot that was asked for. */
        NOT_FOUND,
        FAILED,

        /** The drum has no slot map, so it cannot be sent to a slot by number. */
        NO_MAP,
        UNKNOWN,
    }

    /** The status characteristic. */
    data class Status(
        val busy: Boolean,
        val lastCommand: Byte,
        val lastResult: Result,
        val atHome: Boolean,

        /**
         * Drum slot at the opening, or null when the firmware cannot name one:
         * parked between magnets, still turning, no slot map, or a build old
         * enough not to send this byte at all.
         */
        val slot: Int?,
    )

    /**
     * The wall clock the dispenser keeps, as its RV-3028 reports it.
     *
     * There is no timezone in it: the firmware hands over whatever was set, so
     * the fields are shown as they are rather than converted.
     */
    data class Clock(
        val present: Boolean,
        val valid: Boolean,
        val year: Int,
        val month: Int,
        val day: Int,
        val hour: Int,
        val minute: Int,
        val second: Int,
    )

    /**
     * One programmed dispensing time.
     *
     * A feeding time, not a drum position: the firmware calls both "slots" but
     * only the drum ones are what [commandForSlot] addresses.
     */
    data class Slot(val hour: Int, val minute: Int)

    /** The programmed schedule, and which slot the RTC alarm is armed for. */
    data class Schedule(
        val slots: List<Slot>,
        val next: Slot?,
    )

    /**
     * Parse the time characteristic. Returns null for a short read rather than
     * inventing a date.
     */
    fun parseClock(value: ByteArray): Clock? {
        if (value.size < 8) {
            return null
        }

        val flags = value[0].toInt()

        return Clock(
            present = flags and CLOCK_PRESENT != 0,
            valid = flags and CLOCK_VALID != 0,
            year = (value[1].toInt() and 0xff) or ((value[2].toInt() and 0xff) shl 8),
            month = value[3].toInt() and 0xff,
            day = value[4].toInt() and 0xff,
            hour = value[5].toInt() and 0xff,
            minute = value[6].toInt() and 0xff,
            second = value[7].toInt() and 0xff,
        )
    }

    /**
     * Parse the schedule characteristic: a slot count, the hour and minute the
     * alarm is armed for, then that many hour and minute pairs. A count of zero
     * is a dispenser running without a schedule, which is a valid answer.
     */
    fun parseSchedule(value: ByteArray): Schedule? {
        if (value.size < 3) {
            return null
        }

        val count = value[0].toInt() and 0xff
        if (value.size < 3 + count * 2) {
            return null
        }

        val slots = (0 until count).map { i ->
            Slot(value[3 + i * 2].toInt() and 0xff, value[4 + i * 2].toInt() and 0xff)
        }

        val nextHour = value[1].toInt() and 0xff
        val nextMinute = value[2].toInt() and 0xff
        val next = if (nextHour == SLOT_NONE || nextMinute == SLOT_NONE) {
            null
        } else {
            Slot(nextHour, nextMinute)
        }

        return Schedule(slots = slots, next = next)
    }

    /**
     * Parse a status notification or read. Returns null for anything shorter
     * than the four bytes every firmware sends, so a truncated packet cannot be
     * mistaken for an idle dispenser. The slot byte after those four is
     * optional, which is what lets this read an older firmware too.
     */
    fun parseStatus(value: ByteArray): Status? {
        if (value.size < 4) {
            return null
        }

        val slot = if (value.size >= 5) {
            (value[4].toInt() and 0xff).takeIf { it != SLOT_NONE }
        } else {
            null
        }

        return Status(
            busy = value[0].toInt() == STATE_BUSY,
            lastCommand = value[1],
            lastResult = when (value[2].toInt()) {
                0x00 -> Result.NONE
                0x01 -> Result.OK
                0x02 -> Result.TIMEOUT
                0x03 -> Result.NOT_FOUND
                0x04 -> Result.FAILED
                0x05 -> Result.NO_MAP
                else -> Result.UNKNOWN
            },
            atHome = value[3].toInt() != 0,
            slot = slot,
        )
    }
}
