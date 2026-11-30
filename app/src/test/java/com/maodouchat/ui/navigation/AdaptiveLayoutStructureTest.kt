package com.maodouchat.ui.navigation

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 宽屏接线**结构**门禁（源码级）。
 *
 * 行为测试（`AdaptiveShellLayoutTest`）验证「切换宽度分级后右栏会话还在」，
 * 但它用的是测试自己搭的壳；真正会咬人的回归是有人把详情宿主控制器
 * 挪进宽度分级分支里——那样旋转屏幕就会重建控制器、丢聊天位置。
 * 这条门禁把「控制器必须在分支之外创建」钉死。
 */
class AdaptiveLayoutStructureTest {

    @Test
    fun `the two pane detail controller is created outside the width class branch`() {
        val lines = sourceLines("app/src/main/java/com/maodouchat/ui/navigation/MainContainerRoute.kt")

        val controllerLine = lines.indexOfFirst { it.contains("val detailNavController = rememberNavController()") }
        assertTrue("MainContainerRoute 里找不到详情宿主控制器的创建", controllerLine >= 0)

        val branchLine = lines.indexOfFirst { it.contains("if (widthClass == WindowWidthClass.Compact)") }
        assertTrue("MainContainerRoute 里找不到宽度分级分支", branchLine >= 0)

        assertTrue(
            "详情宿主控制器必须在宽度分级分支之前创建（当前第 ${controllerLine + 1} 行 vs 分支第 ${branchLine + 1} 行）",
            controllerLine < branchLine,
        )

        val controllerIndent = indentOf(lines[controllerLine])
        val branchIndent = indentOf(lines[branchLine])
        assertTrue(
            "详情宿主控制器不能写在宽度分级分支内部（控制器缩进 $controllerIndent，分支缩进 $branchIndent）",
            controllerIndent <= branchIndent,
        )
    }

    @Test
    fun `the wide shell and the detail host never create their own nav controller`() {
        for (path in listOf(
            "app/src/main/java/com/maodouchat/ui/navigation/AdaptiveShell.kt",
            "app/src/main/java/com/maodouchat/ui/navigation/TwoPaneDetailHost.kt",
        )) {
            // 只看代码行：KDoc 里提到 rememberNavController() 是「谁该创建它」的说明，不是调用。
            val source = sourceLines(path)
                .filterNot { it.trimStart().startsWith("*") || it.trimStart().startsWith("//") }
                .joinToString("\n")
            assertTrue(
                "$path 里出现了 rememberNavController()——详情宿主控制器必须由调用方长期持有",
                !source.contains("rememberNavController()"),
            )
        }
    }

    @Test
    fun `the top level nav host is not composed inside the width class branch`() {
        val mainContainer = sourceLines(
            "app/src/main/java/com/maodouchat/ui/navigation/MainContainerRoute.kt",
        ).joinToString("\n")
        assertTrue(
            "MainContainerRoute 不该自己画顶层 NavHost（它在 NavGraph 里，宽度分级切换不得重建它）",
            !mainContainer.contains("NavHost("),
        )
    }

    private fun indentOf(line: String): Int = line.takeWhile { it == ' ' }.length

    private fun sourceLines(relativePath: String): List<String> {
        val file = File(repoRoot(), relativePath)
        assertTrue("找不到源文件 $relativePath（仓库根 ${repoRoot()}）", file.isFile)
        return file.readLines()
    }

    private fun repoRoot(): File {
        var dir: File? = File("").absoluteFile
        while (dir != null && !(File(dir, "settings.gradle.kts").isFile && File(dir, "app").isDirectory)) {
            dir = dir.parentFile
        }
        return requireNotNull(dir) { "找不到仓库根（从 ${File("").absoluteFile} 向上）" }
    }
}
