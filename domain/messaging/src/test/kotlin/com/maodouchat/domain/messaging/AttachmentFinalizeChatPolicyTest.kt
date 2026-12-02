package com.maodouchat.domain.messaging

import com.maodouchat.core.model.Chat
import com.maodouchat.core.model.User
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class AttachmentFinalizeChatPolicyTest {

    private val owner = "u_owner"
    private val peer = "u_peer"

    @Test
    fun `direct chat cached with only the peer still belongs to owner`() {
        val chat = Chat(
            id = "c_direct",
            participants = listOf(User(id = peer, name = "")),
            chatType = "DIRECT",
        )

        assertTrue(isFinalizeChatOwnerConsistent(chat, owner))
    }

    @Test
    fun `direct chat with owner and peer is consistent`() {
        val chat = Chat(
            id = "c_direct",
            participants = listOf(User(id = peer, name = ""), User(id = owner, name = "")),
            chatType = "DIRECT",
        )

        assertTrue(isFinalizeChatOwnerConsistent(chat, owner))
    }

    @Test
    fun `secret chat cached with only the peer is consistent`() {
        val chat = Chat(
            id = "c_secret",
            participants = listOf(User(id = peer, name = "")),
            chatType = "SECRET",
        )

        assertTrue(isFinalizeChatOwnerConsistent(chat, owner))
    }

    @Test
    fun `group with owner is consistent`() {
        val chat = Chat(
            id = "c_group",
            participants = listOf(User(id = owner, name = ""), User(id = peer, name = "")),
            isGroup = true,
            chatType = "GROUP",
        )

        assertTrue(isFinalizeChatOwnerConsistent(chat, owner))
    }

    @Test
    fun `group cached without owner is rejected`() {
        val chat = Chat(
            id = "c_group",
            participants = listOf(User(id = peer, name = "")),
            isGroup = true,
            chatType = "GROUP",
        )

        assertFalse(isFinalizeChatOwnerConsistent(chat, owner))
    }

    @Test
    fun `channel cached without owner is rejected`() {
        val chat = Chat(
            id = "c_channel",
            participants = listOf(User(id = peer, name = "")),
            isGroup = true,
            chatType = "CHANNEL",
        )

        assertFalse(isFinalizeChatOwnerConsistent(chat, owner))
    }

    @Test
    fun `direct type marked as group is rejected`() {
        val chat = Chat(
            id = "c_invalid",
            participants = listOf(User(id = peer, name = "")),
            isGroup = true,
            chatType = "DIRECT",
        )

        assertFalse(isFinalizeChatOwnerConsistent(chat, owner))
    }

    @Test
    fun `direct chat without any cached participant is rejected`() {
        val chat = Chat(id = "c_empty", participants = emptyList(), chatType = "DIRECT")

        assertFalse(isFinalizeChatOwnerConsistent(chat, owner))
    }

    @Test
    fun `blank owner is rejected`() {
        val chat = Chat(
            id = "c_direct",
            participants = listOf(User(id = peer, name = "")),
            chatType = "DIRECT",
        )

        assertFalse(isFinalizeChatOwnerConsistent(chat, " "))
    }

    @Test
    fun `group cache missing owner is repaired from the remote membership view`() {
        val stale = Chat(
            id = "c_group",
            participants = listOf(User(id = peer, name = "")),
            isGroup = true,
            chatType = "GROUP",
        )
        val remote = Chat(
            id = "c_group",
            participants = listOf(User(id = peer, name = ""), User(id = owner, name = "")),
            isGroup = true,
            chatType = "GROUP",
        )

        val chosen = chooseFinalizeChat(cached = stale, remote = remote, ownerUserId = owner)

        assertTrue(chosen!!.chat.participants.any { it.id == owner })
        assertTrue(chosen.refreshCache)
    }

    @Test
    fun `healthy cached chat avoids the network refresh`() {
        val cached = Chat(
            id = "c_group",
            participants = listOf(User(id = owner, name = ""), User(id = peer, name = "")),
            isGroup = true,
            chatType = "GROUP",
        )

        val chosen = chooseFinalizeChat(cached = cached, remote = null, ownerUserId = owner)

        assertTrue(chosen!!.chat.participants.any { it.id == owner })
        assertFalse(chosen.refreshCache)
    }

    @Test
    fun `missing cache is backfilled from the remote snapshot`() {
        val remote = Chat(
            id = "c_group",
            participants = listOf(User(id = owner, name = ""), User(id = peer, name = "")),
            isGroup = true,
            chatType = "GROUP",
        )

        val chosen = chooseFinalizeChat(cached = null, remote = remote, ownerUserId = owner)

        assertTrue(chosen!!.chat.participants.any { it.id == owner })
        assertTrue(chosen.refreshCache)
    }

    @Test
    fun `consistent cache is finalizable without any remote lookup`() {
        val cached = Chat(
            id = "c_direct",
            participants = listOf(User(id = peer, name = ""), User(id = owner, name = "")),
            chatType = "DIRECT",
        )

        var remoteCalled = false
        runTest {
            val chosen = resolveFinalizeChat(cached, owner) {
                remoteCalled = true
                error("remote lookup must not run for a consistent cache")
            }
            assertTrue(chosen!!.chat.participants.any { it.id == owner })
            assertFalse(chosen.refreshCache)
        }
        assertFalse(remoteCalled)
    }

    @Test
    fun `direct cache with only the peer is finalizable without any remote lookup`() {
        val cached = Chat(
            id = "c_direct",
            participants = listOf(User(id = peer, name = "")),
            chatType = "DIRECT",
        )

        var remoteCalled = false
        runTest {
            val chosen = resolveFinalizeChat(cached, owner) {
                remoteCalled = true
                error("remote lookup must not run for a direct peer-only cache")
            }
            assertTrue(chosen!!.chat.participants.any { it.id == peer })
            assertFalse(chosen.refreshCache)
        }
        assertFalse(remoteCalled)
    }

    @Test
    fun `stale cache is not finalizable without a remote repair`() {
        val cached = Chat(
            id = "c_group",
            participants = listOf(User(id = peer, name = "")),
            isGroup = true,
            chatType = "GROUP",
        )

        var remoteCalled = false
        runTest {
            val repaired = Chat(
                id = "c_group",
                participants = listOf(User(id = owner, name = ""), User(id = peer, name = "")),
                isGroup = true,
                chatType = "GROUP",
            )
            val chosen = resolveFinalizeChat(cached, owner) {
                remoteCalled = true
                repaired
            }
            assertTrue(chosen!!.chat.participants.any { it.id == owner })
            assertTrue(chosen.refreshCache)
        }
        assertTrue(remoteCalled)
    }

    @Test
    fun `stale group cache is repaired from authoritative remote snapshot`() {
        val cached = Chat(
            id = "c_group",
            participants = listOf(User(id = peer, name = "")),
            isGroup = true,
            chatType = "GROUP",
        )
        val remote = Chat(
            id = "c_group",
            participants = listOf(User(id = owner, name = ""), User(id = peer, name = "")),
            isGroup = true,
            chatType = "GROUP",
        )

        val chosen = chooseFinalizeChat(cached = cached, remote = remote, ownerUserId = owner)

        assertTrue(chosen!!.chat.participants.any { it.id == owner })
        assertTrue(chosen.refreshCache)
    }

    @Test
    fun `stale group cache is never repaired from a remote snapshot missing owner`() {
        val cached = Chat(
            id = "c_group",
            participants = listOf(User(id = peer, name = "")),
            isGroup = true,
            chatType = "GROUP",
        )
        val remote = Chat(
            id = "c_group",
            participants = listOf(User(id = peer, name = "")),
            isGroup = true,
            chatType = "GROUP",
        )

        val chosen = chooseFinalizeChat(cached = cached, remote = remote, ownerUserId = owner)

        assertFalse(chosen!!.chat.participants.any { it.id == owner })
    }
}
