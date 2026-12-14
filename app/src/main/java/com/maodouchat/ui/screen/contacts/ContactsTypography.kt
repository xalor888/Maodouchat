package com.maodouchat.ui.screen.contacts

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * 联系人两屏（联系人列表 / 字母分组条）的字号口径。
 *
 * 与 `chatlist/ChatListTypography.kt` 同一模式：按屏一个文件，每个样式注明
 * `TG:文件:行号`，由 `ContactsTypographyTest` 断言。
 */

/** 联系人姓名：16sp SemiBold（Murexide 通讯录 `ContactItemRow` 的 titleMedium 口径）。 */
internal val ContactsNameStyle = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold, lineHeight = 22.sp)

/** 联系人副标题：13sp（TG `UserCell.java:487` 的 `13`）。 */
internal val ContactsSubtitleStyle = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Normal, lineHeight = 18.sp)

/** 字母分组条：22sp Bold（TG `LetterSectionCell.java:36` 的 `22` + `:37` 的 `bold`）。 */
internal val ContactsLetterStyle = TextStyle(
    fontSize = 22.sp,
    fontWeight = FontWeight.Bold,
    lineHeight = 28.sp,
    letterSpacing = 0.5.sp
)
