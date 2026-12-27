package com.maodouchat.ui.screen.chatdetail

import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.MarkChatRead
import androidx.compose.material.icons.outlined.MarkChatUnread
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.FilterChip
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.maodouchat.R
import com.maodouchat.domain.conversation.ChatTopic
import com.maodouchat.domain.conversation.ChatTopicPolicy
import com.maodouchat.domain.conversation.ChatTopicSummary
import com.maodouchat.domain.conversation.ChatTopicValidationError
import com.maodouchat.domain.conversation.UnreadBadgePolicy
import com.maodouchat.ui.component.mochi.MaodouDialog
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign
import kotlinx.coroutines.flow.drop
import java.util.Date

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
            if (summaries.isNotEmpty() && (unreadTopicsCount > 0 || showUnreadOnly)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FilterChip(
                        selected = !showUnreadOnly,
                        onClick = { showUnreadOnly = false },
                        label = { Text(stringResource(R.string.chat_topics_filter_all)) },
                    )
                    FilterChip(
                        selected = showUnreadOnly,
                        onClick = { showUnreadOnly = true },
                        label = {
                            Text(
                                if (unreadTopicsCount > 0) {
                                    "${stringResource(R.string.chat_topics_filter_unread)} ${UnreadBadgePolicy.format(unreadTopicsCount)}"
                                } else {
                                    stringResource(R.string.chat_topics_filter_unread)
                                },
                            )
                        },
                    )
                }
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
            if (summaries.isEmpty()) {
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
            } else if (displayedSummaries.isEmpty()) {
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
                    TextButton(onClick = { showUnreadOnly = false }) {
                        Text(stringResource(R.string.chat_topics_show_all))
                    }
                }
            } else {
                displayedSummaries.forEachIndexed { index, summary ->
                    TopicSummaryRow(
                        summary = summary,
                        canManageTopics = canManageTopics,
                        isBusy = isBusy,
                        onOpen = { onOpenTopic(summary.topic.id) },
                        onEdit = { onEditTopic(summary.topic) },
                        onTogglePin = { onTogglePin(summary.topic.id) },
                        onToggleClosed = { onToggleClosed(summary.topic.id) },
                        onDelete = { onDeleteTopic(summary.topic.id) },
                        onMarkRead = onMarkTopicRead?.let { cb -> { cb(summary.topic.id) } },
                        onMarkUnread = onMarkTopicUnread?.let { cb -> { cb(summary.topic.id) } },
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
private fun TopicSummaryRow(
    summary: ChatTopicSummary,
    canManageTopics: Boolean,
    isBusy: Boolean,
    onOpen: () -> Unit,
    onEdit: () -> Unit,
    onTogglePin: () -> Unit,
    onToggleClosed: () -> Unit,
    onDelete: () -> Unit,
    onMarkRead: (() -> Unit)? = null,
    onMarkUnread: (() -> Unit)? = null,
) {
    val palette = LocalChatPalette.current
    val context = LocalContext.current
    val topic = summary.topic
    var showMenu by remember(topic.id) { mutableStateOf(false) }
    val displayTimestampMs = summary.latestTimestampMs ?: topic.updatedAtMs.takeIf { it > 0L }
    val timeLabel = remember(displayTimestampMs, context) {
        displayTimestampMs?.let { ts ->
            if (DateUtils.isToday(ts)) {
                DateFormat.getTimeFormat(context).format(Date(ts))
            } else {
                DateFormat.getDateFormat(context).format(Date(ts))
            }
        }.orEmpty()
    }
    val hasReadAction = if (summary.hasUnread) onMarkRead != null else onMarkUnread != null
    val showMoreMenu = canManageTopics || hasReadAction
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(MaodouDesign.Radius.control))
            .clickable(onClick = onOpen)
            .padding(vertical = MaodouDesign.Spacing.sm),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(MaodouDesign.Size.controlTile)
                .clip(CircleShape)
                .background(
                    when {
                        summary.hasUnread -> MaterialTheme.colorScheme.primaryContainer
                        topic.isClosed -> MaterialTheme.colorScheme.surfaceVariant
                        else -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
                    },
                ),
        ) {
            Text(
                text = topic.iconEmoji,
                style = MaterialTheme.typography.titleMedium,
            )
        }
        Spacer(modifier = Modifier.width(MaodouDesign.Spacing.md))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xxxs),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = topic.title,
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontWeight = if (summary.hasUnread) FontWeight.Bold else FontWeight.SemiBold,
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (topic.isPinned) {
                    Icon(
                        imageVector = Icons.Outlined.PushPin,
                        contentDescription = stringResource(R.string.chat_topic_pinned_badge),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(MaodouDesign.Size.iconSmall),
                    )
                }
                if (topic.isClosed) {
                    Icon(
                        imageVector = Icons.Outlined.Lock,
                        contentDescription = stringResource(R.string.chat_topic_closed_badge),
                        tint = palette.textHint,
                        modifier = Modifier.size(MaodouDesign.Size.iconSmall),
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
                if (timeLabel.isNotBlank()) {
                    Text(
                        text = timeLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (summary.hasUnread) MaterialTheme.colorScheme.primary else palette.textHint,
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
                modifier = Modifier.fillMaxWidth(),
            ) {
                val subtitle = when {
                    !summary.latestMessagePreview.isNullOrBlank() -> summary.latestMessagePreview.orEmpty()
                    summary.messageCount > 0 -> pluralStringResource(
                        R.plurals.chat_topic_message_count,
                        summary.messageCount,
                        summary.messageCount,
                    )
                    summary.isMarkedUnread -> stringResource(R.string.chat_topic_marked_unread_label)
                    else -> stringResource(R.string.chat_topic_no_messages)
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = if (summary.hasUnread) FontWeight.Medium else FontWeight.Normal,
                    color = if (summary.hasUnread) MaterialTheme.colorScheme.onSurface else palette.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                when {
                    summary.unreadCount > 0 -> TopicUnreadCountPill(count = summary.unreadCount)
                    summary.isMarkedUnread -> TopicUnreadDot()
                }
            }
            if (!summary.latestMessagePreview.isNullOrBlank() && summary.messageCount > 0) {
                Text(
                    text = pluralStringResource(
                        R.plurals.chat_topic_message_count,
                        summary.messageCount,
                        summary.messageCount,
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.textHint,
                )
            }
        }
        if (showMoreMenu) {
            Box {
                IconButton(onClick = { showMenu = true }, enabled = !isBusy) {
                    Icon(
                        imageVector = Icons.Outlined.MoreVert,
                        contentDescription = stringResource(R.string.chat_more),
                        tint = palette.textSecondary,
                        modifier = Modifier.size(MaodouDesign.Size.iconCompact),
                    )
                }
                DropdownMenu(
                    expanded = showMenu,
                    onDismissRequest = { showMenu = false },
                ) {
                    if (summary.hasUnread && onMarkRead != null) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.chat_topic_mark_read)) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Outlined.MarkChatRead,
                                    contentDescription = null,
                                    modifier = Modifier.size(MaodouDesign.Size.iconDense),
                                )
                            },
                            onClick = {
                                showMenu = false
                                onMarkRead()
                            },
                        )
                    } else if (!summary.hasUnread && onMarkUnread != null) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.chat_topic_mark_unread)) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Outlined.MarkChatUnread,
                                    contentDescription = null,
                                    modifier = Modifier.size(MaodouDesign.Size.iconDense),
                                )
                            },
                            onClick = {
                                showMenu = false
                                onMarkUnread()
                            },
                        )
                    }
                    if (hasReadAction && canManageTopics) {
                        HorizontalDivider(color = palette.divider)
                    }
                    if (canManageTopics) {
                        DropdownMenuItem(
                            text = {
                                Text(
                                    stringResource(
                                        if (topic.isPinned) R.string.chat_topic_unpin else R.string.chat_topic_pin,
                                    ),
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Outlined.PushPin,
                                    contentDescription = null,
                                    modifier = Modifier.size(MaodouDesign.Size.iconDense),
                                )
                            },
                            onClick = {
                                showMenu = false
                                onTogglePin()
                            },
                        )
                        DropdownMenuItem(
                            text = {
                                Text(
                                    stringResource(
                                        if (topic.isClosed) R.string.chat_topic_reopen else R.string.chat_topic_close,
                                    ),
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = if (topic.isClosed) Icons.Outlined.LockOpen else Icons.Outlined.Lock,
                                    contentDescription = null,
                                    modifier = Modifier.size(MaodouDesign.Size.iconDense),
                                )
                            },
                            onClick = {
                                showMenu = false
                                onToggleClosed()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.chat_topic_edit)) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Outlined.Edit,
                                    contentDescription = null,
                                    modifier = Modifier.size(MaodouDesign.Size.iconDense),
                                )
                            },
                            onClick = {
                                showMenu = false
                                onEdit()
                            },
                        )
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = stringResource(R.string.chat_topic_delete),
                                    color = palette.unreadRed,
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Outlined.DeleteOutline,
                                    contentDescription = null,
                                    tint = palette.unreadRed,
                                    modifier = Modifier.size(MaodouDesign.Size.iconDense),
                                )
                            },
                            onClick = {
                                showMenu = false
                                onDelete()
                            },
                        )
                    }
                }
            }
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

@Composable
internal fun ChatTopicPickerDialog(
    topics: List<ChatTopic>,
    currentTopicId: String?,
    hasDirectAssignment: Boolean,
    onAssign: (String?) -> Unit,
    onCreateNew: () -> Unit,
    onDismiss: () -> Unit,
    canCreateNew: Boolean = true,
    canRemoveCurrent: Boolean = true,
    isTopicSelectable: (ChatTopic) -> Boolean = { true },
    isBusy: Boolean = false,
    error: ChatTopicValidationError? = null,
) {
    val palette = LocalChatPalette.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(stringResource(R.string.chat_topic_picker_title))
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = MaodouDesign.Group.mediaMaxHeight)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs),
            ) {
                if (error != null) {
                    Text(
                        text = chatTopicErrorMessage(error),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (topics.isEmpty()) {
                    Text(
                        text = stringResource(R.string.chat_topics_empty_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.textSecondary,
                    )
                } else {
                    topics.forEach { topic ->
                        val isSelected = topic.id == currentTopicId
                        val selectable = !isBusy && isTopicSelectable(topic)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = MaodouDesign.Size.minTouchTarget)
                                .clip(RoundedCornerShape(MaodouDesign.Radius.control))
                                .background(
                                    if (isSelected) {
                                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                                    } else {
                                        MaterialTheme.colorScheme.surface
                                    },
                                )
                                .clickable(enabled = selectable) { onAssign(topic.id) }
                                .padding(
                                    horizontal = MaodouDesign.Spacing.md,
                                    vertical = MaodouDesign.Spacing.sm,
                                ),
                        ) {
                            Text(
                                text = topic.iconEmoji,
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Spacer(modifier = Modifier.width(MaodouDesign.Spacing.sm))
                            Text(
                                text = topic.title,
                                style = MaterialTheme.typography.bodyLarge,
                                color = if (selectable || isSelected) {
                                    MaterialTheme.colorScheme.onSurface
                                } else {
                                    palette.textHint
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (topic.isClosed) {
                                Icon(
                                    imageVector = Icons.Outlined.Lock,
                                    contentDescription = stringResource(R.string.chat_topic_closed_badge),
                                    tint = palette.textHint,
                                    modifier = Modifier.size(MaodouDesign.Size.iconSmall),
                                )
                                Spacer(modifier = Modifier.width(MaodouDesign.Spacing.xs))
                            }
                            if (isSelected) {
                                Icon(
                                    imageVector = Icons.Outlined.Check,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(MaodouDesign.Size.iconCompact),
                                )
                            }
                        }
                    }
                }
                if (hasDirectAssignment && canRemoveCurrent) {
                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = MaodouDesign.Spacing.xs),
                        color = palette.divider,
                    )
                    TextButton(
                        onClick = { onAssign(null) },
                        enabled = !isBusy,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = stringResource(R.string.chat_topic_remove_from_topic),
                            color = palette.unreadRed,
                        )
                    }
                }
            }
        },
        confirmButton = {
            if (canCreateNew) {
                TextButton(onClick = onCreateNew, enabled = !isBusy) {
                    Text(stringResource(R.string.chat_topic_create))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ChatTopicEditorDialog(
    initialTopic: ChatTopic?,
    error: ChatTopicValidationError?,
    onClearError: () -> Unit,
    onSave: (title: String, iconEmoji: String) -> Unit,
    onDismiss: () -> Unit,
    isSaving: Boolean = false,
) {
    val titleState = androidx.compose.runtime.key(initialTopic?.id) {
        rememberTextFieldState(initialText = initialTopic?.title.orEmpty())
    }
    val titleDraft = titleState.text.toString()
    LaunchedEffect(titleState, error) {
        if (error != null) {
            snapshotFlow { titleState.text.toString() }
                .drop(1)
                .collect { onClearError() }
        }
    }
    var selectedIcon by remember(initialTopic?.id) {
        mutableStateOf(initialTopic?.iconEmoji ?: ChatTopicPolicy.DEFAULT_ICON_EMOJI)
    }
    val errorMessage = error?.let { chatTopicErrorMessage(it) }
    val titleLabel = stringResource(R.string.chat_topic_title_label)
    val titleHint = stringResource(R.string.chat_topic_title_hint)
    val palette = LocalChatPalette.current
    MaodouDialog(
        onDismissRequest = onDismiss,
        title = stringResource(
            if (initialTopic == null) R.string.chat_topic_create else R.string.chat_topic_edit,
        ),
        content = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.md),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs),
                ) {
                    Text(
                        text = titleLabel,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Box(
                        contentAlignment = Alignment.CenterStart,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = MaodouDesign.Size.minTouchTarget)
                            .clip(RoundedCornerShape(MaodouDesign.Radius.control))
                            .background(palette.chatInputBackground)
                            .border(
                                width = MaodouDesign.Stroke.thin,
                                color = if (errorMessage != null) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.outlineVariant
                                },
                                shape = RoundedCornerShape(MaodouDesign.Radius.control),
                            )
                            .padding(
                                horizontal = MaodouDesign.Spacing.md,
                                vertical = MaodouDesign.Spacing.compact,
                            ),
                    ) {
                        if (titleDraft.isEmpty()) {
                            Text(
                                text = titleHint,
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.chatInputPlaceholder,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        BasicTextField(
                            state = titleState,
                            lineLimits = TextFieldLineLimits.SingleLine,
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            textStyle = MaterialTheme.typography.bodyMedium.copy(
                                color = MaterialTheme.colorScheme.onSurface,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .semantics { contentDescription = titleLabel },
                        )
                    }
                    Text(
                        text = errorMessage ?: "${titleDraft.trim().length}/${ChatTopicPolicy.MAX_TITLE_LENGTH}",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (errorMessage != null) {
                            MaterialTheme.colorScheme.error
                        } else {
                            palette.textSecondary
                        },
                    )
                }
                Text(
                    text = stringResource(R.string.chat_topic_icon_label),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
                    verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
                ) {
                    ChatTopicPolicy.ICON_CHOICES.forEach { emoji ->
                        val isSelected = selectedIcon == emoji
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(MaodouDesign.Size.controlTile)
                                .clip(CircleShape)
                                .background(
                                    if (isSelected) {
                                        MaterialTheme.colorScheme.primaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.surfaceVariant
                                    },
                                )
                                .border(
                                    width = if (isSelected) MaodouDesign.Stroke.emphasis else MaodouDesign.Stroke.hairline,
                                    color = if (isSelected) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.outlineVariant
                                    },
                                    shape = CircleShape,
                                )
                                .clickable { selectedIcon = emoji },
                        ) {
                            Text(
                                text = emoji,
                                style = MaterialTheme.typography.titleMedium,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onSave(titleDraft, selectedIcon) }, enabled = !isSaving) {
                Text(stringResource(R.string.common_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
}
