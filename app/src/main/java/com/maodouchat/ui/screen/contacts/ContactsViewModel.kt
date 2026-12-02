package com.maodouchat.ui.screen.contacts

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.maodouchat.R
import com.maodouchat.contacts.createAndroidContactMutationUseCase
import com.maodouchat.contacts.createAndroidFriendRequestUseCase
import com.maodouchat.contacts.sync.createAndroidContactsRealtimeSyncCoordinator
import com.maodouchat.conversation.createAndroidConversationCreationPort
import com.maodouchat.domain.contacts.ContactMutationUseCase
import com.maodouchat.domain.contacts.ContactsIndexPolicy
import com.maodouchat.domain.contacts.ContactsNotificationKind
import com.maodouchat.domain.contacts.ContactsUiState
import com.maodouchat.core.model.ConversationCreationPort
import com.maodouchat.domain.contacts.FriendRequestUseCase
import com.maodouchat.core.model.GroupInvitationDto
import com.maodouchat.core.model.GroupInviteAcceptResponse
import com.maodouchat.core.model.NotificationCenterItem
import com.maodouchat.core.model.User
import com.maodouchat.data.repository.AppRepositories
import com.maodouchat.data.repository.ContactNetworkRepository
import com.maodouchat.data.repository.ModerationNetworkRepository
import com.maodouchat.domain.contacts.ContactsChatCreationController
import com.maodouchat.domain.contacts.ContactsController
import com.maodouchat.domain.contacts.ContactsFriendActionController
import com.maodouchat.domain.contacts.ContactsGroupInviteController
import com.maodouchat.domain.contacts.ContactsLoadController
import com.maodouchat.domain.contacts.ContactsRealtimeController
import com.maodouchat.domain.contacts.ContactsRealtimeSyncCoordinator
import com.maodouchat.domain.contacts.ContactsReportFailure
import com.maodouchat.domain.contacts.ContactsReportFailurePolicy
import com.maodouchat.domain.contacts.ContactsReportPort
import com.maodouchat.domain.contacts.ContactsSearchController
import com.maodouchat.domain.conversation.NotificationCenterType
import com.maodouchat.util.RuntimeFlags
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 通讯录与关系 ViewModel：只做 UI 渲染与意图分发，业务逻辑下沉到用例与同包 controller/协调器。 */
class ContactsViewModel @JvmOverloads constructor(
    application: Application,
    private val contactsController: ContactsController = ContactsController(
        AndroidContactsRepository(application, AppRepositories.users)
    ),
    private val friendRequestUseCase: FriendRequestUseCase = createAndroidFriendRequestUseCase(application),
    private val contactMutationUseCase: ContactMutationUseCase = createAndroidContactMutationUseCase(application),
    private val conversationCreationPort: ConversationCreationPort = createAndroidConversationCreationPort(application),
    private val realtimeSyncCoordinator: ContactsRealtimeSyncCoordinator = createAndroidContactsRealtimeSyncCoordinator(
        context = application,
        userDao = AppRepositories.userDao,
        onNotificationCenterItem = { id, kind, subtitle, msg ->
            val uid = com.maodouchat.session.CurrentSession.ownerUserId()
            if (uid.isNotBlank()) {
                val type = when (kind) {
                    ContactsNotificationKind.FRIEND_REQUEST -> NotificationCenterType.FRIEND_REQUEST
                    ContactsNotificationKind.GROUP_INVITE -> NotificationCenterType.GROUP_INVITE
                }
                val titleRes = when (kind) {
                    ContactsNotificationKind.FRIEND_REQUEST -> R.string.notification_friend_request
                    ContactsNotificationKind.GROUP_INVITE -> R.string.notification_group_invite
                }
                com.maodouchat.notification.NotificationCenterAccess.repository.add(
                    NotificationCenterItem(
                        id = id,
                        type = type,
                        mergeKey = if (kind == ContactsNotificationKind.GROUP_INVITE) "group_invite" else "friend_request",
                        title = application.getString(titleRes),
                        subtitle = subtitle,
                        preview = msg,
                        deeplink = "maodouchat:contacts"
                    ),
                    expectedUserId = uid
                )
            }
        }
    ),
    private val groupInviteLoader: suspend () -> Result<List<GroupInvitationDto>> = { ContactNetworkRepository().groupInvitations() },
    private val groupInviteAcceptor: suspend (inviteId: String) -> Result<GroupInviteAcceptResponse> = { id -> ContactNetworkRepository().acceptGroupInvitation(inviteId = id) },
    private val groupInviteDecliner: suspend (inviteId: String) -> Result<GroupInviteAcceptResponse> = { id -> ContactNetworkRepository().declineGroupInvitation(inviteId = id) },
    private val reportPort: ContactsReportPort = AndroidContactsReportPort
) : AndroidViewModel(application) {

    private fun text(id: Int, vararg formatArgs: Any): String =
        try {
            getApplication<Application>().getString(id, *formatArgs)
        } catch (_: Exception) {
            "str_$id"
        }

    private val _uiState = MutableStateFlow(ContactsUiState())
    val uiState: StateFlow<ContactsUiState> = _uiState.asStateFlow()

    private val loadController = ContactsLoadController(
        scope = viewModelScope,
        updateState = { transform -> _uiState.update(transform) },
        text = { message, args -> text(contactsMessageResId(message), *args) },
        contactsController = contactsController,
    )

    private val groupInviteController = ContactsGroupInviteController(
        scope = viewModelScope,
        updateState = { transform -> _uiState.update(transform) },
        isGroupInviteBusy = { _uiState.value.isGroupInviteBusy },
        hasSession = { com.maodouchat.session.CurrentSession.hasSession() },
        sessionOwnerUserId = { com.maodouchat.session.CurrentSession.ownerUserId() },
        sessionMayContinue = { ownerUserId -> com.maodouchat.security.BackgroundSessionGate.mayContinue(expectedUserId = ownerUserId) },
        text = { message, args -> text(contactsMessageResId(message), *args) },
        groupInviteLoader = groupInviteLoader,
        groupInviteAcceptor = groupInviteAcceptor,
        groupInviteDecliner = groupInviteDecliner,
        onInviteAccepted = ::reloadContacts,
    )

    private val friendActionController = ContactsFriendActionController(
        scope = viewModelScope,
        updateState = { transform -> _uiState.update(transform) },
        isFriendActionBusy = { _uiState.value.isFriendActionBusy },
        incomingRequestIds = { _uiState.value.incomingRequests.map { it.id } },
        text = { message, args -> text(contactsMessageResId(message), *args) },
        friendRequestUseCase = friendRequestUseCase,
        contactMutationUseCase = contactMutationUseCase,
        friendRequestsEnabled = {
            RuntimeFlags.isEnabled(getApplication(), RuntimeFlags.FRIEND_REQUESTS)
        },
        reloadContacts = ::reloadContacts,
    )

    private val chatCreationController = ContactsChatCreationController(
        scope = viewModelScope,
        updateState = { transform -> _uiState.update(transform) },
        isCreatingChat = { _uiState.value.isCreatingChat },
        text = { message, args -> text(contactsMessageResId(message), *args) },
        conversationCreationPort = conversationCreationPort,
        secretChatEnabled = {
            RuntimeFlags.isEnabled(getApplication(), RuntimeFlags.SECRET_CHAT)
        },
    )

    private val searchController = ContactsSearchController(
        scope = viewModelScope,
        updateState = { transform -> _uiState.update(transform) },
        text = { message, args -> text(contactsMessageResId(message), *args) },
        contactsController = contactsController,
    )

    private val realtimeController = ContactsRealtimeController(
        scope = viewModelScope,
        eventsFlow = com.maodouchat.session.AppRuntime
            .realtimeDispatcherOrNull(application)
            ?.allEvents,
        currentSession = {
            com.maodouchat.session.CurrentSession.snapshot()
                .let { Pair(it.userId, it.token) }
        },
        realtimeSyncCoordinator = realtimeSyncCoordinator,
        contactsController = contactsController,
        onFriendRequestsNeedsRefresh = ::loadFriendRequests,
        onGroupInvitesNeedsRefresh = ::loadGroupInvites,
    )

    init {
        loadController.observeFriendsStream()
        loadController.reloadContacts()
        loadFriendRequests()
        loadGroupInvites()
        realtimeController.start()
    }

    fun setOnlineOnly(enabled: Boolean) {
        _uiState.update { it.copy(onlineOnly = enabled) }
    }

    // 搜索 → ContactsSearchController；签名不变，UI 调用点无需改动。
    fun onSearchQueryChange(query: String) = searchController.onSearchQueryChange(query)

    fun clearCreatedChat() {
        _uiState.update { it.copy(createdChatId = null) }
    }

    fun clearError() {
        _uiState.update { it.copy(errorMessage = null, infoMessage = null) }
    }

    // 联系人加载 → ContactsLoadController；签名不变，UI 调用点无需改动。
    fun reloadContacts() = loadController.reloadContacts()

    // 好友动作 → ContactsFriendActionController；签名不变，UI 调用点无需改动。
    fun loadFriendRequests() = friendActionController.loadFriendRequests()
    fun acceptFriendRequest(requestId: String) = friendActionController.acceptFriendRequest(requestId)
    fun rejectFriendRequest(requestId: String) = friendActionController.rejectFriendRequest(requestId)
    fun cancelFriendRequest(requestId: String) = friendActionController.cancelFriendRequest(requestId)
    fun removeFriend(user: User) = friendActionController.removeFriend(user)
    fun blockUser(user: User) = friendActionController.blockUser(user)
    fun sendFriendRequest(user: User, message: String = "") = friendActionController.sendFriendRequest(user, message)
    fun acceptAllFriendRequests() = friendActionController.acceptAllFriendRequests()
    fun rejectAllFriendRequests() = friendActionController.rejectAllFriendRequests()
    fun setContactNickname(user: User, nickname: String) = friendActionController.setContactNickname(user, nickname)

    fun reportUser(user: User, reason: String, description: String?) {
        val token = com.maodouchat.session.CurrentSession.snapshot().token.orEmpty()
        if (token.isBlank()) return
        viewModelScope.launch {
            reportPort.submit(
                token = token,
                targetType = "USER",
                targetId = user.id,
                chatId = null,
                messageId = null,
                reason = reason,
                description = description?.takeIf { it.isNotBlank() },
            ).fold(
                onSuccess = {
                    _uiState.update { it.copy(infoMessage = text(R.string.chat_report_submitted)) }
                },
                onFailure = { error ->
                    _uiState.update {
                        it.copy(errorMessage = reportFailureText(error))
                    }
                }
            )
        }
    }

    /** 举报失败文案：内部错误码/服务端中文原文不得直显，只在本地化资源里挑一条。 */
    private fun reportFailureText(error: Throwable): String {
        return when (ContactsReportFailurePolicy.classify(error)) {
            ContactsReportFailure.FEATURE_DISABLED_BY_ADMIN ->
                text(R.string.feature_disabled_by_admin)

            ContactsReportFailure.RATE_LIMITED ->
                text(R.string.settings_server_error_rate_limited)

            ContactsReportFailure.UNKNOWN ->
                text(R.string.chat_report_failed)
        }
    }

    // 会话创建 → ContactsChatCreationController；签名不变，UI 调用点无需改动。
    fun createDirectChat(user: User) = chatCreationController.createDirectChat(user)
    fun startSecretChat(peer: User) = chatCreationController.startSecretChat(peer)
    fun createGroupChat(groupName: String, members: List<User>) =
        chatCreationController.createGroupChat(groupName, members)
    fun createChannelChat(channelName: String, members: List<User>) =
        chatCreationController.createChannelChat(channelName, members)

    // 群邀请流程 → ContactsGroupInviteController；签名不变，UI 调用点无需改动。
    fun loadGroupInvites() = groupInviteController.loadGroupInvites()
    fun acceptGroupInvite(inviteId: String) = groupInviteController.acceptGroupInvite(inviteId)
    fun declineGroupInvite(inviteId: String) = groupInviteController.declineGroupInvite(inviteId)

    companion object {
        fun getInitial(name: String): String = ContactsIndexPolicy.initialFor(name)
    }
}

/** 生产装配：举报直通 `ModerationNetworkRepository`。 */
private object AndroidContactsReportPort : ContactsReportPort {
    override suspend fun submit(
        token: String,
        targetType: String,
        targetId: String,
        chatId: String?,
        messageId: String?,
        reason: String,
        description: String?,
    ): Result<Unit> = ModerationNetworkRepository().createReport(
        token = token,
        targetType = targetType,
        targetId = targetId,
        chatId = chatId,
        messageId = messageId,
        reason = reason,
        description = description,
    ).map { }
}
