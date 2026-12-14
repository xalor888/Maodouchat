package com.maodouchat

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AppBootstrapGateTest {

    private val packageName = "com.maodouchat"

    @Test
    fun `pushdaemon subprocess must not run app bootstrap`() {
        assertFalse(shouldRunAppBootstrap("com.maodouchat:pushdaemon", packageName))
    }

    @Test
    fun `main process must run app bootstrap`() {
        assertTrue(shouldRunAppBootstrap(packageName, packageName))
    }

    @Test
    fun `unknown process name keeps legacy main-process behavior`() {
        assertTrue(shouldRunAppBootstrap(null, packageName))
        assertTrue(shouldRunAppBootstrap("", packageName))
    }
}
