package com.maodouchat.domain.groups

/**
 * 频道新帖 → 绑定讨论群的**镜像消息**决策（B8）。
 *
 * ## 背景与边界
 *
 * 频道与讨论群是「同一份内容、两种消费方式」：频道是广播面，讨论群是讨论面。Telegram 里
 * 频道每条帖子都会在讨论群留下一条可回复的转发；本仓目前只做了**评论区**（评论挂在帖子下），
 * 讨论群里看不到「有新帖」。本策略负责判断**是否该镜像**以及**镜像文案**。
 *
 * **为什么不放在服务端**：群消息走端到端加密，服务端没有群密钥，无法伪造一条"能在群里正常解密"
 * 的消息（与评论刻意不镜像的理由相同）。因此镜像必须由**发帖者客户端**发起，用正常的群发送通道。
 *
 * ## 决策规则（任一不满足即跳过）
 *
 * 1. 功能开关必须打开（默认关闭：镜像会在群里产生额外消息，不能让用户被"惊喜"）；
 * 2. 频道必须已绑定讨论群（`groupId` 非空）；
 * 3. 发帖者必须是该频道管理员——避免普通成员/历史数据触发；
 * 4. 帖子必须有可展示的正文预览（纯图片帖没有文本可引用，此时宁可不发，避免空壳消息）。
 *
 * ## 文案
 *
 * 使用调用方注入的 [translate] 生成，保证中英一致；预览会被折叠空白并截断到
 * [MAX_PREVIEW_CHARS]，末尾以省略号示意被截断（不静默丢弃信息）。
 */
object ChannelPostDiscussionMirrorPolicy {

    /** 镜像正文里引用原帖的最大字符数。 */
    const val MAX_PREVIEW_CHARS: Int = 120

    /** 跳过原因（供日志与测试断言，不要用于 UI 文案）。 */
    enum class SkipReason {
        /** 功能开关关闭。 */
        DISABLED,

        /** 频道未绑定讨论群。 */
        NO_DISCUSSION_GROUP,

        /** 发帖者不是频道管理员。 */
        NOT_CHANNEL_ADMIN,

        /** 没有可展示的正文预览。 */
        EMPTY_PREVIEW,
    }

    /** 决策结果。 */
    sealed interface Decision {
        /** 不镜像，[reason] 说明原因。 */
        data class Skip(val reason: SkipReason) : Decision

        /** 向 [groupId] 发送 [text]。 */
        data class Mirror(val groupId: String, val text: String) : Decision
    }

    /**
     * 决定是否镜像，并给出镜像文案。
     *
     * @param translate 由调用方注入的文案函数：`translate(key)`；键见 [TEXT_KEY_PREFIX]。
     */
    fun decide(
        mirrorEnabled: Boolean,
        discussionGroupId: String?,
        postPreview: String?,
        senderIsChannelAdmin: Boolean,
        translate: (String) -> String,
    ): Decision {
        if (!mirrorEnabled) return Decision.Skip(SkipReason.DISABLED)
        val groupId = discussionGroupId?.trim().orEmpty()
        if (groupId.isEmpty()) return Decision.Skip(SkipReason.NO_DISCUSSION_GROUP)
        if (!senderIsChannelAdmin) return Decision.Skip(SkipReason.NOT_CHANNEL_ADMIN)
        val preview = collapseAndTruncate(postPreview)
        if (preview.isEmpty()) return Decision.Skip(SkipReason.EMPTY_PREVIEW)
        val text = translate(TEXT_KEY_PREFIX).replace(PREVIEW_PLACEHOLDER, preview)
        return Decision.Mirror(groupId = groupId, text = text)
    }

    /** 镜像文案的翻译键前缀；完整键形如 `channel_post_mirror_text`。 */
    const val TEXT_KEY_PREFIX: String = "channel_post_mirror_text"

    /** 文案模板里的预览占位符。 */
    const val PREVIEW_PLACEHOLDER: String = "{preview}"

    /**
     * 折叠连续空白（含换行）为单个空格并截断到 [MAX_PREVIEW_CHARS]；被截断时追加 `…`。
     * 空串与全空白返回空串。
     */
    fun collapseAndTruncate(preview: String?): String {
        val collapsed = preview
            ?.replace(WHITESPACE_REGEX, " ")
            ?.trim()
            .orEmpty()
        if (collapsed.isEmpty()) return ""
        if (collapsed.length <= MAX_PREVIEW_CHARS) return collapsed
        // 保守起见按码点截断，避免把代理对切成半个字符
        val end = collapsed.offsetByCodePoints(0, MAX_PREVIEW_CHARS)
        return collapsed.substring(0, end) + "…"
    }

    private val WHITESPACE_REGEX = Regex("\\s+")
}
