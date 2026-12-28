package com.maodouchat.ui.screen.chatdetail

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.maodouchat.R
import com.maodouchat.data.repository.ChannelPublisherSettingsRepository
import com.maodouchat.data.repository.ChannelPublisherSettingsSyncRuntime
import com.maodouchat.domain.groups.ChannelPublishCapability
import com.maodouchat.domain.groups.ChannelPublisherPolicy
import com.maodouchat.domain.groups.ChannelPublisherRole
import com.maodouchat.domain.groups.ChannelPublisherSettings
import com.maodouchat.util.ChannelPublisherPreferences
import com.maodouchat.util.ChannelPublisherSettingsChange
import kotlinx.coroutines.flow.Flow

@StringRes
internal fun ChannelPublisherRole.roleLabelRes(): Int? = when (this) {
    ChannelPublisherRole.OWNER -> R.string.group_detail_role_owner
    ChannelPublisherRole.ADMIN -> R.string.group_detail_role_admin
    ChannelPublisherRole.SUBSCRIBER -> null
}

@StringRes
internal fun ChannelPublishCapability.capabilityLabelRes(): Int = when (this) {
    ChannelPublishCapability.SERVER_ENFORCED_OWNER -> R.string.channel_publishers_capability_owner
    ChannelPublishCapability.SERVER_ENFORCED_ADMIN -> R.string.channel_publishers_capability_admin
    ChannelPublishCapability.READ_ONLY -> R.string.channel_publishers_subscribers_group
}

internal fun shouldRefreshChannelPublisherSettings(
    activeUserId: String,
    channelId: String?,
    change: ChannelPublisherSettingsChange,
): Boolean {
    val cleanActiveUserId = activeUserId.trim()
    val cleanChannelId = channelId?.trim().orEmpty()
    if (cleanActiveUserId.isEmpty() || cleanChannelId.isEmpty()) return false
    return change.userId == cleanActiveUserId &&
        (change.channelId == null || change.channelId == cleanChannelId)
}

internal fun resolveChannelPostSignature(
    isChannel: Boolean,
    signMessages: Boolean,
    includeCustomTitle: Boolean,
    authorName: String?,
    authorRole: String?,
    resolveRoleLabel: (Int) -> String,
): String? {
    if (
        !ChannelPublisherPolicy.shouldShowPostSignature(
            isChannel = isChannel,
            signMessages = signMessages,
            authorName = authorName,
        )
    ) {
        return null
    }
    val authorRoleLabel = if (includeCustomTitle) {
        ChannelPublisherPolicy.roleOf(authorRole).roleLabelRes()?.let(resolveRoleLabel)
    } else {
        null
    }
    return ChannelPublisherPolicy.formatPostSignature(
        authorName = authorName,
        authorTitle = authorRoleLabel,
        includeCustomTitle = includeCustomTitle,
    )
}

@Stable
internal class ChannelPublisherSettingsState(
    initialSettings: ChannelPublisherSettings,
    private val channelId: String?,
    private val repository: ChannelPublisherSettingsRepository?,
) {
    var settings by mutableStateOf(initialSettings)
        private set

    fun currentOwnerUserId(): String = repository?.currentOwnerUserId().orEmpty()

    fun refreshLocal() {
        val targetChannelId = channelId ?: return
        val activeRepository = repository ?: return
        val local = activeRepository.getLocalSettings(targetChannelId)
        if (settings != local) {
            settings = local
        }
    }

    suspend fun syncRemote() {
        val targetChannelId = channelId ?: return
        val activeRepository = repository ?: return
        activeRepository.syncChannel(targetChannelId)?.let { synced ->
            if (settings != synced) {
                settings = synced
            }
        }
    }

    fun update(next: ChannelPublisherSettings): Boolean {
        val targetChannelId = channelId ?: return false
        val activeRepository = repository ?: return false
        if (activeRepository.currentOwnerUserId().isEmpty()) return false
        if (settings == next) return false
        val saved = activeRepository.updateLocalAndSync(targetChannelId, next)
        settings = saved
        return saved == next
    }
}

@Composable
internal fun rememberChannelPublisherSettings(
    channelId: String?,
    repository: ChannelPublisherSettingsRepository? = null,
    changes: Flow<ChannelPublisherSettingsChange> = ChannelPublisherPreferences.changes,
): ChannelPublisherSettingsState {
    val cleanChannelId = channelId?.trim()?.takeIf { it.isNotEmpty() }
    val context = LocalContext.current
    val resolvedRepository = remember(context, cleanChannelId, repository) {
        if (cleanChannelId == null) null
        else repository ?: ChannelPublisherSettingsSyncRuntime.get(context)
    }
    val ownerUserId = resolvedRepository?.currentOwnerUserId().orEmpty()
    val state = remember(resolvedRepository, cleanChannelId, ownerUserId) {
        ChannelPublisherSettingsState(
            initialSettings = if (resolvedRepository != null && cleanChannelId != null) {
                resolvedRepository.getLocalSettings(cleanChannelId)
            } else {
                ChannelPublisherSettings()
            },
            channelId = cleanChannelId,
            repository = resolvedRepository,
        )
    }
    val lifecycleOwner = LocalLifecycleOwner.current

    LaunchedEffect(state, cleanChannelId) {
        if (cleanChannelId != null) {
            state.syncRemote()
        }
    }
    LaunchedEffect(state, cleanChannelId, changes) {
        if (cleanChannelId == null) return@LaunchedEffect
        changes.collect { change ->
            if (
                shouldRefreshChannelPublisherSettings(
                    activeUserId = state.currentOwnerUserId(),
                    channelId = cleanChannelId,
                    change = change,
                )
            ) {
                state.refreshLocal()
            }
        }
    }
    DisposableEffect(lifecycleOwner, state, cleanChannelId) {
        if (cleanChannelId == null) {
            return@DisposableEffect onDispose {}
        }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                state.refreshLocal()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    return state
}
