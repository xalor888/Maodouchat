package com.maodouchat.ui.screen.chatdetail

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.maodouchat.R
import com.maodouchat.domain.conversation.ChatTopic

@Composable
internal fun ChatDetailMessageViewInTopicAction(
    topic: ChatTopic,
    onClick: () -> Unit,
) {
    MessageActionSheetItem(
        label = stringResource(R.string.chat_view_in_topic),
        subtitle = "${topic.iconEmoji} ${topic.title}",
        onClick = onClick,
    )
}

@Composable
internal fun ChatDetailMessageAssignTopicAction(
    assignedTopic: ChatTopic?,
    onClick: () -> Unit,
) {
    MessageActionSheetItem(
        label = stringResource(R.string.chat_topic_move_to),
        subtitle = assignedTopic?.let { "${it.iconEmoji} ${it.title}" }
            ?: stringResource(R.string.chat_topic_unassigned),
        onClick = onClick,
    )
}
