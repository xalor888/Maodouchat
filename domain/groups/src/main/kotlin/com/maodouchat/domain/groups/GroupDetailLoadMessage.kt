package com.maodouchat.domain.groups

/**
 * 群详情加载/邀请加载向 UI 写入的文案种类。domain 侧只定种类，真正的本地化字符串由 app 侧
 * groupDetailLoadMessageResId 映射提供——domain 模块不引用 app 的 R。
 */
enum class GroupDetailLoadMessage {
    SESSION_EXPIRED,
    CHAT_GROUP,
    LOAD_FAILED,
    INVITE_REFRESHED,
    INVITE_FAILED,
    ERROR_NOT_MEMBER,
    ERROR_PERMISSION_DENIED,
    ERROR_GROUP_NOT_FOUND,
}

/**
 * 群详情/邀请加载失败时的本地化枚举选择：只按稳定 code 归类，绝不回显服务端
 * `serverMessage`（可能是中文、内部 ID 或技术细节）。
 */
fun groupDetailFailureMessage(
    feedback: GroupMutationFeedback,
    fallback: GroupDetailLoadMessage,
): GroupDetailLoadMessage = when (feedback.serverCode) {
    "GROUP_ACTOR_NOT_MEMBER", "NOT_PARTICIPANT" -> GroupDetailLoadMessage.ERROR_NOT_MEMBER
    "GROUP_PERMISSION_DENIED" -> GroupDetailLoadMessage.ERROR_PERMISSION_DENIED
    "GROUP_NOT_FOUND", "CHAT_NOT_FOUND" -> GroupDetailLoadMessage.ERROR_GROUP_NOT_FOUND
    else -> fallback
}
