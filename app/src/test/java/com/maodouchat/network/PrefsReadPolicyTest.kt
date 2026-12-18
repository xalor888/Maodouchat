package com.maodouchat.network

import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertFailsWith
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/** 异步路径必须用协程 delay 退避：虚拟时间 40+80ms，且不阻塞线程。 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class PrefsReadPolicyTest {

    @Before
    fun setUp() {
        mockkStatic(android.util.Log::class)
        io.mockk.every { android.util.Log.w(any(), any<String>(), any()) } returns 0
    }

    @org.junit.After
    fun tearDown() {
        unmockkStatic(android.util.Log::class)
    }

    @Test
    fun `async read keeps three attempts and uses coroutine delay`() = runTest {
        val attempts = AtomicInteger()
        val startedAt = testScheduler.currentTime

        val result = PrefsReadPolicy.readWithBackoff<String>("user_id", "TokenManager") {
            attempts.incrementAndGet()
            throw IllegalStateException("Keystore 未就绪")
        }

        assertNull(result)
        assertEquals(3, attempts.get())
        assertEquals("退避必须走协程 delay（虚拟时间 40+80ms）", 120L, testScheduler.currentTime - startedAt)
    }

    @Test
    fun `async cancellation is rethrown`() = runTest {
        val attempts = AtomicInteger()
        assertFailsWith<CancellationException> {
            PrefsReadPolicy.readWithBackoff<String>("user_id", "TokenManager") {
                attempts.incrementAndGet()
                throw CancellationException("owner switched")
            }
        }
        assertEquals(1, attempts.get())
    }
}
