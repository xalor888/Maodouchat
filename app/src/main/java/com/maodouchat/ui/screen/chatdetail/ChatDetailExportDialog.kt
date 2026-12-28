package com.maodouchat.ui.screen.chatdetail

import android.annotation.SuppressLint
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.maodouchat.R
import com.maodouchat.core.model.ChatDetailUiState
import com.maodouchat.core.session.SensitiveAction
import com.maodouchat.domain.messaging.ChatExportFormat
import com.maodouchat.domain.messaging.ChatExportProgress
import com.maodouchat.domain.messaging.ChatExportScope
import com.maodouchat.security.SensitiveActionGate
import com.maodouchat.session.CurrentSession
import com.maodouchat.ui.component.mochi.MaodouDialog
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.util.ChatExport
import com.maodouchat.util.RuntimeFlags
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun canShowChatExportMenuItem(
    exportEnabled: Boolean,
    state: ChatDetailUiState,
): Boolean {
    if (!exportEnabled) return false
    val chat = state.chat ?: return false
    if (state.isSecretChat == true || chat.isSecret) return false
    if (state.isChatLocked == true && !state.isChatUnlocked) return false
    return true
}

@Composable
@SuppressLint("LocalContextGetResourceValueCall")
internal fun ChatDetailExportHost(
    dialogs: ChatDetailDialogState,
    state: ChatDetailUiState,
    viewModel: ChatDetailViewModel,
    sensitiveAuthTitle: String,
    sensitiveAuthExport: String,
    sensitiveAuthFailed: String,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val exportProgress by viewModel.exportProgress.collectAsStateWithLifecycle()
    var selectedFormatName by rememberSaveable { mutableStateOf(ChatExportFormat.JSON.name) }
    var selectedScopeName by rememberSaveable { mutableStateOf(ChatExportScope.RECENT_2000.name) }
    var pendingChatId by rememberSaveable { mutableStateOf("") }
    var pendingOwnerId by rememberSaveable { mutableStateOf("") }
    var pendingFormatName by rememberSaveable { mutableStateOf("") }
    var pendingScopeName by rememberSaveable { mutableStateOf("") }

    fun clearPendingRequest() {
        pendingChatId = ""
        pendingOwnerId = ""
        pendingFormatName = ""
        pendingScopeName = ""
    }

    fun handlePickedUri(uri: Uri?) {
        val expectedChatId = pendingChatId
        val expectedOwnerId = pendingOwnerId
        val format = ChatExportFormat.fromNameOrDefault(pendingFormatName)
        val scopeLimit = ChatExportScope.fromNameOrDefault(pendingScopeName)
        clearPendingRequest()
        if (uri == null) return
        val liveOwnerId = CurrentSession.ownerUserId()
        if (
            expectedChatId.isBlank() ||
            expectedOwnerId.isBlank() ||
            expectedOwnerId == "me" ||
            liveOwnerId != expectedOwnerId
        ) {
            scope.launch {
                withContext(Dispatchers.IO) {
                    ChatExport.deleteSafDocument(context, uri)
                }
            }
            Toast.makeText(
                context,
                context.getString(R.string.error_session_expired),
                Toast.LENGTH_SHORT,
            ).show()
            return
        }
        viewModel.exportChatToSaf(
            format = format,
            scopeLimit = scopeLimit,
            expectedChatId = expectedChatId,
            expectedOwnerId = expectedOwnerId,
            openWriter = { ChatExport.openSafWriter(context, uri) },
            deleteAbandonedOutput = { ChatExport.deleteSafDocument(context, uri) },
        )
    }

    val jsonLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(ChatExportFormat.JSON.mimeType),
        onResult = ::handlePickedUri,
    )
    val textLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(ChatExportFormat.TEXT.mimeType),
        onResult = ::handlePickedUri,
    )

    val selectedFormat = ChatExportFormat.fromNameOrDefault(selectedFormatName)
    val selectedScope = ChatExportScope.fromNameOrDefault(selectedScopeName)

    ChatExportDialog(
        visible = dialogs.showExportDialog,
        selectedFormat = selectedFormat,
        selectedScope = selectedScope,
        onSelectFormat = { selectedFormatName = it.name },
        onSelectScope = { selectedScopeName = it.name },
        onDismiss = { dialogs.showExportDialog = false },
        onConfirm = {
            dialogs.showExportDialog = false
            if (!RuntimeFlags.isEnabled(context, RuntimeFlags.CHAT_EXPORT)) {
                Toast.makeText(
                    context,
                    context.getString(R.string.chat_export_disabled),
                    Toast.LENGTH_SHORT,
                ).show()
                return@ChatExportDialog
            }
            val chat = state.chat ?: return@ChatExportDialog
            if (state.isSecretChat == true || chat.isSecret || (state.isChatLocked == true && !state.isChatUnlocked)) {
                Toast.makeText(
                    context,
                    context.getString(R.string.secret_chat_export_blocked),
                    Toast.LENGTH_SHORT,
                ).show()
                return@ChatExportDialog
            }
            val ownerId = CurrentSession.ownerUserId()
            if (ownerId.isBlank() || ownerId == "me" || CurrentSession.snapshot().token.isNullOrBlank()) {
                Toast.makeText(
                    context,
                    context.getString(R.string.error_session_expired),
                    Toast.LENGTH_SHORT,
                ).show()
                return@ChatExportDialog
            }
            val chatName = if (chat.isGroup) {
                chat.groupName?.takeIf { it.isNotBlank() } ?: context.getString(R.string.chat_group)
            } else {
                chat.participants.firstOrNull { it.id != ownerId }?.name?.takeIf { it.isNotBlank() }
                    ?: state.contact.displayName
            }
            SensitiveActionGate.confirm(
                context = context,
                action = SensitiveAction.EXPORT_CHAT,
                title = sensitiveAuthTitle,
                subtitle = sensitiveAuthExport,
                onSuccess = {
                    val liveOwnerId = CurrentSession.ownerUserId()
                    if (liveOwnerId != ownerId || CurrentSession.snapshot().token.isNullOrBlank()) {
                        Toast.makeText(
                            context,
                            context.getString(R.string.error_session_expired),
                            Toast.LENGTH_SHORT,
                        ).show()
                        return@confirm
                    }
                    pendingChatId = chat.id
                    pendingOwnerId = ownerId
                    pendingFormatName = selectedFormat.name
                    pendingScopeName = selectedScope.name
                    val suggestedName = ChatExport.buildSuggestedFileName(
                        chatName = chatName,
                        format = selectedFormat,
                    )
                    val launchResult = runCatching {
                        when (selectedFormat) {
                            ChatExportFormat.JSON -> jsonLauncher.launch(suggestedName)
                            ChatExportFormat.TEXT -> textLauncher.launch(suggestedName)
                        }
                    }
                    if (launchResult.isFailure) {
                        clearPendingRequest()
                        Toast.makeText(
                            context,
                            context.getString(R.string.chat_export_picker_unavailable),
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                },
                onFailure = { message ->
                    Toast.makeText(
                        context,
                        message?.takeIf { it.isNotBlank() } ?: sensitiveAuthFailed,
                        Toast.LENGTH_SHORT,
                    ).show()
                },
            )
        },
    )

    ChatExportProgressDialog(
        progress = exportProgress,
        onCancel = { viewModel.cancelChatExport(userInitiated = true) },
    )
}

@Composable
internal fun ChatExportDialog(
    visible: Boolean,
    selectedFormat: ChatExportFormat,
    selectedScope: ChatExportScope,
    onSelectFormat: (ChatExportFormat) -> Unit,
    onSelectScope: (ChatExportScope) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    if (!visible) return
    MaodouDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.chat_export_dialog_title),
        content = {
            Column(verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm)) {
                Text(
                    text = stringResource(R.string.chat_export_dialog_notice),
                    style = MaterialTheme.typography.bodySmall,
                    color = LocalChatPalette.current.textSecondary,
                )
                Text(
                    text = stringResource(R.string.chat_export_format_label),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(top = MaodouDesign.Spacing.xs),
                )
                ChatExportOptionRow(
                    label = stringResource(R.string.chat_export_format_json),
                    selected = selectedFormat == ChatExportFormat.JSON,
                    onClick = { onSelectFormat(ChatExportFormat.JSON) },
                )
                ChatExportOptionRow(
                    label = stringResource(R.string.chat_export_format_text),
                    selected = selectedFormat == ChatExportFormat.TEXT,
                    onClick = { onSelectFormat(ChatExportFormat.TEXT) },
                )
                Text(
                    text = stringResource(R.string.chat_export_scope_label),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(top = MaodouDesign.Spacing.xs),
                )
                ChatExportOptionRow(
                    label = stringResource(R.string.chat_export_scope_200),
                    selected = selectedScope == ChatExportScope.RECENT_200,
                    onClick = { onSelectScope(ChatExportScope.RECENT_200) },
                )
                ChatExportOptionRow(
                    label = stringResource(R.string.chat_export_scope_2000),
                    selected = selectedScope == ChatExportScope.RECENT_2000,
                    onClick = { onSelectScope(ChatExportScope.RECENT_2000) },
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(stringResource(R.string.chat_export_choose_location))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
}

@Composable
private fun ChatExportOptionRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        RadioButton(
            selected = selected,
            onClick = onClick,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(start = MaodouDesign.Spacing.xs),
        )
    }
}

@Composable
internal fun ChatExportProgressDialog(
    progress: ChatExportProgress,
    onCancel: () -> Unit,
) {
    if (progress !is ChatExportProgress.Exporting) return
    MaodouDialog(
        onDismissRequest = onCancel,
        title = stringResource(R.string.chat_export_progress_title),
        content = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.md),
                modifier = Modifier.fillMaxWidth(),
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(MaodouDesign.Size.iconMedium),
                    strokeWidth = MaodouDesign.Stroke.actionIndicator,
                )
                Text(
                    text = if (progress.total > 0) {
                        stringResource(R.string.chat_export_progress_count, progress.current, progress.total)
                    } else {
                        stringResource(R.string.chat_export_progress_loading)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onCancel) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
}
