package com.maodouchat.call

import android.os.Build
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.domain.calls.CallState
import com.maodouchat.ui.screen.call.CallScreen
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * P0-22：Android 12+ 三段验证——聊天页 false → 通话路由 true → 挂断/离开 false。
 * 另外覆盖 CallScreen 显式 PiP 入口在页面销毁时的 autoEnter 复位。
 */
@RunWith(AndroidJUnit4::class)
class CallPictureInPictureRouteEffectTest {

    @get:Rule
    val compose = createAndroidComposeRule<TestPipActivity>()

    @Test
    fun routeChangesToggleAutoEnterAcrossChatCallAndHangup() {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
        CallPictureInPictureProbe.reset()
        val route = mutableStateOf("chat_detail/c1")
        compose.setContent { CallPictureInPictureRouteEffect(route.value) }
        compose.waitForIdle()

        assertFalse(
            "聊天页不得允许 HOME 自动进 PiP",
            CallPictureInPictureProbe.lastAppliedAutoEnter ?: false,
        )

        compose.runOnUiThread { route.value = "call/u1/Bob/VIDEO" }
        compose.waitForIdle()
        assertTrue(
            "填充后的 call/ URL 必须命中通话路由",
            CallPictureInPictureProbe.lastAppliedAutoEnter == true,
        )

        compose.runOnUiThread { route.value = "main" }
        compose.waitForIdle()
        assertFalse(
            "挂断/离开通话页后 autoEnter 必须复位",
            CallPictureInPictureProbe.lastAppliedAutoEnter ?: false,
        )
    }

    @Test
    fun callScreenDisposeResetsAutoEnter() {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
        CallPictureInPictureProbe.reset()
        compose.runOnUiThread { compose.activity.updateCallPictureInPictureAutoEnter(true) }
        assertTrue(CallPictureInPictureProbe.lastAppliedAutoEnter == true)

        val showCall = mutableStateOf(true)
        compose.setContent {
            if (showCall.value) {
                CallScreen(contactName = "Bob", callState = CallState.CONNECTED)
            } else {
                Text("left call")
            }
        }
        compose.waitForIdle()
        compose.runOnUiThread { showCall.value = false }
        compose.waitForIdle()

        assertFalse(
            "CallScreen 离开组合后必须复位 autoEnter",
            CallPictureInPictureProbe.lastAppliedAutoEnter ?: false,
        )
    }
}
