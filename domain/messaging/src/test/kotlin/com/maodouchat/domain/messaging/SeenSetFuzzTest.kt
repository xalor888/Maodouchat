package com.maodouchat.domain.messaging

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// ---------- oracle ----------

// 独立模型：LinkedHashSet 语义——重复加入不挪位，超 2000 只留最后 1000。
private class SeenSetModel223 {
    private val ids = LinkedHashSet<String>()

    fun contains(id: String): Boolean = id in ids

    fun add(id: String) {
        ids.add(id)
        if (ids.size > 2000) prune()
    }

    fun addAll(newIds: Collection<String>) {
        ids.addAll(newIds)
        if (ids.size > 2000) prune()
    }

    fun removeAll(target: Collection<String>) {
        ids.removeAll(target.toSet())
    }

    fun clearAll() {
        ids.clear()
    }

    fun isEmpty(): Boolean = ids.isEmpty()

    fun snapshot(): Set<String> = ids.toSet()

    private fun prune() {
        val keep = ids.toList().takeLast(1000)
        ids.clear()
        ids.addAll(keep)
    }
}

// ---------- generators ----------

private val SEEN_ID_FRAGMENTS223 = listOf(
    "id0", "id1", "id2", "id3", "id4", "id5", "id6", "id7", "id8", "id9",
    "id10", "id11", "id12", "id13", "id14", "id15", "id16", "id17", "id18", "id19",
    "", " ", "m_1", "a".repeat(64),
)

private fun randomSeenId223(r: Random): String =
    SEEN_ID_FRAGMENTS223[r.nextInt(SEEN_ID_FRAGMENTS223.size)]

private fun randomSeenBatch223(r: Random): List<String> {
    val n = r.nextInt(1, 6)
    return List(n) { randomSeenId223(r) }
}

private fun checkSeen223(prod: SeenSet, model: SeenSetModel223) {
    assertEquals(model.snapshot().toList(), prod.snapshot().toList())
    assertEquals(model.isEmpty(), prod.isEmpty())
    for (id in SEEN_ID_FRAGMENTS223) {
        assertEquals(model.contains(id), prod.contains(id))
    }
}

// ---------- tests ----------

class SeenSetFuzzTest {

    @Test
    fun randomSequences() {
        val r = Random(223301)
        repeat(300) {
            val prod = SeenSet()
            val model = SeenSetModel223()
            repeat(50) {
                when (r.nextInt(10)) {
                    in 0..4 -> {
                        val id = randomSeenId223(r)
                        prod.add(id)
                        model.add(id)
                    }
                    in 5..7 -> {
                        val batch = randomSeenBatch223(r)
                        prod.addAll(batch)
                        model.addAll(batch)
                    }
                    8 -> {
                        val batch = randomSeenBatch223(r)
                        prod.removeAll(batch)
                        model.removeAll(batch)
                    }
                    else -> {
                        prod.clearAll()
                        model.clearAll()
                    }
                }
                checkSeen223(prod, model)
            }
        }
    }

    @Test
    fun boundaryCases() {
        // 恰 2000 不剪：满阈值仍全留。
        val full = SeenSet()
        for (i in 0 until 2000) full.add("id$i")
        assertEquals(2000, full.snapshot().size)
        assertTrue(full.contains("id0"))
        assertTrue(full.contains("id1999"))
        // 第 2001 个触发剪枝：只留最后 1000。
        full.add("id2000")
        assertEquals(1000, full.snapshot().size)
        assertFalse(full.contains("id0"))
        assertFalse(full.contains("id1000"))
        assertTrue(full.contains("id1001"))
        assertTrue(full.contains("id2000"))
        assertEquals((1001..2000).map { "id$it" }, full.snapshot().toList())
        // addAll 一次跨过阈值：同样只留最后 1000。
        val batch = SeenSet()
        batch.addAll((0 until 1999).map { "id$it" })
        assertEquals(1999, batch.snapshot().size)
        batch.addAll((1999..2003).map { "id$it" })
        assertEquals(1000, batch.snapshot().size)
        assertEquals((1004..2003).map { "id$it" }, batch.snapshot().toList())
        // 再加 999 个仍不剪（1000 + 999 = 1999），第 1001 个才剪。
        for (i in 2004 until 3003) batch.add("id$i")
        assertEquals(1999, batch.snapshot().size)
        batch.add("id3003")
        assertEquals(2000, batch.snapshot().size)
        batch.add("id3004")
        assertEquals(1000, batch.snapshot().size)
        assertEquals((2005..3004).map { "id$it" }, batch.snapshot().toList())
        assertTrue(batch.contains("id3004"))
    }

    @Test
    fun pinnedCases() {
        // 重复加入不挪位：LinkedHashSet 保持首次插入顺序。
        val seen = SeenSet()
        seen.add("a")
        seen.add("b")
        seen.add("c")
        seen.add("a")
        assertEquals(listOf("a", "b", "c"), seen.snapshot().toList())
        seen.addAll(listOf("b", "d", "a"))
        assertEquals(listOf("a", "b", "c", "d"), seen.snapshot().toList())
        // 删不存在的 id 是空操作；删完清空状态一致。
        seen.removeAll(listOf("zzz", "yyy"))
        assertEquals(listOf("a", "b", "c", "d"), seen.snapshot().toList())
        seen.removeAll(listOf("a", "c"))
        assertEquals(listOf("b", "d"), seen.snapshot().toList())
        assertFalse(seen.isEmpty())
        seen.clearAll()
        assertTrue(seen.isEmpty())
        assertEquals(emptyList(), seen.snapshot().toList())
        assertFalse(seen.contains("b"))
        // 快照与后续加入脱钩。
        seen.add("m1")
        val snapshot = seen.snapshot()
        seen.add("m2")
        assertFalse(snapshot.contains("m2"))
        assertTrue(seen.contains("m2"))
        // 空串 id 也能存取（集合本身不校验内容）。
        val empty = SeenSet()
        empty.add("")
        assertTrue(empty.contains(""))
        assertFalse(empty.isEmpty())
    }

    @Test
    fun invariantsCases() {
        val r = Random(223302)
        repeat(200) {
            val prod = SeenSet()
            val model = SeenSetModel223()
            // 混跑 200 步含批量加入，规模恒 ≤ 2000。
            repeat(200) {
                when (r.nextInt(10)) {
                    in 0..5 -> {
                        val id = randomSeenId223(r)
                        prod.add(id)
                        model.add(id)
                    }
                    in 6..8 -> {
                        val batch = randomSeenBatch223(r)
                        prod.addAll(batch)
                        model.addAll(batch)
                    }
                    else -> {
                        val batch = randomSeenBatch223(r)
                        prod.removeAll(batch)
                        model.removeAll(batch)
                    }
                }
                assertTrue(prod.snapshot().size <= 2000)
                checkSeen223(prod, model)
            }
            // 清空后可重新累积，行为与全新实例一致。
            prod.clearAll()
            model.clearAll()
            checkSeen223(prod, model)
            prod.add("fresh")
            model.add("fresh")
            assertEquals(listOf("fresh"), prod.snapshot().toList())
            assertEquals(listOf("fresh"), model.snapshot().toList())
        }
    }
}
