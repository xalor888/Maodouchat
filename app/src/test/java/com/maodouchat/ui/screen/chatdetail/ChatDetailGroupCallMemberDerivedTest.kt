package com.maodouchat.ui.screen.chatdetail

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.User
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 渲染性能：群通话选成员对话框的过滤结果必须**跨无关重组复用**。
 *
 * 该对话框带搜索框：用户每敲一个字符都会重组整棵对话框。改前
 * `ChatParticipantsPolicy.excludingCurrentUser(...)` 与
 * `GroupCallMemberFilterPolicy.filter(...)` 直接写在组合体里，每次重组都重跑一遍全量
 * 过滤（成员多时是 O(n) 字符串匹配 × 每个字符）。
 *
 * 改后两者都走 `remember`（key = 成员列表 / 搜索词）。判据用**实例同一性**：
 * `filter` 每次调用都返回新 `List`，所以「无关重组后拿到同一个实例」就证明没有重算。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ChatDetailGroupCallMemberDerivedTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun filteredCandidatesAreReusedAcrossUnrelatedRecomposition() {
        val participants = listOf(
            User(id = "u1", name = "Alice"),
            User(id = "u2", name = "Bob"),
            User(id = "u3", name = "Carol"),
        )
        var tick by mutableIntStateOf(0)
        var first: List<User>? = null
        var second: List<User>? = null

        compose.setContent {
            // tick 只被读来触发重组，不参与任何派生计算
            tick
            val result = rememberGroupCallCandidates(participants, currentUserId = "u1", query = "a")
            if (first == null) first = result else if (second == null) second = result
        }
        compose.waitForIdle()
        tick++
        compose.waitForIdle()

        val a = requireNotNull(first) { "第一次组合没有拿到候选列表" }
        val b = requireNotNull(second) { "第二次组合没有拿到候选列表" }
        assertSame("无关重组必须复用同一份过滤结果（否则每个字符都重跑全量 filter）", a, b)
    }

    @Test
    fun queryChangeProducesNewResult() {
        val participants = listOf(
            User(id = "u1", name = "Alice"),
            User(id = "u2", name = "Bob"),
        )
        var query by mutableIntStateOf(0)
        var previous: List<User>? = null
        var afterChange: List<User>? = null

        compose.setContent {
            val q = if (query == 0) "a" else "b"
            val result = rememberGroupCallCandidates(participants, currentUserId = "u1", query = q)
            if (previous == null) previous = result else if (afterChange == null) afterChange = result
        }
        compose.waitForIdle()
        query++
        compose.waitForIdle()

        val before = requireNotNull(previous)
        val after = requireNotNull(afterChange)
        assert(before !== after) { "搜索词变了必须重算，不能复用旧结果" }
        assert(after.none { it.id == "u1" }) { "当前用户必须被排除" }
    }
}
