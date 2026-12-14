package com.maodouchat.ai

import com.maodouchat.domain.messaging.AgentToolNamePolicy
import com.maodouchat.ui.screen.ai.AgentToolLabelRes
import java.lang.reflect.Modifier
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * 工具状态条此前把内部工具名直接拼进中文句子（“工具执行：list_chats（…”）。
 * 这里做棘轮：`AgentToolNamePolicy` 里每个工具都必须有本地化名称，
 * 新增工具不补文案会立刻红。
 */
class AgentToolLabelCoverageTest {

    @Test
    fun `every agent tool has a localized label`() {
        val toolNames = AgentToolNamePolicy::class.java.declaredFields
            .filter { it.type == String::class.java && Modifier.isStatic(it.modifiers) }
            .mapNotNull { runCatching { it.get(null) as? String }.getOrNull() }

        assertTrue(toolNames.size > 40, "工具名反射数量异常：${toolNames.size}")
        val missing = toolNames.filter { AgentToolLabelRes.of(it) == 0 }
        assertTrue(missing.isEmpty(), "这些工具缺本地化名称：$missing")
    }

    @Test
    fun `unknown tools fall back to no label`() {
        assertTrue(AgentToolLabelRes.of("not_a_real_tool") == 0)
        assertTrue(AgentToolLabelRes.of(null) == 0)
    }
}
