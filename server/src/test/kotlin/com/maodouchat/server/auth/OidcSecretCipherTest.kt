package com.maodouchat.server.auth

import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

class OidcSecretCipherTest {
    private val secretA = "test-jwt-secret-key-material-alpha-0123456789abcdef"
    private val secretB = "test-jwt-secret-key-material-bravo-0123456789abcdef"

    @Test
    fun `encrypt and decrypt round trips plaintext`() {
        val cipher = OidcSecretCipher(secretA)
        val plaintext = """{"codeVerifier":"${oidcGenerateCodeVerifier()}","nonce":"${oidcGenerateNonce()}"}"""
        val encrypted = cipher.encrypt(plaintext)
        assertNotEquals(plaintext, encrypted)
        assertEquals(plaintext, cipher.decrypt(encrypted))
    }

    @Test
    fun `encrypt uses random iv producing distinct ciphertexts`() {
        val cipher = OidcSecretCipher(secretA)
        val plaintext = oidcGenerateCodeVerifier()
        val first = cipher.encrypt(plaintext)
        val second = cipher.encrypt(plaintext)
        assertNotEquals(first, second)
        val firstIv = Base64.getDecoder().decode(first).copyOfRange(0, 12)
        val secondIv = Base64.getDecoder().decode(second).copyOfRange(0, 12)
        assertFalse(firstIv.contentEquals(secondIv))
        assertEquals(plaintext, cipher.decrypt(first))
        assertEquals(plaintext, cipher.decrypt(second))
    }

    @Test
    fun `derived key uses 32 bytes distinct from raw secret`() {
        val shortSecret = "exactly-32-byte-secret-value-123"
        val key = OidcSecretCipher.deriveAes256Key(shortSecret).encoded
        assertEquals(32, key.size)
        assertFalse(key.contentEquals(shortSecret.toByteArray(Charsets.UTF_8)))
    }

    @Test
    fun `decrypt returns null on tampered payload`() {
        val cipher = OidcSecretCipher(secretA)
        val encrypted = cipher.encrypt("super-secret-pkce-verifier")
        val raw = Base64.getDecoder().decode(encrypted)

        val tamperedIv = raw.copyOf().also { it[0] = (it[0].toInt() xor 0x01).toByte() }
        assertNull(cipher.decrypt(Base64.getEncoder().encodeToString(tamperedIv)))

        val tamperedCiphertext = raw.copyOf().also { it[14] = (it[14].toInt() xor 0x01).toByte() }
        assertNull(cipher.decrypt(Base64.getEncoder().encodeToString(tamperedCiphertext)))

        val tamperedTag = raw.copyOf().also { it[it.lastIndex] = (it[it.lastIndex].toInt() xor 0x01).toByte() }
        assertNull(cipher.decrypt(Base64.getEncoder().encodeToString(tamperedTag)))
    }

    @Test
    fun `decrypt returns null with wrong key`() {
        val cipherA = OidcSecretCipher(secretA)
        val cipherB = OidcSecretCipher(secretB)
        val encrypted = cipherA.encrypt("secret-value")
        assertNull(cipherB.decrypt(encrypted))
    }

    @Test
    fun `decrypt returns null on blank malformed or truncated input`() {
        val cipher = OidcSecretCipher(secretA)
        assertNull(cipher.decrypt(""))
        assertNull(cipher.decrypt("   "))
        assertNull(cipher.decrypt("not-valid-base64!!!"))
        assertNull(cipher.decrypt(Base64.getEncoder().encodeToString(ByteArray(28))))
    }

    @Test
    fun `blank secret fails closed`() {
        val cipher = OidcSecretCipher("")
        assertFailsWith<IllegalStateException> { cipher.encrypt("value") }
        val validEncrypted = OidcSecretCipher(secretA).encrypt("value")
        assertNull(cipher.decrypt(validEncrypted))
    }
}
