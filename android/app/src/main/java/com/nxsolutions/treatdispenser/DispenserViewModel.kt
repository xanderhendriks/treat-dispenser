package com.nxsolutions.treatdispenser

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import java.io.InputStream
import java.util.Calendar

/** The firmware image picked from a file, or why the picked file is not one. */
data class FirmwareChoice(
    val picked: DispenserProtocol.FirmwareImage? = null,
    val pickError: String = "",
)

/**
 * Holds the BLE client across configuration changes, so rotating the phone does
 * not drop the link and start pairing again.
 */
class DispenserViewModel(application: Application) : AndroidViewModel(application) {

    private val client = DispenserClient(application)
    private val _firmware = MutableStateFlow(FirmwareChoice())

    val state: StateFlow<DispenserState> = client.state
    val firmware: StateFlow<FirmwareChoice> = _firmware.asStateFlow()

    /** Called once the runtime permissions are in place. */
    fun connect() = client.start()

    fun disconnect() = client.stop()

    /** Feed the dog now, chime and all, exactly as a feeding time would. */
    fun dispense() = client.send(DispenserProtocol.COMMAND_DISPENSE)

    fun home() = client.send(DispenserProtocol.COMMAND_HOME)

    fun next() = client.send(DispenserProtocol.COMMAND_ADVANCE)

    /** Park [slot] at the opening; slot 0 is the home slot. */
    fun goToSlot(slot: Int) = client.send(DispenserProtocol.commandForSlot(slot))

    fun previous() = client.send(DispenserProtocol.COMMAND_RETREAT)

    /** Read the clock, schedule and settings afresh. */
    fun refreshSettings() = client.refresh()

    /** Set the dispenser clock to the phone's local time, to the second. */
    fun setClockToPhone() = setClock(Calendar.getInstance())

    /**
     * Set the dispenser clock to [time]'s wall clock fields, read in its own
     * timezone. Calendar rather than java.time because the app still runs on
     * Android 6, where java.time does not exist.
     */
    fun setClock(time: Calendar) = client.setClock(
        DispenserProtocol.encodeClock(
            year = time.get(Calendar.YEAR),
            month = time.get(Calendar.MONTH) + 1,
            day = time.get(Calendar.DAY_OF_MONTH),
            hour = time.get(Calendar.HOUR_OF_DAY),
            minute = time.get(Calendar.MINUTE),
            second = time.get(Calendar.SECOND),
        ),
    )

    fun saveSettings(settings: DispenserProtocol.Settings) = client.writeSettings(settings)

    /** Read a firmware file the person picked, and check it is one for this dispenser. */
    fun pickFirmware(uri: Uri) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val resolver = getApplication<Application>().contentResolver
                    val bytes = resolver.openInputStream(uri)?.use { it.readAtMost(MAX_IMAGE_BYTES) }
                        ?: throw FileNotFoundException("Could not open the file")

                    DispenserProtocol.FirmwareImage.parse(bytes).getOrThrow()
                }
            }

            _firmware.value = result.fold(
                onSuccess = { _firmware.value.copy(picked = it, pickError = "") },
                onFailure = { _firmware.value.copy(picked = null, pickError = it.message ?: "Not a firmware file") },
            )
        }
    }

    fun startUpdate(image: DispenserProtocol.FirmwareImage) = client.startUpdate(image)

    fun cancelUpdate() = client.cancelUpdate()

    fun clearUpdate() = client.clearUpdate()

    override fun onCleared() {
        client.stop()
        super.onCleared()
    }

    private companion object {
        /* An OTA slot is just under 8 MB; anything bigger is not a firmware image for this board */
        const val MAX_IMAGE_BYTES = 8 * 1024 * 1024

        /* Stops reading at the limit, so picking a film by mistake does not fill the heap */
        fun InputStream.readAtMost(limit: Int): ByteArray {
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024)

            while (true) {
                val count = read(buffer)
                if (count < 0) {
                    return out.toByteArray()
                }

                require(out.size() + count <= limit) { "The file is too large to be firmware" }
                out.write(buffer, 0, count)
            }
        }
    }
}
