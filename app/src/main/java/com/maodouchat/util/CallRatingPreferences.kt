package com.maodouchat.util

import android.content.Context
import androidx.core.content.edit
import com.maodouchat.call.CallRatingPolicy
import com.maodouchat.call.CallRatingRecord

/**
 * Per-account local storage for post-call ratings.
 *
 * Stored strictly on device without uploading plaintext call feedback metadata.
 */
object CallRatingPreferences {
    private const val PREFS_NAME = "call_rating_prefs"

    fun load(context: Context): List<CallRatingRecord> {
        val userId = currentUserId(context) ?: return emptyList()
        val raw = userScopedPrefs(context, PREFS_NAME).getString(userKey(userId), null)
            ?: return emptyList()
        return CallRatingPolicy.decodeRecords(raw)
    }

    fun loadStarsByKey(context: Context): Map<String, Int> =
        load(context).associate { it.key to it.stars }

    @Synchronized
    fun save(context: Context, record: CallRatingRecord): Boolean {
        val userId = currentUserId(context) ?: return false
        if (CallRatingPolicy.sanitizeRating(record.stars) == null) return false
        if (record.key.isBlank()) return false
        val prefs = userScopedPrefs(context, PREFS_NAME)
        val existing = CallRatingPolicy.decodeRecords(prefs.getString(userKey(userId), null))
        val updated = CallRatingPolicy.upsertRecord(existing, record)
        prefs.edit { putString(userKey(userId), CallRatingPolicy.encodeRecords(updated)) }
        return true
    }

    @Synchronized
    fun remove(context: Context, key: String): Boolean {
        val cleanKey = key.trim()
        if (cleanKey.isEmpty()) return false
        val userId = currentUserId(context) ?: return false
        val prefs = userScopedPrefs(context, PREFS_NAME)
        val existing = CallRatingPolicy.decodeRecords(prefs.getString(userKey(userId), null))
        val updated = existing.filterNot { it.key == cleanKey }
        if (updated.size == existing.size) return false
        prefs.edit {
            if (updated.isEmpty()) {
                remove(userKey(userId))
            } else {
                putString(userKey(userId), CallRatingPolicy.encodeRecords(updated))
            }
        }
        return true
    }

    fun clear(context: Context) {
        val userId = currentUserId(context) ?: return
        clearForUser(context, userId)
    }

    fun clearForUser(context: Context, userId: String) {
        if (userId.isBlank()) return
        userScopedPrefs(context, PREFS_NAME).edit { remove(userKey(userId)) }
    }

    private fun userKey(userId: String): String = "u_${userId.length}_${userId}_ratings"
}
