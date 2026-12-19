package dev.lrb.beacon.telemetry

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.Debug
import android.os.PowerManager
import dev.lrb.beacon.EngineHub
import dev.lrb.beacon.model.TelemetrySample
import dev.lrb.beacon.model.csvRow
import dev.lrb.beacon.storage.SessionStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

/**
 * 1 Hz whole-system telemetry sampler. Every field is logged per second so
 * the offline analysis can correlate battery drain / thermal / CPU state with
 * RF events. /proc/stat is read defensively (SELinux blocks it on modern
 * Android); the fallback reports only the app's own CPU time via Debug.
 */
class TelemetryCollector(private val context: Context, private val store: SessionStore) {

    @Volatile var running = false
    private var lastStat: LongArray? = null
    private var lastAppCpu: Long? = null

    class Snapshot(val sample: TelemetrySample)

    fun latest(): TelemetrySample? = collectOnce()

    fun start(intervalMs: Long = 1000L) {
        if (running) return
        running = true
        EngineHub.scope.launch {
            while (isActive && running) {
                val s = collectOnce()
                if (s != null) {
                    store.writeTelemetry(csvRow(
                        System.currentTimeMillis(), android.os.SystemClock.elapsedRealtime(),
                        s.batteryPct, s.batteryMv, s.chargeCounterUah, s.currentUa,
                        s.charging, s.plugged, s.screenOn, s.doze, s.powerSave, s.thermalStatus,
                        s.cpuPct, s.memAvailMb, s.memTotalMb, s.btOn, s.netOnline,
                        s.gnssSatsUsed, s.gnssSatsView, s.fixAccM, s.lat, s.lon, s.altM,
                        s.speedMps, s.cn0AvgDbHz, s.hdop, s.appPssKb
                    ))
                    EngineHub.telemetryLine.value =
                        "bat=${s.batteryPct ?: "?"}% ${s.batteryMv ?: "?"}mV " +
                        "I=${s.currentUa ?: "?"}µA cc=${s.chargeCounterUah ?: "?"}µAh " +
                        "chg=${s.charging} thr=${s.thermalStatus} cpu=${s.cpuPct ?: "?"}% " +
                        "mem=${s.memAvailMb.toInt()}/${s.memTotalMb.toInt()}MB " +
                        "sats=${s.gnssSatsUsed}/${s.gnssSatsView} acc=${s.fixAccM ?: "?"}m " +
                        "net=${s.netOnline} doze=${s.doze}"
                }
                delay(intervalMs)
            }
        }
    }

    fun stop() { running = false }

    @Suppress("DEPRECATION")
    private fun collectOnce(): TelemetrySample? {
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val chargeCounter = bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
            .takeIf { it != Long.MIN_VALUE && it != 0L }
        val currentNow = bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
            .takeIf { it != Long.MIN_VALUE }
        val sticky: Intent? = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = sticky?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = sticky?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val pct = if (level >= 0 && scale > 0) (100 * level) / scale else null
        val mv = sticky?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1)  // mV (vendor convention)
        val tempC10 = sticky?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1)
        val status = sticky?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val plugged = sticky?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || plugged != 0

        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val thermal = if (Build.VERSION.SDK_INT >= 29) pm.currentThermalStatus else -1

        val cpuPct = readProcStatCpu()

        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)

        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val net = if (Build.VERSION.SDK_INT >= 23) {
            val caps = cm.getNetworkCapabilities(cm.activeNetwork)
            caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        } else false

        // isEnabled is CONNECT-protected on API 31+; unguarded it crashes the
        // telemetry coroutine (SecurityException) when "Nearby devices" is
        // revoked mid-session (audit finding #1, 2026-12-19). The engines
        // already wrap their identical calls; this one was missed.
        val btOn = try { EngineHub.adapter()?.isEnabled == true } catch (_: SecurityException) { false }

        val pss = try { Debug.getPss().toDouble() } catch (_: Exception) { null }

        return TelemetrySample(
            pct, mv?.takeIf { it > 0 }, chargeCounter, currentNow, charging, plugged,
            pm.isInteractive, pm.isDeviceIdleMode, pm.isPowerSaveMode, thermal, cpuPct,
            mi.availMem / 1e6, mi.totalMem / 1e6, btOn, net,
            locSatsUsed, locSatsView, locFixAcc, locLat, locLon, locAlt, locSpeed,
            locCn0, locHdop, pss
        )
    }

    // Injected by BeaconForegroundService after construction (keeps ctor simple).
    @Volatile var locSatsUsed = 0
    @Volatile var locSatsView = 0
    @Volatile var locFixAcc: Double? = null
    @Volatile var locLat: Double? = null
    @Volatile var locLon: Double? = null
    @Volatile var locAlt: Double? = null
    @Volatile var locSpeed: Double? = null
    @Volatile var locCn0: Double? = null
    @Volatile var locHdop: Double? = null

    /** Total-system CPU % since last call via /proc/stat, or null if blocked. */
    private fun readProcStatCpu(): Double? {
        return try {
            val line = File("/proc/stat").useLines { it.firstOrNull() } ?: return null
            val f = line.trim().split(Regex("\\s+"))
            if (f.isEmpty() || f[0] != "cpu") return null
            val v = f.drop(1).take(8).map { it.toLong() }.toLongArray()
            val idle = v[3] + (v.getOrElse(4) { 0 })
            val total = v.sum()
            val prev = lastStat
            lastStat = longArrayOf(total, idle)
            if (prev != null) {
                val dt = total - prev[0]
                val di = idle - prev[1]
                if (dt > 0) (100.0 * (dt - di) / dt).coerceIn(0.0, 100.0) else null
            } else null
        } catch (_: Exception) {
            null // SELinux may deny /proc/stat on modern devices — logged as null
        }
    }
}
