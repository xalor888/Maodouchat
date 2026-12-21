package com.maodouchat.server.service

/**
 * Telegram 式 last seen 模糊时间档位。
 *
 * 阈值参考 TG：
 * - `< 2 天` -> [RECENTLY]
 * - `2 天 <= age < 7 天` -> [WITHIN_WEEK]
 * - `7 天 <= age < 30 天` -> [WITHIN_MONTH]
 * - `>= 30 天` -> [LONG_AGO]
 * - 不可见 -> [HIDDEN]
 * - 缺失 / 非法时间戳（`<= 0`）-> [UNKNOWN]
 */
enum class LastSeenBucket {
    RECENTLY,
    WITHIN_WEEK,
    WITHIN_MONTH,
    LONG_AGO,
    HIDDEN,
    UNKNOWN;

    companion object {
        const val DAY_MS: Long = 24L * 60L * 60L * 1000L
        const val RECENTLY_THRESHOLD_MS: Long = 2L * DAY_MS
        const val WITHIN_WEEK_THRESHOLD_MS: Long = 7L * DAY_MS
        const val WITHIN_MONTH_THRESHOLD_MS: Long = 30L * DAY_MS
    }
}

/**
 * 互惠可见性判定结果。
 * - [exactVisible]：是否返回精确 `lastSeen` 时间戳（false 时返回 0）。
 * - [bucketVisible]：是否返回模糊 `lastSeenBucket` 档位（false 时返回 null）。
 */
data class LastSeenVisibility(
    val exactVisible: Boolean,
    val bucketVisible: Boolean,
)

/**
 * 将 [lastSeenMs] 相对 [nowMs] 映射为模糊时间档位。
 * - [visible] 为 false 时返回 [LastSeenBucket.HIDDEN]
 * - [lastSeenMs] `<= 0` 时返回 [LastSeenBucket.UNKNOWN]
 * - 时钟回拨（`lastSeenMs > nowMs`）按 0 毫秒差值归为 [LastSeenBucket.RECENTLY]
 */
fun classifyLastSeenBucket(
    lastSeenMs: Long,
    nowMs: Long = System.currentTimeMillis(),
    visible: Boolean = true,
): LastSeenBucket {
    if (!visible) return LastSeenBucket.HIDDEN
    if (lastSeenMs <= 0L) return LastSeenBucket.UNKNOWN
    val ageMs = (nowMs - lastSeenMs).coerceAtLeast(0L)
    return when {
        ageMs < LastSeenBucket.RECENTLY_THRESHOLD_MS -> LastSeenBucket.RECENTLY
        ageMs < LastSeenBucket.WITHIN_WEEK_THRESHOLD_MS -> LastSeenBucket.WITHIN_WEEK
        ageMs < LastSeenBucket.WITHIN_MONTH_THRESHOLD_MS -> LastSeenBucket.WITHIN_MONTH
        else -> LastSeenBucket.LONG_AGO
    }
}

/**
 * 判断 viewer 自己是否隐藏了在线状态 / last seen（与 `PrivacyService` / `UserRepository.onlineVisibleToViewer` 同口径）。
 */
fun isViewerHidingOnlineStatus(showOnline: Boolean, onlineVisibility: String?): Boolean {
    if (!showOnline) return true
    val raw = onlineVisibility?.trim()?.lowercase().orEmpty()
    return raw == "nobody"
}

/**
 * 解析 viewer 查看 target 的 last seen 互惠可见性：
 * - 无 1:1 会话：精确时间与模糊档位均不可见；
 * - 有 1:1 会话但 viewer 自己隐藏在线状态（`showOnline=false` 或 `onlineVisibility="nobody"`）：
 *   不能看到对方精确时间，降级为仅可见模糊档位；
 * - 有 1:1 会话且 viewer 未隐藏在线状态：精确时间与模糊档位均可见。
 */
fun resolveLastSeenVisibility(
    hasDirectChat: Boolean,
    viewerShowOnline: Boolean,
    viewerOnlineVisibility: String?,
): LastSeenVisibility {
    if (!hasDirectChat) {
        return LastSeenVisibility(exactVisible = false, bucketVisible = false)
    }
    val exactVisible = !isViewerHidingOnlineStatus(viewerShowOnline, viewerOnlineVisibility)
    return LastSeenVisibility(exactVisible = exactVisible, bucketVisible = true)
}
