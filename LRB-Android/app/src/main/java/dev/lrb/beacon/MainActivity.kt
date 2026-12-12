package dev.lrb.beacon

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import dev.lrb.beacon.ble.AdvertiserEngine
import dev.lrb.beacon.ble.ScannerEngine
import dev.lrb.beacon.core.DeviceIdentity
import dev.lrb.beacon.service.BeaconForegroundService
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * LRB control surface: capability fingerprint, TX/RX configuration, live
 * stats, markers, session export. All long-running work lives in the
 * foreground service; this activity only configures and observes.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var capText: TextView
    private lateinit var statsText: TextView
    private lateinit var logText: TextView
    private lateinit var chart: dev.lrb.beacon.ui.ChartView
    private lateinit var spinnerPhy: Spinner
    private lateinit var spinnerInterval: Spinner
    private lateinit var spinnerScanMode: Spinner
    private lateinit var editMessage: EditText
    private lateinit var editMarker: EditText
    private lateinit var editPl0: EditText
    private lateinit var editN: EditText
    private lateinit var btnTx: Button
    private lateinit var btnRx: Button
    private lateinit var btnStop: Button
    private lateinit var btnMarker: Button
    private lateinit var btnExport: Button
    private lateinit var btnLegacy: Button

    private val neededPerms: Array<String>
        get() {
            val list = mutableListOf(
                Manifest.permission.BLUETOOTH_ADVERTISE,
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.WAKE_LOCK
            )
            if (Build.VERSION.SDK_INT <= 30) {
                list.add(Manifest.permission.BLUETOOTH)
                list.add(Manifest.permission.BLUETOOTH_ADMIN)
            }
            if (Build.VERSION.SDK_INT >= 31) list.add(Manifest.permission.BLUETOOTH_SCAN)
            if (Build.VERSION.SDK_INT >= 33) list.add(Manifest.permission.POST_NOTIFICATIONS)
            return list.toTypedArray()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        capText = findViewById(R.id.capText)
        statsText = findViewById(R.id.statsText)
        logText = findViewById(R.id.logText)
        chart = findViewById(R.id.chart)
        spinnerPhy = findViewById(R.id.spinnerPhy)
        spinnerInterval = findViewById(R.id.spinnerInterval)
        spinnerScanMode = findViewById(R.id.spinnerScanMode)
        editMessage = findViewById(R.id.editMessage)
        editMarker = findViewById(R.id.editMarker)
        editPl0 = findViewById(R.id.editPl0)
        editN = findViewById(R.id.editN)
        btnTx = findViewById(R.id.btnStartTx)
        btnRx = findViewById(R.id.btnStartRx)
        btnStop = findViewById(R.id.btnStop)
        btnMarker = findViewById(R.id.btnMarker)
        btnExport = findViewById(R.id.btnExport)
        btnLegacy = findViewById(R.id.btnStartTxLegacy)

        spinnerPhy.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item,
            arrayOf("EXT LE 1M (baseline)", "EXT CODED (S per controller) — record nibble S8", "EXT CODED — record nibble S2"))
        spinnerInterval.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item,
            dev.lrb.beacon.core.LrbPayload.INTERVAL_TABLE_MS.map { "$it ms" }.toTypedArray())
        spinnerScanMode.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item,
            arrayOf("RX: LOW_LATENCY (rescue sweep)", "RX: LOW_POWER (passerby)", "RX: 1M only (Find-My-like)"))

        btnTx.setOnClickListener { startTx(legacy = false) }
        btnLegacy.setOnClickListener { startTx(legacy = true) }
        btnRx.setOnClickListener { startRx() }
        btnStop.setOnClickListener {
            val i = Intent(this, BeaconForegroundService::class.java)
                .setAction(BeaconForegroundService.ACTION_STOP_ALL)
            ContextCompat.startForegroundService(this, i)
        }
        btnMarker.setOnClickListener {
            val store = BeaconForegroundService.store
            val f = BeaconForegroundService.location?.latest()
            store?.writeMarker(editMarker.text.toString().ifBlank { "MARK" },
                editMessage.text.toString(), f?.lat, f?.lon, f?.altM, f?.accuracyM)
            Toast.makeText(this, "marker logged", Toast.LENGTH_SHORT).show()
        }
        btnExport.setOnClickListener {
            val ok = BeaconForegroundService.store?.shareZip(this) ?: false
            if (!ok) Toast.makeText(this, "no session archive yet", Toast.LENGTH_SHORT).show()
        }

        ActivityCompat.requestPermissions(this, neededPerms, 42)
        requestCapabilities()
        observe()
    }

    private fun requestCapabilities() {
        lifecycleScope.launch {
            val bt = EngineHub.adapter()
            if (bt == null) {
                capText.text = "Bluetooth adapter unavailable"
                return@launch
            }
            val c = CapReport(
                Build.MODEL, Build.MANUFACTURER, Build.BOARD, Build.HARDWARE,
                if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL else null,
                Build.VERSION.RELEASE, Build.VERSION.SDK_INT,
                bt.address != null,
                bt.isLeExtendedAdvertisingSupported, bt.isLeCodedPhySupported,
                bt.isLe2MPhySupported, bt.isLePeriodicAdvertisingSupported,
                bt.isMultipleAdvertisementSupported, bt.isOffloadedFilteringSupported,
                bt.isOffloadedScanBatchingSupported,
                if (bt.isLeExtendedAdvertisingSupported) bt.leMaximumAdvertisingDataLength else 0,
                bt.isLeCodedPhySupported
            )
            EngineHub.capabilities.value = c
            capText.text =
                "${c.manufacturer} ${c.model}  Android ${c.androidVersion} (API ${c.sdkInt})\n" +
                "soc=${c.socModel ?: "?"} hw=${c.hardware}\n" +
                "LE-ExtAdv=${c.leExtendedAdvertising}  CodedPHY=${c.leCodedPhy}  2M=${c.le2MPhy}\n" +
                "Periodic=${c.lePeriodicAdvertising}  MultiAdv=${c.multipleAdvertisement}\n" +
                "OffloadFilter=${c.offloadedFiltering}  OffloadBatch=${c.offloadedScanBatching}\n" +
                "leMaxAdvLen=${c.leMaxAdvDataLen}  deviceId=${DeviceIdentity.deviceIdHex(this@MainActivity)}\n" +
                "payload selftest=${EngineHub.selfTestOk.value}"
        }
    }

    private fun phySpinnerToPhy(idx: Int): Int = when (idx) {
        0 -> dev.lrb.beacon.core.LrbPayload.PHY_LE_1M
        1 -> dev.lrb.beacon.core.LrbPayload.PHY_CODED_S8
        else -> dev.lrb.beacon.core.LrbPayload.PHY_CODED_S2
    }

    private fun startTx(legacy: Boolean) {
        if (!hasPerms()) { ActivityCompat.requestPermissions(this, neededPerms, 42); return }
        val i = Intent(this, BeaconForegroundService::class.java)
            .setAction(BeaconForegroundService.ACTION_START_TX)
            .putExtra("legacy", legacy)
            .putExtra("phy", phySpinnerToPhy(spinnerPhy.selectedItemPosition))
            .putExtra("intervalMs", dev.lrb.beacon.core.LrbPayload
                .INTERVAL_TABLE_MS[spinnerInterval.selectedItemPosition.coerceAtMost(11)])
            .putExtra("mode", dev.lrb.beacon.core.LrbPayload.MODE_RANGE_TEST)
            .putExtra("message", editMessage.text.toString())
            .putExtra("encrypt", false)
        ContextCompat.startForegroundService(this, i)
    }

    private fun startRx() {
        if (!hasPerms()) { ActivityCompat.requestPermissions(this, neededPerms, 42); return }
        val scanMode = when (spinnerScanMode.selectedItemPosition) {
            0 -> android.bluetooth.le.ScanSettings.SCAN_MODE_LOW_LATENCY
            1 -> android.bluetooth.le.ScanSettings.SCAN_MODE_LOW_POWER
            else -> android.bluetooth.le.ScanSettings.SCAN_MODE_LOW_LATENCY
        }
        val phyFilter = if (spinnerScanMode.selectedItemPosition == 2)
            android.bluetooth.BluetoothDevice.PHY_LE_1M
        else android.bluetooth.le.ScanSettings.PHY_LE_ALL_SUPPORTED
        val pl0 = editPl0.text.toString().toDoubleOrNull() ?: 60.0
        val n = editN.text.toString().toDoubleOrNull() ?: 2.6
        val i = Intent(this, BeaconForegroundService::class.java)
            .setAction(BeaconForegroundService.ACTION_START_RX)
            .putExtra("scanMode", scanMode)
            .putExtra("phyFilter", phyFilter)
            .putExtra("pl0", pl0)
            .putExtra("n", n)
        ContextCompat.startForegroundService(this, i)
    }

    private fun hasPerms(): Boolean = neededPerms.all {
        ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
    }

    private fun observe() {
        lifecycleScope.launch {
            var lastPath: String? = null
            while (isActive) {
                val tx = if (EngineHub.txRunning.value) "TX:${EngineHub.txCount.value} seq=${EngineHub.lastSeq.value ?: "-"}" else "TX:idle"
                val rx = if (EngineHub.rxRunning.value) {
                    "RX uniq=${EngineHub.rxCountNoDup.value}/${EngineHub.rxCount.value} " +
                    "PRR=${String.format("%.3f", EngineHub.prr.value)} " +
                    "CI=[${String.format("%.3f", EngineHub.prrCi.value[0])},${String.format("%.3f", EngineHub.prrCi.value[1])}] " +
                    "RSSI=${EngineHub.lastRssi.value ?: "-"}dBm " +
                    "d=${EngineHub.lastDistanceM.value?.toInt() ?: "-"}m (${if (EngineHub.lastDistanceM.value != null) "live" else "-"})"
                } else "RX:idle"
                statsText.text = "$tx\n$rx\n${EngineHub.telemetryLine.value ?: "telemetry:—"}\n" +
                    "session=${EngineHub.sessionPath.value ?: "—"}"
                if (EngineHub.sessionPath.value != lastPath) {
                    lastPath = EngineHub.sessionPath.value
                }
                logText.text = EngineHub.log.value.takeLast(12).joinToString("\n")
                kotlinx.coroutines.delay(500)
            }
        }
    }
}
