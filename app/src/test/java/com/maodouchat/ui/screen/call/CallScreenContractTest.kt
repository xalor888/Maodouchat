package com.maodouchat.ui.screen.call

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.maodouchat.R
import com.maodouchat.core.model.CallType
import com.maodouchat.domain.calls.CallState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 把 `CallScreenUiTest`（instrumented）里两条曾经红的契约在 JVM 上复刻一份：
 *
 * 1. `connectedCallShowsItsDurationText`——通话中「类型 + 时长」必须是**一个**可被
 *    `onNodeWithText(R.string.call_audio_connected, "01:23")` 命中的文本节点。
 *    之前重做时把时长拆成独立 Text，整句就找不到了。
 * 2. `callScreenSemanticsAreClean`——按钮的点击与名字必须在**同一个**语义节点上，
 *    否则语义树里会出现「可点但读不出名字」的按钮（CI 报的 189×189 方形按钮）。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class CallScreenContractTest {

    @get:Rule
    val compose = createComposeRule()

    private fun str(id: Int, vararg args: Any): String =
        InstrumentationRegistry.getInstrumentation().targetContext.getString(id, *args)

    @Test
    fun connectedAudioCallShowsTypeAndDurationInOneTextNode() {
        compose.setContent {
            CallScreen(
                contactName = "dave",
                callType = CallType.AUDIO,
                callState = CallState.CONNECTED,
                duration = "01:23",
            )
        }
        compose.waitForIdle()

        compose.onNodeWithText(str(R.string.call_audio_connected, "01:23")).assertIsDisplayed()
    }

    @Test
    fun connectedVideoCallShowsTypeAndDurationInOneTextNode() {
        compose.setContent {
            CallScreen(
                contactName = "dave",
                callType = CallType.VIDEO,
                callState = CallState.CONNECTED,
                duration = "00:07",
            )
        }
        compose.waitForIdle()

        compose.onNodeWithText(str(R.string.call_video_connected, "00:07")).assertIsDisplayed()
    }

    /**
     * 复刻 `SemanticsAuditTest` 的判据：**可点击且已放置**的节点，其自身（或后代）必须有名字。
     *
     * 只看 `onNodeWithContentDescription` 抓不到老实现——老代码把名字挂在**外层不可点的 Box** 上，
     * 内层 `FloatingActionButton` 才是可点节点，语义树里就是一个「可点但没名字」的按钮。
     * 所以这里直接遍历语义树做审计，才能真的挡住回退。
     */
    @Test
    fun noClickableNodeIsMissingItsName() {
        compose.setContent {
            CallScreen(
                contactName = "alice",
                isIncoming = true,
                callState = CallState.RINGING,
            )
        }
        compose.waitForIdle()

        val roots = compose.onAllNodes(isRoot()).fetchSemanticsNodes()
        val unnamed = mutableListOf<String>()
        var clickables = 0

        fun nameOf(node: androidx.compose.ui.semantics.SemanticsNode): String {
            val c = node.config
            val desc = c.getOrNull(SemanticsProperties.ContentDescription)?.joinToString("|").orEmpty()
            val text = c.getOrNull(SemanticsProperties.Text)?.joinToString("|") { it.text }.orEmpty()
            return desc.ifBlank { text }.trim()
        }

        fun visit(node: androidx.compose.ui.semantics.SemanticsNode) {
            val bounds = node.touchBoundsInRoot
            val placed = bounds.width > 0f && bounds.height > 0f
            if (placed && node.config.contains(SemanticsActions.OnClick)) {
                clickables += 1
                if (nameOf(node).isBlank()) {
                    val childNames = mutableListOf<String>()
                    fun collect(n: androidx.compose.ui.semantics.SemanticsNode) {
                        val nm = nameOf(n)
                        if (nm.isNotBlank()) childNames += nm
                        n.children.forEach { collect(it) }
                    }
                    collect(node)
                    unnamed += "id=${node.id} bounds=$bounds descendants=$childNames"
                }
            }
            node.children.forEach { visit(it) }
        }
        roots.forEach { visit(it) }

        assert(clickables >= 2) { "探针可能失明：只审计到 $clickables 个可点击节点" }
        assert(unnamed.isEmpty()) { "可点击但没有名字的节点：\n" + unnamed.joinToString("\n") }
    }
}
