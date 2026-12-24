package dev.lrb.beacon.ble

import android.bluetooth.BluetoothAdapter
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import dev.lrb.beacon.EngineHub
import dev.lrb.beacon.core.DeviceIdentity
import dev.lrb.beacon.core.LinkMath
import dev.lrb.beacon.core.LrbPayload
import dev.lrb.beacon.model.ScanHit
import dev.lrb.beacon.model.csvRow
import dev.lrb.beacon.storage.SessionStore
import dev.lrb.beacon.telemetry.LocationEngine
import dev.lrb.beacon.telemetry.TelemetryCollector
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Receiver engine. Dual-PHY background scanning:
 *  - setLegacy(false) + setPhy(PHY_LE_ALL_SUPPORTED): per the Android docs the
 *    controller scans on LE 1M AND LE Coded PHY when supported.
 *  - Manufacturer-data filter keeps scanning alive with the screen off and
 *    lets the hardware offload filter run (unfiltered scans are suspended
 *    with screen off per BluetoothLeScanner.startScan documentation).
 *
 * MODEL DEFAULTS: PL0 = 60 dB at 1 m, path-loss exponent n = 2.6 (tune in
 * Settings/analysis; both sides log the model used with each distance).
 */
class ScannerEngine(
    private val store: SessionStore,
    private val location: LocationEngine,
    private val telemetry: TelemetryCollector
) {
    data class RxConfig(
        val scanMode: Int,        // ScanSettings.SCAN_MODE_LOW_POWER / LOW_LATENCY
        val phyFilter: Int,       // ScanSettings.PHY_LE_ALL_SUPPORTED or PHY_LE_1M or PHY_LE_CODED
        val pl0Db: Double,        // model PL(d0=1m)
        val pathLossN: Double     // model exponent
    )

    class SenderStats {
        var firstSeenUnixMs = 0L
        var lastSeenUnixMs = 0L
        var count = 0L
        var countNoDup = 0L
        var lastSeq = -1
        var missed = 0L
        var rssiSum = 0.0
        var rssiN = 0
        var rssiMax = -127
        var rssiMin = 127
        var lastDistance: Double? = null
        var lastPhyClaimed = -1
        var lastPhyActual = -1
        var lastMode = -1
        var lastMessage: String? = null
        var lastIntervalMs = 0
        /** Wall clock of the current TX run for this sender (v1.2.2 restart
         *  detection); run stats (missed) count within a run, not across
         *  restarts. */
        var runStartUnixMs = 0L
    }

    private val running = AtomicBoolean(false)
    private var cfg = RxConfig(ScanSettings.SCAN_MODE_LOW_LATENCY,
        ScanSettings.PHY_LE_ALL_SUPPORTED, 60.0, 2.6)
    private val senders = ConcurrentHashMap<String, SenderStats>()
    private val seenDedup = ConcurrentHashMap<String, Long>() // devId:seq -> unixMs
    val totalRx = AtomicLong(0)
    val totalRxNoDup = AtomicLong(0)

    private val callback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            handle(result)
        }

        override fun onBatchScanResults(reports: MutableList<ScanResult>) {
            reports.forEach { handle(it) }
        }

        override fun onScanFailed(errorCode: Int) {
            EngineHub.appendLog("scan FAILED code=$errorCode (${errorCodeName(errorCode)})")
            running.set(false)
            EngineHub.rxRunning.value = false
        }
    }

    fun start(adapter: BluetoothAdapter?, config: RxConfig): Boolean {
        if (running.get()) stop("restart")
        val scanner = adapter?.bluetoothLeScanner ?: run {
            EngineHub.appendLog("RX FAILED: bluetoothLeScanner null (adapter off / no perms)")
            return false
        }
        val enabled = try { adapter.isEnabled } catch (_: SecurityException) { true }
        if (!enabled) {
            EngineHub.appendLog("RX FAILED: Bluetooth adapter is OFF — enable it in settings")
            return false
        }
        cfg = config
        val settings = ScanSettings.Builder()
            .setLegacy(false)
            .setPhy(config.phyFilter)
            .setScanMode(config.scanMode)
            .setReportDelay(0)
            .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
            .setMatchMode(ScanSettings.MATCH_MODE_AGGRESSIVE)
            .build()
        val filter = ScanFilter.Builder()
            .setManufacturerData(LrbPayload.MANUFACTURER_ID, ByteArray(0), ByteArray(0))
            .build()
        try {
            scanner.startScan(listOf(filter), settings, callback)
        } catch (e: Exception) {
            EngineHub.appendLog("RX start error: ${e.message}")
            return false
        }
        running.set(true)
        EngineHub.rxRunning.value = true
        EngineHub.appendLog("RX started mode=${config.scanMode} phyFilter=${config.phyFilter}")
        return true
    }

    private fun handle(result: ScanResult) {
        if (!running.get()) return
        val rec = result.scanRecord ?: return
        val raw = rec.getManufacturerSpecificData(LrbPayload.MANUFACTURER_ID) ?: return
        val frame = LrbPayload.parse(raw) ?: return
        val unixMs = System.currentTimeMillis()
        val monoMs = android.os.SystemClock.elapsedRealtime()
        val fix = location.latest()
        val batt = telemetry.latest()

        // --- TX-restart detection (v1.2.2) -----------------------------------
        // Field evidence 2026-12-24: 194 of 412 RX rows were false "dups" and
        // the lost-packet count was garbage, because the sender resets seq to
        // 0 on every START press while the dedup key was devId:seq — a second
        // run's fresh frames collided with run 1's keys. There is no room for
        // a run-epoch in the 27-byte legacy frame (31-byte PDU is exactly
        // full), so restarts are detected from seq motion instead. Seq is
        // monotone within a run, so:
        //   forward distance (cur-last)&0xFFFF <= 32768  -> same run (loss or
        //     the 65535->0 wrap-adjacent step), never a restart;
        //   backward motion outside the wrap zone (last>0xF000 && cur<0x1000)
        //     -> a fresh TX run: clear that sender's dedup keys (its seq
        //     values are about to be re-sent as FRESH frames), re-open the
        //     run stats. Backward steps <= 16 are tolerated as controller
        //     repeats of the last frame (dup logic keeps them).
        val st = senders.getOrPut(frame.deviceId) { SenderStats().apply { firstSeenUnixMs = unixMs } }
        val fwdDist = (frame.seq - st.lastSeq) and 0xFFFF
        val restarted = st.lastSeq >= 0 && frame.seq != st.lastSeq &&
            fwdDist > 32768 &&
            !(st.lastSeq > 0xF000 && frame.seq < 0x1000) &&
            ((st.lastSeq - frame.seq) and 0xFFFF) > 16
        if (restarted) {
            val prefix = "${frame.deviceId}:"
            seenDedup.keys.removeIf { it.startsWith(prefix) }
            st.runStartUnixMs = unixMs
            st.missed = 0
            EngineHub.appendLog(
                "TX restart detected for ${frame.deviceId} " +
                "(seq dropped ${st.lastSeq}→${frame.seq}) — dedup window and run " +
                "stats reset for this sender")
            st.lastSeq = -1
        }

        val dedupKey = "${frame.deviceId}:${frame.seq}"
        val isDup = seenDedup.putIfAbsent(dedupKey, unixMs) != null
        // Bound the dedup map (audit finding #2, 2026-12-19): unfiltered,
        // it grows by one entry per received packet for the whole session —
        // hours of 10 pkt/s traffic = O(10^5) stale keys. Anything older than
        // 10 minutes can never be a meaningful "duplicate" again (seq wraps
        // 16-bit in ~109 min at 10 pkt/s, and retransmissions arrive within
        // seconds), so purge entries past that age every 4096 insertions.
        if ((seenDedup.size and 4095) == 4095) {
            val cutoff = unixMs - 600_000L
            seenDedup.entries.removeIf { it.value < cutoff }
        }

        // --- per-sender accounting -------------------------------------------
        if (frame.seq != ((st.lastSeq + 1) and 0xFFFF) && st.lastSeq >= 0 && !isDup) {
            st.missed += gap(st.lastSeq, frame.seq)
        }
        st.lastSeq = frame.seq
        st.count++
        st.lastSeenUnixMs = unixMs
        st.lastPhyClaimed = frame.phy
        st.lastPhyActual = result.primaryPhy
        st.lastMode = frame.mode
        st.lastMessage = frame.message
        st.lastIntervalMs = frame.intervalMs
        if (!isDup) {
            st.countNoDup++
            st.rssiSum += result.rssi
            st.rssiN++
            if (result.rssi > st.rssiMax) st.rssiMax = result.rssi
            if (result.rssi < st.rssiMin) st.rssiMin = result.rssi
        }

        // --- distance estimation ---------------------------------------------
        val distance: Double?
        val method: String
        if (frame.gpsValid && fix?.hasFix() == true) {
            distance = LinkMath.haversineM(fix.lat!!, fix.lon!!, frame.lat!!, frame.lon!!)
            method = "PAYLOAD_GPS"
        } else if (!frame.encrypted) {
            distance = LinkMath.distanceFromRssi(result.rssi.toDouble(), 4.0, cfg.pl0Db, cfg.pathLossN)
            method = "RSSI_MODEL"
        } else {
            distance = null
            method = "NONE"
        }
        if (!isDup) st.lastDistance = distance

        // --- shared UI state ---------------------------------------------------
        totalRx.incrementAndGet()
        if (!isDup) totalRxNoDup.incrementAndGet()
        EngineHub.rxCount.value = totalRx.get()
        EngineHub.rxCountNoDup.value = totalRxNoDup.get()
        EngineHub.lastRssi.value = result.rssi
        EngineHub.lastDistanceM.value = distance
        EngineHub.lastMessage.value = frame.message
        EngineHub.lastPhyActual.value = phyName(result.primaryPhy)
        EngineHub.prr.value = if (st.count > 0) st.countNoDup.toDouble() / st.count else 0.0
        val ci = LinkMath.wilson95(st.countNoDup.toInt(), st.count.toInt())
        EngineHub.prrCi.value = ci
        EngineHub.chartSeries.value = (EngineHub.chartSeries.value +
            Triple(unixMs, result.rssi, result.primaryPhy)).takeLast(600)
        EngineHub.senderLines.value = senders.map { (id, s) ->
            val ciL = LinkMath.wilson95(s.countNoDup.toInt(), s.count.toInt())
            "$id pkts=${s.count} uniq=${s.countNoDup} miss=${s.missed} " +
                "PRR=${String.format("%.3f", if (s.count > 0) s.countNoDup.toDouble() / s.count else 0.0)} " +
                "[${String.format("%.3f", ciL[0])},${String.format("%.3f", ciL[1])}] " +
                "RSSI avg/min/max=${if (s.rssiN > 0) String.format("%.1f", s.rssiSum / s.rssiN) else "-"}" +
                "/${if (s.rssiMin <= 126) s.rssiMin else "-"}" +
                "/${if (s.rssiMax >= -127) s.rssiMax else "-"} " +
                "phy=${LrbPayload.PHY_NAMES.getOrNull(s.lastPhyClaimed)}/${phyName(s.lastPhyActual)} " +
                "d=${s.lastDistance?.let { String.format("%.0f m", it) } ?: "-"}"
        }

        // --- CSV ---------------------------------------------------------------
        store.writeScan(
            csvRow(monoMs, unixMs, result.device.address, frame.deviceId, frame.seq,
                frame.phy, result.primaryPhy, result.secondaryPhy, frame.mode,
                frame.intervalMs, frame.batteryPct, result.rssi,
                result.txPower, rec.txPowerLevel.takeIf { it != Int.MIN_VALUE }, frame.encrypted,
                frame.gpsValid, frame.lat, frame.lon, frame.altM, frame.speedKmh, frame.headingDeg,
                frame.gpsAgeS, frame.tsUnixS, frame.message, frame.payloadLen, true, isDup,
                fix?.lat, fix?.lon, fix?.altM, fix?.accuracyM, fix?.satsUsed, fix?.satsView,
                distance, method, cfg.pathLossN)
        )
    }

    private fun gap(last: Int, cur: Int): Int {
        val d = (cur - last) and 0xFFFF
        return if (d in 1..1000) d - 1 else 0
    }

    fun senderSnapshot(): Map<String, SenderStats> = senders.toMap()

    fun stop(reason: String) {
        running.set(false)
        try { EngineHub.adapter()?.bluetoothLeScanner?.stopScan(callback) } catch (_: Exception) {}
        EngineHub.rxRunning.value = false
        EngineHub.appendLog("RX stopped ($reason)")
    }

    private fun phyName(p: Int): String = when (p) {
        android.bluetooth.BluetoothDevice.PHY_LE_1M -> "LE_1M"
        android.bluetooth.BluetoothDevice.PHY_LE_2M -> "LE_2M"
        android.bluetooth.BluetoothDevice.PHY_LE_CODED -> "CODED"
        android.bluetooth.le.ScanResult.PHY_UNUSED -> "UNUSED"
        else -> "PHY_$p"
    }

    private fun errorCodeName(code: Int): String = when (code) {
        ScanCallback.SCAN_FAILED_ALREADY_STARTED -> "ALREADY_STARTED"
        ScanCallback.SCAN_FAILED_APPLICATION_REGISTRATION_FAILED -> "REGISTRATION_FAILED"
        ScanCallback.SCAN_FAILED_INTERNAL_ERROR -> "INTERNAL_ERROR"
        ScanCallback.SCAN_FAILED_FEATURE_UNSUPPORTED -> "FEATURE_UNSUPPORTED"
        ScanCallback.SCAN_FAILED_OUT_OF_HARDWARE_RESOURCES -> "OUT_OF_HW_RESOURCES"
        ScanCallback.SCAN_FAILED_SCANNING_TOO_FREQUENTLY -> "SCANNING_TOO_FREQUENTLY"
        else -> "CODE_$code"
    }
}
