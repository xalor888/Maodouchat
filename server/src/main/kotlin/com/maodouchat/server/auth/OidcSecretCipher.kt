package com.maodouchat.server.auth

import com.maodouchat.server.config.ServerConfig
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Encrypts short-lived OIDC secrets (PKCE `code_verifier` / `nonce`) before DB persistence.
 *
 * Uses AES-256-GCM with a random 12-byte IV and a 128-bit authentication tag.
 * The AES key is derived from the master secret (default: [ServerConfig.jwtSecret]) via
 * RFC 5869 HKDF-SHA256 with explicit domain separation ([KEY_DERIVATION_INFO]) so the raw
 * JWT signing secret is never used directly as an AES key.
 *
 * Wire format: standard Base64 of `iv (12 bytes) || ciphertext || gcmTag (16 bytes)`.
 */
class OidcSecretCipher(
    private val secretProvider: () -> String = { ServerConfig.jwtSecret },
) {
    /** Creates a cipher backed by a fixed master secret (primarily for tests). */
    constructor(secret: String) : this({ secret })

    /**
     * Encrypts [plaintext] (UTF-8) using a fresh random 12-byte IV.
     *
     * @throws IllegalStateException if the backing master secret is blank.
     */
    fun encrypt(plaintext: String): String {
        val secret = secretProvider()
        check(secret.isNotBlank()) { "JWT_SECRET must not be blank for OIDC secret encryption." }
        val keySpec = deriveAes256Key(secret)
        val iv = ByteArray(GCM_IV_BYTES)
        secureRandom.nextBytes(iv)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, keySpec, GCMParameterSpec(GCM_TAG_BITS, iv))
        val ciphertextAndTag = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val payload = ByteArray(iv.size + ciphertextAndTag.size)
        System.arraycopy(iv, 0, payload, 0, iv.size)
        System.arraycopy(ciphertextAndTag, 0, payload, iv.size, ciphertextAndTag.size)
        return Base64.getEncoder().encodeToString(payload)
    }

    /**
     * Decrypts a Base64-encoded `iv || ciphertext || tag` payload produced by [encrypt].
     *
     * Returns `null` on blank secret, malformed Base64, truncated input, wrong key, or any
     * GCM authentication failure.
     */
    fun decrypt(encoded: String): String? {
        if (encoded.isBlank()) return null
        val secret = secretProvider()
        if (secret.isBlank()) return null
        val payload = try {
            Base64.getDecoder().decode(encoded)
        } catch (_: IllegalArgumentException) {
            return null
        }
        if (payload.size <= GCM_IV_BYTES + GCM_TAG_BYTES) {
            return null
        }
        return try {
            val iv = payload.copyOfRange(0, GCM_IV_BYTES)
            val ciphertextAndTag = payload.copyOfRange(GCM_IV_BYTES, payload.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, deriveAes256Key(secret), GCMParameterSpec(GCM_TAG_BITS, iv))
            val plaintext = cipher.doFinal(ciphertextAndTag)
            String(plaintext, Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        const val KEY_DERIVATION_INFO = "maodouchat-oidc-verifier-v1"
        private const val KEY_DERIVATION_SALT = "maodouchat-oidc-hkdf-salt-v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val HMAC_ALGORITHM = "HmacSHA256"
        private const val AES_KEY_BYTES = 32
        private const val GCM_IV_BYTES = 12
        private const val GCM_TAG_BYTES = 16
        private const val GCM_TAG_BITS = GCM_TAG_BYTES * 8

        private val secureRandom = SecureRandom()

        /** RFC 5869 HKDF-SHA256 (single 32-byte block expand) returning an AES-256 key. */
        internal fun deriveAes256Key(masterSecret: String): SecretKeySpec {
            val prk = hmacSha256(
                key = KEY_DERIVATION_SALT.toByteArray(Charsets.UTF_8),
                data = masterSecret.toByteArray(Charsets.UTF_8),
            )
            val info = KEY_DERIVATION_INFO.toByteArray(Charsets.UTF_8)
            val expandInput = ByteArray(info.size + 1)
            System.arraycopy(info, 0, expandInput, 0, info.size)
            expandInput[info.size] = 0x01
            val okm = hmacSha256(key = prk, data = expandInput)
            return SecretKeySpec(okm, 0, AES_KEY_BYTES, "AES")
        }

        private fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
            val mac = Mac.getInstance(HMAC_ALGORITHM)
            mac.init(SecretKeySpec(key, HMAC_ALGORITHM))
            return mac.doFinal(data)
        }
    }
}
