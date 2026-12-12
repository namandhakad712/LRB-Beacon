package dev.lrb.beacon

import dev.lrb.beacon.core.LrbPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Wire-format proof (JVM unit tests): the exact vectors shared with
 * LRB-Windows/lrb_payload.py --selftest, plus round-trip and tamper checks.
 * These run in CI before any release is cut — a release with a codec drift
 * between Android and Windows must never exist.
 */
class PayloadVectorTest {

    private val dev = byteArrayOf(0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07, 0x08)

    @Test fun crossPlatformSelfTestVectors() {
        assertTrue("shared vectors must round-trip byte-identically", LrbPayload.selfTest())
    }

    @Test fun legacyFrameIs27Bytes() {
        val b = LrbPayload.buildLegacy(dev, 1, 76, LrbPayload.PHY_CODED_S8, LrbPayload.MODE_SOS,
            true, false, 12.9715987, 77.5945627, 920.0, 3, 10000)
        assertEquals(LrbPayload.LEGACY_LEN, b.size)
    }

    @Test fun extendedRoundTripPreservesFields() {
        val b = LrbPayload.buildExtended(dev, 42, 76, LrbPayload.PHY_CODED_S8, LrbPayload.MODE_SOS,
            true, false, 12.9715987, 77.5945627, 920.0, 3, 90.0, 2, 1765500000L, "SOS TEST 01", 10000)
        val f = LrbPayload.parse(b) ?: throw AssertionError("extended frame failed CRC/parse")
        assertEquals(42, f.seq)
        assertEquals("SOS TEST 01", f.message)
        assertEquals(LrbPayload.MODE_SOS, f.mode)
        assertEquals(LrbPayload.PHY_CODED_S8, f.phy)
        assertEquals(76, f.batteryPct)
        assertEquals(10000, f.intervalMs)
        assertTrue(f.gpsValid)
    }

    @Test fun corruptCrcIsRejected() {
        val b = LrbPayload.buildExtended(dev, 1, 76, LrbPayload.PHY_CODED_S8, LrbPayload.MODE_SOS,
            true, false, 12.9715987, 77.5945627, 920.0, 3, 90.0, 2, 1765500000L, "SOS TEST 01", 10000)
        b[b.size - 1] = (b[b.size - 1].toInt() xor 0x01).toByte()
        assertNull("tampered frame must fail CRC", LrbPayload.parse(b))
    }

    @Test fun intervalTableSpans100msTo60s() {
        assertEquals(100, LrbPayload.INTERVAL_TABLE_MS.first())
        assertEquals(60000, LrbPayload.INTERVAL_TABLE_MS.last())
        assertEquals(1000, LrbPayload.intervalIndexFor(1200).let { LrbPayload.INTERVAL_TABLE_MS[it] })
    }
}
