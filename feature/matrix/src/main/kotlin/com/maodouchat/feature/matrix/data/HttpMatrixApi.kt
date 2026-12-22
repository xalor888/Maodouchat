package com.maodouchat.feature.matrix.data

import com.maodouchat.feature.matrix.domain.MatrixLoginResult
import com.maodouchat.feature.matrix.domain.MatrixMessage
import com.maodouchat.feature.matrix.domain.MatrixMessagePage
import com.maodouchat.feature.matrix.domain.MatrixRoomSummary
import com.maodouchat.feature.matrix.domain.MatrixSession
import com.maodouchat.feature.matrix.domain.normalizeHomeserverUrl
import java.io.IOException
import java.net.URLEncoder
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

/**
 * Thin Matrix Client-Server API client used by the first slice.
 *
 * It intentionally implements the five verbs the phase needs (login, initial
 * `/sync`, incremental `/sync?since=`, room list projection and message send)
 * rather than pulling the whole Rust SDK into the UI layer. Keeping this
 * transport small also lets the protocol be unit-tested with MockWebServer.
 */
class HttpMatrixApi(
    private val client: OkHttpClient = defaultClient(),
) {

    suspend fun login(homeserverUrl: String, username: String, password: String): MatrixLoginResult =
        withContext(Dispatchers.IO) {
            val base = normalizeHomeserverUrl(homeserverUrl)
                ?: return@withContext MatrixLoginResult.Failure("Homeserver URL is invalid")
            val payload = JSONObject()
                .put("type", "m.login.password")
                .put(
                    "identifier",
                    JSONObject().put("type", "m.id.user").put("user", username),
                )
                .put("password", password)
                .put("initial_device_display_name", "Maodouchat Matrix")
            runCatching {
                val response = post("$base/_matrix/client/v3/login", payload.toString(), token = null)
                val obj = JSONObject(response)
                val accessToken = obj.optString("access_token")
                val userId = obj.optString("user_id")
                val deviceId = obj.optString("device_id")
                if (accessToken.isBlank() || userId.isBlank()) {
                    error("Login response missing access_token or user_id")
                }
                MatrixSession(
                    homeserverUrl = base,
                    userId = userId,
                    deviceId = deviceId,
                    accessToken = accessToken,
                    refreshToken = obj.optString("refresh_token").takeIf(String::isNotBlank),
                )
            }.fold(
                onSuccess = { MatrixLoginResult.Success(it) },
                onFailure = { MatrixLoginResult.Failure(it.message ?: "Login failed", it) },
            )
        }

    /**
     * One `/sync` call. Pass the previous `next_batch` to receive only the delta.
     * Returns the parsed rooms plus the new sync token.
     */
    suspend fun sync(
        session: MatrixSession,
        since: String?,
        timeoutMs: Long = 0,
    ): SyncResult = withContext(Dispatchers.IO) {
        val query = buildString {
            append("?timeout=").append(timeoutMs)
            if (!since.isNullOrBlank()) append("&since=").append(since)
        }
        val response = get("${session.homeserverUrl}/_matrix/client/v3/sync$query", session.accessToken)
        val obj = JSONObject(response)
        val nextBatch = obj.optString("next_batch")
        val rooms = parseRooms(obj.optJSONObject("rooms"))
        SyncResult(nextBatch = nextBatch, rooms = rooms)
    }

    suspend fun sendTextMessage(
        session: MatrixSession,
        roomId: String,
        body: String,
        transactionId: String = UUID.randomUUID().toString(),
    ): MatrixMessage = withContext(Dispatchers.IO) {
        val payload = JSONObject().put("msgtype", "m.text").put("body", body)
        val encodedRoomId = encodePathSegment(roomId)
        val encodedTxnId = encodePathSegment(transactionId)
        val response = put(
            url = "${session.homeserverUrl}/_matrix/client/v3/rooms/$encodedRoomId/send/m.room.message/$encodedTxnId",
            token = session.accessToken,
            body = payload.toString(),
        )
        val eventId = JSONObject(response).optString("event_id")
        check(eventId.isNotBlank()) { "Send response missing event_id" }
        MatrixMessage(
            eventId = eventId,
            roomId = roomId,
            senderId = session.userId,
            senderName = null,
            body = body,
            timestamp = System.currentTimeMillis(),
            isOwn = true,
        )
    }

/** Reads the most recent messages of a room, newest first, then reverses to chronological order. */
    suspend fun fetchMessages(
        session: MatrixSession,
        roomId: String,
        limit: Int = 50,
): List<MatrixMessage> = fetchMessagesPage(session, roomId, from = null, limit = limit).messages

/**
 * One page of room history for the HTTP fallback.
 *
 * `dir=b` walks backwards from the newest event. Pass the previous page's
 * `end` token as [from] to go further back; [MatrixMessagePage.nextFrom] is
 * `null` once the server no longer returns an `end` token. Messages are
 * returned in chronological order. A malformed body yields an empty final page
 * instead of crashing the fallback.
 */
suspend fun fetchMessagesPage(
    session: MatrixSession,
    roomId: String,
    from: String? = null,
    limit: Int = 50,
): MatrixMessagePage = withContext(Dispatchers.IO) {
        val encodedRoomId = encodePathSegment(roomId)
    val query = buildString {
        append("?dir=b&limit=").append(limit.coerceAtLeast(1))
        if (!from.isNullOrBlank()) {
            append("&from=").append(URLEncoder.encode(from, "UTF-8"))
        }
    }
        val response = get(
        "${session.homeserverUrl}/_matrix/client/v3/rooms/$encodedRoomId/messages$query",
            session.accessToken,
        )
    val obj = runCatching { JSONObject(response) }.getOrNull()
        ?: return@withContext MatrixMessagePage(emptyList(), null)
    val chunk = obj.optJSONArray("chunk")
        ?: return@withContext MatrixMessagePage(emptyList(), null)
    val messages = buildList {
            for (i in 0 until chunk.length()) {
                val event = chunk.optJSONObject(i) ?: continue
                if (event.optString("type") != "m.room.message") continue
                val content = event.optJSONObject("content") ?: continue
                val body = content.optString("body")
                if (body.isBlank()) continue
                add(
                    MatrixMessage(
                        eventId = event.optString("event_id"),
                        roomId = event.optString("room_id").takeIf(String::isNotBlank) ?: roomId,
                        senderId = event.optString("sender"),
                        senderName = content.optString("displayname").takeIf(String::isNotBlank),
                        body = body,
                        timestamp = event.optLong("origin_server_ts"),
                        isOwn = event.optString("sender") == session.userId,
                    ),
                )
            }
        }.reversed()
    MatrixMessagePage(
        messages = messages,
        nextFrom = obj.optString("end").takeIf(String::isNotBlank),
    )
    }

    suspend fun logout(session: MatrixSession) {
        withContext(Dispatchers.IO) {
            @Suppress("UNUSED_VARIABLE")
            val ignored = runCatching {
                post("${session.homeserverUrl}/_matrix/client/v3/logout", "{}", session.accessToken)
            }
            Unit
        }
    }

    private fun parseRooms(roomsObject: JSONObject?): List<MatrixRoomSummary> {
        if (roomsObject == null) return emptyList()
        val joined = roomsObject.optJSONObject("join") ?: return emptyList()
        return joined.keys().asSequence().mapNotNull { roomId ->
            val room = joined.optJSONObject(roomId) ?: return@mapNotNull null
            val stateEvents = room.optJSONObject("state")?.optJSONArray("events")
            var name: String? = null
            var canonicalAlias: String? = null
            val alternativeAliases = mutableListOf<String>()
            var topic: String? = null
            var avatarUrl: String? = null
            var isEncrypted = false
            val timelineEvents = room.optJSONObject("timeline")?.optJSONArray("events")
            // Dendrite (and some other servers) put the initial room state in
            // timeline.events on the first sync instead of state.events, so
            // both collections must be inspected for state events.
            val allEvents = buildList {
                for (i in 0 until (stateEvents?.length() ?: 0)) {
                    stateEvents?.optJSONObject(i)?.let(::add)
                }
                for (i in 0 until (timelineEvents?.length() ?: 0)) {
                    timelineEvents?.optJSONObject(i)?.let(::add)
                }
            }
            for (event in allEvents) {
                when (event.optString("type")) {
                    "m.room.name" -> name = event.optJSONObject("content")?.optString("name")
                    "m.room.canonical_alias" -> {
                        val content = event.optJSONObject("content")
                        canonicalAlias = content?.optString("alias")?.takeIf(String::isNotBlank)
                        val aliases = content?.optJSONArray("alt_aliases")
                        for (aliasIndex in 0 until (aliases?.length() ?: 0)) {
                            aliases?.optString(aliasIndex)
                                ?.takeIf(String::isNotBlank)
                                ?.let(alternativeAliases::add)
                        }
                    }
                    "m.room.topic" -> topic = event.optJSONObject("content")?.optString("topic")
                    "m.room.avatar" -> avatarUrl = event.optJSONObject("content")?.optString("url")
                    "m.room.encryption" -> isEncrypted = true
                }
            }
            var lastBody: String? = null
            var lastTimestamp: Long? = null
            if (timelineEvents != null) {
                for (i in timelineEvents.length() - 1 downTo 0) {
                    val event = timelineEvents.optJSONObject(i) ?: continue
                    if (event.optString("type") == "m.room.message") {
                        lastBody = event.optJSONObject("content")?.optString("body")
                        lastTimestamp = event.optLong("origin_server_ts").takeIf { it > 0 }
                        break
                    }
                }
            }
            val unread = room.optJSONObject("unread_notifications")?.optLong("notification_count") ?: 0L
            MatrixRoomSummary(
                roomId = roomId,
                name = name?.takeIf(String::isNotBlank) ?: roomId,
                canonicalAlias = canonicalAlias,
                alternativeAliases = alternativeAliases.distinct(),
                topic = topic?.takeIf(String::isNotBlank),
                avatarUrl = avatarUrl?.takeIf(String::isNotBlank),
                lastMessage = lastBody,
                lastMessageTimestamp = lastTimestamp,
                unreadCount = unread,
                isEncrypted = isEncrypted,
            )
        }.toList()
    }

    private suspend fun get(url: String, token: String): String {
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        return execute(request)
    }

    private suspend fun post(url: String, body: String, token: String?): String {
        val requestBuilder = Request.Builder()
            .url(url)
            .post(body.toRequestBody(JSON_MEDIA_TYPE))
        if (token != null) requestBuilder.header("Authorization", "Bearer $token")
        return execute(requestBuilder.build())
    }

    private suspend fun put(url: String, token: String, body: String): String {
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .put(body.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        return execute(request)
    }

    private suspend fun execute(request: Request): String = withContext(Dispatchers.IO) {
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val message = runCatching {
                    JSONObject(body).optString("error").takeIf(String::isNotBlank)
                }.getOrNull()
                throw IOException("Matrix API ${response.code}: ${message ?: body.take(200)}")
            }
            body
        }
    }

    private fun encodePathSegment(value: String): String =
        java.net.URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    data class SyncResult(
        val nextBatch: String,
        val rooms: List<MatrixRoomSummary>,
    )

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(java.time.Duration.ofSeconds(20))
            .readTimeout(java.time.Duration.ofSeconds(60))
            .build()
    }
}
