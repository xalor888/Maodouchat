package com.maodouchat.network

import com.maodouchat.core.model.AdminBroadcastPayload
import com.maodouchat.core.model.IncomingChatTopicReadChanged
import com.maodouchat.core.model.IncomingChatTopicsChanged
import com.maodouchat.core.model.IncomingDisappearingMessagesUpdated
import com.maodouchat.core.model.IncomingFriendRequestEvent
import com.maodouchat.core.model.IncomingGroupInviteEvent
import com.maodouchat.core.model.IncomingGroupRevisionChanged
import com.maodouchat.core.model.IncomingPinnedMessagesUpdated
import com.maodouchat.core.model.IncomingPostCommentsChanged
import com.maodouchat.core.model.IncomingPostDeleted
import com.maodouchat.core.model.IncomingServerError
import com.maodouchat.core.model.IncomingSignaling
import com.maodouchat.core.model.IncomingStoriesChanged
import com.maodouchat.core.model.IncomingTyping
import com.maodouchat.core.model.IncomingUserStatus
import com.maodouchat.core.model.WebSocketErrorKind
import com.maodouchat.core.model.WebSocketEvent
import com.maodouchat.core.model.WsMessage
import com.maodouchat.core.model.parseInboxAvailableV2Event
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.json.JSONObject

/** `WebSocketTransport` 与单元测试共享的 JSON 解码配置（忽略未知字段以保持向前兼容）。 */
internal val webSocketTransportJson = Json { ignoreUnknownKeys = true }

/** 顶层纯函数封装 `INBOX_AVAILABLE_V2` 解码，避免单测触发 `WebSocketTransport` 单例初始化。 */
internal fun decodeInboxAvailableV2Event(payload: String): WebSocketEvent =
    parseInboxAvailableV2Event(payload, webSocketTransportJson)

internal sealed interface WebSocketDecodeResult {
    data class Event(val event: WebSocketEvent) : WebSocketDecodeResult
    data class Error(val kind: WebSocketErrorKind, val cause: Throwable) : WebSocketDecodeResult
}

internal object WebSocketMessageDecoder {
    fun decodeEnvelope(text: String, json: Json = webSocketTransportJson): WebSocketDecodeResult? {
        val wsMsg = try {
            json.decodeFromString<WsMessage>(text)
        } catch (error: Exception) {
            return WebSocketDecodeResult.Error(WebSocketErrorKind.ENVELOPE_PARSE, error)
        }
        return decode(wsMsg, json)
    }

    fun decode(wsMsg: WsMessage, json: Json = webSocketTransportJson): WebSocketDecodeResult? =
        when (wsMsg.type) {
            "INBOX_AVAILABLE_V2" -> WebSocketDecodeResult.Event(parseInboxAvailableV2Event(wsMsg.payload, json))
            "ADMIN_BROADCAST" -> decodeAdminBroadcast(wsMsg.payload, json)
            "POST_DELETED" -> decodeEvent<IncomingPostDeleted>(
                payload = wsMsg.payload,
                errorKind = WebSocketErrorKind.POST_DELETE_PARSE,
                json = json,
            ) { data -> WebSocketEvent.PostDeleted(data.postId) }
            "POST_COMMENTS_CHANGED" -> decodeEvent<IncomingPostCommentsChanged>(
                payload = wsMsg.payload,
                errorKind = WebSocketErrorKind.POST_COMMENTS_CHANGED_PARSE,
                json = json,
            ) { data -> WebSocketEvent.PostCommentsChanged(data.postId) }
            "STORIES_CHANGED" -> decodeEvent<IncomingStoriesChanged>(
                payload = wsMsg.payload,
                errorKind = WebSocketErrorKind.STORIES_CHANGED_PARSE,
                json = json,
            ) { data -> WebSocketEvent.StoriesChanged(data.authorId) }
            "CHAT_TOPICS_CHANGED" -> decodeEvent<IncomingChatTopicsChanged>(
                payload = wsMsg.payload,
                errorKind = WebSocketErrorKind.CHAT_TOPICS_CHANGED_PARSE,
                json = json,
            ) { data -> WebSocketEvent.ChatTopicsChanged(data.chatId) }
            "CHAT_TOPIC_READ_CHANGED" -> decodeEvent<IncomingChatTopicReadChanged>(
                payload = wsMsg.payload,
                errorKind = WebSocketErrorKind.CHAT_TOPIC_READ_CHANGED_PARSE,
                json = json,
            ) { data ->
                WebSocketEvent.ChatTopicReadChanged(
                    chatId = data.chatId,
                    topicId = data.topicId,
                    lastReadMessageId = data.lastReadMessageId,
                    lastReadTimestampMs = data.lastReadTimestampMs,
                    markedUnread = data.markedUnread,
                    unreadCount = data.unreadCount,
                    firstUnreadMessageId = data.firstUnreadMessageId,
                    updatedAtMs = data.updatedAtMs,
                )
            }
            "PINNED_MESSAGES_UPDATED" -> decodeEvent<IncomingPinnedMessagesUpdated>(
                payload = wsMsg.payload,
                errorKind = WebSocketErrorKind.PIN_PARSE,
                json = json,
            ) { data ->
                WebSocketEvent.PinnedMessagesUpdated(
                    chatId = data.chatId,
                    actorId = data.actorId,
                    pins = data.pins,
                )
            }
            "DISAPPEARING_MESSAGES_UPDATED" -> decodeEvent<IncomingDisappearingMessagesUpdated>(
                payload = wsMsg.payload,
                errorKind = WebSocketErrorKind.DISAPPEARING_PARSE,
                json = json,
            ) { data ->
                WebSocketEvent.DisappearingMessagesUpdated(
                    chatId = data.chatId,
                    seconds = data.seconds,
                    updatedAt = data.updatedAt,
                )
            }
            "USER_STATUS" -> decodeEvent<IncomingUserStatus>(
                payload = wsMsg.payload,
                errorKind = WebSocketErrorKind.USER_STATUS_PARSE,
                json = json,
            ) { data ->
                WebSocketEvent.UserOnline(
                    userId = data.userId,
                    isOnline = data.isOnline,
                    lastSeen = data.lastSeen,
                    onlineRevoked = data.onlineRevoked,
                    statusRevoked = data.statusRevoked,
                )
            }
            "USER_TYPING" -> decodeEvent<IncomingTyping>(
                payload = wsMsg.payload,
                errorKind = WebSocketErrorKind.TYPING_PARSE,
                json = json,
            ) { data -> WebSocketEvent.UserTyping(data.userId, data.chatId, data.isTyping) }
            "GROUP_REVISION_CHANGED" -> decodeEvent<IncomingGroupRevisionChanged>(
                payload = wsMsg.payload,
                errorKind = WebSocketErrorKind.GROUP_REVISION_PARSE,
                json = json,
            ) { data ->
                WebSocketEvent.GroupRevisionChanged(
                    chatId = data.chatId,
                    memberRevision = data.memberRevision,
                    reason = data.reason,
                    actorId = data.actorId,
                    targetUserId = data.targetUserId,
                )
            }
            "FRIEND_REQUEST" -> decodeEvent<IncomingFriendRequestEvent>(
                payload = wsMsg.payload,
                errorKind = WebSocketErrorKind.FRIEND_REQUEST_PARSE,
                json = json,
            ) { data -> WebSocketEvent.FriendRequestUpdated(data.action, data.request) }
            "GROUP_INVITE" -> decodeEvent<IncomingGroupInviteEvent>(
                payload = wsMsg.payload,
                errorKind = WebSocketErrorKind.FRIEND_REQUEST_PARSE,
                json = json,
            ) { data -> WebSocketEvent.GroupInviteUpdated(data.action, data.invite) }
            "GROUP_PLAY_UPDATE" -> decodeGroupPlayUpdate(wsMsg.payload, json)
            "SIGNALING" -> decodeEvent<IncomingSignaling>(
                payload = wsMsg.payload,
                errorKind = WebSocketErrorKind.SIGNALING_PARSE,
                json = json,
            ) { data ->
                WebSocketEvent.SignalingReceived(
                    data.fromUserId,
                    data.type,
                    data.payload,
                    data.callId,
                    data.groupId,
                    data.groupMemberIds,
                    data.groupInvite,
                    data.epoch,
                    data.sequence,
                    data.idempotencyKey,
                )
            }
            "ERROR" -> decodeEvent<IncomingServerError>(
                payload = wsMsg.payload,
                errorKind = WebSocketErrorKind.ENVELOPE_PARSE,
                json = json,
            ) { data ->
                WebSocketEvent.ServerError(
                    code = data.code,
                    retryAfterSeconds = data.retryAfterSeconds,
                    message = data.error,
                )
            }
            else -> null
        }

    private fun decodeAdminBroadcast(payload: String, json: Json): WebSocketDecodeResult =
        try {
            val data = json.decodeFromString<AdminBroadcastPayload>(payload)
            WebSocketDecodeResult.Event(WebSocketEvent.AdminBroadcast(data.title, data.text, data.ts))
        } catch (primaryError: Exception) {
            try {
                val raw = JSONObject(payload)
                WebSocketDecodeResult.Event(
                    WebSocketEvent.AdminBroadcast(
                        title = raw.optString("title", "System"),
                        text = raw.optString("text").takeIf { it != "null" }.orEmpty(),
                        ts = raw.optLong("ts"),
                    ),
                )
            } catch (_: Exception) {
                WebSocketDecodeResult.Error(WebSocketErrorKind.MESSAGE_PARSE, primaryError)
            }
        }

    private fun decodeGroupPlayUpdate(payload: String, json: Json): WebSocketDecodeResult =
        try {
            val obj = json.parseToJsonElement(payload).jsonObject
            val event = obj["event"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val chatId = obj["data"]?.jsonObject?.get("chatId")
                ?.jsonPrimitive?.contentOrNull.orEmpty()
            WebSocketDecodeResult.Event(WebSocketEvent.GroupPlayUpdated(chatId, event, payload))
        } catch (error: Exception) {
            WebSocketDecodeResult.Error(WebSocketErrorKind.MESSAGE_PARSE, error)
        }

    private inline fun <reified T> decodeEvent(
        payload: String,
        errorKind: WebSocketErrorKind,
        json: Json,
        map: (T) -> WebSocketEvent,
    ): WebSocketDecodeResult =
        try {
            WebSocketDecodeResult.Event(map(json.decodeFromString<T>(payload)))
        } catch (error: Exception) {
            WebSocketDecodeResult.Error(errorKind, error)
        }
}
