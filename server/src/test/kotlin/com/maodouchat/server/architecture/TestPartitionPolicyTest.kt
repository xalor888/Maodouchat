package com.maodouchat.server.architecture

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * 守卫「纯逻辑测试共用一个 JVM」的分桶规则。
 *
 * 背景：`server/build.gradle.kts` 的 `forkEvery = 1` 是为了隔离
 * 「Ktor 2.3.7 + H2 + Exposed 在多个 testApplication 同进程下互相串台」。这条约束只对
 * 真连库/起应用的类成立；`*FuzzTest` / `*PolicyTest` / `*ParseTest` 这类纯函数测试各起一个
 * JVM 只是白付启动成本（412 个类 → 412 次 JVM 启动，冷缓存下把 Server job 顶到 32 分钟）。
 *
 * 分桶由 `build.gradle.kts` 的 `pureTestClassNames` 从源码算出，本测试用同一套文本规则
 * 重算一遍并比对：两边任何一处改动（后缀表、隔离标记表、切块方式）都会红。这样「Gradle 认为
 * 是纯逻辑、实际连了库」这类错误不会悄悄把隔离放宽，因为两个实现会先打起来。
 */
class TestPartitionPolicyTest {

    @Test
    fun `pure partition rule matches the build script and never crosses the isolation line`() {
        val buildScript = locate("build.gradle.kts").readText()

        // 1) 后缀表与隔离标记表必须与 build 脚本逐字一致（顺序也一致）。
        assertEquals(
            buildSuffixes(buildScript),
            PURE_TEST_SUFFIXES,
            "build.gradle.kts 的 pureTestSuffixes 与 TestPartitionPolicyTest 不一致；" +
                "两处必须同时改（否则同一个类可能两边都不跑）。",
        )
        assertEquals(
            buildMarkers(buildScript),
            ISOLATION_MARKERS,
            "build.gradle.kts 的 isolationMarkers 与 TestPartitionPolicyTest 不一致。",
        )

        // 2) 用同一套规则重算，结果不能为空，空集会让「门禁恒真」。
        val recomputed = computePureTestClassNames()
        assertTrue(
            recomputed.size >= 20,
            "按规则算出的纯逻辑类只有 ${recomputed.size} 个，明显偏少——规则多半被改坏了。",
        )

        // 3) 承重证明：每个纯逻辑类的源码里都不能出现隔离标记（规则本身的自检）。
        //    按「类体切块」而不是按文件名查：MinimalRouteTest.kt 这类文件里有几十个类。
        val chunks = pureTestChunks()
        assertEquals(
            recomputed.sorted(),
            chunks.map { it.first }.sorted(),
            "两次计算口径不一致（build 脚本与本测试必须用同一套切块规则）。",
        )
        val offenders = chunks.mapNotNull { (fqcn, body) ->
            val hits = ISOLATION_MARKERS.filter { it in body }
            if (hits.isEmpty()) null else "$fqcn ($hits)"
        }
        assertEquals(emptyList(), offenders, "这些类被判成纯逻辑，但源码里有隔离标记：$offenders")
    }

    @Test
    fun `database and application tests stay in the per-class JVM bucket`() {
        val pure = computePureTestClassNames().toSet()
        // 已知必须隔离的代表（连库 / 起 testApplication / 改进程级属性）。
        listOf(
            "com.maodouchat.server.ServerAuthzMatrixRouteTest",
            "com.maodouchat.server.AdminManagementRouteTest",
            "com.maodouchat.server.plugins.ChatIdQueryParseTest",
            "com.maodouchat.server.AccountDeactivationCleanupTest",
            "com.maodouchat.server.PublicProfileRouteTest",
            "com.maodouchat.server.repository.SignalKeyUploadRepositoryTest",
            "com.maodouchat.server.repository.SenderKeyDistributionRepositoryTest",
        ).forEach { fqcn ->
            assertTrue(fqcn !in pure, "$fqcn 必须留在隔离桶（每类一个 JVM），不能被判成纯逻辑。")
        }
    }

    // ------------------------------------------------------------------

    private fun buildSuffixes(buildScript: String): List<String> =
        extractStringList(buildScript, "pureTestSuffixes")

    private fun buildMarkers(buildScript: String): List<String> =
        extractStringList(buildScript, "isolationMarkers")

    private fun extractStringList(source: String, name: String): List<String> {
        val block = Regex(
            """val\s+$name\s*=\s*listOf\((.*?)\)""",
            setOf(RegexOption.DOT_MATCHES_ALL),
        ).find(source) ?: fail("build.gradle.kts 里找不到 val $name = listOf(...)")
        return Regex("""\"([^\"]*)\"""").findAll(block.groupValues[1]).map { it.groupValues[1] }.toList()
    }

    private fun computePureTestClassNames(): List<String> = pureTestChunks().map { it.first }

    /** 纯逻辑类的 (全限定名, 类体原文)：类体原文用于第二步的标记自检。 */
    private fun pureTestChunks(): List<Pair<String, String>> {
        val testRoot = locate("src/test/kotlin")
        val result = LinkedHashMap<String, String>()
        testRoot.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { file ->
            val text = file.readText()
            if ("@Test" !in text) return@forEach
            val pkg = PACKAGE.find(text)?.groupValues?.get(1) ?: return@forEach
            text.split(CLASS_CHUNK).forEach { chunk ->
                val name = DECLARATION.find(chunk)?.groupValues?.get(1) ?: return@forEach
                if (PURE_TEST_SUFFIXES.none { name.endsWith(it) }) return@forEach
                if ("@Test" !in chunk) return@forEach
                if (ISOLATION_MARKERS.any { it in chunk }) return@forEach
                result["$pkg.$name"] = chunk
            }
        }
        return result.entries.map { it.key to it.value }.sortedBy { it.first }
    }

    private fun locate(relative: String): File {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null) {
            File(dir, relative).takeIf { it.exists() }?.let { return it }
            File(dir, "server/$relative").takeIf { it.exists() }?.let { return it }
            dir = dir.parentFile
        }
        fail("找不到 $relative（从 user.dir=${System.getProperty("user.dir")} 向上查找均失败）")
    }

    private companion object {
        /** 与 build.gradle.kts 的 `pureTestSuffixes` 逐字一致。 */
        val PURE_TEST_SUFFIXES = listOf(
            "FuzzTest", "PolicyTest", "ParseTest", "CodecTest", "NormalizationTest", "ValidatorsTest", "ValidatorTest",
        )

        /** 与 build.gradle.kts 的 `isolationMarkers` 逐字一致。 */
        val ISOLATION_MARKERS = listOf(
            "testApplication",
            "initDatabase",
            "Database.connect",
            "serverTransaction",
            "newSuspendedTransaction",
            "org.jetbrains.exposed",
            "TransactionManager",
            "MaintenanceRunner",
            "runDatabaseMigrations",
            "System.setProperty",
            "System.clearProperty",
        )

        val CLASS_CHUNK = Regex("""^(?=(?:internal |private |open |abstract )*class\s+\w+)""", RegexOption.MULTILINE)
        val DECLARATION = Regex("""^(?:internal |private |open |abstract )*class\s+(\w+)""", RegexOption.MULTILINE)
        val PACKAGE = Regex("""^package\s+([\w.]+)""", RegexOption.MULTILINE)
    }
}
