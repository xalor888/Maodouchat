package com.maodouchat.ui.navigation

import kotlin.test.Test
import kotlin.test.assertEquals

class IncomingCallExitGuardTest {

    @Test
    fun `exit runs only once`() {
        val guard = IncomingCallExitGuard()
        var exits = 0

        guard.exit { exits++ }
        guard.exit { exits++ }

        assertEquals(1, exits, "BackHandler/断线/挂断竞争时不得重复 pop 来电页")
    }
}
