package com.maodouchat.ui.screen.chatdetail

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import com.maodouchat.R
import com.maodouchat.domain.conversation.ExploreRelativeTimeBucket
import com.maodouchat.domain.conversation.relativeTimeBucket
import com.maodouchat.network.api.ChannelPostCommentApi
import com.maodouchat.network.api.ChannelPostCommentApiClient
import com.maodouchat.network.api.ChannelPostCommentDto
import com.maodouchat.network.api.ChannelPostCommentError
import com.maodouchat.sync.ChannelCommentEventBus
import com.maodouchat.ui.component.mochi.MaodouDialog
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign

private const val COMMENT_BODY_MAX_LINES = 6
private const val COMMENT_INPUT_MAX_LINES = 4

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChannelCommentsSheet(
    channelId: String,
    postId: String,
    currentUserId: String,
    tokenProvider: () -> String,
    authorNamesById: Map<String, String>,
    onDismiss: () -> Unit,
    api: ChannelPostCommentApi = ChannelPostCommentApiClient.default,
    /**
     * 「分享到讨论群」入口（B8 手动路径）。为 `null` 时**不渲染**该按钮——调用方据此表达
     * 「频道已绑定讨论群且帖子有正文可引用」（判断逻辑在 domain 的
     * `ChannelPostDiscussionMirrorPolicy`，这里只负责呈现与回调）。
     */
    onShareToDiscussionGroup: (() -> Unit)? = null,
    /**
     * 分享成功后的轻量提示（B8）。与 [onShareToDiscussionGroup] 配对使用；
     * 真正“是否可分享”的判断在调用方用 domain 策略完成。
     */
    shareSucceeded: Boolean = false,
) {
    val shareSentLabel = stringResource(R.string.channel_comments_share_sent)
    val shareContext = androidx.compose.ui.platform.LocalContext.current
    if (shareSucceeded) {
        LaunchedEffect(Unit) {
            // 轻量提示：不弹对话框、不阻塞面板，仅由调用方在成功时置 true 一次
            android.widget.Toast.makeText(shareContext, shareSentLabel, android.widget.Toast.LENGTH_SHORT).show()
        }
    }
    val scope = rememberCoroutineScope()
    val controller = remember(channelId, postId, currentUserId, api) {
        ChannelCommentsController(
            channelId = channelId,
            postId = postId,
            currentUserId = currentUserId,
            api = api,
            tokenProvider = tokenProvider,
            scope = scope,
        )
    }
    LaunchedEffect(controller) {
        controller.loadInitial()
    }
    LaunchedEffect(channelId, controller) {
        ChannelCommentEventBus.events.collect { eventChannelId ->
            controller.onExternalChannelComment(eventChannelId)
        }
    }
    DisposableEffect(controller) {
        onDispose { controller.dispose() }
    }
    val uiState by controller.state.collectAsStateWithLifecycle()
    val palette = LocalChatPalette.current
    val overLimit = uiState.draft.trim().length > ChannelPostCommentApiClient.MAX_COMMENT_LENGTH
    var pendingDeleteComment by remember { mutableStateOf<ChannelPostCommentDto?>(null) }

    ModalBottomSheet(
        onDismissRequest = {
            controller.dispose()
            onDismiss()
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(
                    min = MaodouDesign.Size.dialogHalfHeight,
                    max = MaodouDesign.Size.aiDialogMaxHeight,
                )
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = MaodouDesign.Spacing.lg)
                .padding(bottom = MaodouDesign.Spacing.md),
            verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
                ) {
                    Text(
                        text = stringResource(R.string.channel_comments_title),
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.semantics { heading() },
                    )
                    if (onShareToDiscussionGroup != null) {
                        IconButton(onClick = onShareToDiscussionGroup) {
                            Icon(
                                imageVector = Icons.Outlined.Share,
                                contentDescription = stringResource(R.string.channel_comments_share_to_discussion),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(MaodouDesign.Size.bubbleMetaIcon),
                            )
                        }
                    }
                    if (uiState.total > 0L) {
                        Text(
                            text = pluralStringResource(
                                R.plurals.channel_comments_total_count,
                                uiState.total.toInt(),
                                uiState.total,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textSecondary,
                        )
                    }
                }
                TextButton(
                    onClick = {
                        controller.dispose()
                        onDismiss()
                    },
                ) {
                    Text(stringResource(R.string.common_close), color = palette.textSecondary)
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                when {
                    uiState.isLoadingInitial -> {
                        Row(
                            modifier = Modifier.align(Alignment.Center),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(MaodouDesign.Size.iconDense),
                                strokeWidth = MaodouDesign.Stroke.actionIndicator,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Spacer(modifier = Modifier.width(MaodouDesign.Spacing.sm))
                            Text(
                                text = stringResource(R.string.chat_loading),
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.textSecondary,
                            )
                        }
                    }

                    uiState.error != null && uiState.comments.isEmpty() -> {
                        Column(
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(horizontal = MaodouDesign.Spacing.md),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
                        ) {
                            Text(
                                text = channelCommentErrorText(uiState.error!!),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error,
                                textAlign = TextAlign.Center,
                            )
                            TextButton(onClick = controller::retry) {
                                Text(stringResource(R.string.channel_comments_retry))
                            }
                        }
                    }

                    uiState.isEmpty -> {
                        Text(
                            text = stringResource(R.string.channel_comments_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.textSecondary,
                            modifier = Modifier.align(Alignment.Center),
                        )
                    }

                    else -> {
                        LazyColumn(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
                        ) {
                            items(uiState.comments, key = { it.id }) { comment ->
                                val isOwn = currentUserId.isNotBlank() && comment.authorId == currentUserId
                                ChannelCommentRow(
                                    comment = comment,
                                    authorLabel = authorNamesById[comment.authorId]
                                        ?.takeIf(String::isNotBlank)
                                        ?: comment.authorId,
                                    isOwnComment = isOwn,
                                    canDelete = isOwn || comment.canDelete,
                                    isDeleting = uiState.deletingCommentId == comment.id,
                                    actionsEnabled = !uiState.isSubmitting && !uiState.isDeleting,
                                    onEdit = { controller.startEdit(comment.id, comment.text) },
                                    onDelete = { pendingDeleteComment = comment },
                                )
                            }
                            if (uiState.hasMore || uiState.isLoadingMore || uiState.loadMoreError != null) {
                                item(key = "load_more_footer") {
                                    ChannelCommentsFooter(
                                        isLoadingMore = uiState.isLoadingMore,
                                        loadMoreError = uiState.loadMoreError,
                                        onLoadMore = controller::loadMore,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            val inlineErrorText = when {
                uiState.inputError == ChannelCommentInputError.EMPTY ->
                    stringResource(R.string.channel_comments_error_empty)
                uiState.inputError == ChannelCommentInputError.TOO_LONG ->
                    pluralStringResource(
                        R.plurals.channel_comments_error_too_long,
                        ChannelPostCommentApiClient.MAX_COMMENT_LENGTH,
                        ChannelPostCommentApiClient.MAX_COMMENT_LENGTH,
                    )
                uiState.submitError != null -> channelCommentErrorText(uiState.submitError!!)
                uiState.deleteError != null -> channelCommentErrorText(uiState.deleteError!!)
                else -> null
            }
            if (inlineErrorText != null) {
                Text(
                    text = inlineErrorText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            if (uiState.isEditing) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(R.string.channel_comments_editing),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    TextButton(
                        onClick = controller::cancelEdit,
                        enabled = !uiState.isSubmitting,
                    ) {
                        Text(stringResource(R.string.common_cancel))
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
            ) {
                OutlinedTextField(
                    value = uiState.draft,
                    onValueChange = controller::onDraftChange,
                    modifier = Modifier.weight(1f),
                    enabled = !uiState.isSubmitting && !uiState.isAccessBlocked,
                    maxLines = COMMENT_INPUT_MAX_LINES,
                    isError = uiState.inputError != null || overLimit,
                    placeholder = {
                        Text(stringResource(R.string.channel_comments_input_hint))
                    },
                    supportingText = {
                        Text(
                            text = "${uiState.draft.length}/${ChannelPostCommentApiClient.MAX_COMMENT_LENGTH}",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (overLimit) {
                                MaterialTheme.colorScheme.error
                            } else {
                                palette.textSecondary
                            },
                        )
                    },
                    keyboardOptions = KeyboardOptions(
                        imeAction = if (uiState.isEditing) ImeAction.Done else ImeAction.Send,
                    ),
                    keyboardActions = KeyboardActions(
                        onSend = { controller.submit() },
                        onDone = { controller.submitEdit() },
                    ),
                    textStyle = MaterialTheme.typography.bodyMedium,
                )
                if (uiState.isEditing) {
                    TextButton(
                        onClick = { controller.submitEdit() },
                        enabled = !uiState.isSubmitting && !uiState.isAccessBlocked,
                        modifier = Modifier
                            .padding(bottom = MaodouDesign.Spacing.sm)
                            .heightIn(min = MaodouDesign.Size.minTouchTarget),
                    ) {
                        if (uiState.isSubmitting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(MaodouDesign.Size.iconDense),
                                strokeWidth = MaodouDesign.Stroke.actionIndicator,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        } else {
                            Text(
                                text = stringResource(R.string.common_save),
                                color = if (!uiState.isAccessBlocked && uiState.draft.isNotBlank() && !overLimit) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    palette.textSecondary
                                },
                            )
                        }
                    }
                } else {
                    IconButton(
                        onClick = controller::submit,
                        enabled = !uiState.isSubmitting && !uiState.isAccessBlocked,
                        modifier = Modifier
                            .padding(bottom = MaodouDesign.Spacing.sm)
                            .size(MaodouDesign.Size.minTouchTarget),
                    ) {
                        if (uiState.isSubmitting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(MaodouDesign.Size.iconDense),
                                strokeWidth = MaodouDesign.Stroke.actionIndicator,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        } else {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.Send,
                                contentDescription = stringResource(R.string.chat_send),
                                tint = if (!uiState.isAccessBlocked && uiState.draft.isNotBlank() && !overLimit) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    palette.textSecondary
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    pendingDeleteComment?.let { target ->
        MaodouDialog(
            onDismissRequest = { pendingDeleteComment = null },
            title = stringResource(R.string.channel_comments_delete_title),
            message = stringResource(R.string.channel_comments_delete_message),
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDeleteComment = null
                        controller.deleteComment(target.id)
                    },
                ) {
                    Text(
                        text = stringResource(R.string.common_delete),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteComment = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChannelCommentRow(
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
private fun ChannelCommentsFooter(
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
