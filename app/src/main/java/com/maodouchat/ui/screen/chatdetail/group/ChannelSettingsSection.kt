package com.maodouchat.ui.screen.chatdetail.group

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.maodouchat.R
import com.maodouchat.domain.groups.ChannelDiscussionErrorKind
import com.maodouchat.domain.groups.ChannelUsernameErrorKind
import com.maodouchat.ui.theme.MaodouDesign
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@Composable
internal fun Modifier.channelSettingsCard(): Modifier = this
    .groupSettingsSurface(isTop = true, isBottom = true)
    .padding(
        horizontal = MaodouDesign.Group.itemHorizontal,
        vertical = MaodouDesign.Group.itemVertical,
    )

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ChannelSettingsActionRow(
    modifier: Modifier = Modifier,
    content: @Composable FlowRowScope.() -> Unit,
) {
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs),
        verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xxs),
        content = content,
    )
}

@Composable
internal fun ChannelSettingsStatusFeedback(
    statusMessage: String?,
    errorMessage: String?,
) {
    statusMessage?.let { msg ->
        Text(
            text = msg,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
    errorMessage?.let { msg ->
        Text(
            text = msg,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

@Stable
internal class ChannelSettingsActionState {
    var isBusy by mutableStateOf(false)
        private set
    var statusMessage by mutableStateOf<String?>(null)
    var errorMessage by mutableStateOf<String?>(null)

    fun clearMessages() {
        statusMessage = null
        errorMessage = null
    }

    fun showStatus(message: String) {
        statusMessage = message
        errorMessage = null
    }

    fun showError(message: String) {
        errorMessage = message
        statusMessage = null
    }

    fun <T> launch(
        scope: CoroutineScope,
        block: suspend () -> Result<T>,
        onSuccess: (T) -> Unit,
        onFailure: (Throwable) -> Unit,
    ) {
        if (isBusy) return
        isBusy = true
        clearMessages()
        scope.launch {
            try {
                runCancellableResult(block)
                    .onSuccess(onSuccess)
                    .onFailure(onFailure)
            } finally {
                isBusy = false
            }
        }
    }
}

internal suspend fun <T> runCancellableResult(block: suspend () -> Result<T>): Result<T> = try {
    block()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (failure: Exception) {
    Result.failure(failure)
}

@StringRes
internal fun ChannelUsernameErrorKind.messageRes(): Int = when (this) {
    ChannelUsernameErrorKind.INVALID -> R.string.channel_username_invalid
    ChannelUsernameErrorKind.CHANNELS_DISABLED -> R.string.channel_username_disabled
    ChannelUsernameErrorKind.TAKEN -> R.string.channel_username_taken
    ChannelUsernameErrorKind.PERMISSION_DENIED -> R.string.channel_username_permission_denied
    ChannelUsernameErrorKind.NOT_MEMBER -> R.string.channel_username_not_member
    ChannelUsernameErrorKind.NOT_FOUND -> R.string.channel_username_not_found
    ChannelUsernameErrorKind.NETWORK -> R.string.channel_username_network_error
    ChannelUsernameErrorKind.UNKNOWN -> R.string.channel_username_save_failed
}

@StringRes
internal fun ChannelDiscussionErrorKind.messageRes(): Int = when (this) {
    ChannelDiscussionErrorKind.CHANNEL_NOT_FOUND -> R.string.channel_discussion_error_channel_not_found
    ChannelDiscussionErrorKind.NOT_A_CHANNEL -> R.string.channel_discussion_error_not_channel
    ChannelDiscussionErrorKind.OWNER_REQUIRED -> R.string.channel_discussion_error_owner_required
    ChannelDiscussionErrorKind.GROUP_NOT_FOUND -> R.string.channel_discussion_error_group_not_found
    ChannelDiscussionErrorKind.INVALID_GROUP -> R.string.channel_discussion_error_invalid_group
    ChannelDiscussionErrorKind.GROUP_ADMIN_REQUIRED -> R.string.channel_discussion_error_group_admin_required
    ChannelDiscussionErrorKind.NETWORK -> R.string.channel_discussion_error_network
    ChannelDiscussionErrorKind.UNKNOWN -> R.string.channel_discussion_error_failed
}
