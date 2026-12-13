package com.maodouchat.server.plugins

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LogRedactionTest {

    @Test
    fun `safeFieldPath allows only bare root and dotted identifiers`() {
        assertEquals("$", LogRedaction.safeFieldPath("$"), "裸根路径应放行")
        assertEquals("$.password", LogRedaction.safeFieldPath("$.password"), "一级字段路径应放行")
        assertEquals("$.a.b", LogRedaction.safeFieldPath("$.a.b"), "嵌套字段路径应放行")
        assertEquals("$._x1", LogRedaction.safeFieldPath("$._x1"), "下划线/数字标识符应放行")
    }

    @Test
    fun `safeFieldPath rejects values punctuation spaces and oversized input`() {
        assertNull(LogRedaction.safeFieldPath(null), "null 应拒绝")
        assertNull(LogRedaction.safeFieldPath(""), "空串应拒绝")
        assertNull(LogRedaction.safeFieldPath("$.password=hunter2"), "带字段值应拒绝")
        assertNull(LogRedaction.safeFieldPath("password"), "缺 $ 前缀应拒绝")
        assertNull(LogRedaction.safeFieldPath("$.pass word"), "含空格应拒绝")
        assertNull(LogRedaction.safeFieldPath("$.a-b"), "连字符不是标识符应拒绝")
        assertNull(LogRedaction.safeFieldPath("$.a.b."), "尾随点应拒绝")
        assertNull(LogRedaction.safeFieldPath("$.${"a".repeat(200)}"), "超长串应拒绝")
    }
}
