package com.maodouchat.ui.screen.ai

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.maodouchat.R
import com.maodouchat.domain.messaging.AgentToolCall
import com.maodouchat.domain.messaging.PendingAgentApproval
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 审批卡是「用户点批准/拒绝」的唯一入口，也是写工具真正执行前的安全边界。
 * 此前只有状态机（approvePending 无 provider 时落 IDLE）的 JVM 覆盖，
 * 没有任何用例证明「按钮还在」「点批准真的只回调批准」「点两次不会执行两次」。
 *
 * 断言文案一律从 R.string 取，避免文案微调造成假红。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class MaodouAgentApprovalCardTest {

    @get:Rule
    val compose = createComposeRule()

    private val context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun str(id: Int): String = context.getString(id)

    private fun str(id: Int, vararg args: Any): String = context.getString(id, *args)

    private fun pending(
        preview: String = "给张三发送「晚上见」",
        name: String = "send_text_message",
        argsJson: String = "{\"chatId\":\"c-1\",\"text\":\"晚上见\"}",
        id: String = "call-1",
    ) = PendingAgentApproval(
        call = AgentToolCall(id = id, name = name, argumentsJson = argsJson),
        preview = preview,
    )

    @Test
    fun showsOperationPreviewToolAndArguments() {
        compose.setContent {
            AgentApprovalCard(pending = pending(), onApprove = {}, onReject = {})
        }

        compose.onNodeWithText(str(R.string.agent_approval_title)).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.ai_approval_operation)).assertIsDisplayed()
        compose.onNodeWithText("给张三发送「晚上见」").assertIsDisplayed()
        compose.onNodeWithText(str(R.string.ai_approval_tool, "send_text_message")).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.ai_approval_arguments)).assertIsDisplayed()
        compose.onNodeWithText("{\"chatId\":\"c-1\",\"text\":\"晚上见\"}").assertIsDisplayed()
        compose.onNodeWithText(str(R.string.agent_approve)).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.agent_reject)).assertIsDisplayed()
    }

    @Test
    fun blankPreviewFallsBackToConfirmationCopy() {
        compose.setContent {
            AgentApprovalCard(pending = pending(preview = "  "), onApprove = {}, onReject = {})
        }

        compose.onNodeWithText(str(R.string.ai_approval_no_preview)).assertIsDisplayed()
    }

    @Test
    fun blankArgumentsHideTheArgumentsBlock() {
        compose.setContent {
            AgentApprovalCard(pending = pending(argsJson = ""), onApprove = {}, onReject = {})
        }

        compose.onNodeWithText(str(R.string.ai_approval_arguments)).assertDoesNotExist()
        // 工具名仍在：没有参数也必须让用户看到调用的是哪个工具。
        compose.onNodeWithText(str(R.string.ai_approval_tool, "send_text_message")).assertIsDisplayed()
    }

    @Test
    fun approveFiresOnlyApproveAndCarriesThePendingCall() {
        val card = pending(id = "call-approve")
        var approvedCallId: String? = null
        var rejections = 0

        compose.setContent {
            AgentApprovalCard(
                pending = card,
                onApprove = { approvedCallId = card.call.id },
                onReject = { rejections++ },
            )
        }

        compose.onNodeWithText(str(R.string.agent_approve)).performClick()

        compose.runOnIdle {
            assertEquals("call-approve", approvedCallId)
            assertEquals(0, rejections)
        }
    }

    @Test
    fun rejectFiresOnlyRejectAndCarriesThePendingCall() {
        val card = pending(id = "call-reject")
        var approved = 0
        var rejectedCallId: String? = null

        compose.setContent {
            AgentApprovalCard(
                pending = card,
                onApprove = { approved++ },
                onReject = { rejectedCallId = card.call.id },
            )
        }

        compose.onNodeWithText(str(R.string.agent_reject)).performClick()

        compose.runOnIdle {
            assertEquals("call-reject", rejectedCallId)
            assertEquals(0, approved)
        }
    }

    /**
     * 卡片消失（pending 被清空）后节点必须一并消失，不能再点出第二次批准。
     * 生产侧 Screen 在回调里同步清空 pendingApproval，这里复刻同样的状态流转。
     */
    @Test
    fun cardDisappearsOnceHandledAndCannotFireAgain() {
        var card by mutableStateOf<PendingAgentApproval?>(pending(id = "call-once"))
        var approvals = 0
        var rejections = 0

        compose.setContent {
            val current = card
            if (current != null) {
                AgentApprovalCard(
                    pending = current,
                    onApprove = {
                        approvals++
                        card = null
                    },
                    onReject = { rejections++ },
                )
            }
        }

        compose.onNodeWithText(str(R.string.agent_approve)).performClick()
        compose.waitForIdle()

        compose.runOnIdle {
            assertEquals(1, approvals)
            assertEquals(0, rejections)
            assertEquals(null, card)
        }
        compose.onNodeWithText(str(R.string.agent_approve)).assertDoesNotExist()
        compose.onNodeWithText(str(R.string.agent_reject)).assertDoesNotExist()
    }
}
