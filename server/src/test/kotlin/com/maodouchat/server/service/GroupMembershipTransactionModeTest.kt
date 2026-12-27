package com.maodouchat.server.service

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * 守卫群成员 / 群禁言 / 群审计簇的事务模式：
 * 6 个文件全部公开入口必须为 `suspend fun` + `serverTransaction {`，阻塞版 `transaction {` 归零；
 * `GroupMembershipService` 必须通过 `mutateLockedInTx` 与 `*InTx` 助手在单事务内持锁完成，
 * 不得嵌套调用独立 `serverTransaction`；`lockChat` 不得再作为独立事务暴露。
 */
class GroupMembershipTransactionModeTest {

    @Test
    fun `every group membership moderation and audit entry uses a suspended IO transaction`() {
        val targets = listOf(
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/service/GroupMembershipService.kt",
                prefixPattern = "suspend fun ",
                functions = listOf("addMembers", "addOwnedBot", "removeMember", "updateRole", "transferOwnership"),
                expectedServerTransactions = 5,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/GroupMemberAdditions.kt",
                prefixPattern = "suspend fun GroupMembershipRepository\\.",
                functions = listOf("addMembers", "addOwnedBot"),
                expectedServerTransactions = 2,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/GroupMemberAdministration.kt",
                prefixPattern = "suspend fun GroupMembershipRepository\\.",
                functions = listOf("removeMember", "updateRole", "transferOwnership"),
                expectedServerTransactions = 3,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/GroupMembershipReads.kt",
                prefixPattern = "suspend fun GroupMembershipRepository\\.",
                functions = listOf("memberRevision"),
                expectedServerTransactions = 1,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/GroupModerationRepository.kt",
                prefixPattern = "suspend fun ",
                functions = listOf("updateMemberMute", "updateMembersMute"),
                expectedServerTransactions = 2,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/GroupAuditRepository.kt",
                prefixPattern = "suspend fun ",
                functions = listOf("purgeOlderThan", "list"),
                expectedServerTransactions = 2,
            ),
        )

        var totalSuspended = 0
        targets.forEach { target ->
            val source = locate(target.relative).readText()
            val missingSuspend = target.functions.filterNot { name ->
                Regex("""${target.prefixPattern}$name\(""").containsMatchIn(source)
            }
            assertEquals(emptyList(), missingSuspend, "${target.relative} 缺少 suspend fun：$missingSuspend")
            assertEquals(
                0,
                BLOCKING_TRANSACTION.findAll(source).count(),
                "${target.relative} 不得再使用阻塞版 transaction {",
            )
            val suspendedCount = SUSPENDED_IO_TRANSACTION.findAll(source).count()
            assertEquals(
                target.expectedServerTransactions,
                suspendedCount,
                "${target.relative} 的 serverTransaction { 数量不符",
            )
            totalSuspended += suspendedCount
        }
        assertEquals(15, totalSuspended, "群成员/禁言/审计簇应共含 15 处 serverTransaction {")
    }

    @Test
    fun `membership service keeps lock snapshot mutation and revision read inside one transaction`() {
        val serviceSource = locate("src/main/kotlin/com/maodouchat/server/service/GroupMembershipService.kt").readText()
        val readsSource = locate("src/main/kotlin/com/maodouchat/server/repository/GroupMembershipReads.kt").readText()

        val requiredInTxCalls = listOf(
            "mutateLockedInTx(",
            "membershipRepository.lockChatInTx(",
            "membershipRepository.participantIds(",
            "membershipRepository.memberRevisionInTx(",
            "membershipRepository.addMembersInTx(",
            "membershipRepository.addOwnedBotInTx(",
            "membershipRepository.removeMemberInTx(",
            "membershipRepository.updateRoleInTx(",
            "membershipRepository.transferOwnershipInTx(",
        )
        requiredInTxCalls.forEach { snippet ->
            assertTrue(serviceSource.contains(snippet), "GroupMembershipService 应调用 $snippet")
        }

        val forbiddenNestedCalls = listOf(
            "membershipRepository.lockChat(",
            "membershipRepository.memberRevision(",
            "membershipRepository.addMembers(",
            "membershipRepository.addOwnedBot(",
            "membershipRepository.removeMember(",
            "membershipRepository.updateRole(",
            "membershipRepository.transferOwnership(",
        )
        forbiddenNestedCalls.forEach { snippet ->
            assertFalse(serviceSource.contains(snippet), "GroupMembershipService 不得嵌套调用 $snippet")
        }

        assertTrue(readsSource.contains("internal fun GroupMembershipRepository.lockChatInTx("))
        assertFalse(readsSource.contains("fun GroupMembershipRepository.lockChat("))
    }

    private data class TargetSpec(
        val relative: String,
        val prefixPattern: String,
        val functions: List<String>,
        val expectedServerTransactions: Int,
    )

    private fun locate(relative: String): File {
        val candidates = listOf(File(relative), File("server", relative))
        return candidates.firstOrNull { candidate -> candidate.isFile }
            ?: fail("找不到源码文件 $relative，尝试路径：${candidates.map { candidate -> candidate.absolutePath }}")
    }

    private companion object {
        val BLOCKING_TRANSACTION = Regex("""(?<![A-Za-z0-9_])transaction\s*(?:\([^)]*\))?\s*\{""")
        val SUSPENDED_IO_TRANSACTION = Regex("""\bserverTransaction\s*\{""")
    }
}
