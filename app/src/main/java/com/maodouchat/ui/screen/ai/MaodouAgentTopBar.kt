package com.maodouchat.ui.screen.ai

import android.widget.Toast
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.ai.agent.MaodouAgentService
import com.maodouchat.ai.agent.MaodouAgentHistoryEditor
import com.maodouchat.ai.agent.MaodouAgentSessionDeletion
import com.maodouchat.ai.agent.MaodouAgentSessionController
import com.maodouchat.domain.messaging.AgentConversationExportPolicy
import com.maodouchat.domain.messaging.AiTokenBudgetPolicy
import com.maodouchat.domain.messaging.AiUsageMeter
import com.maodouchat.ui.component.linearPressEffect
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AgentTopBar(
    running: Boolean,
    onBack: () -> Unit,
    onOpenInbox: () -> Unit = {},
) {
    val context = LocalContext.current
    val sessionStartedMessage = stringResource(R.string.ai_session_started)
    val sessionDeletedMessage = stringResource(R.string.ai_session_deleted)
    val sessionDeleteBusyMessage = stringResource(R.string.ai_session_delete_busy)
    val sessionRenamedMessage = stringResource(R.string.ai_session_renamed)
    var menuOpen by remember { mutableStateOf(false) }
    var showSessions by remember { mutableStateOf(false) }
    var showAudit by remember { mutableStateOf(false) }
    var showDelete by remember { mutableStateOf(false) }
    var showClear by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    val usage by AiUsageMeter.state.collectAsStateWithLifecycle()
    val messages = MaodouAgentService.messages
    val clearDoneMessage = stringResource(R.string.ai_clear_history_done)
    val exportEmptyMessage = stringResource(R.string.ai_export_empty)
    val exportChooserTitle = stringResource(R.string.ai_export_chooser)
    val exportUserLabel = stringResource(R.string.ai_export_user_label)
    val exportAssistantLabel = stringResource(R.string.ai_export_assistant_label)

    fun exportConversation() {
        val text = AgentConversationExportPolicy.toMarkdown(
            messages.toList(),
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
    TopAppBar(
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.linearGradient(
                                listOf(
                                    MaterialTheme.colorScheme.primary,
                                    MaterialTheme.colorScheme.tertiary
                                )
                            )
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Outlined.AutoAwesome,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(MaodouDesign.Size.iconCompact)
                    )
                }
                Spacer(Modifier.width(MaodouDesign.Spacing.compact))
                Column {
                    Text(
                        stringResource(R.string.agent_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.semantics { heading() }
                    )
                    Text(
                        text = if (running) {
                            stringResource(R.string.ai_status_thinking)
                        } else if (usage.totalTokens > 0) {
                            buildString {
                                append(stringResource(R.string.ai_status_online))
                                append(" · ")
                                append(
                                    stringResource(
                                        R.string.agent_usage_tokens,
                                        AiTokenBudgetPolicy.compactTokens(usage.totalTokens)
                                    )
                                )
                                if (usage.omittedMessages > 0) {
                                    append(" · ")
                                    append(
                                        androidx.compose.ui.res.pluralStringResource(
                                            R.plurals.agent_usage_omitted,
                                            usage.omittedMessages,
                                            usage.omittedMessages
                                        )
                                    )
                                }
                            }
                        } else {
                            stringResource(R.string.ai_status_online)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (running) MaterialTheme.colorScheme.primary else LocalChatPalette.current.textSecondary
                    )
                }
            }
        },
        navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(
                    Icons.AutoMirrored.Outlined.ArrowBack,
                    contentDescription = stringResource(R.string.common_back),
                    tint = MaterialTheme.colorScheme.onSurface
                )
            }
        },
        actions = {
            IconButton(
                onClick = { showSessions = true },
                modifier = Modifier.linearPressEffect()
            ) {
                Icon(
                    Icons.Outlined.History,
                    contentDescription = stringResource(R.string.ai_session_list_open),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(
                onClick = {
                    MaodouAgentService.newSession(context)
                    Toast.makeText(context, sessionStartedMessage, Toast.LENGTH_SHORT).show()
                },
                modifier = Modifier.linearPressEffect()
            ) {
                Icon(
                    Icons.Outlined.Refresh,
                    contentDescription = stringResource(R.string.agent_new_session),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Box {
                IconButton(
                    onClick = { menuOpen = true },
                    modifier = Modifier.linearPressEffect()
                ) {
                    Icon(
                        Icons.Outlined.MoreVert,
                        contentDescription = stringResource(R.string.agent_more_actions),
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.ai_inbox_title)) },
                        onClick = {
                            menuOpen = false
                            onOpenInbox()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.ai_audit_title)) },
                        onClick = {
                            menuOpen = false
                            showAudit = true
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.ai_session_delete)) },
                        onClick = {
                            menuOpen = false
                            showDelete = true
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.ai_clear_history)) },
                        enabled = !running && messages.isNotEmpty(),
                        onClick = {
                            menuOpen = false
                            showClear = true
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.ai_export_conversation)) },
                        onClick = {
                            menuOpen = false
                            exportConversation()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.agent_settings_title)) },
                        onClick = {
                            menuOpen = false
                            showSettings = true
                        }
                    )
                }
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f)
        )
    )

    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))

    if (showAudit) {
        AgentToolAuditDialog(onDismiss = { showAudit = false })
    }
    if (showSettings) {
        AgentSettingsDialog(onDismiss = { showSettings = false })
    }
    if (showClear) {
        AlertDialog(
            onDismissRequest = { showClear = false },
            title = { Text(stringResource(R.string.ai_clear_history_title)) },
            text = { Text(stringResource(R.string.ai_clear_history_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClear = false
                        if (MaodouAgentHistoryEditor.clear(context)) {
                            Toast.makeText(context, clearDoneMessage, Toast.LENGTH_SHORT).show()
                        }
                    }
                ) { Text(stringResource(R.string.ai_session_delete_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { showClear = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }
    if (showSessions) {
        AgentSessionSheet(
            onDismiss = { showSessions = false },
            onSelect = { MaodouAgentSessionController.switchSession(context, it) },
            onNewSession = {
                MaodouAgentSessionController.newSession(context)
                Toast.makeText(context, sessionStartedMessage, Toast.LENGTH_SHORT).show()
            },
            onRename = { id, title ->
                val renamed = MaodouAgentSessionController.renameSession(context, id, title)
                if (renamed != null) {
                    Toast.makeText(context, sessionRenamedMessage, Toast.LENGTH_SHORT).show()
                }
                renamed != null
            },
            onDelete = { id -> MaodouAgentSessionController.deleteSession(context, id) },
        )
    }
    if (showDelete) {
        AgentDeleteSessionDialog(
            onDismiss = { showDelete = false },
            onConfirm = {
                showDelete = false
                val id = MaodouAgentService.currentSessionId.value
                val deleted = id != null && MaodouAgentSessionDeletion.deleteSession(context, id)
                Toast.makeText(
                    context,
                    if (deleted) sessionDeletedMessage else sessionDeleteBusyMessage,
                    Toast.LENGTH_SHORT
                ).show()
            }
        )
    }
}
