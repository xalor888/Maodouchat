package com.maodouchat.ui.screen.chatdetail


/**
 * 聊天页的「文本输入类」对话框（G130 从 `ChatDetailMiscDialogs.kt` 拆出，原 351 行）。
 *
 * 留守：`GifSearchDialog`（GIF 网格 + 搜索 + 点击发送）。
 * 文本辅助对话框簇（翻译目标语言多选/快捷短语管理）已拆到同包 `ChatDetailTextAssistDialogs.kt`。
 *
 * **拆解约束**：不抓任何全局单例、不读数据库、不 import `MaodouchatApp`。
 * 纯搬移，不改判断。
 */

import android.net.Uri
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.maodouchat.R
import com.maodouchat.domain.messaging.GifSearchPolicy
import com.maodouchat.domain.messaging.LocalGifItem
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.Outline
import com.maodouchat.ui.theme.Primary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun GifSearchDialog(
    onPickUri: (Uri, String?) -> Unit,
    onBrowseFiles: () -> Unit,
    onRequestPermission: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var query by rememberSaveable { mutableStateOf("") }
    var loading by remember { mutableStateOf(true) }
    var items by remember { mutableStateOf<List<LocalGifItem>>(emptyList()) }
    // 任一相关读权限被授予即可扫描（API 34+ 的「仅选中的照片」也算）。
    val granted = com.maodouchat.util.GifLibrary.hasReadPermission(context)
    // 查询被系统拒绝（权限被撤回 / 授权失败）：显示「需要相册权限」而不是空白列表，
    // 否则用户会以为设备上没有 GIF，误以为「授予权限」按钮没用。
    var queryDenied by remember { mutableStateOf(false) }
    val needsPermission = !granted || queryDenied

    LaunchedEffect(granted) {
        queryDenied = false
        if (!granted) {
            loading = false
            items = emptyList()
            return@LaunchedEffect
        }
        loading = true
        val scanned = withContext(Dispatchers.IO) {
            try {
                com.maodouchat.util.GifLibrary.queryLocalGifs(context) to false
            } catch (security: SecurityException) {
                emptyList<com.maodouchat.domain.messaging.LocalGifItem>() to true
            }
        }
        items = scanned.first
        queryDenied = scanned.second
        loading = false
    }

    val recentIds = remember { com.maodouchat.util.GifSearchPreferences.getRecentIds(context) }
    val filtered = remember(items, query, recentIds) {
        GifSearchPolicy.filterAndSort(items, query, recentIds)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.gif_search_title)) },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = stringResource(R.string.gif_search_local_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = LocalChatPalette.current.textSecondary
                )
                Spacer(modifier = Modifier.height(8.dp))
                if (needsPermission) {
                    Text(
                        text = stringResource(R.string.gif_search_permission),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    TextButton(onClick = onRequestPermission) {
                        Text(stringResource(R.string.gif_search_grant))
                    }
                } else {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it.take(64) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        placeholder = { Text(stringResource(R.string.gif_search_hint)) },
                        textStyle = MaterialTheme.typography.bodySmall,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Primary,
                            unfocusedBorderColor = Outline
                        )
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    when {
                        loading -> {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.primary)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = stringResource(R.string.gif_search_loading),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = LocalChatPalette.current.textSecondary
                                )
                            }
                        }
                        filtered.isEmpty() -> {
                            Text(
                                text = stringResource(
                                    if (query.isBlank()) R.string.gif_search_empty
                                    else R.string.gif_search_empty_query
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = LocalChatPalette.current.textSecondary
                            )
                        }
                        else -> {
                            Text(
                                text = pluralStringResource(R.plurals.gif_search_count, filtered.size, filtered.size),
                                style = MaterialTheme.typography.labelSmall,
                                color = LocalChatPalette.current.textHint,
                                modifier = Modifier.padding(bottom = 4.dp)
                            )
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 280.dp)
                                    .verticalScroll(rememberScrollState())
                            ) {
                                filtered.chunked(3).forEach { row ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        row.forEach { item ->
                                            Box(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .height(88.dp)
                                                    .clip(RoundedCornerShape(10.dp))
                                                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.08f))
                                                    .clickable {
                                                        onPickUri(item.uriString.toUri(), item.id)
                                                    },
                                                contentAlignment = Alignment.Center
                                            ) {
                                                coil.compose.AsyncImage(
                                                    model = item.uriString,
                                                    contentDescription = item.displayName,
                                                    modifier = Modifier.fillMaxSize(),
                                                    contentScale = androidx.compose.ui.layout.ContentScale.Crop
                                                )
                                            }
                                        }
                                        repeat(3 - row.size) {
                                            Spacer(modifier = Modifier.weight(1f))
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(8.dp))
                                }
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(4.dp))
                TextButton(onClick = onBrowseFiles, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.gif_search_browse), modifier = Modifier.fillMaxWidth())
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_close)) }
        }
    )
}
