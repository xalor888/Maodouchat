package com.maodouchat.ui.screen.chatdetail

import com.maodouchat.domain.messaging.MediaCenterItem
import com.maodouchat.domain.messaging.MediaCenterUiState

/**
 * Room emission 只能更新媒体投影字段。
 *
 * 不能用 `MediaCenterUiState(...)` 重新构造：数据类的 `isSecretChat` 默认 false，
 * 会把打开页面时 `SecretChatCapabilities` 查到的密聊标记覆盖掉，连带让
 * `MediaExportUseCase`、盲水印和 Coil 禁盘缓存全部失效（P0-02）。
 */
internal fun MediaCenterUiState.withObservedMedia(
    items: List<MediaCenterItem>,
    displayName: String,
): MediaCenterUiState = copy(
    items = items,
    isLoading = false,
    isChatLocked = false,
    chatName = displayName,
)

/** PIN 锁命中时的空投影同样必须保留 `isSecretChat`。 */
internal fun MediaCenterUiState.withLockedMedia(displayName: String): MediaCenterUiState = copy(
    items = emptyList(),
    isLoading = false,
    isChatLocked = true,
    chatName = displayName,
)
