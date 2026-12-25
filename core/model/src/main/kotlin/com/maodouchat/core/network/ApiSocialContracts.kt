package com.maodouchat.core.network

import com.maodouchat.core.model.ChannelViewCountDto
import com.maodouchat.core.model.ChatDto
import com.maodouchat.core.model.ChatFolderDto
import com.maodouchat.core.model.ChatFoldersSyncResponse
import com.maodouchat.core.model.ClientPrefsDto
import com.maodouchat.core.model.ClientPrefsUpdateRequest
import com.maodouchat.core.model.CommentLikeResponse
import com.maodouchat.core.model.CurrentUserPublicResponse
import com.maodouchat.core.model.FriendRequestDto
import com.maodouchat.core.model.GroupInvitationDto
import com.maodouchat.core.model.GroupInviteAcceptResponse
import com.maodouchat.core.model.NearbyLocationStatusResponse
import com.maodouchat.core.model.NearbyUserResponse
import com.maodouchat.core.model.NotificationSettingsRequest
import com.maodouchat.core.model.NotificationSettingsResponse
import com.maodouchat.core.model.ModerationRuleResponse
import com.maodouchat.core.model.PinnedMessagesListResponse
import com.maodouchat.core.model.PostCommentDto
import com.maodouchat.core.model.PostDto
import com.maodouchat.core.model.PostLikersResponse
import com.maodouchat.core.model.PresenceExceptionsDto
import com.maodouchat.core.model.PublicChannelResponse
import com.maodouchat.core.model.PublicProfileResponse
import com.maodouchat.core.model.PublicUpdatesDto
import com.maodouchat.core.model.ReportResponse
import com.maodouchat.core.model.RiskEventResponse
import com.maodouchat.core.model.SetUsernameResponse
import com.maodouchat.core.model.StarMessageResponse
import com.maodouchat.core.model.StarredMessageRefDto
import com.maodouchat.core.model.TogglePinResponse
import com.maodouchat.core.model.UpdateModerationRuleRequest
import com.maodouchat.core.model.UserDto
import com.maodouchat.core.model.UserPrivacyDto

/** Remaining endpoints retained through ApiService during the migration. */
interface ApiSurface : SocialApi {
    suspend fun getPublicStatus(): Result<String>

    suspend fun getPublicChannel(username: String): Result<PublicChannelResponse>

    suspend fun recordChannelMessageView(
        token: String,
        chatId: String,
        messageId: String,
    ): Result<ChannelViewCountDto>

    suspend fun getChannelMessageViews(
        token: String,
        chatId: String,
        messageId: String,
    ): Result<ChannelViewCountDto>

    suspend fun deleteChat(token: String, chatId: String): Result<Unit>

    suspend fun toggleStarMessage(token: String, messageId: String): Result<StarMessageResponse>

    suspend fun getPinnedMessages(token: String, chatId: String): Result<PinnedMessagesListResponse>

    suspend fun togglePinnedMessage(token: String, chatId: String, messageId: String): Result<TogglePinResponse>

    suspend fun getStarredMessages(token: String, chatId: String? = null): Result<List<StarredMessageRefDto>>

    suspend fun getPrivacy(token: String): Result<UserPrivacyDto>

    suspend fun updatePrivacy(
    token: String,
    showOnline: Boolean? = null,
    showStatus: Boolean? = null,
    searchable: Boolean? = null,
    defaultPostVisibility: String? = null,
    onlineVisibility: String? = null
): Result<UserPrivacyDto>

    suspend fun getPresenceExceptions(token: String): Result<PresenceExceptionsDto>

    suspend fun updatePresenceExceptions(
        token: String,
        allow: List<String> = emptyList(),
        deny: List<String> = emptyList(),
    ): Result<PresenceExceptionsDto>

    suspend fun getPublicUpdates(baseUrl: String): Result<PublicUpdatesDto>

    suspend fun getNotificationSettings(token: String): Result<NotificationSettingsResponse>

    suspend fun updateNotificationSettings(token: String, request: NotificationSettingsRequest): Result<NotificationSettingsResponse>

    suspend fun registerPushToken(
    token: String,
    deviceId: String,
    pushToken: String,
    timezoneOffsetMinutes: Int
): Result<Unit>

    suspend fun removePushToken(token: String, deviceId: String): Result<Unit>

    suspend fun sendFriendRequest(token: String, toUserId: String, message: String = ""): Result<FriendRequestDto>

    suspend fun getIncomingFriendRequests(token: String, status: String = "PENDING", limit: Int = 50): Result<List<FriendRequestDto>>

    suspend fun getOutgoingFriendRequests(token: String, status: String = "PENDING", limit: Int = 50): Result<List<FriendRequestDto>>

    suspend fun acceptFriendRequest(token: String, requestId: String): Result<FriendRequestDto>

    suspend fun rejectFriendRequest(token: String, requestId: String): Result<FriendRequestDto>

    suspend fun cancelFriendRequest(token: String, requestId: String): Result<FriendRequestDto>

    suspend fun getFriends(token: String): Result<List<UserDto>>

    suspend fun removeFriend(token: String, friendId: String): Result<Unit>

    suspend fun getGroupInvitations(token: String): Result<List<GroupInvitationDto>>

    suspend fun acceptGroupInvitation(token: String, inviteId: String): Result<GroupInviteAcceptResponse>

    suspend fun declineGroupInvitation(token: String, inviteId: String): Result<GroupInviteAcceptResponse>

    suspend fun cancelGroupInvitation(token: String, inviteId: String): Result<Unit>

    suspend fun getChatGroupInvitations(token: String, chatId: String): Result<List<GroupInvitationDto>>

    suspend fun getChatFolders(token: String): Result<ChatFoldersSyncResponse>

    suspend fun putChatFolders(token: String, folders: List<ChatFolderDto>): Result<ChatFoldersSyncResponse>

    suspend fun getClientPrefs(token: String): Result<ClientPrefsDto>

    suspend fun putClientPrefs(token: String, request: ClientPrefsUpdateRequest): Result<ClientPrefsDto>

    suspend fun getMyReports(token: String, limit: Int = 50): Result<List<ReportResponse>>

    suspend fun getAdminReports(token: String, status: String? = null, limit: Int = 100): Result<List<ReportResponse>>

    suspend fun updateReportStatus(token: String, reportId: String, status: String, resolutionNote: String? = null): Result<ReportResponse>

    suspend fun applyReportAction(token: String, reportId: String, action: String, resolutionNote: String? = null): Result<ReportResponse>

    suspend fun getModerationRules(token: String): Result<List<ModerationRuleResponse>>

    suspend fun updateModerationRule(token: String, ruleId: String, request: UpdateModerationRuleRequest): Result<ModerationRuleResponse>

    suspend fun getRiskEvents(token: String, needsReview: Boolean? = null, limit: Int = 100): Result<List<RiskEventResponse>>

    suspend fun acknowledgeRiskEvent(token: String, eventId: String): Result<Unit>

    suspend fun updateProfile(token: String, name: String? = null, status: String? = null): Result<UserDto>

    suspend fun createGroupPoll(
    token: String,
    chatId: String,
    question: String,
    options: List<String>,
    multi: Boolean = false,
    anonymous: Boolean = false,
    closesAt: Long? = null
): Result<String>

    suspend fun voteGroupPoll(token: String, pollId: String, optionIndexes: List<Int>): Result<String>

    suspend fun listBots(token: String): Result<String>

    suspend fun createBot(token: String, name: String, username: String, description: String? = null): Result<String>

    suspend fun getGroupPoll(token: String, pollId: String): Result<String>

    suspend fun setBotWebhook(token: String, botId: String, url: String?): Result<String>

    suspend fun regenerateBotToken(token: String, botId: String): Result<String>

    /** Mini App 会话签发：返回 `{ok, initData, expiresAt, botId, userId, webAppUrl}`。 */
    suspend fun createBotWebAppSession(token: String, botId: String): Result<String>

    /** 频道联邦：对端 → 我（谁订阅了本频道）。 */
    suspend fun listChannelFederationFollowers(token: String, chatId: String): Result<String>

    /** 频道联邦：我 → 对端（本频道关注了谁）。 */
    suspend fun listChannelFederationFollowing(token: String, chatId: String): Result<String>

    /** 频道联邦：发起对远端 actor 的关注。 */
    suspend fun followChannelRemoteActor(token: String, chatId: String, actorUri: String): Result<String>

    suspend fun listChatBotCommands(token: String, chatId: String): Result<String>

    suspend fun postBotInbox(token: String, chatId: String, text: String, botId: String? = null): Result<String>

    suspend fun openBotDirectChat(token: String, botId: String): Result<ChatDto>

    suspend fun inviteBotToChat(token: String, chatId: String, botId: String): Result<String>

    suspend fun postBotCallback(
    token: String,
    chatId: String,
    messageId: String,
    botUserId: String,
    callbackData: String
): Result<Boolean>

    suspend fun deleteBot(token: String, botId: String): Result<String>

    suspend fun setBotEnabled(token: String, botId: String, enabled: Boolean): Result<String>

    suspend fun getActiveAnnouncements(token: String): Result<String>

    suspend fun ackAnnouncement(token: String, announcementId: String): Result<String>

    suspend fun getPushVerifyKey(token: String): Result<String>
}


interface SocialApi {
    suspend fun getUsers(token: String, limit: Int = 30, offset: Int = 0): Result<List<UserDto>>

    suspend fun getAllSearchableUsers(
        token: String,
        pageSize: Int = 100,
        maxUsers: Int = 1000
    ): Result<List<UserDto>>

    suspend fun getUser(token: String, userId: String): Result<UserDto>

    suspend fun searchUsers(token: String, query: String, limit: Int = 30): Result<List<UserDto>>

    suspend fun getCurrentUser(token: String): Result<UserDto>

    suspend fun getCurrentUserPublic(token: String): Result<CurrentUserPublicResponse>

    suspend fun getPublicProfile(username: String): Result<PublicProfileResponse>

    suspend fun setUsername(token: String, username: String): Result<SetUsernameResponse>

    suspend fun clearUsername(token: String): Result<Unit>

    suspend fun getNearbyLocationStatus(token: String): Result<NearbyLocationStatusResponse>

    suspend fun updateNearbyLocation(token: String, latitude: Double, longitude: Double): Result<NearbyLocationStatusResponse>

    suspend fun stopNearbyLocationSharing(token: String): Result<NearbyLocationStatusResponse>

    suspend fun getNearbyUsers(token: String, radiusKm: Double = 10.0, limit: Int = 50): Result<List<NearbyUserResponse>>

    suspend fun blockUser(token: String, userId: String): Result<Unit>

    suspend fun unblockUser(token: String, userId: String): Result<Unit>

    suspend fun getBlockedUsers(token: String): Result<List<String>>

    suspend fun getBlockedUserDetails(token: String): Result<List<UserDto>>

    suspend fun getPosts(
        token: String,
        limit: Int = 40,
        before: Long? = null,
        beforeId: String? = null,
        authorId: String? = null
    ): Result<List<PostDto>>

    suspend fun createPost(token: String, content: String, imageUrls: List<String>, visibility: String? = null): Result<PostDto>

    suspend fun getPost(token: String, postId: String): Result<PostDto>

    suspend fun editPost(token: String, postId: String, content: String, visibility: String? = null): Result<PostDto>

    suspend fun deletePost(token: String, postId: String): Result<Unit>

    suspend fun likePost(token: String, postId: String): Result<PostDto>

    suspend fun unlikePost(token: String, postId: String): Result<PostDto>

    suspend fun getPostComments(
        token: String,
        postId: String,
        limit: Int = 50,
        before: Long? = null,
        beforeId: String? = null
    ): Result<List<PostCommentDto>>

    suspend fun createPostComment(
        token: String,
        postId: String,
        content: String,
        replyToId: String? = null
    ): Result<PostCommentDto>

    suspend fun editPostComment(
        token: String,
        postId: String,
        commentId: String,
        content: String
    ): Result<PostCommentDto>

    suspend fun getPostLikers(token: String, postId: String, limit: Int = 50): Result<PostLikersResponse>

    suspend fun deleteComment(token: String, postId: String, commentId: String): Result<Unit>

    suspend fun likeComment(token: String, postId: String, commentId: String): Result<CommentLikeResponse>

    suspend fun unlikeComment(token: String, postId: String, commentId: String): Result<CommentLikeResponse>

    suspend fun createReport(
        token: String,
        targetType: String,
        targetId: String,
        chatId: String? = null,
        messageId: String? = null,
        reason: String,
        description: String? = null
    ): Result<ReportResponse>
}
