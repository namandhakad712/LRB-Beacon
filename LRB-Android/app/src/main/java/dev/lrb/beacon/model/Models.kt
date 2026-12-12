package dev.lrb.beacon.model

/** CSV row helper: nulls become empty fields; commas stripped to keep rows tidy. */
fun csvRow(vararg fields: Any?): String =
    fields.joinToString(",") { f ->
        when (f) {
            null -> ""
            is Double -> if (f.isNaN() || f.isInfinite()) "" else String.format("%.7f", f).trimEnd('0').trimEnd('.')
            is Float -> if (f.isNaN() || f.isInfinite()) "" else String.format("%.4f", f).trimEnd('0').trimEnd('.')
            else -> f.toString().replace(",", ";").replace("\n", " ")
        }
    }

data class AdvTick(
    val seq: Int, val phy: Int, val intervalMs: Int, val payloadLen: Int,
    val txSettingDbm: Int, val reportedTxDbm: Int?, val batteryPct: Int, val batteryMv: Int,
    val gpsValid: Boolean, val lat: Double?, val lon: Double?, val altM: Double?,
    val speedKmh: Int?, val headingDeg: Double?, val gpsAgeS: Int?,
    val encrypted: Boolean, val mode: Int, val airtimeUs: Double, val dutyCycle: Double
)

data class ScanHit(
    val rssi: Int, val advTxPower: Int, val mac: String, val devId: String, val seq: Int,
    val claimedPhy: Int, val actualPrimaryPhy: Int, val actualSecondaryPhy: Int,
    val mode: Int, val intervalMs: Int, val batteryPct: Int, val gpsValid: Boolean,
    val lat: Double?, val lon: Double?, val altM: Double?, val speedKmh: Int?,
    val headingDeg: Double?, val gpsAgeS: Int?, val tsPayloadUnixS: Long?,
    val message: String?, val payloadLen: Int, val encrypted: Boolean,
    val rxLat: Double?, val rxLon: Double?, val rxAlt: Double?, val rxFixAccM: Double?,
    val rxSatsUsed: Int, val rxSatsView: Int, val distanceM: Double?, val distMethod: String,
    val isDup: Boolean
)

data class TelemetrySample(
    val batteryPct: Int?, val batteryMv: Int?, val chargeCounterUah: Long?, val currentUa: Long?,
    val charging: Boolean, val plugged: Int, val screenOn: Boolean, val doze: Boolean,
    val powerSave: Boolean, val thermalStatus: Int, val cpuPct: Double?, val memAvailMb: Double,
    val memTotalMb: Double, val btOn: Boolean, val netOnline: Boolean,
    val gnssSatsUsed: Int, val gnssSatsView: Int, val fixAccM: Double?,
    val lat: Double?, val lon: Double?, val altM: Double?, val speedMps: Double?,
    val cn0AvgDbHz: Double?, val hdop: Double?, val appPssKb: Double?
)

data class MarkerEvent(val label: String, val note: String, val lat: Double?, val lon: Double?,
                       val altM: Double?, val accM: Double?)
