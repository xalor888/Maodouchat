package com.maodouchat.feature.matrix.domain

import android.content.Context
import android.content.SharedPreferences

/**
 * Minimal session persistence for the first Matrix slice.
 *
 * The token is stored in a private SharedPreferences file. That is deliberately
 * the only persistence for this phase; it is not the same file as the existing
 * Maodouchat `TokenManager` store, so the two messaging stacks stay isolated.
 */
class MatrixSessionStore(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("maodouchat_matrix_session", Context.MODE_PRIVATE)

    fun save(session: MatrixSession) {
        prefs.edit()
            .putString(KEY_HOMESERVER, session.homeserverUrl)
            .putString(KEY_USER_ID, session.userId)
            .putString(KEY_DEVICE_ID, session.deviceId)
            .putString(KEY_ACCESS_TOKEN, session.accessToken)
            .putString(KEY_REFRESH_TOKEN, session.refreshToken)
            .apply()
    }

    fun load(): MatrixSession? {
        val homeserver = prefs.getString(KEY_HOMESERVER, null) ?: return null
        val userId = prefs.getString(KEY_USER_ID, null) ?: return null
        val deviceId = prefs.getString(KEY_DEVICE_ID, null) ?: return null
        val accessToken = prefs.getString(KEY_ACCESS_TOKEN, null) ?: return null
        return MatrixSession(
            homeserverUrl = homeserver,
            userId = userId,
            deviceId = deviceId,
            accessToken = accessToken,
            refreshToken = prefs.getString(KEY_REFRESH_TOKEN, null),
        )
    }

    fun clear() {
        prefs.edit().clear().apply()
    }

    fun saveSyncToken(token: String) {
        prefs.edit().putString(KEY_SYNC_TOKEN, token).apply()
    }

    fun loadSyncToken(): String? = prefs.getString(KEY_SYNC_TOKEN, null)

    private companion object {
        const val KEY_HOMESERVER = "homeserver"
        const val KEY_USER_ID = "user_id"
        const val KEY_DEVICE_ID = "device_id"
        const val KEY_ACCESS_TOKEN = "access_token"
        const val KEY_REFRESH_TOKEN = "refresh_token"
        const val KEY_SYNC_TOKEN = "sync_token"
    }
}
