package com.maodouchat.ui.screen.chatdetail.group

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.maodouchat.R
import com.maodouchat.domain.groups.ChannelPublisherPolicy
import com.maodouchat.domain.groups.ChannelPublisherSettings
import com.maodouchat.domain.groups.GroupMemberUi
import com.maodouchat.ui.screen.chatdetail.rememberChannelPublisherSettings

private const val MAX_PUBLISHER_SEARCH_LENGTH = 64

@Composable
internal fun ChannelPublishersSection(
    chatId: String,
    members: List<GroupMemberUi>,
    myRole: String,
    isUpdating: Boolean,
    onPromotePublisher: (String) -> Unit,
    onDemotePublisher: (String) -> Unit,
    onSetTitle: (String, String) -> Unit,
) {
    val settingsState = rememberChannelPublisherSettings(channelId = chatId)
    val ownerUserId = settingsState.currentOwnerUserId()
    var showDialog by rememberSaveable(chatId) { mutableStateOf(false) }
    var searchQuery by rememberSaveable(chatId) { mutableStateOf("") }
    var titleTarget by remember(chatId) { mutableStateOf<GroupMemberUi?>(null) }
    var statusMessage by remember(chatId, ownerUserId) { mutableStateOf<String?>(null) }

    val savedMessage = stringResource(R.string.channel_publishers_signature_saved)
    val canToggleSignature = ChannelPublisherPolicy.canToggleSignMessages(myRole)
    val canManagePublishers = ChannelPublisherPolicy.canManagePublishers(myRole)
    val summaryRoster = remember(members) { ChannelPublisherPolicy.buildRoster(members) }
    val filteredRoster = remember(showDialog, summaryRoster, members, searchQuery) {
        if (!showDialog || searchQuery.isBlank()) {
            summaryRoster
        } else {
            ChannelPublisherPolicy.buildRoster(members, searchQuery)
        }
    }

    LaunchedEffect(canManagePublishers) {
        if (!canManagePublishers) {
            titleTarget = null
        }
    }

    fun updateSettings(next: ChannelPublisherSettings) {
        if (!canToggleSignature || next == settingsState.settings) return
        statusMessage = if (settingsState.update(next)) savedMessage else null
    }

    ChannelPublishersCard(
        roster = summaryRoster,
        settings = settingsState.settings,
        canToggleSignature = canToggleSignature,
        canManagePublishers = canManagePublishers,
        enabled = !isUpdating,
        statusMessage = statusMessage,
        onSignMessagesChange = { checked ->
            updateSettings(settingsState.settings.copy(signMessages = checked))
        },
        onIncludeTitleChange = { checked ->
            updateSettings(settingsState.settings.copy(includeCustomTitle = checked))
        },
        onManageClick = { showDialog = true },
    )

    if (showDialog) {
        ChannelPublishersDialog(
            roster = filteredRoster,
            query = searchQuery,
            canManagePublishers = canManagePublishers,
            isUpdating = isUpdating,
            onQueryChange = { searchQuery = it.take(MAX_PUBLISHER_SEARCH_LENGTH) },
            onPromotePublisher = onPromotePublisher,
            onDemotePublisher = onDemotePublisher,
            onEditTitle = { member -> titleTarget = member },
            onDismiss = {
                showDialog = false
                searchQuery = ""
            },
        )
    }

    if (canManagePublishers) {
        titleTarget?.let { target ->
            SetTitleDialog(
                member = target,
                onDismiss = { titleTarget = null },
                onSave = { nextTitle ->
                    titleTarget = null
                    onSetTitle(target.userId, nextTitle)
                },
            )
        }
    }
}
