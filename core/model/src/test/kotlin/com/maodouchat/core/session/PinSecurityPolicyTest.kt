package com.maodouchat.core.session

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class PinSecurityPolicyTest {

    @Test
    fun verifyPinRejectsInvalidIterationsAndSaltAsCorrupted() {
        assertEquals(VerificationOutcome.Corrupted, PinSecurityPolicy.verifyPin("1234", "pbkdf2\$0\$0011\$abcd"))
        assertEquals(VerificationOutcome.Corrupted, PinSecurityPolicy.verifyPin("1234", "pbkdf2\$-5\$0011\$abcd"))
        assertEquals(VerificationOutcome.Corrupted, PinSecurityPolicy.verifyPin("1234", "pbkdf2\$1000\$abc\$abcd"))
        assertEquals(VerificationOutcome.Corrupted, PinSecurityPolicy.verifyPin("1234", "pbkdf2\$1000\$zz11\$abcd"))
        assertEquals(VerificationOutcome.Corrupted, PinSecurityPolicy.verifyPin("1234", "pbkdf2\$1000\$\$abcd"))
        assertEquals(VerificationOutcome.Corrupted, PinSecurityPolicy.verifyPin("1234", "pbkdf2\$1000\$0011\$"))
    }

    @Test
    fun hashPbkdf2RejectsNonPositiveIterationsAndInvalidSalt() {
        assertFailsWith<IllegalArgumentException> {
            PinSecurityPolicy.hashPbkdf2("1234", "00112233", iterations = 0)
        }
        assertFailsWith<IllegalArgumentException> {
            PinSecurityPolicy.hashPbkdf2("1234", "00112233", iterations = -1)
        }
        assertFailsWith<IllegalArgumentException> {
            PinSecurityPolicy.hashPbkdf2("1234", "abc", iterations = 10)
        }
        assertFailsWith<IllegalArgumentException> {
            PinSecurityPolicy.hashPbkdf2("1234", "zzzz", iterations = 10)
        }
        assertFailsWith<IllegalArgumentException> {
            PinSecurityPolicy.hashPbkdf2("1234", "", iterations = 10)
        }
    }

    @Test
    fun encodeVerifyAndLegacyUpgradeWorkEndToEnd() {
        val salt = "00112233445566778899aabbccddeeff"
        val stored = PinSecurityPolicy.encodeStoredHash("2468", salt, iterations = 100)

        val ok = PinSecurityPolicy.verifyPin("2468", stored.formattedString, minDesiredIterations = 100)
        val okSuccess = assertIs<VerificationOutcome.Success>(ok)
        assertFalse(okSuccess.needsUpgrade)

        val mismatch = PinSecurityPolicy.verifyPin("1357", stored.formattedString, minDesiredIterations = 100)
        assertEquals(VerificationOutcome.Mismatch, mismatch)

        val legacyHash = PinSecurityPolicy.hashSha256Legacy("2468", "legacy-salt")
        val upgraded = assertIs<VerificationOutcome.Success>(
            PinSecurityPolicy.verifyPin("2468", legacyHash, "legacy-salt", minDesiredIterations = 100),
        )
        assertTrue(upgraded.needsUpgrade)
        assertTrue(upgraded.upgradedHash?.formattedString?.startsWith(PinSecurityPolicy.PBKDF2_PREFIX) == true)
    }

    @Test
    fun constantTimeEqualsChecksLengthAndCharacters() {
        assertTrue(PinSecurityPolicy.constantTimeEquals("abcdef", "abcdef"))
        assertFalse(PinSecurityPolicy.constantTimeEquals("abcdef", "abcdeg"))
        assertFalse(PinSecurityPolicy.constantTimeEquals("abcdef", "abcde"))
    }
}
