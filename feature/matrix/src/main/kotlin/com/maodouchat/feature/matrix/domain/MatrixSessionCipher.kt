package com.maodouchat.feature.matrix.domain

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

interface MatrixSessionCipher {
    fun encrypt(plaintext: String): String
    fun decrypt(ciphertext: String): String?
}

/**
 * AES-GCM key held by Android Keystore. The ciphertext blob is `iv || cipher`
 * encoded as Base64; the key material never leaves the Keystore.
 */
class AndroidKeystoreSessionCipher(
    private val alias: String = DEFAULT_ALIAS,
) : MatrixSessionCipher {

    override fun encrypt(plaintext: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val encrypted = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val blob = cipher.iv + encrypted
        return Base64.getEncoder().encodeToString(blob)
    }

    override fun decrypt(ciphertext: String): String? = runCatching {
        val blob = Base64.getDecoder().decode(ciphertext)
        require(blob.size > IV_SIZE)
        val iv = blob.copyOfRange(0, IV_SIZE)
        val encrypted = blob.copyOfRange(IV_SIZE, blob.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(TAG_BITS, iv))
        String(cipher.doFinal(encrypted), Charsets.UTF_8)
    }.onFailure {
        // A rotated/invalidated Keystore key must not crash startup. Drop the
        // stale key so the next save can create a fresh one.
        runCatching { keyStore().deleteEntry(alias) }
    }.getOrNull()

    fun deleteKey() {
        runCatching { keyStore().deleteEntry(alias) }
    }

    private fun getOrCreateKey(): SecretKey {
        val store = keyStore()
        (store.getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                alias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setUserAuthenticationRequired(false)
                .build(),
        )
        return generator.generateKey()
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_SIZE = 12
        const val TAG_BITS = 128
        const val DEFAULT_ALIAS = "maodouchat_matrix_session_v1"
    }
}
