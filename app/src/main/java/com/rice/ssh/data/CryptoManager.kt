package com.rice.ssh.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Cryptographic primitives used for local storage, sync payloads, and app-lock hashing.
 *
 * Two independent encryption schemes are provided:
 *
 * 1. Local secrets use AES-256-GCM with a hardware-backed Android Keystore master key. Ciphertext
 *    is stored as `base64(iv || ciphertext || tag)` and the key never leaves the Keystore.
 * 2. Portable sync data uses AES-256-GCM with a key derived from the user sync passphrase through
 *    PBKDF2-HMAC-SHA256. Ciphertext is stored as `base64(salt || iv || ciphertext || tag)` so the
 *    server can never read plaintext.
 *
 * PIN and pattern credentials are hashed with PBKDF2 and a per-credential random salt; verification
 * uses constant-time comparison. Methods are safe to call from background threads.
 */
class CryptoManager {

    private val random = SecureRandom()



    /**
     * Returns the Keystore AES master key, creating it on first use.
     *
     * @return Hardware-backed 256-bit AES key for GCM encryption and decryption.
     * @throws java.security.GeneralSecurityException If Keystore access or key generation fails.
     */
    private fun masterKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(MASTER_KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                MASTER_KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }


    /**
     * Encrypts a locally stored secret with the Android Keystore master key.
     *
     * @param plain Plaintext secret, or null/empty when no secret is stored.
     * @return Base64 ciphertext containing the IV and authentication tag, or null for empty input.
     */
    fun encryptSecret(plain: String?): String? {
        if (plain.isNullOrEmpty()) return null
        val cipher = Cipher.getInstance(AES_GCM)
        cipher.init(Cipher.ENCRYPT_MODE, masterKey())
        val iv = cipher.iv
        val encrypted = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(byteArrayOf(*iv, *encrypted), Base64.NO_WRAP)
    }


    /**
     * Decrypts a locally stored secret produced by [encryptSecret].
     *
     * @param stored Base64 ciphertext, or null/empty when absent.
     * @return Original plaintext, or null when input is absent, truncated, or cannot be decrypted.
     */
    fun decryptSecret(stored: String?): String? {
        if (stored.isNullOrEmpty()) return null
        return try {
            val raw = Base64.decode(stored, Base64.NO_WRAP)
            if (raw.size <= IV_SIZE) return null
            val cipher = Cipher.getInstance(AES_GCM)
            cipher.init(Cipher.DECRYPT_MODE, masterKey(), GCMParameterSpec(TAG_BITS, raw, 0, IV_SIZE))
            String(cipher.doFinal(raw, IV_SIZE, raw.size - IV_SIZE), Charsets.UTF_8)
        } catch (t: Throwable) {
            null
        }
    }



    /**
     * Derives a 256-bit AES key from [passphrase] using PBKDF2-HMAC-SHA256.
     *
     * @param passphrase User-supplied passphrase or lock credential.
     * @param salt Random salt bytes.
     * @param iterations Number of PBKDF2 iterations.
     * @return Raw 32-byte key material.
     */
    private fun deriveKey(passphrase: String, salt: ByteArray, iterations: Int = PBKDF2_ITERATIONS): ByteArray {
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, iterations, 256)
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
    }


    /**
     * Encrypts portable data with a passphrase-derived AES-256-GCM key.
     *
     * A fresh 16-byte salt and 12-byte IV are generated for every call.
     *
     * @param plain UTF-8 plaintext to encrypt.
     * @param passphrase User-supplied sync passphrase.
     * @return Base64 string containing `salt || iv || ciphertext || tag`.
     * @throws java.security.GeneralSecurityException If encryption fails.
     */
    fun encryptWithPassphrase(plain: String, passphrase: String): String {
        val salt = ByteArray(SALT_SIZE).also(random::nextBytes)
        val iv = ByteArray(IV_SIZE).also(random::nextBytes)
        val cipher = Cipher.getInstance(AES_GCM)
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(deriveKey(passphrase, salt), "AES"), GCMParameterSpec(TAG_BITS, iv))
        val encrypted = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(byteArrayOf(*salt, *iv, *encrypted), Base64.NO_WRAP)
    }


    /**
     * Decrypts portable data produced by [encryptWithPassphrase].
     *
     * @param encoded Base64 string containing `salt || iv || ciphertext || tag`.
     * @param passphrase User-supplied sync passphrase.
     * @return Decrypted UTF-8 plaintext.
     * @throws IllegalArgumentException If the payload is structurally invalid.
     * @throws javax.crypto.AEADBadTagException If the passphrase is wrong or data is corrupted.
     */
    fun decryptWithPassphrase(encoded: String, passphrase: String): String {
        val raw = Base64.decode(encoded, Base64.NO_WRAP)
        require(raw.size > SALT_SIZE + IV_SIZE) { "Invalid ciphertext" }
        val salt = raw.copyOfRange(0, SALT_SIZE)
        val iv = raw.copyOfRange(SALT_SIZE, SALT_SIZE + IV_SIZE)
        val data = raw.copyOfRange(SALT_SIZE + IV_SIZE, raw.size)
        val cipher = Cipher.getInstance(AES_GCM)
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(deriveKey(passphrase, salt), "AES"), GCMParameterSpec(TAG_BITS, iv))
        return String(cipher.doFinal(data), Charsets.UTF_8)
    }



    /** Generates a random Base64 salt for a new PIN or pattern credential. */
    fun newSalt(): String = Base64.encodeToString(ByteArray(SALT_SIZE).also(random::nextBytes), Base64.NO_WRAP)

    /**
     * Hashes a PIN or pattern with PBKDF2 and the supplied Base64 salt.
     *
     * @param pin PIN digits or canonical encoded pattern.
     * @param saltBase64 Base64-encoded salt generated by [newSalt].
     * @return Base64-encoded 32-byte derived hash.
     */
    fun hashPin(pin: String, saltBase64: String): String {
        val salt = Base64.decode(saltBase64, Base64.NO_WRAP)
        val key = deriveKey(pin, salt, 40_000)
        return Base64.encodeToString(key, Base64.NO_WRAP)
    }

    /**
     * Verifies a PIN or pattern using constant-time comparison.
     *
     * @param pin Candidate PIN or pattern text.
     * @param saltBase64 Salt used when the credential was created.
     * @param expectedHash Stored Base64 hash.
     * @return True when the derived hash matches the stored value.
     */
    fun verifyPin(pin: String, saltBase64: String, expectedHash: String): Boolean {
        return MessageDigest.isEqual(
            hashPin(pin, saltBase64).toByteArray(),
            expectedHash.toByteArray(),
        )
    }

    companion object {
        /** Android Keystore provider name. */
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        /** Alias of the local AES master key. */
        private const val MASTER_KEY_ALIAS = "ricessh_master_key_v1"
        /** AES-GCM transformation string. */
        private const val AES_GCM = "AES/GCM/NoPadding"
        /** GCM IV length in bytes. */
        private const val IV_SIZE = 12
        /** PBKDF2 salt length in bytes. */
        private const val SALT_SIZE = 16
        /** GCM authentication-tag size in bits. */
        private const val TAG_BITS = 128
        /** PBKDF2 work factor for sync payload encryption. */
        private const val PBKDF2_ITERATIONS = 150_000
    }
}
