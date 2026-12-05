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
import dev.saswatch.ble.Ams
import kotlinx.coroutines.launch
import dev.saswatch.ble.AmsClient
import dev.saswatch.ble.Ancs
import dev.saswatch.ble.AncsClient
import dev.saswatch.ble.GattOpQueue
import dev.saswatch.health.HealthGattService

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
        const val ACTION_ANCS = "dev.saswatch.action.ANCS"
        private const val ACTION_SENSORS = "dev.saswatch.action.SENSORS"
        const val EXTRA_UID = "uid"
        const val EXTRA_ACTION_ID = "actionId"
        private const val CHANNEL_BRIDGE = "bridge"
        private const val ONGOING_ID = 1
        private const val PREFS = "bridge"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_IPHONE = "iphone_address"

        fun start(ctx: Context) {
            setEnabled(ctx, true)
            ctx.startForegroundService(Intent(ctx, BleBridgeService::class.java).setAction(ACTION_START))
        }

        fun stop(ctx: Context) {
            setEnabled(ctx, false)
            ctx.startService(Intent(ctx, BleBridgeService::class.java).setAction(ACTION_STOP))
        }

        /** Phase 4c: reconnect Samsung's sensors, e.g. after new permissions were granted. */
        fun restartSensors(ctx: Context) {
            if (isEnabled(ctx)) ctx.startService(Intent(ctx, BleBridgeService::class.java).setAction(ACTION_SENSORS))
        }

        /** Phase 3: remembered so the bridge restarts after a reboot only if you left it on. */
        fun isEnabled(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false)

        private fun setEnabled(ctx: Context, on: Boolean) =
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, on).apply()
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

    private var reconnectAttempts = 0
    /** Stalled setups in a row; only reset once ANCS is really subscribed. */
    private var stalls = 0
    /** True once ANCS Notification Source is subscribed on this connection. */
    private var ancsReady = false

    private val queue = GattOpQueue().also { q -> q.onStall = { onQueueStall(it) } }
    private lateinit var poster: NotificationPoster
    private val ams = AmsClient(queue)
    private var mediaSession: IphoneMediaSession? = null
    private val healthGatt by lazy { HealthGattService(this) }
    private val samsung by lazy { dev.saswatch.health.SamsungSensors(this) }

    private val ancs = AncsClient(queue, object : AncsClient.Listener {
        override fun onNotification(n: Ancs.Notification, event: Ancs.Event) = poster.post(n, event)
        override fun onRemoved(uid: Long) = poster.remove(uid)
    })

    private val prefs by lazy { getSharedPreferences(PREFS, Context.MODE_PRIVATE) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        btManager = getSystemService(BluetoothManager::class.java)
        Allowlist.init(this)
        poster = NotificationPoster(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            shutdown()
            stopSelf()
            return START_NOT_STICKY
        }
        startInForeground()
        if (intent?.action == ACTION_ANCS) {
            // A button on a watch notification (Answer/Decline/Clear) was tapped.
            ancs.performAction(intent.getLongExtra(EXTRA_UID, -1), intent.getIntExtra(EXTRA_ACTION_ID, Ancs.ACTION_NEGATIVE))
        }
        if (!running) {
            running = true
            startUp()
        } else if (intent?.action == ACTION_SENSORS) {
            samsung.stop()
            runCatching { samsung.start() }.onFailure { BridgeLog.w("Samsung sensors: ${it.message}") }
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
        // Phase 4: Health Services forgets our registration after a reboot/reinstall. Re-register.
        if (dev.saswatch.health.HealthSync.hasPermissions(this)) {
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch {
                runCatching { dev.saswatch.health.HealthSync.enable(this@BleBridgeService) }
                    .onFailure { BridgeLog.w("Health: re-register failed: ${it.message}") }
            }
            // Phase 4c: Samsung's extra sensors (needs Developer mode on the watch).
            runCatching { samsung.start() }.onFailure { BridgeLog.w("Samsung sensors: ${it.message}") }
        }
        // Let the watch's built-in media controls drive the iPhone's player.
        mediaSession = runCatching { IphoneMediaSession(this).also { it.start() } }
            .onFailure { BridgeLog.w("Media session: ${it.message}") }.getOrNull()
        ContextCompat.registerReceiver(
            this, bondReceiver,
            IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED),
            ContextCompat.RECEIVER_EXPORTED,
        )
        // Phase 3: notice Bluetooth being switched off/on (e.g. airplane mode) and recover.
        ContextCompat.registerReceiver(
            this, adapterReceiver,
            IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED),
            ContextCompat.RECEIVER_EXPORTED,
        )
        bringUpRadio()
    }

    /** Everything that needs Bluetooth switched on. Safe to call again after BT comes back. */
    private fun bringUpRadio() {
        val a = adapter
        if (a == null || !a.isEnabled) {
            BridgeLog.status("Bluetooth is off")
            return
        }
        BridgeLog.i("Watch Bluetooth name: ${a.name}")
        // Our GATT server: it exists so the iPhone can connect *to* us (and so we hear
        // about that connection), and it hosts the health service the iPhone app reads.
        if (gattServer == null) {
            gattServer = btManager.openGattServer(this, serverCallback)?.also { healthGatt.addTo(it) }
        }
        startAdvertising(withName = true)
        reconnectToKnownIphone()
    }

    /** Everything that dies when Bluetooth goes off. */
    private fun tearDownRadio() {
        stopAdvertising()
        queue.clear()
        ancs.detach()
        ams.detach()
        healthGatt.detach()
        gatt?.let { runCatching { it.disconnect(); it.close() } }
        gatt = null
        gattServer?.let { runCatching { it.close() } }
        gattServer = null
        peer = null
    }

    /**
     * Phase 3: once paired, don't wait for the iPhone to find us. Ask Android to
     * connect whenever the iPhone is in range (autoConnect = true is a background,
     * low-power "connect when you see it", like a TCP client with infinite retry).
     */
    private fun reconnectToKnownIphone() {
        if (gatt != null) return
        val addr = prefs.getString(KEY_IPHONE, null) ?: return
        val dev = adapter?.bondedDevices?.firstOrNull { it.address == addr }
        if (dev == null) {
            BridgeLog.i("Saved iPhone $addr is no longer paired; waiting for a new pairing")
            prefs.edit().remove(KEY_IPHONE).apply()
            return
        }
        BridgeLog.i("Waiting for paired iPhone $addr to come in range")
        peer = dev
        gatt = dev.connectGatt(this, true, clientCallback, BluetoothDevice.TRANSPORT_LE)
    }

    private val adapterReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)) {
                BluetoothAdapter.STATE_TURNING_OFF, BluetoothAdapter.STATE_OFF -> {
                    BridgeLog.status("Bluetooth turned off")
                    tearDownRadio()
                }
                BluetoothAdapter.STATE_ON -> if (running) {
                    BridgeLog.i("Bluetooth back on")
                    bringUpRadio()
                }
            }
        }
    }

    private fun shutdown() {
        if (!running) return
        running = false
        runCatching { unregisterReceiver(bondReceiver) }
        runCatching { unregisterReceiver(adapterReceiver) }
        runCatching { samsung.stop() }
        runCatching { mediaSession?.stop() }
        mediaSession = null
        tearDownRadio()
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
            // Fast adverts while waiting to be paired; slow (battery-friendly) once an iPhone is known.
            .setAdvertiseMode(
                if (prefs.contains(KEY_IPHONE)) AdvertiseSettings.ADVERTISE_MODE_LOW_POWER
                else AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY,
            )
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
            main.post {
                if (newState == BluetoothProfile.STATE_DISCONNECTED) healthGatt.onDisconnected(device)
                onLinkStateChange(device, newState)
            }
        }

        // ---- Phase 4: requests from the saswatch iPhone app to our health service.
        override fun onMtuChanged(device: BluetoothDevice, mtu: Int) {
            main.post { healthGatt.onMtuChanged(device, mtu) }
        }

        override fun onCharacteristicReadRequest(
            device: BluetoothDevice, requestId: Int, offset: Int, c: BluetoothGattCharacteristic,
        ) {
            main.post {
                if (!healthGatt.onRead(device, requestId, offset, c.uuid)) {
                    gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_READ_NOT_PERMITTED, offset, null)
                }
            }
        }

        override fun onCharacteristicWriteRequest(
            device: BluetoothDevice, requestId: Int, c: BluetoothGattCharacteristic,
            preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray,
        ) {
            main.post {
                if (!healthGatt.onWrite(device, requestId, c.uuid, value, responseNeeded) && responseNeeded) {
                    gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_WRITE_NOT_PERMITTED, offset, null)
                }
            }
        }

        override fun onDescriptorReadRequest(
            device: BluetoothDevice, requestId: Int, offset: Int, d: BluetoothGattDescriptor,
        ) {
            main.post {
                if (!healthGatt.onDescriptorRead(device, requestId, d)) {
                    gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_READ_NOT_PERMITTED, offset, null)
                }
            }
        }

        override fun onDescriptorWriteRequest(
            device: BluetoothDevice, requestId: Int, d: BluetoothGattDescriptor,
            preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray,
        ) {
            main.post {
                if (!healthGatt.onDescriptorWrite(device, requestId, d, value, responseNeeded) && responseNeeded) {
                    gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_WRITE_NOT_PERMITTED, offset, null)
                }
            }
        }

        override fun onNotificationSent(device: BluetoothDevice, status: Int) {
            main.post { healthGatt.onNotificationSent() }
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
                    prefs.edit().putString(KEY_IPHONE, device.address).apply()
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
        if (device.bondState == BluetoothDevice.BOND_BONDED) {
            prefs.edit().putString(KEY_IPHONE, device.address).apply()
        }
    }

    /**
     * A Bluetooth request timed out or was refused: the link is wedged, and every
     * later request would fail too (seen 5 Dec: AMS subscribe timed out, then
     * ANCS never subscribed while the screen still said "ready"). Drop the
     * connection and redo the whole setup, backing off if it keeps happening.
     */
    private fun onQueueStall(op: String) {
        if (gatt == null) return
        if (ancsReady && op.contains("AMS")) {
            // Notifications already work; don't sacrifice them for media controls.
            BridgeLog.w("Media controls unavailable this connection ($op stuck)")
            ams.detach()
            return
        }
        stalls++
        if (stalls >= 3) {
            // Our "disconnect" only closes our side; the radio link to the iPhone can
            // stay up and stay dead. Hammering it doesn't help, so slow right down
            // (backoff caps at 60 s) and tell the person what does help.
            BridgeLog.status("iPhone not responding. Turn watch Bluetooth off and on")
            reconnectAttempts = 5
        } else {
            BridgeLog.status("iPhone link stuck at \"$op\", reconnecting (try $stalls)")
            reconnectAttempts = reconnectAttempts.coerceAtLeast(stalls - 1)
        }
        onPeerGone()
    }

    /** BluetoothGatt.refresh() is hidden API but long-standing; best effort. */
    private fun refreshCache(g: BluetoothGatt) {
        val ok = runCatching { g.javaClass.getMethod("refresh").invoke(g) as Boolean }
        BridgeLog.i("GATT cache refresh: ${ok.getOrElse { "unavailable (${it.javaClass.simpleName})" }}")
    }

    private fun onPeerGone() {
        ancsReady = false
        queue.clear()
        ancs.detach()
        ams.detach()
        healthGatt.reset() // keep the service published; only per-link state goes
        gatt?.let { runCatching { it.close() } }
        gatt = null
        peer = null
        if (!running) return
        if (stalls < 3) BridgeLog.status("Disconnected, reconnecting")
        stopAdvertising()
        startAdvertising(withName = true)
        // Phase 3: back off a little so a flapping link doesn't spin the radio.
        val delayMs = (2_000L shl reconnectAttempts.coerceAtMost(5)).coerceAtMost(60_000L)
        reconnectAttempts++
        main.postDelayed({ if (running) reconnectToKnownIphone() }, delayMs)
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
                    reconnectAttempts = 0
                    discoverAttempts = 0
                    // Connected: no need to keep shouting "I'm here".
                    stopAdvertising()
                    // After a stuck setup, the stack's cached copy of the iPhone's
                    // service table is the prime suspect (stale handles = writes that
                    // never get an answer). Throw it away so discovery reads it fresh,
                    // like flushing a stale DNS cache.
                    if (stalls > 0) refreshCache(g)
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
                    // Apple's order is Data Source, then Notification Source, so this
                    // is the last step: only now are notifications really flowing.
                    if (d.characteristic.uuid == Ancs.NOTIFICATION_SOURCE) {
                        stalls = 0
                        ancsReady = true
                        BridgeLog.status("ANCS ready: send yourself a message")
                    }
                } else {
                    BridgeLog.w("Subscribe to ${d.characteristic.uuid.short()} failed, status $status")
                }
                queue.done()
            }
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            main.post {
                ancs.onCharacteristicWrite(c.uuid, status)
                if (status != BluetoothGatt.GATT_SUCCESS && c.uuid != Ancs.CONTROL_POINT) {
                    BridgeLog.w("Write to ${c.uuid.short()} failed, status $status")
                }
                queue.done()
            }
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            main.post {
                if (!ancs.onCharacteristicChanged(c.uuid, value) && !ams.onCharacteristicChanged(c.uuid, value)) {
                    BridgeLog.i("Push from ${c.uuid.short()} (${value.size} bytes)")
                }
            }
        }
    }

    private fun onServices(g: BluetoothGatt) {
        // Notifications first, media second: if the media part ever stalls,
        // notifications are already subscribed.
        val ancsService = g.getService(Ancs.SERVICE)
        if (ancsService == null) {
            g.getService(Ams.SERVICE)?.let { if (!ams.isAttached) ams.attach(g, it) }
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
            BridgeLog.status("Connected, subscribing to notifications")
        }
        // Phase 2: media controls. Optional: carry on without it if missing.
        val amsService = g.getService(Ams.SERVICE)
        if (amsService != null && !ams.isAttached) ams.attach(g, amsService)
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
