package com.maodouchat.network.api

import com.maodouchat.core.network.SyncApi
import com.maodouchat.core.realtime.SyncAckRequest
import com.maodouchat.core.realtime.SyncAckResponse
import com.maodouchat.core.realtime.SyncPage
import com.maodouchat.network.ApiConfig
import com.maodouchat.network.ApiService
import kotlinx.serialization.KSerializer
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder

/**
 * [SyncApi] 的 OkHttp 实现，复用 [ApiService.send] 共享鉴权传输、401 自动刷新与错误映射。
 */
internal object SyncApiClient : SyncApi {
    private val json get() = ApiService.json
    private fun jsonBody(value: String) = value.toRequestBody(ApiService.JSON_MEDIA)
    private suspend fun <T> send(request: Request, serializer: KSerializer<T>): Result<T> =
        ApiService.send(request, serializer)

    internal fun buildFetchRequest(
        baseUrl: String,
        token: String,
        since: Long,
        limit: Int,
        conversationId: String? = null,
    ): Request {
        val normalizedBase = baseUrl.trimEnd('/')
        val safeSince = since.coerceAtLeast(0L)
        val safeLimit = limit.coerceIn(1, SyncApi.MAX_LIMIT)
        val conversationQuery = conversationId
            ?.takeIf { it.isNotBlank() }
            ?.let { "&conversationId=${URLEncoder.encode(it, Charsets.UTF_8.name())}" }
            .orEmpty()
        return Request.Builder()
            .url("$normalizedBase/api/v2/sync?since=$safeSince&limit=$safeLimit$conversationQuery")
            .addHeader("Authorization", "Bearer $token")
            .get()
            .build()
    }

    internal fun buildAckRequest(
        baseUrl: String,
        token: String,
        pts: Long,
    ): Request {
        val normalizedBase = baseUrl.trimEnd('/')
        val safePts = pts.coerceAtLeast(0L)
        val body = json.encodeToString(
            SyncAckRequest.serializer(),
            SyncAckRequest(pts = safePts),
        )
        return Request.Builder()
            .url("$normalizedBase/api/v2/sync/ack")
            .addHeader("Authorization", "Bearer $token")
            .post(jsonBody(body))
            .build()
    }

    override suspend fun fetchSync(
        token: String,
        since: Long,
        limit: Int,
        conversationId: String?,
    ): Result<SyncPage> = send(
        buildFetchRequest(ApiConfig.BASE_URL, token, since, limit, conversationId),
        SyncPage.serializer(),
    )

    override suspend fun ackSync(
        token: String,
        pts: Long,
    ): Result<SyncAckResponse> = send(
        buildAckRequest(ApiConfig.BASE_URL, token, pts),
        SyncAckResponse.serializer(),
    )
}
