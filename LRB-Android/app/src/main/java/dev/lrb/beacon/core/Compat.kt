package dev.lrb.beacon.core

import android.Manifest
import android.content.pm.ServiceInfo
import android.os.Build

/**
 * Android 10 → 14 compatibility matrix — the SINGLE source of truth for
 * which runtime permissions the OS actually enforces at each API level and
 * how the typed foreground service must be promoted.
 *
 * Why this exists: the v1.1.2 field build was unusable below Android 12
 * (it demanded API-31 Bluetooth permissions on levels where they do not
 * exist, so START TX/RX could never pass the gate), notification permission
 * denial blocked the radio entirely on Android 13/14, and the service's
 * stop path answered startForegroundService() with stopSelf() alone —
 * a RemoteServiceException crash on every supported version. This object
 * is kept free of framework *calls* (constant reads only) so a plain JVM
 * unit test can prove the whole matrix before a release is cut.
 */
object Compat {

    // ---- device classification (capability tier) --------------------------
    const val TIER_FULL_SPECTRUM = "FULL-SPECTRUM BEACON (ExtAdv + Coded PHY)"
    const val TIER_EXTENDED_1M = "EXTENDED-ADV · LE 1M only"
    const val TIER_LEGACY_ONLY = "LEGACY-ADV ONLY (classic 31-byte beacons)"
    const val TIER_UNSUPPORTED = "NO BLE ADVERTISER"

    /** Danger-level runtime permissions the OS enforces at this API level.
     *  BLUETOOTH_SCAN/ADVERTISE/CONNECT exist only on API 31+ (below that,
     *  legacy BLUETOOTH is a normal manifest permission, granted at install).
     *  BLE scanning needs ACCESS_FINE_LOCATION on every level from 29, and
     *  on 31+ also alongside a non-neverForLocation SCAN grant — the app
     *  intentionally couples scan results to GPS fixes, so it holds both. */
    fun requiredRuntimePermissions(sdk: Int): List<String> {
        val list = mutableListOf<String>()
        if (sdk >= 31) {
            list += Manifest.permission.BLUETOOTH_SCAN
            list += Manifest.permission.BLUETOOTH_ADVERTISE
            list += Manifest.permission.BLUETOOTH_CONNECT
        }
        list += Manifest.permission.ACCESS_FINE_LOCATION
        return list
    }

    /** Nice-to-have runtime permissions — denial must degrade the UX, never
     *  block the radio. POST_NOTIFICATIONS (33+) only silences the FGS
     *  notification; the experiment itself is unaffected. */
    fun optionalPermissions(sdk: Int): List<String> =
        if (sdk >= 33) listOf(Manifest.permission.POST_NOTIFICATIONS) else emptyList()

    /** Capability tier from the adapter fingerprint — tells the user which
     *  presets can actually run on this handset. */
    fun deviceTier(leExtendedAdv: Boolean, leCodedPhy: Boolean, multipleAdv: Boolean): String =
        when {
            leExtendedAdv && leCodedPhy -> TIER_FULL_SPECTRUM
            leExtendedAdv -> TIER_EXTENDED_1M
            multipleAdv -> TIER_LEGACY_ONLY
            else -> TIER_UNSUPPORTED
        }

    /**
     * Foreground-service promotion ladder for API 26..34:
     *   1. typed CONNECTED_DEVICE (+LOCATION only when the runtime location
     *      grant is actually held — Android 14 throws SecurityException
     *      otherwise, and a CONNECTED_DEVICE promotion without a qualifying
     *      grant throws too),
     *   2. typed CONNECTED_DEVICE alone (a TX-only session needs no location),
     *   3. untyped startForeground (always legal, and it still satisfies the
     *      startForegroundService() contract on the stop path).
     * The service tries each candidate until one lands. Below API 29 there
     * are no service types at all.
     */
    fun fgsTypeCandidates(sdk: Int, fineLocationGranted: Boolean, btConnectGranted: Boolean): List<Int> {
        if (sdk < 29) return listOf(0)
        val connected = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        val candidates = mutableListOf<Int>()
        if (fineLocationGranted) {
            candidates += connected or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        }
        if (btConnectGranted) candidates += connected
        candidates += 0
        return candidates
    }

    /** SDK range this build officially supports, for the self-check card. */
    const val MIN_SUPPORTED_SDK = 26  // Android 8.0 — AdvertisingSet + Extended Adv APIs
    const val MAX_TESTED_SDK = 34     // Android 14 — typed FGS + POST_NOTIFICATIONS era

    fun isSupported(sdk: Int): Boolean = sdk in MIN_SUPPORTED_SDK..MAX_TESTED_SDK
}
