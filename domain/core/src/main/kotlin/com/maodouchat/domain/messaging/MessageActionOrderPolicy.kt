package com.maodouchat.domain.messaging

/**
 * 长按消息操作面板的槽位定义。
 *
 * 顺序对齐 Telegram（`ChatActivity.java`）：
 * 回复 → 查看回复 → 置顶 → 翻译 → 编辑 → 撤回/举报 → 删除，
 * 并将本项目扩展的复制/分享、其余 AI 动作与次级管理项放在编辑与破坏性尾组之间。
 */
enum class MessageActionSlot {
    SELECT,
    REPLY,
    VIEW_REPLIES,
    VIEW_IN_TOPIC,
    CHANNEL_COMMENTS,
    PIN,
    TRANSLATE,
    EDIT,
    COPY_GROUP,
    AI_CONTEXT_GROUP,
    MANAGE_GROUP,
    ASSIGN_TOPIC,
    REVOKE,
    REPORT,
    DELETE,
}

object MessageActionOrderPolicy {
    val DEFAULT_SHEET_ORDER: List<MessageActionSlot> = listOf(
        MessageActionSlot.SELECT,
        MessageActionSlot.REPLY,
        MessageActionSlot.VIEW_REPLIES,
        MessageActionSlot.VIEW_IN_TOPIC,
        MessageActionSlot.CHANNEL_COMMENTS,
        MessageActionSlot.PIN,
        MessageActionSlot.TRANSLATE,
        MessageActionSlot.EDIT,
        MessageActionSlot.COPY_GROUP,
        MessageActionSlot.AI_CONTEXT_GROUP,
        MessageActionSlot.MANAGE_GROUP,
        MessageActionSlot.ASSIGN_TOPIC,
        MessageActionSlot.REVOKE,
        MessageActionSlot.REPORT,
        MessageActionSlot.DELETE,
    )

    fun orderedSheetSlots(
        canReply: Boolean,
        hasReplies: Boolean,
        showChannelComments: Boolean,
        canPin: Boolean,
        showTranslate: Boolean,
        canEdit: Boolean,
        showAiContextGroup: Boolean,
        canRevoke: Boolean,
        canReport: Boolean,
        hasTopic: Boolean = false,
        canAssignTopic: Boolean = false,
    ): List<MessageActionSlot> = DEFAULT_SHEET_ORDER.filter { slot ->
        when (slot) {
            MessageActionSlot.REPLY -> canReply
            MessageActionSlot.VIEW_REPLIES -> hasReplies
            MessageActionSlot.VIEW_IN_TOPIC -> hasTopic
            MessageActionSlot.CHANNEL_COMMENTS -> showChannelComments
            MessageActionSlot.PIN -> canPin
            MessageActionSlot.TRANSLATE -> showTranslate
            MessageActionSlot.EDIT -> canEdit
            MessageActionSlot.AI_CONTEXT_GROUP -> showAiContextGroup
            MessageActionSlot.ASSIGN_TOPIC -> canAssignTopic
            MessageActionSlot.REVOKE -> canRevoke
            MessageActionSlot.REPORT -> canReport
            MessageActionSlot.SELECT,
            MessageActionSlot.COPY_GROUP,
            MessageActionSlot.MANAGE_GROUP,
            MessageActionSlot.DELETE,
            -> true
        }
    }

    fun nonTranslateAiActions(actions: List<MessageAiAction>): List<MessageAiAction> =
        actions.filterNot { it == MessageAiAction.TRANSLATE }
}
