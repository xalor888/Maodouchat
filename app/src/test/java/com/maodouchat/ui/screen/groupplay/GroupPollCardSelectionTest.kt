package com.maodouchat.ui.screen.groupplay

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.domain.groups.PollListItem
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 多选投票的选中态是乐观更新：点击后先把选项画成选中，再发请求。
 * 请求失败时 poll.myVotes 不变；若本地 pendingSelection 不随 voting 结束回滚，
 * 用户会看到「已选」但服务端并没有这一票——刷新前后都是错的。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class GroupPollCardSelectionTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `failed multi vote rolls the optimistic selection back`() {
        var voting by mutableStateOf(false)
        var voteAttempt by mutableStateOf(0)
        val votes = mutableListOf<List<Int>>()
        val poll = PollListItem(
            id = "p1",
            question = "Q",
            options = listOf("A", "B"),
            multi = true,
            anonymous = false,
            closed = false,
            counts = listOf(1, 0),
            totalVoters = 1,
            myVotes = listOf(0),
        )

        compose.setContent {
            PollCard(
                poll = poll,
                voting = voting,
                voteAttempt = voteAttempt,
                onVote = { votes += it },
                canClose = false,
                closing = false,
                onClose = {},
            )
        }

        compose.onNodeWithText("B").assertIsNotSelected()
        compose.onNodeWithText("B").performClick()
        assertEquals(listOf(listOf(0, 1)), votes)

        // 模拟父层把投票置为进行中，再以失败结束（poll.myVotes 仍为 [0]）。
        compose.runOnIdle { voting = true }
        compose.runOnIdle { voting = false }

        compose.onNodeWithText("B").assertIsNotSelected()
    }

    @Test
    fun `failed vote rolls back even when the voting frame is skipped`() {
        var voteAttempt by mutableStateOf(0)
        val poll = PollListItem(
            id = "p2",
            question = "Q",
            options = listOf("A", "B"),
            multi = true,
            anonymous = false,
            closed = false,
            counts = listOf(1, 0),
            totalVoters = 1,
            myVotes = listOf(0),
        )

        compose.setContent {
            PollCard(
                poll = poll,
                voting = false,
                voteAttempt = voteAttempt,
                onVote = {},
                canClose = false,
                closing = false,
                onClose = {},
            )
        }

        compose.onNodeWithText("B").performClick()
        compose.onNodeWithText("B").assertIsSelected()

        // 断网：ViewModel 的 voting=true 与 false 落在同一帧，Compose 只看到 false，
        // 但投票序号已递增——仍必须回滚。
        compose.runOnIdle { voteAttempt = 1 }

        compose.onNodeWithText("B").assertIsNotSelected()
    }
}
