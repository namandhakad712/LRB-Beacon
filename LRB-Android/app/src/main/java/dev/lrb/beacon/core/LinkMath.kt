package dev.lrb.beacon.core

import kotlin.math.PI
import kotlin.math.log10
import kotlin.math.sqrt
import kotlin.math.atan2
import kotlin.math.sin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.abs

/**
 * Deterministic link math used by both the app (live model views) and the
 * offline analysis toolkit. Airtime formulas follow Bluetooth Core Spec 6.1,
 * Vol 6 Part B (LE uncoded: preamble 1 octet @1M; LE coded: uncoded preamble
 * 80 µs, FEC block 1 = AA 32 b + CI 2 b + TERM1 always S=8, FEC block 2 =
 * PDU + CRC-24 + TERM2 at S per CI). Valid for PDU lengths 2..258 octets.
 */
object LinkMath {

    const val EARTH_RADIUS_M = 6371008.8 // IUGG mean radius

    /** Great-circle distance (m) between two WGS84 degree coordinates. */
    fun haversineM(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val p1 = lat1 * PI / 180.0
        val p2 = lat2 * PI / 180.0
        val dp = (lat2 - lat1) * PI / 180.0
        val dl = (lon2 - lon1) * PI / 180.0
        val a = sin(dp / 2).pow(2) + cos(p1) * cos(p2) * sin(dl / 2).pow(2)
        return 2 * EARTH_RADIUS_M * atan2(sqrt(a), sqrt(1 - a))
    }

    /**
     * Air time (µs) of an LE packet whose PDU is [pduOctets] long.
     *  - LE 1M: T = preamble(8) + AA(32) + 8*PDU + CRC24(24)  µs
     *  - Coded S=2: T = 80+256+16+24 + 2*8*(PDU+3) + 6   µs  (= 462 µs min @ PDU=2)
     *  - Coded S=8: T = 80+256+16+24 + 8*8*(PDU+3) + 24  µs
     * (PDU excludes the 3-octet CRC, which is carried in FEC block 2 / tail.)
     */
    fun airtimeUs(phy: Int, pduOctets: Int): Double {
        val pdu = pduOctets.coerceIn(2, 258)
        return when (phy) {
            LrbPayload.PHY_LE_1M -> 64.0 + 8.0 * pdu
            LrbPayload.PHY_CODED_S2 -> 382.0 + 16.0 * (pdu + 3)
            LrbPayload.PHY_CODED_S8 -> 400.0 + 64.0 * (pdu + 3)
            else -> 64.0 + 8.0 * pdu // LE 2M treated as 1M for conservative estimate
        }
    }

    /** Rough LE PDU length (octets) for our payload. [payloadOctets] is the app payload. */
    fun pduEstimate(payloadOctets: Int, legacyMode: Boolean): Int =
        if (legacyMode) 2 + 6 + 3 + payloadOctets else 2 + 6 + 3 + payloadOctets

    /** Fraction of time the radio is on air for a periodic beacon. */
    fun dutyCycle(airtimeUs: Double, intervalMs: Double): Double =
        (airtimeUs / 1000.0) / intervalMs.coerceAtLeast(0.001)

    /**
     * Log-distance model RSSI (dBm) at distance d (m):
     * RSSI(d) = Ptx(dBm) − PL0(dB) − 10·n·log10(max(d,1))
     */
    fun rssiAt(distanceM: Double, txDbm: Double, pl0Db: Double, n: Double): Double =
        txDbm - pl0Db - 10.0 * n * log10(maxOf(distanceM, 1.0))

    /** Inverse of [rssiAt]: distance estimate (m) from RSSI. */
    fun distanceFromRssi(rssiDbm: Double, txDbm: Double, pl0Db: Double, n: Double): Double =
        10.0.pow(((txDbm - pl0Db - rssiDbm) / (10.0 * n)).coerceIn(-6.0, 6.0))

    /** Wilson score interval (95%) for a binomial proportion k/n. Returns [lo, hi]. */
    fun wilson95(successes: Int, trials: Int): DoubleArray {
        if (trials <= 0) return doubleArrayOf(0.0, 1.0)
        val z = 1.959963984540054
        val p = successes.toDouble() / trials
        val denom = 1 + z * z / trials
        val center = p + z * z / (2 * trials)
        val spread = z * sqrt((p * (1 - p) + z * z / (4.0 * trials)) / trials)
        val lo = ((center - spread) / denom).coerceIn(0.0, 1.0)
        val hi = ((center + spread) / denom).coerceIn(0.0, 1.0)
        return doubleArrayOf(lo, hi)
    }

    /**
     * Projected beacon runtime (hours) on a fixed energy budget, e.g. the
     * emergency reserve of a "0%" phone. I_tx = radio-on TX current (mA),
     * I_base = system base current with radios alive but screen off (mA).
     */
    fun runtimeProjectionHours(
        batteryMah: Double, txCurrentMa: Double, baseCurrentMa: Double,
        intervalMs: Double, payloadOctets: Int, phy: Int, legacyMode: Boolean
    ): Double {
        val t = airtimeUs(phy, pduEstimate(payloadOctets, legacyMode)) / 1000.0 // ms on air
        val duty = t / intervalMs.coerceAtLeast(0.001)
        val avgMa = duty * txCurrentMa + baseCurrentMa
        return batteryMah / avgMa
    }

    /** Free-space path loss (dB) at distance d (m) and frequency f (MHz), Friis/ITU-R P.525. */
    fun freeSpacePl(distanceM: Double, freqMhz: Double): Double {
        val d = maxOf(distanceM, 0.001)
        return 20.0 * log10((4.0 * PI * d * freqMhz * 1e6) / 299792458.0)
    }
}
