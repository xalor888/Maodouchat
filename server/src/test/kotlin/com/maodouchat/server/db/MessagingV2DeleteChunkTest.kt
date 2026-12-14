package com.maodouchat.server.db

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** P1-SRV-07：删除路径的 `IN (...)` 切分边界。 */
class MessagingV2DeleteChunkTest {

    @Test
    fun `default chunking preserves order and uses 1000-parameter batches`() {
        val ids = (0 until 2001).map { "msg-$it" }
        val chunks = ids.chunkedForInClause()

        assertEquals(listOf(1000, 1000, 1), chunks.map { it.size })
        assertEquals(ids, chunks.flatten())
    }

    @Test
    fun `small chunk size and empty input are handled`() {
        assertEquals(emptyList(), emptyList<String>().chunkedForInClause(2))
        assertEquals(
            listOf(listOf("a", "b"), listOf("c")),
            listOf("a", "b", "c").chunkedForInClause(2),
        )
    }

    @Test
    fun `non-positive chunk size is rejected`() {
        assertFailsWith<IllegalArgumentException> {
            listOf("a").chunkedForInClause(0)
        }
    }
}
