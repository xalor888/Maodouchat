package com.maodouchat.ui.screen.ai

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.maodouchat.R
import com.maodouchat.ai.AiToolAudit
import com.maodouchat.ai.AiToolAuditEntry
import com.maodouchat.ui.theme.MaodouDesign
import java.text.DateFormat
import java.util.Date

/**
 * 用户侧「AI 读取记录」：只展示元数据（工具 / 会话 / 条数 / 时间）。
 *
 * 审计只在本机 SQLCipher 主库、按当前账号隔离；这里读的就是用户自己的行，
 * 不经过服务端，也不渲染任何消息正文。
 */
@Composable
internal fun AgentToolAuditDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    var entries by remember { mutableStateOf<List<AiToolAuditEntry>?>(null) }
    LaunchedEffect(Unit) {
        entries = runCatching { AiToolAudit.recent(context) }.getOrDefault(emptyList())
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.ai_audit_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.tight)) {
                Text(
                    text = stringResource(R.string.ai_audit_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                val loaded = entries
                when {
                    loaded == null -> Unit
                    loaded.isEmpty() -> Text(
                        text = stringResource(R.string.ai_audit_empty),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    else -> LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = MaodouDesign.Size.auditListMaxHeight),
                        verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm)
                    ) {
                        items(loaded) { entry -> AgentToolAuditRow(entry) }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_close)) }
        }
    )
}

@Composable
private fun AgentToolAuditRow(entry: AiToolAuditEntry) {
    val labelRes = AgentToolLabelRes.of(entry.toolName)
    val tool = if (labelRes != 0) stringResource(labelRes) else entry.toolName
    val chat = entry.chatId?.takeIf(String::isNotBlank) ?: stringResource(R.string.ai_audit_all_chats)
    Column {
        Text(
            text = stringResource(
                R.string.ai_audit_entry,
                tool,
                entry.resultCount,
                DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(entry.createdAt))
            ),
            style = MaterialTheme.typography.bodySmall
        )
        Text(
            text = chat,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
