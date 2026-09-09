package com.attodevices.treatdispenser

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.attodevices.treatdispenser.ui.DispenserScreen
import com.attodevices.treatdispenser.ui.DispenserTheme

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

                Scaffold { insets ->
                    DispenserScreen(
                        state = state,
                        onConnect = { requestPermissions.launch(REQUIRED_PERMISSIONS) },
                        onHome = model::home,
                        onSlot = model::goToSlot,
                        onNext = model::next,
                        onPrevious = model::previous,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(insets),
                    )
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
