package dev.lrb.beacon.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import dev.lrb.beacon.EngineHub
import dev.lrb.beacon.MainActivity
import dev.lrb.beacon.ble.AdvertiserEngine
import dev.lrb.beacon.ble.ScannerEngine
import dev.lrb.beacon.storage.SessionStore
import dev.lrb.beacon.telemetry.LocationEngine
import dev.lrb.beacon.telemetry.TelemetryCollector
import dev.lrb.beacon.core.DeviceIdentity
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Foreground service (types: connectedDevice|location) orchestrating the
 * experiment: wake lock, session store, telemetry sampler, GNSS, TX and RX
 * engines. Started by MainActivity with actions:
 *   ACTION_START_TX {legacy, phy, intervalMs, mode, sos, message, encrypt}
 *   ACTION_START_RX {scanMode, phyFilter, pl0, n}
 *   ACTION_STOP_ALL
 */
class BeaconForegroundService : Service() {

    companion object {
        const val ACTION_START_TX = "dev.lrb.beacon.START_TX"
        const val ACTION_START_RX = "dev.lrb.beacon.START_RX"
        const val ACTION_STOP_ALL = "dev.lrb.beacon.STOP_ALL"
        const val CH_ID = "lrb_session"
        private const val NOTIF_ID = 0x1C

        @Volatile var store: SessionStore? = null
        @Volatile var advertiser: AdvertiserEngine? = null
        @Volatile var scanner: ScannerEngine? = null
        @Volatile var telemetry: TelemetryCollector? = null
        @Volatile var location: LocationEngine? = null
        private var wakeLock: PowerManager.WakeLock? = null
    }

    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var locJob: kotlinx.coroutines.Job? = null
    private val notifTicker = object : Runnable {
        override fun run() {
            updateNotification()
            mainHandler.postDelayed(this, 2000)
        }
    }

    override fun onCreate() {
        super.onCreate()
        if (store == null) {
            store = SessionStore(this)
            location = LocationEngine(this).also {
                telemetry = TelemetryCollector(this, store!!).also { tel ->
                    tel.locLat = null
                }
            }
            advertiser = AdvertiserEngine(store!!, location!!, telemetry!!)
            scanner = ScannerEngine(store!!, location!!, telemetry!!)
            // wire live location into the telemetry sampler
            val loc = location!!
            val tel = telemetry!!
            locJob = EngineHub.scope.launch {
                while (true) {
                    val f = loc.latest()
                    tel.locSatsUsed = f?.satsUsed ?: 0
                    tel.locSatsView = f?.satsView ?: 0
                    tel.locFixAcc = f?.accuracyM
                    tel.locLat = f?.lat
                    tel.locLon = f?.lon
                    tel.locAlt = f?.altM
                    tel.locSpeed = f?.speedMps
                    tel.locCn0 = f?.cn0AvgDbHz
                    tel.locHdop = f?.hdop
                    kotlinx.coroutines.delay(1000)
                }
            }
        }
    }

    private fun ensureWakeLock() {
        if (wakeLock == null) {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "lrb:session").apply {
                setReferenceCounted(false)
            }
        }
        try { wakeLock?.acquire(6 * 60 * 60 * 1000L) } catch (_: Exception) {}
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action == ACTION_STOP_ALL) {
            stopEverything()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        if (action != ACTION_START_TX && action != ACTION_START_RX) {
            // system restart with a null/restored intent — nothing to resume;
            // do not leak a foreground service that owns no experiment
            stopSelf()
            return START_NOT_STICKY
        }
        if (!startAsForeground()) {
            // typed-FGS permission gap on Android 14 — degrade cleanly, never crash
            stopEverything()
            stopSelf()
            return START_NOT_STICKY
        }
        ensureWakeLock()
        location?.start()
        telemetry?.start()
        val adapter = EngineHub.adapter()
        when (action) {
            ACTION_START_TX -> {
                val cfg = AdvertiserEngine.TxConfig(
                    legacyMode = intent.getBooleanExtra("legacy", false),
                    phy = intent.getIntExtra("phy", 3),
                    intervalMs = intent.getIntExtra("intervalMs", 10000),
                    mode = if (intent.getBooleanExtra("sos", false)) 1 else
                        intent.getIntExtra("mode", 2),
                    sos = intent.getBooleanExtra("sos", false),
                    message = intent.getStringExtra("message") ?: "",
                    encrypt = intent.getBooleanExtra("encrypt", false),
                    txDbm = intent.getIntExtra("txDbm",
                        android.bluetooth.le.AdvertisingSetParameters.TX_POWER_HIGH)
                )
                val ok = advertiser!!.start(adapter, cfg)
                EngineHub.txRunning.value = ok
                EngineHub.appendLog(if (ok) "TX config $cfg" else "TX start rejected")
            }
            ACTION_START_RX -> {
                val cfg = ScannerEngine.RxConfig(
                    scanMode = intent.getIntExtra("scanMode", 2),
                    phyFilter = intent.getIntExtra("phyFilter", 255),
                    pl0Db = intent.getDoubleExtra("pl0", 60.0),
                    pathLossN = intent.getDoubleExtra("n", 2.6)
                )
                val ok = scanner!!.start(adapter, cfg)
                EngineHub.rxRunning.value = ok
                EngineHub.appendLog(if (ok) "RX config $cfg" else "RX start rejected")
            }
        }
        mainHandler.removeCallbacks(notifTicker)
        mainHandler.post(notifTicker)
        return START_STICKY
    }

    private fun startAsForeground(): Boolean {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel(CH_ID, getString(dev.lrb.beacon.R.string.notif_channel_name),
                    NotificationManager.IMPORTANCE_LOW).apply {
                    description = getString(dev.lrb.beacon.R.string.notif_channel_desc)
                })
        }
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notif = NotificationCompat.Builder(this, CH_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("LRB Beacon active")
            .setContentText("Session running — open for live stats")
            .setOngoing(true)
            .setContentIntent(pi)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            val types = permittedFgsTypes()
            if (types == 0) {
                EngineHub.appendLog(
                    "FGS BLOCKED: neither BLUETOOTH_CONNECT nor ACCESS_FINE_LOCATION " +
                    "granted — grant permissions, then start TX/RX again")
                return false
            }
            try {
                startForeground(NOTIF_ID, notif, types)
            } catch (e: Exception) {
                // Android 14 hard-crashes on typed-FGS violations; this engine
                // refuses to take the UI down with it
                EngineHub.appendLog("FGS start FAILED: ${e.javaClass.simpleName}: ${e.message}")
                stopSelf()
                return false
            }
        } else {
            startForeground(NOTIF_ID, notif)
        }
        return true
    }

    /** The subset of the manifest's connectedDevice|location types whose
     *  runtime permission is actually granted right now. Android 14 enforces
     *  this exact predicate inside startForeground() — pre-checking it turns
     *  a guaranteed SecurityException into a logged, recoverable refusal. */
    private fun permittedFgsTypes(): Int {
        var t = 0
        if (ContextCompat.checkSelfPermission(this, android.Manifest.permission.BLUETOOTH_CONNECT)
            == android.content.pm.PackageManager.PERMISSION_GRANTED)
            t = t or ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        if (ContextCompat.checkSelfPermission(this, android.Manifest.permission.ACCESS_FINE_LOCATION)
            == android.content.pm.PackageManager.PERMISSION_GRANTED)
            t = t or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        return t
    }

    private fun updateNotification() {
        val tx = EngineHub.txRunning.value
        val rx = EngineHub.rxRunning.value
        val text = "TX=${if (tx) EngineHub.txCount.value else 0} pkts  " +
            "RX=${EngineHub.rxCountNoDup.value}/${EngineHub.rxCount.value} " +
            "RSSI=${EngineHub.lastRssi.value ?: "-"}dBm " +
            "d=${EngineHub.lastDistanceM.value?.toInt() ?: "-"}m"
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notif = NotificationCompat.Builder(this, CH_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("LRB Beacon active")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(pi)
            .build()
        try { nm.notify(NOTIF_ID, notif) } catch (_: Exception) {}
    }

    private fun stopEverything() {
        advertiser?.stop("service")
        scanner?.stop("service")
        telemetry?.stop()
        location?.stop()
        try { wakeLock?.release() } catch (_: Exception) {}
        mainHandler.removeCallbacks(notifTicker)
        locJob?.cancel()
        locJob = null
        EngineHub.txRunning.value = false
        EngineHub.rxRunning.value = false
    }

    override fun onDestroy() {
        stopEverything()
        // keep session files; user exports via UI
        super.onDestroy()
    }

    override fun onBind(intent: Intent?) = null

    /** Manifest helper used by MainActivity. */
    fun manifestExtras(cfgTx: String?, cfgRx: String?): JSONObject {
        val o = JSONObject()
        o.put("tx_config", cfgTx ?: "")
        o.put("rx_config", cfgRx ?: "")
        o.put("device_id_hex", DeviceIdentity.deviceIdHex(this))
        return o
    }
}
