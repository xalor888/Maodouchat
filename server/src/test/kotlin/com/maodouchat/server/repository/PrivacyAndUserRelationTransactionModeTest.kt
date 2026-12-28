package com.maodouchat.server.repository

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

class PrivacyAndUserRelationTransactionModeTest {

    @Test
    fun `privacy presence friendships restrictions and bulk user files use suspend serverTransaction`() {
        val targets = listOf(
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/UserRepositoryPresence.kt",
                entries = listOf(
                    """suspend\s+fun\s+UserRepository\.shouldBroadcastOnline\(""",
                    """suspend\s+fun\s+UserRepository\.shouldShowOnlineTo\(""",
                    """suspend\s+fun\s+UserRepository\.onlineVisibleViewerIds\(""",
                    """suspend\s+fun\s+UserRepository\.setOnline\(""",
                ),
                expectedServerTransactions = 4,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/Friendships.kt",
                entries = listOf(
                    """suspend\s+fun\s+FriendRepository\.listFriends\(""",
                    """suspend\s+fun\s+FriendRepository\.removeFriend\(""",
                    """suspend\s+fun\s+FriendRepository\.areFriends\(""",
                ),
                expectedServerTransactions = 3,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/service/PrivacyService.kt",
                entries = listOf(
                    """suspend\s+fun\s+getPrivacy\(""",
                    """suspend\s+fun\s+updatePrivacyWithTransitions\(""",
                ),
                expectedServerTransactions = 2,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/UserRestrictionApply.kt",
                entries = listOf(
                    """private\s+suspend\s+fun\s+UserRepository\.applyTimedRestriction\(""",
                    """suspend\s+fun\s+UserRepository\.applyUserSuspension\(""",
                    """suspend\s+fun\s+UserRepository\.applyUserPostRestriction\(""",
                    """suspend\s+fun\s+UserRepository\.applyUserMessageRestriction\(""",
                ),
                expectedServerTransactions = 1,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/UserRestrictionQueries.kt",
                entries = listOf(
                    """internal\s+fun\s+UserRepository\.isModeratorInTx\(""",
                    """suspend\s+fun\s+UserRepository\.isModerator\(""",
                    """suspend\s+fun\s+UserRepository\.getMessageRestrictionUntil\(""",
                    """suspend\s+fun\s+UserRepository\.getPostRestrictionUntil\(""",
                    """suspend\s+fun\s+UserRepository\.getSuspendedUntil\(""",
                    """internal\s+fun\s+UserRepository\.applyModerationRestrictionInTx\(""",
                    """suspend\s+fun\s+UserRepository\.applyModerationRestriction\(""",
                    """internal\s+suspend\s+fun\s+UserRepository\.getRestrictionUntil\(""",
                ),
                expectedServerTransactions = 3,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/UserModeratorAdmin.kt",
                entries = listOf(
                    """suspend\s+fun\s+UserRepository\.setModerator\(""",
                    """suspend\s+fun\s+UserRepository\.disableTotp\(""",
                ),
                expectedServerTransactions = 2,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/UserBulkDisposition.kt",
                entries = listOf(
                    """suspend\s+fun\s+UserRepository\.applyBulkDisposition\(""",
                ),
                expectedServerTransactions = 1,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/UserBulkUserSettings.kt",
                entries = listOf(
                    """suspend\s+fun\s+UserRepository\.applyBulkUserSettings\(""",
                ),
                expectedServerTransactions = 1,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/UserBulkTotp.kt",
                entries = listOf(
                    """suspend\s+fun\s+UserRepository\.applyBulkDisableTotp\(""",
                    """internal\s+fun\s+activeUserIdsInTx\(""",
                    """internal\s+fun\s+UserRepository\.shouldSkipBulk\(""",
                ),
                expectedServerTransactions = 1,
            ),
        )

        targets.forEach { target ->
            val source = locate(target.relative).readText()
            target.entries.forEach { pattern ->
                assertTrue(
                    Regex(pattern).containsMatchIn(source),
                    "${target.relative} missing declaration matching: $pattern",
                )
            }
            assertEquals(
                0,
                BLOCKING_TRANSACTION.findAll(source).count(),
                "${target.relative} must not use blocking transaction",
            )
            assertFalse(
                RETURN_AT_TRANSACTION.containsMatchIn(source),
                "${target.relative} must not contain return@transaction",
            )
            assertEquals(
                target.expectedServerTransactions,
                SUSPENDED_IO_TRANSACTION.findAll(source).count(),
                "${target.relative} serverTransaction count mismatch",
            )
        }
    }

    @Test
    fun `cluster eliminates duplicated helpers and keeps facade and report callbacks non-nested`() {
        val userRepo = locate("src/main/kotlin/com/maodouchat/server/repository/UserRepository.kt").readText()
        assertTrue(Regex("""suspend\s+fun\s+onlineVisibleToViewer\(""").containsMatchIn(userRepo))

        val userQueries = locate("src/main/kotlin/com/maodouchat/server/repository/UserRepositoryQueries.kt").readText()
        assertTrue(userQueries.contains("resolvePresenceVisibilityForRowInTx("))

        val friendships = locate("src/main/kotlin/com/maodouchat/server/repository/Friendships.kt").readText()
        assertTrue(friendships.contains("blockedPeerIds(userId)"))
        assertFalse(friendships.contains("BlockedUsers"))

        val privacyService = locate("src/main/kotlin/com/maodouchat/server/service/PrivacyService.kt").readText()
        assertTrue(privacyService.contains("UserRepository.normalizeOnlineVisibility("))
        assertFalse(Regex("""private\s+fun\s+normalizeOnlineVisibility\(""").containsMatchIn(privacyService))

        val privacyDelegates = locate("src/main/kotlin/com/maodouchat/server/repository/UserRepositoryPrivacy.kt").readText()
        listOf("getPrivacy", "updatePrivacyWithTransitions", "getPresenceExceptions", "replacePresenceExceptions").forEach { name ->
            assertTrue(Regex("""suspend\s+fun\s+UserRepository\.$name\(""").containsMatchIn(privacyDelegates))
        }

        val moderatorAdmin = locate("src/main/kotlin/com/maodouchat/server/repository/UserModeratorAdmin.kt").readText()
        assertTrue(moderatorAdmin.contains("insertModerationAuditInTx("))
        assertFalse(moderatorAdmin.contains("ModerationAuditLog.insert"))
        assertFalse(moderatorAdmin.contains("com.maodouchat.server.service.disableTotp"))

        val bulkDisposition = locate("src/main/kotlin/com/maodouchat/server/repository/UserBulkDisposition.kt").readText()
        assertTrue(bulkDisposition.contains("shouldSkipBulk("))
        assertTrue(bulkDisposition.contains("insertModerationAuditInTx("))
        assertFalse(bulkDisposition.contains("ModerationAuditLog.insert"))

        val bulkUserSettings = locate("src/main/kotlin/com/maodouchat/server/repository/UserBulkUserSettings.kt").readText()
        assertTrue(bulkUserSettings.contains("activeUserIdsInTx("))
        assertTrue(bulkUserSettings.contains("shouldSkipBulk("))

        val bulkTotp = locate("src/main/kotlin/com/maodouchat/server/repository/UserBulkTotp.kt").readText()
        assertTrue(bulkTotp.contains("activeUserIdsInTx("))

        val dispositionService = locate("src/main/kotlin/com/maodouchat/server/service/UserDispositionService.kt").readText()
        listOf(
            "suspend",
            "restrictPosts",
            "restrictMessages",
            "bulkExtend",
            "bulkSet",
            "bulkClear",
            "bulkSetUserSettings",
            "bulkDisableTotp",
        ).forEach { name ->
            assertTrue(Regex("""suspend\s+fun\s+$name\(""").containsMatchIn(dispositionService))
        }
        assertTrue(dispositionService.contains("resolveDispositionDays("))

        val adminIdentity = locate("src/main/kotlin/com/maodouchat/server/service/AdminIdentity.kt").readText()
        assertTrue(Regex("""suspend\s+fun\s+resolve\(""").containsMatchIn(adminIdentity))
        assertTrue(Regex("""internal\s+fun\s+resolveInTx\(""").containsMatchIn(adminIdentity))

        val routingHelpers = locate("src/main/kotlin/com/maodouchat/server/plugins/RoutingHelpers.kt").readText()
        assertTrue(Regex("""internal\s+suspend\s+fun\s+hasContentModerationAccess\(""").containsMatchIn(routingHelpers))
        assertTrue(Regex("""internal\s+fun\s+hasContentModerationAccessInTx\(""").containsMatchIn(routingHelpers))

        val moderatorAction = locate("src/main/kotlin/com/maodouchat/server/plugins/ModeratorReviewActionRoutes.kt").readText()
        assertTrue(moderatorAction.contains("hasContentModerationAccessInTx(userRepo, targetUserId)"))
        assertTrue(moderatorAction.contains("userRepo.applyModerationRestrictionInTx(targetUserId, action) != null"))
        assertFalse(moderatorAction.contains("userRepo.applyModerationRestriction("))

        val adminAction = locate("src/main/kotlin/com/maodouchat/server/plugins/admin/routes/AdminReportActionRoutes.kt").readText()
        assertTrue(adminAction.contains("userRepo.applyModerationRestrictionInTx(targetUserId, action) != null"))
        assertFalse(adminAction.contains("userRepo.applyModerationRestriction("))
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
        val SUSPENDED_IO_TRANSACTION = Regex("""\bserverTransaction\s*\{""")
        val RETURN_AT_TRANSACTION = Regex("""return@transaction\b""")
    }
}
