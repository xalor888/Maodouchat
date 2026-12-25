package com.maodouchat.network.api

import com.maodouchat.core.model.ApiException
import com.maodouchat.core.model.ApiFailureKind
import com.maodouchat.network.ApiConfig
import com.maodouchat.network.ApiService
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

@Serializable
data class InlineQueryRequestBody(
    val botId: String,
    val query: String,
    /** 上一页 bot 给的 `nextOffset`；空 = 第一页。 */
    val offset: String = "",
)

@Serializable
data class InlineQueryStartResponse(
    val ok: Boolean = false,
    val inlineQueryId: String = "",
)

@Serializable
data class InlineQueryResultItem(
    val id: String,
    val title: String,
    val description: String? = null,
    val inputMessageText: String,
)

@Serializable
data class InlineQueryPollResponse(
    val status: String,
    val results: List<InlineQueryResultItem> = emptyList(),
    val count: Int = 0,
    /** 有下一页时由 bot 的 `nextOffset` 原样带回；null = 没有下一页。 */
    val nextOffset: String? = null,
)

/**
 * Typed failure reasons mapped from the Bot Inline Query server contract:
 * - POST /api/chats/{chatId}/inline-query: 400 / 403 (non-member or bot disabled) / 404 (bot not found) / 429
 * - GET  /api/chats/{chatId}/inline-query/{inlineQueryId}: 403 (wrong user/chat) / 404 (expired) / 429
 */
sealed class InlineQueryError {
    data class Forbidden(val serverMessage: String? = null) : InlineQueryError()
    data class BotDisabled(val serverMessage: String? = null) : InlineQueryError()
    data class RateLimited(val retryAfterSeconds: Long? = null, val serverMessage: String? = null) : InlineQueryError()
    data class BotNotFound(val serverMessage: String? = null) : InlineQueryError()
    data class QueryExpired(val serverMessage: String? = null) : InlineQueryError()
    data class BadRequest(val serverMessage: String? = null) : InlineQueryError()
    data class Network(
        val statusCode: Int? = null,
        val message: String? = null,
        val cause: Throwable? = null,
    ) : InlineQueryError()
}

sealed class InlineQueryPollOutcome {
    data object Pending : InlineQueryPollOutcome()
    data class Ready(
        val results: List<InlineQueryResultItem>,
        val nextOffset: String? = null,
    ) : InlineQueryPollOutcome()
}

sealed class InlineQueryOutcome<out T> {
    data class Success<T>(val value: T) : InlineQueryOutcome<T>()
    data class Failure(val error: InlineQueryError) : InlineQueryOutcome<Nothing>()
}

interface InlineQueryApi {
    suspend fun startInlineQuery(
        token: String,
        chatId: String,
        botId: String,
        query: String,
        offset: String = "",
    ): InlineQueryOutcome<String>

    suspend fun pollInlineQuery(
        token: String,
        chatId: String,
        inlineQueryId: String,
    ): InlineQueryOutcome<InlineQueryPollOutcome>
}

/**
 * Bot Inline Query REST client following [ApiBotEndpoints] / [ConversationApiClient] conventions.
 * Uses [ApiService.executeForText] by default so authenticated requests get 401 refresh, IO dispatch,
 * and structured [ApiException] mapping without swallowing cancellations.
 */
class InlineQueryApiClient(
    private val baseUrl: () -> String = { ApiConfig.BASE_URL },
    private val json: Json = DEFAULT_JSON,
    private val execute: suspend (Request) -> Result<String> = { req ->
        ApiService.executeForText(req, "inline_query")
    },
) : InlineQueryApi {

    override suspend fun startInlineQuery(
        token: String,
        chatId: String,
        botId: String,
        query: String,
        offset: String,
    ): InlineQueryOutcome<String> {
        val url = buildInlineQueryUrl(baseUrl(), chatId, inlineQueryId = null)
            ?: return InlineQueryOutcome.Failure(InlineQueryError.BadRequest("invalid base url"))
        val payload = json.encodeToString(
            InlineQueryRequestBody.serializer(),
            InlineQueryRequestBody(botId = botId.trim(), query = query, offset = offset.trim()),
        )
        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .post(payload.toRequestBody(JSON_MEDIA))
            .build()
        val body = try {
            execute(req).getOrElse { error ->
                if (error is CancellationException) throw error
                return InlineQueryOutcome.Failure(mapStartFailure(error))
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            return InlineQueryOutcome.Failure(mapStartFailure(error))
        }
        return try {
            val parsed = json.decodeFromString(InlineQueryStartResponse.serializer(), body)
            if (!parsed.ok || parsed.inlineQueryId.isBlank()) {
                InlineQueryOutcome.Failure(InlineQueryError.Network(message = "invalid inline query start response"))
            } else {
                InlineQueryOutcome.Success(parsed.inlineQueryId)
            }
        } catch (error: SerializationException) {
            InlineQueryOutcome.Failure(InlineQueryError.Network(message = error.message, cause = error))
        }
    }

    override suspend fun pollInlineQuery(
        token: String,
        chatId: String,
        inlineQueryId: String,
    ): InlineQueryOutcome<InlineQueryPollOutcome> {
        val url = buildInlineQueryUrl(baseUrl(), chatId, inlineQueryId = inlineQueryId)
            ?: return InlineQueryOutcome.Failure(InlineQueryError.BadRequest("invalid base url"))
        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        val body = try {
            execute(req).getOrElse { error ->
                if (error is CancellationException) throw error
                return InlineQueryOutcome.Failure(mapPollFailure(error))
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            return InlineQueryOutcome.Failure(mapPollFailure(error))
        }
        return try {
            val parsed = json.decodeFromString(InlineQueryPollResponse.serializer(), body)
            when (parsed.status) {
                STATUS_PENDING -> InlineQueryOutcome.Success(InlineQueryPollOutcome.Pending)
                STATUS_READY -> InlineQueryOutcome.Success(
                    InlineQueryPollOutcome.Ready(parsed.results.toList(), parsed.nextOffset?.takeIf { it.isNotBlank() })
                )
                else -> InlineQueryOutcome.Failure(
                    InlineQueryError.Network(message = "unexpected inline query status: ${parsed.status}")
                )
            }
        } catch (error: SerializationException) {
            InlineQueryOutcome.Failure(InlineQueryError.Network(message = error.message, cause = error))
        }
    }

    companion object {
        const val MAX_QUERY_CHARS = 256
        const val STATUS_PENDING = "PENDING"
        const val STATUS_READY = "READY"

        private val DEFAULT_JSON = Json { ignoreUnknownKeys = true }
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

        val default: InlineQueryApiClient by lazy { InlineQueryApiClient() }

        internal fun buildInlineQueryUrl(
            baseUrl: String,
            chatId: String,
            inlineQueryId: String?,
        ): okhttp3.HttpUrl? {
            val base = baseUrl.trimEnd('/').toHttpUrlOrNull() ?: return null
            val builder = base.newBuilder()
                .addPathSegment("api")
                .addPathSegment("chats")
                .addPathSegment(chatId)
                .addPathSegment("inline-query")
            if (!inlineQueryId.isNullOrBlank()) {
                builder.addPathSegment(inlineQueryId)
            }
            return builder.build()
        }

        internal fun mapStartFailure(error: Throwable): InlineQueryError {
            if (error is ApiException && error.kind == ApiFailureKind.HTTP) {
                val msg = error.serverMessage
                return when (error.statusCode) {
                    400 -> InlineQueryError.BadRequest(msg)
                    403 -> if (msg?.contains("bot disabled", ignoreCase = true) == true) {
                        InlineQueryError.BotDisabled(msg)
                    } else {
                        InlineQueryError.Forbidden(msg)
                    }
                    404 -> InlineQueryError.BotNotFound(msg)
                    429 -> InlineQueryError.RateLimited(error.retryAfterSeconds, msg)
                    else -> InlineQueryError.Network(error.statusCode, msg, error)
                }
            }
            return InlineQueryError.Network(
                statusCode = (error as? ApiException)?.statusCode,
                message = error.message,
                cause = error,
            )
        }

        internal fun mapPollFailure(error: Throwable): InlineQueryError {
            if (error is ApiException && error.kind == ApiFailureKind.HTTP) {
                val msg = error.serverMessage
                return when (error.statusCode) {
                    400 -> InlineQueryError.BadRequest(msg)
                    403 -> InlineQueryError.Forbidden(msg)
                    404 -> InlineQueryError.QueryExpired(msg)
                    429 -> InlineQueryError.RateLimited(error.retryAfterSeconds, msg)
                    else -> InlineQueryError.Network(error.statusCode, msg, error)
                }
            }
            return InlineQueryError.Network(
                statusCode = (error as? ApiException)?.statusCode,
                message = error.message,
                cause = error,
            )
        }
    }
}
