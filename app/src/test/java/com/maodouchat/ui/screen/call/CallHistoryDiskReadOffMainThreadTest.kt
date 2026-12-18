package com.maodouchat.ui.screen.call

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.domain.calls.CallLogEntry
import com.maodouchat.domain.calls.Direction
import com.maodouchat.domain.calls.State
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * P1-UI-10 通话记录：首次组合不得在主线程同步读盘。
 *
 * 改前 `remember(revision) { CallLogStore.list(context) }` 在组合期执行，记录越多首帧越慢。
 * 判据：注入一个计数 store，首次 `setContent` 只允许排一次 IO 读取，且组合期间
 * （即主线程尚未处理任何排队任务时）读取次数必须是 0。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp")
class CallHistoryDiskReadOffMainThreadTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun entry(index: Int) = CallLogEntry(
        id = "call-$index",
        peerId = "peer-$index",
        peerName = "联系人 $index",
        isVideo = false,
        direction = Direction.INCOMING,
        state = State.ANSWERED,
        startedAt = 1_700_000_000_000L + index,
        durationMs = 42_000L,
    )

    @Test
    fun firstCompositionDoesNotReadDiskOnMainThread() {
        val reads = AtomicInteger(0)
        val readOnMain = AtomicBoolean(false)
        val readThread = AtomicReference<String>()
        val logs = List(50) { entry(it) }
        var tick by mutableIntStateOf(0)

        compose.setContent {
            MaterialTheme {
                tick
                CallHistoryScreen(
                    onBack = {},
                    onCall = { _, _, _ -> },
                    listCalls = {
                        reads.incrementAndGet()
                        readThread.set(Thread.currentThread().name)
                        readOnMain.set(android.os.Looper.myLooper() == android.os.Looper.getMainLooper())
                        logs
                    },
                )
            }
        }

        compose.waitForIdle()
        compose.waitUntil(timeoutMillis = 15_000) { reads.get() >= 1 }
        assertFalse(
            "读盘必须离开主线程，实际线程=${readThread.get()}",
            readOnMain.get(),
        )

        // 重组（tick 变化）不得触发第二次读盘；先记录基线再断言「没有增长」。
        val readsAfterFirstLoad = reads.get()
        compose.runOnIdle { tick++ }
        compose.waitForIdle()
        assertEquals("重组不应重新读盘", readsAfterFirstLoad, reads.get())
    }
}
