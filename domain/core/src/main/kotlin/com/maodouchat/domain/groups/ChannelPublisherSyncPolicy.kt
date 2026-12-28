package com.maodouchat.domain.groups

import com.maodouchat.core.model.ApiException
import com.maodouchat.core.model.ChannelPublisherSettingsDto
import com.maodouchat.core.model.UpdateChannelPublisherSettingsRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

data class ChannelPublisherSyncEntry(
    val settings: ChannelPublisherSettings = ChannelPublisherSettings(),
    val syncedVersion: Long = 0L,
    val updatedAt: Long = 0L,
    val dirty: Boolean = false,
) {
    val isEphemeralDefault: Boolean
        get() = settings.isDefault && !dirty && syncedVersion <= 0L && updatedAt <= 0L
}

sealed interface ChannelPublisherReconcileDecision {
    data class Persist(val entry: ChannelPublisherSyncEntry) : ChannelPublisherReconcileDecision
    data class KeepAndPush(val entry: ChannelPublisherSyncEntry) : ChannelPublisherReconcileDecision
    data object Ignore : ChannelPublisherReconcileDecision
}

object ChannelPublisherSyncPolicy {
    const val ERROR_CODE_CONFLICT = "CHANNEL_PUBLISHER_SETTINGS_CONFLICT"
    const val ERROR_CODE_ROLE_REQUIRED = "CHANNEL_PUBLISHER_ROLE_REQUIRED"
    const val ERROR_CODE_NOT_MEMBER = "CHANNEL_NOT_MEMBER"
    const val ERROR_CODE_NOT_FOUND = "CHANNEL_NOT_FOUND"
    const val ERROR_CODE_NOT_A_CHANNEL = "NOT_A_CHANNEL"

    private val TERMINAL_PUSH_CODES = setOf(
        ERROR_CODE_ROLE_REQUIRED,
        ERROR_CODE_NOT_MEMBER,
        ERROR_CODE_NOT_FOUND,
        ERROR_CODE_NOT_A_CHANNEL,
    )

    fun toSettings(dto: ChannelPublisherSettingsDto): ChannelPublisherSettings =
        ChannelPublisherSettings(
            signMessages = dto.signMessages,
            includeCustomTitle = dto.includeCustomTitle,
        )

    fun toSyncEntry(dto: ChannelPublisherSettingsDto): ChannelPublisherSyncEntry =
        ChannelPublisherSyncEntry(
            settings = toSettings(dto),
            syncedVersion = dto.version.coerceAtLeast(0L),
            updatedAt = dto.updatedAt.coerceAtLeast(0L),
            dirty = false,
        )

    fun recordLocalChange(
        current: ChannelPublisherSyncEntry,
        next: ChannelPublisherSettings,
        nowMs: Long,
    ): ChannelPublisherSyncEntry {
        if (current.settings == next) return current
        if (next.isDefault && current.syncedVersion <= 0L) {
            return ChannelPublisherSyncEntry()
        }
        return current.copy(
            settings = next,
            updatedAt = maxOf(current.updatedAt, nowMs.coerceAtLeast(0L)),
            dirty = true,
        )
    }

    fun buildUpdateRequest(entry: ChannelPublisherSyncEntry): UpdateChannelPublisherSettingsRequest =
        UpdateChannelPublisherSettingsRequest(
            signMessages = entry.settings.signMessages,
            includeCustomTitle = entry.settings.includeCustomTitle,
            expectedVersion = entry.syncedVersion.coerceAtLeast(0L),
        )

    fun reconcileRemote(
        local: ChannelPublisherSyncEntry,
        remote: ChannelPublisherSettingsDto,
    ): ChannelPublisherReconcileDecision {
        val remoteEntry = toSyncEntry(remote)
        val localVersion = local.syncedVersion.coerceAtLeast(0L)
        return when {
            remoteEntry.syncedVersion < localVersion -> ChannelPublisherReconcileDecision.Ignore
            remoteEntry.syncedVersion == localVersion -> when {
                local.dirty && remoteEntry.settings != local.settings ->
                    ChannelPublisherReconcileDecision.KeepAndPush(local)
                local.dirty -> ChannelPublisherReconcileDecision.Persist(remoteEntry)
                local.settings != remoteEntry.settings ||
                    local.updatedAt != remoteEntry.updatedAt ||
                    local.syncedVersion != remoteEntry.syncedVersion ->
                    ChannelPublisherReconcileDecision.Persist(remoteEntry)
                else -> ChannelPublisherReconcileDecision.Ignore
            }
            else -> ChannelPublisherReconcileDecision.Persist(remoteEntry)
        }
    }

    fun shouldPullForEvent(
        local: ChannelPublisherSyncEntry,
        eventVersion: Long?,
    ): Boolean {
        if (local.dirty) return true
        if (eventVersion == null || eventVersion <= 0L) return true
        return eventVersion > local.syncedVersion.coerceAtLeast(0L)
    }

    fun parseEventVersion(payloadRef: String?): Long? =
        payloadRef?.trim()?.toLongOrNull()?.takeIf { it > 0L }

    fun isConflict(error: Throwable): Boolean {
        val api = error as? ApiException ?: return false
        return api.statusCode == 409 && api.serverCode == ERROR_CODE_CONFLICT
    }

    fun isTerminalPushFailure(error: Throwable): Boolean {
        val api = error as? ApiException ?: return false
        if (api.serverCode in TERMINAL_PUSH_CODES) return true
        return api.statusCode == 403 || api.statusCode == 404
    }
}

class ChannelPublisherSettingsSyncCoordinator(
    private val readLocal: (ownerUserId: String, channelId: String) -> ChannelPublisherSyncEntry,
    private val writeLocal: (ownerUserId: String, channelId: String, entry: ChannelPublisherSyncEntry) -> Unit,
    private val fetchRemote: suspend (ownerUserId: String, channelId: String) -> Result<ChannelPublisherSettingsDto>,
    private val pushRemote: suspend (ownerUserId: String, channelId: String, request: UpdateChannelPublisherSettingsRequest) -> Result<ChannelPublisherSettingsDto>,
    private val sessionMayContinue: (ownerUserId: String) -> Boolean,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    private class ChannelSyncSlot(
        val mutex: Mutex = Mutex(),
        val completedPulls: AtomicLong = AtomicLong(0L),
    )

    private val slots = ConcurrentHashMap<String, ChannelSyncSlot>()

    fun updateLocal(
        ownerUserId: String,
        channelId: String,
        next: ChannelPublisherSettings,
    ): ChannelPublisherSyncEntry? {
        val cleanOwner = ownerUserId.trim()
        val cleanChannel = channelId.trim()
        if (cleanOwner.isEmpty() || cleanChannel.isEmpty()) return null
        if (!sessionMayContinue(cleanOwner)) return null
        val current = readLocal(cleanOwner, cleanChannel)
        val updated = ChannelPublisherSyncPolicy.recordLocalChange(current, next, nowMs())
        if (updated != current) {
            writeLocal(cleanOwner, cleanChannel, updated)
        }
        return updated
    }

    suspend fun syncChannel(
        ownerUserId: String,
        channelId: String,
        eventVersion: Long? = null,
        forcePull: Boolean = false,
    ): ChannelPublisherSyncEntry? {
        val cleanOwner = ownerUserId.trim()
        val cleanChannel = channelId.trim()
        if (cleanOwner.isEmpty() || cleanChannel.isEmpty()) return null
        if (!sessionMayContinue(cleanOwner)) return null
        val slot = slotFor(cleanOwner, cleanChannel)
        val seenCompletedPulls = slot.completedPulls.get()
        return slot.mutex.withLock {
            if (!sessionMayContinue(cleanOwner)) return@withLock null
            val local = readLocal(cleanOwner, cleanChannel)
            if (!forcePull && eventVersion != null && !ChannelPublisherSyncPolicy.shouldPullForEvent(local, eventVersion)) {
                return@withLock local
            }
            if (!forcePull && eventVersion == null && !local.dirty && slot.completedPulls.get() > seenCompletedPulls) {
                return@withLock local
            }
            if (local.dirty && !forcePull && eventVersion == null) {
                return@withLock pushDirtyLocked(cleanOwner, cleanChannel, local)
            }
            val fetched = runCancellable { fetchRemote(cleanOwner, cleanChannel) }.getOrElse {
                return@withLock readIfStillActive(cleanOwner, cleanChannel)
            }
            if (!sessionMayContinue(cleanOwner)) return@withLock null
            val latestLocal = readLocal(cleanOwner, cleanChannel)
            when (val decision = ChannelPublisherSyncPolicy.reconcileRemote(latestLocal, fetched)) {
                is ChannelPublisherReconcileDecision.Persist -> {
                    writeLocal(cleanOwner, cleanChannel, decision.entry)
                    slot.completedPulls.incrementAndGet()
                    decision.entry
                }
                is ChannelPublisherReconcileDecision.KeepAndPush ->
                    pushDirtyLocked(cleanOwner, cleanChannel, decision.entry)
                ChannelPublisherReconcileDecision.Ignore -> {
                    slot.completedPulls.incrementAndGet()
                    latestLocal
                }
            }
        }
    }

    suspend fun pushPending(
        ownerUserId: String,
        channelId: String,
    ): ChannelPublisherSyncEntry? {
        val cleanOwner = ownerUserId.trim()
        val cleanChannel = channelId.trim()
        if (cleanOwner.isEmpty() || cleanChannel.isEmpty()) return null
        if (!sessionMayContinue(cleanOwner)) return null
        return slotFor(cleanOwner, cleanChannel).mutex.withLock {
            if (!sessionMayContinue(cleanOwner)) return@withLock null
            val local = readLocal(cleanOwner, cleanChannel)
            if (!local.dirty) return@withLock local
            pushDirtyLocked(cleanOwner, cleanChannel, local)
        }
    }

    private suspend fun pushDirtyLocked(
        ownerUserId: String,
        channelId: String,
        initial: ChannelPublisherSyncEntry,
    ): ChannelPublisherSyncEntry? {
        val request = ChannelPublisherSyncPolicy.buildUpdateRequest(initial)
        val pushResult = runCancellable { pushRemote(ownerUserId, channelId, request) }
        if (!sessionMayContinue(ownerUserId)) return null
        val pushed = pushResult.getOrNull()
        if (pushed != null) {
            val current = readLocal(ownerUserId, channelId)
            val synced = ChannelPublisherSyncPolicy.toSyncEntry(pushed)
            return if (current.settings != initial.settings && current.dirty) {
                val advanced = current.copy(
                    syncedVersion = maxOf(current.syncedVersion, synced.syncedVersion),
                    updatedAt = maxOf(current.updatedAt, synced.updatedAt),
                    dirty = true,
                )
                writeLocal(ownerUserId, channelId, advanced)
                advanced
            } else if (synced.syncedVersion >= current.syncedVersion) {
                writeLocal(ownerUserId, channelId, synced)
                synced
            } else {
                current
            }
        }
        val error = pushResult.exceptionOrNull() ?: return readIfStillActive(ownerUserId, channelId)
        val isTerminal = ChannelPublisherSyncPolicy.isTerminalPushFailure(error)
        val isConflict = !isTerminal && ChannelPublisherSyncPolicy.isConflict(error)
        if (isConflict || isTerminal) {
            val fetched = runCancellable { fetchRemote(ownerUserId, channelId) }.getOrNull()
            if (!sessionMayContinue(ownerUserId)) return null
            if (fetched != null) {
                val latest = readLocal(ownerUserId, channelId)
                val resolved = if (isTerminal) {
                    val serverEntry = ChannelPublisherSyncPolicy.toSyncEntry(fetched)
                    if (serverEntry.syncedVersion >= latest.syncedVersion) serverEntry else latest.copy(dirty = false)
                } else {
                    when (val decision = ChannelPublisherSyncPolicy.reconcileRemote(latest, fetched)) {
                        is ChannelPublisherReconcileDecision.Persist -> decision.entry
                        is ChannelPublisherReconcileDecision.KeepAndPush -> latest.copy(dirty = false)
                        ChannelPublisherReconcileDecision.Ignore -> latest
                    }
                }
                writeLocal(ownerUserId, channelId, resolved)
                return resolved
            }
            if (isTerminal) {
                val latest = readLocal(ownerUserId, channelId)
                val cleared = latest.copy(dirty = false)
                writeLocal(ownerUserId, channelId, cleared)
                return cleared
            }
        }
        return readIfStillActive(ownerUserId, channelId)
    }

    private fun readIfStillActive(ownerUserId: String, channelId: String): ChannelPublisherSyncEntry? =
        if (sessionMayContinue(ownerUserId)) readLocal(ownerUserId, channelId) else null

    private fun slotFor(ownerUserId: String, channelId: String): ChannelSyncSlot =
        slots.computeIfAbsent("${ownerUserId.length}:$ownerUserId:$channelId") { ChannelSyncSlot() }

    private suspend inline fun <T> runCancellable(block: () -> Result<T>): Result<T> =
        try {
            block()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Result.failure(failure)
        }
}
