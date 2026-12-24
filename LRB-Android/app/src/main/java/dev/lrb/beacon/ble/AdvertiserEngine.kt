package dev.lrb.beacon.ble

import android.bluetooth.BluetoothAdapter
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertisingSet
import android.bluetooth.le.AdvertisingSetCallback
import android.bluetooth.le.AdvertisingSetParameters
import android.bluetooth.le.BluetoothLeAdvertiser
import android.os.Handler
import android.os.Looper
import dev.lrb.beacon.EngineHub
import kotlinx.coroutines.launch
import dev.lrb.beacon.core.CryptoEngine
import dev.lrb.beacon.core.DeviceIdentity
import dev.lrb.beacon.core.LinkMath
import dev.lrb.beacon.core.LrbPayload
import dev.lrb.beacon.model.AdvTick
import dev.lrb.beacon.model.csvRow
import dev.lrb.beacon.storage.SessionStore
import dev.lrb.beacon.telemetry.LocationEngine
import dev.lrb.beacon.telemetry.TelemetryCollector
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Transmitter engine. Uses the API 26+ AdvertisingSet API for LE Extended
 * Advertising on LE 1M or LE Coded PHY, or the legacy 4.x path for baseline.
 *
 * NOTE (research honesty): Android exposes only PHY_LE_1M / PHY_LE_CODED —
 * the S=2 vs S=8 coding scheme choice inside LE Coded PHY is decided by the
 * controller firmware and is NOT exposed by the public API. The payload's
 * PHY nibble records what we requested; receivers log the PHY the packet was
 * actually received on (ScanResult.getPrimaryPhy()), and an nRF Sniffer /
 * Sniffle capture is the recommended ground truth for the coding scheme.
 */
class AdvertiserEngine(
    private val store: SessionStore,
    private val location: LocationEngine,
    private val telemetry: TelemetryCollector
) {
    data class TxConfig(
        val legacyMode: Boolean,       // true = legacy 4.x adv (1M, 27 B frame)
        val phy: Int,                  // LrbPayload.PHY_* (requested)
        val intervalMs: Int,
        val mode: Int,                 // LrbPayload.MODE_*
        val sos: Boolean,
        val message: String,
        val encrypt: Boolean,
        val txDbm: Int = AdvertisingSetParameters.TX_POWER_HIGH // REQUESTED dBm; stack clamps, reported value is logged
    )

    private var advertiser: BluetoothLeAdvertiser? = null
    private var advertisingSet: AdvertisingSet? = null
    private var cfg: TxConfig? = null
    private val seq = AtomicInteger(0)
    private val running = AtomicBoolean(false)
    private var reportedTxDbm: Int? = null
    private var maxAdvLen = 0
    /** v1.2.2: set true once onAdvertisingSetStarted(SUCCESS); the manifest's
     *  config_tx carries tx_started so an archive can never again show
     *  "legacy=true, zero rows" without recording that the radio refused
     *  (field evidence 2026-12-24, Redmi run at 17:49-17:51). */
    private var lastStartOk = false
    /** v1.2.2: one eager retry. The first startAdvertisingSet after a stop can
     *  race the stack's cleanup (INTERNAL_ERROR / too-many-advertisers
     *  while the previous set is still tearing down) — one delayed retry
     *  converts a "TX start rejected" dead session into a working one. */
    private var retriedOnce = false

    private val mainHandler = Handler(Looper.getMainLooper())
    private val callback = object : AdvertisingSetCallback() {
        override fun onAdvertisingSetStarted(set: AdvertisingSet?, txPower: Int, status: Int) {
            reportedTxDbm = if (set != null && status == ADVERTISE_SUCCESS) txPower else null
            // THE v1.2.0 FIX: capture the live AdvertisingSet handle. v1.1.x
            // never assigned it, so every emit() after the first re-called
            // startAdvertisingSet() → ADVERTISE_FAILED_ALREADY_STARTED →
            // stop() killed the tick loop. Field evidence (2026-12-18,
            // Tecno KE5k + Redmi 11 Prime): seq frozen at 0 in all received
            // frames, controller rebroadcast the stale first frame, receiver
            // duplicate-filtered it — one real packet per session.
            if (set != null && status == ADVERTISE_SUCCESS) {
                advertisingSet = set
                lastStartOk = true
                retriedOnce = false
            }
            EngineHub.appendLog(
                "adv set started: status=$status txPower=${txPower}dBm " + statusName(status)
            )
            if (status != ADVERTISE_SUCCESS) {
                if (!retriedOnce && running.get()) {
                    retriedOnce = true
                    EngineHub.appendLog(
                        "TX start failed (${statusName(status)}) — retrying ONCE in 1500 ms " +
                        "(stack teardown race); if the retry also fails the engine stops cleanly"
                    )
                    mainHandler.postDelayed({
                        if (running.get() && advertisingSet == null) {
                            EngineHub.appendLog("TX retry: re-calling startAdvertisingSet")
                            emit()
                        }
                    }, 1500)
                    return
                }
                EngineHub.txStalled.value = true
                EngineHub.appendLog(
                    "TX ENGINE FAILED TO START (${statusName(status)}) — see the capability card above; " +
                    "try LEGACY mode if this controller refuses Extended Advertising"
                )
            }
        }

        override fun onAdvertisingDataSet(set: AdvertisingSet?, status: Int) {
            if (status == ADVERTISE_SUCCESS) {
                EngineHub.appendLog("adv data live: seq=${EngineHub.lastSeq.value} bytes=${EngineHub.lastPayloadBytes}")
            } else {
                EngineHub.appendLog("adv data set FAILED status=$status (${statusName(status)})")
            }
        }

        override fun onAdvertisingSetStopped(set: AdvertisingSet?) {
            EngineHub.appendLog("adv set stopped by stack")
            running.set(false)
            EngineHub.txRunning.value = false
        }
    }

    fun supported(adapter: BluetoothAdapter?): Boolean =
        adapter != null && adapter.isMultipleAdvertisementSupported

    fun start(adapter: BluetoothAdapter?, config: TxConfig): Boolean {
        if (running.get()) stop("restart")
        val adv = adapter?.bluetoothLeAdvertiser
        if (adv == null) {
            EngineHub.appendLog("TX FAILED: no BluetoothLeAdvertiser")
            return false
        }
        // isEnabled is CONNECT-protected on API 31+; the caller gates on the
        // permission matrix first, and this try-guard keeps the engine itself
        // safe on any order of calls.
        val enabled = try { adapter.isEnabled } catch (_: SecurityException) { true }
        if (!enabled) {
            EngineHub.appendLog("TX FAILED: Bluetooth adapter is OFF — enable it in settings")
            return false
        }
        maxAdvLen = adapter.leMaximumAdvertisingDataLength
        if (!config.legacyMode) {
            if (maxAdvLen <= 0) {
                EngineHub.appendLog("TX FAILED: LE Extended Advertising unsupported (leMaxAdvLen=0)")
                return false
            }
            if (config.phy == LrbPayload.PHY_CODED_S2 || config.phy == LrbPayload.PHY_CODED_S8) {
                if (!adapter.isLeCodedPhySupported) {
                    EngineHub.appendLog("TX FAILED: isLeCodedPhySupported()==false on this controller")
                    return false
                }
            }
        }
        advertiser = adv
        cfg = config
        seq.set(0)
        running.set(true)
        // Honest config line: what was ASKED, including the units the radio
        // will actually accept (field logs 2026-12-18 showed interval 200 ms
        // requested but only the 1000 ms legacy fallback ever ran — with no
        // hint anywhere that the request had been ignored).
        EngineHub.appendLog(
            "TX started: mode=${if (config.legacyMode) "legacy-31B" else "extended-${payloadLabel(config.phy)}"} " +
            "requested=${config.txDbm}dBm interval=${config.intervalMs}ms " +
            "maxAdvLen=$maxAdvLen")
        scheduleTick()
        return true
    }

    private fun payloadLabel(phy: Int): String = when (phy) {
        LrbPayload.PHY_LE_1M -> "1M"
        LrbPayload.PHY_CODED_S2 -> "coded-S2"
        LrbPayload.PHY_CODED_S8 -> "coded-S8"
        else -> "phy$phy"
    }

    private fun scheduleTick() {
        if (!running.get()) return
        mainHandler.postDelayed({
            if (running.get()) {
                emit()
                scheduleTick()
            }
        }, (cfg?.intervalMs ?: 1000).toLong())
    }

    /** Build a fresh frame (new seq, live GPS + battery) and push it into the radio. */
    private fun emit() {
        val c = cfg ?: return
        val s = seq.getAndIncrement() and 0xFFFF
        val now = System.currentTimeMillis() / 1000
        val fix = location.latest()
        val batt = telemetry.latest()
        val battPct = batt?.batteryPct
        val gpsValid = fix?.hasFix() == true
        val dev = DeviceIdentity.deviceId(EngineHub.appContext)

        val payload: ByteArray = if (c.legacyMode) {
            LrbPayload.buildLegacy(dev, s, battPct, c.phy, c.mode, gpsValid, false,
                fix?.lat, fix?.lon, fix?.altM, kmh(fix?.speedMps), c.intervalMs)
        } else {
            LrbPayload.buildExtended(dev, s, battPct, c.phy, c.mode, gpsValid, c.encrypt,
                fix?.lat, fix?.lon, fix?.altM, kmh(fix?.speedMps), fix?.headingDeg,
                fix?.ageS, now, c.message, c.intervalMs)
        }

        val data = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .setIncludeTxPowerLevel(false)
            .addManufacturerData(LrbPayload.MANUFACTURER_ID, payload)
            .build()

        try {
            val set = advertisingSet
            if (set == null) {
                val params = AdvertisingSetParameters.Builder()
                    .setLegacyMode(c.legacyMode)
                    .setConnectable(false)
                    .setScannable(false)
                    .setIncludeTxPower(true)
                    .setInterval(intervalUnits(c.intervalMs))
                    .setTxPowerLevel(c.txDbm)
                    .apply {
                        if (!c.legacyMode) {
                            val p = if (c.phy == LrbPayload.PHY_CODED_S2 ||
                                c.phy == LrbPayload.PHY_CODED_S8
                            ) {
                                android.bluetooth.BluetoothDevice.PHY_LE_CODED
                            } else android.bluetooth.BluetoothDevice.PHY_LE_1M
                            setPrimaryPhy(p)
                            setSecondaryPhy(p)
                        }
                    }
                    .build()
                advertiser?.startAdvertisingSet(params, data, null, null, null, 0, 0, callback, mainHandler)
            } else {
                // setAdvertisingData() re-uses the LIVE radio resource: no
                // ALREADY_STARTED race, no restart penalty, payload rotates.
                set.setAdvertisingData(data)
            }
        } catch (e: Exception) {
            EngineHub.appendLog("adv emit error: ${e.message}")
            return
        }

        val pdu = LinkMath.pduEstimate(payload.size, c.legacyMode)
        val air = LinkMath.airtimeUs(c.phy, pdu)
        val duty = LinkMath.dutyCycle(air, c.intervalMs.toDouble())
        EngineHub.txCount.value = EngineHub.txCount.value + 1
        EngineHub.lastSeq.value = s
        EngineHub.lastPayloadBytes.value = payload.size
        // CSV append off the main handler — at the 100 ms walk-test cadence this
        // is 10 flushes/s and must never jank the UI thread (order is recovered
        // from seq, so out-of-order appends are harmless).
        EngineHub.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            store.writeAdv(
                csvRow(System.currentTimeMillis(), System.currentTimeMillis(), s, c.phy, c.intervalMs,
                    payload.size, c.txDbm, reportedTxDbm,
                    battPct ?: -1, batt?.batteryMv ?: -1, gpsValid, fix?.lat, fix?.lon, fix?.altM,
                    kmh(fix?.speedMps), fix?.headingDeg, fix?.ageS, c.encrypt, c.mode, air, duty)
            )
        }
    }

    private fun kmh(mps: Double?): Int? = mps?.let { (it * 3.6).toInt() }

    /** Interval in 0.625 ms units; valid range 160 (100 ms) .. 16777215. */
    private fun intervalUnits(ms: Int): Int {
        val u = (ms / 0.625).toInt().coerceIn(160, 16777215)
        return u
    }

    fun stop(reason: String) {
        running.set(false)
        try { advertisingSet?.enableAdvertising(false, 0, 0) } catch (_: Exception) {}
        try { advertiser?.stopAdvertisingSet(callback) } catch (_: Exception) {}
        advertisingSet = null
        EngineHub.txRunning.value = false
        EngineHub.appendLog("TX stopped ($reason)")
    }
}

private fun statusName(status: Int): String = when (status) {
    AdvertisingSetCallback.ADVERTISE_SUCCESS -> "SUCCESS"
    AdvertisingSetCallback.ADVERTISE_FAILED_DATA_TOO_LARGE -> "DATA_TOO_LARGE"
    AdvertisingSetCallback.ADVERTISE_FAILED_TOO_MANY_ADVERTISERS -> "TOO_MANY_ADVERTISERS"
    AdvertisingSetCallback.ADVERTISE_FAILED_ALREADY_STARTED -> "ALREADY_STARTED"
    AdvertisingSetCallback.ADVERTISE_FAILED_INTERNAL_ERROR -> "INTERNAL_ERROR"
    AdvertisingSetCallback.ADVERTISE_FAILED_FEATURE_UNSUPPORTED -> "FEATURE_UNSUPPORTED"
    else -> "STATUS_$status"
}
