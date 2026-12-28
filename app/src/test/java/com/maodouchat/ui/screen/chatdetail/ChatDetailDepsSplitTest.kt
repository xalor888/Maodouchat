package com.maodouchat.ui.screen.chatdetail

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

class ChatDetailDepsSplitTest {

    private val repoRoot: File = run {
        var dir: File? = File("").absoluteFile
        while (dir != null && !File(dir, "settings.gradle.kts").exists()) {
            dir = dir.parentFile
        }
        checkNotNull(dir) { "找不到仓库根（含 settings.gradle.kts）" }
    }

    private val depsDir = File(
        repoRoot,
        "app/src/main/java/com/maodouchat/ui/screen/chatdetail",
    )

    @Test
    fun `chat detail dependencies stay split below four hundred lines`() {
        val files = listOf(
            "ChatDetailDeps.kt",
            "ChatDetailDepsRuntime.kt",
            "ChatDetailDepsMessaging.kt",
            "ChatDetailDepsSession.kt",
            "ChatDetailDepsTransfer.kt",
        )

        files.forEach { name ->
            val file = File(depsDir, name)
            assertTrue(file.isFile, "缺少拆分文件 $name")
            val lines = file.readLines().size
            assertTrue(lines < 400, "$name 为 $lines 行，超过 400 行预算")
        }

        val main = File(depsDir, "ChatDetailDeps.kt").readText()
        listOf("runtime", "transfer", "messaging", "session").forEach { member ->
            assertTrue(
                Regex("""internal val $member: ChatDetailDeps""").containsMatchIn(main),
                "ChatDetailDeps 缺少 $member 分组入口",
            )
        }
    }

    @Test
    fun `moved controllers are exposed as chat detail deps extensions`() {
        val expected = mapOf(
            "ChatDetailDepsRuntime.kt" to listOf(
                "realtimeController",
                "voicePlaybackReporter",
                "messageObservationController",
                "decryptStatus",
            ),
            "ChatDetailDepsMessaging.kt" to listOf(
                "messageMutationController",
                "composerSendController",
                "groupRevisionHandler",
                "scheduledMessageController",
            ),
            "ChatDetailDepsSession.kt" to listOf(
                "identityVerificationController",
                "messageLoadingController",
                "sessionTeardownController",
            ),
            "ChatDetailDepsTransfer.kt" to listOf(
                "chatExportController",
                "fileTransferController",
            ),
        )

        expected.forEach { (fileName, properties) ->
            val source = File(depsDir, fileName).readText()
            properties.forEach { property ->
                assertTrue(
                    Regex("""internal val ChatDetailDeps\.$property\b""").containsMatchIn(source),
                    "$fileName 缺少 ChatDetailDeps.$property 扩展入口",
                )
            }
        }
    }
}
