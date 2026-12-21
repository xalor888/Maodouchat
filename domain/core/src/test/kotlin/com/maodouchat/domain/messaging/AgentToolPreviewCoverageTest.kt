package com.maodouchat.domain.messaging

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * 写/发送类工具必须先告诉用户「将要做什么」：审批卡拿不到 preview 就会退化成
 * 原始参数 JSON，用户无法在执行前判断内容。这里把目录里所有 WRITE/SEND 工具
 * 逐个过一遍，缺预览直接红。
 */
class AgentToolPreviewCoverageTest {

    @Test
    fun `every write or send tool has a human readable preview`() {
        val writeTools = AgentToolPolicy.tools.filter { it.risk == Risk.WRITE || it.risk == Risk.SEND }
        assertTrue(writeTools.size > 20, "写工具数量异常：${writeTools.size}")

        val missing = writeTools.filter { spec ->
            val args = spec.parameters.keys.associateWith { "v" }
            AgentToolPreview.preview(spec.name, args).isNullOrBlank()
        }.map { it.name }

        assertTrue(missing.isEmpty(), "这些写工具没有可读预览：$missing")
    }
}
