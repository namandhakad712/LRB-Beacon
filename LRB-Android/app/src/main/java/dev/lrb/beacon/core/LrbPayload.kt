package dev.lrb.beacon.core

/**
 * LRB payload codec — Kotlin mirror of LRB-Windows/lrb_payload.py (canonical).
 * Both are validated byte-for-byte against the SAME cross-platform test vectors
 * (see [selfTest]). Wire format: manufacturer-specific data, company ID 0xFFFF
 * (Bluetooth SIG value reserved for internal use/testing).
 *
 * Legacy frame (27 B, fits legacy 31-octet adv budget minus 3 B AD header):
 *   [0]'L' [1]'R' [2]ver<<4|phy<<2|mode [3]flags [4..11]device_id [12..13]seq
 *   [14]batt [15..18]lat_i32*1e7 [19..22]lon_i32*1e7 [23..24]alt_i16 [25]speed
 *   [26]CRC-8(0x07,init0x00) over 0..25
 * Extended frame (36..76 B):
 *   [0..25] same [26]heading(deg/2) [27..28]gps_age_s [29..32]unix_s
 *   [33]msg_len [34..]msg UTF-8 [last2]CRC-16-CCITT-FALSE over 0..end-3
 * All multi-byte fields big-endian. flags: b0 GPS_VALID b1 ENC b2 BATT_CRIT
 * b3..b6 INTERVAL_IDX.
 */
object LrbPayload {
    const val MANUFACTURER_ID = 0xFFFF
    const val MAGIC0: Int = 0x4C // 'L'
    const val MAGIC1: Int = 0x52 // 'R'
    const val VERSION = 1

    const val PHY_LE_1M = 0
    const val PHY_LE_2M = 1
    const val PHY_CODED_S2 = 2
    const val PHY_CODED_S8 = 3
    val PHY_NAMES = arrayOf("LE_1M", "LE_2M", "CODED_S2", "CODED_S8")

    const val MODE_BEACON = 0
    const val MODE_SOS = 1
    const val MODE_RANGE_TEST = 2
    const val MODE_ANNOUNCE = 3
    val MODE_NAMES = arrayOf("BEACON", "SOS", "RANGE_TEST", "ANNOUNCE")

    val INTERVAL_TABLE_MS = intArrayOf(
        100, 200, 300, 500, 1000, 2000, 3000, 5000, 10000, 15000, 30000, 60000
    )

    const val FLAG_GPS_VALID = 0x01
    const val FLAG_ENC = 0x02
    const val FLAG_BATT_CRITICAL = 0x04

    const val LEGACY_LEN = 27
    const val EXT_MIN_LEN = 36
    const val EXT_MAX_LEN = 76

    data class Frame(
        val kind: String, val version: Int, val phy: Int, val mode: Int, val flags: Int,
        val gpsValid: Boolean, val encrypted: Boolean, val batteryCritical: Boolean,
        val intervalIdx: Int, val intervalMs: Int, val deviceId: String, val seq: Int,
        val batteryPct: Int, val lat: Double?, val lon: Double?, val altM: Double?,
        val speedKmh: Int?, val headingDeg: Double?, val gpsAgeS: Int?,
        val tsUnixS: Long?, val message: String?, val crcOk: Boolean, val payloadLen: Int
    )

    fun crc8(data: ByteArray, end: Int): Int {
        var crc = 0
        for (i in 0 until end) {
            crc = crc xor (data[i].toInt() and 0xFF)
            repeat(8) {
                crc = if (crc and 0x80 != 0) ((crc shl 1) xor 0x07) and 0xFF else (crc shl 1) and 0xFF
            }
        }
        return crc
    }

    fun crc16(data: ByteArray, end: Int): Int {
        var crc = 0xFFFF
        for (i in 0 until end) {
            crc = crc xor ((data[i].toInt() and 0xFF) shl 8)
            repeat(8) {
                crc = if (crc and 0x8000 != 0) ((crc shl 1) xor 0x1021) and 0xFFFF else (crc shl 1) and 0xFFFF
            }
        }
        return crc
    }

    /** Defensive lookup: the wire holds a 4-bit index (0..15) but the table has 12
     *  entries — never throw inside parse() on a hostile/CRC-valid frame. */
    private fun intervalIdxOf(flags: Int): Int =
        ((flags shr 3) and 0xF).coerceIn(0, INTERVAL_TABLE_MS.size - 1)

    fun intervalIndexFor(intervalMs: Int): Int {
        var best = 0
        var bestD = Int.MAX_VALUE
        for ((i, v) in INTERVAL_TABLE_MS.withIndex()) {
            val d = Math.abs(v - intervalMs)
            if (d < bestD) { best = i; bestD = d }
        }
        return best
    }

    private fun common(
        deviceId: ByteArray, seq: Int, batteryPct: Int?, phy: Int, mode: Int,
        gpsValid: Boolean, encrypted: Boolean, lat: Double?, lon: Double?,
        altM: Double?, speedKmh: Int?, intervalMs: Int
    ): ByteArray {
        val dev = ByteArray(8)
        System.arraycopy(deviceId, 0, dev, 0, minOf(8, deviceId.size))
        val batt = batteryPct ?: 255
        var flags = 0
        if (gpsValid && lat != null && lon != null) flags = flags or FLAG_GPS_VALID
        if (encrypted) flags = flags or FLAG_ENC
        if (batt in 0..3) flags = flags or FLAG_BATT_CRITICAL
        flags = flags or ((intervalIndexFor(intervalMs) and 0x0F) shl 3)

        val buf = java.io.ByteArrayOutputStream(LEGACY_LEN)
        buf.write(MAGIC0); buf.write(MAGIC1)
        buf.write(((VERSION and 0xF) shl 4) or ((phy and 0x3) shl 2) or (mode and 0x3))
        buf.write(flags and 0xFF)
        buf.write(dev, 0, 8)
        putU16(buf, seq and 0xFFFF)
        buf.write(batt and 0xFF)
        if (gpsValid && lat != null && lon != null) {
            putI32(buf, Math.round(lat * 1e7).toInt())
            putI32(buf, Math.round(lon * 1e7).toInt())
        } else { putI32(buf, 0); putI32(buf, 0) }
        if (gpsValid && altM != null) {
            putI16(buf, Math.round(altM).toInt().coerceIn(-500, 8000))
        } else putI16(buf, 32767)
        buf.write((speedKmh ?: 255) and 0xFF)
        return buf.toByteArray()
    }

    private fun putU16(b: java.io.ByteArrayOutputStream, v: Int) { b.write((v shr 8) and 0xFF); b.write(v and 0xFF) }
    private fun putI16(b: java.io.ByteArrayOutputStream, v: Int) { putU16(b, v and 0xFFFF) }
    private fun putI32(b: java.io.ByteArrayOutputStream, v: Int) {
        b.write((v shr 24) and 0xFF); b.write((v shr 16) and 0xFF); b.write((v shr 8) and 0xFF); b.write(v and 0xFF)
    }

    /** Build the extended frame (36..76 bytes). Mirrors Python build_extended(). */
    fun buildExtended(
        deviceId: ByteArray, seq: Int, batteryPct: Int?, phy: Int, mode: Int,
        gpsValid: Boolean, encrypted: Boolean, lat: Double?, lon: Double?, altM: Double?,
        speedKmh: Int?, headingDeg: Double?, gpsAgeS: Int?, tsUnixS: Long?,
        message: String?, intervalMs: Int
    ): ByteArray {
        val buf = java.io.ByteArrayOutputStream(EXT_MAX_LEN)
        buf.write(common(deviceId, seq, batteryPct, phy, mode, gpsValid, encrypted, lat, lon, altM, speedKmh, intervalMs), 0, 26)
        val hdg = if (headingDeg == null) 0xFF else ((headingDeg / 2.0).toInt().coerceIn(0, 179))
        buf.write(hdg)
        putU16(buf, gpsAgeS ?: 65535)
        putI32(buf, (tsUnixS ?: 0L).toInt())
        val msgBytes = (message ?: "").toByteArray(Charsets.UTF_8).let { if (it.size > 40) it.copyOf(40) else it }
        buf.write(msgBytes.size)
        buf.write(msgBytes, 0, msgBytes.size)
        val arr = buf.toByteArray()
        val c = crc16(arr, arr.size)
        val out = arr + byteArrayOf(((c shr 8) and 0xFF).toByte(), (c and 0xFF).toByte())
        require(out.size in EXT_MIN_LEN..EXT_MAX_LEN)
        return out
    }

    /** Build the 27-byte legacy frame. Mirrors Python build_legacy(). */
    fun buildLegacy(
        deviceId: ByteArray, seq: Int, batteryPct: Int?, phy: Int, mode: Int,
        gpsValid: Boolean, encrypted: Boolean, lat: Double?, lon: Double?, altM: Double?,
        speedKmh: Int?, intervalMs: Int
    ): ByteArray {
        val buf = common(deviceId, seq, batteryPct, phy, mode, gpsValid, encrypted, lat, lon, altM, speedKmh, intervalMs)
        return buf + byteArrayOf(crc8(buf, buf.size).toByte())
    }

    /** Parse either frame type; null if magic or CRC fails. */
    fun parse(raw: ByteArray): Frame? {
        if (raw.size < 3) return null
        if ((raw[0].toInt() and 0xFF) != MAGIC0 || (raw[1].toInt() and 0xFF) != MAGIC1) return null
        val b2 = raw[2].toInt() and 0xFF
        val flags = raw[3].toInt() and 0xFF
        val gpsValid = flags and FLAG_GPS_VALID != 0
        if (raw.size == LEGACY_LEN) {
            if (crc8(raw, 26) != (raw[26].toInt() and 0xFF)) return null
            val latI = i32(raw, 15); val lonI = i32(raw, 19); val altI = i16(raw, 23)
            return Frame(
                "legacy", (b2 shr 4) and 0xF, (b2 shr 2) and 0x3, b2 and 0x3, flags,
                gpsValid, flags and FLAG_ENC != 0, flags and FLAG_BATT_CRITICAL != 0,
                intervalIdxOf(flags), INTERVAL_TABLE_MS[intervalIdxOf(flags)],
                hex(raw, 4, 12), u16(raw, 12), raw[14].toInt() and 0xFF,
                if (gpsValid) latI / 1e7 else null, if (gpsValid) lonI / 1e7 else null,
                if (gpsValid && altI != 32767) altI.toDouble() else null,
                (raw[25].toInt() and 0xFF).takeIf { it != 255 },
                null, null, null, null, true, raw.size
            )
        }
        if (raw.size >= EXT_MIN_LEN && raw.size <= EXT_MAX_LEN) {
            if (crc16(raw, raw.size - 2) != u16(raw, raw.size - 2)) return null
            val mlen = raw[33].toInt() and 0xFF
            if (raw.size != 34 + mlen + 2) return null
            val latI = i32(raw, 15); val lonI = i32(raw, 19); val altI = i16(raw, 23)
            val hdg = raw[26].toInt() and 0xFF
            val age = u16(raw, 27); val ts = u32(raw, 29)
            val msg = if (mlen > 0) String(raw, 34, mlen, Charsets.UTF_8) else null
            return Frame(
                "extended", (b2 shr 4) and 0xF, (b2 shr 2) and 0x3, b2 and 0x3, flags,
                gpsValid, flags and FLAG_ENC != 0, flags and FLAG_BATT_CRITICAL != 0,
                intervalIdxOf(flags), INTERVAL_TABLE_MS[intervalIdxOf(flags)],
                hex(raw, 4, 12), u16(raw, 12), raw[14].toInt() and 0xFF,
                if (gpsValid) latI / 1e7 else null, if (gpsValid) lonI / 1e7 else null,
                if (gpsValid && altI != 32767) altI.toDouble() else null,
                (raw[25].toInt() and 0xFF).takeIf { it != 255 },
                if (hdg != 255) hdg * 2.0 else null,
                age.takeIf { it != 65535 }, ts.takeIf { it != 0L }, msg, true, raw.size
            )
        }
        return null
    }

    private fun u16(b: ByteArray, o: Int) = ((b[o].toInt() and 0xFF) shl 8) or (b[o + 1].toInt() and 0xFF)
    private fun u32(b: ByteArray, o: Int): Long =
        ((b[o].toLong() and 0xFF) shl 24) or ((b[o + 1].toLong() and 0xFF) shl 16) or
        ((b[o + 2].toLong() and 0xFF) shl 8) or (b[o + 3].toLong() and 0xFF)
    private fun i16(b: ByteArray, o: Int) = u16(b, o).let { if (it >= 0x8000) it - 0x10000 else it }.toShort().toInt()
    private fun i32(b: ByteArray, o: Int) = u32(b, o).toInt()
    private fun hex(b: ByteArray, from: Int, to: Int): String {
        val sb = StringBuilder()
        for (i in from until to) sb.append(String.format("%02X", b[i]))
        return sb.toString()
    }

    // ---- Cross-platform test vectors (generated by lrb_payload.py --vectors) ----
    private val V0_EXT = "4C521D41010203040506070800014C07BB4F132E3FFD9B0398032D0002693B64600B534F532054455354203031917F"
    private val V1_LEG = "4C521D41010203040506070800014C07BB4F132E3FFD9B039803D0"
    private val V2_EXT = "4C521D0001020304050607080001FF00000000000000007FFF032D0002693B6460004D0A"

    /** Returns true iff all vectors round-trip byte-identically. Run at app start. */
    fun selfTest(): Boolean {
        val dev = byteArrayOf(0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07, 0x08)
        val v0 = hexOf(buildExtended(dev, 1, 76, PHY_CODED_S8, MODE_SOS, true, false,
            12.9715987, 77.5945627, 920.0, 3, 90.0, 2, 1765500000L, "SOS TEST 01", 10000))
        val v1 = hexOf(buildLegacy(dev, 1, 76, PHY_CODED_S8, MODE_SOS, true, false,
            12.9715987, 77.5945627, 920.0, 3, 10000))
        val v2 = hexOf(buildExtended(dev, 1, null, PHY_CODED_S8, MODE_SOS, false, false,
            null, null, null, 3, 90.0, 2, 1765500000L, "", 100))
        return v0 == V0_EXT && v1 == V1_LEG && v2 == V2_EXT &&
            parse(dev) == null && selfTestParse(v0)
    }

    private fun selfTestParse(v0Hex: String): Boolean {
        val f = parse(bytesFromHex(v0Hex)) ?: return false
        return f.seq == 1 && f.mode == MODE_SOS && f.phy == PHY_CODED_S8 &&
            Math.abs(f.lat!! - 12.9715987) < 1e-7 && Math.abs(f.lon!! - 77.5945627) < 1e-7 &&
            f.message == "SOS TEST 01"
    }

    private fun hexOf(b: ByteArray): String {
        val sb = StringBuilder()
        for (x in b) sb.append(String.format("%02X", x))
        return sb.toString()
    }

    private fun bytesFromHex(s: String): ByteArray {
        val out = ByteArray(s.length / 2)
        for (i in out.indices) out[i] = s.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        return out
    }
}
