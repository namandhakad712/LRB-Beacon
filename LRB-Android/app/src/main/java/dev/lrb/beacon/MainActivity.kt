package dev.lrb.beacon

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.le.AdvertisingSetParameters
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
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
import dev.lrb.beacon.presets.FieldPreset
import dev.lrb.beacon.presets.Presets
import dev.lrb.beacon.service.BeaconForegroundService
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * LRB control surface: capability fingerprint, field presets, TX/RX
 * configuration, live instrument (meter + chart + stats), markers, export.
 * All long-running work lives in the foreground service; this activity only
 * configures and observes. Values shown here are REQUESTED — the CSVs log
 * what the stack actually did, and the UI never pretends otherwise.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var capText: TextView
    private lateinit var statsText: TextView
    private lateinit var logText: TextView
    private lateinit var presetInfo: TextView
    private lateinit var chart: dev.lrb.beacon.ui.ChartView
    private lateinit var meter: dev.lrb.beacon.ui.MeterView
    private lateinit var spinnerPreset: Spinner
    private lateinit var spinnerPhy: Spinner
    private lateinit var spinnerTxPower: Spinner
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

    private var currentPreset: FieldPreset? = null

    /** Requested TX power choices (dBm). Stack clamps; both values are logged. */
    private val txPowerChoicesDbm = intArrayOf(20, 10, 1, -7, -15, -21)
    private val txPowerLabels = arrayOf(
        "+20 dBm (research radios only)", "+10 dBm", "+1 dBm (phone default · TX_POWER_HIGH)",
        "-7 dBm", "-15 dBm", "-21 dBm")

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
        // Edge-to-edge instrument surface: content runs under fully transparent
        // system bars; insets land as padding so nothing is ever clipped.
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val insetsCtrl = WindowInsetsControllerCompat(window, window.decorView)
        insetsCtrl.isAppearanceLightStatusBars = !night
        insetsCtrl.isAppearanceLightNavigationBars = !night

        setContentView(R.layout.activity_main)
        val scrollRoot = findViewById<View>(R.id.scrollRoot)
        ViewCompat.setOnApplyWindowInsetsListener(scrollRoot) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        capText = findViewById(R.id.capText)
        statsText = findViewById(R.id.statsText)
        logText = findViewById(R.id.logText)
        presetInfo = findViewById(R.id.presetInfo)
        chart = findViewById(R.id.chart)
        meter = findViewById(R.id.meter)
        spinnerPreset = findViewById(R.id.spinnerPreset)
        spinnerPhy = findViewById(R.id.spinnerPhy)
        spinnerTxPower = findViewById(R.id.spinnerTxPower)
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

        val dropdown = android.R.layout.simple_spinner_dropdown_item
        spinnerPreset.adapter = ArrayAdapter(this, dropdown,
            arrayOf("Custom — manual experiment design") + Presets.ALL.map { it.name }.toTypedArray())
        spinnerPhy.adapter = ArrayAdapter(this, dropdown,
            arrayOf("EXT LE 1M (baseline)", "EXT CODED (S per controller) — record nibble S8", "EXT CODED — record nibble S2"))
        spinnerTxPower.adapter = ArrayAdapter(this, dropdown, txPowerLabels)
        spinnerInterval.adapter = ArrayAdapter(this, dropdown,
            dev.lrb.beacon.core.LrbPayload.INTERVAL_TABLE_MS.map { "$it ms" }.toTypedArray())
        spinnerScanMode.adapter = ArrayAdapter(this, dropdown,
            arrayOf("RX: LOW_LATENCY (rescue sweep)", "RX: LOW_POWER (passerby)", "RX: 1M only (Find-My-like)"))
        spinnerTxPower.setSelection(2) // +1 dBm default
        editPl0.setText("60")
        editN.setText("2.6")

        spinnerPreset.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: android.widget.AdapterView<*>, v: android.view.View?, pos: Int, id: Long) {
                if (pos == 0) {
                    currentPreset = null
                    presetInfo.text = "manual experiment design — defaults apply (PL0 60 dB, n 2.6); see docs/PRESETS.md"
                    return
                }
                applyPreset(Presets.ALL[pos - 1])
            }
            override fun onNothingSelected(p: android.widget.AdapterView<*>) {}
        }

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
            if (store != null) {
                store.writeMarker(editMarker.text.toString().ifBlank { "MARK" },
                    editMessage.text.toString(), f?.lat, f?.lon, f?.altM, f?.accuracyM)
                Toast.makeText(this, "marker logged", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "no session running — start TX/RX first",
                    Toast.LENGTH_SHORT).show()
            }
        }
        btnExport.setOnClickListener {
            val store = BeaconForegroundService.store
            val ok = if (store != null) {
                try {
                    // manifest.json (SHA-256 of every file) must exist inside the zip
                    val idx = spinnerInterval.selectedItemPosition
                        .coerceIn(0, dev.lrb.beacon.core.LrbPayload.INTERVAL_TABLE_MS.size - 1)
                    store.finalizeAndZip(org.json.JSONObject().put("config_tx",
                        "phy_idx=${spinnerPhy.selectedItemPosition} " +
                        "tx_dbm=${txPowerChoicesDbm[spinnerTxPower.selectedItemPosition
                            .coerceIn(0, txPowerChoicesDbm.size - 1)]} " +
                        "interval_ms=${dev.lrb.beacon.core.LrbPayload.INTERVAL_TABLE_MS[idx]}"))
                    store.shareZip(this)
                } catch (_: Exception) { false }
            } else false
            if (!ok) Toast.makeText(this, "no session archive yet", Toast.LENGTH_SHORT).show()
        }

        ActivityCompat.requestPermissions(this, neededPerms, 42)
        requestCapabilities()
        observe()
        showCrashReportIfAny()
    }

    /** Surface the last persisted crash (if any) so a field failure becomes
     *  actionable: the stack trace travels with the tester instead of
     *  disappearing into a void the sandbox cannot observe. */
    private fun showCrashReportIfAny() {
        val txt = LrbApp.lastCrashText(this) ?: return
        MaterialAlertDialogBuilder(this)
            .setTitle("Last crash report")
            .setMessage(if (txt.length > 1800) txt.substring(0, 1800) + "\n… (truncated)" else txt)
            .setPositiveButton("Share") { _, _ ->
                try {
                    val send = Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_TEXT, txt)
                        .setType("text/plain")
                    startActivity(Intent.createChooser(send, "Send crash report"))
                } catch (_: Exception) {}
                LrbApp.clearCrash(this)
            }
            .setNegativeButton("Dismiss") { _, _ -> LrbApp.clearCrash(this) }
            .show()
    }

    private fun applyPreset(p: FieldPreset) {
        currentPreset = p
        val phyIdx = when (p.phy) {
            dev.lrb.beacon.core.LrbPayload.PHY_LE_1M -> 0
            dev.lrb.beacon.core.LrbPayload.PHY_CODED_S8 -> 1
            else -> 2
        }
        spinnerPhy.setSelection(phyIdx)
        val intervalIdx = dev.lrb.beacon.core.LrbPayload.INTERVAL_TABLE_MS.indexOf(p.intervalMs)
        if (intervalIdx >= 0) spinnerInterval.setSelection(intervalIdx)
        val txIdx = txPowerChoicesDbm.indexOfFirst { it == p.txDbm }.takeIf { it >= 0 } ?: 2
        spinnerTxPower.setSelection(txIdx)
        spinnerScanMode.setSelection(p.scanIdx.coerceIn(0, 2))
        editPl0.setText(p.pl0Db.toString())
        editN.setText(p.pathLossN.toString())
        editMessage.setText(p.message)
        presetInfo.text = "SCENARIO: ${p.scenario}\n\n${p.rationale}"
        val running = EngineHub.txRunning.value || EngineHub.rxRunning.value
        Toast.makeText(this,
            if (running) "preset applied — restart TX/RX to take effect" else "preset applied: ${p.name}",
            Toast.LENGTH_LONG).show()
    }

    private fun requestCapabilities() {
        lifecycleScope.launch {
            // BLUETOOTH_CONNECT-protected getters on API 31+ — never touch the
            // adapter before the async grant lands (SecurityException risk).
            if (Build.VERSION.SDK_INT >= 31 && ContextCompat.checkSelfPermission(
                    this@MainActivity, Manifest.permission.BLUETOOTH_CONNECT)
                != PackageManager.PERMISSION_GRANTED) {
                capText.text = "Bluetooth capability fingerprint pending BLUETOOTH_CONNECT grant…"
                return@launch
            }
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
        if (!hasEssentialPerms()) { ActivityCompat.requestPermissions(this, neededPerms, 42); return }
        val i = Intent(this, BeaconForegroundService::class.java)
            .setAction(BeaconForegroundService.ACTION_START_TX)
            .putExtra("legacy", legacy)
            .putExtra("phy", phySpinnerToPhy(spinnerPhy.selectedItemPosition))
            .putExtra("intervalMs", dev.lrb.beacon.core.LrbPayload
                .INTERVAL_TABLE_MS[spinnerInterval.selectedItemPosition
                    .coerceIn(0, dev.lrb.beacon.core.LrbPayload.INTERVAL_TABLE_MS.size - 1)])
            .putExtra("txDbm", txPowerChoicesDbm[spinnerTxPower.selectedItemPosition
                .coerceIn(0, txPowerChoicesDbm.size - 1)])
            .putExtra("mode", currentPreset?.mode ?: dev.lrb.beacon.core.LrbPayload.MODE_RANGE_TEST)
            .putExtra("message", editMessage.text.toString())
            .putExtra("encrypt", false)
        ContextCompat.startForegroundService(this, i)
    }

    private fun startRx() {
        if (!hasEssentialPerms()) { ActivityCompat.requestPermissions(this, neededPerms, 42); return }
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

    /** Permissions that MUST be granted before TX/RX can physically run.
     *  POST_NOTIFICATIONS is requested but never blocks a start attempt — a
     *  user denying notifications must degrade the notification, not the
     *  instrument (and on Android 14 a denied typed-FGS permission must be
     *  caught before startForegroundService, see BeaconForegroundService). */
    private fun hasEssentialPerms(): Boolean = neededPerms.filter {
        it != Manifest.permission.POST_NOTIFICATIONS
    }.all { ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED }

    private fun observe() {
        lifecycleScope.launch {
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
                logText.text = EngineHub.log.value.takeLast(12).joinToString("\n")
                // live instrument
                meter.update(EngineHub.lastRssi.value, EngineHub.lastDistanceM.value,
                    editN.text.toString().toDoubleOrNull() ?: 2.6,
                    editPl0.text.toString().toDoubleOrNull() ?: 60.0)
                meter.notifyPacket(EngineHub.rxCountNoDup.value)
                kotlinx.coroutines.delay(250)
            }
        }
    }
}
