package com.maodouchat.ui.screen.ai

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import com.maodouchat.R
import com.maodouchat.ai.agent.MaodouInboxExtract
import com.maodouchat.domain.messaging.AgentTimeExpressionParser
import com.maodouchat.domain.messaging.InboxExtractItem
import com.maodouchat.domain.messaging.InboxExtractKind
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign

/**
 * 「@我 / 问题 / 时间约定」页签：加载 / 空 / 失败 / 清单四态。
 *
 * 勾选只改本机内存状态，不回写消息、不改未读；时间能解析就显示具体时间点，
 * 解析不出就原样展示原文。
 */
@Composable
internal fun InboxExtractSection(
    state: MaodouInboxExtract.State,
    handled: Set<String>,
    onRetry: () -> Unit,
    onCancel: () -> Unit,
    onToggle: (String) -> Unit,
    onOpenChat: (String) -> Unit,
    onOpenAiTasks: (String) -> Unit = {},
    built: Set<String> = emptySet(),
    building: Set<String> = emptySet(),
    onBuildTask: (InboxExtractItem) -> Unit = {},
    buildErrors: Map<String, MaodouInboxExtract.BuildFailure> = emptyMap(),
) {
    when (state) {
        MaodouInboxExtract.State.Idle -> Unit
        MaodouInboxExtract.State.Loading -> CenteredExtractMessage {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(modifier = Modifier.size(MaodouDesign.Size.iconWide))
                Text(
                    text = stringResource(R.string.ai_inbox_extract_loading),
                    style = MaterialTheme.typography.bodyMedium,
                    color = LocalChatPalette.current.textSecondary,
                    modifier = Modifier.padding(start = MaodouDesign.Spacing.md),
                )
            }
            TextButton(onClick = onCancel) {
                Text(stringResource(R.string.ai_inbox_cancel))
            }
        }
        MaodouInboxExtract.State.Empty -> CenteredExtractMessage {
            Text(
                text = stringResource(R.string.ai_inbox_extract_empty_title),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = stringResource(R.string.ai_inbox_extract_empty_body),
                style = MaterialTheme.typography.bodyMedium,
                color = LocalChatPalette.current.textSecondary,
            )
        }
        is MaodouInboxExtract.State.NoText -> CenteredExtractMessage {
            Text(
                text = stringResource(R.string.ai_inbox_extract_no_text_title),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = stringResource(R.string.ai_inbox_extract_no_text_body, state.totalUnread),
                style = MaterialTheme.typography.bodyMedium,
                color = LocalChatPalette.current.textSecondary,
            )
        }
        is MaodouInboxExtract.State.Failed -> CenteredExtractMessage {
            Text(
                text = stringResource(R.string.ai_inbox_extract_failed),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = if (state.scopeUnavailable) {
                    stringResource(R.string.ai_unread_digest_scope_error)
                } else {
                    stringResource(state.kind.messageRes())
                },
                style = MaterialTheme.typography.bodyMedium,
                color = LocalChatPalette.current.textSecondary,
            )
            TextButton(onClick = onRetry) {
                Text(stringResource(R.string.ai_inbox_extract_retry))
            }
        }
        is MaodouInboxExtract.State.Ready -> ReadyExtract(
            state = state,
            handled = handled,
            onRetry = onRetry,
            onToggle = onToggle,
            onOpenChat = onOpenChat,
            onOpenAiTasks = onOpenAiTasks,
            built = built,
            building = building,
            onBuildTask = onBuildTask,
            buildErrors = buildErrors,
        )
    }
}

@Composable
private fun CenteredExtractMessage(content: @Composable ColumnScope.() -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = MaodouDesign.Spacing.xl),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.tight),
            content = content,
        )
    }
}

@Composable
private fun ReadyExtract(
    state: MaodouInboxExtract.State.Ready,
    handled: Set<String>,
    onRetry: () -> Unit,
    onToggle: (String) -> Unit,
    onOpenChat: (String) -> Unit,
    onOpenAiTasks: (String) -> Unit,
    built: Set<String>,
    building: Set<String>,
    onBuildTask: (InboxExtractItem) -> Unit,
    buildErrors: Map<String, MaodouInboxExtract.BuildFailure>,
) {
    val groups = InboxExtractKind.values()
        .map { kind -> kind to state.items.filter { it.kind == kind } }
        .filter { it.second.isNotEmpty() }
    val handledCount = state.items.count { it.key in handled }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = MaodouDesign.Spacing.lg),
        verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
    ) {
        item {
            Text(
                text = stringResource(
                    R.string.ai_inbox_extract_subtitle,
                    state.items.size,
                    state.totalUnread,
                ),
                style = MaterialTheme.typography.labelMedium,
                color = LocalChatPalette.current.textSecondary,
            )
        }
        if (state.truncated) {
            item { TruncatedNotice(state.includedMessages, state.totalUnread) }
        }
        item {
            Text(
                text = stringResource(
                    R.string.ai_inbox_extract_handled,
                    handledCount,
                    state.items.size,
                ),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        groups.forEach { (kind, items) ->
            item(key = "group-${kind.name}") {
                ExtractGroupHeader(kind = kind, count = items.size)
            }
            items(items, key = { it.key }) { item ->
                ExtractItemRow(
                    item = item,
                    handled = item.key in handled,
                    built = item.key in built,
                    building = item.key in building,
                    buildFailure = buildErrors[item.key],
                    onToggle = onToggle,
                    onOpenChat = onOpenChat,
                    onOpenAiTasks = onOpenAiTasks,
                    onBuildTask = onBuildTask,
                )
            }
        }
        item {
            Text(
                text = stringResource(R.string.ai_inbox_extract_local_note),
                style = MaterialTheme.typography.bodySmall,
                color = LocalChatPalette.current.textSecondary,
                modifier = Modifier.padding(vertical = MaodouDesign.Spacing.tight),
            )
        }
        item {
            TextButton(onClick = onRetry) {
                Text(stringResource(R.string.ai_inbox_extract_retry))
            }
        }
    }
}

@Composable
private fun ExtractGroupHeader(kind: InboxExtractKind, count: Int) {
    Text(
        text = stringResource(
            R.string.ai_inbox_extract_group,
            stringResource(kind.labelRes()),
            count,
        ),
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(top = MaodouDesign.Spacing.tight),
    )
}

@Composable
private fun ExtractItemRow(
    item: InboxExtractItem,
    handled: Boolean,
    built: Boolean,
    building: Boolean,
    buildFailure: MaodouInboxExtract.BuildFailure?,
    onToggle: (String) -> Unit,
    onOpenChat: (String) -> Unit,
    onOpenAiTasks: (String) -> Unit,
    onBuildTask: (InboxExtractItem) -> Unit,
) {
    val textColor = if (handled) {
        LocalChatPalette.current.textSecondary
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    Surface(
        shape = RoundedCornerShape(MaodouDesign.Radius.md),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        modifier = Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {}
            .clickable { onToggle(item.key) },
    ) {
        Row(
            modifier = Modifier.padding(
                start = MaodouDesign.Spacing.tight,
                end = MaodouDesign.Spacing.tight,
                top = MaodouDesign.Spacing.tight,
                bottom = MaodouDesign.Spacing.sm,
            ),
            verticalAlignment = Alignment.Top,
        ) {
            Checkbox(
                checked = handled,
                onCheckedChange = { onToggle(item.key) },
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(top = MaodouDesign.Spacing.sm),
                verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.tight),
            ) {
                Text(
                    text = stringResource(
                        R.string.ai_inbox_extract_source,
                        item.chatTitle,
                        item.sender,
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = LocalChatPalette.current.textSecondary,
                )
                Text(
                    text = item.text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = textColor,
                    textDecoration = if (handled) TextDecoration.LineThrough else null,
                )
                if (item.dueRaw != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.tight),
                    ) {
                        Icon(
                            Icons.Outlined.Schedule,
                            contentDescription = null,
                            tint = if (item.due != null) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                LocalChatPalette.current.textSecondary
                            },
                            modifier = Modifier.size(MaodouDesign.Size.iconCompact),
                        )
                        Text(
                            text = item.due?.let(AgentTimeExpressionParser::format) ?: item.dueRaw.orEmpty(),
                            style = MaterialTheme.typography.labelMedium,
                            color = if (item.due != null) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                LocalChatPalette.current.textSecondary
                            },
                            textDecoration = if (handled) TextDecoration.LineThrough else null,
                        )
                    }
                }
                if (built) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.tight),
                    ) {
                        Text(
                            text = stringResource(R.string.ai_inbox_extract_built_task),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        TextButton(onClick = { onOpenAiTasks(item.chatId) }) {
                            Text(
                                text = stringResource(R.string.ai_inbox_extract_open_tasks),
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }
                } else {
                    TextButton(
                        onClick = { onBuildTask(item) },
                        enabled = !building,
                    ) {
                        Text(
                            text = stringResource(R.string.ai_inbox_extract_build_task),
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
                if (buildFailure != null) {
                    Text(
                        text = stringResource(
                            when (buildFailure) {
                                MaodouInboxExtract.BuildFailure.GATE_DENIED ->
                                    R.string.ai_inbox_extract_build_gate_denied
                                MaodouInboxExtract.BuildFailure.WRITE_FAILED ->
                                    R.string.ai_inbox_extract_build_failed
                            }
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            IconButton(onClick = { onOpenChat(item.chatId) }) {
                Icon(
                    Icons.AutoMirrored.Outlined.ArrowForward,
                    contentDescription = stringResource(R.string.ai_unread_digest_open_chat),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private fun InboxExtractKind.labelRes(): Int = when (this) {
    InboxExtractKind.MENTION -> R.string.ai_inbox_extract_kind_mention
    InboxExtractKind.QUESTION -> R.string.ai_inbox_extract_kind_question
    InboxExtractKind.COMMITMENT -> R.string.ai_inbox_extract_kind_commitment
}
