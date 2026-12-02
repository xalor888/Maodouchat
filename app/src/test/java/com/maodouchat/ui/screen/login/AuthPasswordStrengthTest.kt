package com.maodouchat.ui.screen.login

import com.maodouchat.core.model.Level
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AuthPasswordStrengthTest {

    @Test
    fun `seven character mixed password cannot exceed fair`() {
        val result = authPasswordStrength("Abcdef1")
        assertEquals(Level.FAIR, result.level)
        assertEquals(2, result.score)
    }

    @Test
    fun `seven character complex password cannot be strong`() {
        val result = authPasswordStrength("Abcde1!")
        assertTrue(result.level == Level.WEAK || result.level == Level.FAIR, "level=${result.level}")
        assertTrue(result.score <= 2, "score=${result.score}")
    }

    @Test
    fun `eight character full featured password stays very strong`() {
        val result = authPasswordStrength("Abcdef12")
        assertEquals(Level.VERY_STRONG, result.level)
    }
}
