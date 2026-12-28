package com.maodouchat.ui.screen.stories

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.R
import com.maodouchat.domain.conversation.Story
import com.maodouchat.domain.conversation.StoryBackgroundPreset
import com.maodouchat.domain.conversation.StoryMediaType
import com.maodouchat.domain.conversation.StoryPolicy
import com.maodouchat.domain.conversation.StoryPrivacy
import com.maodouchat.domain.conversation.StoryRing
import com.maodouchat.domain.conversation.StoryStoreData
import com.maodouchat.domain.conversation.StoryValidationError
import com.maodouchat.domain.conversation.StoryReactionSummary
import com.maodouchat.domain.conversation.StoryViewer
import com.maodouchat.domain.conversation.StoryViewersSnapshot
import com.maodouchat.core.model.UserDto
import com.maodouchat.network.api.StoryFeedSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h1600dp")
class StoryUiTest {

    @get:Rule
    val compose = createComposeRule()

    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    private val baseTime = 1_700_000_000_000L

    @Test
    fun `stories ui package uses MaodouDesign tokens with zero bare dp literals`() {
        val storiesDir = sequenceOf(
            File("src/main/java/com/maodouchat/ui/screen/stories"),
            File("app/src/main/java/com/maodouchat/ui/screen/stories"),
        ).first { it.isDirectory }
        val literalCount = storiesDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .sumOf { file -> Regex("\\b\\d+(?:\\.\\d+)?\\.dp\\b").findAll(file.readText()).count() }
        assertEquals(0, literalCount)
    }

    @Test
    fun `strip empty state exposes single add story target and opens ring when populated`() {
        var openedOwn = false
        var addedStory = false
        var openedOther: String? = null
        val otherRing = StoryRing(
            authorId = "bob",
            authorName = "Bob",
            authorAvatar = null,
            isMine = false,
            stories = listOf(
                Story("s1", "bob", "Bob", text = "Hi", privacy = StoryPrivacy.EVERYONE, createdAtMs = baseTime, expiresAtMs = baseTime + StoryPolicy.DEFAULT_TTL_MS),
            ),
            hasUnseen = true,
            latestCreatedAtMs = baseTime,
        )
        compose.setContent {
            MaterialTheme {
                StoryStripRow(
                    myName = "Me",
                    myAvatar = null,
                    ownRing = null,
                    otherRings = listOf(otherRing),
                    onOpenOwn = { openedOwn = true },
                    onAddStory = { addedStory = true },
                    onOpenRing = { openedOther = it.authorId },
                )
            }
        }
        val addCd = context.getString(R.string.story_add_cd)
        compose.onAllNodesWithContentDescription(addCd).assertCountEquals(1)
        compose.onNodeWithContentDescription(addCd).performClick()
        assertTrue(openedOwn)
        assertFalse(addedStory)

        val openBob = context.getString(R.string.story_open_cd, "Bob")
        val unseen = context.getString(R.string.story_unseen_cd)
        compose.onNodeWithContentDescription("$openBob, $unseen").performClick()
        assertEquals("bob", openedOther)
    }

    @Test
    fun `strip populated own state exposes separate open mine and add story targets`() {
        var openedOwn = false
        var addedStory = false
        val ownRing = StoryRing(
            authorId = "me",
            authorName = "Me",
            authorAvatar = null,
            isMine = true,
            stories = listOf(
                Story("own_1", "me", "Me", text = "Hi", privacy = StoryPrivacy.CONTACTS, createdAtMs = baseTime, expiresAtMs = baseTime + StoryPolicy.DEFAULT_TTL_MS),
            ),
            hasUnseen = false,
            latestCreatedAtMs = baseTime,
        )
        compose.setContent {
            MaterialTheme {
                StoryStripRow(
                    myName = "Me",
                    myAvatar = null,
                    ownRing = ownRing,
                    otherRings = emptyList(),
                    onOpenOwn = { openedOwn = true },
                    onAddStory = { addedStory = true },
                    onOpenRing = {},
                )
            }
        }
        compose.onNodeWithContentDescription(context.getString(R.string.story_open_mine_cd)).performClick()
        assertTrue("expected openedOwn=true after clicking open_mine (addedStory=$addedStory)", openedOwn)
        assertFalse("expected addedStory=false after clicking open_mine", addedStory)
        compose.onNodeWithContentDescription(context.getString(R.string.story_add_cd)).performClick()
        assertTrue("expected addedStory=true after clicking add", addedStory)
    }

    @Test
    fun `composer publishes chosen text, caption, preset, privacy, and duration`() {
        var publishedText: String? = null
        var publishedCaption: String? = null
        var publishedPreset: String? = null
        var publishedPrivacy: StoryPrivacy? = null
        var publishedTtl = 0
        var publishedImageUri: String? = "unset"

        compose.setContent {
            MaterialTheme {
                StoryComposerDialog(
                    error = StoryValidationError.BLANK_TEXT,
                    onClearError = {},
                    onPublish = { text, caption, preset, privacy, ttl, imageUri ->
                        publishedText = text
                        publishedCaption = caption
                        publishedPreset = preset
                        publishedPrivacy = privacy
                        publishedTtl = ttl
                        publishedImageUri = imageUri
                    },
                    onDismiss = {},
                )
            }
        }

        compose.onNodeWithText(context.getString(R.string.story_error_blank_text)).assertExists()
        compose.onNodeWithText(context.getString(R.string.story_text_label)).performTextInput("Sunny walk")
        compose.onNodeWithText(context.getString(R.string.story_caption_label)).performTextInput("Downtown")
        compose.onNodeWithContentDescription(context.getString(R.string.story_bg_sunset)).performScrollTo().performClick()
        compose.onNodeWithText(context.getString(R.string.story_privacy_everyone)).performScrollTo().performClick()
        compose.onNodeWithText(context.resources.getQuantityString(R.plurals.story_ttl_hours, 48, 48)).performScrollTo().performClick()
        compose.onNodeWithText(context.getString(R.string.story_publish)).performScrollTo().performClick()

        assertEquals("Sunny walk", publishedText)
        assertEquals("Downtown", publishedCaption)
        assertEquals(StoryBackgroundPreset.SUNSET.id, publishedPreset)
        assertEquals(StoryPrivacy.EVERYONE, publishedPrivacy)
        assertEquals(48, publishedTtl)
        assertEquals(null, publishedImageUri)
    }

    @Test
    fun `composer previews selected image, supports optional text, and removes image`() {
        var publishedText: String? = null
        var publishedImageUri: String? = null
        val initialUri = "content://media/external/images/story_1"

        compose.setContent {
            MaterialTheme {
                StoryComposerDialog(
                    error = null,
                    initialImageUri = initialUri,
                    onClearError = {},
                    onPublish = { text, _, _, _, _, imageUri ->
                        publishedText = text
                        publishedImageUri = imageUri
                    },
                    onDismiss = {},
                )
            }
        }

        compose.onNodeWithTag("storyComposerImagePreview").assertExists()
        compose.onNodeWithText(context.getString(R.string.story_text_optional_label)).assertExists()
        compose.onNodeWithText(context.getString(R.string.story_change_image)).assertExists()
        compose.onNodeWithText(context.getString(R.string.story_publish)).performScrollTo().performClick()
        assertEquals("", publishedText)
        assertEquals(initialUri, publishedImageUri)

        compose.onNodeWithText(context.getString(R.string.story_remove_image)).performScrollTo().performClick()
        compose.onNodeWithTag("storyComposerImagePreview").assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.story_text_label)).assertExists()
        compose.onNodeWithText(context.getString(R.string.story_add_image)).assertExists()
        compose.onNodeWithText(context.getString(R.string.story_publish)).performScrollTo().performClick()
        assertEquals(null, publishedImageUri)
    }

    @Test
    fun `viewer renders image story surface and metadata cleanly`() {
        val story = Story(
            id = "img_s1",
            authorId = "bob",
            authorName = "Bob",
            text = "",
            caption = "Beach view",
            privacy = StoryPrivacy.CLOSE_FRIENDS,
            createdAtMs = baseTime,
            expiresAtMs = baseTime + 3L * StoryPolicy.HOUR_MS,
            mediaType = StoryMediaType.IMAGE,
            imageUrl = "https://api.example.com/api/files/story-image/story_bob_1234abcd.jpg",
            mediaWidth = 1080,
            mediaHeight = 1440,
        )
        val ring = StoryRing(
            authorId = "bob",
            authorName = "Bob",
            authorAvatar = null,
            isMine = false,
            stories = listOf(story),
            hasUnseen = true,
            latestCreatedAtMs = baseTime,
        )
        val viewedIds = mutableListOf<String>()

        compose.setContent {
            MaterialTheme {
                StoryViewerDialog(
                    ring = ring,
                    story = story,
                    storyIndex = 0,
                    isPaused = false,
                    onTogglePause = {},
                    onPrevious = {},
                    onNext = {},
                    onMarkViewed = { viewedIds += it },
                    onAddStory = {},
                    onChangePrivacy = {},
                    onDelete = {},
                    onDismiss = {},
                    nowMsProvider = { baseTime },
                    enableAutoAdvance = false,
                )
            }
        }

        compose.waitForIdle()
        assertEquals(listOf("img_s1"), viewedIds)
        compose.onNodeWithTag("storyViewerImage").assertExists()
        compose.onAllNodesWithText("Beach view").assertCountEquals(1)
    }

    @Test
    fun `viewer marks story viewed, handles controls, and confirms deletion`() {
        val story = Story(
            id = "s1",
            authorId = "me",
            authorName = "Alice",
            text = "Launch day",
            caption = "Build ready",
            privacy = StoryPrivacy.CONTACTS,
            createdAtMs = baseTime,
            expiresAtMs = baseTime + 2L * StoryPolicy.HOUR_MS,
        )
        val ring = StoryRing(
            authorId = "me",
            authorName = "Alice",
            authorAvatar = null,
            isMine = true,
            stories = listOf(story),
            hasUnseen = true,
            latestCreatedAtMs = baseTime,
        )
        val viewedIds = mutableListOf<String>()
        var pausedToggled = false
        var prevClicked = false
        var nextClicked = false
        var privacyChanged: StoryPrivacy? = null
        var deleted = false

        compose.setContent {
            MaterialTheme {
                StoryViewerDialog(
                    ring = ring,
                    story = story,
                    storyIndex = 0,
                    isPaused = false,
                    onTogglePause = { pausedToggled = true },
                    onPrevious = { prevClicked = true },
                    onNext = { nextClicked = true },
                    onMarkViewed = { viewedIds += it },
                    onAddStory = {},
                    onChangePrivacy = { privacyChanged = it },
                    onDelete = { deleted = true },
                    onDismiss = {},
                    nowMsProvider = { baseTime },
                    enableAutoAdvance = false,
                )
            }
        }

        compose.waitForIdle()
        assertEquals(listOf("s1"), viewedIds)
        compose.onAllNodesWithText("Launch day").assertCountEquals(1)
        compose.onAllNodesWithText("Build ready").assertCountEquals(1)
        val expectedExpiry = context.resources.getQuantityString(R.plurals.story_expires_in_hours, 2, 2)
        val contacts = context.getString(R.string.story_privacy_contacts)
        compose.onNodeWithText("$expectedExpiry · $contacts").assertExists()

        compose.onNodeWithContentDescription(context.getString(R.string.story_pause_cd)).performClick()
        compose.onNodeWithTag("storyViewerPrevZone").performClick()
        compose.onNodeWithTag("storyViewerNextZone").performClick()
        assertTrue(pausedToggled)
        assertTrue(prevClicked)
        assertTrue(nextClicked)

        compose.onNodeWithContentDescription(context.getString(R.string.story_change_privacy_cd)).performClick()
        compose.onNodeWithText(context.getString(R.string.story_privacy_only_me)).performClick()
        assertEquals(StoryPrivacy.ONLY_ME, privacyChanged)

        compose.onNodeWithContentDescription(context.getString(R.string.story_delete_cd)).performClick()
        compose.onNodeWithText(context.getString(R.string.story_delete_confirm_title)).assertExists()
        compose.onNodeWithText(context.getString(R.string.story_delete)).performClick()
        assertTrue(deleted)
        compose.onAllNodesWithContentDescription(context.getString(R.string.story_report_cd)).assertCountEquals(0)
    }

    @Test
    fun `viewer exposes report entry only on others stories, pauses on report dialog, and clears dialog state`() {
        assertFalse(
            shouldAutoAdvanceStory(
                enableAutoAdvance = true,
                isPaused = false,
                showPrivacyMenu = false,
                showDeleteConfirm = false,
                isViewersOpen = false,
                isImageLoading = false,
                isReportOpen = true,
            ),
        )
        val story = Story(
            id = "s_report",
            authorId = "bob",
            authorName = "Bob",
            text = "Flag me",
            privacy = StoryPrivacy.EVERYONE,
            createdAtMs = baseTime,
            expiresAtMs = baseTime + StoryPolicy.DEFAULT_TTL_MS,
        )
        val ring = StoryRing(
            authorId = "bob",
            authorName = "Bob",
            authorAvatar = null,
            isMine = false,
            stories = listOf(story),
            hasUnseen = true,
            latestCreatedAtMs = baseTime,
        )
        var reportClicks = 0
        var submitted by mutableStateOf(false)
        compose.setContent {
            MaterialTheme {
                StoryViewerDialog(
                    ring = ring,
                    story = story,
                    storyIndex = 0,
                    isPaused = false,
                    reportSubmitted = submitted,
                    onTogglePause = {},
                    onPrevious = {},
                    onNext = {},
                    onMarkViewed = {},
                    onAddStory = {},
                    onRequestReport = { reportClicks += 1 },
                    onChangePrivacy = {},
                    onDelete = {},
                    onDismiss = {},
                    nowMsProvider = { baseTime },
                    enableAutoAdvance = false,
                )
            }
        }
        compose.onNodeWithContentDescription(context.getString(R.string.story_report_cd)).performClick()
        assertEquals(1, reportClicks)
        compose.onNodeWithTag("storyViewerReportSubmitted").assertDoesNotExist()
        submitted = true
        compose.waitForIdle()
        compose.onNodeWithTag("storyViewerReportSubmitted").assertExists()

        val controller = StoryStripController(nowMs = { baseTime }, trustServerVisibility = true)
        val second = story.copy(id = "s_report_2")
        controller.applySyncedFeed(
            StoryFeedSnapshot(StoryStoreData(stories = listOf(story, second)), serverTimeMs = baseTime),
            expectedVersion = controller.mutationVersion,
            viewerId = "me",
        )
        controller.openRing(0, viewerId = "me")
        controller.openReportDialog("s_report")
        assertTrue(controller.showReportDialog)
        controller.nextStory()
        assertFalse(controller.showReportDialog)
        controller.openReportDialog("s_report_2")
        controller.applySyncedFeed(
            StoryFeedSnapshot(StoryStoreData(stories = listOf(story)), serverTimeMs = baseTime),
            expectedVersion = controller.mutationVersion,
            viewerId = "me",
        )
        assertFalse(controller.showReportDialog)
        controller.openReportDialog("s_report")
        controller.applyServerDeletedStory("s_report")
        assertFalse(controller.showReportDialog)
    }

    @Test
    fun `controller guards stale loads and keeps viewer snapshot stable on markViewed`() {
        val now = baseTime
        var idCounter = 0
        var persistCount = 0
        val controller = StoryStripController(
            persist = { _, _ -> persistCount += 1 },
            nowMs = { now },
            idGenerator = { "s${++idCounter}" },
        )
        val otherStory = Story(
            id = "other_1",
            authorId = "bob",
            authorName = "Bob",
            text = "Bob update",
            privacy = StoryPrivacy.EVERYONE,
            createdAtMs = now + 10L,
            expiresAtMs = now + StoryPolicy.DEFAULT_TTL_MS,
        )
        controller.applyLoadedData(StoryStoreData(stories = listOf(otherStory)), expectedVersion = 0)
        assertTrue(
            controller.publish(
                authorId = "me",
                authorName = "Alice",
                authorAvatar = null,
                text = "My update",
                caption = "",
                backgroundPresetId = StoryBackgroundPreset.OCEAN.id,
                privacy = StoryPrivacy.CONTACTS,
                ttlHours = 24,
            ),
        )
        controller.applyLoadedData(StoryStoreData(), expectedVersion = 0)
        assertEquals(2, controller.data.stories.size)
        assertEquals(1, persistCount)

        controller.openRing(0, viewerId = "me")
        assertEquals("me", controller.currentRing?.authorId)
        controller.markViewed("s1")
        assertTrue("s1" in controller.data.viewedStoryIds)
        assertEquals("me", controller.currentRing?.authorId)
        controller.nextStory()
        assertEquals("bob", controller.currentRing?.authorId)
        controller.markViewed("other_1")
        assertEquals(3, persistCount)
        assertTrue(controller.deleteCurrentStory("me").not())
        controller.previousStory()
        assertTrue(controller.updateCurrentPrivacy("me", StoryPrivacy.ONLY_ME))
        assertEquals(StoryPrivacy.ONLY_ME, controller.currentStory?.privacy)
        assertTrue(controller.deleteCurrentStory("me"))
        assertEquals("bob", controller.currentRing?.authorId)
    }

    @Test
    fun `sync reconciles open viewer with server updates and close friends dialog saves selection`() {
        val now = baseTime
        val controller = StoryStripController(
            nowMs = { now },
            trustServerVisibility = true,
        )
        val contactStory = Story(
            id = "s_bob",
            authorId = "bob",
            authorName = "Bob",
            text = "Bob live",
            privacy = StoryPrivacy.CONTACTS,
            createdAtMs = now - 1_000L,
            expiresAtMs = now + StoryPolicy.DEFAULT_TTL_MS,
        )
        val mine = Story(
            id = "s_me",
            authorId = "me",
            authorName = "Alice",
            text = "My live",
            privacy = StoryPrivacy.CONTACTS,
            createdAtMs = now - 2_000L,
            expiresAtMs = now + StoryPolicy.DEFAULT_TTL_MS,
            viewCount = 0,
        )
        controller.applySyncedFeed(
            snapshot = StoryFeedSnapshot(
                data = StoryStoreData(stories = listOf(mine, contactStory)),
                serverTimeMs = now + 5_000L,
            ),
            expectedVersion = controller.mutationVersion,
            viewerId = "me",
        )
        assertEquals(5_000L, controller.serverTimeOffsetMs)
        controller.openRing(0, viewerId = "me")
        assertEquals("s_me", controller.currentStory?.id)
        controller.applyServerUpdatedStory(mine.copy(viewCount = 2))
        assertEquals(2, controller.currentStory?.viewCount)

        controller.applySyncedFeed(
            snapshot = StoryFeedSnapshot(
                data = StoryStoreData(stories = listOf(mine.copy(viewCount = 3))),
                serverTimeMs = now + 5_000L,
            ),
            expectedVersion = controller.mutationVersion,
            viewerId = "me",
        )
        assertEquals(3, controller.currentStory?.viewCount)

        controller.applySyncedFeed(
            snapshot = StoryFeedSnapshot(
                data = StoryStoreData(),
                serverTimeMs = now + 5_000L,
            ),
            expectedVersion = controller.mutationVersion,
            viewerId = "me",
        )
        assertFalse(controller.isViewerOpen)

        var savedIds: Set<String>? = null
        val friend = UserDto(id = "u2", name = "Carol", email = "carol@example.com")
        compose.setContent {
            MaterialTheme {
                StoryCloseFriendsDialog(
                    friends = listOf(friend),
                    selectedIds = emptySet(),
                    isLoading = false,
                    isSaving = false,
                    error = null,
                    onSave = { savedIds = it },
                    onDismiss = {},
                )
            }
        }
        compose.onNodeWithText("Carol").performClick()
        compose.onNodeWithText(context.getString(R.string.story_close_friends_save)).performClick()
        assertEquals(setOf("u2"), savedIds)
    }

    @Test
    fun `viewer shows author viewers button, viewer reaction bar toggle, and viewers dialog states`() {
        val reactions = mutableListOf<String?>()
        val otherStory = Story(
            id = "s_bob",
            authorId = "bob",
            authorName = "Bob",
            text = "Hello",
            privacy = StoryPrivacy.CONTACTS,
            createdAtMs = baseTime,
            expiresAtMs = baseTime + 2L * StoryPolicy.HOUR_MS,
            myReaction = "❤️",
        )
        val otherRing = StoryRing(
            authorId = "bob",
            authorName = "Bob",
            authorAvatar = null,
            isMine = false,
            stories = listOf(otherStory),
            hasUnseen = true,
            latestCreatedAtMs = baseTime,
        )
        var openedViewers = false
        val mineStory = otherStory.copy(id = "s_mine", authorId = "me", viewCount = 2, reactionCount = 1, myReaction = null)
        val mineRing = otherRing.copy(authorId = "me", authorName = "Alice", isMine = true, stories = listOf(mineStory))
        var showMine by mutableStateOf(false)

        compose.setContent {
            MaterialTheme {
                StoryViewerDialog(
                    ring = if (showMine) mineRing else otherRing,
                    story = if (showMine) mineStory else otherStory,
                    storyIndex = 0,
                    isPaused = false,
                    onTogglePause = {},
                    onPrevious = {},
                    onNext = {},
                    onMarkViewed = {},
                    onAddStory = {},
                    onOpenViewers = { openedViewers = true },
                    onReact = { reactions += it },
                    onChangePrivacy = {},
                    onDelete = {},
                    onDismiss = {},
                    nowMsProvider = { baseTime },
                    enableAutoAdvance = false,
                )
            }
        }

        compose.onNodeWithTag("storyReactionBar").assertExists()
        compose.onNodeWithTag("storyViewerListButton").assertDoesNotExist()
        compose.onNodeWithContentDescription(context.getString(R.string.story_unreact_cd, "❤️")).performClick()
        compose.onNodeWithContentDescription(context.getString(R.string.story_react_cd, "🔥")).performClick()
        assertEquals(listOf<String?>(null, "🔥"), reactions)

        compose.runOnIdle { showMine = true }
        compose.onNodeWithTag("storyReactionBar").assertDoesNotExist()
        compose.onNodeWithTag("storyViewerListButton").performClick()
        assertTrue(openedViewers)
    }

    @Test
    fun `viewers dialog renders summary, viewer rows, truncation, and controller refreshes open dialog`() {
        val now = baseTime
        val controller = StoryStripController(nowMs = { now }, trustServerVisibility = true)
        val mine = Story(
            id = "s_me",
            authorId = "me",
            authorName = "Alice",
            text = "My live",
            privacy = StoryPrivacy.CONTACTS,
            createdAtMs = now - 2_000L,
            expiresAtMs = now + StoryPolicy.DEFAULT_TTL_MS,
            viewCount = 1,
            reactionCount = 1,
        )
        val other = mine.copy(id = "s_bob", authorId = "bob", authorName = "Bob", viewCount = null, reactionCount = null)
        controller.applySyncedFeed(
            StoryFeedSnapshot(StoryStoreData(stories = listOf(mine, other)), serverTimeMs = now),
            expectedVersion = controller.mutationVersion,
            viewerId = "me",
        )
        controller.applyServerReaction("s_bob", "🔥")
        assertEquals("🔥", controller.data.stories.first { it.id == "s_bob" }.myReaction)

        controller.openRing(0, viewerId = "me")
        controller.openViewersDialog("s_me")
        assertTrue(controller.isViewerPaused)
        val initialTick = controller.viewersRefreshTick
        controller.applySyncedFeed(
            StoryFeedSnapshot(StoryStoreData(stories = listOf(mine.copy(viewCount = 2))), serverTimeMs = now),
            expectedVersion = controller.mutationVersion,
            viewerId = "me",
        )
        assertEquals(initialTick + 1, controller.viewersRefreshTick)

        val snapshot = StoryViewersSnapshot(
            storyId = "s_me",
            viewCount = 2,
            reactionCount = 1,
            reactionCounts = listOf(StoryReactionSummary("❤️", 1)),
            viewers = listOf(
                StoryViewer("u2", "Bob", viewedAtMs = now - 60_000L, reaction = "❤️", reactedAtMs = now - 30_000L),
                StoryViewer("u3", "Carol", viewedAtMs = now - 120_000L),
            ),
            hasMore = true,
        )
        controller.applyLoadedViewers("s_me", snapshot)
        controller.applySyncedFeed(
            StoryFeedSnapshot(StoryStoreData(), serverTimeMs = now),
            expectedVersion = controller.mutationVersion,
            viewerId = "me",
        )
        assertFalse(controller.showViewersDialog)

        var retried = false
        compose.setContent {
            MaterialTheme {
                StoryViewersDialog(
                    snapshot = snapshot,
                    isLoading = false,
                    error = null,
                    onRetry = { retried = true },
                    onDismiss = {},
                    nowMsProvider = { now },
                )
            }
        }
        compose.onNodeWithTag("storyViewersList").assertExists()
        compose.onNodeWithText("❤️ 1").assertExists()
        compose.onNodeWithText("Bob").assertExists()
        compose.onNodeWithText("Carol").assertExists()
        compose.onNodeWithText(
            context.resources.getQuantityString(
                R.plurals.story_viewers_truncated_hint,
                StoryPolicy.MAX_VIEWERS_LIST_LIMIT,
                StoryPolicy.MAX_VIEWERS_LIST_LIMIT,
            ),
        ).assertExists()
        assertFalse(retried)
    }

    @Test
    fun `story viewer state helpers govern auto advance, progress, expiry, and labels`() {
        assertEquals(StoryImageLoadState.LOADING, initialStoryImageLoadState(hasImage = true))
        assertEquals(StoryImageLoadState.READY, initialStoryImageLoadState(hasImage = false))

        assertTrue(
            shouldAutoAdvanceStory(
                enableAutoAdvance = true,
                isPaused = false,
                showPrivacyMenu = false,
                showDeleteConfirm = false,
                isViewersOpen = false,
                isImageLoading = false,
            ),
        )
        assertFalse(
            shouldAutoAdvanceStory(
                enableAutoAdvance = true,
                isPaused = false,
                showPrivacyMenu = true,
                showDeleteConfirm = false,
                isViewersOpen = false,
                isImageLoading = false,
            ),
        )
        assertFalse(
            shouldAutoAdvanceStory(
                enableAutoAdvance = true,
                isPaused = false,
                showPrivacyMenu = false,
                showDeleteConfirm = false,
                isViewersOpen = false,
                isImageLoading = true,
            ),
        )

        assertEquals(1f, storyProgressFillFraction(segmentIndex = 0, activeStoryIndex = 1, currentProgress = 0.4f), 0.0001f)
        assertEquals(0.4f, storyProgressFillFraction(segmentIndex = 1, activeStoryIndex = 1, currentProgress = 0.4f), 0.0001f)
        assertEquals(0f, storyProgressFillFraction(segmentIndex = 2, activeStoryIndex = 1, currentProgress = 0.4f), 0.0001f)

        val expiringInHours = Story(
            id = "s_hours",
            authorId = "me",
            authorName = "Alice",
            text = "Hours",
            privacy = StoryPrivacy.EVERYONE,
            createdAtMs = baseTime,
            expiresAtMs = baseTime + 2L * StoryPolicy.HOUR_MS,
        )
        val expiringInMinutes = expiringInHours.copy(
            id = "s_minutes",
            expiresAtMs = baseTime + 15L * 60_000L,
        )
        val expired = expiringInHours.copy(
            id = "s_expired",
            expiresAtMs = baseTime - 1L,
        )
        assertEquals(StoryExpiryLabel.Hours(2), resolveStoryExpiryLabel(expiringInHours, baseTime))
        assertEquals(StoryExpiryLabel.Minutes(15), resolveStoryExpiryLabel(expiringInMinutes, baseTime))
        assertEquals(StoryExpiryLabel.Expired, resolveStoryExpiryLabel(expired, baseTime))

        assertEquals("2h · Contacts", formatStoryMetaLabel("2h", "Contacts", viewCountLabel = null))
        assertEquals("2h · Contacts · 3 views", formatStoryMetaLabel("2h", "Contacts", viewCountLabel = "3 views"))
        assertEquals("4 views", formatStoryViewersPillLabel("4 views", reactionCountLabel = null))
        assertEquals("4 views · 2 reactions", formatStoryViewersPillLabel("4 views", reactionCountLabel = "2 reactions"))
    }

    @Test
    fun `story viewer stays split into focused files`() {
        val storiesDir = sequenceOf(
            File("src/main/java/com/maodouchat/ui/screen/stories"),
            File("app/src/main/java/com/maodouchat/ui/screen/stories"),
        ).first { it.isDirectory }
        val splitFiles = listOf(
            "StoryViewerDialog.kt",
            "StoryViewerState.kt",
            "StoryViewerMediaLayer.kt",
            "StoryViewerHeader.kt",
            "StoryViewerFooter.kt",
        )
        splitFiles.forEach { fileName ->
            val file = File(storiesDir, fileName)
            assertTrue("Expected $fileName to exist", file.isFile)
            val lineCount = file.readLines().size
            assertTrue("$fileName should stay under 400 lines, got $lineCount", lineCount < 400)
        }
    }

    @Test
    fun `composer previews selected voice, disables photo, publishes voice, and removes voice`() {
        var publishedVoicePath: String? = null
        var publishedVoiceDuration: Long? = null
        val initialVoicePath = File(context.cacheDir, "story_ui_test.m4a").apply {
            writeBytes(byteArrayOf(1, 2, 3, 4))
        }.absolutePath

        compose.setContent {
            MaterialTheme {
                StoryComposerDialog(
                    error = null,
                    initialVoicePath = initialVoicePath,
                    initialVoiceDurationMs = 5_200L,
                    onClearError = {},
                    onPublish = { _, _, _, _, _, _ -> },
                    onPublishVoice = { _, _, _, _, _, path, durationMs ->
                        publishedVoicePath = path
                        publishedVoiceDuration = durationMs
                    },
                    onDismiss = {},
                )
            }
        }

        compose.onNodeWithTag("storyComposerVoicePreview").assertExists()
        compose.onNodeWithText(context.getString(R.string.story_text_optional_label)).assertExists()
        compose.onNodeWithText(context.getString(R.string.story_rerecord_voice)).assertExists()
        compose.onNodeWithText(context.getString(R.string.story_publish)).performScrollTo().performClick()
        assertEquals(initialVoicePath, publishedVoicePath)
        assertEquals(5_200L, publishedVoiceDuration)

        compose.onNodeWithTag("storyComposerRemoveVoice").performScrollTo().performClick()
        compose.onNodeWithTag("storyComposerVoicePreview").assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.story_text_label)).assertExists()
        assertFalse(File(initialVoicePath).exists())
    }

    @Test
    fun `viewer handles voice story error retry and load state helpers`() {
        assertEquals(StoryVoiceLoadState.LOADING, initialStoryVoiceLoadState(hasVoice = true))
        assertEquals(StoryVoiceLoadState.READY, initialStoryVoiceLoadState(hasVoice = false))
        assertFalse(
            shouldAutoAdvanceStory(
                enableAutoAdvance = true,
                isPaused = false,
                showPrivacyMenu = false,
                showDeleteConfirm = false,
                isViewersOpen = false,
                isImageLoading = false,
                isVoiceLoading = true,
            ),
        )

        val voiceStory = Story(
            id = "voice_s1",
            authorId = "bob",
            authorName = "Bob",
            text = "Quick note",
            privacy = StoryPrivacy.CONTACTS,
            createdAtMs = baseTime,
            expiresAtMs = baseTime + StoryPolicy.DEFAULT_TTL_MS,
            mediaType = StoryMediaType.VOICE,
            voiceUrl = "https://api.example.com/api/files/story-voice/story_voice_bob_1234abcd.m4a",
            mediaDurationMs = 7_000L,
        )
        val ring = StoryRing(
            authorId = "bob",
            authorName = "Bob",
            authorAvatar = null,
            isMine = false,
            stories = listOf(voiceStory),
            hasUnseen = true,
            latestCreatedAtMs = baseTime,
        )
        var attempts = 0

        compose.setContent {
            MaterialTheme {
                StoryViewerDialog(
                    ring = ring,
                    story = voiceStory,
                    storyIndex = 0,
                    isPaused = false,
                    onTogglePause = {},
                    onPrevious = {},
                    onNext = {},
                    onMarkViewed = {},
                    onAddStory = {},
                    onChangePrivacy = {},
                    onDelete = {},
                    onDismiss = {},
                    resolveVoiceFile = {
                        attempts += 1
                        Result.failure(IllegalStateException("offline"))
                    },
                    nowMsProvider = { baseTime },
                    enableAutoAdvance = false,
                )
            }
        }

        compose.waitForIdle()
        assertEquals(1, attempts)
        compose.onNodeWithTag("storyViewerVoiceError").assertExists()
        compose.onNodeWithText(context.getString(R.string.story_voice_retry)).performClick()
        compose.waitForIdle()
        assertEquals(2, attempts)
    }

    @Test
    fun `composer previews selected video, publishes video, and removes video`() {
        var publishedVideoUri: String? = null
        var publishedVideoDuration: Long? = null
        val initialVideoUri = "content://media/external/video/media/42"

        compose.setContent {
            MaterialTheme {
                StoryComposerDialog(
                    error = null,
                    initialVideoUri = initialVideoUri,
                    initialVideoDurationMs = 7_500L,
                    onClearError = {},
                    onPublish = { _, _, _, _, _, _ -> },
                    onPublishVideo = { _, _, _, _, _, uri, durationMs ->
                        publishedVideoUri = uri
                        publishedVideoDuration = durationMs
                    },
                    onDismiss = {},
                )
            }
        }

        compose.onNodeWithTag("storyComposerVideoPreview").assertExists()
        compose.onNodeWithTag("storyComposerVideoBadge").assertExists()
        compose.onNodeWithText(context.getString(R.string.story_text_optional_label)).assertExists()
        compose.onNodeWithText(context.getString(R.string.story_change_video)).assertExists()
        compose.onNodeWithText(context.getString(R.string.story_publish)).performScrollTo().performClick()
        assertEquals(initialVideoUri, publishedVideoUri)
        assertEquals(7_500L, publishedVideoDuration)

        compose.onNodeWithTag("storyComposerRemoveVideo").performScrollTo().performClick()
        compose.onNodeWithTag("storyComposerVideoPreview").assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.story_text_label)).assertExists()
    }

    @Test
    fun `viewer handles video story error retry and load state helpers`() {
        assertEquals(StoryVideoLoadState.LOADING, initialStoryVideoLoadState(hasVideo = true))
        assertEquals(StoryVideoLoadState.READY, initialStoryVideoLoadState(hasVideo = false))
        assertFalse(
            shouldAutoAdvanceStory(
                enableAutoAdvance = true,
                isPaused = false,
                showPrivacyMenu = false,
                showDeleteConfirm = false,
                isViewersOpen = false,
                isImageLoading = false,
                isVoiceLoading = false,
                isVideoLoading = true,
            ),
        )

        val videoStory = Story(
            id = "video_s1",
            authorId = "bob",
            authorName = "Bob",
            text = "Clip note",
            privacy = StoryPrivacy.CONTACTS,
            createdAtMs = baseTime,
            expiresAtMs = baseTime + StoryPolicy.DEFAULT_TTL_MS,
            mediaType = StoryMediaType.VIDEO,
            videoUrl = "https://api.example.com/api/files/story-video/story_video_bob_1234abcd.mp4",
            mediaWidth = 720,
            mediaHeight = 1280,
            mediaDurationMs = 7_500L,
        )
        val ring = StoryRing(
            authorId = "bob",
            authorName = "Bob",
            authorAvatar = null,
            isMine = false,
            stories = listOf(videoStory),
            hasUnseen = true,
            latestCreatedAtMs = baseTime,
        )
        var attempts = 0

        compose.setContent {
            MaterialTheme {
                StoryViewerDialog(
                    ring = ring,
                    story = videoStory,
                    storyIndex = 0,
                    isPaused = false,
                    onTogglePause = {},
                    onPrevious = {},
                    onNext = {},
                    onMarkViewed = {},
                    onAddStory = {},
                    onChangePrivacy = {},
                    onDelete = {},
                    onDismiss = {},
                    resolveVideoFile = {
                        attempts += 1
                        Result.failure(IllegalStateException("offline"))
                    },
                    nowMsProvider = { baseTime },
                    enableAutoAdvance = false,
                )
            }
        }

        compose.waitForIdle()
        assertEquals(1, attempts)
        compose.onNodeWithTag("storyViewerVideoError").assertExists()
        compose.onNodeWithText(context.getString(R.string.story_video_retry)).performClick()
        compose.waitForIdle()
        assertEquals(2, attempts)
    }
}
