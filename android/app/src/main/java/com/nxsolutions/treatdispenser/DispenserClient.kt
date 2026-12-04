package com.nxsolutions.treatdispenser

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.ParcelUuid
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

/** Where the link to the dispenser has got to. */
enum class LinkState {
    STOPPED,
    SCANNING,
    NOT_FOUND,
    PAIRING,
    CONNECTING,
    READY,
    REJECTED,
    FAILED,
}

/**
 * Everything the app knows about the dispenser: the state of the link, and the
 * last status the firmware reported over it.
 */
data class DispenserState(
    val link: LinkState = LinkState.STOPPED,
    val status: DispenserProtocol.Status? = null,
    val clock: DispenserProtocol.Clock? = null,
    val schedule: DispenserProtocol.Schedule? = null,
    val settings: DispenserProtocol.Settings? = null,
    /* The service is missing a characteristic we expected, so some readings will never arrive */
    val servicesIncomplete: Boolean = false,
    val detail: String = "",
    /* A clock or settings write is on its way to the dispenser */
    val configBusy: Boolean = false,
    /* How the last clock or settings write went, for the settings screen */
    val configNote: String = "",
    val configFailed: Boolean = false,
    /* The firmware's own version and update limits, null until read or on firmware without updates */
    val updateInfo: DispenserProtocol.UpdateInfo? = null,
    /* Kept across the restart an update ends in, unlike everything else learned over the link */
    val updateProgress: UpdateProgress = UpdateProgress(),
)

enum class UpdatePhase {
    IDLE,
    STARTING,
    SENDING,
    VERIFYING,
    RESTARTING,
    RECONNECTING,
    DONE,
    FAILED,
}

/** How a firmware update is getting on. */
data class UpdateProgress(
    val phase: UpdatePhase = UpdatePhase.IDLE,
    val total: Int = 0,
    /** Bytes the firmware has written to flash. */
    val written: Int = 0,
    val bytesPerSecond: Int = 0,
    val targetVersion: String = "",
    val message: String = "",
) {
    val active: Boolean
        get() = phase != UpdatePhase.IDLE && phase != UpdatePhase.DONE && phase != UpdatePhase.FAILED
}

/**
 * Finds the dispenser, bonds with it and drives it.
 *
 * The firmware wants an encrypted link on both characteristics, so bonding is
 * done up front rather than waiting for a write to come back with an
 * authentication error: it makes the pairing step something the UI can show,
 * and it fails fast and legibly when the sixty second pairing window has
 * already shut.
 */
@SuppressLint("MissingPermission")
class DispenserClient(private val context: Context) {

    private val handler = Handler(Looper.getMainLooper())
    private val _state = MutableStateFlow(DispenserState())

    val state: StateFlow<DispenserState> = _state.asStateFlow()

    private var gatt: BluetoothGatt? = null
    private var device: BluetoothDevice? = null
    private var scanning = false
    private var bondReceiverRegistered = false

    private var retriedAfterAuthError = false

    /* The service cache has been thrown away once on this connection, so a second miss is real */
    private var refreshedCache = false

    /*
     * Discovery is being run again because the GATT table changed or came back
     * empty. Until it answers, callbacks for operations against the old table
     * are ignored, and the count keeps a dispenser that really has no service
     * from being rediscovered for ever.
     */
    private var awaitingDiscovery = false
    private var rediscoveries = 0

    /*
     * A connection that has not reached READY in this long is stuck somewhere
     * inside Android's GATT client, which nothing the app sends will shift.
     * The way out is to drop it and connect again with a fresh service cache,
     * once; after that the dispenser is reported as not answering.
     */
    private var setupRetries = 0
    private var refreshOnNextConnect = false

    private val setupRetry = Runnable { start() }

    private val setupWatchdog = Runnable {
        val stuck = gatt ?: return@Runnable
        if (_state.value.link == LinkState.READY) {
            return@Runnable
        }

        Log.w(TAG, "Connection setup stalled in ${_state.value.link}, starting over")

        clearQueue()
        stuck.disconnect()
        stuck.close()
        gatt = null

        if (setupRetries < MAX_SETUP_RETRIES || _state.value.updateProgress.phase == UpdatePhase.RECONNECTING) {
            setupRetries++
            refreshOnNextConnect = true
            update(LinkState.CONNECTING, detail = "")
            handler.postDelayed(setupRetry, SETUP_RETRY_DELAY_MS)
        } else {
            setupRetries = 0
            disconnected(LinkState.FAILED, "The dispenser did not answer; reset it and try again")
        }
    }

    /*
     * Android runs one GATT operation at a time and silently refuses a second
     * while the first is out, so every read and write after the subscription
     * goes through this queue. It is only touched on the main thread: the GATT
     * callbacks arrive on a binder thread and post back here.
     */
    private sealed interface GattOp {
        val uuid: UUID

        data class Read(override val uuid: UUID) : GattOp

        /*
         * Ask for the largest ATT MTU, which is what lets a firmware update put
         * 508 bytes in a packet rather than 16. Queued like the rest, because
         * it is a GATT operation and Android refuses to overlap them.
         */
        data object Mtu : GattOp {
            override val uuid: UUID = DispenserProtocol.SERVICE_UUID
        }

        /* imageOffset is where in the firmware image a packet starts, -1 for anything else */
        class Write(
            override val uuid: UUID,
            val payload: ByteArray,
            val noResponse: Boolean = false,
            val imageOffset: Int = -1,
        ) : GattOp
    }

    private val pending = ArrayDeque<GattOp>()
    private var inFlight: GattOp? = null

    /* ATT MTU agreed for this connection; the default until the phone and the dispenser have talked it up */
    private var mtu = DEFAULT_MTU

    /*
     * A firmware update in progress, main thread only. Image packets are not
     * queued up front: pump() makes the next one whenever the queue is empty
     * and the window allows, so that control traffic always goes first and a
     * resync only has to move one number back.
     */
    private class Transfer(val image: DispenserProtocol.FirmwareImage, val window: Int) {
        var sendOffset = 0
        var written = 0
        var receiving = false
        var committed = false
        val startedAt = SystemClock.elapsedRealtime()
    }

    private var transfer: Transfer? = null

    private val adapter: BluetoothAdapter?
        get() = context.getSystemService(BluetoothManager::class.java)?.adapter

    /** Start looking for the dispenser. Safe to call again while it is already running. */
    fun start() {
        val adapter = adapter
        if (adapter == null || !adapter.isEnabled) {
            update(LinkState.FAILED, detail = "Bluetooth is off")
            return
        }

        if (scanning || gatt != null) {
            return
        }

        val scanner = adapter.bluetoothLeScanner
        if (scanner == null) {
            update(LinkState.FAILED, detail = "No BLE scanner")
            return
        }

        val filter = ScanFilter.Builder()
            .setServiceUuid(ParcelUuid(DispenserProtocol.SERVICE_UUID))
            .build()
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()

        scanning = true
        update(LinkState.SCANNING)
        scanner.startScan(listOf(filter), settings, scanCallback)

        handler.postDelayed(scanTimeout, SCAN_TIMEOUT_MS)
    }

    /** Drop the link and stop scanning. */
    fun stop() {
        handler.removeCallbacks(scanTimeout)
        handler.removeCallbacks(pairingTimeout)
        handler.removeCallbacks(reconnectAfterUpdate)
        handler.removeCallbacks(setupWatchdog)
        handler.removeCallbacks(setupRetry)
        setupRetries = 0

        if (_state.value.updateProgress.active) {
            failUpdate("The app was closed during the update")
        }

        stopScan()
        unregisterBondReceiver()
        clearQueue()

        gatt?.close()
        gatt = null

        disconnected(LinkState.STOPPED, _state.value.detail)
    }

    /**
     * Ask the dispenser to home the drum, or to move it one slot either way.
     *
     * The write is acknowledged long before the drum stops turning, so the
     * answer arrives as a status notification rather than as a return value.
     */
    fun send(opcode: Byte) {
        if (gatt == null) {
            update(LinkState.FAILED, detail = "Not connected")
            return
        }

        enqueue(GattOp.Write(DispenserProtocol.COMMAND_UUID, byteArrayOf(opcode)))
    }

    /**
     * Set the dispenser clock. The dispenser re-arms its feeding alarm for the
     * new time, so the schedule is read back along with the clock.
     */
    fun setClock(payload: ByteArray) {
        if (gatt == null) {
            update(configNote = "Not connected", configFailed = true)
            return
        }

        update(configBusy = true, configNote = "", configFailed = false)
        enqueue(GattOp.Write(DispenserProtocol.TIME_UUID, payload))
        enqueue(GattOp.Read(DispenserProtocol.TIME_UUID))
        enqueue(GattOp.Read(DispenserProtocol.SCHEDULE_UUID))
    }

    /**
     * Write the whole of [settings], then read back what the dispenser kept and
     * the schedule it re-armed from it.
     */
    fun writeSettings(settings: DispenserProtocol.Settings) {
        if (gatt == null) {
            update(configNote = "Not connected", configFailed = true)
            return
        }

        update(configBusy = true, configNote = "", configFailed = false)
        enqueue(GattOp.Write(DispenserProtocol.SETTINGS_UUID, DispenserProtocol.encodeSettings(settings)))
        enqueue(GattOp.Read(DispenserProtocol.SETTINGS_UUID))
        enqueue(GattOp.Read(DispenserProtocol.SCHEDULE_UUID))
    }

    /** Read the clock, schedule and settings again, for a settings screen that has just opened. */
    fun refresh() {
        if (gatt == null || _state.value.link != LinkState.READY) {
            return
        }

        enqueue(GattOp.Read(DispenserProtocol.TIME_UUID))
        enqueue(GattOp.Read(DispenserProtocol.SCHEDULE_UUID))
        enqueue(GattOp.Read(DispenserProtocol.SETTINGS_UUID))
        enqueue(GattOp.Read(DispenserProtocol.UPDATE_UUID))
    }

    /**
     * Install [image] on the dispenser. Main thread only.
     *
     * Runs until the dispenser has restarted into the new image and the app has
     * reconnected and read its version back; [DispenserState.updateProgress]
     * follows it the whole way. The drum stays still for the length of it.
     */
    fun startUpdate(image: DispenserProtocol.FirmwareImage) {
        val gatt = gatt
        val info = _state.value.updateInfo

        when {
            gatt == null || _state.value.link != LinkState.READY -> return failUpdate("Not connected")
            transfer != null || _state.value.updateProgress.active -> return
            info == null -> return failUpdate("This dispenser's firmware cannot be updated over Bluetooth")
            info.protocol != DispenserProtocol.UPDATE_PROTOCOL ->
                return failUpdate("This dispenser speaks a different update protocol (${info.protocol})")
            image.bytes.size > info.maxImageSize -> return failUpdate("The image is too large for the dispenser")
        }

        transfer = Transfer(image, info.window)

        /*
         * The shortest connection interval and the 2M PHY are what make the
         * transfer quick; both go back to normal once it is over. The phone may
         * refuse either, in which case it is only slower.
         */
        gatt.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            gatt.setPreferredPhy(
                BluetoothDevice.PHY_LE_2M_MASK,
                BluetoothDevice.PHY_LE_2M_MASK,
                BluetoothDevice.PHY_OPTION_NO_PREFERRED,
            )
        }

        setUpdate(
            UpdateProgress(
                phase = UpdatePhase.STARTING,
                total = image.bytes.size,
                targetVersion = image.version,
                message = "Preparing the dispenser",
            ),
        )

        enqueue(GattOp.Write(DispenserProtocol.UPDATE_UUID, DispenserProtocol.encodeUpdateBegin(image.bytes.size, image.sha256)))
        armUpdateWatchdog()
    }

    /** Stop an update that has not been committed yet. Main thread only. */
    fun cancelUpdate() {
        if (transfer == null) {
            return
        }

        failUpdate("Cancelled")
    }

    /** Forget how the last update went, so the screen stops showing it. */
    fun clearUpdate() {
        if (!_state.value.updateProgress.active) {
            setUpdate(UpdateProgress())
        }
    }

    private fun enqueue(op: GattOp) {
        handler.post {
            pending.addLast(op)
            pump()
        }
    }

    /* Main thread only. Starts the next operation, skipping any that cannot even be started. */
    private fun pump() {
        while (inFlight == null) {
            val gatt = gatt ?: return clearQueue()
            val op = pending.removeFirstOrNull() ?: nextImagePacket() ?: return

            /*
             * BluetoothGatt throws on arguments it will not send, a value over
             * 512 bytes being the one that has bitten. That is a bug here, not
             * back pressure, so it ends an update rather than being retried,
             * and it never takes the app down with it.
             */
            val started = try {
                start(gatt, op)
            } catch (e: IllegalArgumentException) {
                Log.e(TAG, "Android refused ${op::class.simpleName} of ${op.uuid}", e)

                if (op is GattOp.Write && op.imageOffset >= 0) {
                    failUpdate("Android refused an image packet: ${e.message}")
                    continue
                }

                failedToStart(op)
                continue
            }

            if (started) {
                inFlight = op
                continue
            }

            /*
             * The stack turns a write command away while its own buffers are
             * full. That is back pressure, not failure, so the packet is put
             * back and tried again shortly.
             */
            if (op is GattOp.Write && op.imageOffset >= 0) {
                transfer?.let { it.sendOffset = minOf(it.sendOffset, op.imageOffset) }
                handler.postDelayed({ pump() }, BUSY_RETRY_MS)
                return
            }

            failedToStart(op)
        }
    }

    /* The next slice of the image, if the firmware is ready for it and the window has room */
    private fun nextImagePacket(): GattOp? {
        val transfer = transfer ?: return null
        val size = transfer.image.bytes.size

        if (!transfer.receiving || transfer.committed || transfer.sendOffset >= size) {
            return null
        }

        val room = transfer.window - (transfer.sendOffset - transfer.written)
        if (room <= 0) {
            return null
        }

        val payload = minOf(mtu - ATT_WRITE_HEADER - DispenserProtocol.IMAGE_OFFSET_BYTES, DispenserProtocol.IMAGE_MAX_PAYLOAD)
        val length = minOf(payload, size - transfer.sendOffset, room)
        val offset = transfer.sendOffset

        transfer.sendOffset += length

        return GattOp.Write(
            DispenserProtocol.IMAGE_UUID,
            DispenserProtocol.encodeImagePacket(transfer.image.bytes, offset, length),
            noResponse = true,
            imageOffset = offset,
        )
    }

    /* Main thread. Everything the firmware says about the update comes through here. */
    private fun onUpdateNotice(notice: DispenserProtocol.UpdateNotice) {
        val transfer = transfer

        when (notice.event) {
            DispenserProtocol.UpdateEvent.PROGRESS -> if (transfer != null) {
                transfer.written = maxOf(transfer.written, notice.written.toInt())
                armUpdateWatchdog()
                reportSending(transfer)

                if (transfer.receiving && !transfer.committed && transfer.written >= transfer.image.bytes.size) {
                    transfer.committed = true
                    setUpdate(_state.value.updateProgress.copy(phase = UpdatePhase.VERIFYING, message = "Checking the image"))
                    enqueue(GattOp.Write(DispenserProtocol.UPDATE_UUID, DispenserProtocol.UPDATE_COMMIT_COMMAND))
                }
            }

            /* A packet went missing; carry on from where the firmware's copy stops */
            DispenserProtocol.UpdateEvent.RESYNC -> if (transfer != null && !transfer.committed) {
                Log.w(TAG, "Resending from ${notice.expected}")
                transfer.sendOffset = notice.expected.toInt()
                armUpdateWatchdog()
            }

            DispenserProtocol.UpdateEvent.STATUS -> when (notice.state) {
                DispenserProtocol.UpdateState.RECEIVING -> if (transfer != null && !transfer.receiving) {
                    transfer.receiving = true
                    armUpdateWatchdog()
                    reportSending(transfer)
                }

                DispenserProtocol.UpdateState.VERIFYING ->
                    setUpdate(_state.value.updateProgress.copy(phase = UpdatePhase.VERIFYING, message = "Checking the image"))

                DispenserProtocol.UpdateState.DONE -> {
                    this.transfer = null
                    handler.removeCallbacks(updateWatchdog)
                    setUpdate(
                        _state.value.updateProgress.copy(
                            phase = UpdatePhase.RESTARTING,
                            written = _state.value.updateProgress.total,
                            message = "Restarting the dispenser",
                        ),
                    )
                }

                DispenserProtocol.UpdateState.FAILED -> if (transfer != null) {
                    failUpdate("The dispenser stopped the update: ${DispenserProtocol.updateErrorText(notice.error)}", abort = false)
                }

                else -> Unit
            }

            DispenserProtocol.UpdateEvent.UNKNOWN -> Unit
        }

        pump()
    }

    private fun reportSending(transfer: Transfer) {
        val seconds = (SystemClock.elapsedRealtime() - transfer.startedAt) / 1000.0

        setUpdate(
            _state.value.updateProgress.copy(
                phase = if (transfer.committed) UpdatePhase.VERIFYING else UpdatePhase.SENDING,
                written = transfer.written,
                bytesPerSecond = if (seconds > 0.5) (transfer.written / seconds).toInt() else 0,
                message = if (transfer.committed) "Checking the image" else "Sending the firmware",
            ),
        )
    }

    /*
     * The firmware has gone quiet. It gives up on its own after fifteen seconds
     * without data, so this only has to be a little longer to be sure both
     * ends agree the update is over.
     */
    private val updateWatchdog = Runnable { failUpdate("The dispenser stopped answering") }

    /*
     * Some Android versions never answer an MTU request once the MTU has
     * already been agreed, which would hold the queue up for good. Without an
     * answer the MTU is taken to be the default: an update then goes out in
     * small packets, slowly but correctly, where guessing high could have had
     * packets cut short.
     */
    private val mtuTimeout = Runnable {
        if (inFlight is GattOp.Mtu) {
            Log.w(TAG, "No answer to the MTU request, carrying on with $mtu")
            finished()
        }
    }

    private fun armUpdateWatchdog() {
        handler.removeCallbacks(updateWatchdog)
        handler.postDelayed(updateWatchdog, UPDATE_WATCHDOG_MS)
    }

    /* Main thread. Ends a transfer the app is still running, and tells the firmware unless it was the one to stop. */
    private fun failUpdate(message: String, abort: Boolean = true) {
        handler.removeCallbacks(updateWatchdog)
        handler.removeCallbacks(reconnectDeadline)

        val hadTransfer = transfer != null
        transfer = null

        gatt?.let { gatt ->
            if (hadTransfer && abort) {
                enqueue(GattOp.Write(DispenserProtocol.UPDATE_UUID, DispenserProtocol.UPDATE_ABORT_COMMAND))
            }

            gatt.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_BALANCED)
        }

        Log.w(TAG, "Update failed: $message")
        setUpdate(_state.value.updateProgress.copy(phase = UpdatePhase.FAILED, message = message))
    }

    /*
     * The dispenser restarts into the new image, which drops the link. The
     * app goes looking for it again, and only calls the update done once the
     * version it reads back is the one that was sent: a new image that never
     * gets as far as answering is rolled back by the bootloader, and then the
     * old version is what comes back.
     */
    private val reconnectAfterUpdate = Runnable { start() }

    private val reconnectDeadline = Runnable {
        failUpdate("The dispenser did not come back after restarting", abort = false)
    }

    /*
     * Start the connection over from service discovery, keeping the link.
     * Returns false once it has been tried often enough on this connection.
     */
    private fun rediscover(gatt: BluetoothGatt, reason: String): Boolean {
        if (rediscoveries >= MAX_REDISCOVERIES) {
            Log.w(TAG, "Not rediscovering again: $reason")
            return false
        }

        rediscoveries++
        Log.i(TAG, "Discovering services again: $reason")

        awaitingDiscovery = true
        clearQueue()
        handler.removeCallbacks(mtuTimeout)

        handler.postDelayed({
            if (this.gatt === gatt) {
                gatt.discoverServices()
            }
        }, REDISCOVER_DELAY_MS)

        return true
    }

    private fun onDisconnectedDuringUpdate() {
        val progress = _state.value.updateProgress

        when {
            /*
             * The dispenser came back but the link did not hold, which a board
             * that has only just started can do. Keep looking until the
             * deadline rather than calling a probably successful update failed.
             */
            progress.phase == UpdatePhase.RECONNECTING -> {
                handler.removeCallbacks(reconnectAfterUpdate)
                handler.postDelayed(reconnectAfterUpdate, RECONNECT_DELAY_MS)
            }

            /*
             * A link that went while the image was being checked may have gone
             * because the dispenser restarted before its last notification got
             * out, so that is treated as a restart too and settled by the
             * version on the way back.
             */
            progress.phase == UpdatePhase.RESTARTING ||
                (progress.phase == UpdatePhase.VERIFYING && transfer?.committed == true) -> {
                transfer = null
                handler.removeCallbacks(updateWatchdog)
                setUpdate(progress.copy(phase = UpdatePhase.RECONNECTING, message = "Waiting for the dispenser to come back"))
                handler.postDelayed(reconnectAfterUpdate, RECONNECT_DELAY_MS)
                handler.postDelayed(reconnectDeadline, RECONNECT_DEADLINE_MS)
            }

            progress.active -> failUpdate("Lost the connection to the dispenser", abort = false)
        }
    }

    private fun onUpdateInfo(info: DispenserProtocol.UpdateInfo) {
        update(updateInfo = info)

        val progress = _state.value.updateProgress
        if (progress.phase != UpdatePhase.RECONNECTING) {
            return
        }

        handler.removeCallbacks(reconnectDeadline)

        if (info.version == progress.targetVersion) {
            setUpdate(progress.copy(phase = UpdatePhase.DONE, message = "Updated to ${info.version}"))
        } else {
            setUpdate(
                progress.copy(
                    phase = UpdatePhase.FAILED,
                    message = "The dispenser came back on ${info.version}, so the new firmware was rolled back",
                ),
            )
        }
    }

    private fun setUpdate(progress: UpdateProgress) {
        update(updateProgress = progress)

        if (!progress.active) {
            gatt?.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_BALANCED)
        }
    }

    private fun clearQueue() {
        pending.clear()
        inFlight = null
    }

    /* Called from the GATT callbacks once the operation in flight has come back */
    private fun finished() {
        inFlight = null
        pump()
    }

    private fun start(gatt: BluetoothGatt, op: GattOp): Boolean {
        if (op is GattOp.Mtu) {
            val started = gatt.requestMtu(DESIRED_MTU)
            if (started) {
                handler.postDelayed(mtuTimeout, MTU_TIMEOUT_MS)
            }
            return started
        }

        val characteristic = gatt
            .getService(DispenserProtocol.SERVICE_UUID)
            ?.getCharacteristic(op.uuid)

        /*
         * A bonded phone does not re-discover services, so a dispenser whose
         * firmware gained a characteristic after pairing can be offered from
         * the phone cache without it. Saying so beats waiting for an answer
         * that can never come back.
         */
        if (characteristic == null) {
            Log.w(TAG, "The dispenser service has no ${op.uuid} characteristic")

            /* Firmware from before updates over Bluetooth has none to offer, which is not a stale cache */
            if (op.uuid != DispenserProtocol.UPDATE_UUID || op is GattOp.Write) {
                update(servicesIncomplete = true)
            }
            return false
        }

        return when (op) {
            is GattOp.Read -> gatt.readCharacteristic(characteristic)
            is GattOp.Mtu -> false
            is GattOp.Write -> write(
                gatt,
                characteristic,
                op.payload,
                if (op.noResponse) {
                    BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                } else {
                    BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                },
            )
        }
    }

    private fun write(
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        payload: ByteArray,
        writeType: Int,
    ): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeCharacteristic(characteristic, payload, writeType) == BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            run {
                characteristic.writeType = writeType
                characteristic.value = payload
                gatt.writeCharacteristic(characteristic)
            }
        }

    private fun failedToStart(op: GattOp) {
        Log.w(TAG, "Could not start ${op::class.simpleName} of ${op.uuid}")

        if (op !is GattOp.Write) {
            return
        }

        when (op.uuid) {
            DispenserProtocol.COMMAND_UUID -> update(detail = "Busy, try again")
            DispenserProtocol.UPDATE_UUID -> if (transfer != null) {
                failUpdate("Could not reach the dispenser", abort = false)
            }
            else -> update(
                configBusy = false,
                configNote = "Could not reach the dispenser, try again",
                configFailed = true,
            )
        }
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val found = result.device ?: return

            handler.removeCallbacks(scanTimeout)
            stopScan()
            connect(found)
        }

        override fun onScanFailed(errorCode: Int) {
            handler.removeCallbacks(scanTimeout)
            scanning = false
            update(LinkState.FAILED, detail = "Scan failed ($errorCode)")
        }
    }

    private val scanTimeout = Runnable {
        stopScan()
        update(LinkState.NOT_FOUND, detail = "Is the dispenser powered up?")
    }

    /*
     * A refused bond normally comes back as BOND_NONE, but a dispenser that
     * drops the request without answering leaves the stack with nothing to
     * broadcast, and the UI would sit in PAIRING for good. Android gives no
     * public way to cancel a bond in flight, so the timer only stops waiting
     * on it; a bond that lands late is picked up by the next attempt, which
     * finds the device already bonded.
     */
    private val pairingTimeout = Runnable {
        unregisterBondReceiver()
        update(LinkState.REJECTED, detail = "Reset the dispenser and try within a minute")
    }

    private fun stopScan() {
        if (!scanning) {
            return
        }

        scanning = false
        adapter?.bluetoothLeScanner?.stopScan(scanCallback)
    }

    private fun connect(target: BluetoothDevice) {
        device = target

        if (target.bondState == BluetoothDevice.BOND_BONDED) {
            openGatt(target)
            return
        }

        /*
         * Pairing is what actually needs the firmware's window to be open, so
         * it is worth doing on its own and reporting on its own.
         */
        registerBondReceiver()
        update(LinkState.PAIRING, detail = "Pairing with the dispenser")

        if (!target.createBond()) {
            unregisterBondReceiver()
            update(LinkState.FAILED, detail = "Could not start pairing")
            return
        }

        handler.postDelayed(pairingTimeout, PAIRING_TIMEOUT_MS)
    }

    private fun openGatt(target: BluetoothDevice) {
        handler.removeCallbacks(pairingTimeout)
        unregisterBondReceiver()
        update(LinkState.CONNECTING)

        retriedAfterAuthError = false
        refreshedCache = false
        rediscoveries = 0
        awaitingDiscovery = false
        gatt = target.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)

        handler.removeCallbacks(setupWatchdog)
        handler.postDelayed(setupWatchdog, SETUP_TIMEOUT_MS)
    }

    private val bondReceiver = object : BroadcastReceiver() {
        override fun onReceive(receiverContext: Context?, intent: Intent?) {
            if (intent?.action != BluetoothDevice.ACTION_BOND_STATE_CHANGED) {
                return
            }

            val target = device ?: return
            val changed = intentDevice(intent)
            if (changed?.address != target.address) {
                return
            }

            when (intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.ERROR)) {
                BluetoothDevice.BOND_BONDED -> openGatt(target)

                /*
                 * The dispenser hangs up on an unbonded phone once its pairing
                 * window has shut, which is what a failed bond almost always
                 * means here.
                 */
                BluetoothDevice.BOND_NONE -> {
                    handler.removeCallbacks(pairingTimeout)
                    unregisterBondReceiver()
                    update(LinkState.REJECTED, detail = "Reset the dispenser and try within a minute")
                }

                else -> Unit
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun intentDevice(intent: Intent): BluetoothDevice? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        }

    private fun registerBondReceiver() {
        if (bondReceiverRegistered) {
            return
        }

        ContextCompat.registerReceiver(
            context,
            bondReceiver,
            IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        bondReceiverRegistered = true
    }

    private fun unregisterBondReceiver() {
        if (!bondReceiverRegistered) {
            return
        }

        context.unregisterReceiver(bondReceiver)
        bondReceiverRegistered = false
    }

    /*
     * Android calls these on a binder thread. Every one is handed to the main
     * thread before it touches anything, so the state, the queue and an update
     * in progress are only ever changed from one thread and two callbacks can
     * never overwrite each other's half of the state. The older overloads hand
     * the value over in the characteristic itself, which the stack reuses, so
     * those are copied before the hop.
     */
    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            handler.post { gattEvents.onConnectionStateChange(gatt, status, newState) }
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            handler.post { gattEvents.onMtuChanged(gatt, mtu, status) }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            handler.post { gattEvents.onServicesDiscovered(gatt, status) }
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            handler.post { gattEvents.onDescriptorWrite(gatt, descriptor, status) }
        }

        override fun onServiceChanged(gatt: BluetoothGatt) {
            handler.post { gattEvents.onServiceChanged(gatt) }
        }

        override fun onCharacteristicWrite(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int,
        ) {
            handler.post { gattEvents.onCharacteristicWrite(gatt, characteristic, status) }
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            handler.post { onNotification(characteristic.uuid, value) }
        }

        @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            val value = characteristic.value?.copyOf() ?: return
            handler.post { onNotification(characteristic.uuid, value) }
        }

        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
            status: Int,
        ) {
            handler.post { onRead(characteristic.uuid, value.takeIf { status == BluetoothGatt.GATT_SUCCESS }) }
        }

        @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int,
        ) {
            val value = characteristic.value?.copyOf()?.takeIf { status == BluetoothGatt.GATT_SUCCESS }
            handler.post { onRead(characteristic.uuid, value) }
        }
    }

    /* The callbacks themselves, always on the main thread */
    private val gattEvents = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothGatt.STATE_CONNECTED) {
                gatt.discoverServices()
                return
            }

            if (newState != BluetoothGatt.STATE_DISCONNECTED) {
                return
            }

            gatt.close()

            /* stop() may have moved on already, and then this link is not the one to report on */
            if (this@DispenserClient.gatt !== gatt) {
                return
            }

            this@DispenserClient.gatt = null
            clearQueue()

            /*
             * Being hung up on before any service was discovered is the shape
             * of the firmware turning an unbonded phone away.
             */
            if (_state.value.link == LinkState.CONNECTING) {
                update(LinkState.REJECTED, detail = "Reset the dispenser and try within a minute")
            } else {
                disconnected(LinkState.STOPPED, "Disconnected")
            }

            onDisconnectedDuringUpdate()
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                this@DispenserClient.mtu = mtu
            }
            Log.i(TAG, "ATT MTU is ${this@DispenserClient.mtu}")

            /* Android also reports MTU changes nobody asked for; only one that was asked for ends a queued op */
            if (inFlight is GattOp.Mtu) {
                handler.removeCallbacks(mtuTimeout)
                finished()
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            awaitingDiscovery = false

            val service = gatt.getService(DispenserProtocol.SERVICE_UUID)
            val characteristic = service?.getCharacteristic(DispenserProtocol.STATUS_UUID)

            if (status != BluetoothGatt.GATT_SUCCESS || characteristic == null) {
                /*
                 * A discovery that overlaps one Android started by itself, after
                 * a cache refresh or a Service Changed, can come back empty. A
                 * second look is cheap; a dispenser genuinely missing its service
                 * fails every time.
                 */
                if (rediscover(gatt, "discovery came back without the dispenser service ($status)")) {
                    return
                }

                update(LinkState.FAILED, detail = "The dispenser service is missing")
                gatt.disconnect()
                return
            }

            /*
             * A phone bonded to an older firmware answers discovery from its
             * cache, which can lack the settings or the update characteristics
             * and still have the clock as read only. Throwing the cache away
             * once and discovering again picks them up without making anybody
             * pair again. After a firmware update this is the normal case.
             */
            val stale = service.getCharacteristic(DispenserProtocol.SETTINGS_UUID) == null ||
                service.getCharacteristic(DispenserProtocol.UPDATE_UUID) == null

            /*
             * The firmware never sends Service Changed (it deadlocked Android
             * 15), so the app is what keeps the cache honest: always after an
             * update, since a new image may have moved any handle, and after a
             * connection that stalled, in case a stale table was why. A refresh
             * can make the next discovery come back empty, which
             * rediscover() above copes with.
             */
            val updated = _state.value.updateProgress.phase == UpdatePhase.RECONNECTING

            if ((stale || updated || refreshOnNextConnect) && !refreshedCache) {
                refreshOnNextConnect = false
                refreshedCache = true

                if (refreshServiceCache(gatt)) {
                    Log.i(TAG, "Service cache was stale, discovering again")
                    handler.postDelayed({ gatt.discoverServices() }, REDISCOVER_DELAY_MS)
                    return
                }
            }

            /*
             * Subscribing comes first, before anything else is asked of the
             * dispenser: it is the first touch of an encrypted attribute, which
             * is what gets a bonded phone to encrypt the link, and the firmware
             * hangs up on a link that is not encrypted within ten seconds. The
             * MTU is asked for later, through the queue.
             */
            mtu = DEFAULT_MTU
            subscribe(gatt, characteristic)
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            /* An answer about the table that was just thrown away; the rediscovery subscribes afresh */
            if (descriptor.uuid != CCCD_UUID || awaitingDiscovery) {
                return
            }

            if (status == BluetoothGatt.GATT_SUCCESS) {
                /* The status first, then the update characteristic on a firmware that has one */
                val updateCharacteristic = gatt.getService(DispenserProtocol.SERVICE_UUID)
                    ?.getCharacteristic(DispenserProtocol.UPDATE_UUID)

                if (descriptor.characteristic.uuid == DispenserProtocol.STATUS_UUID && updateCharacteristic != null) {
                    subscribe(gatt, updateCharacteristic)
                    return
                }

                handler.removeCallbacks(setupWatchdog)
                setupRetries = 0
                update(LinkState.READY, detail = "")
                enqueue(GattOp.Mtu)
                enqueue(GattOp.Read(DispenserProtocol.STATUS_UUID))
                enqueue(GattOp.Read(DispenserProtocol.TIME_UUID))
                enqueue(GattOp.Read(DispenserProtocol.SCHEDULE_UUID))
                enqueue(GattOp.Read(DispenserProtocol.SETTINGS_UUID))
                enqueue(GattOp.Read(DispenserProtocol.UPDATE_UUID))
                return
            }

            /*
             * Writing the CCCD is the first thing that touches an encrypted
             * attribute, so this is where Android starts encryption. It reports
             * the failure and brings the link up behind our back, and the retry
             * then goes through.
             */
            if (isAuthError(status) && !retriedAfterAuthError) {
                retriedAfterAuthError = true
                handler.postDelayed({ subscribe(gatt, descriptor.characteristic) }, RETRY_DELAY_MS)
                return
            }

            /*
             * 133 is what a write gets when the GATT table changes under it,
             * which is what Service Changed does on Android versions too old to
             * report it through onServiceChanged().
             */
            if (status == GATT_ERROR && rediscover(gatt, "subscribing failed with $status")) {
                return
            }

            update(LinkState.FAILED, detail = "Could not subscribe ($status)")
        }

        /*
         * The dispenser says its GATT table may have changed, which a new
         * image on trial does on every connection until it is confirmed.
         * Android has already thrown its copy away, so anything in flight
         * against it is dead: start over from discovery.
         */
        override fun onServiceChanged(gatt: BluetoothGatt) {
            rediscover(gatt, "the dispenser reported Service Changed")
        }

        override fun onCharacteristicWrite(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int,
        ) {
            /* Against the old table: the queue it belonged to has already been cleared */
            if (awaitingDiscovery) {
                return
            }

            val ok = status == BluetoothGatt.GATT_SUCCESS

            when (characteristic.uuid) {
                DispenserProtocol.COMMAND_UUID -> if (!ok) {
                    update(detail = "The dispenser refused the command ($status)")
                }

                DispenserProtocol.TIME_UUID -> update(
                    configBusy = false,
                    configFailed = !ok,
                    configNote = if (ok) "Clock set" else "The dispenser refused the time ($status)",
                )

                /* 0x13 is the firmware saying a value was out of range */
                DispenserProtocol.SETTINGS_UUID -> update(
                    configBusy = false,
                    configFailed = !ok,
                    configNote = when {
                        ok -> "Settings saved"
                        status == ATT_VALUE_NOT_ALLOWED -> "The dispenser refused those settings"
                        else -> "Could not save the settings ($status)"
                    },
                )

                DispenserProtocol.UPDATE_UUID -> if (!ok) {
                    failUpdate("The dispenser refused the update ($status)", abort = false)
                }
            }

            finished()
        }
    }

    private fun onNotification(uuid: UUID, value: ByteArray) {
        when (uuid) {
            DispenserProtocol.STATUS_UUID -> onStatus(value)

            DispenserProtocol.UPDATE_UUID -> {
                val notice = DispenserProtocol.parseUpdateNotice(value)
                if (notice == null) {
                    Log.w(TAG, "Ignoring a ${value.size} byte update notification")
                    return
                }

                onUpdateNotice(notice)
            }
        }
    }

    private fun subscribe(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
        val cccd = characteristic.getDescriptor(CCCD_UUID)
        if (cccd == null) {
            update(LinkState.FAILED, detail = "The ${characteristic.uuid} characteristic cannot notify")
            return
        }

        gatt.setCharacteristicNotification(characteristic, true)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
        } else {
            @Suppress("DEPRECATION")
            run {
                cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                gatt.writeDescriptor(cccd)
            }
        }
    }

    /*
     * A read that failed still moves the queue along, so a dispenser with no
     * clock cannot keep the schedule from being read.
     */
    private fun onRead(uuid: UUID, value: ByteArray?) {
        if (awaitingDiscovery) {
            return
        }

        if (value != null) {
            when (uuid) {
                DispenserProtocol.STATUS_UUID -> onStatus(value)
                DispenserProtocol.TIME_UUID -> onClock(value)
                DispenserProtocol.SCHEDULE_UUID -> onSchedule(value)
                DispenserProtocol.SETTINGS_UUID -> onSettings(value)
                DispenserProtocol.UPDATE_UUID -> DispenserProtocol.parseUpdateInfo(value)?.let { onUpdateInfo(it) }
            }
        }

        finished()
    }

    private fun onSettings(value: ByteArray) {
        val settings = DispenserProtocol.parseSettings(value)
        if (settings == null) {
            Log.w(TAG, "Ignoring ${value.size} bytes of settings in a layout this app does not know")
            return
        }

        update(settings = settings)
    }

    /*
     * BluetoothGatt.refresh() throws away the phone's cached copy of the
     * dispenser's services. It is hidden API, but it has been there since
     * Android 4.3 and is on the list apps may still reach; when it is not,
     * the app falls back to asking for the dispenser to be paired again.
     */
    private fun refreshServiceCache(gatt: BluetoothGatt): Boolean =
        try {
            gatt.javaClass.getMethod("refresh").invoke(gatt) as? Boolean ?: false
        } catch (e: ReflectiveOperationException) {
            Log.w(TAG, "Could not refresh the service cache", e)
            false
        }

    /* Everything learned over the link goes with it */
    private fun disconnected(link: LinkState, detail: String) {
        update(
            link,
            status = null,
            clock = null,
            schedule = null,
            settings = null,
            servicesIncomplete = false,
            detail = detail,
            configBusy = false,
            configNote = "",
            configFailed = false,
        )
    }

    private fun onClock(value: ByteArray) {
        val clock = DispenserProtocol.parseClock(value)
        if (clock == null) {
            Log.w(TAG, "Ignoring a ${value.size} byte clock")
            return
        }

        update(clock = clock)
    }

    private fun onSchedule(value: ByteArray) {
        val schedule = DispenserProtocol.parseSchedule(value)
        if (schedule == null) {
            Log.w(TAG, "Ignoring a ${value.size} byte schedule")
            return
        }

        update(schedule = schedule)
    }

    private fun onStatus(value: ByteArray) {
        val status = DispenserProtocol.parseStatus(value)
        if (status == null) {
            Log.w(TAG, "Ignoring a ${value.size} byte status")
            return
        }

        update(LinkState.READY, status = status, detail = "")
    }

    private fun isAuthError(status: Int): Boolean =
        status == GATT_INSUFFICIENT_AUTHENTICATION || status == GATT_INSUFFICIENT_ENCRYPTION

    private fun update(
        link: LinkState = _state.value.link,
        status: DispenserProtocol.Status? = _state.value.status,
        clock: DispenserProtocol.Clock? = _state.value.clock,
        schedule: DispenserProtocol.Schedule? = _state.value.schedule,
        settings: DispenserProtocol.Settings? = _state.value.settings,
        servicesIncomplete: Boolean = _state.value.servicesIncomplete,
        detail: String = _state.value.detail,
        configBusy: Boolean = _state.value.configBusy,
        configNote: String = _state.value.configNote,
        configFailed: Boolean = _state.value.configFailed,
        updateInfo: DispenserProtocol.UpdateInfo? = _state.value.updateInfo,
        updateProgress: UpdateProgress = _state.value.updateProgress,
    ) {
        _state.value = DispenserState(
            link = link,
            status = status,
            clock = clock,
            schedule = schedule,
            settings = settings,
            servicesIncomplete = servicesIncomplete,
            detail = detail,
            configBusy = configBusy,
            configNote = configNote,
            configFailed = configFailed,
            updateInfo = updateInfo,
            updateProgress = updateProgress,
        )
    }

    private companion object {
        const val TAG = "DispenserClient"
        const val SCAN_TIMEOUT_MS = 15_000L

        /* Pairing with no passkey to exchange takes a moment; this is only a backstop */
        const val PAIRING_TIMEOUT_MS = 30_000L
        const val RETRY_DELAY_MS = 600L

        /* Gives the stack a moment to finish dropping the cache before it is asked to rebuild it */
        const val REDISCOVER_DELAY_MS = 500L

        /* ATT "value not allowed", which the firmware answers settings out of range with */
        const val ATT_VALUE_NOT_ALLOWED = 0x13

        const val DEFAULT_MTU = 23
        const val DESIRED_MTU = 517
        const val MTU_TIMEOUT_MS = 2_000L

        /* android.bluetooth.BluetoothGatt.GATT_ERROR is hidden, but 133 is what the stack reports */
        const val GATT_ERROR = 133
        const val MAX_REDISCOVERIES = 3

        /* Discovery, encryption and two subscriptions take a second or two; fifteen means stuck */
        const val SETUP_TIMEOUT_MS = 15_000L
        const val SETUP_RETRY_DELAY_MS = 1_000L
        const val MAX_SETUP_RETRIES = 1

        /* Opcode and handle in front of every ATT write */
        const val ATT_WRITE_HEADER = 3

        /* How soon to try a write command again that the stack had no room for */
        const val BUSY_RETRY_MS = 10L

        /* A little longer than the firmware's own fifteen seconds without data */
        const val UPDATE_WATCHDOG_MS = 20_000L

        /* The dispenser restarts, then gets its radio up; looking straight away only finds nothing */
        const val RECONNECT_DELAY_MS = 3_000L
        const val RECONNECT_DEADLINE_MS = 60_000L

        /* android.bluetooth does not expose these, but the stack returns them */
        const val GATT_INSUFFICIENT_AUTHENTICATION = 5
        const val GATT_INSUFFICIENT_ENCRYPTION = 15

        val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
}
