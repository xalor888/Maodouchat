package com.maodouchat.feature.matrix.domain

import android.content.Context
import android.util.Log
import org.json.JSONObject

/**
 * Matrix session persistence.
 *
 * The access token is encrypted with an AES-GCM key held by Android Keystore
 * and stored as a single `session_v2` blob. Legacy phase-1/2 plaintext keys are
 * read once, re-encrypted, then removed; a corrupt blob or a rotated Keystore
 * key falls back to the legacy keys (or returns null) instead of crashing.
 */
class MatrixSessionStore internal constructor(
    private val store: MatrixKeyValueStore,
    private val cipher: MatrixSessionCipher,
) {

    constructor(context: Context) : this(
        store = SharedPreferencesKeyValueStore(
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
        ),
        cipher = AndroidKeystoreSessionCipher(),
    )

    fun save(session: MatrixSession): Boolean = runCatching {
        val encrypted = cipher.encrypt(encode(session))
        store.putString(KEY_ENCRYPTED_SESSION, encrypted)
        LEGACY_KEYS.forEach(store::remove)
        true
    }.onFailure {
        runCatching { Log.w(TAG, "encrypting Matrix session failed", it) }
    }.getOrDefault(false)

    fun load(): MatrixSession? {
        store.getString(KEY_ENCRYPTED_SESSION)?.let { encrypted ->
            val plaintext = cipher.decrypt(encrypted)
            if (plaintext != null) {
                decode(plaintext)?.let { return it }
            }
            runCatching { Log.w(TAG, "encrypted Matrix session is unreadable; trying legacy keys") }
        }
        val legacy = loadLegacy() ?: return null
        save(legacy)
        return legacy
    }

    fun clear() {
        store.clear()
    }

    fun saveSyncToken(token: String) {
        store.putString(KEY_SYNC_TOKEN, token)
    }

    fun loadSyncToken(): String? = store.getString(KEY_SYNC_TOKEN)

    private fun loadLegacy(): MatrixSession? {
        val homeserver = store.getString(KEY_HOMESERVER) ?: return null
        val userId = store.getString(KEY_USER_ID) ?: return null
        val deviceId = store.getString(KEY_DEVICE_ID) ?: return null
        val accessToken = store.getString(KEY_ACCESS_TOKEN) ?: return null
        return MatrixSession(
            homeserverUrl = homeserver,
            userId = userId,
            deviceId = deviceId,
            accessToken = accessToken,
            refreshToken = store.getString(KEY_REFRESH_TOKEN),
        )
    }

    private fun encode(session: MatrixSession): String = JSONObject()
        .put("homeserver", session.homeserverUrl)
        .put("user_id", session.userId)
        .put("device_id", session.deviceId)
        .put("access_token", session.accessToken)
        .put("refresh_token", session.refreshToken)
        .toString()

    private fun decode(json: String): MatrixSession? = runCatching {
        val obj = JSONObject(json)
        val homeserver = obj.optString("homeserver")
        val userId = obj.optString("user_id")
        val deviceId = obj.optString("device_id")
        val accessToken = obj.optString("access_token")
        if (homeserver.isBlank() || userId.isBlank() || deviceId.isBlank() || accessToken.isBlank()) {
            return null
        }
        MatrixSession(
            homeserverUrl = homeserver,
            userId = userId,
            deviceId = deviceId,
            accessToken = accessToken,
            refreshToken = obj.optString("refresh_token").takeIf(String::isNotBlank),
        )
    }.getOrNull()

    companion object {
        private const val TAG = "MatrixSessionStore"
        private const val PREFS_NAME = "maodouchat_matrix_session"
        private const val KEY_ENCRYPTED_SESSION = "session_v2"
        private const val KEY_SYNC_TOKEN = "sync_token"

        private const val KEY_HOMESERVER = "homeserver"
        private const val KEY_USER_ID = "user_id"
        private const val KEY_DEVICE_ID = "device_id"
        private const val KEY_ACCESS_TOKEN = "access_token"
        private const val KEY_REFRESH_TOKEN = "refresh_token"

        private val LEGACY_KEYS = listOf(
            KEY_HOMESERVER,
            KEY_USER_ID,
            KEY_DEVICE_ID,
            KEY_ACCESS_TOKEN,
            KEY_REFRESH_TOKEN,
        )
    }
}
