package com.maodouchat.ui.screen.chatdetail

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.domain.messaging.RemotePack
import com.maodouchat.domain.messaging.StickerCatalog
import com.maodouchat.domain.messaging.StickerPolicy
import com.maodouchat.slim.OnDemandStickerStore
import com.maodouchat.ui.component.mochi.MaodouDialog
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.ui.theme.Primary
import com.maodouchat.ui.theme.TextSecondary
import kotlinx.coroutines.launch

// 贴纸包管理对话框：内置包开关 + 远程贴纸商店（搜索、筛选、元数据、已下载管理与缓存统计）。
@Composable
internal fun StickerPackManagerDialog(
    stickerState: ExpressionStickerState,
) {
    val context = LocalContext.current
    var stickerTab by stickerState.stickerTab
    var enabledPackIds by stickerState.enabledPackIds
    var showPackManager by stickerState.showPackManager
    var activeTab by remember { mutableStateOf(StickerManagerTab.BUILT_IN) }
    var hasAutoLoadedStore by remember { mutableStateOf(false) }
    var loadedPacks by remember { mutableStateOf<List<RemotePack>>(OnDemandStickerStore.cachedManifestPacks()) }
    var storeState by remember { mutableStateOf(StickerStoreUiState()) }
    val remoteScope = rememberCoroutineScope()
    // LocalContext.current 的资源读取不感知配置变化（LocalContextGetResourceValueCall）；
    // 组合期取好字符串，协程回调里直接复用的就是当前配置的值。
    val downloadFailedMessage = stringResource(R.string.sticker_store_download_failed)
    val removedMessage = stringResource(R.string.sticker_store_removed)
    val removeFailedMessage = stringResource(R.string.sticker_store_remove_failed)
    val cacheClearedMessage = stringResource(R.string.sticker_store_cache_cleared)

    suspend fun syncLocalSnapshot(packs: List<RemotePack>) {
        val items = OnDemandStickerStore.loadStoreItems(context, packs)
        val summary = OnDemandStickerStore.totalCacheStats(context)
        storeState = storeState.copy(items = items, summary = summary)
    }

    fun refreshRemotePacks(forceRefresh: Boolean) {
        remoteScope.launch {
            storeState = storeState.copy(isLoading = true, loadFailed = false, statusMessage = null)
            OnDemandStickerStore.refreshManifestPacks(context, forceRefresh = forceRefresh)
                .onSuccess { packs ->
                    loadedPacks = packs
                    val items = OnDemandStickerStore.loadStoreItems(context, packs)
                    val summary = OnDemandStickerStore.totalCacheStats(context)
                    storeState = storeState.copy(
                        items = items,
                        summary = summary,
                        isLoading = false,
                        loadFailed = false,
                    )
                }
                .onFailure {
                    val summary = OnDemandStickerStore.totalCacheStats(context)
                    storeState = storeState.copy(
                        summary = summary,
                        isLoading = false,
                        loadFailed = true,
                        statusMessage = downloadFailedMessage,
                    )
                }
        }
    }

    LaunchedEffect(activeTab) {
        if (activeTab == StickerManagerTab.STORE && !hasAutoLoadedStore) {
            hasAutoLoadedStore = true
            refreshRemotePacks(forceRefresh = false)
        }
    }

    fun downloadRemotePack(packId: String) {
        if (storeState.downloadingPackId != null || storeState.removingPackId != null) return
        remoteScope.launch {
            storeState = storeState.copy(downloadingPackId = packId, statusMessage = null)
            val result = OnDemandStickerStore.ensurePack(context, packId)
            syncLocalSnapshot(loadedPacks)
            storeState = storeState.copy(
                statusMessage = result.message,
                downloadingPackId = null,
            )
        }
    }

    fun removeRemotePack(packId: String) {
        if (storeState.downloadingPackId != null || storeState.removingPackId != null) return
        remoteScope.launch {
            storeState = storeState.copy(removingPackId = packId, statusMessage = null)
            val removed = OnDemandStickerStore.removePack(context, packId)
            syncLocalSnapshot(loadedPacks)
            storeState = storeState.copy(
                statusMessage = if (removed) removedMessage else removeFailedMessage,
                removingPackId = null,
            )
        }
    }

    fun clearRemoteCache() {
        if (storeState.downloadingPackId != null || storeState.removingPackId != null) return
        remoteScope.launch {
            val cleared = OnDemandStickerStore.clearAllCachedPacks(context)
            syncLocalSnapshot(loadedPacks)
            storeState = storeState.copy(
                statusMessage = if (cleared) cacheClearedMessage else removeFailedMessage
            )
        }
    }

    MaodouDialog(
        onDismissRequest = { showPackManager = false },
        title = stringResource(R.string.sticker_pack_manage),
        content = {
            Column(
                verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs),
                modifier = Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.tight),
                ) {
                    StickerPackChip(
                        label = stringResource(R.string.sticker_store_tab_builtin),
                        selected = activeTab == StickerManagerTab.BUILT_IN,
                        onClick = { activeTab = StickerManagerTab.BUILT_IN },
                    )
                    StickerPackChip(
                        label = stringResource(R.string.sticker_store_tab_store),
                        selected = activeTab == StickerManagerTab.STORE,
                        onClick = { activeTab = StickerManagerTab.STORE },
                    )
                }
                HorizontalDivider(
                    thickness = MaodouDesign.Stroke.hairline,
                    color = LocalChatPalette.current.textHint.copy(alpha = 0.25f),
                    modifier = Modifier.padding(vertical = MaodouDesign.Spacing.xs),
                )
                if (activeTab == StickerManagerTab.BUILT_IN) {
                    StickerCatalog.BUILT_IN_PACKS.forEach { pack ->
                        val enabled = pack.id in enabledPackIds
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    val next = StickerPolicy.togglePackEnabled(
                                        enabledIds = enabledPackIds,
                                        packId = pack.id,
                                        enable = !enabled
                                    )
                                    enabledPackIds = next
                                    com.maodouchat.util.StickerPreferences.setEnabledPackIds(context, next)
                                    if (!enabled && stickerTab == pack.id) {
                                        stickerTab = StickerCatalog.PACK_RECENT
                                    }
                                }
                                .padding(vertical = MaodouDesign.Spacing.sm)
                        ) {
                            Text(
                                text = stickerPackLabel(pack.nameKey),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = stringResource(if (enabled) R.string.sticker_pack_enabled else R.string.sticker_pack_disabled),
                                style = MaterialTheme.typography.labelMedium,
                                color = if (enabled) Primary else TextSecondary
                            )
                        }
                    }
                } else {
                    StickerPackStoreContent(
                        state = storeState,
                        onQueryChange = { next -> storeState = storeState.copy(query = next) },
                        onFilterChange = { next -> storeState = storeState.copy(filter = next) },
                        onTagToggle = { tag ->
                            storeState = storeState.copy(
                                selectedTag = if (storeState.selectedTag.equals(tag, ignoreCase = true)) null else tag
                            )
                        },
                        onRefresh = { refreshRemotePacks(forceRefresh = true) },
                        onClearCache = { clearRemoteCache() },
                        onDownloadPack = { packId -> downloadRemotePack(packId) },
                        onRemovePack = { packId -> removeRemotePack(packId) },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { showPackManager = false }) {
                Text(stringResource(R.string.common_done))
            }
        }
    )
}
