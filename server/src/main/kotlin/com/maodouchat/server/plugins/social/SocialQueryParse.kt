package com.maodouchat.server.plugins

import io.ktor.http.Parameters

// 动态时间线的 before 游标：原样透传，缺省/非法为 null 即从最新拉取。
internal fun parseSocialFeedBefore(params: Parameters): Long? =
    params["before"]?.toLongOrNull()

/**
 * 群玩法（签到榜/接龙/PK/投票同步）的 limit。
 *
 * 早期这里**不钳制**，靠四个下游仓储各自 `.limit(limit.coerceIn(1, 100))` 兜住 —— 确实兜住了，
 * 但那意味着"新加一个消费方时忘了钳制"就会直接吃 `?limit=1000000`。四个调用点无一例外都钳到
 * 同一个区间 1..100，所以在这里钳一次**不改变任何现有行为**，只是把"每个下游都要记得"换成"源头就安全"。
 */
internal fun parseGroupPlayLimit(params: Parameters, defaultLimit: Int = 30): Int =
    (params["limit"]?.toIntOrNull() ?: defaultLimit).coerceIn(1, 100)

// 好友请求列表（incoming/outgoing）的 status：两处内联都是缺键回 "PENDING"，空串原样透传。
internal fun parseFriendRequestStatus(params: Parameters): String =
    params["status"] ?: "PENDING"

// 审核事件列表的 needsReview：非法值回 null，按不过滤处理。
internal fun parseNeedsReview(params: Parameters): Boolean? =
    params["needsReview"]?.toBooleanStrictOrNull()

// 动态/评论的 beforeId 游标：仅 before 合法时生效，空白或超 100 字符丢弃（两处内联原样搬出）。
internal fun parseSocialFeedBeforeId(params: Parameters, before: Long?): String? =
    params["beforeId"]?.takeIf { before != null && it.isNotBlank() && it.length <= 100 }
