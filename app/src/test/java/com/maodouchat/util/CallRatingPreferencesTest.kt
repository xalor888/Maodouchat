package com.maodouchat.util

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.call.CallRatingRecord
import com.maodouchat.network.TokenManager
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class CallRatingPreferencesTest {

    private lateinit var context: Context
    private lateinit var tokenManager: TokenManager
    private var activeUserId: String? = "u1"

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("call_rating_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        tokenManager = mockk(relaxed = true)
        every { tokenManager.getUserId() } answers { activeUserId }
        mockkObject(TokenManager.Companion)
        every { TokenManager.getInstance(any()) } returns tokenManager
    }

    @After
    fun tearDown() {
        unmockkObject(TokenManager.Companion)
    }

    @Test
    fun `saves loads removes and clears ratings scoped to account`() {
        activeUserId = "u1"
        val first = CallRatingRecord("call-1", "peer-1", "Alice", false, 4, listOf("echo"), 42, 100L)
        val second = CallRatingRecord("call-2", "peer-2", "Bob", true, 5, emptyList(), 90, 200L)
        assertTrue(CallRatingPreferences.save(context, first))
        assertTrue(CallRatingPreferences.save(context, second))
        assertEquals(mapOf("call-2" to 5, "call-1" to 4), CallRatingPreferences.loadStarsByKey(context))

        activeUserId = "u2"
        assertTrue(CallRatingPreferences.load(context).isEmpty())
        val other = CallRatingRecord("call-9", "peer-9", "Carol", false, 2, listOf("network"), 15, 300L)
        assertTrue(CallRatingPreferences.save(context, other))

        CallRatingPreferences.clearForUser(context, "u1")
        assertEquals(listOf("call-9"), CallRatingPreferences.load(context).map { it.key })

        assertTrue(CallRatingPreferences.remove(context, "call-9"))
        assertFalse(CallRatingPreferences.remove(context, "call-9"))
        assertTrue(CallRatingPreferences.load(context).isEmpty())
    }

    @Test
    fun `rejects invalid ratings or missing active user`() {
        activeUserId = null
        val valid = CallRatingRecord("call-1", "peer-1", "Alice", false, 4, emptyList(), 20, 100L)
        assertFalse(CallRatingPreferences.save(context, valid))
        assertTrue(CallRatingPreferences.load(context).isEmpty())

        activeUserId = "u1"
        assertFalse(CallRatingPreferences.save(context, valid.copy(stars = 0)))
        assertFalse(CallRatingPreferences.save(context, valid.copy(key = "  ")))
    }

    @Test
    fun `handles corrupted persisted payload safely`() {
        activeUserId = "u1"
        userScopedPrefs(context, "call_rating_prefs")
            .edit()
            .putString("u_2_u1_ratings", "{broken")
            .commit()

        assertTrue(CallRatingPreferences.load(context).isEmpty())
        val valid = CallRatingRecord("call-1", "peer-1", "Alice", false, 5, emptyList(), 30, 100L)
        assertTrue(CallRatingPreferences.save(context, valid))
        assertEquals(listOf("call-1"), CallRatingPreferences.load(context).map { it.key })
    }
}
