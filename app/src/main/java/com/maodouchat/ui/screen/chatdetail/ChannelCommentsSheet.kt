package com.maodouchat.ui.screen.chatdetail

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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import com.maodouchat.R
import com.maodouchat.network.api.ChannelPostCommentApi
import com.maodouchat.network.api.ChannelPostCommentApiClient
import com.maodouchat.network.api.ChannelPostCommentDto
import com.maodouchat.sync.ChannelCommentEventBus
import com.maodouchat.ui.component.mochi.MaodouDialog
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign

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
    val currentTokenProvider by rememberUpdatedState(tokenProvider)
    LaunchedEffect(shareSucceeded) {
        if (shareSucceeded) {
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
            tokenProvider = { currentTokenProvider() },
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
    val overLimit = ChannelCommentsInputPolicy.isOverLimit(uiState.draft)
    var pendingDeleteComment by remember { mutableStateOf<ChannelPostCommentDto?>(null) }
    val loadError = uiState.error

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

                    loadError != null && uiState.comments.isEmpty() -> {
                        Column(
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(horizontal = MaodouDesign.Spacing.md),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
                        ) {
                            Text(
                                text = channelCommentErrorText(loadError),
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
                                val permissions = resolveChannelCommentPermissions(currentUserId, comment)
                                ChannelCommentRow(
                                    comment = comment,
                                    authorLabel = authorNamesById[comment.authorId]
                                        ?.takeIf(String::isNotBlank)
                                        ?: comment.authorId,
                                    isOwnComment = permissions.isOwnComment,
                                    canDelete = permissions.canDelete,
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

            ChannelCommentsComposer(
                uiState = uiState,
                overLimit = overLimit,
                onDraftChange = controller::onDraftChange,
                onCancelEdit = controller::cancelEdit,
                onSubmit = controller::submit,
                onSubmitEdit = controller::submitEdit,
            )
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
