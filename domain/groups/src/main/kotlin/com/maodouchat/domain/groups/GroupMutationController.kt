package com.maodouchat.domain.groups

import com.maodouchat.core.model.GroupLifecycleService
import com.maodouchat.core.model.GroupMutationCommit
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 群变更向 UI 写入的文案种类。domain 侧只定种类，真正的本地化字符串由 app 侧
 * groupMutationMessageResId 映射提供——domain 模块不引用 app 的 R。
 */
enum class GroupMutationMessage {
    GROUP_NAME_UPDATED,
    ANNOUNCEMENT_CLEARED,
    ANNOUNCEMENT_UPDATED,
    NICKNAME_UPDATED,
    MEMBER_ADDED,
    MEMBER_REMOVED,
    ROLE_UPDATED,
    TRANSFER_SUCCESS,
    TITLE_UPDATED,
    MUTE_SET,
    MUTE_CLEARED,
    MUTE_ALL_SET,
    MUTE_ALL_CLEARED,
    SESSION_EXPIRED,
    OPERATION_FAILED,
    IMAGE_PROCESS_FAILED,
    AVATAR_UPDATED,
    AVATAR_FAILED,
    ERROR_PERMISSION_DENIED,
    ERROR_ACTOR_NOT_MEMBER,
    ERROR_TARGET_NOT_MEMBER,
    ERROR_OWNER_PROTECTED,
    ERROR_ADMIN_PEER_PROTECTED,
    ERROR_MEMBER_BLOCKED,
    ERROR_USER_NOT_FOUND,
    ERROR_MEMBER_LIMIT,
    ERROR_OWNER_TRANSFER_REQUIRED,
    ERROR_SELF_ACTION,
    ERROR_GROUP_NOT_FOUND,
    ERROR_ROLE_INVALID,
    ERROR_NAME_INVALID,
    ERROR_ANNOUNCEMENT_TOO_LONG,
    ERROR_MUTE_TOO_LONG,
    ERROR_AVATAR_INVALID,
    ERROR_AVATAR_RATE_LIMITED,
    ERROR_MEMBERS_INVALID,
    ERROR_MEMBERS_TOO_MANY,
    ERROR_NICKNAME_TOO_LONG,
    ERROR_TITLE_TOO_LONG,
    ERROR_CONFLICT,
    DISSOLVE_SUCCESS,
    DISSOLVE_FAILED,
    DISSOLVE_NOT_OWNER,
    DISSOLVE_CONFIRMATION_REQUIRED,
    MEMBER_LIMIT_UPDATED,
    MEMBER_LIMIT_INVALID,
    MEMBER_LIMIT_NO_PERMISSION,
    MEMBER_LIMIT_FAILED,
}

class GroupMutationController(
    private val scope: CoroutineScope,
    private val currentState: () -> GroupDetailUiState,
    private val updateState: ((GroupDetailUiState) -> GroupDetailUiState) -> Unit,
    private val text: (GroupMutationMessage, Array<out Any>) -> String,
    private val chatId: () -> String,
    private val token: () -> String,
    private val ownerUserId: () -> String,
    private val sessionActive: (String) -> Boolean,
    private val encodeAvatar: suspend (String) -> String?,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val groupLifecycleService: GroupLifecycleService,
    private val onCommitted: (String?) -> Unit,
    // pendingRetry 由 VM 持有，经 set lambda 共享。
    private val pendingRetrySet: ((() -> Unit)?) -> Unit,
) {
    fun renameGroup(name: String) {
        val trimmed = name.trim()
        updateGroup(
            action = GroupMutationAction.RENAME,
            successMessage = string(GroupMutationMessage.GROUP_NAME_UPDATED),
            retry = { renameGroup(trimmed) }
        ) { groupLifecycleService.updateGroupInfo(chatId(), name = trimmed, announcement = null, avatar = null) }
    }

    fun updateAnnouncement(announcement: String) {
        val trimmed = announcement.trim()
        updateGroup(
            action = GroupMutationAction.ANNOUNCEMENT,
            successMessage = if (trimmed.isBlank()) {
                string(GroupMutationMessage.ANNOUNCEMENT_CLEARED)
            } else {
                string(GroupMutationMessage.ANNOUNCEMENT_UPDATED)
            },
            retry = { updateAnnouncement(trimmed) }
        ) { groupLifecycleService.updateGroupInfo(chatId(), name = null, announcement = trimmed, avatar = null) }
    }

    fun setMyNickname(nickname: String) {
        val trimmed = nickname.trim()
        updateGroup(
            action = GroupMutationAction.NICKNAME,
            successMessage = string(GroupMutationMessage.NICKNAME_UPDATED),
            retry = { setMyNickname(trimmed) }
        ) { groupLifecycleService.updateMyNickname(chatId(), trimmed) }
    }

    /** owner 解散群聊：成功后置 `dissolved`，由 UI 直接返回会话列表（不重新加载已删除的群）。 */
    fun dissolveGroup() {
        if (!currentState().isOwner) return
        updateGroup(
            action = GroupMutationAction.DISSOLVE,
            successMessage = string(GroupMutationMessage.DISSOLVE_SUCCESS),
            retry = { dissolveGroup() },
            reloadOnSuccess = false,
            dissolvedOnSuccess = true,
            failureMessage = { error -> string(GroupAdminErrorMessagePolicy.dissolveFailure(error)) },
        ) { groupLifecycleService.dissolveGroup(chatId()) }
    }

    fun updateMemberLimit(memberLimit: Int) {
        val globalLimit = currentState().memberLimitDefault ?: GroupMemberLimitPolicy.HARD_MAX
        if (!GroupMemberLimitPolicy.isWithinRange(memberLimit, globalLimit)) {
            val text = string(
                GroupMutationMessage.MEMBER_LIMIT_INVALID,
                GroupMemberLimitPolicy.MIN,
                GroupMemberLimitPolicy.upperBound(globalLimit),
            )
            updateState {
                it.copy(
                    isUpdating = false,
                    message = text,
                    feedback = GroupMutationFeedback(
                        kind = GroupMutationFeedbackKind.ERROR_FATAL,
                        action = GroupMutationAction.MEMBER_LIMIT,
                        detail = text,
                    )
                )
            }
            return
        }
        updateGroup(
            action = GroupMutationAction.MEMBER_LIMIT,
            successMessage = string(GroupMutationMessage.MEMBER_LIMIT_UPDATED),
            retry = { updateMemberLimit(memberLimit) },
            failureMessage = { error ->
                string(
                    GroupAdminErrorMessagePolicy.memberLimitFailure(error),
                    GroupMemberLimitPolicy.MIN,
                    GroupMemberLimitPolicy.upperBound(globalLimit),
                )
            },
        ) { groupLifecycleService.updateMemberLimit(chatId(), memberLimit) }
    }

    fun addMember(userId: String) {
        updateGroup(
            action = GroupMutationAction.ADD_MEMBER,
            successMessage = string(GroupMutationMessage.MEMBER_ADDED),
            retry = { addMember(userId) }
        ) { groupLifecycleService.addMembers(chatId(), listOf(userId)) }
    }

    fun removeMember(userId: String) {
        if (userId == ownerUserId()) return
        updateGroup(
            action = GroupMutationAction.REMOVE_MEMBER,
            successMessage = string(GroupMutationMessage.MEMBER_REMOVED),
            retry = { removeMember(userId) }
        ) { groupLifecycleService.removeMember(chatId(), userId) }
    }

    fun updateRole(userId: String, role: String) {
        updateGroup(
            action = GroupMutationAction.ROLE,
            successMessage = string(GroupMutationMessage.ROLE_UPDATED),
            retry = { updateRole(userId, role) }
        ) { groupLifecycleService.setRole(chatId(), userId, role) }
    }

    fun transferOwnership(userId: String) {
        if (!currentState().isOwner || userId == ownerUserId()) return
        updateGroup(
            action = GroupMutationAction.TRANSFER_OWNER,
            successMessage = string(GroupMutationMessage.TRANSFER_SUCCESS),
            retry = { transferOwnership(userId) }
        ) { groupLifecycleService.transferOwnership(chatId(), userId) }
    }

    fun updateTitle(userId: String, title: String) {
        val trimmed = title.trim()
        updateGroup(
            action = GroupMutationAction.TITLE,
            successMessage = string(GroupMutationMessage.TITLE_UPDATED),
            retry = { updateTitle(userId, trimmed) }
        ) { groupLifecycleService.setTitle(chatId(), userId, trimmed) }
    }

    fun updateMemberMute(userId: String, mutedUntil: Long) {
        updateGroup(
            action = GroupMutationAction.MUTE,
            successMessage = if (mutedUntil > System.currentTimeMillis()) {
                string(GroupMutationMessage.MUTE_SET)
            } else {
                string(GroupMutationMessage.MUTE_CLEARED)
            },
            retry = { updateMemberMute(userId, mutedUntil) }
        ) { groupLifecycleService.setMemberMute(chatId(), userId, mutedUntil) }
    }

    /** 0.99：全员静音（除群主/管理员）。 */
    fun muteAllMembers(mutedUntil: Long) {
        updateGroup(
            action = GroupMutationAction.MUTE,
            successMessage = if (mutedUntil > System.currentTimeMillis()) {
                string(GroupMutationMessage.MUTE_ALL_SET)
            } else {
                string(GroupMutationMessage.MUTE_ALL_CLEARED)
            },
            retry = { muteAllMembers(mutedUntil) }
        ) { groupLifecycleService.setMuteAll(chatId(), muted = mutedUntil > System.currentTimeMillis()) }
    }

    private fun updateGroup(
        action: GroupMutationAction,
        successMessage: String,
        retry: (() -> Unit)? = null,
        reloadOnSuccess: Boolean = true,
        dissolvedOnSuccess: Boolean = false,
        failureMessage: ((Throwable) -> String)? = null,
        mutation: suspend () -> GroupMutationCommit
    ) {
        if (currentState().isUpdating) return
        if (chatId().isBlank() || token().isBlank()) {
            updateState {
                it.copy(
                    isUpdating = false,
                    message = string(GroupMutationMessage.SESSION_EXPIRED),
                    feedback = GroupMutationFeedbackPolicy.fromThrowable(
                        action,
                        IllegalStateException(string(GroupMutationMessage.SESSION_EXPIRED))
                    )
                )
            }
            return
        }
        val mutationOwnerUserId = ownerUserId()
        scope.launch {
            updateState { it.copy(isUpdating = true, message = null, feedback = null) }
            try {
                if (!sessionActive(mutationOwnerUserId)) {
                    updateState {
                        it.copy(
                            isUpdating = false,
                            message = string(GroupMutationMessage.SESSION_EXPIRED),
                            feedback = GroupMutationFeedbackPolicy.fromThrowable(
                                action,
                                IllegalStateException(string(GroupMutationMessage.SESSION_EXPIRED))
                            )
                        )
                    }
                    return@launch
                }
                val result = withContext(ioDispatcher) {
                    try {
                        Result.success(mutation())
                    } catch (error: kotlinx.coroutines.CancellationException) {
                        throw error
                    } catch (error: Throwable) {
                        Result.failure(error)
                    }
                }
                result.fold(
                    onSuccess = { commit ->
                        if (!sessionActive(mutationOwnerUserId)) {
                            updateState { it.copy(isUpdating = false) }
                            return@fold
                        }
                        pendingRetrySet(null)
                        updateState { state ->
                            val refreshed = commit.refreshedChat
                            state.copy(
                                groupName = refreshed?.groupName ?: state.groupName,
                                groupAnnouncement = refreshed?.groupAnnouncement ?: state.groupAnnouncement,
                                groupAvatar = refreshed?.groupAvatar ?: state.groupAvatar,
                                memberRevision = refreshed?.memberRevision
                                    ?.takeIf { it > 0L }
                                    ?: state.memberRevision,
                                memberLimit = refreshed?.memberLimit ?: state.memberLimit,
                                memberLimitDefault = refreshed?.memberLimitDefault ?: state.memberLimitDefault,
                                isUpdating = false,
                                message = successMessage,
                                feedback = GroupMutationFeedbackPolicy.success(action, successMessage),
                                dissolved = state.dissolved || dissolvedOnSuccess,
                            )
                        }
                        if (reloadOnSuccess) onCommitted(successMessage)
                    },
                    onFailure = { error ->
                        val fb = GroupMutationFeedbackPolicy.fromThrowable(action, error)
                        val localized = failureMessage?.invoke(error)
                        val shown = if (localized != null) fb.copy(detail = localized) else fb
                        // Keep error dialog visible; permission/conflict offer explicit reload, not silent wipe.
                        pendingRetrySet(if (shown.canRetry) retry else null)
                        updateState {
                            it.copy(
                                isUpdating = false,
                                message = localized ?: errorMessage(fb, GroupMutationMessage.OPERATION_FAILED),
                                feedback = shown
                            )
                        }
                    }
                )
            } catch (error: kotlinx.coroutines.CancellationException) {
                updateState { it.copy(isUpdating = false) }
                throw error
            }
        }
    }

    fun uploadGroupAvatar(uri: String) {
        if (!currentState().canManageGroup) return
        if (token().isBlank() || chatId().isBlank()) {
            updateState {
                it.copy(
                    isUploadingAvatar = false,
                    message = string(GroupMutationMessage.SESSION_EXPIRED),
                    feedback = GroupMutationFeedbackPolicy.fromThrowable(
                        GroupMutationAction.AVATAR,
                        IllegalStateException(string(GroupMutationMessage.SESSION_EXPIRED))
                    )
                )
            }
            return
        }
        val avatarOwnerUserId = ownerUserId()
        scope.launch {
            updateState { it.copy(isUploadingAvatar = true, message = null, feedback = null) }
            try {
                if (!sessionActive(avatarOwnerUserId)) {
                    updateState {
                        it.copy(
                            isUploadingAvatar = false,
                            message = string(GroupMutationMessage.SESSION_EXPIRED),
                            feedback = GroupMutationFeedbackPolicy.fromThrowable(
                                GroupMutationAction.AVATAR,
                                IllegalStateException(string(GroupMutationMessage.SESSION_EXPIRED))
                            )
                        )
                    }
                    return@launch
                }
                val base64 = withContext(ioDispatcher) {
                    encodeAvatar(uri)
                }
                if (base64 == null) {
                    pendingRetrySet { uploadGroupAvatar(uri) }
                    val fb = GroupMutationFeedback(
                        kind = GroupMutationFeedbackKind.ERROR_RETRYABLE,
                        action = GroupMutationAction.AVATAR,
                        detail = string(GroupMutationMessage.IMAGE_PROCESS_FAILED),
                        canRetry = true,
                        shouldReload = false
                    )
                    updateState {
                        it.copy(isUploadingAvatar = false, message = fb.detail, feedback = fb)
                    }
                    return@launch
                }
                if (!sessionActive(avatarOwnerUserId)) {
                    updateState {
                        it.copy(
                            isUploadingAvatar = false,
                            message = string(GroupMutationMessage.SESSION_EXPIRED),
                            feedback = GroupMutationFeedbackPolicy.fromThrowable(
                                GroupMutationAction.AVATAR,
                                IllegalStateException(string(GroupMutationMessage.SESSION_EXPIRED))
                            )
                        )
                    }
                    return@launch
                }
                groupLifecycleService.uploadAvatar(chatId(), base64).fold(
                    onSuccess = { url ->
                        if (!sessionActive(avatarOwnerUserId)) {
                            return@fold
                        }
                        pendingRetrySet(null)
                        updateState { it.copy(groupAvatar = url, isUploadingAvatar = false) }
                        onCommitted(string(GroupMutationMessage.AVATAR_UPDATED))
                    },
                    onFailure = { error ->
                        val fb = GroupMutationFeedbackPolicy.fromThrowable(GroupMutationAction.AVATAR, error)
                        pendingRetrySet { uploadGroupAvatar(uri) }
                        updateState {
                            it.copy(
                                isUploadingAvatar = false,
                                message = errorMessage(fb, GroupMutationMessage.AVATAR_FAILED),
                                feedback = fb
                            )
                        }
                    }
                )
            } catch (error: kotlinx.coroutines.CancellationException) {
                updateState { it.copy(isUploadingAvatar = false) }
                throw error
            }
        }
    }

    /**
     * Server details are Chinese and occasionally carry internal identifiers. Prefer a stable
     * server code or the feedback class, and only fall back to the raw detail for transport
     * failures (where it is the local exception text used by retry diagnostics).
     */
    private fun errorMessage(fb: GroupMutationFeedback, fallback: GroupMutationMessage): String =
        when (fb.serverCode) {
            "GROUP_PERMISSION_DENIED" -> string(GroupMutationMessage.ERROR_PERMISSION_DENIED)
            "GROUP_ACTOR_NOT_MEMBER" -> string(GroupMutationMessage.ERROR_ACTOR_NOT_MEMBER)
            "GROUP_TARGET_NOT_MEMBER", "GROUP_TARGET_DEACTIVATED" -> string(GroupMutationMessage.ERROR_TARGET_NOT_MEMBER)
            "GROUP_OWNER_PROTECTED" -> string(GroupMutationMessage.ERROR_OWNER_PROTECTED)
            "GROUP_ADMIN_PEER_PROTECTED" -> string(GroupMutationMessage.ERROR_ADMIN_PEER_PROTECTED)
            "GROUP_MEMBER_BLOCKED" -> string(GroupMutationMessage.ERROR_MEMBER_BLOCKED)
            "GROUP_USER_NOT_FOUND" -> string(GroupMutationMessage.ERROR_USER_NOT_FOUND)
            "GROUP_MEMBER_LIMIT_EXCEEDED" -> string(GroupMutationMessage.ERROR_MEMBER_LIMIT)
            "GROUP_OWNER_TRANSFER_REQUIRED" -> string(GroupMutationMessage.ERROR_OWNER_TRANSFER_REQUIRED)
            "GROUP_SELF_ACTION_NOT_ALLOWED" -> string(GroupMutationMessage.ERROR_SELF_ACTION)
            "GROUP_NOT_FOUND" -> string(GroupMutationMessage.ERROR_GROUP_NOT_FOUND)
            "GROUP_ROLE_INVALID" -> string(GroupMutationMessage.ERROR_ROLE_INVALID)
            "GROUP_NAME_INVALID" -> string(GroupMutationMessage.ERROR_NAME_INVALID)
            "GROUP_ANNOUNCEMENT_TOO_LONG" -> string(GroupMutationMessage.ERROR_ANNOUNCEMENT_TOO_LONG)
            "GROUP_MUTE_TOO_LONG" -> string(GroupMutationMessage.ERROR_MUTE_TOO_LONG)
            "GROUP_AVATAR_INVALID" -> string(GroupMutationMessage.ERROR_AVATAR_INVALID)
            "GROUP_AVATAR_RATE_LIMITED" -> string(GroupMutationMessage.ERROR_AVATAR_RATE_LIMITED)
            "GROUP_MEMBERS_INVALID" -> string(GroupMutationMessage.ERROR_MEMBERS_INVALID)
            "GROUP_MEMBERS_TOO_MANY" -> string(GroupMutationMessage.ERROR_MEMBERS_TOO_MANY)
            "GROUP_NICKNAME_TOO_LONG" -> string(GroupMutationMessage.ERROR_NICKNAME_TOO_LONG)
            "GROUP_TITLE_TOO_LONG" -> string(GroupMutationMessage.ERROR_TITLE_TOO_LONG)
            else -> when (fb.kind) {
                GroupMutationFeedbackKind.ERROR_PERMISSION -> string(GroupMutationMessage.ERROR_PERMISSION_DENIED)
                GroupMutationFeedbackKind.ERROR_CONFLICT -> string(GroupMutationMessage.ERROR_CONFLICT)
                GroupMutationFeedbackKind.ERROR_FATAL -> string(fallback)
                GroupMutationFeedbackKind.ERROR_RETRYABLE -> fb.detail ?: string(fallback)
                GroupMutationFeedbackKind.SUCCESS -> string(fallback)
            }
        }

    private fun string(message: GroupMutationMessage, vararg args: Any): String =
        text(message, args)
}
