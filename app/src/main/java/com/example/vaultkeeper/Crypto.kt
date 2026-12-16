package com.example.vaultkeeper

import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * AES-256-GCM encryption with a key derived from the master key (PBKDF2-HMAC-SHA256).
 * Uses only the standard Java crypto classes that ship with Android.
 */
object Crypto {
    /** Work factor for new vaults. Each vault file stores its own count. */
    const val ITERATIONS = 600_000

    private const val KEY_BITS = 256
    private const val TAG_BITS = 128
    private const val NONCE_BYTES = 12

    // Bound into every ciphertext as additional authenticated data. Do NOT change this text,
    // even though the app is now called Pilatus: it would make every existing vault and backup
    // unreadable. (tools/pilatus_backup_to_csv.py uses the same value.)
    private val AAD = "vaultkeeper:v1".toByteArray(Charsets.UTF_8)
    private val random = SecureRandom()

    class Sealed(val nonce: ByteArray, val data: ByteArray)

    fun randomBytes(count: Int): ByteArray = ByteArray(count).also { random.nextBytes(it) }

    /** Master key -> 256-bit AES key. Slow on purpose; call off the main thread. */
    fun deriveKey(master: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(master, salt, iterations, KEY_BITS)
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    /** Encrypts with a fresh random nonce every time. */
    fun seal(key: ByteArray, plain: ByteArray): Sealed {
        val nonce = randomBytes(NONCE_BYTES)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
        cipher.updateAAD(AAD)
        return Sealed(nonce, cipher.doFinal(plain))
    }

    /** Throws a GeneralSecurityException if the key is wrong or the data was altered. */
    fun open(key: ByteArray, nonce: ByteArray, data: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
        cipher.updateAAD(AAD)
        return cipher.doFinal(data)
    }

    /** Constant-time comparison. */
    fun sameKey(a: ByteArray, b: ByteArray): Boolean = MessageDigest.isEqual(a, b)
}
