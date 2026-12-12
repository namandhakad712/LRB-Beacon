package dev.lrb.beacon.core

import android.content.Context

/** Persistent random 8-byte device identity + optional AES key, kept in prefs. */
object DeviceIdentity {
    private const val PREFS = "lrb_identity"
    private const val KEY_ID = "device_id_hex"
    private const val KEY_AES = "aes_key_hex"

    @Volatile private var cached: ByteArray? = null

    fun deviceId(context: Context): ByteArray {
        cached?.let { return it }
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val saved = p.getString(KEY_ID, null)
        val bytes = if (saved != null && saved.length == 16) hexToBytes(saved)
        else ByteArray(8).also {
            java.security.SecureRandom().nextBytes(it)
            p.edit().putString(KEY_ID, bytesToHex(it)).apply()
        }
        cached = bytes
        return bytes
    }

    fun deviceIdHex(context: Context): String = bytesToHex(deviceId(context))

    fun aesKey(context: Context): ByteArray {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val saved = p.getString(KEY_AES, null)
        return if (saved != null && saved.length == 32) hexToBytes(saved)
        else ByteArray(16).also {
            java.security.SecureRandom().nextBytes(it)
            p.edit().putString(KEY_AES, bytesToHex(it)).apply()
        }
    }

    fun bytesToHex(b: ByteArray): String {
        val sb = StringBuilder(b.size * 2)
        for (x in b) sb.append(String.format("%02X", x))
        return sb.toString()
    }

    fun hexToBytes(s: String): ByteArray {
        val out = ByteArray(s.length / 2)
        for (i in out.indices) out[i] = s.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        return out
    }
}
