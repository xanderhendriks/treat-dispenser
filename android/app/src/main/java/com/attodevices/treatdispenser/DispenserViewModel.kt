package com.attodevices.treatdispenser

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import kotlinx.coroutines.flow.StateFlow

/**
 * Holds the BLE client across configuration changes, so rotating the phone does
 * not drop the link and start pairing again.
 */
class DispenserViewModel(application: Application) : AndroidViewModel(application) {

    private val client = DispenserClient(application)

    val state: StateFlow<DispenserState> = client.state

    /** Called once the runtime permissions are in place. */
    fun connect() = client.start()

    fun disconnect() = client.stop()

    fun home() = client.send(DispenserProtocol.COMMAND_HOME)

    fun next() = client.send(DispenserProtocol.COMMAND_ADVANCE)

    /** Park [slot] at the opening; slot 0 is the home slot. */
    fun goToSlot(slot: Int) = client.send(DispenserProtocol.commandForSlot(slot))

    fun previous() = client.send(DispenserProtocol.COMMAND_RETREAT)

    override fun onCleared() {
        client.stop()
        super.onCleared()
    }
}
