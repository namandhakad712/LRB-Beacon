package dev.lrb.beacon

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.le.AdvertisingSetParameters
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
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
    private lateinit var btnTplTxPhone: Button
    private lateinit var btnTplTxWin: Button
    private lateinit var btnTplRx: Button
    private lateinit var permCheckText: TextView
    private lateinit var pillTx: TextView
    private lateinit var pillRx: TextView

    private var currentPreset: FieldPreset? = null

    /** Requested TX power choices (dBm). Stack clamps; both values are logged. */
    private val txPowerChoicesDbm = intArrayOf(20, 10, 1, -7, -15, -21)
    private val txPowerLabels = arrayOf(
        "+20 dBm (research radios only)", "+10 dBm", "+1 dBm (phone default · TX_POWER_HIGH)",
        "-7 dBm", "-15 dBm", "-21 dBm")

    // Compat matrix (see core/Compat.kt) — only what THIS API level enforces
    // at runtime. v1.1.2 demanded API-31 Bluetooth permissions on Android
    // 10/11 where they do not exist, permanently blocking START TX/RX there,
    // and gated the radio on POST_NOTIFICATIONS (optional) on Android 13/14.
    private val requiredPerms: Array<String>
        get() = dev.lrb.beacon.core.Compat
            .requiredRuntimePermissions(Build.VERSION.SDK_INT).toTypedArray()

    private val optionalPerms: Array<String>
        get() = dev.lrb.beacon.core.Compat
            .optionalPermissions(Build.VERSION.SDK_INT).toTypedArray()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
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
        // v1.2.0 de-clutter: expert controls live behind ADVANCED toggles —
        // one tap reveals, the same controls, nothing hidden from the
        // power user, nothing forced on the beginner.
        findViewById<Button>(R.id.btnTxAdvanced).setOnClickListener {
            val box = findViewById<android.view.View>(R.id.txAdvancedBox)
            val show = box.visibility != android.view.View.VISIBLE
            box.visibility = if (show) android.view.View.VISIBLE else android.view.View.GONE
            (it as Button).text = if (show) "ADVANCED ▲" else "ADVANCED ▼"
        }
        findViewById<Button>(R.id.btnRxAdvanced).setOnClickListener {
            val box = findViewById<android.view.View>(R.id.rxAdvancedBox)
            val show = box.visibility != android.view.View.VISIBLE
            box.visibility = if (show) android.view.View.VISIBLE else android.view.View.GONE
            (it as Button).text = if (show) "ADVANCED ▲" else "ADVANCED ▼"
        }
        btnTplTxPhone = findViewById(R.id.btnTplTxPhone)
        btnTplTxWin = findViewById(R.id.btnTplTxWin)
        btnTplRx = findViewById(R.id.btnTplRx)
        permCheckText = findViewById(R.id.permCheckText)
        pillTx = findViewById(R.id.pillTx)
        pillRx = findViewById(R.id.pillRx)

        // Instant role templates: configure the design AND print the exact
        // steps for the other side — no docs required to get a link running.
        // v1.2.1: the phone→phone template now applies the LE-1M walk preset —
        // the form VERIFIED working on the Tecno↔Redmi field pair (2026-12-19:
        // 12/12 unique packets received). The coded-S8 urban preset stays
        // selectable as a research leg, but is not the default link.
        btnTplTxPhone.setOnClickListener {
            applyTemplate("walk",
                "SENDER STEPS — phone to phone:  (1) this phone: TRANSMITTER card " +
                "below → START TX (LE 1M — the PHY ordinary phones actually receive). " +
                "(2) other phone: open LRB → tap RECEIVE · THIS PHONE LISTENS → START RX. " +
                "Both phones log every packet; meter + chart show link health live. " +
                "SEQ in the receiver log must count up — that is your proof the link works.")
        }
        btnTplTxWin.setOnClickListener {
            applyTemplate("laptop",
                "SENDER STEPS — phone to Windows:  (1) this phone: TRANSMITTER card " +
                "below → START TX — press LEGACY (older radios): the 31-byte legacy " +
                "advertisement is the ONLY form a stock Windows radio reliably " +
                "receives (extended advertising is opt-in there and spotty on Intel). " +
                "(2) laptop: run LRB-GroundStation.pyz → ▶ START SCAN — packets must " +
                "appear within seconds; the station states the reason in plain words if not.")
        }
        btnTplRx.setOnClickListener {
            applyTemplate("walk",
                "RECEIVER STEPS — this phone listens:  (1) RECEIVER card below → " +
                "START RX · LISTEN.  (2) beacon side: another phone via SEND (LE 1M), or " +
                "the Windows publisher (python windows_advertiser.py — legacy 1M). " +
                "Meter + chart update live; SHARE ZIP exports the session with its manifest.")
        }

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
                    // manifest.json (SHA-256 of every file) must exist inside the zip.
                    // config_tx: the ACTUAL engine config captured at START —
                    // spinner positions at export time were a second-hand story
                    // that diverged from what the radio really ran.
                    val actual = EngineHub.txActualConfig.value
                    val extras = if (actual != null) {
                        org.json.JSONObject().put("config_tx", actual)
                    } else {
                        org.json.JSONObject()
                    }
                    store.finalizeAndZip(extras)
                    store.shareZip(this)
                } catch (_: Exception) { false }
            } else false
            if (!ok) Toast.makeText(this, "no session archive yet", Toast.LENGTH_SHORT).show()
        }

        requestAll()
        refreshSelfCheck()
        observe()
        showLastCrashIfAny()
    }

    override fun onResume() {
        super.onResume()
        refreshSelfCheck()
        if (hasPerms() && EngineHub.capabilities.value == null) requestCapabilities()
    }

    /** Surface a crash captured on the PREVIOUS run (persisted app-side) with
     *  one-tap copy — device-specific faults become reportable instead of
     *  "the app just crashes". */
    private fun showLastCrashIfAny() {
        val txt = LrbApp.lastCrashText(this) ?: return
        android.app.AlertDialog.Builder(this)
            .setTitle("Last run ended with an error")
            .setMessage(txt.take(1200))
            .setPositiveButton("Copy & dismiss") { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE)
                    as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("lrb_crash", txt))
                LrbApp.clearLastCrash(this)
                Toast.makeText(this, "crash report copied", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Dismiss") { _, _ -> LrbApp.clearLastCrash(this) }
            .show()
    }

    private fun requestAll() {
        ActivityCompat.requestPermissions(this, requiredPerms + optionalPerms, 42)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refreshSelfCheck()
        if (hasPerms() && EngineHub.capabilities.value == null) requestCapabilities()
        val missing = requiredPerms.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            EngineHub.appendLog("still missing: ${missing.joinToString()}")
        }
    }

    /** The live compatibility checklist: what this OS level requires, what is
     *  granted, what is optional. Replaces silent gating — the user always
     *  sees exactly why a START button refuses. */
    private fun refreshSelfCheck() {
        val sb = StringBuilder()
        sb.append("RUNTIME SELF-CHECK — Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})\n")
        requiredPerms.forEach { p ->
            val ok = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED
            sb.append(if (ok) "[OK]      " else "[MISSING] ")
                .append(prettyPerm(p)).append('\n')
        }
        optionalPerms.forEach { p ->
            val ok = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED
            sb.append(if (ok) "[OK]      " else "[OPTIONAL]").append(' ')
                .append(prettyPerm(p)).append(" — the app runs without it\n")
        }
        val connectOk = Build.VERSION.SDK_INT < 31 || ContextCompat.checkSelfPermission(
            this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        val bt = if (!connectOk) null else try { EngineHub.adapter() } catch (_: Exception) { null }
        val btState = when {
            !connectOk -> "unknown — grant Nearby devices first"
            bt == null -> "unavailable on this device"
            bt.isEnabled -> "ON"
            else -> "OFF — enable Bluetooth"
        }
        sb.append("[BT]      Bluetooth adapter ").append(btState)
        permCheckText.text = sb.toString()
    }

    private fun prettyPerm(p: String): String = when (p) {
        Manifest.permission.BLUETOOTH_SCAN -> "Nearby devices · SCANNING (Android 12+)"
        Manifest.permission.BLUETOOTH_ADVERTISE -> "Nearby devices · ADVERTISING (Android 12+)"
        Manifest.permission.BLUETOOTH_CONNECT -> "Nearby devices · CONNECT (Android 12+)"
        Manifest.permission.ACCESS_FINE_LOCATION -> "Precise location (BLE scan ≤ Android 11 · GPS payload)"
        Manifest.permission.POST_NOTIFICATIONS -> "Notifications (Android 13+)"
        else -> p
    }

    /** Quick-start templates: apply a real preset, then print the concrete
     *  steps for BOTH sides of the link into the scenario panel. */
    private fun applyTemplate(presetId: String, steps: String) {
        val p = Presets.byId(presetId) ?: return
        applyPreset(p)
        presetInfo.text = presetInfo.text.toString() + "\n\n" + steps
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
        // Honest reach label — the capability flags alone cannot tell the
        // user this (field evidence 2026-12-19: coded-PHY presets produced
        // 0 receptions on the MT6762 phone; 1M produced 12/12 unique).
        val reachLine = when (p.reach) {
            "PHONE2PHONE" -> "REACH: works phone↔phone (LE 1M) — verified field 2026-12-19."
            "WINLEGACY" -> "REACH: phone→Windows — use the LEGACY TX button; stock Windows radios receive only the legacy advertisement."
            else -> "REACH: research leg — coded PHY is SENT, but most phones claim the capability yet never receive it; pair with a coded-capable receiver/sniffer."
        }
        presetInfo.text = "SCENARIO: ${p.scenario}\n\n${p.rationale}\n\n$reachLine"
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
                capText.text = "DEVICE CLASS: pending — resolves after the Nearby-devices " +
                    "grant (the RUNTIME SELF-CHECK below shows exactly what is missing)"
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
            val tier = dev.lrb.beacon.core.Compat.deviceTier(
                c.leExtendedAdvertising, c.leCodedPhy, c.multipleAdvertisement)
            capText.text =
                "DEVICE CLASS: $tier\n" +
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
        if (!hasPerms()) { requestAll(); toastMissing(); return }
        // Honest PHY gate (v1.2.1): Android scanners receive beacons reliably
        // only with primary PHY = 1M; isLeCodedPhySupported()==true is a
        // capability BIT, not reception reality (MT6762-class: claims it,
        // never receives; field 2026-12-19 = 0 receptions on coded, 12/12
        // on 1M). Windows radios: only the legacy advertisement arrives.
        // Say it BEFORE the user burns a session, not after.
        if (!legacy) {
            val phy = phySpinnerToPhy(spinnerPhy.selectedItemPosition)
            if (phy != dev.lrb.beacon.core.LrbPayload.PHY_LE_1M) {
                Toast.makeText(this,
                    "Coded PHY is a RESEARCH leg: most phones (incl. MT6762) never " +
                    "receive it — use LE 1M for working links. Starting anyway, " +
                    "logged as requested-phy=${phy}.",
                    Toast.LENGTH_LONG).show()
                EngineHub.appendLog(
                    "preset note: coded PHY requested — reception on ordinary " +
                    "phones is NOT expected (see preset reach line)")
            } else if (currentPreset?.reach == "WINLEGACY") {
                Toast.makeText(this,
                    "This preset targets WINDOWS — press LEGACY (older radios) " +
                    "instead: stock Windows receives only the 31-byte legacy " +
                    "advertisement.",
                    Toast.LENGTH_LONG).show()
            }
        }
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
        if (!hasPerms()) { requestAll(); toastMissing(); return }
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

    private fun hasPerms(): Boolean = requiredPerms.all {
        ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
    }

    /** Name the blockers instead of silently refusing — every START denial
     *  tells the user exactly which grants are still missing. */
    private fun toastMissing() {
        val missing = requiredPerms.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) return
        Toast.makeText(this,
            "grant first: " + missing.joinToString { prettyPerm(it) },
            Toast.LENGTH_LONG).show()
        refreshSelfCheck()
    }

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
                // status pills — the honest run state, colored, glanceable
                if (EngineHub.txRunning.value) {
                    val stalled = EngineHub.txStalled.value
                    pillTx.text = if (stalled) "TX STALLED — adv frozen" else
                        "TX RUNNING · ${EngineHub.txCount.value} pkts"
                    pillTx.backgroundTintList = ColorStateList.valueOf(getColor(
                        if (stalled) R.color.lrb_danger else R.color.lrb_ok))
                } else {
                    pillTx.text = "TX IDLE"
                    pillTx.backgroundTintList = ColorStateList.valueOf(
                        getColor(R.color.lrb_text_faint))
                }
                if (EngineHub.rxRunning.value) {
                    pillRx.text = "RX LISTENING · uniq ${EngineHub.rxCountNoDup.value}/${EngineHub.rxCount.value}"
                    pillRx.backgroundTintList = ColorStateList.valueOf(getColor(R.color.lrb_good))
                } else {
                    pillRx.text = "RX IDLE"
                    pillRx.backgroundTintList = ColorStateList.valueOf(
                        getColor(R.color.lrb_text_faint))
                }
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
