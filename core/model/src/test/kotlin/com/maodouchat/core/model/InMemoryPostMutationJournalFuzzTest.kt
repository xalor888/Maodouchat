package com.maodouchat.core.model

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

// ---------- oracle ----------

// 内存日志的字典模型：id → 条目；pending 按 timestamp 升序（测试里时间戳恒不重复）。
private class JournalModel218c {
    val entries = LinkedHashMap<String, JournalEntry>()

    fun record(entry: JournalEntry) {
        entries[entry.id] = entry
    }

    fun commit(entryId: String) {
        entries.remove(entryId)
    }

    fun rollback(entryId: String): MutationSnapshot? = entries.remove(entryId)?.snapshot

    fun pending(): List<JournalEntry> = entries.values.sortedBy { it.timestamp }

    fun clear() {
        entries.clear()
    }
}

// ---------- generators ----------

private val JOURNAL_IDS218 = listOf("e1", "e2", "e3", "e4", "e5")
private val JOURNAL_TARGETS218 = listOf("p1", "p2", "c1")

private fun randomJournalEntry218c(r: Random, id: String, timestamp: Long): JournalEntry =
    JournalEntry(
        id = id,
        type = MutationType.entries[r.nextInt(MutationType.entries.size)],
        targetId = JOURNAL_TARGETS218[r.nextInt(JOURNAL_TARGETS218.size)],
        snapshot = MutationSnapshot.PostLike(
            postId = "p${r.nextInt(100)}",
            wasLiked = r.nextBoolean(),
            previousCount = r.nextInt(0, 1000),
        ),
        timestamp = timestamp,
    )

// ---------- tests ----------

class InMemoryPostMutationJournalFuzzTest {

    @Test
    fun randomCases() {
        val r = Random(218301)
        repeat(300) {
            val journal = InMemoryPostMutationJournal()
            val model = JournalModel218c()
            var clock = 1_000L
            repeat(40) {
                clock += r.nextLong(1L, 100L)
                when (r.nextInt(10)) {
                    in 0..5 -> {
                        val entry = randomJournalEntry218c(
                            r,
                            JOURNAL_IDS218[r.nextInt(JOURNAL_IDS218.size)],
                            clock,
                        )
                        model.record(entry)
                        journal.record(entry)
                    }
                    6, 7 -> {
                        val id = JOURNAL_IDS218[r.nextInt(JOURNAL_IDS218.size)]
                        model.commit(id)
                        journal.commit(id)
                    }
                    8 -> {
                        val id = JOURNAL_IDS218[r.nextInt(JOURNAL_IDS218.size)]
                        assertEquals(model.rollback(id), journal.rollback(id))
                    }
                    else -> {
                        model.clear()
                        journal.clear()
                    }
                }
                assertEquals(model.pending(), journal.getPendingEntries())
            }
        }
    }

    @Test
    fun boundaryCases() {
        val r = Random(218302)
        repeat(200) {
            val journal = InMemoryPostMutationJournal()
            val model = JournalModel218c()
            val id = JOURNAL_IDS218[r.nextInt(JOURNAL_IDS218.size)]
            // 同 id 记两次：后一条覆盖前一条，快照以最新为准。
            val first = randomJournalEntry218c(r, id, 100L)
            val second = randomJournalEntry218c(r, id, 200L)
            model.record(first)
            journal.record(first)
            model.record(second)
            journal.record(second)
            assertEquals(listOf(second), journal.getPendingEntries())
            assertEquals(model.rollback(id), journal.rollback(id))
            assertEquals(emptyList(), journal.getPendingEntries())
            // 对不存在的 id 提交/回滚都是空操作，回滚返回 null。
            assertNull(journal.rollback("ghost"))
            journal.commit("ghost")
            assertEquals(emptyList(), journal.getPendingEntries())
            // 时间戳乱序记入，pending 仍按时间戳排序。
            val late = randomJournalEntry218c(r, "a", 300L)
            val early = randomJournalEntry218c(r, "b", 100L)
            val mid = randomJournalEntry218c(r, "c", 200L)
            for (e in listOf(late, early, mid)) {
                model.record(e)
                journal.record(e)
            }
            assertEquals(listOf(early, mid, late), journal.getPendingEntries())
            model.clear()
            journal.clear()
            assertEquals(emptyList(), journal.getPendingEntries())
            assertTrue(model.pending().isEmpty())
        }
    }

    @Test
    fun pinnedCases() {
        val journal = InMemoryPostMutationJournal()
        assertEquals(emptyList(), journal.getPendingEntries())
        assertNull(journal.rollback("nope"))
        val snap = MutationSnapshot.PostLike(postId = "p1", wasLiked = false, previousCount = 3)
        val entry = JournalEntry(
            id = "e1",
            type = MutationType.LIKE_POST,
            targetId = "p1",
            snapshot = snap,
            timestamp = 500L,
        )
        journal.record(entry)
        assertEquals(listOf(entry), journal.getPendingEntries())
        // commit 删条目，不返回值。
        journal.commit("e1")
        assertEquals(emptyList(), journal.getPendingEntries())
        assertNull(journal.rollback("e1"))
        // rollback 返回快照并删条目。
        journal.record(entry)
        assertEquals(snap, journal.rollback("e1"))
        assertEquals(emptyList(), journal.getPendingEntries())
        // clear 清空全部 pending。
        journal.record(entry)
        journal.record(entry.copy(id = "e2", timestamp = 600L))
        assertEquals(2, journal.getPendingEntries().size)
        journal.clear()
        assertEquals(emptyList(), journal.getPendingEntries())
        // 同 id 覆盖：pending 里只剩最新一条。
        journal.record(entry)
        val newer = entry.copy(timestamp = 700L, snapshot = MutationSnapshot.PostLike("p1", true, 4))
        journal.record(newer)
        assertEquals(listOf(newer), journal.getPendingEntries())
    }
}
