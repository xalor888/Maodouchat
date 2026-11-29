// Fuzz / random-oracle tests for InMemoryGroupMembershipStore (checklist line
// 931, 224th block). Test-only, zero production changes. Oracle is a
// hand-written model of GroupMembershipStore.kt transcribed field by field;
// updatedAt is wall-clock and deliberately excluded from comparison.
// StateFlow reads are synchronous, so no runTest is needed.
package com.maodouchat.domain.groups

import com.maodouchat.core.model.GroupMemberDto
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private data class Snap224(
    val chatId: String,
    val memberRevision: Long,
    val members: List<GroupMemberUi>,
    val myRole: String = "MEMBER",
    val myNickname: String = "",
    val groupName: String = "",
    val groupAnnouncement: String = "",
    val groupAvatar: String? = null,
    val isChannel: Boolean = false,
)

private fun toSnap224(s: GroupMembershipSnapshot): Snap224 = Snap224(
    chatId = s.chatId,
    memberRevision = s.memberRevision,
    members = s.members,
    myRole = s.myRole,
    myNickname = s.myNickname,
    groupName = s.groupName,
    groupAnnouncement = s.groupAnnouncement,
    groupAvatar = s.groupAvatar,
    isChannel = s.isChannel,
)

private val USER_POOL_224 = listOf("u0", "u1", "u2", "u3", "u4", "u5")
private val NAME_POOL_224 = listOf("Ann", "Bo", "", "  ", "陈", "🦊 Fox", "a".repeat(64))
private val NICK_POOL_224 = listOf<String?>(null, "", "  ", "nick", "阿狸", "x".repeat(40))
private val ROLE_POOL_224 = listOf("MEMBER", "ADMIN", "OWNER", "", "member")

private fun randomMember224(r: Random): GroupMemberUi = GroupMemberUi(
    userId = if (r.nextInt(4) == 0) "u${r.nextInt(100)}" else USER_POOL_224[r.nextInt(USER_POOL_224.size)],
    name = NAME_POOL_224[r.nextInt(NAME_POOL_224.size)],
    avatar = if (r.nextBoolean()) "https://cdn.example.com/a${r.nextInt(100)}.png" else null,
    role = ROLE_POOL_224[r.nextInt(ROLE_POOL_224.size)],
    title = if (r.nextBoolean()) "title${r.nextInt(10)}" else null,
    groupNickname = NICK_POOL_224[r.nextInt(NICK_POOL_224.size)],
    joinedAt = r.nextLong(-1_000_000L, 2_000_000_000_000L),
    isOnline = r.nextBoolean(),
    mutedUntil = when (r.nextInt(4)) {
        0 -> 0L
        1 -> Long.MAX_VALUE
        2 -> -5L
        else -> 1L
    },
)

private fun randomSnapshot224(r: Random, chatId: String): GroupMembershipSnapshot {
    val members = List(r.nextInt(0, 6)) { randomMember224(r) }
    return GroupMembershipSnapshot(
        chatId = chatId,
        memberRevision = r.nextLong(-10, 10_000),
        members = members,
        myRole = ROLE_POOL_224[r.nextInt(ROLE_POOL_224.size)],
        myNickname = if (r.nextBoolean()) "me${r.nextInt(10)}" else "",
        groupName = if (r.nextBoolean()) "群${r.nextInt(100)}" else "",
        groupAnnouncement = if (r.nextBoolean()) "公告" else "",
        groupAvatar = if (r.nextBoolean()) "avatar${r.nextInt(5)}" else null,
        isChannel = r.nextBoolean(),
    )
}

private fun assertSnapEquals224(expected: Snap224?, actual: GroupMembershipSnapshot?, what: String) {
    if (expected == null) {
        assertNull(actual, "$what: expected null snapshot")
        return
    }
    requireNotNull(actual) { "$what: expected snapshot, got null" }
    assertEquals(expected, toSnap224(actual), what)
}

class GroupMembershipStoreFuzzTest {

    @Test
    fun randomOperationSequencesMatchOracle() {
        val r = Random(224311)
        val store = InMemoryGroupMembershipStore()
        val model = mutableMapOf<String, Snap224>()
        val chats = listOf("c0", "c1", "c2")
        repeat(300) { step ->
            val chat = chats[r.nextInt(chats.size)]
            when (r.nextInt(6)) {
                0 -> {
                    val snap = randomSnapshot224(r, chat)
                    store.updateSnapshot(chat, snap)
                    model[chat] = toSnap224(snap)
                }
                1 -> {
                    val members = List(r.nextInt(0, 6)) { randomMember224(r) }
                    val rev = if (r.nextBoolean()) r.nextLong(-10, 10_000) else null
                    store.updateMembers(chat, members, rev)
                    val cur = model[chat]
                    model[chat] = if (cur == null) {
                        Snap224(chatId = chat, memberRevision = rev ?: 0L, members = members)
                    } else {
                        cur.copy(members = members, memberRevision = rev ?: cur.memberRevision)
                    }
                }
                2 -> {
                    val uid = if (r.nextInt(3) == 0) "u${r.nextInt(100)}" else USER_POOL_224[r.nextInt(USER_POOL_224.size)]
                    val online = r.nextBoolean()
                    store.updateMemberOnlineStatus(chat, uid, online)
                    val cur = model[chat]
                    if (cur != null) {
                        model[chat] = cur.copy(
                            members = cur.members.map { m ->
                                if (m.userId == uid) m.copy(isOnline = online) else m
                            }
                        )
                    }
                }
                3 -> {
                    store.invalidate(chat)
                    model.remove(chat)
                }
                4 -> {
                    store.clear()
                    model.clear()
                }
                else -> {
                    // snapshotFlow touch only: creates an empty flow entry, no snapshot.
                    val flowValue = store.snapshotFlow(chat).value
                    assertSnapEquals224(model[chat], flowValue, "step $step flow $chat")
                }
            }
            assertSnapEquals224(model[chat], store.getSnapshot(chat), "step $step get $chat")
            assertSnapEquals224(model[chat], store.snapshotFlow(chat).value, "step $step flow $chat")
        }
        for (chat in chats) {
            assertSnapEquals224(model[chat], store.getSnapshot(chat), "final $chat")
        }
    }

    @Test
    fun pinnedOnlineStatusAndInvalidate() {
        val store = InMemoryGroupMembershipStore()
        // Missing chat: online-status update is a no-op, invalidate is a no-op.
        store.updateMemberOnlineStatus("ghost", "u0", true)
        assertNull(store.getSnapshot("ghost"))
        store.invalidate("ghost")
        assertNull(store.getSnapshot("ghost"))

        val members = listOf(
            GroupMemberUi(userId = "u0", name = "Ann", isOnline = false),
            GroupMemberUi(userId = "u1", name = "Bo", isOnline = true),
        )
        store.updateMembers("c0", members, 7L)
        val snap = requireNotNull(store.getSnapshot("c0"))
        assertEquals(7L, snap.memberRevision)
        assertEquals("MEMBER", snap.myRole)
        assertEquals(members, snap.members)
        // Absent member id leaves the list untouched.
        store.updateMemberOnlineStatus("c0", "u9", true)
        assertEquals(members, store.getSnapshot("c0")?.members)
        store.updateMemberOnlineStatus("c0", "u0", true)
        assertEquals(listOf(members[0].copy(isOnline = true), members[1]), store.getSnapshot("c0")?.members)
        // Revision preserved when updateMembers passes null; members replaced.
        store.updateMembers("c0", listOf(members[1]), null)
        assertEquals(7L, store.getSnapshot("c0")?.memberRevision)
        assertEquals(listOf(members[1]), store.getSnapshot("c0")?.members)
        store.invalidate("c0")
        assertNull(store.getSnapshot("c0"))
        // After invalidate, updateMembers starts a fresh snapshot with defaults.
        store.updateMembers("c0", members, null)
        val fresh = requireNotNull(store.getSnapshot("c0"))
        assertEquals(0L, fresh.memberRevision)
        assertEquals("MEMBER", fresh.myRole)
        store.clear()
        assertNull(store.getSnapshot("c0"))
    }

    @Test
    fun memberUiDisplayNameAndMuted() {
        val r = Random(224312)
        repeat(300) {
            val m = randomMember224(r)
            val expectedName = m.groupNickname?.takeIf { it.isNotBlank() } ?: m.name
            assertEquals(expectedName, m.displayName)
            // mutedUntil is 0 / 1 / -5 (past) or Long.MAX_VALUE (future): deterministic.
            assertEquals(m.mutedUntil == Long.MAX_VALUE, m.isMuted)
        }
        assertEquals("Ann", GroupMemberUi(userId = "u0", name = "Ann", groupNickname = "  ").displayName)
        assertEquals("nick", GroupMemberUi(userId = "u0", name = "Ann", groupNickname = "nick").displayName)
        assertEquals("Ann", GroupMemberUi(userId = "u0", name = "Ann", groupNickname = null).displayName)
        assertFalse(GroupMemberUi(userId = "u0", name = "Ann", mutedUntil = 0L).isMuted)
        assertTrue(GroupMemberUi(userId = "u0", name = "Ann", mutedUntil = Long.MAX_VALUE).isMuted)
    }

    @Test
    fun dtoToUiMapsEveryField() {
        val r = Random(224313)
        repeat(300) {
            val dto = GroupMemberDto(
                userId = "u${r.nextInt(1000)}",
                name = NAME_POOL_224[r.nextInt(NAME_POOL_224.size)],
                avatar = if (r.nextBoolean()) "a${r.nextInt(10)}" else null,
                role = ROLE_POOL_224[r.nextInt(ROLE_POOL_224.size)],
                title = if (r.nextBoolean()) "t${r.nextInt(10)}" else null,
                groupNickname = NICK_POOL_224[r.nextInt(NICK_POOL_224.size)],
                joinedAt = r.nextLong(-1_000_000L, 2_000_000_000_000L),
                isOnline = r.nextBoolean(),
                mutedUntil = if (r.nextBoolean()) 0L else Long.MAX_VALUE,
            )
            val ui = dto.toUi()
            assertEquals(dto.userId, ui.userId)
            assertEquals(dto.name, ui.name)
            assertEquals(dto.avatar, ui.avatar)
            assertEquals(dto.role, ui.role)
            assertEquals(dto.title, ui.title)
            assertEquals(dto.groupNickname, ui.groupNickname)
            assertEquals(dto.joinedAt, ui.joinedAt)
            assertEquals(dto.isOnline, ui.isOnline)
            assertEquals(dto.mutedUntil, ui.mutedUntil)
            assertEquals(dto, GroupMemberDto(ui.userId, ui.name, ui.avatar, ui.role, ui.title, ui.groupNickname, ui.joinedAt, ui.isOnline, ui.mutedUntil))
        }
    }
}
