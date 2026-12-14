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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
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
            loadThumbnail = viewModel::thumbnail,
            onBack = viewModel::closeRoom,
            onSend = viewModel::send,
            onAttach = { attachLauncher.launch("*/*") },
            onOpenImage = viewModel::openViewer,
            onToggleMute = viewModel::toggleMute,
        )
        else -> MatrixRoomListScreen(
            rooms = state.rooms,
            userId = session.userId,
            syncStatus = state.syncStatus,
            backendLabel = when (state.backend) {
                MatrixSyncBackend.SDK -> "SDK"
                MatrixSyncBackend.HTTP_FALLBACK -> "HTTP 降级"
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
        title = { Text("新建加密房间") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("房间名称") },
                    singleLine = true,
                    shape = RoundedCornerShape(MatrixDesign.Radius.control),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = invite,
                    onValueChange = { invite = it },
                    label = { Text("邀请用户（可选）") },
                    placeholder = { Text("@user:server") },
                    singleLine = true,
                    shape = RoundedCornerShape(MatrixDesign.Radius.control),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = encrypted, onCheckedChange = { encrypted = it })
                    Icon(Icons.Filled.Lock, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("启用端到端加密（第二期固定开启）")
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
                Text(if (isCreating) "创建中…" else "创建")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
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
                    text = "图片无法解码",
                    color = Color.White,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.align(Alignment.TopEnd).padding(16.dp),
            ) {
                Icon(Icons.Filled.Close, contentDescription = "关闭", tint = Color.White)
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
        is MatrixVerificationState.Requested -> "设备验证请求"
        is MatrixVerificationState.Compare -> "比对安全码"
        MatrixVerificationState.Done -> "设备已验证"
        is MatrixVerificationState.Failed -> "验证失败"
        else -> "设备验证"
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when (state) {
                    is MatrixVerificationState.Requested -> {
                        Text("${state.senderId} 的设备「${state.deviceName ?: state.deviceId}」请求验证。")
                        Text("接受后双方会显示相同的表情或数字，确认一致即可。")
                    }
                    MatrixVerificationState.Accepted,
                    MatrixVerificationState.WaitingForSas,
                    -> Text("等待另一台设备开始 SAS 比对…")
                    is MatrixVerificationState.Compare -> {
                        Text("请确认另一台设备显示相同顺序的安全码：")
                        Text(
                            text = state.values.joinToString("  "),
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.SemiBold,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                        )
                    }
                    MatrixVerificationState.Done -> Text("该设备已通过交叉签名验证，同账号设备之间可以解密彼此的消息。")
                    MatrixVerificationState.Cancelled -> Text("验证已取消。")
                    is MatrixVerificationState.Failed -> Text(state.reason)
                    MatrixVerificationState.Idle -> Unit
                }
            }
        },
        confirmButton = {
            when (state) {
                is MatrixVerificationState.Requested -> Button(onClick = onAccept) { Text("接受") }
                is MatrixVerificationState.Compare -> Button(onClick = onApprove) { Text("一致，确认") }
                MatrixVerificationState.Done -> TextButton(onClick = onDismiss) { Text("完成") }
                else -> TextButton(onClick = onCancel) { Text("取消") }
            }
        },
        dismissButton = {
            if (state !is MatrixVerificationState.Done) {
                OutlinedButton(onClick = onCancel) { Text("关闭") }
            }
        },
    )
}
