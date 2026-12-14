package com.maodouchat.feature.matrix.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.maodouchat.feature.matrix.R
import com.maodouchat.feature.matrix.domain.MatrixRoomSummary
import com.maodouchat.feature.matrix.domain.MatrixSearchPolicy
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Room list in the same visual rhythm as the existing Maodouchat chat list:
 * 56dp avatar, 11dp start / 15dp end inset, 16dp avatar-to-text gap, two-line
 * title/preview and a right-aligned timestamp.
 */
@Composable
fun MatrixRoomListScreen(
    rooms: List<MatrixRoomSummary>,
    userId: String,
    syncStatus: String,
    backendLabel: String,
    isLoading: Boolean,
    onRefresh: () -> Unit,
    onOpenRoom: (MatrixRoomSummary) -> Unit,
    onCreateRoom: () -> Unit,
    onVerify: () -> Unit,
    onLogout: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val filteredRooms = remember(rooms, query) { MatrixSearchPolicy.filterRooms(rooms, query) }
    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = MatrixDesign.Spacing.screenHorizontal, end = MatrixDesign.Spacing.sm)
                    .height(MatrixDesign.Size.minTouchTarget + MatrixDesign.Spacing.md),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Matrix",
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                    )
                    Text(
                        text = userNameLabel(userId),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                        text = "$backendLabel · $syncStatus",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                    IconButton(onClick = onCreateRoom, enabled = !isLoading) {
                        Icon(
                            Icons.Filled.Add,
                            contentDescription = stringResource(R.string.matrix_room_list_new_room),
                        )
                    }
                IconButton(onClick = onRefresh, enabled = !isLoading) {
                    if (isLoading) {
                        CircularProgressIndicator(
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(MatrixDesign.Size.iconMedium),
                        )
                    } else {
                        Icon(
                            Icons.Filled.Refresh,
                            contentDescription = stringResource(R.string.matrix_room_list_refresh),
                        )
                    }
                }
                Text(
                    text = stringResource(R.string.matrix_room_list_verify),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clickable(onClick = onVerify)
                        .padding(horizontal = MatrixDesign.Spacing.sm),
                )
                Text(
                    text = stringResource(R.string.matrix_room_list_exit),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clickable(onClick = onLogout)
                        .padding(horizontal = MatrixDesign.Spacing.sm),
                )
            }

            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text(stringResource(R.string.matrix_room_search_hint)) },
                singleLine = true,
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) {
                            Icon(
                                Icons.Filled.Close,
                                contentDescription = stringResource(R.string.matrix_room_search_clear),
                            )
                        }
                    }
                },
                shape = MatrixDesign.Shapes.control,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        horizontal = MatrixDesign.Spacing.screenHorizontal,
                        vertical = MatrixDesign.Spacing.sm,
                    ),
            )

            if (rooms.isEmpty() && !isLoading) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = stringResource(R.string.matrix_room_list_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else if (filteredRooms.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = stringResource(R.string.matrix_room_list_no_match),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(items = filteredRooms, key = { it.roomId }) { room ->
                        MatrixRoomRow(
                            room = room,
                            aliasMatched = query.isNotBlank() &&
                                MatrixSearchPolicy.matchesAlias(room, query),
                            onClick = { onOpenRoom(room) },
                        )
                        HorizontalDivider(
                            modifier = Modifier.padding(start = roomDividerStart()),
                            thickness = 0.5.dp,
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MatrixRoomRow(
    room: MatrixRoomSummary,
    aliasMatched: Boolean,
    onClick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = MatrixDesign.Size.chatRowStart, end = MatrixDesign.Size.chatRowEnd)
            .height(MatrixDesign.Size.chatListAvatar + MatrixDesign.Spacing.md),
    ) {
        Box(
            modifier = Modifier
                .size(MatrixDesign.Size.chatListAvatar)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Filled.Person,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(MatrixDesign.Size.iconMedium),
            )
        }
        Spacer(modifier = Modifier.width(MatrixDesign.Size.chatAvatarGap))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = room.name,
                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (room.isEncrypted) {
                    Spacer(modifier = Modifier.width(MatrixDesign.Spacing.xs))
                    Icon(
                        imageVector = Icons.Filled.Lock,
                        contentDescription = stringResource(R.string.matrix_room_list_encrypted),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(14.dp),
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
                room.lastMessageTimestamp?.let { timestamp ->
                    Text(
                        text = formatTime(timestamp),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(modifier = Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (aliasMatched) {
                        room.canonicalAlias ?: room.alternativeAliases.firstOrNull().orEmpty()
                    } else {
                        room.lastMessage
                            ?: room.topic
                            ?: stringResource(R.string.matrix_room_list_no_messages)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (aliasMatched) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (room.unreadCount > 0) {
                    Spacer(modifier = Modifier.width(MatrixDesign.Spacing.sm))
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.error)
                            .padding(horizontal = 6.dp, vertical = 1.dp),
                    ) {
                        Text(
                            text = room.unreadCount.coerceAtMost(99).toString(),
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                            color = MaterialTheme.colorScheme.onError,
                        )
                    }
                }
            }
        }
    }
}

private fun roomDividerStart() = MatrixDesign.Size.chatRowStart +
    MatrixDesign.Size.chatListAvatar + MatrixDesign.Size.chatAvatarGap

private fun userNameLabel(userId: String): String {
    val localPart = userId.substringBefore(':').removePrefix("@")
    return if (localPart.isBlank()) userId else "@$localPart"
}

private fun formatTime(timestamp: Long): String {
    val now = System.currentTimeMillis()
    val sameDay = now - timestamp < 24L * 60L * 60L * 1000L
    val pattern = if (sameDay) "HH:mm" else "MM/dd"
    return SimpleDateFormat(pattern, Locale.getDefault()).format(Date(timestamp))
}
