package com.maodouchat.security

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.network.TokenManager
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AppLockManagerProcessRestoreTest {
    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    @Before
    fun resetProcessMarker() {
        AppLockManager.clearAuthenticatedSession()
    }

    @After
    fun clearMock() {
        AppLockManager.clearAuthenticatedSession()
        unmockkObject(TokenManager.Companion)
    }

    @Test
    fun missingProcessAuthMarkerRequiresAuthentication() {
        val userId = "applock-process-${System.nanoTime()}"
        val tokenManager = mockk<TokenManager>()
        mockkObject(TokenManager.Companion)
        every { TokenManager.getInstance(any()) } returns tokenManager
        every { tokenManager.getUserId() } returns userId
        every { tokenManager.isLoggedIn() } returns true

        assertTrue(AppLockManager.setEnabled(context, true))
        assertFalse(AppLockManager.shouldLock(context))

        // A new process has no in-memory authentication marker even though the
        // account-scoped lock preference survived.
        AppLockManager.clearAuthenticatedSession()
        assertTrue(AppLockManager.shouldLock(context))
    }
}
