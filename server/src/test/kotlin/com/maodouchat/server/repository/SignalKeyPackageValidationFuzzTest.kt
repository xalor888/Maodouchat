package com.maodouchat.server.repository

import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SignalKeyPackageValidationFuzzTest {
    // Fixed vector generated once with libsignal (Curve.generateKeyPair +
    // Curve.calculateSignature): identity key, signed prekey, signature.
    private val identity = "BeeNR7bVtnhipWb73iyEy2Wb4qdufyMRJ290LFdZHp4X"
    private val signedPreKey = "BSXqbgG6kPlbqjpByeZ+qUFQjU+egy/fKhvy5tEELsoH"
    private val signature = "w4zejf38ghcyQV9TRVMD04gDn73nJWyQoX5i5+b0S4sp5NyENzmh/0STLmX+1c4g0w0FwELrPJfO3LNt/5P/gw=="

    @Test
    fun `valid signature verifies`() {
        assertTrue(verifyKeyPackageSignature(identity, signedPreKey, signature))
    }

    @Test
    fun `tampered signature message or key fails`() {
        fun flipFirst(s: String): String {
            val bytes = Base64.getDecoder().decode(s)
            bytes[0] = (bytes[0].toInt() xor 1).toByte()
            return Base64.getEncoder().encodeToString(bytes)
        }
        assertFalse(verifyKeyPackageSignature(identity, signedPreKey, flipFirst(signature)))
        assertFalse(verifyKeyPackageSignature(identity, flipFirst(signedPreKey), signature))
        assertFalse(verifyKeyPackageSignature(flipFirst(identity), signedPreKey, signature))
        assertFalse(verifyKeyPackageSignature("!!!", signedPreKey, signature))
        assertFalse(verifyKeyPackageSignature("", "", ""))
        // A 63-byte signature is too short for verification.
        val short = Base64.getEncoder().encodeToString(Base64.getDecoder().decode(signature).copyOf(63))
        assertFalse(verifyKeyPackageSignature(identity, signedPreKey, short))
    }

    @Test
    fun `prekey upload validity is range plus point shape`() {
        assertTrue(isValidPreKeyUpload(PreKeyUpload(1, signedPreKey)))
        assertTrue(isValidPreKeyUpload(PreKeyUpload(16_777_215, signedPreKey)))
        assertFalse(isValidPreKeyUpload(PreKeyUpload(0, signedPreKey)))
        assertFalse(isValidPreKeyUpload(PreKeyUpload(16_777_216, signedPreKey)))
        assertFalse(isValidPreKeyUpload(PreKeyUpload(-1, signedPreKey)))
        assertFalse(isValidPreKeyUpload(PreKeyUpload(1, "aGVsbG8=")))
        assertFalse(isValidPreKeyUpload(PreKeyUpload(1, "!!!")))
        assertFalse(isValidPreKeyUpload(PreKeyUpload(1, "")))
        // 33 random bytes with the 0x05 type byte pass: Montgomery keys need no curve check.
        val random33 = ByteArray(33).also { java.security.SecureRandom().nextBytes(it); it[0] = 0x05 }
        assertTrue(isValidPreKeyUpload(PreKeyUpload(1, Base64.getEncoder().encodeToString(random33))))
        val wrongType = ByteArray(33).also { java.security.SecureRandom().nextBytes(it); it[0] = 0x00 }
        assertFalse(isValidPreKeyUpload(PreKeyUpload(1, Base64.getEncoder().encodeToString(wrongType))))
    }

    @Test
    fun `conflicting prekey ids detected only on same id different key`() {
        assertTrue(hasConflictingPreKeyIds(listOf(PreKeyUpload(1, signedPreKey), PreKeyUpload(1, identity))))
        assertFalse(hasConflictingPreKeyIds(listOf(PreKeyUpload(1, signedPreKey), PreKeyUpload(1, signedPreKey))))
        assertFalse(hasConflictingPreKeyIds(listOf(PreKeyUpload(1, signedPreKey), PreKeyUpload(2, identity))))
        assertFalse(hasConflictingPreKeyIds(emptyList()))
    }
}
