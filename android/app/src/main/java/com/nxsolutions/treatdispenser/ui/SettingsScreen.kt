@file:OptIn(ExperimentalMaterial3Api::class)

package com.nxsolutions.treatdispenser.ui

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.nxsolutions.treatdispenser.DispenserProtocol
import com.nxsolutions.treatdispenser.DispenserState
import com.nxsolutions.treatdispenser.FirmwareChoice
import com.nxsolutions.treatdispenser.LinkState
import com.nxsolutions.treatdispenser.R
import java.util.Calendar
import java.util.TimeZone
import kotlin.math.roundToInt

/**
 * Everything about the dispenser that can be changed from the phone: its clock,
 * the three feeding times, the attention light and the tune a treat plays.
 *
 * The clock is set on its own, straight away, since it is a moment rather than
 * a preference. Everything else is edited as a draft and written in one go by
 * Save, which is how the firmware takes it: the whole set, or nothing.
 */
@Composable
fun SettingsScreen(
    state: DispenserState,
    onBack: () -> Unit,
    onSetClockToPhone: () -> Unit,
    onSetClock: (Calendar) -> Unit,
    onSave: (DispenserProtocol.Settings) -> Unit,
    firmware: FirmwareChoice,
    onPickFirmware: (Uri) -> Unit,
    onInstallFirmware: (DispenserProtocol.FirmwareImage) -> Unit,
    onCancelUpdate: () -> Unit,
    onDismissUpdate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ready = state.link == LinkState.READY
    val canWrite = ready && !state.configBusy

    /* Shown however far the rest of the screen gets: an update has to stay visible while the link is down */
    val firmwareSection: @Composable () -> Unit = {
        FirmwareSection(
            state = state,
            firmware = firmware,
            onPickFile = onPickFirmware,
            onInstall = onInstallFirmware,
            onCancel = onCancelUpdate,
            onDismissResult = onDismissUpdate,
        )
    }

    /* Starts over from the dispenser's own copy whenever a fresh one is read, a save included */
    var draft by remember(state.settings) { mutableStateOf(state.settings) }

    var pickingDate by remember { mutableStateOf(false) }
    var pickedDate by remember { mutableStateOf<Calendar?>(null) }
    var pickingFeedTime by remember { mutableStateOf<Int?>(null) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "Back")
            }

            Text(
                text = "Settings",
                style = MaterialTheme.typography.headlineSmall,
            )
        }

        if (!ready) {
            Note("Not connected to the dispenser", error = true)
        }

        if (state.configNote.isNotEmpty()) {
            Note(state.configNote, error = state.configFailed)
        }

        Section("Clock")

        Text(
            text = clockText(state.clock),
            style = MaterialTheme.typography.bodyMedium,
        )

        Spacer(Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(
                onClick = onSetClockToPhone,
                enabled = canWrite && state.clock?.present == true,
                modifier = Modifier.weight(1f),
            ) {
                Text("Use phone time")
            }

            OutlinedButton(
                onClick = { pickingDate = true },
                enabled = canWrite && state.clock?.present == true,
                modifier = Modifier.weight(1f),
            ) {
                Text("Set by hand")
            }
        }

        val current = draft

        if (current == null) {
            Section("Dispensing")

            Text(
                text = if (state.servicesIncomplete) {
                    "This dispenser's firmware has no settings to change. Update it, or forget the " +
                        "dispenser in Bluetooth settings and pair again if it has been updated already."
                } else {
                    "Reading the settings"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            firmwareSection()
            return@Column
        }

        Section("Feeding times")

        current.feedTimes.forEachIndexed { index, time ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Treat ${index + 1}",
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.weight(1f),
                )

                OutlinedButton(
                    onClick = { pickingFeedTime = index },
                    enabled = ready,
                ) {
                    Text(slotText(time))
                }
            }
        }

        val clash = current.feedTimes.distinct().size != current.feedTimes.size
        if (clash) {
            Note("Two feeding times are the same", error = true)
        }

        Section("Attention light")

        LabelledSwitch(
            label = "Light up for treats",
            checked = current.lightEnabled,
            enabled = ready,
            onCheckedChange = { draft = current.copy(lightEnabled = it) },
        )

        LabelledSlider(
            label = "Brightness",
            value = current.lightBrightnessPct,
            unit = "%",
            range = 1..100,
            enabled = ready && current.lightEnabled,
            onChange = { draft = current.copy(lightBrightnessPct = it) },
        )

        Section("Treat melody")

        Column(Modifier.selectableGroup()) {
            MelodyChoice(
                label = "None",
                selected = current.melody == null,
                enabled = ready,
                onSelect = { draft = current.copy(melody = null) },
            )

            for (melody in DispenserProtocol.MELODIES) {
                MelodyChoice(
                    label = melody.name,
                    selected = current.melody == melody.id,
                    enabled = ready,
                    onSelect = { draft = current.copy(melody = melody.id) },
                )
            }
        }

        LabelledSlider(
            label = "Play",
            value = current.melodyRepeats,
            unit = if (current.melodyRepeats == 1) " time" else " times",
            range = 1..DispenserProtocol.MAX_MELODY_REPEATS,
            enabled = ready && current.melody != null,
            onChange = { draft = current.copy(melodyRepeats = it) },
        )

        LabelledSlider(
            label = "Volume",
            value = current.melodyVolumePct,
            unit = "%",
            range = 0..100,
            enabled = ready && current.melody != null,
            onChange = { draft = current.copy(melodyVolumePct = it) },
        )

        Spacer(Modifier.height(24.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(
                onClick = { draft = state.settings },
                enabled = current != state.settings,
                modifier = Modifier.weight(1f),
            ) {
                Text("Undo changes")
            }

            Button(
                onClick = {
                    onSave(current.copy(feedTimes = current.feedTimes.sortedBy { it.hour * 60 + it.minute }))
                },
                enabled = canWrite && !clash && current != state.settings,
                modifier = Modifier.weight(1f),
            ) {
                Text(if (state.configBusy) "Saving" else "Save")
            }
        }

        firmwareSection()
    }

    if (pickingDate) {
        DateDialog(
            onDismiss = { pickingDate = false },
            onConfirm = { date ->
                pickingDate = false
                pickedDate = date
            },
        )
    }

    pickedDate?.let { date ->
        val now = Calendar.getInstance()

        TimeDialog(
            title = "Dispenser time",
            hour = now.get(Calendar.HOUR_OF_DAY),
            minute = now.get(Calendar.MINUTE),
            onDismiss = { pickedDate = null },
            onConfirm = { hour, minute ->
                pickedDate = null
                date.set(Calendar.HOUR_OF_DAY, hour)
                date.set(Calendar.MINUTE, minute)
                date.set(Calendar.SECOND, 0)
                onSetClock(date)
            },
        )
    }

    pickingFeedTime?.let { index ->
        val settings = draft ?: return@let
        val time = settings.feedTimes[index]

        TimeDialog(
            title = "Treat ${index + 1}",
            hour = time.hour,
            minute = time.minute,
            onDismiss = { pickingFeedTime = null },
            onConfirm = { hour, minute ->
                pickingFeedTime = null
                draft = settings.copy(
                    feedTimes = settings.feedTimes.toMutableList().also {
                        it[index] = DispenserProtocol.Slot(hour, minute)
                    },
                )
            },
        )
    }
}

@Composable
internal fun Section(title: String) {
    Spacer(Modifier.height(20.dp))
    HorizontalDivider()
    Spacer(Modifier.height(16.dp))

    Text(
        text = title,
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.padding(bottom = 8.dp),
    )
}

@Composable
private fun Note(text: String, error: Boolean) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 8.dp),
    )
}

@Composable
private fun LabelledSwitch(
    label: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f),
        )

        Switch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
    }
}

@Composable
private fun LabelledSlider(
    label: String,
    value: Int,
    unit: String,
    range: IntRange,
    enabled: Boolean,
    onChange: (Int) -> Unit,
) {
    Text(
        text = "$label: $value$unit",
        style = MaterialTheme.typography.bodyMedium,
        color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 8.dp),
    )

    /*
     * Every whole number is a stop only where there are few of them; a step
     * per percent would draw a hundred tick marks.
     */
    val count = range.last - range.first
    Slider(
        value = value.toFloat(),
        onValueChange = { onChange(it.roundToInt().coerceIn(range)) },
        valueRange = range.first.toFloat()..range.last.toFloat(),
        steps = if (count <= 20) count - 1 else 0,
        enabled = enabled,
    )
}

@Composable
private fun MelodyChoice(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onSelect: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onSelect),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null, enabled = enabled)

        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.padding(start = 12.dp, top = 6.dp, bottom = 6.dp),
        )
    }
}

/* Feeding times and the dispenser clock are 24-hour everywhere else in the app, so the picker is too */
@Composable
private fun TimeDialog(
    title: String,
    hour: Int,
    minute: Int,
    onDismiss: () -> Unit,
    onConfirm: (Int, Int) -> Unit,
) {
    val pickerState = rememberTimePickerState(initialHour = hour, initialMinute = minute, is24Hour = true)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { TimePicker(state = pickerState) },
        confirmButton = {
            TextButton(onClick = { onConfirm(pickerState.hour, pickerState.minute) }) {
                Text("OK")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}

/*
 * The date picker works in UTC midnights, so today's local date goes in as one
 * and the chosen one comes back out of one, then becomes a local calendar the
 * time is added to.
 */
@Composable
private fun DateDialog(
    onDismiss: () -> Unit,
    onConfirm: (Calendar) -> Unit,
) {
    val today = remember {
        val local = Calendar.getInstance()

        Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(local.get(Calendar.YEAR), local.get(Calendar.MONTH), local.get(Calendar.DAY_OF_MONTH))
        }.timeInMillis
    }
    val pickerState = rememberDatePickerState(initialSelectedDateMillis = today)

    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = {
                    val utc = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
                        timeInMillis = pickerState.selectedDateMillis ?: today
                    }

                    onConfirm(
                        Calendar.getInstance().apply {
                            clear()
                            set(utc.get(Calendar.YEAR), utc.get(Calendar.MONTH), utc.get(Calendar.DAY_OF_MONTH))
                        },
                    )
                },
            ) {
                Text("Next")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    ) {
        DatePicker(state = pickerState)
    }
}
