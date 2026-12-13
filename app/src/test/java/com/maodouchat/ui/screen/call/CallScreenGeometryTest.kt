package com.maodouchat.ui.screen.call

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.CallType
import com.maodouchat.domain.calls.CallState
import com.maodouchat.ui.theme.MaodouDesign
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 通话页几何守卫（表 1 D 组）。
 *
 * TG 依据（v13.4.4，`reference/Telegram`）：
 * - 对端头像 135×135：`ui/VoIPFragment.java:1053` 的 `callingUserPhotoViewMini` 内层
 *   `ui/Components/voip/ImageWithWavesView.java:31` 的 `backupImageView`；
 * - 通话中控制键 52 + 1.5dp：`ui/Components/voip/VoIpSwitchLayout.java:256`、`:57`；
 * - 挂断键 52dp：`ui/VoIPFragment.java:1065` 的 `new VoIPToggleButton(context, 52f)`；
 * - 来电接听 / 拒接 60dp：`ui/Components/voip/AcceptDeclineView.java:106` 的 `buttonWidth = dp(60)`。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class CallScreenGeometryTest {

    @get:Rule
    val compose = createComposeRule()

    private fun setConnectedCall() {
        compose.setContent {
            MaterialTheme {
                Box(Modifier.width(411.dp)) {
                    CallScreen(
                        contactName = "dave",
                        callType = CallType.AUDIO,
                        callState = CallState.CONNECTED,
                        duration = "01:23",
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun `peer avatar is 135dp`() {
        setConnectedCall()
        val avatar = compose.onNodeWithTag(CallPeerAvatarTestTag, useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        assertEquals(135f, (avatar.right - avatar.left).value, 0.5f)
        assertEquals(135f, (avatar.bottom - avatar.top).value, 0.5f)
    }

    @Test
    fun `connected controls are 53dp and the hang-up key is 52dp`() {
        setConnectedCall()
        val mute = compose.onNodeWithTag(CallControlMuteTestTag, useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        assertEquals("通话中控制键", 53.5f, (mute.right - mute.left).value, 0.5f)
        assertEquals("通话中控制键", 53.5f, (mute.bottom - mute.top).value, 0.5f)

        val hangUp = compose.onNodeWithTag(CallHangUpTestTag, useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        assertEquals("挂断键", 52f, (hangUp.right - hangUp.left).value, 0.5f)
    }

    @Test
    fun `incoming accept and decline keys are 60dp`() {
        compose.setContent {
            MaterialTheme {
                Box(Modifier.width(411.dp)) {
                    CallScreen(
                        contactName = "dave",
                        callType = CallType.AUDIO,
                        isIncoming = true,
                        callState = CallState.RINGING,
                        duration = "00:00",
                    )
                }
            }
        }
        compose.waitForIdle()
        val accept = compose.onNodeWithTag(CallAcceptTestTag, useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        assertEquals("接听键", 60f, (accept.right - accept.left).value, 0.5f)
        val decline = compose.onNodeWithTag(CallHangUpTestTag, useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        assertEquals("拒接键", 60f, (decline.right - decline.left).value, 0.5f)
    }

    @Test
    fun `tokens match the TG call screen geometry`() {
        assertEquals(135f, MaodouDesign.Size.callPeerAvatar.value, 0.01f)
        assertEquals(53.5f, MaodouDesign.Size.callControlButton.value, 0.01f)
        assertEquals(52f, MaodouDesign.Size.callEndButton.value, 0.01f)
        assertEquals(60f, MaodouDesign.Size.callAcceptDeclineButton.value, 0.01f)
    }
}
