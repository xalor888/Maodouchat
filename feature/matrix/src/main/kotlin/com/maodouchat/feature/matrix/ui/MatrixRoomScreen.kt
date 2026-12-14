package com.maodouchat.feature.matrix.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.maodouchat.feature.matrix.domain.MatrixMessage
import com.maodouchat.feature.matrix.domain.MatrixRoomSummary
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MatrixRoomScreen(
    room: MatrixRoomSummary,
    messages: List<MatrixMessage>,
    isLoading: Boolean,
    isSending: Boolean,
    errorMessage: String?,
    onBack: () -> Unit,
    onSend: (String) -> Unit,
) {
    var draft by remember(room.roomId) { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.scrollToItem(messages.lastIndex)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = room.name,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = room.roomId,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
        bottomBar = {
            Row(
                verticalAlignment = Alignment.Bottom,
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(horizontal = MatrixDesign.Spacing.sm, vertical = MatrixDesign.Spacing.sm),
            ) {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    placeholder = { Text("输入消息") },
                    maxLines = 4,
                    shape = RoundedCornerShape(MatrixDesign.Radius.control),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Text,
                        imeAction = ImeAction.Send,
                    ),
                    keyboardActions = KeyboardActions(
                        onSend = {
                            val text = draft.trim()
                            if (text.isNotEmpty() && !isSending) {
                                onSend(text)
                                draft = ""
                            }
                        },
                    ),
                    modifier = Modifier.weight(1f),
                )
                Spacer(modifier = Modifier.width(MatrixDesign.Spacing.sm))
                IconButton(
                    onClick = {
                        val text = draft.trim()
                        if (text.isNotEmpty() && !isSending) {
                            onSend(text)
                            draft = ""
                        }
                    },
                    enabled = draft.isNotBlank() && !isSending,
                    modifier = Modifier.size(MatrixDesign.Size.minTouchTarget),
                ) {
                    if (isSending) {
                        CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                    } else {
                        Icon(Icons.Filled.Send, contentDescription = "发送")
                    }
                }
            }
        },
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            when {
                isLoading && messages.isEmpty() -> {
                    CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                }
                !errorMessage.isNullOrBlank() && messages.isEmpty() -> {
                    Text(
                        text = errorMessage,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.align(Alignment.Center).padding(MatrixDesign.Spacing.lg),
                    )
                }
                else -> {
                    LazyColumn(
                        state = listState,
                        verticalArrangement = Arrangement.spacedBy(MatrixDesign.Spacing.xs),
                        modifier = Modifier.fillMaxSize().padding(horizontal = MatrixDesign.Spacing.md),
                    ) {
                        items(items = messages, key = { it.eventId }) { message ->
                            MatrixMessageBubble(message = message)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MatrixMessageBubble(message: MatrixMessage) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (message.isOwn) Alignment.End else Alignment.Start,
    ) {
        if (!message.isOwn) {
            Text(
                text = message.senderName ?: message.senderId.substringBefore(':').removePrefix("@"),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Box(
            contentAlignment = if (message.isOwn) Alignment.CenterEnd else Alignment.CenterStart,
            modifier = Modifier
                .fillMaxWidth(0.78f)
                .padding(top = 1.dp)
                .let {
                    if (message.isOwn) it else it
                },
        ) {
            androidx.compose.material3.Surface(
                color = if (message.isOwn) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceVariant
                },
                shape = RoundedCornerShape(MatrixDesign.Radius.card),
            ) {
                Column(modifier = Modifier.padding(horizontal = MatrixDesign.Spacing.md, vertical = MatrixDesign.Spacing.sm)) {
                    Text(text = message.body, style = MaterialTheme.typography.bodyMedium)
                    Row(
                        horizontalArrangement = Arrangement.End,
                        modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                    ) {
                        Text(
                            text = formatMessageTime(message.timestamp),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (message.sendState == MatrixMessage.SendState.SENDING) {
                            Spacer(modifier = Modifier.width(MatrixDesign.Spacing.xs))
                            Text(
                                text = "发送中",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun formatMessageTime(timestamp: Long): String =
    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(timestamp))
