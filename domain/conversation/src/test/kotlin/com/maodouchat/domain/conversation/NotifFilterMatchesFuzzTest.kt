// Fuzz / random-oracle tests for NotifFilter.matches (checklist line 931,
// 221st block). Test-only, zero production changes. The oracle is a
// hand-written transcription of the seven arms in
// NotificationCenterFilterModels.kt; item.type is a plain String, so only
// exact equality with the NotificationCenterType constants matches.
package com.maodouchat.domain.conversation

import com.maodouchat.core.model.NotificationCenterItem
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NotifFilterMatchesFuzzTest {

    // The seven arms, transcribed from production; never calls matches().
    private fun matchesOracle221(filter: NotifFilter, type: String, read: Boolean): Boolean =
        when (filter) {
            NotifFilter.ALL -> true
            NotifFilter.UNREAD -> !read
            NotifFilter.MESSAGE -> type == NotificationCenterType.MESSAGE
            NotifFilter.MISSED_CALL -> type == NotificationCenterType.MISSED_CALL
            NotifFilter.AI_TASK -> type == NotificationCenterType.AI_TASK
            NotifFilter.POST_INTERACTION -> type == NotificationCenterType.POST_INTERACTION
            NotifFilter.FRIEND_REQUEST -> type == NotificationCenterType.FRIEND_REQUEST ||
                type == NotificationCenterType.GROUP_INVITE
        }

    private fun item221(type: String, read: Boolean) = NotificationCenterItem(
        id = "n1",
        type = type,
        mergeKey = "m-n1",
        title = "t",
        read = read
    )

    private val typePool221 = arrayOf(
        "MESSAGE", "MISSED_CALL", "AI_TASK", "POST_INTERACTION", "GROUP_INVITE",
        "SECURITY", "REPORT", "MODERATION", "FRIEND_REQUEST",
        "message", "Message", "MESSAGE ", " MESSAGE", "", "UNKNOWN", "INFO",
        "MISSED_CALLS", "AI_TASKS", "FRIEND_REQUESTS", "POST_INTERACTIONS"
    )

    private fun randomType221(r: Random): String {
        return when (r.nextInt(10)) {
            in 0..5 -> r.choice221(typePool221)
            in 6..7 -> {
                val base = r.choice221(typePool221)
                buildString {
                    for (c in base) {
                        append(if (c in 'a'..'z' || c in 'A'..'Z') {
                            if (r.nextBoolean()) c.uppercaseChar() else c.lowercaseChar()
                        } else c)
                    }
                }
            }
            else -> {
                val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ_ abcdefghijklmnopqrstuvwxyz0123456789"
                buildString {
                    repeat(r.nextInt(14)) { append(alphabet[r.nextInt(alphabet.length)]) }
                }
            }
        }
    }

    // Random.nextInt(n) helper: Random has no choice() on Array in common code.
    private fun <T> Random.choice221(values: Array<T>): T = values[nextInt(values.size)]

    @Test
    fun matchesRandom() {
        val r = Random(221)
        repeat(300) {
            val filter = NotifFilter.entries[r.nextInt(NotifFilter.entries.size)]
            val type = randomType221(r)
            val read = r.nextBoolean()
            assertEquals(
                matchesOracle221(filter, type, read),
                filter.matches(item221(type, read)),
                "filter=$filter type=$type read=$read"
            )
        }
    }

    @Test
    fun matchesEdgeRandom() {
        val r = Random(7)
        repeat(300) {
            val filter = NotifFilter.entries[r.nextInt(NotifFilter.entries.size)]
            val type = r.choice221(typePool221)
            val read = r.nextBoolean()
            assertEquals(
                matchesOracle221(filter, type, read),
                filter.matches(item221(type, read)),
                "filter=$filter type=$type read=$read"
            )
        }
    }

    @Test
    fun matchesPinned() {
        // Exhaustive matrix: every filter x every known type const x both reads.
        val consts = listOf(
            "MESSAGE", "MISSED_CALL", "AI_TASK", "POST_INTERACTION", "GROUP_INVITE",
            "SECURITY", "REPORT", "MODERATION", "FRIEND_REQUEST"
        )
        for (filter in NotifFilter.entries) {
            for (type in consts) {
                for (read in listOf(false, true)) {
                    assertEquals(
                        matchesOracle221(filter, type, read),
                        filter.matches(item221(type, read)),
                        "filter=$filter type=$type read=$read"
                    )
                }
            }
        }
        // Case is significant: only the exact constant matches.
        assertFalse(NotifFilter.MESSAGE.matches(item221("message", false)))
        assertFalse(NotifFilter.MESSAGE.matches(item221("Message", false)))
        assertFalse(NotifFilter.MISSED_CALL.matches(item221("MISSED_CALLS", false)))
        assertFalse(NotifFilter.AI_TASK.matches(item221("AI_TASK ", false)))
        assertFalse(NotifFilter.FRIEND_REQUEST.matches(item221(" FRIEND_REQUEST", false)))
        assertFalse(NotifFilter.MESSAGE.matches(item221("", false)))
        // 群邀请与好友申请共用 Friends 分类。
        assertTrue(NotifFilter.FRIEND_REQUEST.matches(item221("GROUP_INVITE", false)))
        // Types with no arm only match ALL (and UNREAD when unread).
        for (type in listOf("SECURITY", "REPORT", "MODERATION", "UNKNOWN", "")) {
            assertTrue(NotifFilter.ALL.matches(item221(type, false)))
            assertTrue(NotifFilter.ALL.matches(item221(type, true)))
            assertTrue(NotifFilter.UNREAD.matches(item221(type, false)))
            assertFalse(NotifFilter.UNREAD.matches(item221(type, true)))
            assertFalse(NotifFilter.MESSAGE.matches(item221(type, false)))
            assertFalse(NotifFilter.MISSED_CALL.matches(item221(type, false)))
            assertFalse(NotifFilter.AI_TASK.matches(item221(type, false)))
            assertFalse(NotifFilter.POST_INTERACTION.matches(item221(type, false)))
            assertFalse(NotifFilter.FRIEND_REQUEST.matches(item221(type, false)))
        }
    }

    @Test
    fun matchesInvariants() {
        // ALL matches everything; UNREAD is exactly !read; each type arm only
        // matches its own constant, never another arm's.
        val r = Random(42)
        repeat(200) {
            val type = randomType221(r)
            val read = r.nextBoolean()
            val it = item221(type, read)
            assertTrue(NotifFilter.ALL.matches(it))
            assertEquals(!read, NotifFilter.UNREAD.matches(it))
            val armHits = listOf(
                NotifFilter.MESSAGE to "MESSAGE",
                NotifFilter.MISSED_CALL to "MISSED_CALL",
                NotifFilter.AI_TASK to "AI_TASK",
                NotifFilter.POST_INTERACTION to "POST_INTERACTION",
                NotifFilter.FRIEND_REQUEST to "FRIEND_REQUEST"
            ).count { (filter, const) ->
                val expected = if (filter == NotifFilter.FRIEND_REQUEST) {
                    type == const || type == NotificationCenterType.GROUP_INVITE
                } else {
                    type == const
                }
                filter.matches(it) == expected
            }
            assertEquals(5, armHits)
        }
    }
}
