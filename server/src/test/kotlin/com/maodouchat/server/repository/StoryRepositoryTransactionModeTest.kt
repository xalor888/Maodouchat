package com.maodouchat.server.repository

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

class StoryRepositoryTransactionModeTest {

    @Test
    fun `story repository cluster uses suspend serverTransaction without blocking transactions`() {
        val targets = listOf(
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/StoryRepository.kt",
                entries = listOf(
                    """suspend\s+fun\s+listVisibleStories\(""",
                    """suspend\s+fun\s+uploadStoryImage\(""",
                    """suspend\s+fun\s+deleteUnclaimedStoryImage\(""",
                    """suspend\s+fun\s+resolveViewableImageStory\(""",
                    """suspend\s+fun\s+uploadStoryVoice\(""",
                    """suspend\s+fun\s+deleteUnclaimedStoryVoice\(""",
                    """suspend\s+fun\s+resolveViewableVoiceStory\(""",
                    """suspend\s+fun\s+uploadStoryVideo\(""",
                    """suspend\s+fun\s+deleteUnclaimedStoryVideo\(""",
                    """suspend\s+fun\s+resolveViewableVideoStory\(""",
                    """suspend\s+fun\s+createStory\(""",
                    """suspend\s+fun\s+updatePrivacy\(""",
                    """suspend\s+fun\s+deleteStory\(""",
                    """suspend\s+fun\s+getStoryAuthorId\(""",
                    """internal\s+fun\s+deleteStoryForModerationInTx\(""",
                    """internal\s+suspend\s+fun\s+cleanupDeletedStoryMedia\(""",
                    """suspend\s+fun\s+markViewed\(""",
                    """suspend\s+fun\s+listStoryViewers\(""",
                    """suspend\s+fun\s+setReaction\(""",
                    """suspend\s+fun\s+removeReaction\(""",
                    """suspend\s+fun\s+getCloseFriends\(""",
                    """suspend\s+fun\s+replaceCloseFriends\(""",
                    """suspend\s+fun\s+purgeExpiredStories\(""",
                    """suspend\s+fun\s+deleteStaleUnreferencedImages\(""",
                    """suspend\s+fun\s+deleteStaleUnreferencedVoices\(""",
                    """suspend\s+fun\s+deleteStaleUnreferencedVideos\(""",
                ),
                expectedServerTransactions = 0,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/StoryRepositoryModels.kt",
                entries = listOf(
                    """data\s+class\s+StoryBroadcastAudience\(""",
                    """sealed\s+interface\s+StoryError\b""",
                ),
                expectedServerTransactions = 0,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/StoryRepositorySupport.kt",
                entries = listOf(
                    """internal\s+fun\s+ResultRow\.toStoryItemResponse\(""",
                    """internal\s+fun\s+loadOwnStoryEngagementCountsInTx\(""",
                    """internal\s+fun\s+validateViewableStoryInTx\(""",
                    """internal\s+fun\s+isViewerAllowedForStoryRowInTx\(""",
                    """internal\s+fun\s+loadCloseFriendIdsInTx\(""",
                    """internal\s+fun\s+canViewStory\(""",
                ),
                expectedServerTransactions = 0,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/StoryQueries.kt",
                entries = listOf("""internal\s+suspend\s+fun\s+StoryRepository\.listVisibleStoriesImpl\("""),
                expectedServerTransactions = 1,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/StoryImages.kt",
                entries = listOf(
                    """internal\s+suspend\s+fun\s+StoryRepository\.uploadStoryImageImpl\(""",
                    """internal\s+suspend\s+fun\s+StoryRepository\.deleteUnclaimedStoryImageImpl\(""",
                    """internal\s+suspend\s+fun\s+StoryRepository\.resolveViewableImageStoryImpl\(""",
                ),
                expectedServerTransactions = 3,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/StoryVoices.kt",
                entries = listOf(
                    """internal\s+suspend\s+fun\s+StoryRepository\.uploadStoryVoiceImpl\(""",
                    """internal\s+suspend\s+fun\s+StoryRepository\.deleteUnclaimedStoryVoiceImpl\(""",
                    """internal\s+suspend\s+fun\s+StoryRepository\.resolveViewableVoiceStoryImpl\(""",
                ),
                expectedServerTransactions = 3,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/StoryVideos.kt",
                entries = listOf(
                    """internal\s+suspend\s+fun\s+StoryRepository\.uploadStoryVideoImpl\(""",
                    """internal\s+suspend\s+fun\s+StoryRepository\.deleteUnclaimedStoryVideoImpl\(""",
                    """internal\s+suspend\s+fun\s+StoryRepository\.resolveViewableVideoStoryImpl\(""",
                ),
                expectedServerTransactions = 3,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/StoryLifecycle.kt",
                entries = listOf(
                    """internal\s+suspend\s+fun\s+StoryRepository\.createStoryImpl\(""",
                    """internal\s+suspend\s+fun\s+StoryRepository\.updatePrivacyImpl\(""",
                    """internal\s+suspend\s+fun\s+StoryRepository\.deleteStoryImpl\(""",
                ),
                expectedServerTransactions = 3,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/StoryModeration.kt",
                entries = listOf(
                    """internal\s+suspend\s+fun\s+StoryRepository\.getStoryAuthorIdImpl\(""",
                    """internal\s+fun\s+StoryRepository\.deleteStoryForModerationInTxImpl\(""",
                    """internal\s+suspend\s+fun\s+StoryRepository\.cleanupDeletedStoryMediaImpl\(""",
                ),
                expectedServerTransactions = 1,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/StoryInteractions.kt",
                entries = listOf(
                    """internal\s+suspend\s+fun\s+StoryRepository\.markViewedImpl\(""",
                    """internal\s+suspend\s+fun\s+StoryRepository\.listStoryViewersImpl\(""",
                    """internal\s+suspend\s+fun\s+StoryRepository\.setReactionImpl\(""",
                    """private\s+suspend\s+fun\s+setReactionOnce\(""",
                    """internal\s+suspend\s+fun\s+StoryRepository\.removeReactionImpl\(""",
                ),
                expectedServerTransactions = 5,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/StoryCloseFriends.kt",
                entries = listOf(
                    """internal\s+suspend\s+fun\s+StoryRepository\.getCloseFriendsImpl\(""",
                    """internal\s+suspend\s+fun\s+StoryRepository\.replaceCloseFriendsImpl\(""",
                ),
                expectedServerTransactions = 2,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/StoryCleanup.kt",
                entries = listOf(
                    """internal\s+suspend\s+fun\s+StoryRepository\.purgeExpiredStoriesImpl\(""",
                    """internal\s+suspend\s+fun\s+StoryRepository\.deleteStaleUnreferencedImagesImpl\(""",
                    """internal\s+suspend\s+fun\s+StoryRepository\.deleteStaleUnreferencedVoicesImpl\(""",
                    """internal\s+suspend\s+fun\s+StoryRepository\.deleteStaleUnreferencedVideosImpl\(""",
                ),
                expectedServerTransactions = 4,
            ),
        )

        var totalSuspended = 0
        var mutexDeclarations = 0
        targets.forEach { target ->
            val source = locate(target.relative).readText()
            target.entries.forEach { pattern ->
                assertTrue(
                    Regex(pattern).containsMatchIn(source),
                    "${target.relative} missing entry matching: $pattern",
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
            mutexDeclarations += MUTEX_DECLARATION.findAll(source).count()
        }
        assertEquals(25, totalSuspended, "StoryRepository cluster must contain 25 serverTransaction blocks")
        assertEquals(1, mutexDeclarations, "StoryRepository cluster must share a single storyImageLock Mutex")
    }

    @Test
    fun `facade stays pure and in-tx helpers remain non-suspend with preserved lock and delete order`() {
        val facade = locate("src/main/kotlin/com/maodouchat/server/repository/StoryRepository.kt").readText()
        assertFalse(facade.contains("org.jetbrains.exposed"), "StoryRepository facade must not import Exposed")
        assertTrue(facade.contains("internal val storyImageLock = Mutex()"), "Facade must own shared storyImageLock")

        val support = locate("src/main/kotlin/com/maodouchat/server/repository/StoryRepositorySupport.kt").readText()
        assertFalse(support.contains("storyImageLock"), "Support helpers must not acquire storyImageLock")
        listOf(
            "loadOwnStoryEngagementCountsInTx",
            "validateViewableStoryInTx",
            "isViewerAllowedForStoryRowInTx",
            "loadCloseFriendIdsInTx",
        ).forEach { helper ->
            assertTrue(support.contains("internal fun $helper("), "Missing non-suspend helper: $helper")
            assertFalse(support.contains("suspend fun $helper("), "In-tx helper must not be suspend: $helper")
        }

        val images = locate("src/main/kotlin/com/maodouchat/server/repository/StoryImages.kt").readText()
        val uploadFn = images.substringAfter("internal suspend fun StoryRepository.uploadStoryImageImpl(")
            .substringBefore("internal suspend fun StoryRepository.deleteUnclaimedStoryImageImpl(")
        assertOrder(uploadFn, "decodeValidatedStoryImage", "storyImageLock.withLock", "uploadStoryImageImpl")
        assertOrder(uploadFn, "storyImageLock.withLock", "serverTransaction {", "uploadStoryImageImpl")
        assertOrder(uploadFn, ".forUpdate()", "Stories.select(", "uploadStoryImageImpl")
        assertOrder(uploadFn, "if (quotaError != null)", "FileStorageService.saveDecodedStoryImage", "uploadStoryImageImpl")
        assertTrue(uploadFn.contains("if (!consumed) decoded.flush()"), "uploadStoryImageImpl must flush unused decoded image")

        val deleteUnclaimedFn = images.substringAfter("internal suspend fun StoryRepository.deleteUnclaimedStoryImageImpl(")
            .substringBefore("internal suspend fun StoryRepository.resolveViewableImageStoryImpl(")
        assertOrder(deleteUnclaimedFn, "storyImageLock.withLock", "serverTransaction {", "deleteUnclaimedStoryImageImpl")
        assertOrder(deleteUnclaimedFn, ".forUpdate()", "Stories.select(", "deleteUnclaimedStoryImageImpl")
        assertOrder(deleteUnclaimedFn, "return@withLock false", "FileStorageService.deleteStoryImage", "deleteUnclaimedStoryImageImpl")

        val voices = locate("src/main/kotlin/com/maodouchat/server/repository/StoryVoices.kt").readText()
        val uploadVoiceFn = voices.substringAfter("internal suspend fun StoryRepository.uploadStoryVoiceImpl(")
            .substringBefore("internal suspend fun StoryRepository.deleteUnclaimedStoryVoiceImpl(")
        assertOrder(uploadVoiceFn, "decodeValidatedStoryVoice", "storyImageLock.withLock", "uploadStoryVoiceImpl")
        assertOrder(uploadVoiceFn, "storyImageLock.withLock", "serverTransaction {", "uploadStoryVoiceImpl")
        assertOrder(uploadVoiceFn, ".forUpdate()", "Stories.select(", "uploadStoryVoiceImpl")
        assertOrder(uploadVoiceFn, "if (quotaError != null)", "FileStorageService.saveValidatedStoryVoice", "uploadStoryVoiceImpl")

        val deleteUnclaimedVoiceFn = voices.substringAfter("internal suspend fun StoryRepository.deleteUnclaimedStoryVoiceImpl(")
            .substringBefore("internal suspend fun StoryRepository.resolveViewableVoiceStoryImpl(")
        assertOrder(deleteUnclaimedVoiceFn, "storyImageLock.withLock", "serverTransaction {", "deleteUnclaimedStoryVoiceImpl")
        assertOrder(deleteUnclaimedVoiceFn, ".forUpdate()", "Stories.select(", "deleteUnclaimedStoryVoiceImpl")
        assertOrder(deleteUnclaimedVoiceFn, "return@withLock false", "FileStorageService.deleteStoryVoice", "deleteUnclaimedStoryVoiceImpl")

        val videos = locate("src/main/kotlin/com/maodouchat/server/repository/StoryVideos.kt").readText()
        val uploadVideoFn = videos.substringAfter("internal suspend fun StoryRepository.uploadStoryVideoImpl(")
            .substringBefore("internal suspend fun StoryRepository.deleteUnclaimedStoryVideoImpl(")
        assertOrder(uploadVideoFn, "validateStoryVideoFile", "storyImageLock.withLock", "uploadStoryVideoImpl")
        assertOrder(uploadVideoFn, "storyImageLock.withLock", "serverTransaction {", "uploadStoryVideoImpl")
        assertOrder(uploadVideoFn, ".forUpdate()", "Stories.select(", "uploadStoryVideoImpl")
        assertOrder(uploadVideoFn, "if (quotaError != null)", "FileStorageService.moveValidatedStoryVideo", "uploadStoryVideoImpl")
        assertTrue(uploadVideoFn.contains("NonCancellable"), "uploadStoryVideoImpl must delete unconsumed temp file non-cancellably")

        val deleteUnclaimedVideoFn = videos.substringAfter("internal suspend fun StoryRepository.deleteUnclaimedStoryVideoImpl(")
            .substringBefore("internal suspend fun StoryRepository.resolveViewableVideoStoryImpl(")
        assertOrder(deleteUnclaimedVideoFn, "storyImageLock.withLock", "serverTransaction {", "deleteUnclaimedStoryVideoImpl")
        assertOrder(deleteUnclaimedVideoFn, ".forUpdate()", "Stories.select(", "deleteUnclaimedStoryVideoImpl")
        assertOrder(deleteUnclaimedVideoFn, "return@withLock false", "FileStorageService.deleteStoryVideo", "deleteUnclaimedStoryVideoImpl")

        val lifecycle = locate("src/main/kotlin/com/maodouchat/server/repository/StoryLifecycle.kt").readText()
        val createFn = lifecycle.substringAfter("internal suspend fun StoryRepository.createStoryImpl(")
            .substringBefore("internal suspend fun StoryRepository.updatePrivacyImpl(")
        assertTrue(createFn.contains("isUniqueViolation(conflict)"), "createStoryImpl must map unique violations")
        assertOrder(createFn, "resolveOwnedStoryImageMetadata", "storyImageLock.withLock", "createStoryImpl")
        assertOrder(createFn, "resolveOwnedStoryVoiceMetadata", "storyImageLock.withLock", "createStoryImpl")
        assertOrder(createFn, "resolveOwnedStoryVideoMetadata", "storyImageLock.withLock", "createStoryImpl")
        assertOrder(createFn, ".forUpdate()", "Stories.insert", "createStoryImpl")

        val updatePrivacyFn = lifecycle.substringAfter("internal suspend fun StoryRepository.updatePrivacyImpl(")
            .substringBefore("internal suspend fun StoryRepository.deleteStoryImpl(")
        assertOrder(updatePrivacyFn, ".forUpdate()", "Stories.update", "updatePrivacyImpl")

        val deleteFn = lifecycle.substringAfter("internal suspend fun StoryRepository.deleteStoryImpl(")
        assertOrder(deleteFn, "storyImageLock.withLock", "serverTransaction {", "deleteStoryImpl")
        assertOrder(deleteFn, "StoryViews.deleteWhere", "StoryReactions.deleteWhere", "deleteStoryImpl")
        assertOrder(deleteFn, "StoryReactions.deleteWhere", "Stories.deleteWhere", "deleteStoryImpl")
        assertOrder(deleteFn, "Stories.deleteWhere", "FileStorageService.deleteStoryMedia", "deleteStoryImpl")

        val moderation = locate("src/main/kotlin/com/maodouchat/server/repository/StoryModeration.kt").readText()
        val deleteModFn = moderation.substringAfter("internal fun StoryRepository.deleteStoryForModerationInTxImpl(")
            .substringBefore("internal suspend fun StoryRepository.cleanupDeletedStoryMediaImpl(")
        assertFalse(deleteModFn.contains("storyImageLock"), "In-tx moderation delete must not acquire storyImageLock")
        assertOrder(deleteModFn, ".forUpdate()", "StoryViews.deleteWhere", "deleteStoryForModerationInTxImpl")
        assertOrder(deleteModFn, "StoryViews.deleteWhere", "StoryReactions.deleteWhere", "deleteStoryForModerationInTxImpl")
        assertOrder(deleteModFn, "StoryReactions.deleteWhere", "Stories.deleteWhere", "deleteStoryForModerationInTxImpl")
        val cleanupMediaFn = moderation.substringAfter("internal suspend fun StoryRepository.cleanupDeletedStoryMediaImpl(")
        assertOrder(cleanupMediaFn, "storyImageLock.withLock", "FileStorageService.deleteStoryMedia", "cleanupDeletedStoryMediaImpl")

        val interactions = locate("src/main/kotlin/com/maodouchat/server/repository/StoryInteractions.kt").readText()
        val markViewedFn = interactions.substringAfter("internal suspend fun StoryRepository.markViewedImpl(")
            .substringBefore("internal suspend fun StoryRepository.listStoryViewersImpl(")
        assertTrue(markViewedFn.contains("isUniqueViolation(conflict)"), "markViewedImpl must handle unique violations")

        val setReactionRetry = interactions.substringAfter("internal suspend fun StoryRepository.setReactionImpl(")
            .substringBefore("private suspend fun setReactionOnce(")
        assertTrue(setReactionRetry.contains("isUniqueViolation(conflict)"), "setReactionImpl must retry unique violations")
        assertEquals(0, SUSPENDED_IO_TRANSACTION.findAll(setReactionRetry).count())

        val setReactionTx = interactions.substringAfter("private suspend fun setReactionOnce(")
            .substringBefore("internal suspend fun StoryRepository.removeReactionImpl(")
        assertOrder(setReactionTx, ".forUpdate()", "StoryViews.insert", "setReactionOnce")
        assertOrder(setReactionTx, "StoryViews.insert", "StoryReactions.insert", "setReactionOnce")

        val removeReactionFn = interactions.substringAfter("internal suspend fun StoryRepository.removeReactionImpl(")
        assertOrder(removeReactionFn, ".forUpdate()", "StoryReactions.deleteWhere", "removeReactionImpl")

        val closeFriends = locate("src/main/kotlin/com/maodouchat/server/repository/StoryCloseFriends.kt").readText()
        val replaceCloseFriendsFn = closeFriends.substringAfter("internal suspend fun StoryRepository.replaceCloseFriendsImpl(")
        assertOrder(replaceCloseFriendsFn, ".forUpdate()", "StoryCloseFriends.deleteWhere", "replaceCloseFriendsImpl")
        assertOrder(replaceCloseFriendsFn, "StoryCloseFriends.deleteWhere", "StoryCloseFriends.batchInsert", "replaceCloseFriendsImpl")

        val cleanup = locate("src/main/kotlin/com/maodouchat/server/repository/StoryCleanup.kt").readText()
        val purgeFn = cleanup.substringAfter("internal suspend fun StoryRepository.purgeExpiredStoriesImpl(")
            .substringBefore("internal suspend fun StoryRepository.deleteStaleUnreferencedImagesImpl(")
        assertOrder(purgeFn, "storyImageLock.withLock", "serverTransaction {", "purgeExpiredStoriesImpl")
        assertOrder(purgeFn, "StoryViews.deleteWhere", "StoryReactions.deleteWhere", "purgeExpiredStoriesImpl")
        assertOrder(purgeFn, "StoryReactions.deleteWhere", "Stories.deleteWhere", "purgeExpiredStoriesImpl")
        assertOrder(purgeFn, "Stories.deleteWhere", "FileStorageService.deleteStoryMedia", "purgeExpiredStoriesImpl")

        val staleFn = cleanup.substringAfter("internal suspend fun StoryRepository.deleteStaleUnreferencedImagesImpl(")
            .substringBefore("internal suspend fun StoryRepository.deleteStaleUnreferencedVoicesImpl(")
        assertOrder(staleFn, "listStaleStoryImageFiles", "storyImageLock.withLock", "deleteStaleUnreferencedImagesImpl")
        assertOrder(staleFn, "storyImageLock.withLock", "serverTransaction {", "deleteStaleUnreferencedImagesImpl")
        assertOrder(staleFn, "return@withLock false", "FileStorageService.deleteStoryImage", "deleteStaleUnreferencedImagesImpl")

        val staleVoiceFn = cleanup.substringAfter("internal suspend fun StoryRepository.deleteStaleUnreferencedVoicesImpl(")
            .substringBefore("internal suspend fun StoryRepository.deleteStaleUnreferencedVideosImpl(")
        assertOrder(staleVoiceFn, "listStaleStoryVoiceFiles", "storyImageLock.withLock", "deleteStaleUnreferencedVoicesImpl")
        assertOrder(staleVoiceFn, "storyImageLock.withLock", "serverTransaction {", "deleteStaleUnreferencedVoicesImpl")
        assertOrder(staleVoiceFn, "return@withLock false", "FileStorageService.deleteStoryVoice", "deleteStaleUnreferencedVoicesImpl")

        val staleVideoFn = cleanup.substringAfter("internal suspend fun StoryRepository.deleteStaleUnreferencedVideosImpl(")
        assertOrder(staleVideoFn, "listStaleStoryVideoFiles", "storyImageLock.withLock", "deleteStaleUnreferencedVideosImpl")
        assertOrder(staleVideoFn, "storyImageLock.withLock", "serverTransaction {", "deleteStaleUnreferencedVideosImpl")
        assertOrder(staleVideoFn, "return@withLock false", "FileStorageService.deleteStoryVideo", "deleteStaleUnreferencedVideosImpl")
    }

    @Test
    fun `story routes do not open transactions directly`() {
        val routes = locate("src/main/kotlin/com/maodouchat/server/plugins/social/StoryRoutes.kt").readText()
        assertEquals(0, BLOCKING_TRANSACTION.findAll(routes).count())
        assertEquals(0, SUSPENDED_IO_TRANSACTION.findAll(routes).count())
    }

    private fun assertOrder(source: String, first: String, second: String, context: String) {
        val firstIdx = source.indexOf(first)
        val secondIdx = source.indexOf(second)
        assertTrue(firstIdx in 0 until secondIdx, "$context must place '$first' before '$second'")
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
        val MUTEX_DECLARATION = Regex("""\bMutex\s*\(""")
    }
}
