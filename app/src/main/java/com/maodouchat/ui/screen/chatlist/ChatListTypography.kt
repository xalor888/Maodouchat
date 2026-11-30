package com.maodouchat.ui.screen.chatlist

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * 会话列表行内文字的字号口径。
 *
 * 取值统一对齐 Telegram **默认两行布局**（`SharedConfig.useThreeLinesLayout` 默认 false，
 * 见 `reference/Telegram/.../messenger/SharedConfig.java:641`；行高走 `heightDefault`，
 * 见 `reference/Telegram/.../ui/Cells/DialogCell.java:172`）。
 */

/** 副标题 16dp（TG `ui/Cells/DialogCell.java:1254`）。 */
internal val ChatListSubtitleStyle = TextStyle(fontSize = 16.sp, lineHeight = 20.sp)

/** 标题 17dp（TG `ui/Cells/DialogCell.java:1252`）；加粗字重见 TG `ui/ActionBar/Theme.java:7812`。 */
internal val ChatListTitleStyle = TextStyle(fontSize = 17.sp, lineHeight = 20.sp)

/** 时间戳 12dp（TG `ui/ActionBar/Theme.java:7897`）。 */
internal val ChatListTimeStyle = TextStyle(fontSize = 12.sp, lineHeight = 14.sp)

/** 未读徽章文字 13dp 加粗（TG `ui/ActionBar/Theme.java:7797` 尺寸 + `ui/ActionBar/Theme.java:7790` 加粗）。 */
internal val ChatListBadgeStyle = TextStyle(fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold)
