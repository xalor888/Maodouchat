package com.maodouchat.ui.screen.chatdetail

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 口径：AI 相关 chatdetail 弹窗的源码棘轮。
 * 8 个文件中 14 个原 `AlertDialog` 调用点 + 3 个既有 `MaodouDialog` 调用点 = 17。
 * `titleContent` 用于复合标题（图标/徽标/副标题）；字符串标题共 4 处。
 */
class ChatdetailAiDialogMochiRatchetTest {

    private val sourceRelativePath = "app/src/main/java/com/maodouchat/ui/screen/chatdetail"

    private val dialogFiles = listOf(
        "AiSummaryConsentResultDialogs.kt",
        "ChatDetailAiAssistantCard.kt",
        "ChatDetailAiDialogs2.kt",
        "ChatDetailAiInsightsDialogs.kt",
        "ChatDetailAiSummaryDialogs.kt",
        "ChatDetailTextAssistDialogs.kt",
        "ChatDetailSafetyCode.kt",
        "ChatDetailSecretGates.kt",
    )

    @Test
    fun `ai dialogs remain on MaodouDialog`() {
        val sources = dialogFiles.map { name -> File(repositoryRoot(), "$sourceRelativePath/$name") }
        assertTrue(sources.all { it.isFile })

        assertEquals(0, sources.sumOf(::countAlertDialogCalls))
        assertEquals(
            0,
            sources.sumOf { source ->
                source.readText().lineSequence().count {
                    it.trimStart().startsWith("import androidx.compose.material3.AlertDialog")
                }
            },
        )
        assertEquals(17, sources.sumOf(::countMaodouDialogCalls))
    }

    private fun repositoryRoot(): File {
        var directory: File? = File(requireNotNull(System.getProperty("user.dir")))
        while (directory != null && !File(directory, "settings.gradle.kts").isFile) {
            directory = directory.parentFile
        }
        return requireNotNull(directory) { "Could not locate repository root" }
    }

    private fun countAlertDialogCalls(source: File): Int =
        source.readText().windowedReader("AlertDialog(".length)
            .count { sequence -> sequence == "AlertDialog(" }

    private fun countMaodouDialogCalls(source: File): Int =
        source.readText().windowedReader("MaodouDialog(".length)
            .count { sequence -> sequence == "MaodouDialog(" }

    private fun String.windowedReader(length: Int): Sequence<String> =
        windowedSequence(length)
}
