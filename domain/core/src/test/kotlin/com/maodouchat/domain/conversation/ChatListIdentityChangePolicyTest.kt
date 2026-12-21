package com.maodouchat.domain.conversation

import com.maodouchat.core.model.Chat
import com.maodouchat.core.model.User
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatListIdentityChangePolicyTest {

    private val me = User(id = "me", name = "我自己")
    private val peer = User(id = "peer", name = "对方")

    @Test
    fun `peer identity flag is independent of participant order`() {
        val peerFirst = Chat(id = "c1", participants = listOf(peer, me))
        val selfFirst = Chat(id = "c1", participants = listOf(me, peer))
        val changed = setOf("peer")

        assertTrue(
            ChatListIdentityChangePolicy.isPeerIdentityChanged(peerFirst, "me", changed),
        )
        assertTrue(
            "当前账号排在 participants[0] 时仍要识别对方密钥变更",
            ChatListIdentityChangePolicy.isPeerIdentityChanged(selfFirst, "me", changed),
        )
    }

    @Test
    fun `own id in identity changed set does not mask or trigger peer flag`() {
        val selfFirst = Chat(id = "c1", participants = listOf(me, peer))

        assertFalse(
            "旧 firstOrNull 实现会取到自己；peer 口径必须只看对方",
            ChatListIdentityChangePolicy.isPeerIdentityChanged(selfFirst, "me", setOf("me")),
        )
    }

    @Test
    fun `group chat never uses a single peer identity flag`() {
        val group = Chat(id = "g1", isGroup = true, participants = listOf(me, peer))

        assertFalse(
            ChatListIdentityChangePolicy.isPeerIdentityChanged(group, "me", setOf("peer")),
        )
    }
}
