package dev.lrb.beacon.storage

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import dev.lrb.beacon.BuildConfig
import dev.lrb.beacon.EngineHub
import dev.lrb.beacon.core.DeviceIdentity
import org.json.JSONObject
import java.io.BufferedWriter
import java.io.File
import java.io.FileWriter
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Session storage: one directory per experiment session under
 * Android/data/dev.lrb.beacon/files/sessions/<UTC timestamp>/ with five CSV
 * streams + a JSON manifest. Every CSV line is flushed immediately so a crash
 * or battery death still leaves a usable dataset. Export = zip + FileProvider
 * share (SAF / file manager).
 */
class SessionStore(private val context: Context) {

    val dir: File
    private val advW: BufferedWriter
    private val scanW: BufferedWriter
    private val teleW: BufferedWriter
    private val markW: BufferedWriter
    private val lock = Any()
    private val startedUnixMs = System.currentTimeMillis()

    companion object {
        val ADV_HEADER = "ts_mono_ms,ts_unix_ms,seq,phy,interval_ms,payload_len,tx_setting_dbm," +
            "reported_tx_dbm,batt_pct,batt_mv,gps_valid,lat,lon,alt_m,speed_kmh,heading_deg," +
            "gps_age_s,encrypted,mode,airtime_us,duty_cycle"
        val SCAN_HEADER = "ts_mono_ms,ts_unix_ms,mac,dev_id,seq,claimed_phy,actual_phy_primary," +
            "actual_phy_secondary,mode,interval_ms,batt_pct,rssi_dbm,adv_tx_power,adv_tx_power_level," +
            "encrypted,gps_valid,lat,lon,alt_m,speed_kmh,heading_deg,gps_age_s,ts_unix_payload," +
            "message,payload_len,crc_ok,dup,rx_lat,rx_lon,rx_alt_m,rx_fix_acc_m,rx_sats_used," +
            "rx_sats_view,distance_m,dist_method,pl_model_n"
        val TELEMETRY_HEADER = "ts_unix_ms,ts_mono_ms,batt_pct,batt_mv,charge_counter_uah,current_ua," +
            "charging,plugged,screen_on,doze,powersave,thermal_status,cpu_pct,mem_avail_mb,mem_total_mb," +
            "bt_on,net_online,gnss_sats_used,gnss_sats_view,fix_acc_m,lat,lon,alt_m,speed_mps," +
            "cn0_avg_dbhz,hdop,app_pss_kb"
        val MARKER_HEADER = "ts_unix_ms,label,note,lat,lon,alt_m,acc_m"
    }

    init {
        val fmt = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)
        fmt.timeZone = TimeZone.getTimeZone("UTC")
        dir = File(
            context.getExternalFilesDir(null),
            "sessions/" + fmt.format(Date(startedUnixMs))
        ).apply { mkdirs() }
        advW = writer("adv_events.csv", ADV_HEADER)
        scanW = writer("scan_events.csv", SCAN_HEADER)
        teleW = writer("telemetry.csv", TELEMETRY_HEADER)
        markW = writer("markers.csv", MARKER_HEADER)
        EngineHub.sessionPath.value = dir.absolutePath
        EngineHub.sessionOpen.value = true
        EngineHub.appendLog("session dir: ${dir.name}")
    }

    private fun writer(name: String, header: String): BufferedWriter =
        BufferedWriter(FileWriter(File(dir, name))).also {
            it.write(header); it.newLine(); it.flush()
        }

    fun writeAdv(row: String) = synchronized(lock) { advW.write(row); advW.newLine(); advW.flush() }
    fun writeScan(row: String) = synchronized(lock) { scanW.write(row); scanW.newLine(); scanW.flush() }
    fun writeTelemetry(row: String) = synchronized(lock) { teleW.write(row); teleW.newLine(); teleW.flush() }
    fun writeMarker(label: String, note: String, lat: Double?, lon: Double?, alt: Double?, acc: Double?) =
        synchronized(lock) {
            markW.write(
                dev.lrb.beacon.model.csvRow(System.currentTimeMillis(), label, note, lat, lon, alt, acc)
            )
            markW.newLine(); markW.flush()
        }

    /** Write manifest.json + zip archive; returns the zip file. */
    fun finalizeAndZip(manifestExtras: JSONObject): File {
        // v1.2.2: the engine log rides in the archive. Field evidence
        // 2026-12-24 (PHONE-1, Redmi): manifest said legacy=true yet zero
        // legacy adv rows existed — the actual failure reason ("TX start
        // rejected", per-tick exception, status code) went to the in-app
        // log stream, which was never exported. Every such session became
        // undiagnosable from the archive alone. The engine log IS experiment
        // data: it is the only place the radio's refusal is recorded.
        try {
            File(dir, "engine_log.csv").bufferedWriter().use { w ->
                w.write("elapsed_s,event\n")
                EngineHub.log.value.forEach { line ->
                    val elapsed = line.substringBefore("  ", "0").trim()
                    val event = line.substringAfter("  ", line).replace("\"", "'")
                    w.write("$elapsed,\"$event\"\n")
                }
            }
        } catch (_: Exception) {}
        val manifest = buildManifest(manifestExtras)
        File(dir, "manifest.json").writeText(manifest.toString(2))
        val zip = File(dir.parentFile, dir.name + ".zip")
        ZipOutputStream(zip.outputStream().buffered()).use { zos ->
            dir.listFiles()?.forEach { f ->
                if (f.isFile) {
                    zos.putNextEntry(ZipEntry("${dir.name}/${f.name}"))
                    f.inputStream().use { it.copyTo(zos) }
                    zos.closeEntry()
                }
            }
        }
        // close() is deliberately NOT called: export is a snapshot — the session
        // may still be live and writing rows after this zip (the manifest hashes
        // reflect export time; re-export any time for a fresh snapshot).
        return zip
    }

    private fun buildManifest(extras: JSONObject): JSONObject {
        val o = JSONObject()
        o.put("protocol", "LRB")
        // Real build identity — the field logs of 2026-12-18 showed
        // "1.0.0" on a 1.1.x build because this string was hard-coded.
        o.put("app_version", BuildConfig.VERSION_NAME)
        o.put("protocol_version", 1)
        o.put("started_unix_ms", startedUnixMs)
        o.put("ended_unix_ms", System.currentTimeMillis())
        o.put("device_id", DeviceIdentity.deviceIdHex(context))
        val dev = JSONObject()
            .put("model", android.os.Build.MODEL)
            .put("manufacturer", android.os.Build.MANUFACTURER)
            .put("board", android.os.Build.BOARD)
            .put("hardware", android.os.Build.HARDWARE)
            .put("soc_model", if (android.os.Build.VERSION.SDK_INT >= 31) android.os.Build.SOC_MODEL else null)
            .put("android_release", android.os.Build.VERSION.RELEASE)
            .put("sdk_int", android.os.Build.VERSION.SDK_INT)
        o.put("device", dev)
        EngineHub.capabilities.value?.let { cap ->
            val c = JSONObject()
                .put("le_extended_advertising", cap.leExtendedAdvertising)
                .put("le_coded_phy", cap.leCodedPhy)
                .put("le_2m_phy", cap.le2MPhy)
                .put("le_periodic_advertising", cap.lePeriodicAdvertising)
                .put("multiple_advertisement", cap.multipleAdvertisement)
                .put("offloaded_filtering", cap.offloadedFiltering)
                .put("offloaded_scan_batching", cap.offloadedScanBatching)
                .put("le_max_advertising_data_length", cap.leMaxAdvDataLen)
            o.put("capabilities", c)
        }
        o.put("experiment", extras)
        val files = JSONObject()
        dir.listFiles()?.forEach { f ->
            if (f.isFile) files.put(f.name, sha256(f))
        }
        o.put("files_sha256", files)
        return o
    }

    private fun sha256(f: File): String {
        val d = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { ins ->
            val buf = ByteArray(8192)
            while (true) {
                val n = ins.read(buf)
                if (n <= 0) break
                d.update(buf, 0, n)
            }
        }
        return d.digest().joinToString("") { String.format("%02x", it) }
    }

    fun close() {
        synchronized(lock) {
            try { advW.close() } catch (_: Exception) {}
            try { scanW.close() } catch (_: Exception) {}
            try { teleW.close() } catch (_: Exception) {}
            try { markW.close() } catch (_: Exception) {}
        }
        EngineHub.sessionOpen.value = false
    }

    fun shareZip(context: Context): Boolean {
        val zip = File(dir.parentFile, dir.name + ".zip")
        if (!zip.exists()) return false
        val uri = FileProvider.getUriForFile(context, "dev.lrb.beacon.fileprovider", zip)
        val i = Intent(Intent.ACTION_SEND).apply {
            type = "application/zip"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(Intent.createChooser(i, "Share LRB session"))
            true
        } catch (_: Exception) { false }
    }
}
