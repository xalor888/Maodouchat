// Fuzz / random-oracle tests for chatMessageMutationTextResId (checklist line 931,
// 234th block). Test-only, zero production changes. Oracle is the hand-written
// enum -> R.string table read from the production file; the pinned test nails
// all 10 entries so a swapped resource shows up even if the random draw misses it.
package com.maodouchat.ui.screen.chatdetail

import com.maodouchat.R
import com.maodouchat.domain.messaging.ChatMessageMutationText
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private fun mutationResIdOracle234b(key: ChatMessageMutationText): Int = when (key) {
    ChatMessageMutationText.FEATURE_DISABLED -> R.string.feature_disabled_by_admin
    ChatMessageMutationText.SESSION_EXPIRED -> R.string.error_session_expired
    ChatMessageMutationText.DELETE_SERVER_FAILED -> R.string.chat_delete_server_failed
    ChatMessageMutationText.MESSAGE_REVOKED_PLACEHOLDER -> R.string.chat_message_revoked_placeholder
    ChatMessageMutationText.REVOKE_FAILED -> R.string.chat_revoke_failed
    ChatMessageMutationText.EDIT_EMPTY -> R.string.chat_edit_empty
    ChatMessageMutationText.EDIT_NOT_ALLOWED -> R.string.chat_edit_not_allowed
    ChatMessageMutationText.EDIT_FAILED -> R.string.chat_edit_failed
    ChatMessageMutationText.MUTATION_COMMITTED_LOCAL_SYNC_PENDING -> R.string.chat_mutation_committed_local_sync_pending
    ChatMessageMutationText.REACTION_FAILED -> R.string.chat_reaction_failed
}

class ChatMessageMutationTextMappingFuzzTest {

    @Test
    fun randomResIdMatchesOracle() {
        val entries = ChatMessageMutationText.entries
        val r = Random(234102)
        repeat(300) {
            val key = entries[r.nextInt(entries.size)]
            assertEquals(mutationResIdOracle234b(key), chatMessageMutationTextResId(key), key.name)
        }
    }

    @Test
    fun pinnedAllEntries() {
        assertEquals(10, ChatMessageMutationText.entries.size)
        assertEquals(R.string.feature_disabled_by_admin, chatMessageMutationTextResId(ChatMessageMutationText.FEATURE_DISABLED))
        assertEquals(R.string.error_session_expired, chatMessageMutationTextResId(ChatMessageMutationText.SESSION_EXPIRED))
        assertEquals(R.string.chat_delete_server_failed, chatMessageMutationTextResId(ChatMessageMutationText.DELETE_SERVER_FAILED))
        assertEquals(R.string.chat_message_revoked_placeholder, chatMessageMutationTextResId(ChatMessageMutationText.MESSAGE_REVOKED_PLACEHOLDER))
        assertEquals(R.string.chat_revoke_failed, chatMessageMutationTextResId(ChatMessageMutationText.REVOKE_FAILED))
        assertEquals(R.string.chat_edit_empty, chatMessageMutationTextResId(ChatMessageMutationText.EDIT_EMPTY))
        assertEquals(R.string.chat_edit_not_allowed, chatMessageMutationTextResId(ChatMessageMutationText.EDIT_NOT_ALLOWED))
        assertEquals(R.string.chat_edit_failed, chatMessageMutationTextResId(ChatMessageMutationText.EDIT_FAILED))
        assertEquals(R.string.chat_mutation_committed_local_sync_pending, chatMessageMutationTextResId(ChatMessageMutationText.MUTATION_COMMITTED_LOCAL_SYNC_PENDING))
        assertEquals(R.string.chat_reaction_failed, chatMessageMutationTextResId(ChatMessageMutationText.REACTION_FAILED))
    }

    @Test
    fun distinctResIds() {
        val ids = ChatMessageMutationText.entries.map { chatMessageMutationTextResId(it) }
        assertEquals(10, ids.toSet().size)
    }

    @Test
    fun nonZeroResIds() {
        assertTrue(ChatMessageMutationText.entries.all { chatMessageMutationTextResId(it) != 0 })
    }
}
