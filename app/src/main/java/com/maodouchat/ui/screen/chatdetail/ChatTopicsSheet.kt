package com.maodouchat.ui.screen.chatdetail

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.MarkChatRead
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import com.maodouchat.R
import com.maodouchat.domain.conversation.ChatTopic
import com.maodouchat.domain.conversation.ChatTopicPolicy
import com.maodouchat.domain.conversation.ChatTopicSummary
import com.maodouchat.domain.conversation.ChatTopicValidationError
import com.maodouchat.domain.conversation.UnreadBadgePolicy
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatTopicsSheet(
    summaries: List<ChatTopicSummary>,
    onDismiss: () -> Unit,
    onOpenTopic: (String) -> Unit,
    onCreateTopic: () -> Unit,
    onEditTopic: (ChatTopic) -> Unit,
    onTogglePin: (String) -> Unit,
    onToggleClosed: (String) -> Unit,
    onDeleteTopic: (String) -> Unit,
    isSyncedGroup: Boolean = false,
    canManageTopics: Boolean = true,
    isBusy: Boolean = false,
    error: ChatTopicValidationError? = null,
    onClearError: () -> Unit = {},
    onMarkTopicRead: ((String) -> Unit)? = null,
    onMarkTopicUnread: ((String) -> Unit)? = null,
    onMarkAllRead: (() -> Unit)? = null,
) {
    val palette = LocalChatPalette.current
    val unreadTopicsCount = ChatTopicPolicy.totalUnreadTopics(summaries)
    var showUnreadOnly by remember { mutableStateOf(false) }
    val displayedSummaries = if (showUnreadOnly) {
        summaries.filter { it.hasUnread }
    } else {
        summaries
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = MaodouDesign.Group.mediaMaxHeight)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = MaodouDesign.Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
        ) {
            TopicsSheetHeader(
                unreadTopicsCount = unreadTopicsCount,
                canManageTopics = canManageTopics,
                isBusy = isBusy,
                onCreateTopic = onCreateTopic,
                onMarkAllRead = onMarkAllRead,
            )
            if (summaries.isNotEmpty() && (unreadTopicsCount > 0 || showUnreadOnly)) {
                TopicsUnreadFilterRow(
                    showUnreadOnly = showUnreadOnly,
                    unreadTopicsCount = unreadTopicsCount,
                    onSelectFilter = { showUnreadOnly = it },
                )
            }
            Text(
                text = stringResource(
                    if (isSyncedGroup) R.string.chat_topics_synced_hint else R.string.chat_topics_local_hint,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = palette.textSecondary,
            )
            if (isSyncedGroup && !canManageTopics) {
                Text(
                    text = stringResource(R.string.chat_topics_member_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textHint,
                )
            }
            if (error != null) {
                ChatTopicErrorBanner(error = error, onDismiss = onClearError)
            }
            when {
                summaries.isEmpty() -> TopicsEmptyState(
                    canManageTopics = canManageTopics,
                    isBusy = isBusy,
                    onCreateTopic = onCreateTopic,
                )
                displayedSummaries.isEmpty() -> TopicsFilteredEmptyState(
                    onShowAll = { showUnreadOnly = false },
                )
                else -> displayedSummaries.forEachIndexed { index, summary ->
                    TopicSummaryRow(
                        summary = summary,
                        canManageTopics = canManageTopics,
                        isBusy = isBusy,
                        onOpen = { onOpenTopic(summary.topic.id) },
                        onEdit = { onEditTopic(summary.topic) },
                        onTogglePin = { onTogglePin(summary.topic.id) },
                        onToggleClosed = { onToggleClosed(summary.topic.id) },
                        onDelete = { onDeleteTopic(summary.topic.id) },
                        onMarkRead = onMarkTopicRead?.let { callback -> { callback(summary.topic.id) } },
                        onMarkUnread = onMarkTopicUnread?.let { callback -> { callback(summary.topic.id) } },
                    )
                    if (index < displayedSummaries.lastIndex) {
                        HorizontalDivider(color = palette.divider)
                    }
                }
            }
            Spacer(modifier = Modifier.navigationBarsPadding())
        }
    }
}

@Composable
private fun TopicsSheetHeader(
    unreadTopicsCount: Int,
    canManageTopics: Boolean,
    isBusy: Boolean,
    onCreateTopic: () -> Unit,
    onMarkAllRead: (() -> Unit)?,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs),
            modifier = Modifier.weight(1f),
        ) {
            Text(
                text = stringResource(R.string.chat_topics_title),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.semantics { heading() },
            )
            if (unreadTopicsCount > 0) {
                TopicUnreadCountPill(count = unreadTopicsCount)
            }
        }
        if (unreadTopicsCount > 0 && onMarkAllRead != null) {
            TextButton(onClick = onMarkAllRead, enabled = !isBusy) {
                Icon(
                    imageVector = Icons.Outlined.MarkChatRead,
                    contentDescription = null,
                    modifier = Modifier.size(MaodouDesign.Size.iconDense),
                )
                Spacer(modifier = Modifier.width(MaodouDesign.Spacing.xs))
                Text(stringResource(R.string.chat_topics_mark_all_read))
            }
        }
        if (canManageTopics) {
            TextButton(onClick = onCreateTopic, enabled = !isBusy) {
                Icon(
                    imageVector = Icons.Outlined.Add,
                    contentDescription = null,
                    modifier = Modifier.size(MaodouDesign.Size.iconDense),
                )
                Spacer(modifier = Modifier.width(MaodouDesign.Spacing.xs))
                Text(stringResource(R.string.chat_topic_create))
            }
        }
    }
}

@Composable
private fun TopicsUnreadFilterRow(
    showUnreadOnly: Boolean,
    unreadTopicsCount: Int,
    onSelectFilter: (Boolean) -> Unit,
) {
    val unreadLabel = stringResource(R.string.chat_topics_filter_unread)
    Row(
        horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FilterChip(
            selected = !showUnreadOnly,
            onClick = { onSelectFilter(false) },
            label = { Text(stringResource(R.string.chat_topics_filter_all)) },
        )
        FilterChip(
            selected = showUnreadOnly,
            onClick = { onSelectFilter(true) },
            label = {
                Text(
                    if (unreadTopicsCount > 0) {
                        "$unreadLabel ${UnreadBadgePolicy.format(unreadTopicsCount)}"
                    } else {
                        unreadLabel
                    },
                )
            },
        )
    }
}

@Composable
private fun TopicsEmptyState(
    canManageTopics: Boolean,
    isBusy: Boolean,
    onCreateTopic: () -> Unit,
) {
    val palette = LocalChatPalette.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = MaodouDesign.Spacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
    ) {
        Text(
            text = stringResource(R.string.chat_topics_empty_title),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = stringResource(R.string.chat_topics_empty_subtitle),
            style = MaterialTheme.typography.bodySmall,
            color = palette.textHint,
        )
        if (canManageTopics) {
            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xs))
            OutlinedButton(onClick = onCreateTopic, enabled = !isBusy) {
                Icon(
                    imageVector = Icons.Outlined.Add,
                    contentDescription = null,
                    modifier = Modifier.size(MaodouDesign.Size.iconDense),
                )
                Spacer(modifier = Modifier.width(MaodouDesign.Spacing.xs))
                Text(stringResource(R.string.chat_topic_create))
            }
        }
    }
}

@Composable
private fun TopicsFilteredEmptyState(
    onShowAll: () -> Unit,
) {
    val palette = LocalChatPalette.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = MaodouDesign.Spacing.lg),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs),
    ) {
        Text(
            text = stringResource(R.string.chat_topics_filter_unread_empty),
            style = MaterialTheme.typography.bodyMedium,
            color = palette.textSecondary,
        )
        TextButton(onClick = onShowAll) {
            Text(stringResource(R.string.chat_topics_show_all))
        }
    }
}

@Composable
internal fun TopicUnreadCountPill(
    count: Int,
    modifier: Modifier = Modifier,
) {
    val palette = LocalChatPalette.current
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .heightIn(min = MaodouDesign.Size.iconCompact)
            .clip(CircleShape)
            .background(palette.unreadRed)
            .padding(horizontal = MaodouDesign.Spacing.tight),
    ) {
        Text(
            text = UnreadBadgePolicy.format(count),
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.onError,
            maxLines = 1,
        )
    }
}

@Composable
internal fun TopicUnreadDot(
    modifier: Modifier = Modifier,
) {
    val palette = LocalChatPalette.current
    val cd = stringResource(R.string.chat_topic_unread_dot_cd)
    Box(
        modifier = modifier
            .size(MaodouDesign.Spacing.compact)
            .clip(CircleShape)
            .background(palette.unreadRed)
            .semantics { contentDescription = cd },
    )
}

@Composable
internal fun ChatTopicErrorBanner(
    error: ChatTopicValidationError,
    onDismiss: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(MaodouDesign.Radius.control))
            .background(MaterialTheme.colorScheme.errorContainer)
            .padding(horizontal = MaodouDesign.Spacing.md, vertical = MaodouDesign.Spacing.xs),
    ) {
        Text(
            text = chatTopicErrorMessage(error),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onErrorContainer,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onDismiss) {
            Text(stringResource(R.string.common_cancel))
        }
    }
}

@Composable
internal fun chatTopicErrorMessage(error: ChatTopicValidationError): String = when (error) {
    ChatTopicValidationError.BLANK_TITLE -> stringResource(R.string.chat_topic_error_blank)
    ChatTopicValidationError.TITLE_TOO_LONG -> pluralStringResource(
        R.plurals.chat_topic_error_too_long,
        ChatTopicPolicy.MAX_TITLE_LENGTH,
        ChatTopicPolicy.MAX_TITLE_LENGTH,
    )
    ChatTopicValidationError.DUPLICATE_TITLE -> stringResource(R.string.chat_topic_error_duplicate)
    ChatTopicValidationError.LIMIT_REACHED -> stringResource(
        R.string.chat_topic_error_limit,
        ChatTopicPolicy.MAX_TOPICS_PER_CHAT,
    )
    ChatTopicValidationError.NOT_FOUND -> stringResource(R.string.chat_topic_error_not_found)
    ChatTopicValidationError.ASSIGNMENT_LIMIT_REACHED -> stringResource(
        R.string.chat_topic_error_assignment_limit,
        ChatTopicPolicy.MAX_ASSIGNMENTS_PER_CHAT,
    )
    ChatTopicValidationError.FORBIDDEN -> stringResource(R.string.chat_topic_error_forbidden)
    ChatTopicValidationError.MUTED -> stringResource(R.string.chat_topic_error_muted)
    ChatTopicValidationError.TOPIC_CLOSED -> stringResource(R.string.chat_topic_error_closed)
    ChatTopicValidationError.RATE_LIMITED -> stringResource(R.string.chat_topic_error_rate_limited)
    ChatTopicValidationError.MAINTENANCE -> stringResource(R.string.chat_topic_error_maintenance)
    ChatTopicValidationError.NETWORK_ERROR -> stringResource(R.string.chat_topic_error_network)
}
