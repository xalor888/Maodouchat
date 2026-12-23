package com.maodouchat.network.api

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * 频道 → 讨论群绑定查询（B8 手动分享入口的前置，Round 183 实测发现缺失）。
 *
 * 服务端已有 `GET /api/channels/{chatId}/discussion-group`（`ChannelDiscussionRoutes.kt:76`），
 * 返回 `{channelId, bound, groupId}`。本客户端只做**读取**：绑定/解绑的写入口在频道设置里另有实现，
 * 这里不重复。
 *
 * 语义约定（与调用方一起保证正确性）：
 * - 只有 `bound == true` 且 `groupId` 非空才认为**可分享**；其余一律视为「未绑定」；
 * - 任何网络/解析失败都返回 `Result.failure`，由调用方按「不显示分享入口」处理——
 *   **失败时宁可少一个按钮，也不要让用户点到一个必然失败的入口**。
 */
interface ChannelDiscussionApi {
    /** 查询频道绑定的讨论群；未绑定返回 [Binding.groupId] = null。 */
    suspend fun getBinding(token: String, channelId: String): Result<Binding>

    /** 已通过格式校验的绑定结果。 */
    data class Binding(
        val channelId: String,
        val groupId: String?,
    ) {
        val isBound: Boolean get() = !groupId.isNullOrBlank()
    }
}

/**
 * 生产实现：用 OkHttp 直接 GET（与 [ChannelPostCommentApiClient] 同一套 HTTP 栈），
 * 任何非 2xx、空 body、解析失败都返回 [Result.failure]，由调用方按「不显示分享入口」处理。
 */
class HttpChannelDiscussionApiClient(
    private val baseUrl: () -> String,
    private val clientProvider: () -> okhttp3.OkHttpClient,
) : ChannelDiscussionApi {
    override suspend fun getBinding(token: String, channelId: String): Result<ChannelDiscussionApi.Binding> {
        if (channelId.isBlank()) return Result.failure(IllegalArgumentException("blank channelId"))
        val base = baseUrl().trimEnd('/')
        if (base.isBlank()) return Result.failure(IllegalStateException("blank baseUrl"))
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val req = okhttp3.Request.Builder()
                    .url("$base/api/channels/$channelId/discussion-group")
                    .header("Authorization", "Bearer $token")
                    .get()
                    .build()
                clientProvider().newCall(req).execute().use { response ->
                    if (!response.isSuccessful) {
                        error("discussion binding http ${response.code}")
                    }
                    val body = response.body?.string().orEmpty()
                    parseChannelDiscussionBinding(body) ?: error("discussion binding parse failed")
                }
            }
        }
    }
}

/** 解析服务端响应体；对缺字段/类型不符一律判为解析失败（不猜测默认值）。 */
internal fun parseChannelDiscussionBinding(body: String): ChannelDiscussionApi.Binding? {
    val dto = runCatching {
        Json { ignoreUnknownKeys = true }.decodeFromString(ChannelDiscussionBindingDto.serializer(), body)
    }.getOrNull() ?: return null
    val channelId = dto.channelId?.takeIf { it.isNotBlank() } ?: return null
    val groupId = dto.groupId?.takeIf { it.isNotBlank() && dto.bound == true }
    return ChannelDiscussionApi.Binding(channelId = channelId, groupId = groupId)
}

@Serializable
internal data class ChannelDiscussionBindingDto(
    val channelId: String? = null,
    val bound: Boolean? = null,
    val groupId: String? = null,
)
