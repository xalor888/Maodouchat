package com.maodouchat.server

import com.maodouchat.server.service.AiMcpRisk
import com.maodouchat.server.service.aiMcpTools
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 服务端 MCP 工具目录必须与 :domain:messaging 的工具目录逐字一致。
 *
 * 服务端是独立 Gradle build，不能依赖 domain 模块，所以目录由
 * `scripts/gen-ai-mcp-catalog.py` 从源码导出。这里重跑脚本的 `--check`：
 * 谁改了工具却忘了重跑，MCP 就会悄悄暴露过期目录，这条会先红。
 */
class AiMcpCatalogParityTest {

    private val repoRoot: File = File(System.getProperty("user.dir")).let {
        if (File(it, "scripts/gen-ai-mcp-catalog.py").isFile) it else it.parentFile
    }

    @Test
    fun `generated catalog matches the domain tool catalog`() {
        val script = File(repoRoot, "scripts/gen-ai-mcp-catalog.py")
        assertTrue(script.isFile, "生成脚本必须存在：$script")
        val process = ProcessBuilder("python3", script.absolutePath, "--check")
            .directory(repoRoot)
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader().readText()
        val exit = process.waitFor()
        assertEquals(0, exit, "目录与工具源不一致，请重跑 scripts/gen-ai-mcp-catalog.py：\n$output")
    }

    @Test
    fun `catalog shape is sane`() {
        assertTrue(aiMcpTools.size >= 50, "工具数量异常：${aiMcpTools.size}")
        assertEquals(aiMcpTools.size, aiMcpTools.map { it.name }.distinct().size, "工具名不能重复")
        aiMcpTools.forEach { tool ->
            assertTrue(tool.name.isNotBlank())
            assertTrue(tool.description.isNotBlank(), "${tool.name} 缺描述")
            tool.required.forEach { arg ->
                assertTrue(tool.parameters.containsKey(arg), "${tool.name} 的 required $arg 不在 parameters 里")
            }
        }
        assertTrue(aiMcpTools.any { it.risk == AiMcpRisk.READ }, "至少要有只读工具")
        assertTrue(aiMcpTools.any { it.risk != AiMcpRisk.READ }, "写/发工具也必须出现在目录里（只是不可经 HTTP 调用）")
    }
}
