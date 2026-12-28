package com.maodouchat.ui.screen.stories

import com.maodouchat.domain.conversation.StoryBackgroundPreset
import com.maodouchat.domain.conversation.StoryPrivacy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StoryComposerStateTest {

    @Test
    fun `resolveInitialComposerMedia honors video voice image precedence and positive duration`() {
        assertEquals(
            StoryComposerMedia.Video("content://video/1", 4_000L),
            resolveInitialComposerMedia(
                imageUri = "content://image/1",
                voicePath = "/tmp/voice.m4a",
                voiceDurationMs = 3_000L,
                videoUri = "content://video/1",
                videoDurationMs = 4_000L,
            ),
        )
        assertEquals(
            StoryComposerMedia.Voice("/tmp/voice.m4a", 3_000L),
            resolveInitialComposerMedia(
                imageUri = "content://image/1",
                voicePath = "/tmp/voice.m4a",
                voiceDurationMs = 3_000L,
                videoUri = "content://video/1",
                videoDurationMs = 0L,
            ),
        )
        assertEquals(
            StoryComposerMedia.Image("content://image/1"),
            resolveInitialComposerMedia(
                imageUri = "content://image/1",
                voicePath = "/tmp/voice.m4a",
                voiceDurationMs = null,
                videoUri = "",
                videoDurationMs = 5_000L,
            ),
        )
        assertEquals(
            StoryComposerMedia.None,
            resolveInitialComposerMedia(null, null, null, null, null),
        )
    }

    @Test
    fun `media transitions stay mutually exclusive and clean up replaced temp voice files`() {
        val deleted = mutableListOf<String?>()
        val state = StoryComposerDraftState(
            initialMedia = StoryComposerMedia.Voice("/cache/v1.m4a", 2_000L),
            deleteTempVoice = { deleted += it },
        )

        assertTrue(state.recordVoice("/cache/v1.m4a", 2_500L))
        assertTrue(deleted.isEmpty())
        assertEquals(StoryComposerMedia.Voice("/cache/v1.m4a", 2_500L), state.media)

        assertTrue(state.recordVoice("/cache/v2.m4a", 3_000L))
        assertEquals(listOf<String?>("/cache/v1.m4a"), deleted)

        assertTrue(state.selectImage("content://image/2"))
        assertEquals(listOf<String?>("/cache/v1.m4a", "/cache/v2.m4a"), deleted)
        assertEquals(StoryComposerMedia.Image("content://image/2"), state.media)

        state.removeImage()
        assertEquals(StoryComposerMedia.None, state.media)
    }

    @Test
    fun `stale video selection token is ignored after switching media or dismissing`() {
        val deleted = mutableListOf<String?>()
        val state = StoryComposerDraftState(deleteTempVoice = { deleted += it })

        val videoToken = state.beginVideoSelection()
        assertTrue(state.isSelectionActive(videoToken))
        assertTrue(state.selectImage("content://image/fast"))
        assertFalse(state.isSelectionActive(videoToken))
        assertFalse(state.commitVideoSelection(videoToken, "content://video/slow", 5_000L))
        assertEquals(StoryComposerMedia.Image("content://image/fast"), state.media)

        val secondVideoToken = state.beginVideoSelection()
        state.setRecording(true)
        assertFalse(state.isSelectionActive(secondVideoToken))
        assertFalse(state.commitVideoSelection(secondVideoToken, "content://video/late", 5_000L))
        assertTrue(state.isRecordingVoice)

        assertTrue(state.dismiss(isPublishing = false))
        assertFalse(state.isRecordingVoice)

        val thirdVideoToken = state.beginVideoSelection()
        assertTrue(state.commitVideoSelection(thirdVideoToken, "content://video/ok", 6_000L))
        assertEquals(StoryComposerMedia.Video("content://video/ok", 6_000L), state.media)
        assertFalse(state.dismiss(isPublishing = true))
        assertEquals(StoryComposerMedia.Video("content://video/ok", 6_000L), state.media)
        assertTrue(state.dismiss(isPublishing = false))
        assertEquals(StoryComposerMedia.None, state.media)
        assertTrue(deleted.isEmpty())
    }

    @Test
    fun `dispatchPublish routes each media variant to its dedicated callback`() {
        val events = mutableListOf<String>()
        val invokeDispatch: (StoryComposerMedia) -> Unit = { media ->
            StoryComposerDraftState(initialMedia = media).dispatchPublish(
                text = "Hello",
                caption = "Cap",
                backgroundPresetId = StoryBackgroundPreset.SUNSET.id,
                privacy = StoryPrivacy.EVERYONE,
                ttlHours = 12,
                onPublishTextOrImage = { _, _, _, _, _, uri -> events += "text_or_image:${uri ?: "none"}" },
                onPublishVoice = { _, _, _, _, _, path, duration -> events += "voice:$path:$duration" },
                onPublishVideo = { _, _, _, _, _, uri, duration -> events += "video:$uri:$duration" },
            )
        }

        invokeDispatch(StoryComposerMedia.None)
        invokeDispatch(StoryComposerMedia.Image("content://img/1"))
        invokeDispatch(StoryComposerMedia.Voice("/cache/v.m4a", 3_000L))
        invokeDispatch(StoryComposerMedia.Video("content://vid/1", 7_000L))

        assertEquals(
            listOf(
                "text_or_image:none",
                "text_or_image:content://img/1",
                "voice:/cache/v.m4a:3000",
                "video:content://vid/1:7000",
            ),
            events,
        )
    }

    @Test
    fun `removeVoice deletes temp file and clears media`() {
        val deleted = mutableListOf<String?>()
        val state = StoryComposerDraftState(
            initialMedia = StoryComposerMedia.Voice("/cache/voice.m4a", 4_000L),
            deleteTempVoice = { deleted += it },
        )
        state.removeVoice()
        assertEquals(listOf<String?>("/cache/voice.m4a"), deleted)
        assertEquals(StoryComposerMedia.None, state.media)
        assertNull((state.media as? StoryComposerMedia.Voice)?.path)
    }
}
