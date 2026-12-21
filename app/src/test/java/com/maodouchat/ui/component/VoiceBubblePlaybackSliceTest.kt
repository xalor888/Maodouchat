package com.maodouchat.ui.component

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.domain.messaging.VoicePlayerState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class VoiceBubblePlaybackSliceTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun nonMatchingMessageMapsToIdleSingleton() {
        val playing = VoicePlayerState(
            messageId = "m-active",
            isPlaying = true,
            progress = 0.42f,
            durationMs = 5_000L,
            speed = 1.5f,
            earpiece = true,
        )

        assertSame(VoiceBubblePlaybackState.Idle, VoiceBubblePlaybackState.from(playing, "m-other"))
        assertEquals(
            VoiceBubblePlaybackState(
                isActive = true,
                isPlaying = true,
                progress = 0.42f,
                durationMs = 5_000L,
                speed = 1.5f,
                earpiece = true,
            ),
            VoiceBubblePlaybackState.from(playing, "m-active"),
        )
    }

    @Test
    fun progressTicksOnlyRecomposeActiveVoiceBubble() {
        val flow = MutableStateFlow(
            VoicePlayerState(
                messageId = "m-active",
                isPlaying = true,
                progress = 0f,
                durationMs = 10_000L,
            )
        )
        val activeCounter = ProbeCounter()
        val otherCounter = ProbeCounter()

        compose.setContent {
            MaterialTheme {
                Column {
                    VoiceSliceProbe(id = "m-active", flow = flow, counter = activeCounter)
                    VoiceSliceProbe(id = "m-other", flow = flow, counter = otherCounter)
                }
            }
        }
        compose.waitForIdle()
        val baselineActive = activeCounter.count
        val baselineOther = otherCounter.count

        for (step in 1..10) {
            flow.value = flow.value.copy(progress = step / 10f)
            compose.waitForIdle()
        }

        assertEquals("非播放气泡在进度广播期间不得重组", baselineOther, otherCounter.count)
        assertTrue("当前播放气泡应随进度更新重组", activeCounter.count > baselineActive)
        assertEquals(1.0f, activeCounter.latest?.progress ?: -1f, 0.001f)
        assertSame(VoiceBubblePlaybackState.Idle, otherCounter.latest)

        // 切换到另一条语音时，两条气泡各自更新到新状态。
        flow.value = VoicePlayerState(
            messageId = "m-other",
            isPlaying = true,
            progress = 0.25f,
            durationMs = 4_000L,
        )
        compose.waitForIdle()

        assertSame(VoiceBubblePlaybackState.Idle, activeCounter.latest)
        assertEquals(true, otherCounter.latest?.isPlaying)
        assertEquals(0.25f, otherCounter.latest?.progress ?: -1f, 0.001f)
        assertTrue("切换播放后目标气泡应重组", otherCounter.count > baselineOther)
    }
}

private class ProbeCounter(
    var count: Int = 0,
    var latest: VoiceBubblePlaybackState? = null,
)

@Composable
private fun VoiceSliceProbe(
    id: String,
    flow: StateFlow<VoicePlayerState>,
    counter: ProbeCounter,
) {
    val state = rememberVoiceBubblePlaybackState(messageId = id, stateFlow = flow)
    SideEffect {
        counter.count++
        counter.latest = state
    }
}
