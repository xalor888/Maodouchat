package com.maodouchat.ui.screen.chatdetail

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import com.maodouchat.R
import com.maodouchat.domain.conversation.ExploreRelativeTimeBucket
import com.maodouchat.domain.conversation.relativeTimeBucket
import com.maodouchat.network.api.ChannelPostCommentApiClient
import com.maodouchat.network.api.ChannelPostCommentDto
import com.maodouchat.network.api.ChannelPostCommentError
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign

private const val COMMENT_BODY_MAX_LINES = 6

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ChannelCommentRow(
    comment: ChannelPostCommentDto,
    authorLabel: String,
    isOwnComment: Boolean,
    /** 服务端裁定的可删除性（作者本人或频道管理员）；编辑仍仅限本人。 */
    canDelete: Boolean,
    isDeleting: Boolean,
    actionsEnabled: Boolean,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val mentionAccent = MaterialTheme.colorScheme.primary
    val palette = LocalChatPalette.current
    var menuExpanded by remember(comment.id) { mutableStateOf(false) }
    val rowModifier = Modifier
        .fillMaxWidth()
        .then(
            if (canDelete) {
                Modifier.combinedClickable(
                    enabled = actionsEnabled && !isDeleting,
                    onClick = {},
                    onLongClick = { menuExpanded = true },
                )
            } else {
                Modifier
            }
        )
        .padding(vertical = MaodouDesign.Spacing.xxs)
    Column(
        modifier = rowModifier,
        verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xxs),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = authorLabel,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(modifier = Modifier.width(MaodouDesign.Spacing.sm))
            val relativeTime = channelCommentRelativeTime(comment.createdAt)
            val timeText = if (comment.editedAt != null) {
                stringResource(R.string.channel_comments_edited_marker, relativeTime)
            } else {
                relativeTime
            }
            Text(
                text = timeText,
                style = MaterialTheme.typography.labelSmall,
                color = palette.textSecondary,
                maxLines = 1,
            )
            if (canDelete) {
                Box {
                    if (isDeleting) {
                        Box(
                            modifier = Modifier.size(MaodouDesign.Size.minTouchTarget),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(MaodouDesign.Size.iconDense),
                                strokeWidth = MaodouDesign.Stroke.actionIndicator,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    } else {
                        IconButton(
                            onClick = { menuExpanded = true },
                            enabled = actionsEnabled,
                            modifier = Modifier.size(MaodouDesign.Size.minTouchTarget),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.MoreVert,
                                contentDescription = stringResource(R.string.channel_comments_more_actions),
                                tint = palette.textSecondary,
                            )
                        }
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                    ) {
                        // 编辑仅作者本人；管理员对他人评论只能删除（与服务端权限一致）。
                        if (isOwnComment) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.channel_comments_action_edit)) },
                                leadingIcon = { Icon(Icons.Outlined.Edit, contentDescription = null) },
                                onClick = {
                                    menuExpanded = false
                                    onEdit()
                                },
                            )
                        }
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = stringResource(R.string.channel_comments_action_delete),
                                    color = MaterialTheme.colorScheme.error,
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    Icons.Outlined.Delete,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onDelete()
                            },
                        )
                    }
                }
            }
        }
        Text(
            text = remember(comment.text, mentionAccent) {
                commentTextWithMentions(comment.text, mentionAccent)
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = COMMENT_BODY_MAX_LINES,
            overflow = TextOverflow.Ellipsis,
        )
        HorizontalDivider(
            modifier = Modifier.padding(top = MaodouDesign.Spacing.xs),
            color = MaterialTheme.colorScheme.outlineVariant,
        )
    }
}

@Composable
internal fun ChannelCommentsFooter(
    isLoadingMore: Boolean,
    loadMoreError: ChannelPostCommentError?,
    onLoadMore: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = MaodouDesign.Spacing.xs),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xxs),
    ) {
        when {
            isLoadingMore -> {
                CircularProgressIndicator(
                    modifier = Modifier.size(MaodouDesign.Size.iconDense),
                    strokeWidth = MaodouDesign.Stroke.actionIndicator,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            loadMoreError != null -> {
                Text(
                    text = channelCommentErrorText(loadMoreError),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                )
                TextButton(onClick = onLoadMore) {
                    Text(stringResource(R.string.channel_comments_retry))
                }
            }
            else -> {
                TextButton(onClick = onLoadMore) {
                    Text(stringResource(R.string.channel_comments_load_more))
                }
            }
        }
    }
}

@Composable
internal fun channelCommentErrorText(error: ChannelPostCommentError): String = when (error) {
    is ChannelPostCommentError.DiscussionGroupNotBound ->
        stringResource(R.string.channel_comments_error_not_bound)
    is ChannelPostCommentError.DiscussionGroupMemberRequired ->
        stringResource(R.string.channel_comments_error_member_required)
    is ChannelPostCommentError.CommentAuthorRequired ->
        stringResource(R.string.channel_comments_error_author_required)
    is ChannelPostCommentError.CommentDeleteForbidden ->
        stringResource(R.string.channel_comments_error_delete_forbidden)
    is ChannelPostCommentError.PostNotFound,
    is ChannelPostCommentError.ChannelNotFound ->
        stringResource(R.string.channel_comments_error_not_found)
    is ChannelPostCommentError.CommentNotFound ->
        stringResource(R.string.channel_comments_error_comment_not_found)
    is ChannelPostCommentError.NotAChannel ->
        stringResource(R.string.channel_comments_error_not_channel)
    is ChannelPostCommentError.RateLimited ->
        stringResource(R.string.channel_comments_error_rate_limited)
    is ChannelPostCommentError.InvalidComment ->
        pluralStringResource(
            R.plurals.channel_comments_error_invalid,
            ChannelPostCommentApiClient.MAX_COMMENT_LENGTH,
            ChannelPostCommentApiClient.MAX_COMMENT_LENGTH,
        )
    is ChannelPostCommentError.Maintenance ->
        // 复用站点级维护文案：不要在评论区再造一句措辞不同的"维护中"。
        stringResource(R.string.settings_server_error_maintenance)
    is ChannelPostCommentError.Network ->
        stringResource(R.string.channel_comments_error_network)
}

@Composable
private fun channelCommentRelativeTime(ts: Long): String {
    val diff = System.currentTimeMillis() - ts
    return when (val bucket = relativeTimeBucket(diff)) {
        ExploreRelativeTimeBucket.JustNow -> stringResource(R.string.time_just_now)
        is ExploreRelativeTimeBucket.Minutes ->
            pluralStringResource(R.plurals.time_minutes_ago, bucket.count, bucket.count)
        is ExploreRelativeTimeBucket.Hours ->
            pluralStringResource(R.plurals.time_hours_ago, bucket.count, bucket.count)
        is ExploreRelativeTimeBucket.Days ->
            pluralStringResource(R.plurals.time_days_ago, bucket.count, bucket.count)
    }
}

/**
 * 把评论正文里的 `@提及` 渲染成**加粗 + 主题色**（B7 剩余项的客户端一半）。
 *
 * 规则来自 `core/model` 的 `MentionScanner`——与服务端通知**同一份实现**，
 * 避免"服务端认为提到了、客户端没高亮"这类两侧漂移。
 */
private fun commentTextWithMentions(
    text: String,
    accent: androidx.compose.ui.graphics.Color,
): androidx.compose.ui.text.AnnotatedString {
    val matches = com.maodouchat.core.mentions.MentionScanner.scan(text)
    if (matches.isEmpty()) return androidx.compose.ui.text.AnnotatedString(text)
    return androidx.compose.ui.text.buildAnnotatedString {
        var cursor = 0
        matches.forEach { match ->
            if (match.start > cursor) append(text.substring(cursor, match.start))
            pushStyle(
                androidx.compose.ui.text.SpanStyle(
                    color = accent,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                ),
            )
            append(text.substring(match.start, match.end))
            pop()
            cursor = match.end
        }
        if (cursor < text.length) append(text.substring(cursor))
    }
}
