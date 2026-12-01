package com.maodouchat.ui.screen.call

import android.annotation.SuppressLint
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallMade
import androidx.compose.material.icons.filled.CallReceived
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SearchOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import com.maodouchat.ui.component.SearchHighlightSurface
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.call.CallLogStore
import com.maodouchat.domain.calls.CallHistoryFilterPolicy
import com.maodouchat.domain.calls.CallHistoryQueryPolicy
import com.maodouchat.domain.calls.CallHistoryTime
import com.maodouchat.domain.calls.CallRelativeTime
import com.maodouchat.ui.component.EmptyState
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.ui.theme.UnreadRed
import kotlinx.coroutines.launch
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.domain.calls.Direction
import com.maodouchat.domain.calls.State

/** 1.29：通话记录页——展示本地 CallLogStore 全量历史，点击回拨，可清空。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
// 资源字符串均在回调/协程内读取，非组合作用域
@SuppressLint("LocalContextGetResourceValueCall")
fun CallHistoryScreen(
    onBack: () -> Unit,
    onCall: (peerId: String, peerName: String, callType: String) -> Unit,
    // 1.366：长按单条支持查看对方资料（与联系人/未接来电交互一致）
    onOpenProfile: (userId: String) -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // clear 后通过 revision 触发重读
    var revision by remember { mutableIntStateOf(0) }
    val logs = remember(revision) { CallLogStore.list(context) }
    // 1.282：长按单条弹出操作菜单（删除该条 / 查看对方资料）
    var entryMenuId by rememberSaveable { mutableStateOf<String?>(null) }
    // 1.323：通话记录搜索（对端名/ID）
    var searchQuery by rememberSaveable { mutableStateOf("") }
    // 0=全部 / 1=未接 / 2=已拨
    var filterIndex by rememberSaveable { mutableIntStateOf(0) }
    var showClearConfirm by rememberSaveable { mutableStateOf(false) }
    val filteredLogs = remember(logs, searchQuery, filterIndex) {
        val base = when (filterIndex) {
            1 -> logs.filter { it.state == State.MISSED }
            2 -> logs.filter { it.direction == Direction.OUTGOING }
            else -> logs
        }
        CallHistoryFilterPolicy.filter(base, searchQuery, onlyMissed = false)
    }
    val showSearch = logs.size >= 6

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.call_log_title), color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.semantics { heading() }) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.common_back), tint = MaterialTheme.colorScheme.onSurface)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                ),
                actions = {
                    if (logs.isNotEmpty()) {
                        TextButton(onClick = { showClearConfirm = true }) {
                            Text(stringResource(R.string.missed_calls_clear_all), color = LocalChatPalette.current.unreadRed)
                        }
                    }
                }
            )
        }
    ) { padding ->
        if (logs.isEmpty()) {
            EmptyState(
                modifier = Modifier.fillMaxSize().padding(padding),
                icon = Icons.Outlined.Call,
                title = stringResource(R.string.call_history_empty),
                subtitle = stringResource(R.string.call_history_empty_subtitle),
                actionText = stringResource(R.string.common_back),
                onAction = onBack,
            )
            return@Scaffold
        }
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            Row(
                modifier = Modifier.padding(
                    horizontal = MaodouDesign.Spacing.lg,
                    vertical = MaodouDesign.Spacing.xs
                ),
                horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
            ) {
                listOf(
                    R.string.call_history_filter_all,
                    R.string.call_history_filter_missed,
                    R.string.call_history_filter_dialed,
                ).forEachIndexed { index, labelRes ->
                    FilterChip(
                        selected = filterIndex == index,
                        onClick = { filterIndex = index },
                        label = { Text(stringResource(labelRes)) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            containerColor = MaterialTheme.colorScheme.surface,
                            labelColor = MaterialTheme.colorScheme.onSurfaceVariant
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = filterIndex == index,
                            borderColor = MaterialTheme.colorScheme.outlineVariant,
                            selectedBorderColor = MaterialTheme.colorScheme.outlineVariant
                        )
                    )
                }
            }
            // 1.323：通话记录搜索（≥6 条时显示）
            if (showSearch) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = CallHistoryQueryPolicy.filterQuery(it) },
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                    placeholder = { Text(stringResource(R.string.missed_calls_search_hint)) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            horizontal = MaodouDesign.Spacing.lg,
                            vertical = MaodouDesign.Spacing.sm
                        )
                )
            }
            if (filteredLogs.isEmpty()) {
                EmptyState(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    icon = Icons.Outlined.SearchOff,
                    title = stringResource(
                        if (searchQuery.isNotBlank()) R.string.missed_calls_search_empty
                        else R.string.call_history_filter_empty,
                    ),
                    subtitle = stringResource(R.string.call_history_empty_hint),
                    actionText = stringResource(R.string.call_history_clear_filters),
                    onAction = {
                        searchQuery = ""
                        filterIndex = 0
                    },
                )
                return@Column
            }
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                vertical = MaodouDesign.Spacing.xs
            )
        ) {
            items(filteredLogs, key = { it.id }) { entry ->
                val isMissed = entry.state == State.MISSED
                val isIncoming = entry.direction == Direction.INCOMING
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        // 1.282：长按单条弹出删除确认（点击仍回拨）
                        .combinedClickable(
                            onClick = {
                                if (!entry.isGroup) {
                                    onCall(entry.peerId, entry.peerName.ifBlank { entry.peerId }, if (entry.isVideo) "VIDEO" else "AUDIO")
                                }
                            },
                            // 1.366：长按弹出操作菜单（删除该条 / 查看对方资料）
                            onLongClick = { entryMenuId = entry.id }
                        )
                        .padding(
                            horizontal = MaodouDesign.Spacing.lg,
                            vertical = MaodouDesign.Spacing.md
                        )
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(MaodouDesign.Size.controlTile)
                            .background(
                                if (isMissed) UnreadRed.copy(alpha = 0.12f) else MaterialTheme.colorScheme.primaryContainer,
                                CircleShape
                            )
                    ) {
                        Icon(
                            imageVector = when {
                                isIncoming -> Icons.Filled.CallReceived
                                else -> Icons.Filled.CallMade
                            },
                            contentDescription = null,
                            tint = if (isMissed) UnreadRed else MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(MaodouDesign.Size.iconCompact)
                        )
                    }
                    Spacer(modifier = Modifier.width(MaodouDesign.Spacing.md))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            // 1.323：搜索时高亮匹配对端名
                            if (searchQuery.isBlank()) androidx.compose.ui.text.AnnotatedString(entry.peerName.ifBlank { entry.peerId })
                            else highlightedText(entry.peerName.ifBlank { entry.peerId }, searchQuery),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xxs))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (entry.isVideo) {
                                Icon(
                                    Icons.Filled.Videocam,
                                    contentDescription = null,
                                    tint = LocalChatPalette.current.textSecondary,
                                    modifier = Modifier.size(MaodouDesign.Size.bubbleMetaIcon)
                                )
                                Spacer(modifier = Modifier.width(MaodouDesign.Spacing.xs))
                            }
                            Text(
                                text = buildString {
                                    append(
                                        when {
                                            isMissed -> context.getString(R.string.missed_calls_badge)
                                            isIncoming -> context.getString(R.string.call_history_incoming)
                                            else -> context.getString(R.string.call_history_outgoing)
                                        }
                                    )
                                    append(" · ")
                                    append(callHistoryRelativeText(context, entry.startedAt))
                                    if (entry.state == State.ANSWERED && entry.durationMs > 0L) {
                                        append(" · ")
                                        append(CallHistoryTime.formatDuration(entry.durationMs))
                                    }
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (isMissed) UnreadRed else LocalChatPalette.current.textSecondary
                            )
                        }
                    }
                    Icon(
                        Icons.Filled.Call,
                        contentDescription = stringResource(R.string.missed_calls_callback),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(MaodouDesign.Size.iconDense)
                    )
                }
            }
        }
        } // Column
    }

    // 1.366：长按单条弹出操作菜单（删除该条 / 查看对方资料）
    entryMenuId?.let { entryId ->
        val target = logs.firstOrNull { it.id == entryId }
        val displayName = target?.peerName?.takeIf(String::isNotBlank)
            ?: target?.peerId
            ?: stringResource(R.string.call_history_unknown_peer)
        ModalBottomSheet(
            onDismissRequest = { entryMenuId = null },
            sheetState = rememberModalBottomSheetState()
        ) {
            TextButton(
                onClick = {
                    val removed = CallLogStore.remove(context, entryId)
                    if (removed && target?.state == State.MISSED) {
                        // 未接来电同 id 记录同步删除，保持会话列表角标/卡片一致（与清空一致走 Room）
                        // U02 延伸：Room 侧收进非 ui 的 MissedCallRoomActions。
                        scope.launch { com.maodouchat.call.MissedCallRoomActions.delete(entryId) }
                    }
                    entryMenuId = null
                    revision++
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.call_history_delete, displayName), modifier = Modifier.fillMaxWidth(), color = LocalChatPalette.current.unreadRed)
            }
            TextButton(
                onClick = {
                    entryMenuId = null
                    onOpenProfile(target?.peerId.orEmpty())
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.call_history_open_profile), modifier = Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.onSurface)
            }
            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.md))
        }
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text(stringResource(R.string.call_history_clear_confirm_title)) },
            text = { Text(stringResource(R.string.call_history_clear_confirm_message)) },
            confirmButton = {
                TextButton(onClick = {
                    showClearConfirm = false
                    // 1.42：与会话列表未接来电「清空」一致——同时清 CallLogStore + Room 未接记录
                    // U02 延伸：Room 侧收进非 ui 的 MissedCallRoomActions。
                    scope.launch { com.maodouchat.call.MissedCallRoomActions.clearAll() }
                    CallLogStore.clear(context)
                    revision++
                }) {
                    Text(stringResource(R.string.call_history_clear_confirm_action), color = LocalChatPalette.current.unreadRed)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }
}

// 相对时间文案：分桶是 domain 纯决策，此处只做资源映射。
private fun callHistoryRelativeText(context: android.content.Context, millis: Long): String =
    when (val bucket = CallHistoryTime.relativeTime(System.currentTimeMillis(), millis)) {
        CallRelativeTime.JustNow -> context.getString(R.string.time_just_now)
        is CallRelativeTime.MinutesAgo -> context.resources.getQuantityString(R.plurals.time_minutes_ago, bucket.minutes, bucket.minutes)
        is CallRelativeTime.HoursAgo -> context.resources.getQuantityString(R.plurals.time_hours_ago, bucket.hours, bucket.hours)
        is CallRelativeTime.DaysAgo -> context.resources.getQuantityString(R.plurals.time_days_ago, bucket.days, bucket.days)
        is CallRelativeTime.Date -> CallHistoryTime.formatDay(bucket.millis)
    }

// G156：原私有副本（18 行）收敛到 ui/component/SearchHighlightText.kt，此处仅剩薄包装。
@Composable
private fun highlightedText(text: String, query: String): AnnotatedString {
    val (c, bg) = SearchHighlightSurface
    return com.maodouchat.ui.component.highlightedText(text, query, c, bg)
}
