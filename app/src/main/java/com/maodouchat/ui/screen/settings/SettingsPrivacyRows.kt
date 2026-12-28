package com.maodouchat.ui.screen.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import com.maodouchat.R
import com.maodouchat.core.model.UserDto
import com.maodouchat.ui.component.Avatar
import com.maodouchat.ui.component.AvatarSize
import com.maodouchat.ui.component.mochi.MaodouButton
import com.maodouchat.ui.component.mochi.MaodouButtonStyle
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign

@Composable
internal fun PrivacyDialogSaveButton(
    isSaving: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    MaodouButton(
        onClick = onClick,
        enabled = enabled,
        style = MaodouButtonStyle.Filled,
    ) {
        if (isSaving) {
            CircularProgressIndicator(
                modifier = Modifier.size(MaodouDesign.Size.iconDense),
                strokeWidth = MaodouDesign.Stroke.emphasis,
                color = MaterialTheme.colorScheme.onPrimary,
            )
        } else {
            Text(stringResource(R.string.common_save))
        }
    }
}

@Composable
internal fun PrivacyDialogLoadingRow(message: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(
            modifier = Modifier.size(MaodouDesign.Size.iconDense),
            strokeWidth = MaodouDesign.Stroke.emphasis,
            color = MaterialTheme.colorScheme.primary,
        )
        Spacer(modifier = Modifier.width(MaodouDesign.Spacing.sm))
        Text(
            text = message,
            color = LocalChatPalette.current.textSecondary,
        )
    }
}

@Composable
internal fun PrivacyDialogRow(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    trailing: @Composable () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = MaodouDesign.Size.minTouchTarget)
            .then(modifier),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = LocalChatPalette.current.textSecondary,
            )
        }
        Spacer(Modifier.width(MaodouDesign.Spacing.sm))
        trailing()
    }
}

@Composable
internal fun PrivacyUserIdentityRow(
    user: UserDto,
    subtitle: String?,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.fillMaxWidth(),
    ) {
        Avatar(
            name = user.name,
            avatarUrl = user.avatar,
            size = AvatarSize.SM,
            isOnline = user.isOnline,
        )
        Spacer(modifier = Modifier.width(MaodouDesign.Spacing.compact))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = user.name.ifBlank { user.id },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = LocalChatPalette.current.textHint,
                )
            }
        }
        trailing?.invoke()
    }
}
