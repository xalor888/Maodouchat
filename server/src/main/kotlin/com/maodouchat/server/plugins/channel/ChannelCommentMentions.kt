package com.maodouchat.server.plugins

import com.maodouchat.core.mentions.MentionScanner

/**
 * 频道评论 `@提及` 解析（服务端入口）。
 *
 * **实现已上移到 `core/model` 的 [MentionScanner]**：客户端高亮与服务端通知必须用同一份规则，
 * 否则会出现"服务端认为提到了、客户端没高亮"这类难以排查的偏差。本对象只保留服务端侧的
 * 名字与上限常量，避免调用点大改。
 */
internal object ChannelCommentMentions {

    /** 单条评论最多触发多少个提及通知（与服务端同一上限，防通知风暴）。 */
    const val MAX_MENTIONS: Int = MentionScanner.MAX_MENTIONS

    /** 提取用户名（小写化、去重、保持出现顺序、最多 [MAX_MENTIONS] 个）。 */
    fun parse(text: String): List<String> = MentionScanner.parse(text)
}
