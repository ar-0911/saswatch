package dev.saswatch

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.BluetoothLeAdvertiser
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelUuid
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import dev.saswatch.ble.Ancs
import dev.saswatch.ble.AncsClient
import dev.saswatch.ble.GattOpQueue

/**
 * The long-running Bluetooth "daemon".
 *
 * A *foreground service* is Android's way to say "this process is doing
 * something the user cares about, don't kill it". It must show a permanent
 * notification (like a systemd unit that must show up in `ps`).
 *
 * What it does, in order:
 *   1. ADVERTISE: broadcast "I'm here, and I'd like ANCS" (a service *solicitation*).
 *      iOS shows accessories that solicit ANCS in Settings → Bluetooth.  [UNVERIFIED on iOS 27]
 *   2. ACCEPT: the iPhone connects to us. On the radio link the iPhone is the
 *      "central" (client) and we're the "peripheral", like an inbound TCP connection.
 *   3. PAIR: if not bonded yet, we ask to pair. iOS shows a "Pair?" pop-up. Bonding
 *      exchanges long-term keys, like accepting an SSH host key, and is required
 *      before iOS will share notifications.
 *   4. CLIENT: over the SAME link we act as a GATT *client* and open the iPhone's
 *      ANCS service. (Roles at the radio layer and the data layer are independent.)
 */
@SuppressLint("MissingPermission") // MainActivity only starts us after the permissions are granted.
class BleBridgeService : Service() {

    companion object {
        private const val ACTION_START = "dev.saswatch.action.START"
        private const val ACTION_STOP = "dev.saswatch.action.STOP"
        private const val CHANNEL_BRIDGE = "bridge"
        private const val ONGOING_ID = 1

        fun start(ctx: Context) {
            ctx.startForegroundService(Intent(ctx, BleBridgeService::class.java).setAction(ACTION_START))
        }

        fun stop(ctx: Context) {
            ctx.startService(Intent(ctx, BleBridgeService::class.java).setAction(ACTION_STOP))
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private lateinit var btManager: BluetoothManager
    private val adapter: BluetoothAdapter? get() = btManager.adapter

    private var running = false
    private var advertiser: BluetoothLeAdvertiser? = null
    private var advertising = false
    private var gattServer: BluetoothGattServer? = null
    private var peer: BluetoothDevice? = null
    private var gatt: BluetoothGatt? = null
    private var discoverAttempts = 0

    private val queue = GattOpQueue()

    private val ancs = AncsClient(queue, object : AncsClient.Listener {
        override fun onNotification(n: Ancs.Notification, event: Ancs.Event) {
            // Phase 1a: logging is the whole goal. Phase 1b shows these on the watch.
        }

        override fun onRemoved(uid: Long) {}
    })

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        btManager = getSystemService(BluetoothManager::class.java)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            shutdown()
            stopSelf()
            return START_NOT_STICKY
        }
        startInForeground()
        if (!running) {
            running = true
            startUp()
        }
        // START_STICKY: if Android kills us for memory, restart us (like Restart=always).
        return START_STICKY
    }

    override fun onDestroy() {
        shutdown()
        super.onDestroy()
    }

    // ---------------------------------------------------------------- lifecycle

    private fun startUp() {
        val a = adapter
        if (a == null || !a.isEnabled) {
            BridgeLog.status("Bluetooth is off")
            return
        }
        BridgeLog.i("Watch Bluetooth name: ${a.name}")
        ContextCompat.registerReceiver(
            this, bondReceiver,
            IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED),
            ContextCompat.RECEIVER_EXPORTED,
        )
        // A GATT server with no services: it exists so the iPhone can connect *to* us
        // and so we hear about that connection.
        gattServer = btManager.openGattServer(this, serverCallback)
        startAdvertising(withName = true)
    }

    private fun shutdown() {
        if (!running) return
        running = false
        stopAdvertising()
        runCatching { unregisterReceiver(bondReceiver) }
        queue.clear()
        ancs.detach()
        gatt?.let { runCatching { it.disconnect(); it.close() } }
        gatt = null
        gattServer?.let { runCatching { it.close() } }
        gattServer = null
        peer = null
        BridgeLog.status("Stopped")
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    private fun startInForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_BRIDGE, "iPhone link", NotificationManager.IMPORTANCE_LOW),
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val n: Notification = NotificationCompat.Builder(this, CHANNEL_BRIDGE)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("saswatch")
            .setContentText("iPhone bridge running")
            .setOngoing(true)
            .setContentIntent(open)
            .build()
        startForeground(ONGOING_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
    }

    // ---------------------------------------------------------------- advertising

    private fun startAdvertising(withName: Boolean) {
        if (advertising) return
        val adv = adapter?.bluetoothLeAdvertiser ?: run {
            BridgeLog.w("This watch can't advertise BLE")
            return
        }
        advertiser = adv
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM)
            .setConnectable(true)
            .setTimeout(0)
            .build()
        // The advert packet: max 31 bytes. The 128-bit ANCS UUID alone takes 18.
        val data = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .addServiceSolicitationUuid(ParcelUuid(Ancs.SERVICE))
            .build()
        // The "scan response" is a second 31-byte packet sent when a scanner asks. Name goes here.
        val scanResponse = AdvertiseData.Builder()
            .setIncludeDeviceName(withName)
            .build()
        val cb = AdvertiseCallbackImpl(withName)
        currentAdvertiseCallback = cb
        adv.startAdvertising(settings, data, scanResponse, cb)
    }

    private inner class AdvertiseCallbackImpl(val withName: Boolean) : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings?) {
            advertising = true
            BridgeLog.status("Advertising (ANCS)${if (withName) "" else ", no name"}")
        }

        override fun onStartFailure(errorCode: Int) {
            advertising = false
            if (errorCode == ADVERTISE_FAILED_DATA_TOO_LARGE && withName) {
                BridgeLog.w("Watch name too long for the advert, retrying without it")
                main.post { startAdvertising(withName = false) }
            } else if (errorCode == ADVERTISE_FAILED_ALREADY_STARTED) {
                advertising = true
            } else {
                BridgeLog.status("Advertising failed (code $errorCode)")
            }
        }
    }

    private var currentAdvertiseCallback: AdvertiseCallback? = null

    private fun stopAdvertising() {
        val adv = advertiser
        val cb = currentAdvertiseCallback
        if (adv != null && cb != null) runCatching { adv.stopAdvertising(cb) }
        currentAdvertiseCallback = null
        advertising = false
    }

    // ---------------------------------------------------------------- incoming link

    private val serverCallback = object : BluetoothGattServerCallback() {
        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
            main.post { onLinkStateChange(device, newState) }
        }
    }

    private fun onLinkStateChange(device: BluetoothDevice, newState: Int) {
        if (!running) return
        when (newState) {
            BluetoothProfile.STATE_CONNECTED -> {
                BridgeLog.i("Incoming link from ${device.address} (bond=${bondName(device.bondState)})")
                if (gatt != null) return // already talking to an iPhone
                peer = device
                if (device.bondState == BluetoothDevice.BOND_BONDED) {
                    connectClient(device)
                } else {
                    BridgeLog.status("Pairing… accept on iPhone and watch")
                    if (!device.createBond()) BridgeLog.w("createBond() refused")
                }
            }
            BluetoothProfile.STATE_DISCONNECTED -> {
                BridgeLog.i("Link from ${device.address} closed")
                if (device == peer) onPeerGone()
            }
        }
    }

    private val bondReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val device = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                ?: return
            val state = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.ERROR)
            val prev = intent.getIntExtra(BluetoothDevice.EXTRA_PREVIOUS_BOND_STATE, BluetoothDevice.ERROR)
            BridgeLog.i("Bond ${device.address}: ${bondName(prev)} → ${bondName(state)}")
            if (device != peer) return
            when (state) {
                BluetoothDevice.BOND_BONDED -> {
                    BridgeLog.status("Paired ✔")
                    connectClient(device)
                }
                BluetoothDevice.BOND_NONE -> if (prev == BluetoothDevice.BOND_BONDING) {
                    BridgeLog.status("Pairing failed or was declined")
                }
            }
        }
    }

    // ---------------------------------------------------------------- outgoing GATT client

    private fun connectClient(device: BluetoothDevice) {
        if (gatt != null) return
        BridgeLog.i("Opening GATT client to ${device.address}")
        discoverAttempts = 0
        gatt = device.connectGatt(this, false, clientCallback, BluetoothDevice.TRANSPORT_LE)
    }

    private fun onPeerGone() {
        queue.clear()
        ancs.detach()
        gatt?.let { runCatching { it.close() } }
        gatt = null
        peer = null
        BridgeLog.status("Disconnected, advertising again")
        stopAdvertising()
        startAdvertising(withName = true)
    }

    private fun discover(g: BluetoothGatt) {
        queue.enqueue("discover services") { g.discoverServices() }
    }

    private val clientCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            main.post {
                if (g != gatt) return@post
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    BridgeLog.status("Connected to iPhone")
                    // Bigger packets = fewer round-trips for long messages.
                    queue.enqueue("request MTU") { g.requestMtu(185) }
                    discover(g)
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    BridgeLog.i("GATT client disconnected (status $status)")
                    onPeerGone()
                }
            }
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            main.post {
                BridgeLog.i("MTU $mtu (status $status)")
                queue.done()
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            main.post {
                queue.done()
                onServices(g)
            }
        }

        override fun onServiceChanged(g: BluetoothGatt) {
            // iOS can reveal more services after pairing. Look again.
            main.post {
                BridgeLog.i("iPhone says its services changed, rediscovering")
                discover(g)
            }
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            main.post {
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    BridgeLog.i("Subscribed to ${d.characteristic.uuid.short()}")
                } else {
                    BridgeLog.w("Subscribe to ${d.characteristic.uuid.short()} failed, status $status")
                }
                queue.done()
            }
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            main.post {
                ancs.onCharacteristicWrite(c.uuid, status)
                queue.done()
            }
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            main.post {
                if (!ancs.onCharacteristicChanged(c.uuid, value)) {
                    BridgeLog.i("Push from ${c.uuid.short()} (${value.size} bytes)")
                }
            }
        }
    }

    private fun onServices(g: BluetoothGatt) {
        val ancsService = g.getService(Ancs.SERVICE)
        if (ancsService == null) {
            BridgeLog.i("iPhone services: " + g.services.joinToString { it.uuid.short() })
            if (discoverAttempts++ < 3) {
                BridgeLog.w("ANCS not visible yet, retrying in 3 s")
                main.postDelayed({ if (gatt == g) discover(g) }, 3_000)
            } else {
                BridgeLog.status("iPhone didn't offer ANCS")
            }
            return
        }
        if (!ancs.isAttached && ancs.attach(g, ancsService)) {
            BridgeLog.status("ANCS ready: send yourself a message")
        }
    }

    private fun bondName(s: Int) = when (s) {
        BluetoothDevice.BOND_NONE -> "none"
        BluetoothDevice.BOND_BONDING -> "bonding"
        BluetoothDevice.BOND_BONDED -> "bonded"
        else -> "?"
    }
}

/** First 8 hex chars of a UUID: enough to tell services apart in logs. */
fun java.util.UUID.short(): String = toString().substring(0, 8)
