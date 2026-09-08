package com.attodevices.treatdispenser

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
    /* The service is missing a characteristic we expected, so some readings will never arrive */
    val servicesIncomplete: Boolean = false,
    val detail: String = "",
)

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

    /* One GATT operation is in flight at a time; the UI has nothing to do that needs more */
    private var retriedAfterAuthError = false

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
        stopScan()
        unregisterBondReceiver()

        gatt?.close()
        gatt = null

        update(
            LinkState.STOPPED,
            status = null,
            clock = null,
            schedule = null,
            servicesIncomplete = false,
        )
    }

    /**
     * Ask the dispenser to home the drum, or to move it one slot either way.
     *
     * The write is acknowledged long before the drum stops turning, so the
     * answer arrives as a status notification rather than as a return value.
     */
    fun send(opcode: Byte) {
        val gatt = gatt
        val characteristic = gatt
            ?.getService(DispenserProtocol.SERVICE_UUID)
            ?.getCharacteristic(DispenserProtocol.COMMAND_UUID)

        if (gatt == null || characteristic == null) {
            update(LinkState.FAILED, detail = "Not connected")
            return
        }

        retriedAfterAuthError = false
        writeCommand(gatt, characteristic, opcode)
    }

    private fun writeCommand(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, opcode: Byte) {
        val payload = byteArrayOf(opcode)

        val queued = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeCharacteristic(
                characteristic,
                payload,
                BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT,
            ) == BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            run {
                characteristic.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                characteristic.value = payload
                gatt.writeCharacteristic(characteristic)
            }
        }

        if (!queued) {
            Log.w(TAG, "Command 0x%02x was not queued".format(opcode))
            update(detail = "Busy, try again")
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

        gatt = target.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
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

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothGatt.STATE_CONNECTED) {
                gatt.discoverServices()
                return
            }

            if (newState != BluetoothGatt.STATE_DISCONNECTED) {
                return
            }

            gatt.close()
            this@DispenserClient.gatt = null

            /*
             * Being hung up on before any service was discovered is the shape
             * of the firmware turning an unbonded phone away.
             */
            if (_state.value.link == LinkState.CONNECTING) {
                update(LinkState.REJECTED, detail = "Reset the dispenser and try within a minute")
            } else {
                update(
                    LinkState.STOPPED,
                    status = null,
                    clock = null,
                    schedule = null,
                    servicesIncomplete = false,
                    detail = "Disconnected",
                )
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            val characteristic = gatt
                .getService(DispenserProtocol.SERVICE_UUID)
                ?.getCharacteristic(DispenserProtocol.STATUS_UUID)

            if (status != BluetoothGatt.GATT_SUCCESS || characteristic == null) {
                update(LinkState.FAILED, detail = "The dispenser service is missing")
                gatt.disconnect()
                return
            }

            subscribe(gatt, characteristic)
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (descriptor.uuid != CCCD_UUID) {
                return
            }

            if (status == BluetoothGatt.GATT_SUCCESS) {
                update(LinkState.READY, detail = "")
                readStatus(gatt)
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

            update(LinkState.FAILED, detail = "Could not subscribe ($status)")
        }

        override fun onCharacteristicWrite(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int,
        ) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                return
            }

            update(detail = "The dispenser refused the command ($status)")
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            if (characteristic.uuid == DispenserProtocol.STATUS_UUID) {
                onStatus(value)
            }
        }

        /* Called instead of the ByteArray overload below Android 13 */
        @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            if (characteristic.uuid == DispenserProtocol.STATUS_UUID) {
                onStatus(characteristic.value ?: return)
            }
        }

        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
            status: Int,
        ) {
            onRead(gatt, characteristic.uuid, value.takeIf { status == BluetoothGatt.GATT_SUCCESS })
        }

        /* Called instead of the ByteArray overload below Android 13 */
        @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int,
        ) {
            onRead(
                gatt,
                characteristic.uuid,
                characteristic.value?.takeIf { status == BluetoothGatt.GATT_SUCCESS },
            )
        }
    }

    private fun subscribe(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
        val cccd = characteristic.getDescriptor(CCCD_UUID)
        if (cccd == null) {
            update(LinkState.FAILED, detail = "The status characteristic cannot notify")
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

    private fun readStatus(gatt: BluetoothGatt) = read(gatt, DispenserProtocol.STATUS_UUID)

    /**
     * Start a read, reporting whether the characteristic was there to read.
     *
     * A bonded phone does not re-discover services, so a dispenser whose
     * firmware gained a characteristic after pairing offers it from the phone
     * cache without that characteristic in it. Saying so beats waiting for a
     * read that can never come back.
     */
    private fun read(gatt: BluetoothGatt, uuid: UUID): Boolean {
        val characteristic = gatt
            .getService(DispenserProtocol.SERVICE_UUID)
            ?.getCharacteristic(uuid)

        if (characteristic == null) {
            Log.w(TAG, "The dispenser service has no $uuid characteristic")
            update(servicesIncomplete = true)
            return false
        }

        return gatt.readCharacteristic(characteristic)
    }

    /*
     * One GATT operation is in flight at a time, so the three reads run as a
     * chain, each one starting the next as it comes back. A read that failed
     * still moves the chain along, so a dispenser with no clock cannot keep the
     * schedule from being read.
     */
    private fun onRead(gatt: BluetoothGatt, uuid: UUID, value: ByteArray?) {
        when (uuid) {
            DispenserProtocol.STATUS_UUID -> {
                value?.let { onStatus(it) }
                read(gatt, DispenserProtocol.TIME_UUID)
            }

            DispenserProtocol.TIME_UUID -> {
                value?.let { onClock(it) }
                read(gatt, DispenserProtocol.SCHEDULE_UUID)
            }

            DispenserProtocol.SCHEDULE_UUID -> value?.let { onSchedule(it) }
        }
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
        servicesIncomplete: Boolean = _state.value.servicesIncomplete,
        detail: String = _state.value.detail,
    ) {
        _state.value = DispenserState(
            link = link,
            status = status,
            clock = clock,
            schedule = schedule,
            servicesIncomplete = servicesIncomplete,
            detail = detail,
        )
    }

    private companion object {
        const val TAG = "DispenserClient"
        const val SCAN_TIMEOUT_MS = 15_000L

        /* Pairing with no passkey to exchange takes a moment; this is only a backstop */
        const val PAIRING_TIMEOUT_MS = 30_000L
        const val RETRY_DELAY_MS = 600L

        /* android.bluetooth does not expose these, but the stack returns them */
        const val GATT_INSUFFICIENT_AUTHENTICATION = 5
        const val GATT_INSUFFICIENT_ENCRYPTION = 15

        val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
}
