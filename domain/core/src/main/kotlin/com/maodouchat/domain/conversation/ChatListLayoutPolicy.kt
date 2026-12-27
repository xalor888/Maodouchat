package com.maodouchat.domain.conversation

/**
 * 会话列表行布局模式，对齐 Telegram `SharedConfig.useThreeLinesLayout`：
 * - [TWO_LINE]：默认两行（标题 1 行 + 预览 1 行，行高 70dp，`DialogCell.java:175`）。
 * - [THREE_LINE]：三行（标题 1 行 + 预览最多 2 行，行高 76dp，`DialogCell.java:176`）。
 */
enum class ChatListLayoutMode(val id: String) {
    TWO_LINE("two_line"),
    THREE_LINE("three_line");

    val isThreeLines: Boolean get() = this == THREE_LINE
    val previewMaxLines: Int get() = ChatListLayoutPolicy.previewMaxLines(this)

    companion object {
        val DEFAULT: ChatListLayoutMode = TWO_LINE

        fun fromId(raw: String?): ChatListLayoutMode =
            entries.firstOrNull { it.id == raw } ?: DEFAULT

        fun fromThreeLinesEnabled(enabled: Boolean): ChatListLayoutMode =
            if (enabled) THREE_LINE else TWO_LINE
    }
}

/**
 * 会话列表两行/三行模式的纯策略常量与推导函数。
 */
object ChatListLayoutPolicy {
    const val TWO_LINE_ROW_HEIGHT_DP: Int = 70
    const val THREE_LINE_ROW_HEIGHT_DP: Int = 76

    fun previewMaxLines(mode: ChatListLayoutMode): Int =
        if (mode == ChatListLayoutMode.THREE_LINE) 2 else 1

    fun rowHeightDp(mode: ChatListLayoutMode): Int =
        if (mode == ChatListLayoutMode.THREE_LINE) THREE_LINE_ROW_HEIGHT_DP else TWO_LINE_ROW_HEIGHT_DP

    fun resolve(raw: String?): ChatListLayoutMode = ChatListLayoutMode.fromId(raw)
}
