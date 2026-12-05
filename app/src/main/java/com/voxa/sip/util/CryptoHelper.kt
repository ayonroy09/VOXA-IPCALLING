package com.voxa.sip.util

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import org.json.JSONObject
import java.security.KeyStore
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Hardware-backed AES-256-GCM encryption for local SIP/TURN credential storage
 * via AndroidKeyStore, plus PBKDF2WithHmacSHA256 + AES-256-GCM passphrase
 * encryption for portable account backup files (.voxabackup).
 */
object CryptoHelper {
    private const val TAG = "CryptoHelper"
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "voxa_sip_crypto_key"
    private const val AES_GCM_TRANSFORM = "AES/GCM/NoPadding"
    private const val GCM_TAG_LENGTH_BITS = 128
    private const val GCM_IV_LENGTH_BYTES = 12
    private const val KEYSTORE_PREFIX = "voxa_gcm_v1:"

    private const val BACKUP_FORMAT = "voxa_backup_v1"
    private const val PBKDF2_ALGO = "PBKDF2WithHmacSHA256"
    private const val PBKDF2_ITERATIONS = 120_000
    private const val SALT_BYTES = 16

    private val secureRandom = SecureRandom()
    private val keyLock = Any()

    private fun getOrCreateKeyStoreKey(): SecretKey = synchronized(keyLock) {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return@synchronized existing

        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(spec)
        return@synchronized generator.generateKey()
    }

    /**
     * Encrypts a secret for at-rest storage in DataStore using AndroidKeyStore AES-256-GCM.
     */
    fun encryptForStorage(plain: String): String {
        if (plain.isEmpty()) return ""
        if (plain.startsWith(KEYSTORE_PREFIX)) return plain
        return try {
            val cipher = Cipher.getInstance(AES_GCM_TRANSFORM)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKeyStoreKey())
            val iv = cipher.iv
            val cipherBytes = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
            val combined = ByteArray(iv.size + cipherBytes.size)
            System.arraycopy(iv, 0, combined, 0, iv.size)
            System.arraycopy(cipherBytes, 0, combined, iv.size, cipherBytes.size)
            KEYSTORE_PREFIX + Base64.getEncoder().encodeToString(combined)
        } catch (e: Throwable) {
            Log.e(TAG, "KeyStore encryption failed", e)
            plain
        }
    }

    /**
     * Decrypts a stored secret. Transparently handles legacy Base64 values from older versions
     * so existing accounts migrate cleanly on next save.
     */
    fun decryptFromStorage(stored: String): String {
        if (stored.isEmpty()) return ""
        if (stored.startsWith(KEYSTORE_PREFIX)) {
            return try {
                val payload = Base64.getDecoder().decode(stored.removePrefix(KEYSTORE_PREFIX))
                if (payload.size <= GCM_IV_LENGTH_BYTES) return ""
                val iv = payload.copyOfRange(0, GCM_IV_LENGTH_BYTES)
                val cipherBytes = payload.copyOfRange(GCM_IV_LENGTH_BYTES, payload.size)
                val cipher = Cipher.getInstance(AES_GCM_TRANSFORM)
                cipher.init(Cipher.DECRYPT_MODE, getOrCreateKeyStoreKey(), GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
                String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
            } catch (e: Throwable) {
                Log.e(TAG, "KeyStore decryption failed", e)
                ""
            }
        }
        // Legacy Base64 fallback for smooth migration
        return try {
            val decoded = Base64.getDecoder().decode(stored)
            val text = String(decoded, Charsets.UTF_8)
            if (text.all { it == '\t' || it == '\n' || it == '\r' || it.code in 32..126 }) text else stored
        } catch (_: Throwable) {
            stored
        }
    }

    /**
     * Encrypts a backup JSON string with a user-supplied passphrase using
     * PBKDF2WithHmacSHA256 (120k iterations) + AES-256-GCM.
     */
    fun encryptBackupPayload(plaintextJson: String, passphrase: String): String {
        require(passphrase.length >= 6) { "Passphrase must be at least 6 characters" }
        val salt = ByteArray(SALT_BYTES).also { secureRandom.nextBytes(it) }
        val iv = ByteArray(GCM_IV_LENGTH_BYTES).also { secureRandom.nextBytes(it) }
        val key = derivePassphraseKey(passphrase, salt, PBKDF2_ITERATIONS)

        val cipher = Cipher.getInstance(AES_GCM_TRANSFORM)
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
        val ciphertext = cipher.doFinal(plaintextJson.toByteArray(Charsets.UTF_8))

        val encoder = Base64.getEncoder()
        return JSONObject().apply {
            put("format", BACKUP_FORMAT)
            put("kdf", PBKDF2_ALGO)
            put("iterations", PBKDF2_ITERATIONS)
            put("salt", encoder.encodeToString(salt))
            put("iv", encoder.encodeToString(iv))
            put("ciphertext", encoder.encodeToString(ciphertext))
        }.toString(2)
    }

    /**
     * Decrypts a passphrase-protected `.voxabackup` JSON envelope.
     * Throws an exception if the passphrase is wrong or the payload is tampered with.
     */
    fun decryptBackupPayload(envelopeJson: String, passphrase: String): String {
        val obj = JSONObject(envelopeJson)
        val format = obj.optString("format", "")
        require(format == BACKUP_FORMAT) { "Unsupported backup format: $format" }
        val kdf = obj.optString("kdf", PBKDF2_ALGO)
        require(kdf == PBKDF2_ALGO) { "Unsupported KDF algorithm: $kdf" }
        val iterations = obj.optInt("iterations", PBKDF2_ITERATIONS)
        require(iterations in 10_000..1_000_000) { "Invalid KDF iteration count" }

        val decoder = Base64.getDecoder()
        val salt = decoder.decode(obj.getString("salt"))
        require(salt.size == SALT_BYTES) { "Invalid salt length" }
        val iv = decoder.decode(obj.getString("iv"))
        require(iv.size == GCM_IV_LENGTH_BYTES) { "Invalid IV length" }
        val ciphertext = decoder.decode(obj.getString("ciphertext"))
        require(ciphertext.size >= GCM_TAG_LENGTH_BITS / 8) { "Truncated ciphertext" }

        val key = derivePassphraseKey(passphrase, salt, iterations)
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORM)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
        val plainBytes = cipher.doFinal(ciphertext)
        return String(plainBytes, Charsets.UTF_8)
    }

    private fun derivePassphraseKey(passphrase: String, salt: ByteArray, iterations: Int): SecretKey {
        val factory = SecretKeyFactory.getInstance(PBKDF2_ALGO)
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, iterations, 256)
        return try {
            val keyBytes = factory.generateSecret(spec).encoded
            SecretKeySpec(keyBytes, "AES")
        } finally {
            spec.clearPassword()
        }
    }
}
