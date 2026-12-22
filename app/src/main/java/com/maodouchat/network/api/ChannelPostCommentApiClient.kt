package com.maodouchat.network.api

import com.maodouchat.core.model.ApiException
import com.maodouchat.core.model.ApiFailureKind
import com.maodouchat.network.ApiConfig
import com.maodouchat.network.ApiService
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

@Serializable
data class ChannelPostCommentDto(
    val id: String,
    val authorId: String,
    val text: String,
    val createdAt: Long,
)

@Serializable
data class ChannelPostCommentListResponse(
    val comments: List<ChannelPostCommentDto> = emptyList(),
    val hasMore: Boolean = false,
)

@Serializable
data class CreateChannelPostCommentRequest(
    val text: String,
)

@Serializable
data class CreateChannelPostCommentResponse(
    val ok: Boolean = false,
    val commentId: String = "",
    val createdAt: Long = 0L,
)

data class ChannelPostCommentPage(
    val comments: List<ChannelPostCommentDto>,
    val hasMore: Boolean,
)

data class CreatedChannelPostComment(
    val commentId: String,
    val createdAt: Long,
)

/**
 * Typed failure reasons mapped from the channel post comments server contract:
 * - GET  /api/channels/{channelId}/posts/{postId}/comments?limit=&before=&beforeId=
 * - POST /api/channels/{channelId}/posts/{postId}/comments
 */
sealed class ChannelPostCommentError {
    data class DiscussionGroupNotBound(val serverMessage: String? = null) : ChannelPostCommentError()
    data class DiscussionGroupMemberRequired(val serverMessage: String? = null) : ChannelPostCommentError()
    data class PostNotFound(val serverMessage: String? = null) : ChannelPostCommentError()
    data class ChannelNotFound(val serverMessage: String? = null) : ChannelPostCommentError()
    data class NotAChannel(val serverMessage: String? = null) : ChannelPostCommentError()
    data class RateLimited(val retryAfterSeconds: Long? = null, val serverMessage: String? = null) : ChannelPostCommentError()
    data class InvalidComment(val serverMessage: String? = null) : ChannelPostCommentError()
    data class Network(
        val statusCode: Int? = null,
        val message: String? = null,
        val cause: Throwable? = null,
    ) : ChannelPostCommentError()
}

sealed class ChannelPostCommentOutcome<out T> {
    data class Success<T>(val value: T) : ChannelPostCommentOutcome<T>()
    data class Failure(val error: ChannelPostCommentError) : ChannelPostCommentOutcome<Nothing>()
}

interface ChannelPostCommentApi {
    suspend fun listComments(
        token: String,
        channelId: String,
        postId: String,
        limit: Int = ChannelPostCommentApiClient.DEFAULT_LIMIT,
        before: Long? = null,
        beforeId: String? = null,
    ): ChannelPostCommentOutcome<ChannelPostCommentPage>

    suspend fun postComment(
        token: String,
        channelId: String,
        postId: String,
        text: String,
    ): ChannelPostCommentOutcome<CreatedChannelPostComment>
}

/**
 * Channel post comments REST client following [InlineQueryApiClient] conventions.
 * Uses [ApiService.executeForText] by default so authenticated requests get 401 refresh,
 * IO dispatch, and structured [ApiException] mapping without swallowing cancellations.
 */
class ChannelPostCommentApiClient(
    private val baseUrl: () -> String = { ApiConfig.BASE_URL },
    private val json: Json = DEFAULT_JSON,
    private val execute: suspend (Request) -> Result<String> = { req ->
        ApiService.executeForText(req, "channel_post_comments")
    },
) : ChannelPostCommentApi {

    override suspend fun listComments(
        token: String,
        channelId: String,
        postId: String,
        limit: Int,
        before: Long?,
        beforeId: String?,
    ): ChannelPostCommentOutcome<ChannelPostCommentPage> {
        val url = buildCommentsUrl(
            baseUrl = baseUrl(),
            channelId = channelId,
            postId = postId,
            limit = limit,
            before = before,
            beforeId = beforeId,
        ) ?: return ChannelPostCommentOutcome.Failure(ChannelPostCommentError.Network(message = "invalid comments url"))
        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        val body = try {
            execute(req).getOrElse { error ->
                if (error is CancellationException) throw error
                return ChannelPostCommentOutcome.Failure(mapFailure(error))
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            return ChannelPostCommentOutcome.Failure(mapFailure(error))
        }
        return try {
            val parsed = json.decodeFromString(ChannelPostCommentListResponse.serializer(), body)
            ChannelPostCommentOutcome.Success(
                ChannelPostCommentPage(
                    comments = parsed.comments.toList(),
                    hasMore = parsed.hasMore,
                )
            )
        } catch (error: SerializationException) {
            ChannelPostCommentOutcome.Failure(ChannelPostCommentError.Network(message = error.message, cause = error))
        }
    }

    override suspend fun postComment(
        token: String,
        channelId: String,
        postId: String,
        text: String,
    ): ChannelPostCommentOutcome<CreatedChannelPostComment> {
        val url = buildCommentsUrl(
            baseUrl = baseUrl(),
            channelId = channelId,
            postId = postId,
            limit = null,
            before = null,
            beforeId = null,
        ) ?: return ChannelPostCommentOutcome.Failure(ChannelPostCommentError.Network(message = "invalid comments url"))
        val payload = json.encodeToString(
            CreateChannelPostCommentRequest.serializer(),
            CreateChannelPostCommentRequest(text = text.trim()),
        )
        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .post(payload.toRequestBody(JSON_MEDIA))
            .build()
        val body = try {
            execute(req).getOrElse { error ->
                if (error is CancellationException) throw error
                return ChannelPostCommentOutcome.Failure(mapFailure(error))
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            return ChannelPostCommentOutcome.Failure(mapFailure(error))
        }
        return try {
            val parsed = json.decodeFromString(CreateChannelPostCommentResponse.serializer(), body)
            if (!parsed.ok || parsed.commentId.isBlank()) {
                ChannelPostCommentOutcome.Failure(
                    ChannelPostCommentError.Network(message = "unexpected create comment response")
                )
            } else {
                ChannelPostCommentOutcome.Success(
                    CreatedChannelPostComment(
                        commentId = parsed.commentId,
                        createdAt = parsed.createdAt,
                    )
                )
            }
        } catch (error: SerializationException) {
            ChannelPostCommentOutcome.Failure(ChannelPostCommentError.Network(message = error.message, cause = error))
        }
    }

    companion object {
        const val DEFAULT_LIMIT = 50
        const val MAX_LIMIT = 100
        const val MAX_COMMENT_LENGTH = 2000

        private val DEFAULT_JSON = Json { ignoreUnknownKeys = true }
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

        val default: ChannelPostCommentApiClient by lazy { ChannelPostCommentApiClient() }

        internal fun buildCommentsUrl(
            baseUrl: String,
            channelId: String,
            postId: String,
            limit: Int?,
            before: Long?,
            beforeId: String?,
        ): HttpUrl? {
            if (channelId.isBlank() || postId.isBlank()) return null
            val base = baseUrl.trimEnd('/').toHttpUrlOrNull() ?: return null
            val builder = base.newBuilder()
                .addPathSegment("api")
                .addPathSegment("channels")
                .addPathSegment(channelId)
                .addPathSegment("posts")
                .addPathSegment(postId)
                .addPathSegment("comments")
            if (limit != null) {
                builder.addQueryParameter("limit", limit.coerceIn(1, MAX_LIMIT).toString())
            }
            if (before != null) {
                builder.addQueryParameter("before", before.toString())
                if (!beforeId.isNullOrBlank()) {
                    builder.addQueryParameter("beforeId", beforeId)
                }
            }
            return builder.build()
        }

        internal fun mapFailure(error: Throwable): ChannelPostCommentError {
            if (error is ApiException && error.kind == ApiFailureKind.HTTP) {
                val msg = error.serverMessage
                return when (error.serverCode) {
                    "DISCUSSION_GROUP_NOT_BOUND" -> ChannelPostCommentError.DiscussionGroupNotBound(msg)
                    "DISCUSSION_GROUP_MEMBER_REQUIRED" -> ChannelPostCommentError.DiscussionGroupMemberRequired(msg)
                    "POST_NOT_FOUND" -> ChannelPostCommentError.PostNotFound(msg)
                    "CHANNEL_NOT_FOUND" -> ChannelPostCommentError.ChannelNotFound(msg)
                    "NOT_A_CHANNEL" -> ChannelPostCommentError.NotAChannel(msg)
                    "RATE_LIMITED" -> ChannelPostCommentError.RateLimited(error.retryAfterSeconds, msg)
                    "INVALID_COMMENT" -> ChannelPostCommentError.InvalidComment(msg)
                    else -> when (error.statusCode) {
                        400 -> ChannelPostCommentError.InvalidComment(msg)
                        403 -> ChannelPostCommentError.DiscussionGroupMemberRequired(msg)
                        404 -> ChannelPostCommentError.PostNotFound(msg)
                        409 -> ChannelPostCommentError.DiscussionGroupNotBound(msg)
                        429 -> ChannelPostCommentError.RateLimited(error.retryAfterSeconds, msg)
                        else -> ChannelPostCommentError.Network(error.statusCode, msg, error)
                    }
                }
            }
            return ChannelPostCommentError.Network(
                statusCode = (error as? ApiException)?.statusCode,
                message = error.message,
                cause = error,
            )
        }
    }
}
