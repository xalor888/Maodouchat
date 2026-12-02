package com.maodouchat.domain.groups

import com.maodouchat.core.model.ApiException

/**
 * 群治理失败 → 本地化文案种类。只按稳定 `GROUP_*` code 归类，
 * 不把服务端中文 detail 直出给用户。
 */
object GroupAdminErrorMessagePolicy {
    fun dissolveFailure(error: Throwable?): GroupMutationMessage =
        when ((error as? ApiException)?.serverCode) {
            "GROUP_PERMISSION_DENIED", "GROUP_ACTOR_NOT_MEMBER" ->
                GroupMutationMessage.DISSOLVE_NOT_OWNER
            "GROUP_DISSOLVE_CONFIRMATION_REQUIRED" ->
                GroupMutationMessage.DISSOLVE_CONFIRMATION_REQUIRED
            else -> GroupMutationMessage.DISSOLVE_FAILED
        }

    fun memberLimitFailure(error: Throwable?): GroupMutationMessage =
        when ((error as? ApiException)?.serverCode) {
            "GROUP_MEMBER_LIMIT_INVALID" -> GroupMutationMessage.MEMBER_LIMIT_INVALID
            "GROUP_PERMISSION_DENIED", "GROUP_ACTOR_NOT_MEMBER" ->
                GroupMutationMessage.MEMBER_LIMIT_NO_PERMISSION
            else -> GroupMutationMessage.MEMBER_LIMIT_FAILED
        }
}
