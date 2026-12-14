package com.maodouchat.call

import android.os.Build
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.TimeUnit

/**
 * P0-22：挂断（离开通话路由）时不仅要复位 autoEnter，还必须关闭已经存在的 PiP 小窗。
 * `setAutoEnterEnabled(false)` 只影响下一次 HOME，无法让当前小窗退出；只有结束 Activity 可以。
 */
@RunWith(AndroidJUnit4::class)
class CallPictureInPictureExitTest {

    @Test
    fun leavingCallRouteDismissesActivePipWindow() {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
        TestPipActivity.resetPipObservation()
        CallPictureInPictureProbe.reset()
        val route = mutableStateOf("call/u1/Bob/VIDEO")
        val scenario = ActivityScenario.launch(TestPipActivity::class.java)
        try {
            scenario.onActivity { activity ->
                activity.setContent { CallPictureInPictureRouteEffect(route.value) }
            }
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            assertTrue("call route must enable autoEnter first", waitForAutoEnter(true))

            scenario.onActivity { it.enterPictureInPictureMode() }
            assertTrue("activity should enter PiP", waitForPip(true))

            scenario.onActivity { route.value = "main" }
            assertTrue(
                "leaving call route while in PiP must finish the PiP host",
                TestPipActivity.destroyLatch.await(5, TimeUnit.SECONDS),
            )
            // finishAndRemoveTask 直接销毁 PiP 宿主；系统随之关闭小窗，部分 API 不回发
            // onPictureInPictureModeChanged(false)，因此以宿主销毁作为退出 PiP 的证据。
        } finally {
            runCatching { scenario.close() }
        }
    }

    @Test
    fun leavingCallRouteWithoutPipKeepsActivityAlive() {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
        TestPipActivity.resetPipObservation()
        CallPictureInPictureProbe.reset()
        val route = mutableStateOf("call/u1/Bob/VIDEO")
        val scenario = ActivityScenario.launch(TestPipActivity::class.java)
        try {
            scenario.onActivity { activity ->
                activity.setContent { CallPictureInPictureRouteEffect(route.value) }
            }
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            assertTrue("call route must enable autoEnter first", waitForAutoEnter(true))

            scenario.onActivity { route.value = "main" }
            assertFalse(
                "normal hangup/back must not finish the app",
                TestPipActivity.destroyLatch.await(500, TimeUnit.MILLISECONDS),
            )
            assertFalse(TestPipActivity.inPip)
        } finally {
            runCatching { scenario.close() }
        }
    }

    private fun waitForAutoEnter(expected: Boolean): Boolean {
        val deadline = System.currentTimeMillis() + 5_000
        while (CallPictureInPictureProbe.lastAppliedAutoEnter != expected &&
            System.currentTimeMillis() < deadline
        ) {
            Thread.sleep(50)
        }
        return CallPictureInPictureProbe.lastAppliedAutoEnter == expected
    }

    private fun waitForPip(expected: Boolean): Boolean {
        val deadline = System.currentTimeMillis() + 5_000
        while (TestPipActivity.inPip != expected && System.currentTimeMillis() < deadline) {
            Thread.sleep(50)
        }
        return TestPipActivity.inPip == expected
    }
}
