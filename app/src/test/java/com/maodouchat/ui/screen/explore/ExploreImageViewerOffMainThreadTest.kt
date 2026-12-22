package com.maodouchat.ui.screen.explore

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.R
import com.maodouchat.domain.messaging.SessionSnapshot
import com.maodouchat.session.CurrentSession
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * P1-UI-10 发现页全屏图：保存/分享不得在主线程做磁盘写入与系统导出。
 *
 * 改前保存/分享在 `saveScope.launch` 的 Main 调度器里直接调用
 * `MediaDownloadNetworkRepository.downloadPostImage`（内部再切 IO）之后的
 * `MediaExport.saveToGallery` / `share`，且保存临时文件从不删除。
 * 判据：注入实现记录执行线程；保存后临时文件必须被回收。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp")
class ExploreImageViewerOffMainThreadTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @After
    fun clearSessionOverride() {
        CurrentSession.override = null
    }

    /**
     * 判据必须是「当前线程是不是 Android 主线程」。
     *
     * 此前用 `Looper.myLooper() == Looper.getMainLooper()` 判定，在 Robolectric 的
     * PAUSED looper 模式下**后台线程也可能持有主 Looper**，于是非主线程被误判为主线程
     * （实测报出 `DefaultDispatcher-worker-12` 却判定为主线程），让本测试随机变红。
     * 改用线程身份判定：主 Looper 绑定的线程就是主线程本身。
     */
    private fun isMainThread(): Boolean =
        Thread.currentThread() === android.os.Looper.getMainLooper().thread

    private fun showGallery(
        download: suspend (String, String, File) -> Result<Unit>,
        save: (android.content.Context, String, String?) -> Boolean = { _, _, _ -> true },
        share: (android.content.Context, String, String?) -> Boolean = { _, _, _ -> true },
        resolveShareUri: (android.content.Context, File) -> String = { _, file -> "content://probe/${file.name}" },
        cleanup: (File) -> Unit = { runCatching { it.delete() } },
    ) {
        CurrentSession.override = { SessionSnapshot(token = "probe-token", userId = "probe-user") }
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalContext provides compose.activity) {
                    ExploreImageGalleryDialog(
                        imageUrls = listOf("https://example.com/probe.jpg"),
                        selectedIndex = 0,
                        onIndexChange = {},
                        onDismiss = {},
                        downloadPostImage = download,
                        saveImage = save,
                        shareImage = share,
                        resolveShareUri = resolveShareUri,
                        cleanupCacheFile = cleanup,
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun saveRunsExportOffTheMainThreadAndDeletesTheTempFile() {
        var cleaned: File? = null
        val cleanedSignal = java.util.concurrent.CountDownLatch(1)
        val saveOnMain = AtomicBoolean(true)
        val saveThread = AtomicReference<String>()
        showGallery(
            download = { _, _, target ->
                target.writeBytes(ByteArray(8) { 1 })
                Result.success(Unit)
            },
            save = { _, raw, _ ->
                saveThread.set(Thread.currentThread().name)
                saveOnMain.set(isMainThread())
                assertTrue("保存前临时文件必须存在：$raw", File(android.net.Uri.parse(raw).path!!).isFile)
                true
            },
            cleanup = {
                cleaned = it
                cleanedSignal.countDown()
            },
        )

        compose.onNodeWithContentDescription(compose.activity.getString(R.string.explore_save_image)).performClick()
        // 协程推进依赖主线程调度：先把 click 触发的 launch 跑起来，再逐段 pump，
        // 直到 finally 里的 cleanup 真正回调；不靠拉长超时。
        awaitOnMainUntil { saveThread.get() != null }
        awaitOnMainUntil { cleanedSignal.count == 0L }

        assertNotNull("保存未被调用", saveThread.get())
        assertFalse("保存不能在主线程执行，实际=${saveThread.get()}", saveOnMain.get())
        assertNotNull("保存成功后临时文件必须回收", cleaned)
    }

    @Test
    fun shareRunsExportOffTheMainThread() {
        val shareOnMain = AtomicBoolean(true)
        val shareThread = AtomicReference<String>()
        showGallery(
            download = { _, _, target ->
                target.writeBytes(ByteArray(8) { 1 })
                Result.success(Unit)
            },
            share = { _, _, _ ->
                shareThread.set(Thread.currentThread().name)
                shareOnMain.set(isMainThread())
                true
            },
        )

        compose.onNodeWithContentDescription(compose.activity.getString(R.string.chat_share)).performClick()
        awaitOnMainUntil { shareThread.get() != null }

        assertNotNull("分享未被调用", shareThread.get())
        assertFalse("分享不能在主线程执行，实际=${shareThread.get()}", shareOnMain.get())
    }

    /**
     * Robolectric 主线程空闲 + 显式 idle，让 IO 回包后的协程续体有机会被调度；
     * 直到 [condition] 成立。只推进调度，不放宽任何断言。
     */
    private fun awaitOnMainUntil(timeoutMs: Long = 15_000, condition: () -> Boolean) {
        val deadlineNs = System.nanoTime() + timeoutMs * 1_000_000L
        while (!condition()) {
            check(System.nanoTime() < deadlineNs) { "等待超时：${timeoutMs}ms 内条件仍未成立" }
            compose.waitForIdle()
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
    }
}
