package com.attodevices.treatdispenser.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.attodevices.treatdispenser.DispenserProtocol
import com.attodevices.treatdispenser.DispenserState
import com.attodevices.treatdispenser.LinkState

/**
 * The whole app: a line saying what the link is doing, and the two buttons that
 * drive the drum.
 */
@Composable
fun DispenserScreen(
    state: DispenserState,
    onConnect: () -> Unit,
    onHome: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ready = state.link == LinkState.READY
    val busy = state.status?.busy == true
    val working = state.link == LinkState.SCANNING ||
        state.link == LinkState.PAIRING ||
        state.link == LinkState.CONNECTING

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = "Treat Dispenser",
            style = MaterialTheme.typography.headlineMedium,
        )

        Spacer(Modifier.height(8.dp))

        Text(
            text = linkText(state),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )

        Spacer(Modifier.height(32.dp))

        if (working) {
            CircularProgressIndicator()
        } else if (!ready) {
            OutlinedButton(onClick = onConnect) {
                Text("Connect")
            }
        }

        if (ready) {
            Button(
                onClick = onHome,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Home")
            }

            Spacer(Modifier.height(16.dp))

            Button(
                onClick = onNext,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Next")
            }
        }
    }
}

private fun linkText(state: DispenserState): String {
    val detail = state.detail.takeIf { it.isNotEmpty() }

    return when (state.link) {
        LinkState.STOPPED -> detail ?: "Not connected"
        LinkState.SCANNING -> "Looking for the dispenser"
        LinkState.NOT_FOUND -> detail ?: "Dispenser not found"
        LinkState.PAIRING -> "Pairing"
        LinkState.CONNECTING -> "Connecting"
        LinkState.REJECTED -> detail ?: "The dispenser turned the phone away"
        LinkState.FAILED -> detail ?: "Something went wrong"

        LinkState.READY -> detail ?: readyText(state.status)
    }
}

private fun readyText(status: DispenserProtocol.Status?): String {
    if (status == null) {
        return "Connected"
    }

    if (status.busy) {
        return "Turning the drum"
    }

    val place = if (status.atHome) "at the home slot" else "off the home slot"

    return when (status.lastResult) {
        DispenserProtocol.Result.NONE -> "Connected, $place"
        DispenserProtocol.Result.OK -> "Done, $place"
        DispenserProtocol.Result.TIMEOUT -> "The drum jammed, $place"
        DispenserProtocol.Result.HOME_NOT_FOUND -> "Could not find the home slot"
        DispenserProtocol.Result.FAILED -> "The last move failed, $place"
        DispenserProtocol.Result.UNKNOWN -> "Connected, $place"
    }
}
