package com.maodouchat.ui.screen.chatlist

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Campaign
import androidx.compose.material.icons.outlined.History
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import com.maodouchat.R
import com.maodouchat.domain.groups.ChannelDiscoveryPolicy
import com.maodouchat.network.ApiConfig
import com.maodouchat.ui.component.mochi.MaodouButton
import com.maodouchat.ui.component.mochi.MaodouButtonStyle
import com.maodouchat.ui.component.mochi.MaodouDialog
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.util.RecentPublicChannels

@Composable
internal fun PublicChannelLookupDialog(
    onDismiss: () -> Unit,
    onOpenPublicChannel: (String) -> Unit,
    trustedBaseUrl: String = ApiConfig.BASE_URL,
) {
    val context = LocalContext.current
    var draft by remember { mutableStateOf("") }
    var recentHandles by remember { mutableStateOf(RecentPublicChannels.load(context)) }
    var submittedInvalid by remember { mutableStateOf(false) }

    fun submit(raw: String) {
        val resolved = ChannelDiscoveryPolicy.resolveLookupUsername(raw, trustedBaseUrl)
        if (resolved == null) {
            submittedInvalid = true
            return
        }
        recentHandles = RecentPublicChannels.push(context, resolved)
        onDismiss()
        onOpenPublicChannel(resolved)
    }

    PublicChannelLookupDialogContent(
        draft = draft,
        recentHandles = recentHandles,
        showValidationError = submittedInvalid || (draft.isNotBlank() && ChannelDiscoveryPolicy.resolveLookupUsername(draft, trustedBaseUrl) == null),
        trustedBaseUrl = trustedBaseUrl,
        onDraftChange = { nextValue ->
            draft = nextValue
            submittedInvalid = false
        },
        onSubmit = { submit(draft) },
        onSelectRecent = { handle -> submit(handle) },
        onClearRecents = {
            RecentPublicChannels.clear(context)
            recentHandles = emptyList()
        },
        onDismiss = onDismiss,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PublicChannelLookupDialogContent(
    draft: String,
    recentHandles: List<String>,
    showValidationError: Boolean,
    trustedBaseUrl: String,
    onDraftChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onSelectRecent: (String) -> Unit,
    onClearRecents: () -> Unit,
    onDismiss: () -> Unit,
) {
    val resolvedUsername = remember(draft, trustedBaseUrl) {
        ChannelDiscoveryPolicy.resolveLookupUsername(draft, trustedBaseUrl)
    }
    val canSubmit = resolvedUsername != null
    val invalidText = stringResource(R.string.channel_lookup_invalid)

    MaodouDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.channel_lookup_title),
        content = {
            Column(verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm)) {
                Text(
                    text = stringResource(R.string.channel_lookup_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = LocalChatPalette.current.textSecondary,
                )
                OutlinedTextField(
                    value = draft,
                    onValueChange = onDraftChange,
                    label = { Text(stringResource(R.string.channel_lookup_input_label)) },
                    placeholder = { Text(stringResource(R.string.channel_lookup_placeholder)) },
                    isError = showValidationError,
                    supportingText = if (showValidationError) {
                        { Text(invalidText) }
                    } else {
                        null
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Go,
                    ),
                    keyboardActions = KeyboardActions(
                        onGo = { if (canSubmit) onSubmit() },
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (recentHandles.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xs))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.channel_lookup_recent_title),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        TextButton(
                            onClick = onClearRecents,
                            modifier = Modifier.defaultMinSize(minHeight = MaodouDesign.Size.minTouchTarget),
                        ) {
                            Text(stringResource(R.string.channel_lookup_recent_clear))
                        }
                    }
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
                        verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.tight),
                    ) {
                        recentHandles.forEach { handle ->
                            AssistChip(
                                onClick = { onSelectRecent(handle) },
                                label = { Text("@$handle") },
                                leadingIcon = {
                                    Icon(
                                        Icons.Outlined.History,
                                        contentDescription = null,
                                        modifier = Modifier.size(MaodouDesign.Size.iconSmall),
                                    )
                                },
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            MaodouButton(
                onClick = onSubmit,
                enabled = canSubmit,
                style = MaodouButtonStyle.Filled,
            ) {
                Text(stringResource(R.string.channel_lookup_open_action))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(
                    stringResource(R.string.common_cancel),
                    color = LocalChatPalette.current.textSecondary,
                )
            }
        },
    )
}

@Composable
internal fun PublicChannelSearchShortcutRow(
    username: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = MaodouDesign.DesignShapes.pill,
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.52f),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.sm)
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = MaodouDesign.Size.minTouchTarget)
                .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.compact),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Outlined.Campaign,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(MaodouDesign.Size.iconCompact),
            )
            Spacer(modifier = Modifier.width(MaodouDesign.Spacing.md))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.channel_lookup_shortcut_title, username),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stringResource(R.string.channel_lookup_shortcut_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
