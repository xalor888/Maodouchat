package com.maodouchat.ui.screen.chatdetail

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class ChatdetailDialogMochiRatchetTest {
    // 口径：本批 10 个文件内的 MaodouDialog( 调用点总数。
    // 各文件实测：ChatSettings=3、ComposerTiming=2、ForwardPicker=1、MessageActions=1、
    // MessageDialogs=4、ReminderList=1、Schedule=2、SendPreviews=2、MediaCenter=1、GroupDetail=7，合计 24。
    private val mochiDialogCallCount = 24

    @Test
    fun `remaining non-ai chat detail dialogs use maodou dialog`() {
        val chatDetailRoot = sequenceOf(
            File("src/main/java/com/maodouchat/ui/screen/chatdetail"),
            File("app/src/main/java/com/maodouchat/ui/screen/chatdetail"),
        ).first { it.isDirectory }

        val targetFiles = listOf(
            "ChatDetailChatSettingsDialogs.kt",
            "ChatDetailComposerTimingDialogs.kt",
            "ChatDetailForwardPicker.kt",
            "ChatDetailMessageActionsDialog.kt",
            "ChatDetailMessageDialogs.kt",
            "ChatDetailReminderListDialog.kt",
            "ChatDetailScheduleDialogs.kt",
            "ChatDetailSendPreviews.kt",
            "MediaCenterCategoryContent.kt",
            "group/GroupDetailDialogs.kt",
        ).map { File(chatDetailRoot, it) }

        val sources = targetFiles.associateWith { it.readText() }
        val alertDialogCallCount = sources.values.sumOf { source ->
            Regex("\\bAlertDialog\\s*\\(").findAll(source).count()
        }
        val alertDialogImportCount = sources.values.sumOf { source ->
            Regex("^import\\s+androidx\\.compose\\.material3\\.AlertDialog\\s*$", RegexOption.MULTILINE)
                .findAll(source).count()
        }
        val maodouDialogCallCount = sources.values.sumOf { source ->
            Regex("\\bMaodouDialog\\s*\\(").findAll(source).count()
        }

        assertEquals(0, alertDialogCallCount)
        assertEquals(0, alertDialogImportCount)
        assertEquals(mochiDialogCallCount, maodouDialogCallCount)
    }
}
