package com.nxsolutions.treatdispenser.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.nxsolutions.treatdispenser.DispenserProtocol
import com.nxsolutions.treatdispenser.DispenserState
import com.nxsolutions.treatdispenser.LinkState
import com.nxsolutions.treatdispenser.R

/**
 * The whole app: a line saying what the link is doing, and the buttons that
 * drive the drum.
 */
@Composable
fun DispenserScreen(
    state: DispenserState,
    onConnect: () -> Unit,
    onDispense: () -> Unit,
    onHome: () -> Unit,
    onSlot: (Int) -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ready = state.link == LinkState.READY
    /* The firmware holds the drum still during an update, so a press would only wait for it to finish */
    val busy = state.status?.busy == true || state.updateProgress.active
    val working = state.link == LinkState.SCANNING ||
        state.link == LinkState.PAIRING ||
        state.link == LinkState.CONNECTING

    Box(modifier = modifier.fillMaxSize()) {
        /* Only once connected: every setting lives on the dispenser, so there is nothing to show before */
        if (ready) {
            IconButton(
                onClick = onSettings,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp),
            ) {
                Icon(painterResource(R.drawable.ic_settings), contentDescription = "Settings")
            }
        }

        DispenserControls(
            state = state,
            ready = ready,
            busy = busy,
            working = working,
            onConnect = onConnect,
            onDispense = onDispense,
            onHome = onHome,
            onSlot = onSlot,
            onNext = onNext,
            onPrevious = onPrevious,
        )
    }
}

@Composable
private fun DispenserControls(
    state: DispenserState,
    ready: Boolean,
    busy: Boolean,
    working: Boolean,
    onConnect: () -> Unit,
    onDispense: () -> Unit,
    onHome: () -> Unit,
    onSlot: (Int) -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
) {
    Column(
        modifier = Modifier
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

        if (ready) {
            Spacer(Modifier.height(12.dp))

            if (state.servicesIncomplete) {
                Text(
                    text = "Part of what the dispenser offers is missing from this phone's " +
                        "list of it. Forget the dispenser in Bluetooth settings and pair " +
                        "again to pick it up.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                )
            } else {
                Text(
                    text = clockText(state.clock),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )

                Text(
                    text = scheduleText(state.schedule),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }

        Spacer(Modifier.height(32.dp))

        if (working) {
            CircularProgressIndicator()
        } else if (!ready) {
            OutlinedButton(onClick = onConnect) {
                Text("Connect")
            }
        }

        if (ready) {
            /*
             * The reason the app exists, so it comes first and gets a button of
             * its own: the same turn "Next" makes, but the dispenser plays the
             * treat tune over it the way it does at a feeding time, which is
             * what the dog has learned to come for.
             */
            Button(
                onClick = onDispense,
                enabled = !busy,
                contentPadding = PaddingValues(horizontal = 24.dp, vertical = 16.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = "Dispense a treat",
                    style = MaterialTheme.typography.titleMedium,
                )
            }

            Spacer(Modifier.height(24.dp))
            HorizontalDivider()
            Spacer(Modifier.height(24.dp))

            GroupLabel("Go to slot")

            /*
             * Home is slot 0, so it belongs with the numbered ones rather than
             * on its own: together they are the four places the drum can be
             * sent, and any of them is one press away.
             */
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SlotButton(
                    label = "Home",
                    onClick = onHome,
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                )

                for (slot in 1 until DispenserProtocol.SLOT_COUNT) {
                    SlotButton(
                        label = slot.toString(),
                        onClick = { onSlot(slot) },
                        enabled = !busy,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            Spacer(Modifier.height(24.dp))
            HorizontalDivider()
            Spacer(Modifier.height(24.dp))

            /*
             * Stepping one slot at a time works on any drum, calibrated or not,
             * which is the other reason to keep it apart from going to a slot by
             * number.
             */
            GroupLabel("Step one slot")

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onPrevious,
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Previous")
                }

                Button(
                    onClick = onNext,
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Next")
                }
            }
        }
    }
}

@Composable
private fun GroupLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp),
    )
}

/*
 * Four buttons across a phone leaves little room for a label, so these trade
 * the default padding for text space; "Home" still has to fit next to three
 * single digits.
 */
@Composable
private fun SlotButton(
    label: String,
    onClick: () -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 12.dp),
        modifier = modifier,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
        )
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

/*
 * A snapshot taken when the link came up, not a running clock: what it is for
 * is checking that the dispenser agrees with the phone about the time, and for
 * that a reading with a date on it beats a ticking one.
 */
internal fun clockText(clock: DispenserProtocol.Clock?): String = when {
    clock == null -> "Clock: reading"
    !clock.present -> "Clock: none fitted"
    !clock.valid -> "Clock: never set"
    else -> "Clock: %04d-%02d-%02d %02d:%02d:%02d".format(
        clock.year,
        clock.month,
        clock.day,
        clock.hour,
        clock.minute,
        clock.second,
    )
}

private fun scheduleText(schedule: DispenserProtocol.Schedule?): String {
    if (schedule == null) {
        return "Feeding times: reading"
    }

    if (schedule.slots.isEmpty()) {
        return "Feeding times: none programmed"
    }

    val times = schedule.slots.joinToString(", ") { slotText(it) }
    val next = schedule.next?.let { ", next at ${slotText(it)}" } ?: ""

    return "Feeding times: $times$next"
}

internal fun slotText(slot: DispenserProtocol.Slot): String = "%02d:%02d".format(slot.hour, slot.minute)

/*
 * Where the drum is sitting. The firmware only names a slot it has established
 * by moving there, so no slot means it genuinely does not know — freshly
 * powered up, turned by hand, or a move that gave up part way. Saying so beats
 * naming a slot the dispenser has not confirmed. atHome is the fallback for a
 * firmware too old to send the slot byte.
 */
private fun placeText(status: DispenserProtocol.Status): String = when {
    status.slot == DispenserProtocol.SLOT_HOME -> "at the home slot"
    status.slot != null -> "at slot ${status.slot}"
    status.atHome -> "at the home slot"
    else -> "position not known"
}

private fun readyText(status: DispenserProtocol.Status?): String {
    if (status == null) {
        return "Connected"
    }

    if (status.busy) {
        return "Turning the drum"
    }

    val place = placeText(status)

    return when (status.lastResult) {
        DispenserProtocol.Result.NONE -> "Connected, $place"
        DispenserProtocol.Result.OK -> "Done, $place"
        DispenserProtocol.Result.TIMEOUT -> "The drum jammed, $place"
        DispenserProtocol.Result.NOT_FOUND -> "Could not find that slot"
        DispenserProtocol.Result.NO_MAP -> "The drum needs calibrating before slots can be picked"
        DispenserProtocol.Result.FAILED -> "The last move failed, $place"
        DispenserProtocol.Result.UNKNOWN -> "Connected, $place"
    }
}
