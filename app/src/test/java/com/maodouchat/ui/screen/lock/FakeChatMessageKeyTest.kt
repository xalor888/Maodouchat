package com.maodouchat.ui.screen.lock

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 假聊天列表的 key 回归。
 *
 * 改前 `items(fakeMessages, key = { it.hashCode() })`，而当时的 `FakeMessage` 是
 * `data class(text, isMine, time)`：两条内容完全相同的消息是**相等的值**，
 * `hashCode()` 也就相同 → LazyColumn 抛 "Key was already used" 崩溃。
 *
 * 改后 key 用稳定的 `id`，两条同文消息各自成行；同时补了 `contentType`
 * （自己/对方两种气泡排版，混用会让回收错配）。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class FakeChatMessageKeyTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun duplicateContentRendersBothRowsUnderStableIds() {
        val first = FakeMessage(id = "a", text = "ok", isMine = true, time = "18:10")
        val second = FakeMessage(id = "b", text = "ok", isMine = true, time = "18:10")
        assertEquals("前置条件：两条消息除 id 外完全相等", first.copy(id = "b"), second)

        // 旧实现等价于对 (text, isMine, time) 求 hashCode：两条同文消息 key 相同。
        fun legacyKey(message: FakeMessage): Int =
            Triple(message.text, message.isMine, message.time).hashCode()
        assertEquals(
            "前置条件：旧 key 确实冲突（这正是崩溃原因）",
            legacyKey(first),
            legacyKey(second),
        )
        assertNotEquals(
            "新 key 必须把两条同文消息区分开",
            fakeMessageKey(first),
            fakeMessageKey(second),
        )

        compose.setContent {
            LazyColumn {
                items(listOf(first, second), key = ::fakeMessageKey) { message ->
                    Text("${message.id}:${message.text}")
                }
            }
        }

        compose.onAllNodesWithText("a:ok").assertCountEquals(1)
        compose.onAllNodesWithText("b:ok").assertCountEquals(1)
    }

    @Test
    fun presetKeysAreStableIdsNotHashes() {
        val keys = fakeMessages.map(::fakeMessageKey)
        assertEquals("预置消息 key 必须唯一", keys.size, keys.toSet().size)
        assertEquals(
            "key 必须就是稳定 id（改前是随内容变化的 hashCode）",
            fakeMessages.map { it.id },
            keys,
        )
    }

    @Test
    fun contentTypeSeparatesOwnAndPeerRows() {
        val mine = FakeMessage(id = "m1", text = "x", isMine = true, time = "1")
        val peer = FakeMessage(id = "m2", text = "y", isMine = false, time = "2")
        assertEquals("fake_message_mine", fakeMessageContentType(mine))
        assertEquals("fake_message_peer", fakeMessageContentType(peer))
    }
}
