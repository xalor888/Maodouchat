package com.maodouchat.ui.screen.stories

import com.maodouchat.core.model.UserDto
import com.maodouchat.core.model.ApiException
import com.maodouchat.core.model.ApiFailureKind
import com.maodouchat.data.repository.StoryNetworkRepository
import com.maodouchat.domain.conversation.Story
import com.maodouchat.domain.conversation.StoryBackgroundPreset
import com.maodouchat.domain.conversation.StoryMediaType
import com.maodouchat.domain.conversation.StoryPolicy
import com.maodouchat.domain.conversation.StoryPrivacy
import com.maodouchat.domain.conversation.StoryStoreData
import com.maodouchat.domain.conversation.StoryValidationError
import com.maodouchat.domain.conversation.StoryViewersSnapshot
import com.maodouchat.network.api.StoryApi
import com.maodouchat.network.api.StoryFeedSnapshot
import com.maodouchat.network.api.UploadedStoryImage
import com.maodouchat.network.api.UploadedStoryVideo
import com.maodouchat.network.api.UploadedStoryVoice
import com.maodouchat.util.StoryVideoDraftException
import com.maodouchat.util.StoryVideoLocalMetadata
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class StoryStripActionsTest {

    private val baseTime = 1_700_000_000_000L

    private class FakeStoryApi : StoryApi {
        var onUploadImage: suspend (String) -> Result<UploadedStoryImage> = {
            Result.success(UploadedStoryImage("https://cdn/img.jpg", "img.jpg", 100, 100, 10))
        }
        var onDeleteImage: suspend (String) -> Result<Unit> = { Result.success(Unit) }
        var onUploadVoice: suspend (String, Long) -> Result<UploadedStoryVoice> = { _, d ->
            Result.success(UploadedStoryVoice("https://cdn/v.m4a", "v.m4a", d, 10))
        }
        var onDeleteVoice: suspend (String) -> Result<Unit> = { Result.success(Unit) }
        var onUploadVideo: suspend (File, Long) -> Result<UploadedStoryVideo> = { _, d ->
            Result.success(UploadedStoryVideo("https://cdn/v.mp4", "v.mp4", 720, 1280, d, 100))
        }
        var onDeleteVideo: suspend (String) -> Result<Unit> = { Result.success(Unit) }
        var onCreateStory: suspend (String?, String?, String?) -> Result<Story> = { img, voice, video ->
            Result.success(sampleStory(id = "created", imageUrl = img, voiceUrl = voice, videoUrl = video))
        }
        var onUpdatePrivacy: suspend (String, StoryPrivacy) -> Result<Story> = { id, privacy ->
            Result.success(sampleStory(id = id, privacy = privacy))
        }
        var onDeleteStory: suspend (String) -> Result<Boolean> = { Result.success(true) }
        var onSetReaction: suspend (String, String) -> Result<String?> = { _, emoji -> Result.success(emoji) }
        var onRemoveReaction: suspend (String) -> Result<String?> = { Result.success(null) }
        var onListViewers: suspend (String) -> Result<StoryViewersSnapshot> = { id ->
            Result.success(StoryViewersSnapshot(storyId = id, viewCount = 1, reactionCount = 0))
        }
        var onGetCloseFriends: suspend () -> Result<List<String>> = { Result.success(emptyList()) }
        var onReplaceCloseFriends: suspend (List<String>) -> Result<List<String>> = { Result.success(it) }

        val deletedImages = mutableListOf<String>()
        val deletedVoices = mutableListOf<String>()
        val deletedVideos = mutableListOf<String>()
        var createCalls = 0
        var replaceCloseFriendsCalls = 0

        override suspend fun listStories(token: String): Result<StoryFeedSnapshot> =
            Result.success(StoryFeedSnapshot(StoryStoreData(), serverTimeMs = 0L))

        override suspend fun uploadStoryImage(token: String, base64Data: String) = onUploadImage(base64Data)

        override suspend fun deleteStoryImage(token: String, filename: String): Result<Unit> {
            deletedImages += filename
            return onDeleteImage(filename)
        }

        override suspend fun uploadStoryVoice(token: String, base64Data: String, durationMs: Long) =
            onUploadVoice(base64Data, durationMs)

        override suspend fun deleteStoryVoice(token: String, filename: String): Result<Unit> {
            deletedVoices += filename
            return onDeleteVoice(filename)
        }

        override suspend fun downloadStoryVoice(token: String, voiceUrl: String, target: File) =
            Result.success(Unit)

        override suspend fun uploadStoryVideo(token: String, file: File, durationMs: Long) =
            onUploadVideo(file, durationMs)

        override suspend fun deleteStoryVideo(token: String, filename: String): Result<Unit> {
            deletedVideos += filename
            return onDeleteVideo(filename)
        }

        override suspend fun downloadStoryVideo(token: String, videoUrl: String, target: File) =
            Result.success(Unit)

        override suspend fun createStory(
            token: String,
            text: String,
            caption: String,
            backgroundPresetId: String,
            privacy: StoryPrivacy,
            ttlHours: Int,
            imageUrl: String?,
            voiceUrl: String?,
            videoUrl: String?,
        ): Result<Story> {
            createCalls += 1
            return onCreateStory(imageUrl, voiceUrl, videoUrl)
        }

        override suspend fun updatePrivacy(token: String, storyId: String, privacy: StoryPrivacy) =
            onUpdatePrivacy(storyId, privacy)

        override suspend fun deleteStory(token: String, storyId: String) = onDeleteStory(storyId)

        override suspend fun markViewed(token: String, storyId: String) = Result.success(true)

        override suspend fun listStoryViewers(token: String, storyId: String, limit: Int) =
            onListViewers(storyId)

        override suspend fun setReaction(token: String, storyId: String, emoji: String) =
            onSetReaction(storyId, emoji)

        override suspend fun removeReaction(token: String, storyId: String) = onRemoveReaction(storyId)

        override suspend fun getCloseFriends(token: String) = onGetCloseFriends()

        override suspend fun replaceCloseFriends(token: String, friendIds: List<String>): Result<List<String>> {
            replaceCloseFriendsCalls += 1
            return onReplaceCloseFriends(friendIds)
        }
    }

    private fun draft(text: String = "Update") = StoryDraftRequest(
        text = text,
        caption = "",
        backgroundPresetId = StoryBackgroundPreset.OCEAN.id,
        privacy = StoryPrivacy.CONTACTS,
        ttlHours = 24,
    )

    private fun mediaOps(
        deletedVideoTemps: MutableList<File> = mutableListOf(),
        deletedVoiceTemps: MutableList<String> = mutableListOf(),
        copyVideo: suspend (String) -> Result<File> = { Result.success(File("/tmp/video_copy.mp4")) },
        readVideoMeta: suspend (File) -> Result<StoryVideoLocalMetadata> = {
            Result.success(StoryVideoLocalMetadata(sizeBytes = 100, durationMs = 5_000L, width = 720, height = 1280))
        },
        encodeVoice: suspend (String) -> String? = { "YWJj" },
        encodeImage: suspend (String) -> String? = { "aW1n" },
    ) = StoryPublishMediaOps(
        copyVideoToTemp = copyVideo,
        readVideoMetadata = readVideoMeta,
        deleteVideoTemp = { deletedVideoTemps += it },
        encodeVoiceBase64 = encodeVoice,
        deleteVoiceTemp = { deletedVoiceTemps += it },
        encodeImageBase64 = encodeImage,
        resolveVoiceFile = { Result.failure(IllegalStateException("unused")) },
        resolveVideoFile = { Result.failure(IllegalStateException("unused")) },
    )

    private fun createActions(
        scope: TestScope,
        api: FakeStoryApi,
        controller: StoryStripController,
        ops: StoryPublishMediaOps = mediaOps(),
        ownerUserId: () -> String? = { "me" },
        friendsApi: suspend (String) -> Result<List<UserDto>> = { Result.success(emptyList()) },
        reportApi: suspend (String, String, String?) -> Result<Unit> = { _, _, _ -> Result.success(Unit) },
    ) = StoryStripActions(
        currentUserId = "me",
        controller = controller,
        repository = StoryNetworkRepository(api = api, friendsApi = friendsApi),
        scope = scope,
        mediaOps = ops,
        currentOwnerUserId = ownerUserId,
        reportStoryApi = reportApi,
    )

    @Test
    fun `video publish rolls back remote upload and deletes temp file when createStory fails`() = runTest {
        val api = FakeStoryApi().apply {
            onCreateStory = { _, _, _ -> Result.failure(IllegalStateException("server down")) }
            onDeleteVideo = { throw IllegalStateException("cleanup failed") }
        }
        val deletedVideoTemps = mutableListOf<File>()
        val controller = StoryStripController(nowMs = { baseTime }, trustServerVisibility = true)
        controller.openComposer()
        val actions = createActions(this, api, controller, mediaOps(deletedVideoTemps = deletedVideoTemps))

        actions.publishVideo(draft(), "content://video/1", 5_000L)
        advanceUntilIdle()

        assertEquals(listOf("v.mp4"), api.deletedVideos)
        assertEquals(1, deletedVideoTemps.size)
        assertFalse(controller.isPublishing)
        assertTrue(controller.showComposer)
        assertEquals(StoryValidationError.NETWORK_ERROR, controller.composerError)
    }

    @Test
    fun `video publish cancellation skips remote rollback, deletes temp file, and clears isPublishing`() = runTest {
        val api = FakeStoryApi()
        val createStarted = CompletableDeferred<Unit>()
        val createGate = CompletableDeferred<Result<Story>>()
        api.onCreateStory = { _, _, _ ->
            createStarted.complete(Unit)
            createGate.await()
        }
        val deletedVideoTemps = mutableListOf<File>()
        val controller = StoryStripController(nowMs = { baseTime }, trustServerVisibility = true)
        val actions = createActions(this, api, controller, mediaOps(deletedVideoTemps = deletedVideoTemps))
        actions.publishVideo(draft(), "content://video/1", 5_000L)
        createStarted.await()
        assertTrue(controller.isPublishing)
        createGate.completeExceptionally(CancellationException("cancelled"))
        advanceUntilIdle()

        assertTrue(api.deletedVideos.isEmpty())
        assertEquals(1, deletedVideoTemps.size)
        assertFalse(controller.isPublishing)
    }

    @Test
    fun `video metadata failure maps draft exception and deletes temp copy without upload`() = runTest {
        val api = FakeStoryApi()
        val deletedVideoTemps = mutableListOf<File>()
        val controller = StoryStripController(nowMs = { baseTime }, trustServerVisibility = true)
        val actions = createActions(
            this,
            api,
            controller,
            mediaOps(
                deletedVideoTemps = deletedVideoTemps,
                readVideoMeta = {
                    Result.failure(StoryVideoDraftException(StoryValidationError.VIDEO_TOO_LARGE, "too large"))
                },
            ),
        )

        actions.publishVideo(draft(), "content://video/big", 5_000L)
        advanceUntilIdle()

        assertEquals(1, deletedVideoTemps.size)
        assertEquals(0, api.createCalls)
        assertFalse(controller.isPublishing)
        assertEquals(StoryValidationError.VIDEO_TOO_LARGE, controller.composerError)
    }

    @Test
    fun `voice publish keeps temp recording on failure and deletes it on success`() = runTest {
        val api = FakeStoryApi().apply {
            onCreateStory = { _, _, _ -> Result.failure(IllegalStateException("fail")) }
        }
        val deletedVoices = mutableListOf<String>()
        val controller = StoryStripController(nowMs = { baseTime }, trustServerVisibility = true)
        controller.openComposer()
        val actions = createActions(this, api, controller, mediaOps(deletedVoiceTemps = deletedVoices))

        actions.publishVoice(draft(), "/cache/rec.m4a", 3_000L)
        advanceUntilIdle()
        assertEquals(listOf("v.m4a"), api.deletedVoices)
        assertTrue(deletedVoices.isEmpty())
        assertEquals(StoryValidationError.NETWORK_ERROR, controller.composerError)

        api.onCreateStory = { _, voiceUrl, _ ->
            Result.success(sampleStory(id = "voice_ok", voiceUrl = voiceUrl))
        }
        actions.publishVoice(draft(), "/cache/rec.m4a", 3_000L)
        advanceUntilIdle()
        assertEquals(listOf("/cache/rec.m4a"), deletedVoices)
        assertFalse(controller.showComposer)
        assertFalse(controller.isPublishing)
        assertTrue(controller.data.stories.any { it.id == "voice_ok" })
    }

    @Test
    fun `image publish rolls back remote upload on failure and guards session changes`() = runTest {
        var currentOwner: String? = "me"
        val api = FakeStoryApi()
        val gate = CompletableDeferred<Result<Story>>()
        api.onCreateStory = { _, _, _ -> gate.await() }
        val controller = StoryStripController(nowMs = { baseTime }, trustServerVisibility = true)
        controller.openComposer()
        val actions = createActions(this, api, controller, ownerUserId = { currentOwner })

        actions.publishTextOrImage(draft(), "content://img/1")
        runCurrent()
        assertTrue(controller.isPublishing)
        actions.publishTextOrImage(draft("Duplicate"), null)
        runCurrent()
        assertEquals(1, api.createCalls)

        currentOwner = "other_user"
        gate.complete(Result.failure(IllegalStateException("late failure")))
        advanceUntilIdle()
        assertTrue(api.deletedImages.isEmpty())
        assertFalse(controller.isPublishing)
        assertNull(controller.composerError)

        currentOwner = "me"
        api.onCreateStory = { _, _, _ -> Result.failure(IllegalStateException("fail")) }
        actions.publishTextOrImage(draft(), "content://img/2")
        advanceUntilIdle()
        assertEquals(listOf("img.jpg"), api.deletedImages)
        assertEquals(StoryValidationError.NETWORK_ERROR, controller.composerError)
    }

    @Test
    fun `viewer mutation errors do not leak onto another story and cancellation resets isMutating`() = runTest {
        val api = FakeStoryApi()
        val privacyGate = CompletableDeferred<Result<Story>>()
        api.onUpdatePrivacy = { _, _ -> privacyGate.await() }
        val s1 = sampleStory(id = "s1")
        val s2 = sampleStory(id = "s2")
        val controller = StoryStripController(nowMs = { baseTime }, trustServerVisibility = true)
        controller.applySyncedFeed(
            StoryFeedSnapshot(StoryStoreData(stories = listOf(s1, s2)), serverTimeMs = baseTime),
            expectedVersion = controller.mutationVersion,
            viewerId = "me",
        )
        controller.openRing(0, viewerId = "me")
        val actions = createActions(this, api, controller)

        actions.changePrivacy("s1", StoryPrivacy.ONLY_ME)
        runCurrent()
        assertTrue(controller.isMutating)
        controller.nextStory()
        assertEquals("s2", controller.currentStory?.id)
        privacyGate.complete(Result.failure(IllegalStateException("network")))
        advanceUntilIdle()

        assertFalse(controller.isMutating)
        assertNull(controller.viewerError)

        val deleteGate = CompletableDeferred<Result<Boolean>>()
        api.onDeleteStory = { deleteGate.await() }
        actions.deleteStory("s2")
        runCurrent()
        assertTrue(controller.isMutating)
        deleteGate.completeExceptionally(CancellationException("gone"))
        advanceUntilIdle()
        assertFalse(controller.isMutating)
    }

    @Test
    fun `close friends ignores stale loads after close and prevents duplicate saves`() = runTest {
        val api = FakeStoryApi()
        val closeFriendsGate = CompletableDeferred<Result<List<String>>>()
        val saveGate = CompletableDeferred<Result<List<String>>>()
        api.onGetCloseFriends = { closeFriendsGate.await() }
        api.onReplaceCloseFriends = { saveGate.await() }
        val controller = StoryStripController(nowMs = { baseTime }, trustServerVisibility = true)
        val actions = createActions(
            this,
            api,
            controller,
            friendsApi = { Result.success(listOf(UserDto(id = "u2", name = "Bob", email = "b@example.com"))) },
        )

        actions.openCloseFriends()
        runCurrent()
        assertTrue(controller.isLoadingCloseFriends)
        controller.closeCloseFriendsDialog()
        assertFalse(controller.isLoadingCloseFriends)
        closeFriendsGate.complete(Result.success(listOf("u2")))
        advanceUntilIdle()
        assertTrue(controller.closeFriendIds.isEmpty())

        controller.openCloseFriendsDialog()
        actions.saveCloseFriends(setOf("u2"))
        actions.saveCloseFriends(setOf("u3"))
        runCurrent()
        assertEquals(1, api.replaceCloseFriendsCalls)
        assertTrue(controller.isSavingCloseFriends)
        saveGate.complete(Result.success(listOf("u2")))
        advanceUntilIdle()
        assertFalse(controller.isSavingCloseFriends)
        assertFalse(controller.showCloseFriendsDialog)
        assertEquals(setOf("u2"), controller.closeFriendIds)
    }

    @Test
    fun `viewers load ignores stale response after dialog switches and sync keeps flag active`() = runTest {
        val api = FakeStoryApi()
        val firstGate = CompletableDeferred<Result<StoryViewersSnapshot>>()
        api.onListViewers = { id ->
            if (id == "s1") firstGate.await() else Result.success(StoryViewersSnapshot(storyId = id, viewCount = 9, reactionCount = 0))
        }
        val controller = StoryStripController(nowMs = { baseTime }, trustServerVisibility = true)
        val actions = createActions(this, api, controller)

        controller.openViewersDialog("s1")
        val load1 = launch { actions.loadViewers("s1") }
        runCurrent()
        controller.openViewersDialog("s2")
        val load2 = launch { actions.loadViewers("s2") }
        advanceUntilIdle()
        load2.join()
        assertEquals("s2", controller.viewersSnapshot?.storyId)
        firstGate.complete(Result.success(StoryViewersSnapshot(storyId = "s1", viewCount = 1, reactionCount = 0)))
        load1.join()
        assertEquals("s2", controller.viewersSnapshot?.storyId)
        assertFalse(controller.isLoadingViewers)

        val sync1 = controller.beginSync()
        val sync2 = controller.beginSync()
        controller.finishSync(sync1)
        assertTrue(controller.isSyncing)
        controller.finishSync(sync2)
        assertFalse(controller.isSyncing)
    }

    @Test
    fun `controller uses server-offset clock for local mutations and keeps active story when other ring removed`() {
        val controller = StoryStripController(nowMs = { baseTime }, trustServerVisibility = true)
        val mine = sampleStory(id = "mine", authorId = "me")
        val bob = sampleStory(id = "bob_1", authorId = "bob")
        controller.applySyncedFeed(
            StoryFeedSnapshot(StoryStoreData(stories = listOf(mine, bob)), serverTimeMs = baseTime + 10_000L),
            expectedVersion = controller.mutationVersion,
            viewerId = "me",
        )
        assertTrue(
            controller.publish(
                authorId = "me",
                authorName = "Alice",
                authorAvatar = null,
                text = "Synced time",
                caption = "",
                backgroundPresetId = StoryBackgroundPreset.OCEAN.id,
                privacy = StoryPrivacy.CONTACTS,
                ttlHours = 24,
            ),
        )
        val createdLocal = controller.data.stories.first { it.text == "Synced time" }
        assertEquals(baseTime + 10_000L, createdLocal.createdAtMs)

        controller.openRing(0, viewerId = "me")
        val activeId = controller.currentStory?.id
        controller.applyServerDeletedStory("bob_1")
        assertEquals(activeId, controller.currentStory?.id)
    }

    @Test
    fun `reportStory trims fields, guards double submit and session switch, and isolates errors`() = runTest {
        val controller = StoryStripController(nowMs = { baseTime }, trustServerVisibility = true)
        val storyOne = sampleStory(id = "bob_1", authorId = "bob")
        val storyTwo = sampleStory(id = "bob_2", authorId = "bob")
        controller.applySyncedFeed(
            StoryFeedSnapshot(StoryStoreData(stories = listOf(storyOne, storyTwo)), serverTimeMs = baseTime),
            expectedVersion = controller.mutationVersion,
            viewerId = "me",
        )
        controller.openRing(0, viewerId = "me")

        val calls = mutableListOf<Triple<String, String, String?>>()
        val deferred = CompletableDeferred<Result<Unit>>()
        var currentOwner: String? = "me"
        val actions = createActions(
            scope = this,
            api = FakeStoryApi(),
            controller = controller,
            ownerUserId = { currentOwner },
            reportApi = { id, reason, desc ->
                calls += Triple(id, reason, desc)
                deferred.await()
            },
        )

        actions.reportStory("bob_1", "   ", "ignored")
        assertEquals(StoryValidationError.REPORT_FAILED, controller.viewerError)
        assertTrue(calls.isEmpty())

        controller.openReportDialog("bob_1")
        assertTrue(controller.showReportDialog)
        assertTrue(controller.isViewerPaused)
        actions.reportStory("bob_1", "  垃圾信息  ", "   ")
        actions.reportStory("bob_1", "骚扰", "dup")
        runCurrent()
        assertEquals(1, calls.size)
        assertEquals(Triple("bob_1", "垃圾信息", null), calls.single())
        assertTrue(controller.isReporting)
        assertFalse(controller.showReportDialog)

        deferred.complete(Result.success(Unit))
        advanceUntilIdle()
        assertFalse(controller.isReporting)
        assertTrue("bob_1" in controller.reportedStoryIds)
        assertNull(controller.viewerError)

        val failDeferred = CompletableDeferred<Result<Unit>>()
        val failingActions = createActions(
            scope = this,
            api = FakeStoryApi(),
            controller = controller,
            ownerUserId = { currentOwner },
            reportApi = { _, _, _ -> failDeferred.await() },
        )
        failingActions.reportStory("bob_1", "骚扰", "details")
        runCurrent()
        controller.nextStory()
        assertEquals("bob_2", controller.currentStory?.id)
        failDeferred.complete(
            Result.failure(ApiException(ApiFailureKind.HTTP, statusCode = 403, serverMessage = "block_report_disabled")),
        )
        advanceUntilIdle()
        assertNull(controller.viewerError)

        val sessionDeferred = CompletableDeferred<Result<Unit>>()
        val sessionActions = createActions(
            scope = this,
            api = FakeStoryApi(),
            controller = controller,
            ownerUserId = { currentOwner },
            reportApi = { _, _, _ -> sessionDeferred.await() },
        )
        sessionActions.reportStory("bob_2", "骚扰", "note")
        runCurrent()
        currentOwner = "other"
        sessionDeferred.complete(Result.success(Unit))
        advanceUntilIdle()
        assertFalse("bob_2" in controller.reportedStoryIds)
        assertFalse(controller.isReporting)
    }

    private companion object {
        fun sampleStory(
            id: String,
            authorId: String = "me",
            privacy: StoryPrivacy = StoryPrivacy.CONTACTS,
            imageUrl: String? = null,
            voiceUrl: String? = null,
            videoUrl: String? = null,
        ): Story {
            val mediaType = when {
                videoUrl != null -> StoryMediaType.VIDEO
                voiceUrl != null -> StoryMediaType.VOICE
                imageUrl != null -> StoryMediaType.IMAGE
                else -> null
            }
            return Story(
                id = id,
                authorId = authorId,
                authorName = if (authorId == "me") "Alice" else "Bob",
                text = if (mediaType == null) "Hello" else "",
                privacy = privacy,
                createdAtMs = 1_700_000_000_000L,
                expiresAtMs = 1_700_000_000_000L + StoryPolicy.DEFAULT_TTL_MS,
                mediaType = mediaType,
                imageUrl = imageUrl,
                voiceUrl = voiceUrl,
                videoUrl = videoUrl,
                mediaDurationMs = if (voiceUrl != null || videoUrl != null) 5_000L else null,
            )
        }
    }
}
