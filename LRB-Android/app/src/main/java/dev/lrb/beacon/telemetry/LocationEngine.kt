package dev.lrb.beacon.telemetry

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.GnssStatus
import android.location.GpsStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.location.OnNmeaMessageListener
import android.os.Build
import android.os.Looper
import androidx.core.content.ContextCompat
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt

/**
 * GNSS engine: 1 Hz GPS fixes + satellite constellation statistics (used/view,
 * mean C/N0) + NMEA GGA HDOP. Requires ACCESS_FINE_LOCATION (runtime).
 * Note: GNSS status callbacks only fire while the GPS provider is enabled and
 * the client is foreground (or a location-type foreground service is running).
 */
class LocationEngine(private val context: Context) {

    class Fix(
        val lat: Double?, val lon: Double?, val altM: Double?, val accuracyM: Double?,
        val speedMps: Double?, val headingDeg: Double?, val ageS: Int?,
        val satsUsed: Int, val satsView: Int, val cn0AvgDbHz: Double?, val hdop: Double?,
        val unixMs: Long
    ) {
        fun hasFix(): Boolean = lat != null && lon != null &&
            (System.currentTimeMillis() - unixMs) <= 30_000
    }

    private val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private val lastLoc = AtomicReference<Location?>(null)
    @Volatile var satsUsed = 0
    @Volatile var satsView = 0
    @Volatile var cn0Avg: Double? = null
    @Volatile var hdop: Double? = null
    private var registeredGnss = false
    private var registeredNmea = false
    private var registeredLoc = false

    // Full interface implementation — NOT the SAM-lambda form. The SAM lambda
    // `LocationListener { l -> ... }` compiles to a class that implements only
    // onLocationChanged; onProviderEnabled/onProviderDisabled/onStatusChanged
    // only gained default bodies in API 30 stubs, so on Android 8-9.x/10
    // (API 26-29 — the Tecno KE5k field device) the framework's
    // ListenerTransport reflects onProviderDisabled(String) and hits an
    // ABSTRACT method -> java.lang.AbstractMethodError crash (field evidence
    // 2026-12-19 09:42:06, Tecno KE5k, GPS provider state change mid-session).
    private val locListener = object : LocationListener {
        override fun onLocationChanged(l: Location) { lastLoc.set(l) }
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
        override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) {}
    }

    private val gnssCallback = object : GnssStatus.Callback() {
        override fun onSatelliteStatusChanged(status: GnssStatus) {
            satsView = status.satelliteCount
            var used = 0
            var cn0Sum = 0.0
            var cn0N = 0
            for (i in 0 until status.satelliteCount) {
                if (status.usedInFix(i)) {
                    used++
                    val c = status.getCn0DbHz(i)
                    if (c > 0) { cn0Sum += c; cn0N++ }
                }
            }
            satsUsed = used
            cn0Avg = if (cn0N > 0) cn0Sum / cn0N else null
        }
    }

    private val nmeaListener = OnNmeaMessageListener { msg, _ ->
        if (msg.startsWith("\$GPGGA") || msg.startsWith("\$GNGGA")) {
            val f = msg.split(",")
            if (f.size > 8) {
                f[8].toDoubleOrNull()?.let { hdop = it }
            }
        }
    }

    fun hasFine(): Boolean = ContextCompat.checkSelfPermission(
        context, Manifest.permission.ACCESS_FINE_LOCATION
    ) == PackageManager.PERMISSION_GRANTED

    fun start(): Boolean {
        if (!hasFine()) return false
        try {
            if (lm.allProviders.contains(LocationManager.GPS_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, locListener, Looper.getMainLooper())
                registeredLoc = true
            }
            if (Build.VERSION.SDK_INT >= 30) {
                lm.registerGnssStatusCallback({ it.run() }, gnssCallback)
                registeredGnss = true
            } else if (Build.VERSION.SDK_INT >= 24) {
                @Suppress("DEPRECATION")
                lm.registerGnssStatusCallback(gnssCallback)
                registeredGnss = true
            }
            if (Build.VERSION.SDK_INT >= 24) {
                lm.addNmeaListener(nmeaListener)
                registeredNmea = true
            }
        } catch (_: Exception) {
        }
        return registeredLoc
    }

    fun latest(): Fix? {
        val l = lastLoc.get() ?: return null
        val ageMs = System.currentTimeMillis() - l.time
        return Fix(
            l.latitude, l.longitude,
            if (l.hasAltitude()) l.altitude else null,
            if (l.hasAccuracy()) l.accuracy.toDouble() else null,
            if (l.hasSpeed()) l.speed.toDouble() else null,
            if (l.hasBearing()) l.bearing.toDouble() else null,
            (ageMs / 1000).toInt(),
            satsUsed, satsView, cn0Avg, hdop, l.time
        )
    }

    fun stop() {
        try { if (registeredLoc) lm.removeUpdates(locListener) } catch (_: Exception) {}
        try { if (registeredGnss) lm.unregisterGnssStatusCallback(gnssCallback) } catch (_: Exception) {}
        try { if (registeredNmea) lm.removeNmeaListener(nmeaListener) } catch (_: Exception) {}
        registeredLoc = false; registeredGnss = false; registeredNmea = false
    }
}
