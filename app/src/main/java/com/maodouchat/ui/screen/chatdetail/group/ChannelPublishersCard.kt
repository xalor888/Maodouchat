package com.maodouchat.ui.screen.chatdetail.group

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AdminPanelSettings
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import com.maodouchat.R
import com.maodouchat.domain.groups.ChannelPublisherPolicy
import com.maodouchat.domain.groups.ChannelPublisherRole
import com.maodouchat.domain.groups.ChannelPublisherRoster
import com.maodouchat.domain.groups.ChannelPublisherSettings
import com.maodouchat.ui.screen.chatdetail.roleLabelRes
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ChannelPublishersCard(
    roster: ChannelPublisherRoster,
    settings: ChannelPublisherSettings,
    canToggleSignature: Boolean,
    canManagePublishers: Boolean,
    enabled: Boolean,
    statusMessage: String?,
    onSignMessagesChange: (Boolean) -> Unit,
    onIncludeTitleChange: (Boolean) -> Unit,
    onManageClick: () -> Unit,
) {
    val previewText = if (settings.signMessages) {
        val sampleName = roster.owner?.member?.displayName?.takeIf { it.isNotBlank() }
            ?: stringResource(R.string.channel_publishers_signature_sample_name)
        val sampleRole = if (roster.owner != null) {
            ChannelPublisherRole.OWNER
        } else {
            ChannelPublisherRole.ADMIN
        }
        val sampleTitle = sampleRole.roleLabelRes()?.let { stringResource(it) }
        ChannelPublisherPolicy.formatPostSignature(
            authorName = sampleName,
            authorTitle = sampleTitle,
            includeCustomTitle = settings.includeCustomTitle,
        )
    } else {
        null
    }

    Column(
        modifier = Modifier.channelSettingsCard(),
        verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(
                imageVector = Icons.Outlined.AdminPanelSettings,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(MaodouDesign.Size.iconDense),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xxs),
            ) {
                Text(
                    text = stringResource(R.string.channel_publishers_card_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
                    verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xxs),
                ) {
                    Text(
                        text = pluralStringResource(
                            R.plurals.channel_publishers_admin_count,
                            roster.adminCount,
                            roster.adminCount,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = LocalChatPalette.current.textSecondary,
                    )
                    Text(
                        text = pluralStringResource(
                            R.plurals.channel_publishers_subscriber_count,
                            roster.subscriberCount,
                            roster.subscriberCount,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = LocalChatPalette.current.textSecondary,
                    )
                }
            }
            Button(
                onClick = onManageClick,
                enabled = enabled,
            ) {
                Text(stringResource(R.string.channel_publishers_manage_action))
            }
        }
        Text(
            text = stringResource(R.string.channel_publishers_summary_owner_and_admins),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        PublisherToggleRow(
            title = stringResource(R.string.channel_publishers_sign_messages_title),
            subtitle = stringResource(R.string.channel_publishers_sign_messages_subtitle),
            titleStyle = MaterialTheme.typography.bodyLarge,
            checked = settings.signMessages,
            enabled = canToggleSignature,
            onCheckedChange = onSignMessagesChange,
        )
        if (settings.signMessages) {
            PublisherToggleRow(
                title = stringResource(R.string.channel_publishers_include_title_title),
                subtitle = stringResource(R.string.channel_publishers_include_title_subtitle),
                titleStyle = MaterialTheme.typography.bodyMedium,
                checked = settings.includeCustomTitle,
                enabled = canToggleSignature,
                onCheckedChange = onIncludeTitleChange,
            )
            previewText?.let { text ->
                PublisherSignaturePreviewRow(previewText = text)
            }
        }
        if (!canManagePublishers) {
            Text(
                text = stringResource(R.string.channel_publishers_owner_only_manage_hint),
                style = MaterialTheme.typography.labelSmall,
                color = LocalChatPalette.current.textHint,
            )
        }
        Text(
            text = stringResource(R.string.channel_publishers_server_admission_note),
            style = MaterialTheme.typography.labelSmall,
            color = LocalChatPalette.current.textHint,
        )
        ChannelSettingsStatusFeedback(
            statusMessage = statusMessage,
            errorMessage = null,
        )
    }
}

@Composable
private fun PublisherToggleRow(
    title: String,
    subtitle: String,
    titleStyle: TextStyle,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xxs),
        ) {
            Text(
                text = title,
                style = titleStyle,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = LocalChatPalette.current.textSecondary,
            )
        }
        Spacer(modifier = Modifier.width(MaodouDesign.Spacing.sm))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
        )
    }
}

@Composable
private fun PublisherSignaturePreviewRow(previewText: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs),
    ) {
        Icon(
            imageVector = Icons.Outlined.Edit,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(MaodouDesign.Size.bubbleMetaIcon),
        )
        Text(
            text = stringResource(R.string.channel_publishers_signature_preview, previewText),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
