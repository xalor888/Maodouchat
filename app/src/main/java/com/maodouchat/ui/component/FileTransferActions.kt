package com.maodouchat.ui.component

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.domain.messaging.FileTransferPrimaryAction
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.domain.messaging.fileTransferPrimaryAction

@Composable
internal fun FileTransferActions(
    messageId: String,
    state: String?,
    tint: Color,
    onPause: ((String) -> Unit)?,
    onResume: ((String) -> Unit)?,
    onCancel: ((String) -> Unit)?,
) {
    val action = fileTransferPrimaryAction(state)
    when (action) {
        FileTransferPrimaryAction.PAUSE -> {
            Row(modifier = Modifier.height(32.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { onPause?.invoke(messageId) }, modifier = Modifier.size(32.dp), enabled = onPause != null) {
                    Icon(Icons.Default.Pause, stringResource(R.string.chat_file_transfer_pause), tint = tint, modifier = Modifier.size(MaodouDesign.Size.iconDense))
                }
                CancelTransferButton(messageId, tint, onCancel)
            }
        }
        FileTransferPrimaryAction.RESUME, FileTransferPrimaryAction.RETRY -> {
            Row(modifier = Modifier.height(32.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { onResume?.invoke(messageId) }, modifier = Modifier.size(32.dp), enabled = onResume != null) {
                    Icon(
                        if (action == FileTransferPrimaryAction.RETRY) Icons.Default.Refresh else Icons.Default.PlayArrow,
                        stringResource(if (action == FileTransferPrimaryAction.RETRY) R.string.chat_file_transfer_retry else R.string.chat_file_transfer_resume),
                        tint = tint,
                        modifier = Modifier.size(MaodouDesign.Size.iconDense),
                    )
                }
                CancelTransferButton(messageId, tint, onCancel)
            }
        }
        FileTransferPrimaryAction.PROGRESS -> {}
    }
}

@Composable
private fun CancelTransferButton(messageId: String, tint: Color, onCancel: ((String) -> Unit)?) {
    IconButton(onClick = { onCancel?.invoke(messageId) }, modifier = Modifier.size(32.dp), enabled = onCancel != null) {
        Icon(Icons.Default.Close, stringResource(R.string.chat_file_transfer_cancel), tint = tint, modifier = Modifier.size(MaodouDesign.Size.iconDense))
    }
}
