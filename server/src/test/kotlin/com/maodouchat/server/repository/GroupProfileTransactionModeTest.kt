package com.maodouchat.server.repository

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

class GroupProfileTransactionModeTest {

    @Test
    fun `group profile cluster uses suspend serverTransaction without blocking transactions`() {
        val targets = listOf(
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/GroupProfileAdminFields.kt",
                entries = listOf(
                    """suspend\s+fun\s+GroupProfileRepository\.updateName\(""",
                    """suspend\s+fun\s+GroupProfileRepository\.updateAnnouncement\(""",
                    """suspend\s+fun\s+GroupProfileRepository\.updateMemberLimit\(""",
                    """internal\s+suspend\s+fun\s+GroupProfileRepository\.updateAdminField\(""",
                ),
                expectedServerTransactions = 1,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/GroupProfileAvatar.kt",
                entries = listOf(
                    """suspend\s+fun\s+GroupProfileRepository\.updateAvatar\(""",
                    """suspend\s+fun\s+GroupProfileRepository\.clearAvatar\(""",
                    """internal\s+suspend\s+fun\s+GroupProfileRepository\.mutateAvatar\(""",
                ),
                expectedServerTransactions = 1,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/GroupProfileMembers.kt",
                entries = listOf(
                    """suspend\s+fun\s+GroupProfileRepository\.updateMemberTitle\(""",
                    """suspend\s+fun\s+GroupProfileRepository\.updateOwnNickname\(""",
                ),
                expectedServerTransactions = 2,
            ),
        )

        var totalSuspended = 0
        targets.forEach { target ->
            val source = locate(target.relative).readText()
            target.entries.forEach { pattern ->
                assertTrue(
                    Regex(pattern).containsMatchIn(source),
                    "${target.relative} missing suspend entry matching: $pattern",
                )
            }
            assertEquals(
                0,
                BLOCKING_TRANSACTION.findAll(source).count(),
                "${target.relative} must not use blocking transaction",
            )
            assertFalse(
                BLOCKING_SERIALIZATION_RETRY.containsMatchIn(source),
                "${target.relative} must not use blocking withSerializationRetry",
            )
            assertFalse(
                RETURN_AT_TRANSACTION.containsMatchIn(source),
                "${target.relative} must not contain return@transaction",
            )
            val suspendedCount = SUSPENDED_IO_TRANSACTION.findAll(source).count()
            assertEquals(
                target.expectedServerTransactions,
                suspendedCount,
                "${target.relative} serverTransaction count mismatch",
            )
            totalSuspended += suspendedCount
        }
        assertEquals(4, totalSuspended, "GroupProfile cluster must contain 4 serverTransaction blocks")
    }

    @Test
    fun `bot chat profile write table uses suspend apply callback`() {
        val source = locate("src/main/kotlin/com/maodouchat/server/plugins/bot/table/BotChatProfileWriteTable.kt").readText()
        assertTrue(
            source.contains("val apply: suspend (GroupProfileRepository, String, String, String) -> GroupMemberMutationResult,"),
            "BotChatProfileWriteSpec.apply must be suspend",
        )
        assertEquals(0, BLOCKING_TRANSACTION.findAll(source).count())
        assertEquals(0, SUSPENDED_IO_TRANSACTION.findAll(source).count())
    }

    @Test
    fun `lock ordering and bot deliverability revalidation stay preserved`() {
        val adminFields = locate("src/main/kotlin/com/maodouchat/server/repository/GroupProfileAdminFields.kt").readText()
        val adminBlock = adminFields.substringAfter("internal suspend fun GroupProfileRepository.updateAdminField(")
        val adminBotCheck = adminBlock.indexOf("BotRepository.isBotDeliverableInTx(")
        val adminLock = adminBlock.indexOf("GroupMutationTransaction.lockForAdmin(")
        val adminUpdate = adminBlock.indexOf("Chats.update(")
        assertTrue(adminBotCheck in 0 until adminLock, "updateAdminField must check bot deliverability before locking chat")
        assertTrue(adminLock in 0 until adminUpdate, "updateAdminField must lock chat before updating Chats")

        val avatar = locate("src/main/kotlin/com/maodouchat/server/repository/GroupProfileAvatar.kt").readText()
        val avatarBlock = avatar.substringAfter("internal suspend fun GroupProfileRepository.mutateAvatar(")
        val avatarBotCheck = avatarBlock.indexOf("BotRepository.isBotDeliverableInTx(")
        val avatarLock = avatarBlock.indexOf("GroupMutationTransaction.lockForAdmin(")
        val avatarUpdate = avatarBlock.indexOf("Chats.update(")
        assertTrue(avatarBotCheck in 0 until avatarLock, "mutateAvatar must check bot deliverability before locking chat")
        assertTrue(avatarLock in 0 until avatarUpdate, "mutateAvatar must lock chat before updating Chats")

        val members = locate("src/main/kotlin/com/maodouchat/server/repository/GroupProfileMembers.kt").readText()
        val titleBlock = members.substringAfter("suspend fun GroupProfileRepository.updateMemberTitle(")
            .substringBefore("suspend fun GroupProfileRepository.updateOwnNickname(")
        val titleLock = titleBlock.indexOf("GroupMutationTransaction.lockForAdmin(")
        val titleRead = titleBlock.indexOf("ChatParticipants.selectAll()")
        val titleUpdate = titleBlock.indexOf("ChatParticipants.update(")
        assertTrue(titleLock in 0 until titleRead, "updateMemberTitle must lock chat before reading participants")
        assertTrue(titleRead in 0 until titleUpdate, "updateMemberTitle must validate roles before updating title")

        val nicknameBlock = members.substringAfter("suspend fun GroupProfileRepository.updateOwnNickname(")
        val nicknameLock = nicknameBlock.indexOf("Chats.selectAll().where { Chats.id eq chatId }.forUpdate()")
        val nicknameUpdate = nicknameBlock.indexOf("ChatParticipants.update(")
        assertTrue(nicknameLock in 0 until nicknameUpdate, "updateOwnNickname must lock chat before updating nickname")
    }

    @Test
    fun `group profile route callers do not open blocking transactions`() {
        listOf(
            "src/main/kotlin/com/maodouchat/server/plugins/group/GroupAdminProfileTextRoutes.kt",
            "src/main/kotlin/com/maodouchat/server/plugins/group/GroupAdminProfileAvatarRoutes.kt",
            "src/main/kotlin/com/maodouchat/server/plugins/group/GroupAdminMemberLimitRoutes.kt",
            "src/main/kotlin/com/maodouchat/server/plugins/group/GroupAdminMembershipNicknameRoutes.kt",
            "src/main/kotlin/com/maodouchat/server/plugins/bot/table/BotChatAvatarTable.kt",
        ).forEach { relative ->
            val source = locate(relative).readText()
            assertEquals(
                0,
                BLOCKING_TRANSACTION.findAll(source).count(),
                "$relative must not open blocking transactions",
            )
        }
    }

    private data class TargetSpec(
        val relative: String,
        val entries: List<String>,
        val expectedServerTransactions: Int,
    )

    private fun locate(relative: String): File {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null) {
            File(dir, relative).takeIf { file -> file.isFile }?.let { file -> return file }
            File(dir, "server/$relative").takeIf { file -> file.isFile }?.let { file -> return file }
            dir = dir.parentFile
        }
        fail("Source file not found: $relative (user.dir=${System.getProperty("user.dir")})")
    }

    private companion object {
        val BLOCKING_TRANSACTION = Regex("""(?<![A-Za-z0-9_])transaction\s*(?:\([^)]*\))?\s*\{""")
        val BLOCKING_SERIALIZATION_RETRY = Regex("""\bwithSerializationRetry\s*(?:\([^)]*\))?\s*\{""")
        val SUSPENDED_IO_TRANSACTION = Regex("""\bserverTransaction\s*\{""")
        val RETURN_AT_TRANSACTION = Regex("""return@transaction\b""")
    }
}
