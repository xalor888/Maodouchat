package com.maodouchat.network.api

import com.maodouchat.network.ApiConfig
import com.maodouchat.network.ApiService
import com.maodouchat.domain.groups.ChannelSettingsPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URLEncoder

/**
 * 频道 → 讨论群绑定查询（B8 手动分享入口的前置，Round 183 实测发现缺失）。
 *
 * 对应服务端 `GET/PUT/DELETE /api/channels/{chatId}/discussion-group`（`ChannelDiscussionRoutes.kt`）。
 *
 * 语义约定（与调用方一起保证正确性）：
 * - 只有 `bound == true` 且 `groupId` 非空才认为**可分享**；其余一律视为「未绑定」；
 * - 查询失败返回 `Result.failure`，评论分享入口按「不显示」处理；
 * - 绑定/解绑保留原始 `ApiException`（含 `serverCode`）以便设置页映射本地化文案。
 */
interface ChannelDiscussionApi {
    /** 查询频道绑定的讨论群；未绑定返回 [Binding.groupId] = null。 */
    suspend fun getBinding(token: String, channelId: String): Result<Binding>

    /** 绑定或更换频道关联讨论群（仅频道主且须为目标群群主/管理员）。 */
    suspend fun bindBinding(token: String, channelId: String, groupId: String): Result<Binding> =
        Result.failure(UnsupportedOperationException("bindBinding not implemented"))

    /** 解除频道关联讨论群（仅频道主）。 */
    suspend fun unbindBinding(token: String, channelId: String): Result<Unit> =
        Result.failure(UnsupportedOperationException("unbindBinding not implemented"))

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
    private val baseUrl: () -> String = { ApiConfig.BASE_URL },
    /** 执行请求并返回响应体；**复用评论客户端的同一执行器**，不引入第二个 HTTP 入口。 */
    private val execute: suspend (okhttp3.Request) -> Result<String> = { req ->
        ApiService.executeForText(req, "channel_discussion")
    },
) : ChannelDiscussionApi {
    override suspend fun getBinding(token: String, channelId: String): Result<ChannelDiscussionApi.Binding> {
        if (channelId.isBlank()) return Result.failure(IllegalArgumentException("blank channelId"))
        val base = baseUrl().trimEnd('/')
        if (base.isBlank()) return Result.failure(IllegalStateException("blank baseUrl"))
        val encodedChannelId = URLEncoder.encode(channelId, Charsets.UTF_8.name())
        return withContext(Dispatchers.IO) {
            try {
                val req = okhttp3.Request.Builder()
                    .url("$base/api/channels/$encodedChannelId/discussion-group")
                    .header("Authorization", "Bearer $token")
                    .get()
                    .build()
                val body = execute(req).getOrThrow()
                val parsed = parseChannelDiscussionBinding(body) ?: error("discussion binding parse failed")
                Result.success(parsed)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Result.failure(failure)
            }
        }
    }

    override suspend fun bindBinding(
        token: String,
        channelId: String,
        groupId: String,
    ): Result<ChannelDiscussionApi.Binding> {
        if (channelId.isBlank()) return Result.failure(IllegalArgumentException("blank channelId"))
        if (groupId.isBlank()) return Result.failure(IllegalArgumentException("blank groupId"))
        val base = baseUrl().trimEnd('/')
        if (base.isBlank()) return Result.failure(IllegalStateException("blank baseUrl"))
        val encodedChannelId = URLEncoder.encode(channelId, Charsets.UTF_8.name())
        val payload = JSONObject().put("groupId", groupId.trim()).toString()
        return withContext(Dispatchers.IO) {
            try {
                val req = okhttp3.Request.Builder()
                    .url("$base/api/channels/$encodedChannelId/discussion-group")
                    .header("Authorization", "Bearer $token")
                    .put(payload.toRequestBody("application/json".toMediaType()))
                    .build()
                val body = execute(req).getOrThrow()
                val parsed = parseBoundDiscussionResponse(body) ?: error("discussion bind parse failed")
                Result.success(parsed)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Result.failure(failure)
            }
        }
    }

    override suspend fun unbindBinding(token: String, channelId: String): Result<Unit> {
        if (channelId.isBlank()) return Result.failure(IllegalArgumentException("blank channelId"))
        val base = baseUrl().trimEnd('/')
        if (base.isBlank()) return Result.failure(IllegalStateException("blank baseUrl"))
        val encodedChannelId = URLEncoder.encode(channelId, Charsets.UTF_8.name())
        return withContext(Dispatchers.IO) {
            try {
                val req = okhttp3.Request.Builder()
                    .url("$base/api/channels/$encodedChannelId/discussion-group")
                    .header("Authorization", "Bearer $token")
                    .delete()
                    .build()
                val body = execute(req).getOrThrow()
                if (!ChannelSettingsPolicy.parseDiscussionMutationOk(body)) {
                    error("discussion unbind parse failed")
                }
                Result.success(Unit)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Result.failure(failure)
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

internal fun parseBoundDiscussionResponse(body: String): ChannelDiscussionApi.Binding? {
    if (!ChannelSettingsPolicy.parseDiscussionMutationOk(body)) return null
    val obj = runCatching { JSONObject(body) }.getOrNull() ?: return null
    val channelId = if (obj.isNull("channelId")) "" else obj.optString("channelId").trim()
    val groupId = if (obj.isNull("groupId")) "" else obj.optString("groupId").trim()
    if (channelId.isEmpty() || groupId.isEmpty()) return null
    return ChannelDiscussionApi.Binding(channelId = channelId, groupId = groupId)
}

@Serializable
internal data class ChannelDiscussionBindingDto(
    val channelId: String? = null,
    val bound: Boolean? = null,
    val groupId: String? = null,
)
