package com.maodouchat.ui.screen.ai

import android.content.Intent
import android.widget.Toast
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.maodouchat.R
import com.maodouchat.ai.agent.MaodouAgentHistoryEditor
import com.maodouchat.domain.messaging.AgentChatMessage
import com.maodouchat.domain.messaging.AgentConversationExportPolicy

/**
 * 顶栏 + 会话级操作（导出 / 清空历史）。
 *
 * 从 MaodouAgentScreen 抽出：屏幕文件有行数棘轮（121），溢出菜单、导出、确认框
 * 都放在这里，屏宽/状态栏逻辑仍由 AgentTopBar 负责。
 */
@Composable
internal fun AgentSessionMenuHost(
    running: Boolean,
    canModify: Boolean,
    messages: List<AgentChatMessage>,
    onBack: () -> Unit,
    onCleared: () -> Unit
) {
    val context = LocalContext.current
    var confirmClear by remember { mutableStateOf(false) }
    val clearDoneMessage = stringResource(R.string.ai_clear_history_done)
    val clearBusyMessage = stringResource(R.string.ai_clear_history_busy)
    val exportEmptyMessage = stringResource(R.string.ai_export_empty)
    val exportChooserTitle = stringResource(R.string.ai_export_chooser)
    val exportUserLabel = stringResource(R.string.ai_export_user_label)
    val exportAssistantLabel = stringResource(R.string.ai_export_assistant_label)

    fun exportConversation() {
        val text = AgentConversationExportPolicy.toMarkdown(
            messages,
            userLabel = exportUserLabel,
            assistantLabel = exportAssistantLabel
        )
        if (text.isBlank()) {
            Toast.makeText(context, exportEmptyMessage, Toast.LENGTH_SHORT).show()
            return
        }
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        context.startActivity(Intent.createChooser(send, exportChooserTitle))
    }

    AgentTopBar(
        running = running,
        onBack = onBack,
        canClearHistory = canModify && messages.isNotEmpty(),
        onClearHistory = { confirmClear = true },
        onExport = { exportConversation() }
    )

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(stringResource(R.string.ai_clear_history_title)) },
            text = { Text(stringResource(R.string.ai_clear_history_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmClear = false
                        if (MaodouAgentHistoryEditor.clear(context)) {
                            onCleared()
                            Toast.makeText(context, clearDoneMessage, Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(context, clearBusyMessage, Toast.LENGTH_SHORT).show()
                        }
                    }
                ) {
                    Text(
                        text = stringResource(R.string.ai_clear_history),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }
}
