package com.maodouchat.ui.screen.chatdetail

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.maodouchat.R
import com.maodouchat.core.model.BotCommandItem
import com.maodouchat.network.api.InlineQueryApiClient
import com.maodouchat.network.api.InlineQueryError
import com.maodouchat.network.api.InlineQueryResultItem
import com.maodouchat.ui.component.mochi.MaodouDialog
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign

@Composable
internal fun InlineQueryDialog(
    chatId: String,
    tokenProvider: () -> String,
    botCommands: List<BotCommandItem>,
    onSendText: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val knownBots = remember(botCommands) { InlineQueryController.botsFromCommands(botCommands) }
    val controller = remember(chatId, knownBots) {
        InlineQueryController(
            chatId = chatId,
            api = InlineQueryApiClient.default,
            tokenProvider = tokenProvider,
            scope = scope,
            knownBots = knownBots,
        )
    }
    DisposableEffect(controller) {
        onDispose { controller.dispose() }
    }
    val uiState by controller.state.collectAsStateWithLifecycle()
    val resolvedBotId = remember(uiState.botInput, knownBots) {
        InlineQueryController.resolveBotId(uiState.botInput, knownBots)
    }

    MaodouDialog(
        onDismissRequest = {
            controller.cancel()
            onDismiss()
        },
        title = stringResource(R.string.chat_inline_query_title),
        confirmButton = {
            TextButton(
                enabled = resolvedBotId != null && uiState.phase !is InlineQueryPhase.Loading,
                onClick = { controller.retry() },
            ) {
                Text(stringResource(R.string.chat_inline_query_search))
            }
        },
        dismissButton = {
            TextButton(
                onClick = {
                    controller.cancel()
                    onDismiss()
                },
            ) {
                Text(stringResource(R.string.common_cancel))
            }
        },
        content = {
            Column(verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm)) {
                if (knownBots.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs),
                    ) {
                        knownBots.forEach { bot ->
                            val selected = resolvedBotId == bot.botId
                            val label = if (bot.username.isNotBlank()) "@${bot.username}" else bot.name.ifBlank { bot.botId }
                            FilterChip(
                                selected = selected,
                                onClick = { controller.selectBot(bot) },
                                label = {
                                    Text(
                                        text = label,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = uiState.botInput,
                    onValueChange = controller::onBotInputChange,
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.chat_inline_query_bot_hint)) },
                    textStyle = MaterialTheme.typography.bodyMedium,
                )

                OutlinedTextField(
                    value = uiState.query,
                    onValueChange = controller::onQueryChange,
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    leadingIcon = {
                        Icon(
                            Icons.Outlined.Search,
                            contentDescription = null,
                            modifier = Modifier.size(MaodouDesign.Size.iconDense),
                        )
                    },
                    trailingIcon = {
                        if (uiState.query.isNotEmpty()) {
                            IconButton(onClick = controller::clearQuery) {
                                Icon(
                                    Icons.Outlined.Close,
                                    contentDescription = stringResource(R.string.common_clear),
                                    modifier = Modifier.size(MaodouDesign.Size.iconDense),
                                )
                            }
                        }
                    },
                    placeholder = { Text(stringResource(R.string.chat_inline_query_hint)) },
                    supportingText = {
                        Text(
                            text = "${uiState.query.length}/${InlineQueryApiClient.MAX_QUERY_CHARS}",
                            style = MaterialTheme.typography.labelSmall,
                            color = LocalChatPalette.current.textSecondary,
                        )
                    },
                    textStyle = MaterialTheme.typography.bodyMedium,
                )

                InlineQueryResultArea(
                    phase = uiState.phase,
                    onRetry = controller::retry,
                    onSelectResult = { item ->
                        controller.selectResult(item) { text ->
                            onSendText(text)
                            onDismiss()
                        }
                    },
                    canLoadMore = uiState.nextOffset != null,
                    loadingMore = uiState.loadingMore,
                    onLoadMore = controller::loadMore,
                )
            }
        },
    )
}

@Composable
private fun InlineQueryResultArea(
    phase: InlineQueryPhase,
    onRetry: () -> Unit,
    onSelectResult: (InlineQueryResultItem) -> Unit,
    canLoadMore: Boolean = false,
    loadingMore: Boolean = false,
    onLoadMore: () -> Unit = {},
) {
    val palette = LocalChatPalette.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = MaodouDesign.Size.approvalPreviewMaxHeight, max = MaodouDesign.Size.dialogHalfHeight),
        contentAlignment = Alignment.Center,
    ) {
        when (phase) {
            InlineQueryPhase.Idle -> {
                Text(
                    text = stringResource(R.string.chat_inline_query_idle_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary,
                )
            }
            InlineQueryPhase.Loading -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(MaodouDesign.Size.iconCompact),
                        strokeWidth = MaodouDesign.Stroke.emphasis,
                    )
                    Spacer(modifier = Modifier.width(MaodouDesign.Spacing.sm))
                    Text(
                        text = stringResource(R.string.chat_inline_query_loading),
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary,
                    )
                }
            }
            InlineQueryPhase.Empty -> {
                Text(
                    text = stringResource(R.string.chat_inline_query_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary,
                )
            }
            InlineQueryPhase.Timeout -> {
                InlineQueryMessageWithRetry(
                    message = stringResource(R.string.chat_inline_query_timeout),
                    isError = false,
                    onRetry = onRetry,
                )
            }
            is InlineQueryPhase.Error -> {
                InlineQueryMessageWithRetry(
                    message = inlineQueryErrorMessage(phase.error),
                    isError = true,
                    onRetry = onRetry,
                )
            }
            is InlineQueryPhase.Ready -> {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopStart),
                ) {
                    items(items = phase.results, key = { it.id }) { item ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelectResult(item) }
                                .padding(vertical = MaodouDesign.Spacing.sm, horizontal = MaodouDesign.Spacing.xs),
                        ) {
                            Text(
                                text = item.title,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val desc = item.description
                            if (!desc.isNullOrBlank()) {
                                Text(
                                    text = desc,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.textSecondary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(top = MaodouDesign.Spacing.xxs),
                                )
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                    if (canLoadMore) {
                        item(key = "__load_more__") {
                            TextButton(
                                onClick = onLoadMore,
                                enabled = !loadingMore,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    stringResource(
                                        if (loadingMore) R.string.chat_inline_query_loading_more
                                        else R.string.chat_inline_query_load_more
                                    )
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InlineQueryMessageWithRetry(
    message: String,
    isError: Boolean,
    onRetry: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs),
        modifier = Modifier.padding(horizontal = MaodouDesign.Spacing.sm),
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = if (isError) MaterialTheme.colorScheme.error else LocalChatPalette.current.textSecondary,
        )
        TextButton(onClick = onRetry) {
            Text(stringResource(R.string.chat_inline_query_retry))
        }
    }
}

@Composable
private fun inlineQueryErrorMessage(error: InlineQueryError): String = when (error) {
    is InlineQueryError.Forbidden -> stringResource(R.string.chat_inline_query_error_forbidden)
    is InlineQueryError.BotDisabled -> stringResource(R.string.chat_inline_query_error_bot_disabled)
    is InlineQueryError.RateLimited -> stringResource(R.string.chat_inline_query_error_rate_limited)
    is InlineQueryError.BotNotFound -> stringResource(R.string.chat_inline_query_error_bot_not_found)
    is InlineQueryError.QueryExpired -> stringResource(R.string.chat_inline_query_error_expired)
    is InlineQueryError.BadRequest -> stringResource(R.string.chat_inline_query_error_bad_request)
    is InlineQueryError.Network -> stringResource(R.string.chat_inline_query_error_network)
}
