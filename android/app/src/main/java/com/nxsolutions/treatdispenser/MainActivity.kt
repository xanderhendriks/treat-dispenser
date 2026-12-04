package com.nxsolutions.treatdispenser

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nxsolutions.treatdispenser.ui.DispenserScreen
import com.nxsolutions.treatdispenser.ui.DispenserTheme
import com.nxsolutions.treatdispenser.ui.SettingsScreen

class MainActivity : ComponentActivity() {

    private val model: DispenserViewModel by viewModels()

    /*
     * Permissions that are already granted come straight back through the
     * callback without a dialog, so this doubles as the auto-connect on the way
     * into the foreground.
     */
    private val requestPermissions =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
            if (granted.values.all { it }) {
                model.connect()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            DispenserTheme {
                val state by model.state.collectAsStateWithLifecycle()
                val firmware by model.firmware.collectAsStateWithLifecycle()

                /* Two screens are not worth a navigation library; back on the settings screen returns here */
                var showSettings by rememberSaveable { mutableStateOf(false) }

                Scaffold { insets ->
                    val screenModifier = Modifier
                        .fillMaxSize()
                        .padding(insets)

                    if (showSettings) {
                        BackHandler { showSettings = false }

                        /* The dispenser may have been changed from the console since the link came up */
                        LaunchedEffect(Unit) { model.refreshSettings() }

                        SettingsScreen(
                            state = state,
                            onBack = { showSettings = false },
                            onSetClockToPhone = model::setClockToPhone,
                            onSetClock = model::setClock,
                            onSave = model::saveSettings,
                            firmware = firmware,
                            onPickFirmware = model::pickFirmware,
                            onInstallFirmware = model::startUpdate,
                            onCancelUpdate = model::cancelUpdate,
                            onDismissUpdate = model::clearUpdate,
                            modifier = screenModifier,
                        )
                    } else {
                        DispenserScreen(
                            state = state,
                            onConnect = { requestPermissions.launch(REQUIRED_PERMISSIONS) },
                            onDispense = model::dispense,
                            onHome = model::home,
                            onSlot = model::goToSlot,
                            onNext = model::next,
                            onPrevious = model::previous,
                            onSettings = { showSettings = true },
                            modifier = screenModifier,
                        )
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        requestPermissions.launch(REQUIRED_PERMISSIONS)
    }

    override fun onStop() {
        /*
         * The dispenser only accepts one connection, so the link is dropped
         * whenever the app is not in front. Reconnecting a bonded phone takes
         * a second and needs no pairing window.
         */
        model.disconnect()
        super.onStop()
    }

    private companion object {
        /*
         * Android 12 split the old BLUETOOTH_ADMIN permission into SCAN and
         * CONNECT, and stopped scanning needing the location permission.
         */
        val REQUIRED_PERMISSIONS: Array<String> =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
            } else {
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                )
            }
    }
}
