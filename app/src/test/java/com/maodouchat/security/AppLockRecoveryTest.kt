package com.maodouchat.security

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Failure-path pin: "forgot PIN" must never weaken the lock before the local
 * encrypted store is actually gone. If the purge refuses (owner changed /
 * session termination failed), the app lock stays enabled.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AppLockRecoveryTest {

    private val context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun failedPurgeKeepsAppLockEnabled() = runTest {
        var disableCalls = 0
        val result = AppLockRecovery.signOutAndEraseLocalData(
            context = context,
            purge = { destroyDatabase, _ ->
                assertTrue(destroyDatabase)
                false
            },
            disableAppLock = {
                disableCalls++
                true
            },
        )

        assertFalse(result)
        assertEquals("app lock must stay enabled when purge fails", 0, disableCalls)
    }

    @Test
    fun successfulPurgeDisablesAppLock() = runTest {
        var disableCalls = 0
        var destroyedDatabase = false
        val result = AppLockRecovery.signOutAndEraseLocalData(
            context = context,
            purge = { destroyDatabase, _ ->
                destroyedDatabase = destroyDatabase
                true
            },
            disableAppLock = {
                disableCalls++
                true
            },
        )

        assertTrue(result)
        assertTrue(destroyedDatabase)
        assertEquals(1, disableCalls)
    }
}
