package com.nxsolutions.treatdispenser

import java.security.MessageDigest
import java.util.UUID

/**
 * The GATT service the firmware publishes, mirroring
 * `esp32/components/ble_remote` in the treat-dispenser repository.
 *
 * One random base UUID with the last byte identifying the service and its
 * characteristics. Every characteristic needs an encrypted link, so nothing
 * here works until the phone is bonded.
 */
object DispenserProtocol {
    val SERVICE_UUID: UUID = UUID.fromString("ffc50e4e-afd5-4edd-86a1-b41c94120001")
    val COMMAND_UUID: UUID = UUID.fromString("ffc50e4e-afd5-4edd-86a1-b41c94120002")
    val STATUS_UUID: UUID = UUID.fromString("ffc50e4e-afd5-4edd-86a1-b41c94120003")
    val TIME_UUID: UUID = UUID.fromString("ffc50e4e-afd5-4edd-86a1-b41c94120004")
    val SCHEDULE_UUID: UUID = UUID.fromString("ffc50e4e-afd5-4edd-86a1-b41c94120005")
    val SETTINGS_UUID: UUID = UUID.fromString("ffc50e4e-afd5-4edd-86a1-b41c94120006")
    val UPDATE_UUID: UUID = UUID.fromString("ffc50e4e-afd5-4edd-86a1-b41c94120007")
    val IMAGE_UUID: UUID = UUID.fromString("ffc50e4e-afd5-4edd-86a1-b41c94120008")

    /** Park the drum on the home magnet. */
    const val COMMAND_HOME: Byte = 0x01

    /** Turn the drum on to the next magnet, dispensing a treat. */
    const val COMMAND_ADVANCE: Byte = 0x02

    /** Turn the drum back to the previous magnet, dispensing nothing. */
    const val COMMAND_RETREAT: Byte = 0x03

    /**
     * Dispense a treat the way a feeding time does.
     *
     * The same drum movement as [COMMAND_ADVANCE], but the dispenser announces
     * it with its treat chime rather than the short beep it acknowledges remote
     * commands with, so the dog is called over exactly as the timer would call
     * it. The attention light comes on either way.
     */
    const val COMMAND_DISPENSE: Byte = 0x04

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

    /** A tune the dispenser can play, numbered as max98357a_melody_t in the firmware. */
    data class Melody(val id: Int, val name: String)

    /** Every tune the firmware knows, in its own order. */
    val MELODIES: List<Melody> = listOf(
        Melody(0, "For the Longest Time"),
        Melody(1, "Tada"),
        Melody(2, "Clap"),
        Melody(3, "Squeak"),
        Melody(4, "Whistle"),
        Melody(5, "Whoop"),
    )

    /** Feeding times the dispenser holds. */
    const val FEED_TIME_COUNT = 3

    /** Most times a treat melody may be played in a row, SETTINGS_MAX_MELODY_REPEATS in the firmware. */
    const val MAX_MELODY_REPEATS = 20

    private const val SETTINGS_VERSION = 1
    private const val SETTINGS_LIGHT_ON = 0x01
    private const val SETTINGS_HEADER = 7
    private const val MELODY_NONE = 0xff

    /**
     * What a person can change about the dispenser, read and written whole over
     * the settings characteristic.
     */
    data class Settings(
        /** Feeding times, in ascending order. */
        val feedTimes: List<Slot>,
        /** The attention light comes on for treats and for moves asked for by hand. */
        val lightEnabled: Boolean,
        /** Ceiling for the light, 1-100 %. */
        val lightBrightnessPct: Int,
        /** The [Melody.id] played for a treat, or null for silence. */
        val melody: Int?,
        /** Times the melody plays, 1 to [MAX_MELODY_REPEATS]. */
        val melodyRepeats: Int,
        /** 0-100 %. */
        val melodyVolumePct: Int,
    )

    /**
     * Parse the settings characteristic. Returns null for a short read or for a
     * layout this app does not know, so that it never writes back settings it
     * may have misread.
     */
    fun parseSettings(value: ByteArray): Settings? {
        if (value.size < SETTINGS_HEADER || (value[0].toInt() and 0xff) != SETTINGS_VERSION) {
            return null
        }

        val count = value[6].toInt() and 0xff
        if (value.size < SETTINGS_HEADER + count * 2) {
            return null
        }

        val melody = value[3].toInt() and 0xff

        return Settings(
            feedTimes = (0 until count).map { i ->
                Slot(
                    value[SETTINGS_HEADER + i * 2].toInt() and 0xff,
                    value[SETTINGS_HEADER + i * 2 + 1].toInt() and 0xff,
                )
            },
            lightEnabled = value[1].toInt() and SETTINGS_LIGHT_ON != 0,
            lightBrightnessPct = value[2].toInt() and 0xff,
            melody = melody.takeIf { it != MELODY_NONE },
            melodyRepeats = value[4].toInt() and 0xff,
            melodyVolumePct = value[5].toInt() and 0xff,
        )
    }

    /**
     * The bytes that write [settings] to the dispenser. The firmware sorts the
     * feeding times itself, but refuses two the same.
     */
    fun encodeSettings(settings: Settings): ByteArray {
        val header = byteArrayOf(
            SETTINGS_VERSION.toByte(),
            (if (settings.lightEnabled) SETTINGS_LIGHT_ON else 0).toByte(),
            settings.lightBrightnessPct.toByte(),
            (settings.melody ?: MELODY_NONE).toByte(),
            settings.melodyRepeats.toByte(),
            settings.melodyVolumePct.toByte(),
            settings.feedTimes.size.toByte(),
        )

        val times = settings.feedTimes
            .flatMap { listOf(it.hour.toByte(), it.minute.toByte()) }
            .toByteArray()

        return header + times
    }

    /**
     * The bytes that set the dispenser clock: the time characteristic layout
     * with the flags left empty, which the firmware ignores on a write.
     *
     * [month] is 1-12. The dispenser keeps no timezone, so this is whatever
     * wall clock it is meant to show, which is the phone's local time.
     */
    fun encodeClock(year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int): ByteArray =
        byteArrayOf(
            0,
            (year and 0xff).toByte(),
            ((year shr 8) and 0xff).toByte(),
            month.toByte(),
            day.toByte(),
            hour.toByte(),
            minute.toByte(),
            second.toByte(),
        )

    /*
     * Firmware update, mirroring ble_remote_ota.c. The image goes to the image
     * characteristic as write commands, each a uint32 offset and a slice of the
     * file; the update characteristic takes begin, commit and abort, and
     * notifies how much has reached flash so the phone never gets more than a
     * window ahead of it.
     */
    const val UPDATE_PROTOCOL = 1

    private const val UPDATE_BEGIN: Byte = 0x01
    private const val UPDATE_COMMIT: Byte = 0x02
    private const val UPDATE_ABORT: Byte = 0x03
    private const val UPDATE_FLAG_ON_TRIAL = 0x01
    private const val UPDATE_INFO_HEADER = 12

    /** Bytes of offset in front of every image packet. */
    const val IMAGE_OFFSET_BYTES = 4

    /**
     * Most image bytes in one packet. A 517 byte ATT MTU would carry 514, but
     * no attribute value may exceed 512, and BluetoothGatt throws rather than
     * send one that does; four of the 512 are the offset.
     */
    const val IMAGE_MAX_PAYLOAD = 508

    /** Where the firmware's update session has got to. */
    enum class UpdateState { IDLE, PREPARING, RECEIVING, VERIFYING, DONE, FAILED, UNKNOWN }

    /** What the update characteristic reads back: the firmware's own version, and its limits. */
    data class UpdateInfo(
        val protocol: Int,
        val state: UpdateState,
        val error: Int,
        /** The running image was installed by an update and has not been confirmed yet. */
        val onTrial: Boolean,
        /** Most bytes the phone may have sent beyond what has been written to flash. */
        val window: Int,
        val maxImageSize: Long,
        val version: String,
    )

    enum class UpdateEvent { STATUS, PROGRESS, RESYNC, UNKNOWN }

    /** One notification from the update characteristic. */
    data class UpdateNotice(
        val event: UpdateEvent,
        val state: UpdateState,
        val error: Int,
        /** Bytes written to flash. */
        val written: Long,
        /** The offset the firmware wants next; after a resync, where to carry on from. */
        val expected: Long,
    )

    fun parseUpdateInfo(value: ByteArray): UpdateInfo? {
        if (value.size < UPDATE_INFO_HEADER) {
            return null
        }

        return UpdateInfo(
            protocol = value[0].toInt() and 0xff,
            state = updateState(value[1]),
            error = value[2].toInt() and 0xff,
            onTrial = value[3].toInt() and UPDATE_FLAG_ON_TRIAL != 0,
            window = uint32(value, 4).toInt(),
            maxImageSize = uint32(value, 8),
            version = String(value, UPDATE_INFO_HEADER, value.size - UPDATE_INFO_HEADER, Charsets.US_ASCII)
                .trimEnd('\u0000'),
        )
    }

    fun parseUpdateNotice(value: ByteArray): UpdateNotice? {
        if (value.size < 11) {
            return null
        }

        return UpdateNotice(
            event = when (value[0].toInt()) {
                0 -> UpdateEvent.STATUS
                1 -> UpdateEvent.PROGRESS
                2 -> UpdateEvent.RESYNC
                else -> UpdateEvent.UNKNOWN
            },
            state = updateState(value[1]),
            error = value[2].toInt() and 0xff,
            written = uint32(value, 3),
            expected = uint32(value, 7),
        )
    }

    fun encodeUpdateBegin(size: Int, sha256: ByteArray): ByteArray =
        byteArrayOf(UPDATE_BEGIN) + uint32Bytes(size.toLong()) + sha256

    val UPDATE_COMMIT_COMMAND = byteArrayOf(UPDATE_COMMIT)
    val UPDATE_ABORT_COMMAND = byteArrayOf(UPDATE_ABORT)

    /** One image packet: the offset, then [length] bytes of [image] from it. */
    fun encodeImagePacket(image: ByteArray, offset: Int, length: Int): ByteArray =
        uint32Bytes(offset.toLong()) + image.copyOfRange(offset, offset + length)

    /** Why an update failed, in words, from the firmware's error code. */
    fun updateErrorText(error: Int): String = when (error) {
        1 -> "the drum was busy"
        2 -> "the image is too large"
        3 -> "writing the flash failed"
        4 -> "it is not firmware for this dispenser"
        5 -> "the image arrived damaged"
        6 -> "the image is not valid"
        7 -> "the image arrived incomplete"
        8 -> "the transfer stalled"
        9 -> "it was cancelled"
        10 -> "the app and the firmware disagreed"
        else -> "error $error"
    }

    private fun updateState(value: Byte): UpdateState =
        UpdateState.entries.getOrNull(value.toInt() and 0xff)?.takeIf { it != UpdateState.UNKNOWN }
            ?: UpdateState.UNKNOWN

    /**
     * A firmware file, checked as far as the phone can check it before anything
     * is sent: an ESP32-S3 image whose app description names this project. The
     * firmware checks the same again, and the image's hash and its own
     * validation besides.
     */
    class FirmwareImage private constructor(
        val bytes: ByteArray,
        val version: String,
        val buildDate: String,
        val sha256: ByteArray,
    ) {
        companion object {
            const val PROJECT = "treat_dispenser"

            private const val IMAGE_MAGIC = 0xe9
            private const val CHIP_ID_OFFSET = 12
            private const val CHIP_ID_ESP32S3 = 9

            /* esp_image_header_t, then the first segment header, then esp_app_desc_t */
            private const val DESC_OFFSET = 24 + 8
            private const val DESC_MAGIC = 0xabcd5432L
            private const val VERSION_OFFSET = DESC_OFFSET + 16
            private const val PROJECT_OFFSET = DESC_OFFSET + 48
            private const val TIME_OFFSET = DESC_OFFSET + 80
            private const val DATE_OFFSET = DESC_OFFSET + 96
            private const val DESC_END = DESC_OFFSET + 256

            /** Parse [bytes], or say in words why they are not firmware for this dispenser. */
            fun parse(bytes: ByteArray): kotlin.Result<FirmwareImage> {
                if (bytes.size < DESC_END || (bytes[0].toInt() and 0xff) != IMAGE_MAGIC) {
                    return kotlin.Result.failure(IllegalArgumentException("Not an ESP32 firmware image"))
                }

                val chip = (bytes[CHIP_ID_OFFSET].toInt() and 0xff) or
                    ((bytes[CHIP_ID_OFFSET + 1].toInt() and 0xff) shl 8)
                if (chip != CHIP_ID_ESP32S3) {
                    return kotlin.Result.failure(IllegalArgumentException("Firmware for a different chip"))
                }

                if (uint32(bytes, DESC_OFFSET) != DESC_MAGIC) {
                    return kotlin.Result.failure(IllegalArgumentException("The image has no app description"))
                }

                val project = cString(bytes, PROJECT_OFFSET, 32)
                if (project != PROJECT) {
                    return kotlin.Result.failure(IllegalArgumentException("Firmware for \"$project\", not the treat dispenser"))
                }

                return kotlin.Result.success(
                    FirmwareImage(
                        bytes = bytes,
                        version = cString(bytes, VERSION_OFFSET, 32),
                        buildDate = "${cString(bytes, DATE_OFFSET, 16)} ${cString(bytes, TIME_OFFSET, 16)}",
                        sha256 = MessageDigest.getInstance("SHA-256").digest(bytes),
                    ),
                )
            }

            private fun cString(bytes: ByteArray, offset: Int, length: Int): String {
                val end = (offset until offset + length).firstOrNull { bytes[it].toInt() == 0 } ?: (offset + length)
                return String(bytes, offset, end - offset, Charsets.US_ASCII)
            }
        }
    }

    private fun uint32(value: ByteArray, offset: Int): Long =
        (value[offset].toLong() and 0xff) or
            ((value[offset + 1].toLong() and 0xff) shl 8) or
            ((value[offset + 2].toLong() and 0xff) shl 16) or
            ((value[offset + 3].toLong() and 0xff) shl 24)

    private fun uint32Bytes(value: Long): ByteArray = byteArrayOf(
        (value and 0xff).toByte(),
        ((value shr 8) and 0xff).toByte(),
        ((value shr 16) and 0xff).toByte(),
        ((value shr 24) and 0xff).toByte(),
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
