package com.maodouchat.domain.conversation

import com.maodouchat.core.model.Chat
import com.maodouchat.core.model.User
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChatPeerPolicyTest {

    private val me = User(id = "me", name = "我自己")
    private val peer = User(id = "peer", name = "对方")

    @Test
    fun `creator ordering returns the other participant`() {
        val chat = Chat(id = "c1", participants = listOf(peer, me))
        assertEquals("peer", ChatPeerPolicy.peer(chat, "me")?.id)
    }

    @Test
    fun `non-creator ordering still returns the other participant`() {
        // 服务端对非创建者返回 [actor=self, creator=peer]，原实现会取到自己。
        val chat = Chat(id = "c1", participants = listOf(me, peer))
        assertEquals("peer", ChatPeerPolicy.peer(chat, "me")?.id)
    }

    @Test
    fun `blank owner keeps the legacy first-participant behaviour`() {
        val chat = Chat(id = "c1", participants = listOf(me, peer))
        assertEquals("me", ChatPeerPolicy.peer(chat, "")?.id)
        assertEquals("me", ChatPeerPolicy.peer(chat, null)?.id)
    }

    @Test
    fun `chat with only the owner has no peer`() {
        val chat = Chat(id = "c1", participants = listOf(me))
        assertNull(ChatPeerPolicy.peer(chat, "me"))
    }
}
