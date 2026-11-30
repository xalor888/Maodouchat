package com.maodouchat.ai

import com.maodouchat.core.model.Message

/**
 * Message windows for AI pipelines.
 *
 * `MessageDao.getSearchableMessagesForChat` returns newest-first (ORDER BY timestamp DESC).
 * Several pipelines used `takeLast(n)`, which selects the oldest rows of that window and
 * hands them to the model in reverse chronological order.
 */
internal object AiMessageWindow {

    fun latestChronological(messagesNewestFirst: List<Message>, limit: Int): List<Message> =
        if (limit <= 0) emptyList() else messagesNewestFirst.take(limit).reversed()

    fun chronological(messagesNewestFirst: List<Message>): List<Message> =
        messagesNewestFirst.reversed()
}
