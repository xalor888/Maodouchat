// Fuzz / random-oracle tests for chatMessagePreviewTextResId (checklist line 931,
// 234th block). Test-only, zero production changes. Oracle is the hand-written
// enum -> R.string table read from the production file; the pinned test nails
// all 12 entries so a swapped resource shows up even if the random draw misses it.
package com.maodouchat.ui.screen.chatdetail

import com.maodouchat.R
import com.maodouchat.domain.messaging.ChatMessagePreviewText
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private fun previewResIdOracle234a(key: ChatMessagePreviewText): Int = when (key) {
    ChatMessagePreviewText.NUDGE_YOU_NUDGED -> R.string.chat_nudge_you_nudged
    ChatMessagePreviewText.NUDGE_THEY_NUDGED_YOU -> R.string.chat_nudge_they_nudged_you
    ChatMessagePreviewText.NUDGE_THEY_NUDGED_TARGET -> R.string.chat_nudge_they_nudged_target
    ChatMessagePreviewText.PREVIEW_ENCRYPTED -> R.string.message_preview_encrypted
    ChatMessagePreviewText.PREVIEW_IMAGE -> R.string.message_preview_image
    ChatMessagePreviewText.PREVIEW_GIF -> R.string.message_preview_gif
    ChatMessagePreviewText.PREVIEW_STICKER -> R.string.message_preview_sticker
    ChatMessagePreviewText.PREVIEW_LOCATION -> R.string.message_preview_location
    ChatMessagePreviewText.PREVIEW_VOICE -> R.string.message_preview_voice
    ChatMessagePreviewText.PREVIEW_VIDEO -> R.string.message_preview_video
    ChatMessagePreviewText.PREVIEW_FILE -> R.string.message_preview_file
    ChatMessagePreviewText.MESSAGE_REVOKED_PLACEHOLDER -> R.string.chat_message_revoked_placeholder
}

class ChatMessagePreviewTextMappingFuzzTest {

    @Test
    fun randomResIdMatchesOracle() {
        val entries = ChatMessagePreviewText.entries
        val r = Random(234101)
        repeat(300) {
            val key = entries[r.nextInt(entries.size)]
            assertEquals(previewResIdOracle234a(key), chatMessagePreviewTextResId(key), key.name)
        }
    }

    @Test
    fun pinnedAllEntries() {
        assertEquals(12, ChatMessagePreviewText.entries.size)
        assertEquals(R.string.chat_nudge_you_nudged, chatMessagePreviewTextResId(ChatMessagePreviewText.NUDGE_YOU_NUDGED))
        assertEquals(R.string.chat_nudge_they_nudged_you, chatMessagePreviewTextResId(ChatMessagePreviewText.NUDGE_THEY_NUDGED_YOU))
        assertEquals(R.string.chat_nudge_they_nudged_target, chatMessagePreviewTextResId(ChatMessagePreviewText.NUDGE_THEY_NUDGED_TARGET))
        assertEquals(R.string.message_preview_encrypted, chatMessagePreviewTextResId(ChatMessagePreviewText.PREVIEW_ENCRYPTED))
        assertEquals(R.string.message_preview_image, chatMessagePreviewTextResId(ChatMessagePreviewText.PREVIEW_IMAGE))
        assertEquals(R.string.message_preview_gif, chatMessagePreviewTextResId(ChatMessagePreviewText.PREVIEW_GIF))
        assertEquals(R.string.message_preview_sticker, chatMessagePreviewTextResId(ChatMessagePreviewText.PREVIEW_STICKER))
        assertEquals(R.string.message_preview_location, chatMessagePreviewTextResId(ChatMessagePreviewText.PREVIEW_LOCATION))
        assertEquals(R.string.message_preview_voice, chatMessagePreviewTextResId(ChatMessagePreviewText.PREVIEW_VOICE))
        assertEquals(R.string.message_preview_video, chatMessagePreviewTextResId(ChatMessagePreviewText.PREVIEW_VIDEO))
        assertEquals(R.string.message_preview_file, chatMessagePreviewTextResId(ChatMessagePreviewText.PREVIEW_FILE))
        assertEquals(R.string.chat_message_revoked_placeholder, chatMessagePreviewTextResId(ChatMessagePreviewText.MESSAGE_REVOKED_PLACEHOLDER))
    }

    @Test
    fun distinctResIds() {
        val ids = ChatMessagePreviewText.entries.map { chatMessagePreviewTextResId(it) }
        assertEquals(12, ids.toSet().size)
    }

    @Test
    fun nonZeroResIds() {
        assertTrue(ChatMessagePreviewText.entries.all { chatMessagePreviewTextResId(it) != 0 })
    }
}
