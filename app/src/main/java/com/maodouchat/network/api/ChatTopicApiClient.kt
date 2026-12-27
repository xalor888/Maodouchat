package com.maodouchat.network.api

import com.maodouchat.core.model.ApiException
import com.maodouchat.domain.conversation.ChatTopic
import com.maodouchat.domain.conversation.ChatTopicMessageMeta
import com.maodouchat.domain.conversation.ChatTopicPolicy
import com.maodouchat.domain.conversation.ChatTopicReadState
import com.maodouchat.domain.conversation.ChatTopicStoreData
import com.maodouchat.domain.conversation.ChatTopicValidationError
import com.maodouchat.network.ApiConfig
import com.maodouchat.network.ApiService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder

@Serializable
internal data class ChatTopicWireDto(
    val id: String = "",
    val chatId: String = "",
    val title: String = "",
    val iconEmoji: String = ChatTopicPolicy.DEFAULT_ICON_EMOJI,
    val isPinned: Boolean = false,
    val isClosed: Boolean = false,
    val createdBy: String = "",
    val createdAtMs: Long = 0L,
    val updatedAtMs: Long = 0L,
)

@Serializable
internal data class ChatTopicAssignmentWireDto(
    val messageId: String = "",
    val topicId: String = "",
    val assignedBy: String = "",
    val assignedAtMs: Long = 0L,
    val senderUserId: String = "",
    val serverTimestampMs: Long = 0L,
)

@Serializable
internal data class ChatTopicReadStateWireDto(
    val topicId: String = "",
    val lastReadMessageId: String? = null,
    val lastReadTimestampMs: Long = 0L,
    val markedUnread: Boolean = false,
    val unreadCount: Int = 0,
    val firstUnreadMessageId: String? = null,
    val updatedAtMs: Long = 0L,
)

@Serializable
internal data class ChatTopicsSnapshotDto(
    val chatId: String = "",
    val topics: List<ChatTopicWireDto> = emptyList(),
    val assignments: List<ChatTopicAssignmentWireDto> = emptyList(),
    val readStates: List<ChatTopicReadStateWireDto> = emptyList(),
    val canManageTopics: Boolean = false,
    val canAssignOwnMessages: Boolean = false,
    val serverTimeMs: Long = 0L,
)

@Serializable
internal data class CreateChatTopicBody(
    val title: String,
    val iconEmoji: String,
)

@Serializable
internal data class UpdateChatTopicBody(
    val title: String? = null,
    val iconEmoji: String? = null,
    val isPinned: Boolean? = null,
    val isClosed: Boolean? = null,
)

@Serializable
internal data class DeleteChatTopicDto(
    val ok: Boolean = false,
    val chatId: String = "",
    val topicId: String = "",
    val deleted: Boolean = false,
)

@Serializable
internal data class AssignMessageTopicBody(
    val topicId: String? = null,
)

@Serializable
internal data class MessageTopicAssignmentDto(
    val ok: Boolean = false,
    val chatId: String = "",
    val messageId: String = "",
    val topicId: String? = null,
    val updatedAtMs: Long = 0L,
)

@Serializable
internal data class UpdateTopicReadStateBody(
    val lastReadMessageId: String? = null,
    val markedUnread: Boolean = false,
)

@Serializable
internal data class ChatTopicReadStateResponseDto(
    val ok: Boolean = false,
    val chatId: String = "",
    val readState: ChatTopicReadStateWireDto = ChatTopicReadStateWireDto(),
    val changed: Boolean = false,
)

@Serializable
internal data class ChatTopicsReadAllResponseDto(
    val ok: Boolean = false,
    val chatId: String = "",
    val readStates: List<ChatTopicReadStateWireDto> = emptyList(),
    val changedCount: Int = 0,
)

data class ChatTopicsSnapshot(
    val data: ChatTopicStoreData,
    val canManageTopics: Boolean,
    val canAssignOwnMessages: Boolean,
    val serverTimeMs: Long = 0L,
)

interface ChatTopicApi {
    suspend fun getTopics(token: String, chatId: String): Result<ChatTopicsSnapshot>
    suspend fun createTopic(
        token: String,
        chatId: String,
        title: String,
        iconEmoji: String,
    ): Result<ChatTopic>
    suspend fun updateTopic(
        token: String,
        chatId: String,
        topicId: String,
        title: String? = null,
        iconEmoji: String? = null,
        isPinned: Boolean? = null,
        isClosed: Boolean? = null,
    ): Result<ChatTopic>
    suspend fun deleteTopic(
        token: String,
        chatId: String,
        topicId: String,
    ): Result<Boolean>
    suspend fun assignMessage(
        token: String,
        chatId: String,
        messageId: String,
        topicId: String?,
    ): Result<Long>
    suspend fun updateTopicReadState(
        token: String,
        chatId: String,
        topicId: String,
        lastReadMessageId: String? = null,
        markedUnread: Boolean = false,
    ): Result<ChatTopicReadState>
    suspend fun markAllTopicsRead(
        token: String,
        chatId: String,
    ): Result<List<ChatTopicReadState>>
}

internal fun mapChatTopicError(error: Throwable?): ChatTopicValidationError {
    val apiError = error as? ApiException ?: return ChatTopicValidationError.NETWORK_ERROR
    return mapChatTopicErrorCode(apiError.statusCode, apiError.serverCode)
}

internal fun mapChatTopicErrorCode(
    statusCode: Int?,
    serverCode: String?,
): ChatTopicValidationError {
    return when (serverCode) {
        "TOPIC_BLANK_TITLE" -> ChatTopicValidationError.BLANK_TITLE
        "TOPIC_TITLE_TOO_LONG" -> ChatTopicValidationError.TITLE_TOO_LONG
        "TOPIC_DUPLICATE_TITLE" -> ChatTopicValidationError.DUPLICATE_TITLE
        "TOPIC_LIMIT_REACHED" -> ChatTopicValidationError.LIMIT_REACHED
        "TOPIC_ASSIGNMENT_LIMIT_REACHED" -> ChatTopicValidationError.ASSIGNMENT_LIMIT_REACHED
        "TOPIC_NOT_FOUND" -> ChatTopicValidationError.NOT_FOUND
        "MESSAGE_NOT_FOUND" -> ChatTopicValidationError.NOT_FOUND
        "TOPIC_MUTED", "SENDER_MUTED" -> ChatTopicValidationError.MUTED
        "TOPIC_CLOSED" -> ChatTopicValidationError.TOPIC_CLOSED
        "TOPIC_FORBIDDEN",
        "TOPIC_NOT_GROUP",
        "SENDER_RESTRICTED",
        "NOT_PARTICIPANT",
        "CONVERSATION_BLOCKED",
        "CHANNEL_READ_ONLY",
        -> ChatTopicValidationError.FORBIDDEN
        "RATE_LIMITED" -> ChatTopicValidationError.RATE_LIMITED
        "MAINTENANCE" -> ChatTopicValidationError.MAINTENANCE
        else -> when (statusCode) {
            403 -> ChatTopicValidationError.FORBIDDEN
            404 -> ChatTopicValidationError.NOT_FOUND
            409 -> ChatTopicValidationError.DUPLICATE_TITLE
            429 -> ChatTopicValidationError.RATE_LIMITED
            503 -> ChatTopicValidationError.MAINTENANCE
            else -> ChatTopicValidationError.NETWORK_ERROR
        }
    }
}

internal class HttpChatTopicApiClient(
    private val baseUrl: () -> String = { ApiConfig.BASE_URL },
    private val execute: suspend (Request) -> Result<String> = { req ->
        ApiService.executeForText(req, "chat_topics")
    },
) : ChatTopicApi {

    override suspend fun getTopics(token: String, chatId: String): Result<ChatTopicsSnapshot> =
        runRequest { base ->
            val encodedChatId = encodeSegment(chatId, "chatId")
            val req = Request.Builder()
                .url("$base/api/chats/$encodedChatId/topics")
                .header("Authorization", "Bearer $token")
                .get()
                .build()
            val body = execute(req).getOrThrow()
            val dto = topicJson.decodeFromString<ChatTopicsSnapshotDto>(body)
            val topics = dto.topics.mapNotNull { it.toDomainOrNull() }
            val assignments = LinkedHashMap<String, String>()
            val messageMetaById = LinkedHashMap<String, ChatTopicMessageMeta>()
            dto.assignments.forEach { item ->
                val messageId = item.messageId.trim()
                val topicId = item.topicId.trim()
                if (messageId.isNotEmpty() && topicId.isNotEmpty()) {
                    assignments[messageId] = topicId
                    val sender = item.senderUserId.trim()
                    val serverTs = item.serverTimestampMs.coerceAtLeast(0L)
                    if (sender.isNotEmpty() || serverTs > 0L) {
                        messageMetaById[messageId] = ChatTopicMessageMeta(
                            senderUserId = sender,
                            serverTimestampMs = serverTs,
                        )
                    }
                }
            }
            val readStates = LinkedHashMap<String, ChatTopicReadState>()
            dto.readStates.forEach { item ->
                item.toDomainOrNull()?.let { state ->
                    readStates[state.topicId] = state
                }
            }
            ChatTopicsSnapshot(
                data = ChatTopicPolicy.normalizeData(
                    ChatTopicStoreData(
                        topics = topics,
                        messageTopicIds = assignments,
                        messageMetaById = messageMetaById,
                        readStates = readStates,
                    ),
                ),
                canManageTopics = dto.canManageTopics,
                canAssignOwnMessages = dto.canAssignOwnMessages,
                serverTimeMs = dto.serverTimeMs,
            )
        }

    override suspend fun createTopic(
        token: String,
        chatId: String,
        title: String,
        iconEmoji: String,
    ): Result<ChatTopic> = runRequest { base ->
        val encodedChatId = encodeSegment(chatId, "chatId")
        val payload = topicJson.encodeToString(
            CreateChatTopicBody(title = title, iconEmoji = iconEmoji),
        )
        val req = Request.Builder()
            .url("$base/api/chats/$encodedChatId/topics")
            .header("Authorization", "Bearer $token")
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        val body = execute(req).getOrThrow()
        topicJson.decodeFromString<ChatTopicWireDto>(body).toDomainOrNull()
            ?: error("invalid topic response")
    }

    override suspend fun updateTopic(
        token: String,
        chatId: String,
        topicId: String,
        title: String?,
        iconEmoji: String?,
        isPinned: Boolean?,
        isClosed: Boolean?,
    ): Result<ChatTopic> = runRequest { base ->
        val encodedChatId = encodeSegment(chatId, "chatId")
        val encodedTopicId = encodeSegment(topicId, "topicId")
        val payload = topicJson.encodeToString(
            UpdateChatTopicBody(
                title = title,
                iconEmoji = iconEmoji,
                isPinned = isPinned,
                isClosed = isClosed,
            ),
        )
        val req = Request.Builder()
            .url("$base/api/chats/$encodedChatId/topics/$encodedTopicId")
            .header("Authorization", "Bearer $token")
            .put(payload.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        val body = execute(req).getOrThrow()
        topicJson.decodeFromString<ChatTopicWireDto>(body).toDomainOrNull()
            ?: error("invalid topic response")
    }

    override suspend fun deleteTopic(
        token: String,
        chatId: String,
        topicId: String,
    ): Result<Boolean> = runRequest { base ->
        val encodedChatId = encodeSegment(chatId, "chatId")
        val encodedTopicId = encodeSegment(topicId, "topicId")
        val req = Request.Builder()
            .url("$base/api/chats/$encodedChatId/topics/$encodedTopicId")
            .header("Authorization", "Bearer $token")
            .delete()
            .build()
        val body = execute(req).getOrThrow()
        topicJson.decodeFromString<DeleteChatTopicDto>(body).deleted
    }

    override suspend fun assignMessage(
        token: String,
        chatId: String,
        messageId: String,
        topicId: String?,
    ): Result<Long> = runRequest { base ->
        val encodedChatId = encodeSegment(chatId, "chatId")
        val encodedMessageId = encodeSegment(messageId, "messageId")
        val payload = topicJson.encodeToString(
            AssignMessageTopicBody(topicId = topicId?.trim()?.takeIf { it.isNotEmpty() }),
        )
        val req = Request.Builder()
            .url("$base/api/chats/$encodedChatId/messages/$encodedMessageId/topic")
            .header("Authorization", "Bearer $token")
            .put(payload.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        val body = execute(req).getOrThrow()
        topicJson.decodeFromString<MessageTopicAssignmentDto>(body).updatedAtMs
    }

    override suspend fun updateTopicReadState(
        token: String,
        chatId: String,
        topicId: String,
        lastReadMessageId: String?,
        markedUnread: Boolean,
    ): Result<ChatTopicReadState> = runRequest { base ->
        val encodedChatId = encodeSegment(chatId, "chatId")
        val encodedTopicId = encodeSegment(topicId, "topicId")
        val payload = topicJson.encodeToString(
            UpdateTopicReadStateBody(
                lastReadMessageId = lastReadMessageId?.trim()?.takeIf { it.isNotEmpty() },
                markedUnread = markedUnread,
            ),
        )
        val req = Request.Builder()
            .url("$base/api/chats/$encodedChatId/topics/$encodedTopicId/read")
            .header("Authorization", "Bearer $token")
            .put(payload.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        val body = execute(req).getOrThrow()
        topicJson.decodeFromString<ChatTopicReadStateResponseDto>(body).readState.toDomainOrNull()
            ?: error("invalid topic read state response")
    }

    override suspend fun markAllTopicsRead(
        token: String,
        chatId: String,
    ): Result<List<ChatTopicReadState>> = runRequest { base ->
        val encodedChatId = encodeSegment(chatId, "chatId")
        val req = Request.Builder()
            .url("$base/api/chats/$encodedChatId/topics/read")
            .header("Authorization", "Bearer $token")
            .post("{}".toRequestBody(JSON_MEDIA_TYPE))
            .build()
        val body = execute(req).getOrThrow()
        topicJson.decodeFromString<ChatTopicsReadAllResponseDto>(body)
            .readStates
            .mapNotNull { it.toDomainOrNull() }
    }

    private suspend fun <T> runRequest(block: suspend (String) -> T): Result<T> {
        val base = baseUrl().trimEnd('/')
        if (base.isBlank()) return Result.failure(IllegalStateException("blank baseUrl"))
        return withContext(Dispatchers.IO) {
            try {
                Result.success(block(base))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Result.failure(failure)
            }
        }
    }

    private fun encodeSegment(value: String, label: String): String {
        val clean = value.trim()
        require(clean.isNotEmpty()) { "blank $label" }
        return URLEncoder.encode(clean, Charsets.UTF_8.name()).replace("+", "%20")
    }

    private fun ChatTopicWireDto.toDomainOrNull(): ChatTopic? {
        val cleanId = id.trim()
        val cleanTitle = ChatTopicPolicy.normalizeTitle(title)
        if (cleanId.isEmpty() || cleanTitle.isEmpty()) return null
        return ChatTopic(
            id = cleanId,
            title = cleanTitle.take(ChatTopicPolicy.MAX_TITLE_LENGTH),
            iconEmoji = ChatTopicPolicy.normalizeIcon(iconEmoji),
            isPinned = isPinned,
            isClosed = isClosed,
            createdAtMs = createdAtMs,
            updatedAtMs = updatedAtMs,
        )
    }

    private fun ChatTopicReadStateWireDto.toDomainOrNull(): ChatTopicReadState? {
        val cleanTopicId = topicId.trim()
        if (cleanTopicId.isEmpty()) return null
        return ChatTopicReadState(
            topicId = cleanTopicId,
            lastReadMessageId = lastReadMessageId?.trim()?.takeIf { it.isNotEmpty() },
            lastReadTimestampMs = lastReadTimestampMs.coerceAtLeast(0L),
            markedUnread = markedUnread,
            unreadCount = unreadCount.coerceAtLeast(0),
            firstUnreadMessageId = firstUnreadMessageId?.trim()?.takeIf { it.isNotEmpty() },
            updatedAtMs = updatedAtMs.coerceAtLeast(0L),
        )
    }

    private companion object {
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        val topicJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    }
}
