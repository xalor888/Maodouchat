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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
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
) {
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
    DisposableEffect(controller) {
        onDispose { controller.dispose() }
    }
    val uiState by controller.state.collectAsState()
    val palette = LocalChatPalette.current
    val overLimit = uiState.draft.trim().length > ChannelPostCommentApiClient.MAX_COMMENT_LENGTH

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
                Text(
                    text = stringResource(R.string.channel_comments_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.semantics { heading() },
                )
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
                                strokeWidth = MaodouDesign.Elevation.card,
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
                                ChannelCommentRow(
                                    comment = comment,
                                    authorLabel = authorNamesById[comment.authorId]
                                        ?.takeIf(String::isNotBlank)
                                        ?: comment.authorId,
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
                    stringResource(
                        R.string.channel_comments_error_too_long,
                        ChannelPostCommentApiClient.MAX_COMMENT_LENGTH,
                    )
                uiState.submitError != null -> channelCommentErrorText(uiState.submitError!!)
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
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { controller.submit() }),
                    textStyle = MaterialTheme.typography.bodyMedium,
                )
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
                            strokeWidth = MaodouDesign.Elevation.card,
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

@Composable
private fun ChannelCommentRow(
    comment: ChannelPostCommentDto,
    authorLabel: String,
) {
    val palette = LocalChatPalette.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = MaodouDesign.Spacing.xxs),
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
            Text(
                text = channelCommentRelativeTime(comment.createdAt),
                style = MaterialTheme.typography.labelSmall,
                color = palette.textSecondary,
                maxLines = 1,
            )
        }
        Text(
            text = comment.text,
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
                    strokeWidth = MaodouDesign.Elevation.card,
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
    is ChannelPostCommentError.PostNotFound,
    is ChannelPostCommentError.ChannelNotFound ->
        stringResource(R.string.channel_comments_error_not_found)
    is ChannelPostCommentError.NotAChannel ->
        stringResource(R.string.channel_comments_error_not_channel)
    is ChannelPostCommentError.RateLimited ->
        stringResource(R.string.channel_comments_error_rate_limited)
    is ChannelPostCommentError.InvalidComment ->
        stringResource(
            R.string.channel_comments_error_invalid,
            ChannelPostCommentApiClient.MAX_COMMENT_LENGTH,
        )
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
