package dev.lrb.beacon.core

import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Optional AES-256-GCM payload protection (default OFF in the research build).
 * Nonce (12 B) = device_id[0..3] || seq(2 B BE) || unix_s(4 B BE) || 0x00 0x00.
 * Key distribution (QR/NFC/manual) is out of scope for the prototype and is
 * documented as future work in the research paper.
 */
object CryptoEngine {
    private const val TAG_BITS = 128

    fun encrypt(key: ByteArray, plain: ByteArray, deviceId: ByteArray, seq: Int, unixS: Long): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce(deviceId, seq, unixS)))
        return c.doFinal(plain) // ciphertext || 16-byte tag
    }

    fun decrypt(key: ByteArray, sealed: ByteArray, deviceId: ByteArray, seq: Int, unixS: Long): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce(deviceId, seq, unixS)))
        return c.doFinal(sealed)
    }

    private fun nonce(deviceId: ByteArray, seq: Int, unixS: Long): ByteArray {
        val n = ByteArray(12)
        System.arraycopy(deviceId, 0, n, 0, 4)
        n[4] = ((seq shr 8) and 0xFF).toByte(); n[5] = (seq and 0xFF).toByte()
        n[6] = ((unixS shr 24) and 0xFF).toByte(); n[7] = ((unixS shr 16) and 0xFF).toByte()
        n[8] = ((unixS shr 8) and 0xFF).toByte(); n[9] = (unixS and 0xFF).toByte()
        n[10] = 0; n[11] = 0
        return n
    }
}
