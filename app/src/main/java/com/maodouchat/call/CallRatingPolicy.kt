package com.maodouchat.call

import com.maodouchat.domain.calls.CallState
import org.json.JSONArray
import org.json.JSONObject

enum class CallRatingIssue(val key: String) {
    AUDIO("audio"),
    ECHO("echo"),
    VIDEO("video"),
    NETWORK("network");

    companion object {
        fun fromKey(raw: String): CallRatingIssue? = entries.firstOrNull { it.key == raw }
    }
}

data class CallRatingRecord(
    val key: String,
    val peerId: String,
    val peerName: String,
    val isVideo: Boolean,
    val stars: Int,
    val issues: List<String> = emptyList(),
    val durationSeconds: Int,
    val ratedAt: Long,
)

object CallRatingPolicy {
    const val MIN_STARS = 1
    const val MAX_STARS = 5
    const val MAX_STORED_RECORDS = 100
    const val DEFAULT_DISMISS_DELAY_MS = 800L
    const val RATING_IDLE_DISMISS_DELAY_MS = 8_000L
    const val RATING_SUBMITTED_DISMISS_DELAY_MS = 1_200L

    private const val KEY_RECORD_ID = "key"
    private const val KEY_PEER_ID = "peerId"
    private const val KEY_PEER_NAME = "peerName"
    private const val KEY_IS_VIDEO = "isVideo"
    private const val KEY_STARS = "stars"
    private const val KEY_ISSUES = "issues"
    private const val KEY_DURATION_SECONDS = "durationSeconds"
    private const val KEY_RATED_AT = "ratedAt"

    fun parseDurationSeconds(duration: String): Int {
        val trimmed = duration.trim()
        if (trimmed.isEmpty()) return 0
        val parts = trimmed.split(":")
        if (parts.size !in 2..3) return 0
        val values = parts.map { part ->
            if (part.isEmpty() || !part.all(Char::isDigit)) return 0
            part.toIntOrNull() ?: return 0
        }
        return when (values.size) {
            2 -> values[0] * 60 + values[1]
            3 -> values[0] * 3600 + values[1] * 60 + values[2]
            else -> 0
        }.coerceAtLeast(0)
    }

    fun shouldPrompt(
        callState: CallState,
        duration: String,
        errorMessage: String?,
    ): Boolean =
        callState == CallState.DISCONNECTED &&
            errorMessage.isNullOrBlank() &&
            parseDurationSeconds(duration) > 0

    fun shouldStayForRatingOnHangUp(
        callState: CallState,
        duration: String,
        errorMessage: String?,
    ): Boolean =
        callState == CallState.CONNECTED &&
            errorMessage.isNullOrBlank() &&
            parseDurationSeconds(duration) > 0

    fun availableIssues(isVideo: Boolean): List<CallRatingIssue> =
        if (isVideo) {
            CallRatingIssue.entries
        } else {
            CallRatingIssue.entries.filter { it != CallRatingIssue.VIDEO }
        }

    fun sanitizeRating(stars: Int): Int? =
        stars.takeIf { it in MIN_STARS..MAX_STARS }

    fun sanitizeIssues(
        rawKeys: Collection<String>,
        stars: Int,
        isVideo: Boolean,
    ): List<String> {
        if (stars !in MIN_STARS..MAX_STARS || stars == MAX_STARS) return emptyList()
        val allowed = availableIssues(isVideo).map { it.key }.toSet()
        val requested = rawKeys.map { it.trim() }.filter { it in allowed }.toSet()
        return availableIssues(isVideo)
            .map { it.key }
            .filter { it in requested }
    }

    fun resolveKey(callId: String, peerId: String, endedAt: Long): String {
        val cleanCallId = callId.trim()
        if (cleanCallId.isNotEmpty()) return cleanCallId
        val cleanPeerId = peerId.trim().ifEmpty { "call" }
        return "$cleanPeerId:$endedAt"
    }

    fun autoDismissDelayMs(
        showRating: Boolean,
        interacted: Boolean,
        submitted: Boolean,
    ): Long? = when {
        !showRating -> DEFAULT_DISMISS_DELAY_MS
        submitted -> RATING_SUBMITTED_DISMISS_DELAY_MS
        interacted -> null
        else -> RATING_IDLE_DISMISS_DELAY_MS
    }

    fun upsertRecord(
        existing: List<CallRatingRecord>,
        record: CallRatingRecord,
        maxEntries: Int = MAX_STORED_RECORDS,
    ): List<CallRatingRecord> {
        val cleanStars = sanitizeRating(record.stars) ?: return existing
        val cleanKey = record.key.trim()
        if (cleanKey.isEmpty()) return existing
        val normalized = record.copy(
            key = cleanKey,
            stars = cleanStars,
            issues = sanitizeIssues(record.issues, cleanStars, record.isVideo),
            durationSeconds = record.durationSeconds.coerceAtLeast(0),
        )
        val cap = maxEntries.coerceAtLeast(1)
        return (listOf(normalized) + existing.filterNot { it.key == cleanKey })
            .sortedByDescending { it.ratedAt }
            .take(cap)
    }

    fun encodeRecords(records: List<CallRatingRecord>): String {
        val array = JSONArray()
        records.forEach { record ->
            val stars = sanitizeRating(record.stars) ?: return@forEach
            val key = record.key.trim()
            if (key.isEmpty()) return@forEach
            val issuesArray = JSONArray()
            sanitizeIssues(record.issues, stars, record.isVideo).forEach(issuesArray::put)
            val item = JSONObject()
                .put(KEY_RECORD_ID, key)
                .put(KEY_PEER_ID, record.peerId)
                .put(KEY_PEER_NAME, record.peerName)
                .put(KEY_IS_VIDEO, record.isVideo)
                .put(KEY_STARS, stars)
                .put(KEY_ISSUES, issuesArray)
                .put(KEY_DURATION_SECONDS, record.durationSeconds.coerceAtLeast(0))
                .put(KEY_RATED_AT, record.ratedAt)
            array.put(item)
        }
        return array.toString()
    }

    fun decodeRecords(raw: String?): List<CallRatingRecord> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val key = item.optString(KEY_RECORD_ID, "").trim()
                    if (key.isEmpty() || key == "null") continue
                    val stars = sanitizeRating(item.optInt(KEY_STARS, 0)) ?: continue
                    val isVideo = item.optBoolean(KEY_IS_VIDEO, false)
                    val rawIssues = mutableListOf<String>()
                    val issuesArray = item.optJSONArray(KEY_ISSUES)
                    if (issuesArray != null) {
                        for (issueIndex in 0 until issuesArray.length()) {
                            rawIssues += issuesArray.optString(issueIndex, "")
                        }
                    }
                    add(
                        CallRatingRecord(
                            key = key,
                            peerId = item.optString(KEY_PEER_ID, ""),
                            peerName = item.optString(KEY_PEER_NAME, ""),
                            isVideo = isVideo,
                            stars = stars,
                            issues = sanitizeIssues(rawIssues, stars, isVideo),
                            durationSeconds = item.optInt(KEY_DURATION_SECONDS, 0).coerceAtLeast(0),
                            ratedAt = item.optLong(KEY_RATED_AT, 0L),
                        )
                    )
                }
            }.sortedByDescending { it.ratedAt }.take(MAX_STORED_RECORDS)
        }.getOrDefault(emptyList())
    }
}
