package com.maodouchat.feature.matrix.ui

import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.maodouchat.feature.matrix.R
import com.maodouchat.feature.matrix.data.MatrixVerificationState
import com.maodouchat.feature.matrix.domain.MatrixMessage
import com.maodouchat.feature.matrix.domain.MatrixMessageKind
import com.maodouchat.feature.matrix.domain.MatrixSyncBackend

/**
 * Single entry point the app shell hosts. Keeping the navigation inside this
 * feature means `:app` only needs one composable + one route.
 */
@Composable
fun MatrixEntryScreen(
    onExit: () -> Unit,
    initialRoomId: String? = null,
    viewModel: MatrixViewModel = viewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val selectedRoom = state.selectedRoom
    val session = state.session
    var showCreateRoom by remember { mutableStateOf(false) }
    val attachLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) viewModel.sendAttachment(uri, null, null)
    }

    LaunchedEffect(initialRoomId, session?.userId) {
        if (initialRoomId != null && session != null) {
            viewModel.openRoomById(initialRoomId)
        }
    }

    when {
        session == null -> MatrixLoginScreen(
            isLoading = state.isLoading,
            errorMessage = state.errorMessage,
            onLogin = viewModel::login,
        )
        selectedRoom != null -> MatrixRoomScreen(
            room = selectedRoom,
            messages = state.messages,
            isLoading = state.isLoading,
            isSending = state.isSending,
            isUploading = state.isUploading,
            isMuted = state.roomMuted,
            errorMessage = state.errorMessage,
            draftInsert = state.draftInsert,
            messageSearch = state.messageSearch,
            highlightedEventId = state.highlightedEventId,
            loadThumbnail = viewModel::thumbnail,
            onBack = viewModel::closeRoom,
            onSend = viewModel::send,
            onAttach = { attachLauncher.launch("*/*") },
            onOpenImage = viewModel::openViewer,
            onToggleMute = viewModel::toggleMute,
            onDraftInsertConsumed = viewModel::consumeDraftInsert,
            onSearchMessages = viewModel::searchMessages,
            onClearMessageSearch = viewModel::clearMessageSearch,
            onFocusMessage = viewModel::focusMessage,
            onSummarize = viewModel::summarizeRoom,
            onTranslateMessage = viewModel::translateMessage,
            onSuggestReplies = viewModel::suggestReplies,
        )
        else -> MatrixRoomListScreen(
            rooms = state.rooms,
            userId = session.userId,
            syncStatus = state.syncStatus,
            backendLabel = when (state.backend) {
                MatrixSyncBackend.SDK -> stringResource(R.string.matrix_backend_sdk)
                MatrixSyncBackend.HTTP_FALLBACK -> stringResource(R.string.matrix_backend_http)
            },
            isLoading = state.isLoading,
            onRefresh = viewModel::refresh,
            onOpenRoom = viewModel::openRoom,
            onCreateRoom = { showCreateRoom = true },
            onVerify = viewModel::requestVerification,
            onLogout = {
                viewModel.logout()
                onExit()
            },
        )
    }

    if (showCreateRoom) {
        MatrixCreateRoomDialog(
            isCreating = state.isCreatingRoom,
            errorMessage = state.errorMessage,
            onDismiss = { showCreateRoom = false },
            onCreate = { name, invite ->
                viewModel.createRoom(name, invite, encrypt = true)
                showCreateRoom = false
            },
        )
    }

    state.viewer?.let { viewer ->
        MatrixImageViewerDialog(viewer = viewer, onDismiss = viewModel::closeViewer)
    }

    state.aiDialog?.let { dialog ->
        MatrixAiDialogHost(
            dialog = dialog,
            onDismiss = viewModel::dismissAiDialog,
            onUseSuggestion = viewModel::insertDraft,
        )
    }

    if (state.verification != MatrixVerificationState.Idle) {
        MatrixVerificationDialog(
            state = state.verification,
            onAccept = viewModel::acceptVerification,
            onApprove = viewModel::approveVerification,
            onCancel = viewModel::cancelVerification,
            onDismiss = viewModel::cancelVerification,
        )
    }
}

@Composable
private fun MatrixCreateRoomDialog(
    isCreating: Boolean,
    errorMessage: String?,
    onDismiss: () -> Unit,
    onCreate: (name: String, inviteUserId: String?) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var invite by remember { mutableStateOf("") }
    var encrypted by remember { mutableStateOf(true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.matrix_create_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.matrix_create_name)) },
                    singleLine = true,
                    shape = RoundedCornerShape(MatrixDesign.Radius.control),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = invite,
                    onValueChange = { invite = it },
                    label = { Text(stringResource(R.string.matrix_create_invite)) },
                    placeholder = { Text(stringResource(R.string.matrix_create_invite_placeholder)) },
                    singleLine = true,
                    shape = RoundedCornerShape(MatrixDesign.Radius.control),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = encrypted, onCheckedChange = { encrypted = it })
                    Icon(Icons.Filled.Lock, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(stringResource(R.string.matrix_create_encrypt))
                }
                if (!errorMessage.isNullOrBlank()) {
                    Text(errorMessage, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onCreate(name.trim(), invite.trim().takeIf { it.isNotBlank() }) },
                enabled = name.isNotBlank() && !isCreating && encrypted,
            ) {
                Text(
                    stringResource(
                        if (isCreating) R.string.matrix_create_creating else R.string.matrix_create_action,
                    ),
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.matrix_create_cancel))
            }
        },
    )
}

@Composable
private fun MatrixImageViewerDialog(viewer: MatrixImageViewer, onDismiss: () -> Unit) {
    val bitmap = remember(viewer.bytes) {
        BitmapFactory.decodeByteArray(viewer.bytes, 0, viewer.bytes.size)
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
            if (bitmap != null) {
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = viewer.fileName,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Text(
                    text = stringResource(R.string.matrix_image_decode_failed),
                    color = Color.White,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.align(Alignment.TopEnd).padding(16.dp),
            ) {
                Icon(
                    Icons.Filled.Close,
                    contentDescription = stringResource(R.string.matrix_close),
                    tint = Color.White,
                )
            }
            Text(
                text = viewer.fileName,
                color = Color.White,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.align(Alignment.BottomCenter).padding(24.dp),
            )
        }
    }
}

@Composable
private fun MatrixVerificationDialog(
    state: MatrixVerificationState,
    onAccept: () -> Unit,
    onApprove: () -> Unit,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
) {
    val title = when (state) {
        is MatrixVerificationState.Requested -> stringResource(R.string.matrix_verify_requested)
        is MatrixVerificationState.Compare -> stringResource(R.string.matrix_verify_compare)
        MatrixVerificationState.Done -> stringResource(R.string.matrix_verify_done)
        is MatrixVerificationState.Failed -> stringResource(R.string.matrix_verify_failed)
        else -> stringResource(R.string.matrix_verify_title)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when (state) {
                    is MatrixVerificationState.Requested -> {
                        Text(
                            stringResource(
                                R.string.matrix_verify_requested_detail,
                                state.senderId,
                                state.deviceName ?: state.deviceId,
                            ),
                        )
                        Text(stringResource(R.string.matrix_verify_requested_hint))
                    }
                    MatrixVerificationState.Accepted,
                    MatrixVerificationState.WaitingForSas,
                    -> Text(stringResource(R.string.matrix_verify_waiting))
                    is MatrixVerificationState.Compare -> {
                        Text(stringResource(R.string.matrix_verify_compare_hint))
                        Text(
                            text = state.values.joinToString("  "),
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.SemiBold,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                        )
                    }
                    MatrixVerificationState.Done -> Text(stringResource(R.string.matrix_verify_done_detail))
                    MatrixVerificationState.Cancelled -> Text(stringResource(R.string.matrix_verify_cancelled))
                    is MatrixVerificationState.Failed -> Text(state.reason)
                    MatrixVerificationState.Idle -> Unit
                }
            }
        },
        confirmButton = {
            when (state) {
                is MatrixVerificationState.Requested -> Button(onClick = onAccept) {
                    Text(stringResource(R.string.matrix_verify_accept))
                }
                is MatrixVerificationState.Compare -> Button(onClick = onApprove) {
                    Text(stringResource(R.string.matrix_verify_confirm))
                }
                MatrixVerificationState.Done -> TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.matrix_verify_finish))
                }
                else -> TextButton(onClick = onCancel) {
                    Text(stringResource(R.string.matrix_create_cancel))
                }
            }
        },
        dismissButton = {
            if (state !is MatrixVerificationState.Done) {
                OutlinedButton(onClick = onCancel) {
                    Text(stringResource(R.string.matrix_verify_close))
                }
            }
        },
    )
}
