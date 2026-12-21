package com.maodouchat.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SharedPrefsSyncCursorStoreTest {

    private lateinit var context: Context
    private val prefsName = "test_sync_cursor_prefs"

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences(prefsName, Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun `starts at zero and advances monotonically`() {
        val store = SharedPrefsSyncCursorStore(context, prefsName = prefsName)

        assertEquals(0L, store.read())

        store.write(10L)
        assertEquals(10L, store.read())

        store.write(25L)
        assertEquals(25L, store.read())
    }

    @Test
    fun `writing smaller or equal or negative pts never regresses cursor`() {
        val store = SharedPrefsSyncCursorStore(context, prefsName = prefsName)

        store.write(42L)
        store.write(42L)
        assertEquals(42L, store.read())

        store.write(15L)
        assertEquals(42L, store.read())

        store.write(-100L)
        assertEquals(42L, store.read())
    }

    @Test
    fun `persists across store instances and isolates per userId`() {
        val userA = SharedPrefsSyncCursorStore(context, userId = "u1", prefsName = prefsName)
        val userB = SharedPrefsSyncCursorStore(context, userId = "u2", prefsName = prefsName)

        userA.write(100L)
        userB.write(7L)

        assertEquals(100L, SharedPrefsSyncCursorStore(context, userId = "u1", prefsName = prefsName).read())
        assertEquals(7L, SharedPrefsSyncCursorStore(context, userId = "u2", prefsName = prefsName).read())
        assertEquals(0L, SharedPrefsSyncCursorStore(context, userId = "u3", prefsName = prefsName).read())
    }
}
