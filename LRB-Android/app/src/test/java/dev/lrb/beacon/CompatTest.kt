package dev.lrb.beacon

import android.Manifest
import android.content.pm.ServiceInfo
import dev.lrb.beacon.core.Compat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM proof of the Android 10 → 14 compatibility matrix (see core/Compat.kt).
 * These assertions encode the exact field failures fixed in v1.1.3:
 * API-31 Bluetooth permissions demanded on Android 10/11 (radio could never
 * start), POST_NOTIFICATIONS treated as required on Android 13/14, and a
 * stop path that answered startForegroundService() without startForeground().
 */
class CompatTest {

    @Test
    fun `permissions per api level`() {
        // Android 8..11 (26..30): ONLY precise location is runtime-enforced —
        // legacy BLUETOOTH/BLUETOOTH_ADMIN are normal install-time permissions.
        for (sdk in intArrayOf(26, 28, 29, 30)) {
            assertEquals(
                listOf(Manifest.permission.ACCESS_FINE_LOCATION),
                Compat.requiredRuntimePermissions(sdk))
            assertTrue(Compat.optionalPermissions(sdk).isEmpty())
        }
        // Android 12/13 (31..32): Nearby-devices triplet + location.
        val api31 = Compat.requiredRuntimePermissions(31)
        assertTrue(api31.containsAll(listOf(
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_ADVERTISE,
            Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.ACCESS_FINE_LOCATION)))
        // Notifications do not exist as a runtime permission below 33.
        assertTrue(Compat.optionalPermissions(32).isEmpty())
        // Android 13/14 (33+): POST_NOTIFICATIONS exists but is OPTIONAL.
        assertTrue(Compat.optionalPermissions(34)
            .contains(Manifest.permission.POST_NOTIFICATIONS))
    }

    @Test
    fun `device tier classification`() {
        assertEquals(Compat.TIER_FULL_SPECTRUM, Compat.deviceTier(true, true, true))
        assertEquals(Compat.TIER_EXTENDED_1M, Compat.deviceTier(true, false, true))
        assertEquals(Compat.TIER_LEGACY_ONLY, Compat.deviceTier(false, false, true))
        assertEquals(Compat.TIER_UNSUPPORTED, Compat.deviceTier(false, false, false))
    }

    @Test
    fun `fgs promotion ladder`() {
        // Below API 29 there are no service types: single untyped promotion.
        assertEquals(listOf(0), Compat.fgsTypeCandidates(28, false, false))
        // Android 14 with both grants: typed (CONNECTED_DEVICE|LOCATION) first,
        // then CONNECTED_DEVICE alone, then the untyped contract-satisfier.
        val full = Compat.fgsTypeCandidates(34, true, true)
        assertEquals(
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION, full[0])
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE, full[1])
        assertEquals(0, full[2])
        // Android 14 with location denied: the ladder must NEVER offer a
        // LOCATION-typed start (SecurityException) — TX-only must survive.
        val noFine = Compat.fgsTypeCandidates(34, false, true)
        assertTrue(noFine.none {
            it and ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION != 0
        })
        assertTrue(noFine.contains(ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE))
        // And with neither grant: only the untyped rung remains.
        assertEquals(listOf(0), Compat.fgsTypeCandidates(34, false, false))
    }

    @Test
    fun `supported sdk window`() {
        assertTrue(Compat.isSupported(29))  // Android 10
        assertTrue(Compat.isSupported(30))  // Android 11
        assertTrue(Compat.isSupported(31))  // Android 12
        assertTrue(Compat.isSupported(32))  // Android 12L/13? 32 = 12L
        assertTrue(Compat.isSupported(33))  // Android 13
        assertTrue(Compat.isSupported(34))  // Android 14
    }
}
