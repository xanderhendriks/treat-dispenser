package com.nxsolutions.treatdispenser.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import com.nxsolutions.treatdispenser.DispenserProtocol
import com.nxsolutions.treatdispenser.DispenserState
import com.nxsolutions.treatdispenser.FirmwareChoice
import com.nxsolutions.treatdispenser.LinkState
import com.nxsolutions.treatdispenser.UpdatePhase

/**
 * The dispenser's firmware: which version it runs, a file picked to install,
 * and an update in progress.
 */
@Composable
internal fun FirmwareSection(
    state: DispenserState,
    firmware: FirmwareChoice,
    onPickFile: (Uri) -> Unit,
    onInstall: (DispenserProtocol.FirmwareImage) -> Unit,
    onCancel: () -> Unit,
    onDismissResult: () -> Unit,
) {
    val info = state.updateInfo
    val progress = state.updateProgress
    val ready = state.link == LinkState.READY
    val canInstall = ready && info != null && !progress.active

    var confirming by remember { mutableStateOf<DispenserProtocol.FirmwareImage?>(null) }

    /* Firmware files have no MIME type of their own, so anything may be picked and the header decides */
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(onPickFile)
    }

    /* The app going to the background drops the link and with it the update, so the screen stays on */
    val view = LocalView.current
    DisposableEffect(progress.active) {
        view.keepScreenOn = progress.active
        onDispose { view.keepScreenOn = false }
    }

    Section("Firmware")

    Text(
        text = when {
            info != null -> "Installed: ${info.version}" + if (info.onTrial) " (new, not confirmed yet)" else ""
            ready -> "This firmware cannot be updated over Bluetooth; it needs one serial update first"
            else -> "Installed: not connected"
        },
        style = MaterialTheme.typography.bodyMedium,
    )

    if (progress.active) {
        Spacer(Modifier.height(12.dp))

        Text(progress.message, style = MaterialTheme.typography.bodyMedium)

        Spacer(Modifier.height(8.dp))

        LinearProgressIndicator(
            progress = { if (progress.total > 0) progress.written.toFloat() / progress.total else 0f },
            modifier = Modifier.fillMaxWidth(),
        )

        Text(
            text = buildString {
                append("${progress.written / 1024} of ${progress.total / 1024} kB")
                if (progress.bytesPerSecond > 0 && progress.phase == UpdatePhase.SENDING) {
                    append(" · ${progress.bytesPerSecond / 1024} kB/s")
                }
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Text(
            text = "Keep the app open until the dispenser has restarted.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        /* Once the image is committed the dispenser is switching over, and there is nothing left to cancel */
        if (progress.phase == UpdatePhase.STARTING || progress.phase == UpdatePhase.SENDING) {
            OutlinedButton(onClick = onCancel) {
                Text("Cancel")
            }
        }

        return
    }

    if (progress.phase == UpdatePhase.DONE || progress.phase == UpdatePhase.FAILED) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = progress.message,
                style = MaterialTheme.typography.bodySmall,
                color = if (progress.phase == UpdatePhase.DONE) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.error
                },
                modifier = Modifier.weight(1f),
            )

            TextButton(onClick = onDismissResult) {
                Text("OK")
            }
        }
    }

    firmware.picked?.let { image ->
        ImageRow(
            label = "From file",
            image = image,
            installed = info?.version,
            enabled = canInstall,
            onInstall = { confirming = image },
        )
    }

    if (firmware.pickError.isNotEmpty()) {
        Text(
            text = firmware.pickError,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
    }

    Spacer(Modifier.height(8.dp))

    OutlinedButton(
        onClick = { picker.launch(arrayOf("*/*")) },
        enabled = canInstall,
    ) {
        Text("Install from a file…")
    }

    confirming?.let { image ->
        AlertDialog(
            onDismissRequest = { confirming = null },
            title = { Text("Install ${image.version}?") },
            text = {
                Text(
                    buildString {
                        append("The dispenser runs ${info?.version ?: "an unknown version"}. ")
                        if (image.version == info?.version) {
                            append("This is the same version, so it will only be reinstalled. ")
                        }
                        append(
                            "The drum stays still while the firmware is sent, which takes under a minute, " +
                                "then the dispenser restarts. If the new firmware does not come up properly " +
                                "the dispenser goes back to the current one by itself.",
                        )
                    },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirming = null
                        onInstall(image)
                    },
                ) {
                    Text("Install")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirming = null }) {
                    Text("Cancel")
                }
            },
        )
    }
}

@Composable
private fun ImageRow(
    label: String,
    image: DispenserProtocol.FirmwareImage,
    installed: String?,
    enabled: Boolean,
    onInstall: () -> Unit,
) {
    Spacer(Modifier.height(8.dp))

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = "$label: ${image.version}\nbuilt ${image.buildDate}, ${image.bytes.size / 1024} kB",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )

        Button(onClick = onInstall, enabled = enabled) {
            Text(if (image.version == installed) "Reinstall" else "Install")
        }
    }
}
