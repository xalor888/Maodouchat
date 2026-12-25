package com.maodouchat.network.api

import com.maodouchat.network.ApiConfig
import com.maodouchat.network.ApiService
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * 频道联邦关注（B1 客户端面）的三个端点。
 *
 * - `GET  /api/channels/{chatId}/federation-followers`：对端 → 我（谁订阅了本频道）
 * - `GET  /api/channels/{chatId}/federation-following`：我 → 对端（本频道关注了谁、对方接受了没）
 * - `POST /api/channels/{chatId}/federation-follow`：发起关注（body `{"actorUri":"https://…"}`）
 *
 * 都是频道主专属（403 `CHANNEL_OWNER_REQUIRED`）；频道未设 `@username` → 409 `CHANNEL_USERNAME_REQUIRED`；
 * 联邦开关关闭时 POST 回 503 `FEDERATION_DISABLED`。响应原样返回 JSON 文本，解析交给 [com.maodouchat.core.model.ChannelFederationPolicy]。
 */
internal object ApiFederationEndpoints {
    private suspend fun executeForText(request: Request, errorPrefix: String): Result<String> =
        ApiService.executeForText(request, errorPrefix)

    suspend fun listChannelFederationFollowers(token: String, chatId: String): Result<String> {
        val req = Request.Builder()
            .url("${ApiConfig.BASE_URL}/api/channels/$chatId/federation-followers")
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        return executeForText(req, "channel_federation_followers")
    }

    suspend fun listChannelFederationFollowing(token: String, chatId: String): Result<String> {
        val req = Request.Builder()
            .url("${ApiConfig.BASE_URL}/api/channels/$chatId/federation-following")
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        return executeForText(req, "channel_federation_following")
    }

    suspend fun followChannelRemoteActor(token: String, chatId: String, actorUri: String): Result<String> {
        val payload = org.json.JSONObject().put("actorUri", actorUri).toString()
        val req = Request.Builder()
            .url("${ApiConfig.BASE_URL}/api/channels/$chatId/federation-follow")
            .header("Authorization", "Bearer $token")
            .post(payload.toRequestBody("application/json".toMediaType()))
            .build()
        return executeForText(req, "channel_federation_follow")
    }
}
