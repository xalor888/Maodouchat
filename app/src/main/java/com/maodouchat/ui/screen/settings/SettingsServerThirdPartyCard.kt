package com.maodouchat.ui.screen.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.ui.theme.LocalChatPalette
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.maodouchat.ui.theme.MaodouDesign

/** 第三方服务器身份卡，从 SettingsServer.kt 按簇搬出。 */

@Composable
internal fun ThirdPartyServerCard() {
    val info by com.maodouchat.network.ServerIdentity.current.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) {
        com.maodouchat.network.ServerIdentity.refresh()
    }
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = MaodouDesign.Spacing.lg)
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(MaodouDesign.Radius.md))
            .padding(MaodouDesign.Spacing.lg)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm)) {
            Icon(
                imageVector = Icons.Outlined.Cloud,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(MaodouDesign.Size.iconCompact)
            )
            Text(
                text = stringResource(R.string.settings_server_third_party_title),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = stringResource(R.string.settings_server_third_party_badge),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f), RoundedCornerShape(MaodouDesign.Radius.xs))
                    .padding(horizontal = MaodouDesign.Spacing.tight, vertical = MaodouDesign.Spacing.xxs)
            )
        }
        Spacer(modifier = Modifier.height(MaodouDesign.Spacing.tight))
        Text(
            text = stringResource(R.string.settings_server_third_party_desc),
            style = MaterialTheme.typography.bodySmall,
            color = LocalChatPalette.current.textSecondary
        )
        val serverInfo = info
        if (serverInfo != null) {
            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.compact))
            androidx.compose.material3.HorizontalDivider(thickness = MaodouDesign.Stroke.hairline, color = LocalChatPalette.current.divider)
            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.compact))
            Text(
                text = serverInfo.name,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            if (serverInfo.description.isNotBlank()) {
                Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xxs))
                Text(
                    text = serverInfo.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = LocalChatPalette.current.textSecondary
                )
            }
            if (serverInfo.version.isNotBlank()) {
                Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xxs))
                Text(
                    text = stringResource(R.string.settings_server_info_version, serverInfo.version),
                    style = MaterialTheme.typography.labelSmall,
                    color = LocalChatPalette.current.textHint
                )
            }
            if (serverInfo.announcement.isNotBlank()) {
                Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
                Text(
                    text = stringResource(R.string.settings_server_info_announcement),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xxs))
                Text(
                    text = serverInfo.announcement,
                    style = MaterialTheme.typography.bodySmall,
                    color = LocalChatPalette.current.textSecondary
                )
            }
        }
    }
}
