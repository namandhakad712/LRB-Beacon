package dev.lrb.beacon

import android.app.Application
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import dev.lrb.beacon.core.DeviceIdentity
import dev.lrb.beacon.core.LrbPayload
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Global container. Holds the engine singletons and the shared UI state flows
 * so both the Activity and the Foreground Service observe the same truth.
 */
class LrbApp : Application() {

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        installCrashReporter()
        EngineHub.init(this)
    }

    /** Crash forensics for remote field debugging: the last uncaught exception
     *  is persisted app-privately and surfaced by the Activity on next launch.
     *  Without this, a device-specific crash that the build sandbox cannot
     *  reproduce stays invisible to everyone. */
    private fun installCrashReporter() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            try {
                val f = java.io.File(getExternalFilesDir(null), CRASH_FILE)
                val ts = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
                    .format(java.util.Date())
                f.writeText("crash_at=$ts\nthread=${thread.name}\n" +
                    android.util.Log.getStackTraceString(e))
            } catch (_: Exception) {}
            previous?.uncaughtException(thread, e)
        }
    }

    companion object {
        private const val CRASH_FILE = "crash_last.txt"

        /** Last persisted crash (raw stack) or null. */
        fun lastCrashText(context: Context): String? =
            java.io.File(context.getExternalFilesDir(null), CRASH_FILE)
                .takeIf { it.length() > 0 }?.readText()

        /** Acknowledge (copy + dismiss) the surfaced crash. */
        fun clearLastCrash(context: Context) {
            try {
                java.io.File(context.getExternalFilesDir(null), CRASH_FILE).delete()
            } catch (_: Exception) {}
        }
    }
}

/** Shared engine container + observable state for the UI. */
object EngineHub {
    lateinit var appContext: Context
        private set

    // Live UI state
    val log = MutableStateFlow<List<String>>(emptyList())
    val capabilities = MutableStateFlow<CapReport?>(null)
    val txRunning = MutableStateFlow(false)
    val txStalled = MutableStateFlow(false)
    val rxRunning = MutableStateFlow(false)
    val txCount = MutableStateFlow(0L)
    val rxCount = MutableStateFlow(0L)
    val rxCountNoDup = MutableStateFlow(0L)
    val lastRssi = MutableStateFlow<Int?>(null)
    val lastDistanceM = MutableStateFlow<Double?>(null)
    val lastSeq = MutableStateFlow<Int?>(null)
    val lastPayloadBytes = MutableStateFlow<Int?>(null)
    /** ACTUAL TxConfig the engine is running (set at START, not reconstructed
     *  from spinners at export time) — the manifest's config_tx of truth. */
    val txActualConfig = MutableStateFlow<org.json.JSONObject?>(null)
    val lastMessage = MutableStateFlow<String?>(null)
    val lastPhyActual = MutableStateFlow<String?>(null)
    val sessionPath = MutableStateFlow<String?>(null)
    val sessionOpen = MutableStateFlow(false)
    val prr = MutableStateFlow(0.0)
    val prrCi = MutableStateFlow(doubleArrayOf(0.0, 1.0))
    val senderLines = MutableStateFlow<List<String>>(emptyList())
    val telemetryLine = MutableStateFlow<String?>(null)
    val chartSeries = MutableStateFlow<List<Triple<Long, Int, Int>>>(emptyList()) // (unixMs, rssi, phy)
    val selfTestOk = MutableStateFlow<Boolean?>(null)

    val scope get() = (appContext as LrbApp).appScope

    fun init(context: Context) {
        appContext = context
        selfTestOk.value = LrbPayload.selfTest()
        appendLog(if (selfTestOk.value == true) "payload selftest OK" else "PAYLOAD SELFTEST FAILED")
        appendLog("device_id=${DeviceIdentity.deviceIdHex(context)}")
    }

    fun adapter(): BluetoothAdapter? {
        val bm = appContext.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
        return bm.adapter
    }

    @Synchronized
    fun appendLog(line: String) {
        val now = android.os.SystemClock.elapsedRealtime()
        val entry = "${now / 1000.0}s  $line"
        log.value = (log.value + entry).takeLast(400)
    }
}

/** Bluetooth capability fingerprint of this handset — logged into every session manifest. */
data class CapReport(
    val model: String, val manufacturer: String, val board: String, val hardware: String,
    val socModel: String?, val androidVersion: String, val sdkInt: Int,
    val btAddressPresent: Boolean, val leExtendedAdvertising: Boolean, val leCodedPhy: Boolean,
    val le2MPhy: Boolean, val lePeriodicAdvertising: Boolean, val multipleAdvertisement: Boolean,
    val offloadedFiltering: Boolean, val offloadedScanBatching: Boolean,
    val leMaxAdvDataLen: Int, val isLeCodedPhySupportedName: Boolean
)
