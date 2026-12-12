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
        EngineHub.init(this)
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
    val rxRunning = MutableStateFlow(false)
    val txCount = MutableStateFlow(0L)
    val rxCount = MutableStateFlow(0L)
    val rxCountNoDup = MutableStateFlow(0L)
    val lastRssi = MutableStateFlow<Int?>(null)
    val lastDistanceM = MutableStateFlow<Double?>(null)
    val lastSeq = MutableStateFlow<Int?>(null)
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
