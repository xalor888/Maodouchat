package com.maodouchat.ui.screen.groupplay

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 投票/PK 的「结束」按钮只对创建者显示，创建者判定来自列表响应里的 `creatorId`。
 * 列表端点允许对象包装（见 GroupPlayJson），但这两个解析器曾直接 `JSONArray(body)`：
 * 服务端一旦回 `{polls:[...]}` / `{pks:[...]}`，解析失败被吞成空集，创建者看不到结束入口。
 */
class GroupPlayClosableIdsTest {

    @Test
    fun `poll ids parse a wrapped list`() {
        val body = """{"polls":[{"id":"p1","creatorId":"me"},{"id":"p2","creatorId":"other"}]}"""
        assertEquals(setOf("p1"), parseClosablePollIds(body, "me"))
    }

    @Test
    fun `pk ids parse a wrapped list`() {
        val body = """{"pks":[{"id":"k1","creatorId":"me"},{"id":"k2","creatorId":"other"}]}"""
        assertEquals(setOf("k1"), parseClosablePkIds(body, "me"))
    }

    @Test
    fun `plain arrays still parse`() {
        val body = """[{"id":"p1","creatorId":"me"}]"""
        assertEquals(setOf("p1"), parseClosablePollIds(body, "me"))
        assertEquals(setOf("p1"), parseClosablePkIds(body, "me"))
    }

    @Test
    fun `malformed bodies fail closed`() {
        assertEquals(emptySet<String>(), parseClosablePollIds("not json", "me"))
        assertEquals(emptySet<String>(), parseClosablePkIds("not json", "me"))
    }

    @Test
    fun `blank current user can close nothing`() {
        val body = """[{"id":"p1","creatorId":"me"}]"""
        assertEquals(emptySet<String>(), parseClosablePollIds(body, ""))
        assertEquals(emptySet<String>(), parseClosablePkIds(body, ""))
    }
}
