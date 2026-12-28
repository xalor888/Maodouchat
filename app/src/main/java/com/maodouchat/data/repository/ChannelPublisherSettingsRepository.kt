package com.maodouchat.data.repository

import android.content.Context
import com.maodouchat.core.model.ChannelPublisherSettingsDto
import com.maodouchat.core.model.UpdateChannelPublisherSettingsRequest
import com.maodouchat.domain.groups.ChannelPublisherSettings
import com.maodouchat.domain.groups.ChannelPublisherSettingsSyncCoordinator
import com.maodouchat.domain.groups.ChannelPublisherSyncEntry
import com.maodouchat.network.api.ChannelPublisherSettingsApi
import com.maodouchat.network.api.HttpChannelPublisherSettingsApiClient
import com.maodouchat.security.BackgroundSessionGate
import com.maodouchat.session.CurrentSession
import com.maodouchat.util.ChannelPublisherPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

internal class ChannelPublisherSettingsRepository(
    private val readLocalEntry: (ownerUserId: String, channelId: String) -> ChannelPublisherSyncEntry,
    private val writeLocalEntry: (ownerUserId: String, channelId: String, entry: ChannelPublisherSyncEntry) -> Unit,
    private val fetchRemote: suspend (ownerUserId: String, channelId: String) -> Result<ChannelPublisherSettingsDto>,
    private val pushRemote: suspend (ownerUserId: String, channelId: String, request: UpdateChannelPublisherSettingsRequest) -> Result<ChannelPublisherSettingsDto>,
    private val ownerUserIdProvider: () -> String = { CurrentSession.ownerUserId() },
    private val sessionMayContinue: (ownerUserId: String) -> Boolean = { owner -> BackgroundSessionGate.mayContinue(owner) },
    private val backgroundScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    private val coordinator = ChannelPublisherSettingsSyncCoordinator(
        readLocal = readLocalEntry,
        writeLocal = writeLocalEntry,
        fetchRemote = fetchRemote,
        pushRemote = pushRemote,
        sessionMayContinue = sessionMayContinue,
        nowMs = nowMs,
    )

    fun currentOwnerUserId(): String = ownerUserIdProvider().trim()

    fun getLocalSettings(channelId: String): ChannelPublisherSettings {
        val owner = currentOwnerUserId()
        if (owner.isEmpty()) return ChannelPublisherSettings()
        return readLocalEntry(owner, channelId).settings
    }

    fun updateLocalAndSync(channelId: String, next: ChannelPublisherSettings): ChannelPublisherSettings {
        val owner = currentOwnerUserId()
        if (owner.isEmpty()) return next
        val saved = coordinator.updateLocal(owner, channelId, next) ?: return readLocalEntry(owner, channelId).settings
        if (saved.dirty) {
            backgroundScope.launch {
                coordinator.pushPending(owner, channelId)
            }
        }
        return saved.settings
    }

    suspend fun syncChannel(
        channelId: String,
        ownerUserId: String = currentOwnerUserId(),
        eventVersion: Long? = null,
        forcePull: Boolean = false,
    ): ChannelPublisherSettings? {
        val cleanOwner = ownerUserId.trim()
        if (cleanOwner.isEmpty()) return null
        return coordinator.syncChannel(
            ownerUserId = cleanOwner,
            channelId = channelId,
            eventVersion = eventVersion,
            forcePull = forcePull,
        )?.settings
    }

    suspend fun pushPending(
        channelId: String,
        ownerUserId: String = currentOwnerUserId(),
    ): ChannelPublisherSettings? =
        coordinator.pushPending(ownerUserId, channelId)?.settings
}

internal object ChannelPublisherSettingsSyncRuntime {
    @Volatile
    private var instance: ChannelPublisherSettingsRepository? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun get(
        context: Context,
        api: ChannelPublisherSettingsApi = HttpChannelPublisherSettingsApiClient(),
    ): ChannelPublisherSettingsRepository {
        instance?.let { return it }
        return synchronized(this) {
            instance ?: create(context.applicationContext, api).also { instance = it }
        }
    }

    private fun create(
        appContext: Context,
        api: ChannelPublisherSettingsApi,
    ): ChannelPublisherSettingsRepository = ChannelPublisherSettingsRepository(
        readLocalEntry = { ownerUserId, channelId ->
            ChannelPublisherPreferences.getSyncEntry(appContext, channelId, userId = ownerUserId)
        },
        writeLocalEntry = { ownerUserId, channelId, entry ->
            ChannelPublisherPreferences.setSyncEntry(appContext, channelId, entry, userId = ownerUserId)
        },
        fetchRemote = { ownerUserId, channelId ->
            val snapshot = CurrentSession.snapshot()
            if (!BackgroundSessionGate.mayContinue(ownerUserId, snapshot.token, snapshot.userId)) {
                return@ChannelPublisherSettingsRepository Result.failure(IllegalStateException("session changed"))
            }
            val token = snapshot.token?.takeIf { it.isNotBlank() }
                ?: return@ChannelPublisherSettingsRepository Result.failure(IllegalStateException("missing session token"))
            api.getSettings(token, channelId)
        },
        pushRemote = { ownerUserId, channelId, request ->
            val snapshot = CurrentSession.snapshot()
            if (!BackgroundSessionGate.mayContinue(ownerUserId, snapshot.token, snapshot.userId)) {
                return@ChannelPublisherSettingsRepository Result.failure(IllegalStateException("session changed"))
            }
            val token = snapshot.token?.takeIf { it.isNotBlank() }
                ?: return@ChannelPublisherSettingsRepository Result.failure(IllegalStateException("missing session token"))
            api.updateSettings(token, channelId, request)
        },
        ownerUserIdProvider = { CurrentSession.ownerUserId() },
        sessionMayContinue = { owner -> BackgroundSessionGate.mayContinue(owner) },
        backgroundScope = scope,
    )
}
