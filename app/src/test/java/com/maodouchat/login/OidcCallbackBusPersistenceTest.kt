package com.maodouchat.login

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class OidcCallbackBusPersistenceTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val prefs
        get() = context.getSharedPreferences(OidcCallbackBus.PREFS_NAME, Context.MODE_PRIVATE)

    @After
    fun tearDown() {
        OidcCallbackBus.clear(context)
    }

    @Test
    fun `markStarted persists only baseUrl and startedAtMs`() {
        val startedAt = 1_700_000_000_000L
        OidcCallbackBus.markStarted(context, "https://a.example", nowMs = startedAt)

        assertEquals(setOf(OidcCallbackBus.KEY_BASE_URL, OidcCallbackBus.KEY_STARTED_AT_MS), prefs.all.keys)
        assertEquals("https://a.example", prefs.getString(OidcCallbackBus.KEY_BASE_URL, null))
        assertEquals(startedAt, prefs.getLong(OidcCallbackBus.KEY_STARTED_AT_MS, -1L))
    }

    @Test
    fun `emit recovers pending attempt after simulated process restart and clears prefs`() {
        val startedAt = 1_700_000_000_000L
        OidcCallbackBus.markStarted(context, "https://a.example", nowMs = startedAt)
        OidcCallbackBus.simulateProcessRestartForTest()

        assertTrue(
            OidcCallbackBus.emit(
                context = context,
                code = "code-restored",
                currentBaseUrl = "https://a.example",
                nowMs = startedAt + 30_000L,
            )
        )
        assertEquals("code-restored", OidcCallbackBus.pendingCode.value)
        assertFalse(prefs.contains(OidcCallbackBus.KEY_BASE_URL))
        assertFalse(prefs.contains(OidcCallbackBus.KEY_STARTED_AT_MS))

        // 消费后再次模拟重启并重放，必须失败。
        assertTrue(OidcCallbackBus.consume("code-restored"))
        OidcCallbackBus.simulateProcessRestartForTest()
        assertFalse(
            OidcCallbackBus.emit(
                context = context,
                code = "code-replay",
                currentBaseUrl = "https://a.example",
                nowMs = startedAt + 31_000L,
            )
        )
        assertNull(OidcCallbackBus.pendingCode.value)
    }

    @Test
    fun `emit rejects baseUrl mismatch after restart without dropping valid pending attempt`() {
        val startedAt = 1_700_000_000_000L
        OidcCallbackBus.markStarted(context, "https://a.example", nowMs = startedAt)
        OidcCallbackBus.simulateProcessRestartForTest()

        assertFalse(
            OidcCallbackBus.emit(
                context = context,
                code = "code-wrong-host",
                currentBaseUrl = "https://b.example",
                nowMs = startedAt + 1_000L,
            )
        )
        assertNull(OidcCallbackBus.pendingCode.value)
        assertTrue(prefs.contains(OidcCallbackBus.KEY_BASE_URL))
        assertTrue(prefs.contains(OidcCallbackBus.KEY_STARTED_AT_MS))

        // 随后匹配服务器回调仍可成功并清空 prefs。
        assertTrue(
            OidcCallbackBus.emit(
                context = context,
                code = "code-right-host",
                currentBaseUrl = "https://a.example",
                nowMs = startedAt + 2_000L,
            )
        )
        assertEquals("code-right-host", OidcCallbackBus.pendingCode.value)
        assertFalse(prefs.contains(OidcCallbackBus.KEY_BASE_URL))
        assertFalse(prefs.contains(OidcCallbackBus.KEY_STARTED_AT_MS))
    }

    @Test
    fun `emit enforces 10 minute ttl window and non-negative age after restart`() {
        val startedAt = 1_700_000_000_000L
        val ttlMs = 10L * 60L * 1_000L

        OidcCallbackBus.markStarted(context, "https://a.example", nowMs = startedAt)
        OidcCallbackBus.simulateProcessRestartForTest()

        assertFalse(OidcCallbackBus.emit(context, "code-future", "https://a.example", nowMs = startedAt - 1L))
        assertFalse(OidcCallbackBus.emit(context, "code-expired", "https://a.example", nowMs = startedAt + ttlMs + 1L))
        assertNull(OidcCallbackBus.pendingCode.value)
        assertTrue(prefs.contains(OidcCallbackBus.KEY_BASE_URL))

        // 恰好 10 分钟边界内允许通过。
        assertTrue(OidcCallbackBus.emit(context, "code-edge", "https://a.example", nowMs = startedAt + ttlMs))
        assertEquals("code-edge", OidcCallbackBus.pendingCode.value)
        assertFalse(prefs.contains(OidcCallbackBus.KEY_BASE_URL))
    }

    @Test
    fun `clearPendingAttempt and clear remove persisted state`() {
        val startedAt = 1_700_000_000_000L
        OidcCallbackBus.markStarted(context, "https://a.example", nowMs = startedAt)
        OidcCallbackBus.clearPendingAttempt(context)

        assertFalse(prefs.contains(OidcCallbackBus.KEY_BASE_URL))
        assertFalse(prefs.contains(OidcCallbackBus.KEY_STARTED_AT_MS))
        OidcCallbackBus.simulateProcessRestartForTest()
        assertFalse(OidcCallbackBus.emit(context, "code-1", "https://a.example", nowMs = startedAt + 100L))

        OidcCallbackBus.markStarted(context, "https://a.example", nowMs = startedAt)
        assertTrue(OidcCallbackBus.emit(context, "code-2", "https://a.example", nowMs = startedAt + 100L))
        OidcCallbackBus.markStarted(context, "https://a.example", nowMs = startedAt + 200L)
        OidcCallbackBus.clear(context)

        assertNull(OidcCallbackBus.pendingCode.value)
        assertFalse(prefs.contains(OidcCallbackBus.KEY_BASE_URL))
        assertFalse(prefs.contains(OidcCallbackBus.KEY_STARTED_AT_MS))
        assertFalse(OidcCallbackBus.emit(context, "code-3", "https://a.example", nowMs = startedAt + 300L))
    }

    @Test
    fun `concurrent emit after restart succeeds exactly once`() {
        val startedAt = 1_700_000_000_000L
        OidcCallbackBus.markStarted(context, "https://a.example", nowMs = startedAt)
        OidcCallbackBus.simulateProcessRestartForTest()

        val executor = Executors.newFixedThreadPool(2)
        val ready = CountDownLatch(2)
        val go = CountDownLatch(1)
        val done = CountDownLatch(2)
        val successCount = AtomicInteger(0)

        try {
            repeat(2) { idx ->
                executor.submit {
                    ready.countDown()
                    go.await()
                    if (
                        OidcCallbackBus.emit(
                            context = context,
                            code = "code-$idx",
                            currentBaseUrl = "https://a.example",
                            nowMs = startedAt + 1_000L,
                        )
                    ) {
                        successCount.incrementAndGet()
                    }
                    done.countDown()
                }
            }
            ready.await()
            go.countDown()
            done.await()
        } finally {
            executor.shutdownNow()
        }

        assertEquals(1, successCount.get())
        assertFalse(prefs.contains(OidcCallbackBus.KEY_BASE_URL))
        assertFalse(prefs.contains(OidcCallbackBus.KEY_STARTED_AT_MS))
    }

    @Test
    fun `startedAtMs zero and blank guards behave properly`() {
        OidcCallbackBus.markStarted(context, "   ", nowMs = 100L)
        assertFalse(prefs.contains(OidcCallbackBus.KEY_BASE_URL))

        OidcCallbackBus.markStarted(context, "https://a.example", nowMs = 0L)
        OidcCallbackBus.simulateProcessRestartForTest()

        assertFalse(OidcCallbackBus.emit(context, "   ", "https://a.example", nowMs = 10L))
        assertTrue(prefs.contains(OidcCallbackBus.KEY_BASE_URL))
        assertTrue(OidcCallbackBus.emit(context, "code-zero", "https://a.example", nowMs = 10L))
        assertEquals("code-zero", OidcCallbackBus.pendingCode.value)
        assertFalse(prefs.contains(OidcCallbackBus.KEY_BASE_URL))
    }

    @Test
    fun `memory only overloads remain usable without context`() {
        OidcCallbackBus.markStarted("https://mem.example", nowMs = 1_000L)
        assertFalse(OidcCallbackBus.emit("code-mem", "https://other.example", nowMs = 1_500L))
        assertTrue(OidcCallbackBus.emit("code-mem", "https://mem.example", nowMs = 1_500L))
        assertEquals("code-mem", OidcCallbackBus.pendingCode.value)
        OidcCallbackBus.clear()
        assertNull(OidcCallbackBus.pendingCode.value)
    }
}
