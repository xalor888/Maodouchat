package com.maodouchat.server.repository

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * 守卫管理后台导出域的事务模式：11 个 `AdminExport*.kt` 里的 32 处查询必须走
 * `serverTransaction`，不得退回阻塞的同步事务。
 *
 * 导出是最长的一类查询（全表扫描 + limit 上万行 + CSV 编码），此前全部跑在 Ktor handler
 * 所在的事件循环线程上：一次 `/api/admin/exports/...` 就能把该线程上的所有连接卡住。
 * 棘轮测试只数总处数，数不出「这里改对了又退回去」，所以本测试逐文件钉住。
 */
class AdminExportTransactionModeTest {

    @Test
    fun `every export query is suspend and uses serverTransaction`() {
        val files = locateRepositoryDir()
            .listFiles { file -> file.isFile && file.name.startsWith("AdminExport") && file.name.endsWith(".kt") }
            .orEmpty()
            .sortedBy { it.name }
        assertTrue(files.size >= 11, "AdminExport 域应至少有 11 个文件，实际 ${files.size}")

        var serverTransactions = 0
        files.forEach { file ->
            val code = file.readText()
            assertTrue(
                !BLOCKING_TRANSACTION.containsMatchIn(code),
                "${file.name} 不得使用阻塞 transaction——导出会卡住 Netty 事件循环",
            )
            // 每个 `fun AdminExportRepository.` 必须是 suspend（否则调用方只能桥接阻塞）。
            Regex("""^fun AdminExportRepository\.""", RegexOption.MULTILINE).findAll(code).forEach { match ->
                fail("${file.name} 的入口未改成 suspend：${code.substring(match.range.first).lineSequence().first()}")
            }
            serverTransactions += Regex("""\bserverTransaction[ \t]*\{""").findAll(code).count()
        }
        assertTrue(
            serverTransactions >= 32,
            "导出域应至少有 32 处 serverTransaction，实际 $serverTransactions",
        )
    }

    private fun locateRepositoryDir(): File {
        val relative = "src/main/kotlin/com/maodouchat/server/repository"
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null) {
            File(dir, relative).takeIf { it.isDirectory }?.let { return it }
            File(dir, "server/$relative").takeIf { it.isDirectory }?.let { return it }
            dir = dir.parentFile
        }
        fail("找不到目录 $relative（从 user.dir=${System.getProperty("user.dir")} 向上查找均失败）")
    }

    private companion object {
        val BLOCKING_TRANSACTION = Regex("""\btransaction[ \t]*[({]""")
    }
}
