package com.maodouchat.ui.screen.ai

import android.text.format.DateUtils
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.maodouchat.R
import com.maodouchat.ai.agent.LocalAiProviderStore
import com.maodouchat.ai.agent.MaodouAgentService
import com.maodouchat.domain.messaging.AgentSession
import com.maodouchat.domain.messaging.AgentSessionRecency
import com.maodouchat.domain.messaging.AgentSessionSearch
import com.maodouchat.domain.messaging.AgentSessionTitlePolicy
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * AI 会话列表：最近消息倒序、标题/正文搜索、新建、重命名、删除。
 * 行数据每次都从本地存储读取（刚发过的消息也会带上最新的 updatedAt），
 * 操作后 revision 自增触发重读。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AgentSessionSheet(
    onDismiss: () -> Unit,
    onSelect: (String) -> Boolean,
    onNewSession: () -> Unit,
    onRename: (String, String) -> Boolean,
    onDelete: (String) -> Boolean
) {
    val context = LocalContext.current
    var rows by remember { mutableStateOf<List<AgentSession>>(emptyList()) }
    var revision by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    var renaming by remember { mutableStateOf<AgentSession?>(null) }
    var deleting by remember { mutableStateOf<AgentSession?>(null) }
    val currentId = MaodouAgentService.currentSessionId.value
    val defaultTitle = stringResource(R.string.agent_new_session)
    val justNowLabel = stringResource(R.string.ai_session_time_just_now)
    val busyMessage = stringResource(R.string.ai_session_busy)

    LaunchedEffect(revision) {
        rows = withContext(Dispatchers.IO) { LocalAiProviderStore.loadSessions(context) }
    }

    val filtered = AgentSessionSearch.filter(AgentSessionSearch.sortedByRecent(rows), query)
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.9f)
                .padding(horizontal = MaodouDesign.Spacing.lg)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.ai_session_list_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                TextButton(
                    onClick = {
                        onNewSession()
                        onDismiss()
                    }
                ) {
                    Icon(
                        Icons.Outlined.Add,
                        contentDescription = null,
                        modifier = Modifier.padding(end = MaodouDesign.Spacing.xs)
                    )
                    Text(stringResource(R.string.agent_new_session))
                }
            }

            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text(stringResource(R.string.ai_session_search_hint)) },
                singleLine = true,
                shape = RoundedCornerShape(MaodouDesign.Radius.control),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = MaodouDesign.Spacing.sm)
            )

            when {
                rows.isEmpty() -> EmptyHint(stringResource(R.string.ai_session_list_empty))
                filtered.isEmpty() -> EmptyHint(stringResource(R.string.ai_session_search_empty))
                else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xxs)) {
                    items(filtered, key = { it.id }) { session ->
                        AgentSessionRow(
                            session = session,
                            title = if (AgentSessionTitlePolicy.isDefaultTitle(session.title)) {
                                defaultTitle
                            } else {
                                session.title
                            },
                            timeLabel = relativeTime(session.updatedAt, justNowLabel),
                            current = session.id == currentId,
                            onSelect = {
                                if (onSelect(session.id)) {
                                    onDismiss()
                                } else {
                                    Toast.makeText(context, busyMessage, Toast.LENGTH_SHORT).show()
                                }
                            },
                            onRename = { renaming = session },
                            onDelete = { deleting = session }
                        )
                    }
                }
            }
            Spacer(Modifier.height(MaodouDesign.Spacing.lg))
        }
    }

    renaming?.let { session ->
        RenameDialog(
            initial = session.title,
            onDismiss = { renaming = null },
            onConfirm = { title ->
                if (onRename(session.id, title)) {
                    renaming = null
                    revision++
                }
            }
        )
    }

    deleting?.let { session ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.ai_session_delete_confirm_title)) },
            text = { Text(stringResource(R.string.ai_session_delete_confirm_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (onDelete(session.id)) {
                            deleting = null
                            revision++
                        } else {
                            Toast.makeText(context, busyMessage, Toast.LENGTH_SHORT).show()
                        }
                    }
                ) {
                    Text(
                        text = stringResource(R.string.common_delete),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { deleting = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }
}

@Composable
private fun EmptyHint(text: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = MaodouDesign.Spacing.xxl),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = LocalChatPalette.current.textSecondary
        )
    }
}

@Composable
private fun AgentSessionRow(
    session: AgentSession,
    title: String,
    timeLabel: String,
    current: Boolean,
    onSelect: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit
) {
    val preview = AgentSessionSearch.preview(session)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onSelect)
            .padding(vertical = MaodouDesign.Spacing.sm, horizontal = MaodouDesign.Spacing.xs),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (current) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (current) {
                    Spacer(Modifier.width(MaodouDesign.Spacing.xs))
                    Text(
                        text = stringResource(R.string.ai_session_current),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
            Text(
                text = preview.ifBlank { stringResource(R.string.ai_session_no_messages) },
                style = MaterialTheme.typography.bodySmall,
                color = LocalChatPalette.current.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = MaodouDesign.Spacing.xxs)
            )
        }
        Text(
            text = timeLabel,
            style = MaterialTheme.typography.labelSmall,
            color = LocalChatPalette.current.textHint,
            modifier = Modifier.padding(horizontal = MaodouDesign.Spacing.xs)
        )
        IconButton(onClick = onRename) {
            Icon(
                Icons.Outlined.Edit,
                contentDescription = stringResource(R.string.ai_session_rename),
                tint = LocalChatPalette.current.textSecondary
            )
        }
        IconButton(onClick = onDelete) {
            Icon(
                Icons.Outlined.DeleteOutline,
                contentDescription = stringResource(R.string.ai_session_delete),
                tint = MaterialTheme.colorScheme.error
            )
        }
    }
}

@Composable
private fun RenameDialog(initial: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var text by remember(initial) { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.ai_session_rename_title)) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                placeholder = { Text(stringResource(R.string.ai_session_rename_hint)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(text) }, enabled = text.isNotBlank()) {
                Text(stringResource(R.string.common_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel))
            }
        }
    )
}

private fun relativeTime(timestamp: Long, justNowLabel: String): String {
    if (timestamp <= 0L) return ""
    if (AgentSessionRecency.isJustNow(timestamp, System.currentTimeMillis())) return justNowLabel
    return DateUtils.getRelativeTimeSpanString(
        timestamp,
        System.currentTimeMillis(),
        DateUtils.MINUTE_IN_MILLIS
    ).toString()
}
