package com.maodouchat.ui.screen.chatlist

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.text.AnnotatedString

/**
 * 会话行的标题/预览文本。
 *
 * 改前直接写在 `Text(text = if (searchQuery.isNotBlank()) accentHighlightedText(...)
 * else AnnotatedString(...))`：即使没有搜索，每次重组也会新建一个 AnnotatedString；
 * 有搜索时还要重跑一遍高亮扫描。滚动时每个可见行每帧都在重组。
 *
 * 这里按「文本 + 搜索词」缓存：没有搜索词时就是同一个常量实例，有搜索词时同一
 * 查询也复用上一次的高亮结果。
 */
@Composable
internal fun rememberChatListRowText(text: String, searchQuery: String): AnnotatedString =
    if (searchQuery.isNotBlank()) {
        accentHighlightedText(text, searchQuery)
    } else {
        remember(text) { AnnotatedString(text) }
    }
