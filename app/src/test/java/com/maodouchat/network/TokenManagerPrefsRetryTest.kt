package com.maodouchat.network

import android.content.Context
import android.content.SharedPreferences
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import io.mockk.every
import io.mockk.mockk
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertFailsWith
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 回归：TokenManager 的加密偏好读取重试。
 *
 * 缺陷现场：EncryptedSharedPreferences 每次读都抛异常时，主线程上三次尝试之间
 * `Thread.sleep(40)`/`Thread.sleep(80)` 累计阻塞 120ms（冷启动 ANR 风险）；
 * 且 `catch (Throwable)` 会把 CancellationException / OutOfMemoryError 吞成 null。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TokenManagerPrefsRetryTest {

    private lateinit var context: Context
    private lateinit var tokenManager: TokenManager

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        val constructor = TokenManager::class.java.getDeclaredConstructor(Context::class.java)
        constructor.isAccessible = true
        tokenManager = constructor.newInstance(context)
    }

    @Test
    fun `main thread token read never sleeps when prefs keep throwing`() {
        assertSame(
            "测试必须跑在 Robolectric 主线程上，否则测不到主线程阻塞",
            Looper.getMainLooper(),
            Looper.myLooper(),
        )
        val attempts = AtomicInteger()
        installPrefs(throwingPrefs(IllegalStateException("Keystore 未就绪"), attempts))

        val startedAtNs = System.nanoTime()
        val userId = tokenManager.getUserId()
        val elapsedMs = (System.nanoTime() - startedAtNs) / 1_000_000L

        assertNull("读取失败仍应返回 null（不改调用方对 null 的处理）", userId)
        assertTrue(
            "主线程读取耗时 ${elapsedMs}ms；修复前三次尝试会 Thread.sleep(40+80)=120ms",
            elapsedMs < 10,
        )
        assertTrue("首次尝试即失败，主线程不得继续 sleep 重试（实际尝试 ${attempts.get()} 次）", attempts.get() <= 3)
    }

    @Test
    fun `cancellation exception is rethrown instead of swallowed`() {
        val attempts = AtomicInteger()
        installPrefs(throwingPrefs(CancellationException("owner switched"), attempts))

        assertFailsWith<CancellationException> {
            tokenManager.getUserId()
        }
        assertEquals("取消后不得重试", 1, attempts.get())
    }

    @Test
    fun `out of memory error is rethrown instead of swallowed`() {
        val attempts = AtomicInteger()
        installPrefs(throwingPrefs(OutOfMemoryError("heap exhausted"), attempts))

        assertFailsWith<OutOfMemoryError> {
            tokenManager.getUserId()
        }
        assertEquals("致命错误不得重试", 1, attempts.get())
    }

    private fun throwingPrefs(error: Throwable, attempts: AtomicInteger): SharedPreferences {
        val prefs = mockk<SharedPreferences>()
        every { prefs.getString(any(), any()) } answers {
            attempts.incrementAndGet()
            throw error
        }
        return prefs
    }

    private fun installPrefs(prefs: SharedPreferences) {
        val delegateField = TokenManager::class.java.getDeclaredField("prefs\$delegate")
        delegateField.isAccessible = true
        delegateField.set(tokenManager, lazyOf(prefs))
    }
}
