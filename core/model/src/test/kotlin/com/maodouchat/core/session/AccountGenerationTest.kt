package com.maodouchat.core.session

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AccountGenerationTest {

    @Test
    fun `initial generation starts at zero and compares strictly`() {
        assertEquals(0L, AccountGeneration.INITIAL.value)
        val gen1 = AccountGeneration(1L)
        val gen2 = AccountGeneration(2L)
        assertTrue(gen1.isNewerThan(AccountGeneration.INITIAL))
        assertTrue(gen2.isNewerThan(gen1))
        assertFalse(gen1.isNewerThan(gen1))
        assertFalse(AccountGeneration.INITIAL.isNewerThan(gen1))
    }
}
