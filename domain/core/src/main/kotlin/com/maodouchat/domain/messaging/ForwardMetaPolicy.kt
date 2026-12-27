package com.maodouchat.domain.messaging

import com.maodouchat.core.model.MessageMeta

/**
 * Metadata crossing a forward must be self-contained in the target conversation.
 *
 * Reply/mention ids, local AI/translation state, bot keyboards, and view-once progress all
 * reference the source message or source chat. Copying them wholesale makes the target render
 * "replied message not found", pings members that may not exist there, or leaks local state.
 */
object ForwardMetaPolicy {
    fun scrub(source: MessageMeta, sourceName: String?): MessageMeta = source.copy(
        mentions = emptyList(),
        replyToId = null,
        forwardedFrom = source.forwardedFrom ?: sourceName,
        voiceTranscript = null,
        translations = emptyMap(),
        preferredTranslationLanguage = null,
        aiImageAnalyses = emptyMap(),
        preferredImageAnalysisMode = null,
        aiFileAnalyses = emptyMap(),
        preferredFileAnalysisMode = null,
        aiFileLastQuestion = null,
        aiAssisted = false,
        aiAssistantMode = null,
        viewOnceOpened = false,
        spoilerRevealed = false,
        inlineKeyboard = emptyList(),
        forceReply = false,
        topicId = null,
    )
}
