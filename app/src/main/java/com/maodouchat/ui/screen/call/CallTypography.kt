package com.maodouchat.ui.screen.call

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * 通话两屏（通话记录 / 通话页）的字号口径。
 *
 * 与 `chatlist/ChatListTypography.kt` 同一模式：按屏一个文件，每个样式注明
 * `TG:文件:行号`，由 `CallTypographyTest` 断言。
 */

/** 通话记录标题：15sp Bold（TG `ProfileSearchCell.java:553` 的 `15` + `:552` 粗体）。 */
internal val CallHistoryTitleStyle = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Bold, lineHeight = 20.sp)

/** 通话记录副标题：13sp（TG `ProfileSearchCell.java:726` 的 `13`）。 */
internal val CallHistorySubtitleStyle = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Normal, lineHeight = 18.sp)

/** 通话页姓名：28sp Medium（TG `VoIPFragment.java:1023` 的 `28`）。 */
internal val CallPeerNameStyle = TextStyle(fontSize = 28.sp, fontWeight = FontWeight.Medium, lineHeight = 34.sp)

/** 通话页状态行：15sp（TG `VoIPTimerView.java:41` 的 `15`）。 */
internal val CallStatusStyle = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Normal, lineHeight = 20.sp)

/** 通话中时长强调：30sp（表 2 有意保留，不按 TG 计时器 15dp 收）。 */
internal val CallDurationEmphasisSpanStyle = SpanStyle(
    fontSize = 30.sp,
    fontWeight = FontWeight.Medium,
    color = Color.White
)
