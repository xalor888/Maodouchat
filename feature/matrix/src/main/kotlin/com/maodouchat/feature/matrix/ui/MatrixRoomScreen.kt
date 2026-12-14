package com.maodouchat.feature.matrix.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.maodouchat.feature.matrix.R
import com.maodouchat.feature.matrix.domain.MatrixAttachmentPolicy
import com.maodouchat.feature.matrix.domain.MatrixMessage
import com.maodouchat.feature.matrix.domain.MatrixMessageKind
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
    isUploading: Boolean,
    isMuted: Boolean,
    errorMessage: String?,
    draftInsert: String?,
    messageSearch: MatrixMessageSearchState,
    highlightedEventId: String?,
    loadThumbnail: suspend (String) -> ByteArray?,
    onBack: () -> Unit,
    onSend: (String) -> Unit,
    onAttach: () -> Unit,
    onOpenImage: (MatrixMessage) -> Unit,
    onToggleMute: () -> Unit,
    onDraftInsertConsumed: () -> Unit,
    onSearchMessages: (String) -> Unit,
    onClearMessageSearch: () -> Unit,
    onFocusMessage: (String) -> Unit,
    onSummarize: () -> Unit,
    onTranslateMessage: (MatrixMessage, String) -> Unit,
    onSuggestReplies: (MatrixMessage) -> Unit,
) {
    var draft by remember(room.roomId) { mutableStateOf("") }
    var searchVisible by remember(room.roomId) { mutableStateOf(false) }
    var searchQuery by remember(room.roomId) { mutableStateOf("") }
    var actionMessage by remember(room.roomId) { mutableStateOf<MatrixMessage?>(null) }
    val listState = rememberLazyListState()

    LaunchedEffect(draftInsert) {
        draftInsert?.let {
            draft = it
            onDraftInsertConsumed()
        }
    }

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty() && highlightedEventId == null) {
            listState.scrollToItem(messages.lastIndex)
        }
    }

    LaunchedEffect(highlightedEventId) {
        val target = highlightedEventId ?: return@LaunchedEffect
        val index = messages.indexOfFirst { it.eventId == target }
        if (index >= 0) listState.animateScrollToItem(index)
    }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = room.name,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.titleMedium,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                if (room.isEncrypted) {
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Icon(
                                        imageVector = Icons.Filled.Lock,
                                        contentDescription = stringResource(R.string.matrix_room_encrypted_description),
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }
                            Text(
                                text = if (room.isEncrypted) {
                                    "${room.roomId} · ${stringResource(R.string.matrix_room_encrypted_description)}"
                                } else {
                                    room.roomId
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(
                                Icons.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.matrix_room_back),
                            )
                        }
                    },
                    actions = {
                        TextButton(onClick = onSummarize) {
                            Text(stringResource(R.string.matrix_room_ai_summary))
                        }
                        IconButton(
                            onClick = {
                                searchVisible = !searchVisible
                                if (!searchVisible) {
                                    searchQuery = ""
                                    onClearMessageSearch()
                                }
                            },
                        ) {
                            Icon(
                                imageVector = if (searchVisible) Icons.Filled.Close else Icons.Filled.Search,
                                contentDescription = stringResource(
                                    if (searchVisible) {
                                        R.string.matrix_room_search_close
                                    } else {
                                        R.string.matrix_room_search
                                    },
                                ),
                            )
                        }
                        TextButton(onClick = onToggleMute) {
                            Text(
                                stringResource(
                                    if (isMuted) R.string.matrix_room_muted else R.string.matrix_room_mute,
                                ),
                            )
                        }
                    },
                )
                if (searchVisible) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = {
                            searchQuery = it
                            onSearchMessages(it)
                        },
                        placeholder = { Text(stringResource(R.string.matrix_room_search)) },
                        singleLine = true,
                        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                        shape = RoundedCornerShape(MatrixDesign.Radius.control),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = MatrixDesign.Spacing.md, vertical = MatrixDesign.Spacing.sm),
                    )
                }
            }
        },
        bottomBar = {
            Column {
                if (!errorMessage.isNullOrBlank()) {
                    Text(
                        text = errorMessage,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = MatrixDesign.Spacing.lg),
                    )
                }
                Row(
                    verticalAlignment = Alignment.Bottom,
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .imePadding()
                        .padding(horizontal = MatrixDesign.Spacing.sm, vertical = MatrixDesign.Spacing.sm),
                ) {
                    IconButton(
                        onClick = onAttach,
                        enabled = !isUploading && !isSending,
                        modifier = Modifier.size(MatrixDesign.Size.minTouchTarget),
                    ) {
                        if (isUploading) {
                            CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                        } else {
                            Text("📎", style = MaterialTheme.typography.titleLarge)
                        }
                    }
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        placeholder = { Text(stringResource(R.string.matrix_room_input_hint)) },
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
                            Icon(
                                Icons.Filled.Send,
                                contentDescription = stringResource(R.string.matrix_room_send),
                            )
                        }
                    }
                }
            }
        },
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            if (searchVisible) {
                MatrixMessageSearchResults(
                    state = messageSearch,
                    messages = messages,
                    onJumpToMessage = { eventId ->
                        searchVisible = false
                        searchQuery = ""
                        onFocusMessage(eventId)
                    },
                    onRetry = onSearchMessages,
                )
            } else when {
                isLoading && messages.isEmpty() -> {
                    CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                }
                messages.isEmpty() -> {
                    Text(
                        text = if (room.isEncrypted) {
                            stringResource(R.string.matrix_room_empty_encrypted)
                        } else {
                            stringResource(R.string.matrix_room_empty)
                        },
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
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
                            MatrixMessageBubble(
                                message = message,
                                highlighted = message.eventId == highlightedEventId,
                                loadThumbnail = loadThumbnail,
                                onOpenImage = { onOpenImage(message) },
                                onLongPress = { actionMessage = message },
                            )
                        }
                    }
                }
            }
        }
    }

    actionMessage?.let { message ->
        MatrixMessageActionDialog(
            message = message,
            onDismiss = { actionMessage = null },
            onTranslate = onTranslateMessage,
            onSuggestReplies = onSuggestReplies,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MatrixMessageBubble(
    message: MatrixMessage,
    highlighted: Boolean,
    loadThumbnail: suspend (String) -> ByteArray?,
    onOpenImage: () -> Unit,
    onLongPress: () -> Unit,
) {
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
        Surface(
            color = when {
                highlighted -> MaterialTheme.colorScheme.secondaryContainer
                message.isOwn -> MaterialTheme.colorScheme.primaryContainer
                else -> MaterialTheme.colorScheme.surfaceVariant
            },
            shape = RoundedCornerShape(MatrixDesign.Radius.card),
            border = if (highlighted) {
                BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
            } else {
                null
            },
            modifier = Modifier
                .fillMaxWidth(0.82f)
                .padding(top = 1.dp)
                .combinedClickable(onClick = {}, onLongClick = onLongPress),
        ) {
            Column(modifier = Modifier.padding(horizontal = MatrixDesign.Spacing.md, vertical = MatrixDesign.Spacing.sm)) {
                when (message.kind) {
                    MatrixMessageKind.IMAGE -> MatrixImageContent(
                        message = message,
                        loadThumbnail = loadThumbnail,
                        onOpenImage = onOpenImage,
                    )
                    MatrixMessageKind.FILE -> MatrixFileContent(message)
                    MatrixMessageKind.ENCRYPTED -> Text(
                        text = "🔒 ${message.body}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                    else -> Text(text = message.body, style = MaterialTheme.typography.bodyMedium)
                }
                Row(
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                ) {
                    if (message.isEncryptedRoom) {
                        Icon(
                            imageVector = Icons.Filled.Lock,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(11.dp),
                        )
                        Spacer(modifier = Modifier.width(3.dp))
                    }
                    Text(
                        text = formatMessageTime(message.timestamp),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (message.sendState != MatrixMessage.SendState.SENT) {
                        Spacer(modifier = Modifier.width(MatrixDesign.Spacing.xs))
                        Text(
                            text = stringResource(
                                if (message.sendState == MatrixMessage.SendState.SENDING) {
                                    R.string.matrix_room_sending
                                } else {
                                    R.string.matrix_room_send_failed
                                },
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (message.sendState == MatrixMessage.SendState.FAILED) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MatrixImageContent(
    message: MatrixMessage,
    loadThumbnail: suspend (String) -> ByteArray?,
    onOpenImage: () -> Unit,
) {
    val url = message.mediaUrl
    val bytes by produceState<ByteArray?>(initialValue = null, key1 = url) {
        value = url?.let { loadThumbnail(it) }
    }
    val bitmap = remember(bytes) {
        bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
    }
    if (bitmap != null) {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = message.fileName ?: stringResource(R.string.matrix_room_image),
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 120.dp, max = 260.dp)
                .clickable(onClick = onOpenImage),
        )
    } else {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxWidth()
                .height(140.dp)
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
                .clickable(onClick = onOpenImage),
        ) {
            CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
        }
    }
}

@Composable
private fun MatrixFileContent(message: MatrixMessage) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("📄", style = MaterialTheme.typography.titleLarge)
        Spacer(modifier = Modifier.width(MatrixDesign.Spacing.sm))
        Column {
            Text(
                text = message.fileName ?: message.body,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            message.mediaSize?.let {
                Text(
                    text = MatrixAttachmentPolicy.formatBytes(it),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private fun formatMessageTime(timestamp: Long): String =
    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(timestamp))
