package com.maodouchat.domain.messaging

import kotlinx.coroutines.sync.Mutex

data class StickerPackDownloadResult(
    val packId: String,
    val downloaded: Int,
    val failed: Int,
    val message: String?,
)

data class RemoteSticker(val name: String, val url: String, val sha256: String)

data class RemotePack(
    val id: String,
    val stickers: List<RemoteSticker>,
    val title: String? = null,
    val author: String? = null,
    val description: String? = null,
    val tags: List<String> = emptyList(),
    val coverUrl: String? = null,
)

/** 每包下载互斥，getSticker 与 UI 手动下载同一包并发时此前互相覆盖 .part 导致 SHA 失败。 */
class PackLock(val mutex: Mutex = Mutex(), var users: Int = 0)
