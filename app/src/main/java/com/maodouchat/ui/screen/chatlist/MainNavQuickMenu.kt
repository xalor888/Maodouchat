package com.maodouchat.ui.screen.chatlist

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.GroupAdd
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.vibrancy
import com.maodouchat.R
import com.maodouchat.navigation.MainTab
import com.maodouchat.ui.theme.LocalLiquidGlassBackdrop
import com.maodouchat.ui.theme.LocalLiquidGlassBlur
import com.maodouchat.ui.theme.LocalLiquidGlassEnabled

internal enum class MainQuickTarget {
    GLOBAL_SEARCH,
    NOTIFICATIONS,
    SCAN,
    MY_QR,
    MOMENTS,
    ACCOUNT_SECURITY,
    GENERAL_SETTINGS,
    TAB_CONTACTS
}

private data class MainQuickActionItem(
    val labelRes: Int,
    val icon: ImageVector,
    val target: MainQuickTarget
)

@Composable
internal fun TabQuickMenuOverlay(
    quickMenuTab: Int?,
    onDismiss: () -> Unit,
    onAction: (MainQuickTarget) -> Unit
) {
    val actions = when (quickMenuTab) {
        MainTab.CHATS -> listOf(
            MainQuickActionItem(R.string.global_search_title, Icons.Outlined.Search, MainQuickTarget.GLOBAL_SEARCH),
            MainQuickActionItem(R.string.notif_center_title, Icons.Outlined.Notifications, MainQuickTarget.NOTIFICATIONS),
            MainQuickActionItem(R.string.explore_scan, Icons.Outlined.QrCodeScanner, MainQuickTarget.SCAN)
        )
        MainTab.CONTACTS -> listOf(
            MainQuickActionItem(R.string.contacts_add_contact, Icons.Outlined.GroupAdd, MainQuickTarget.TAB_CONTACTS),
            MainQuickActionItem(R.string.explore_scan, Icons.Outlined.QrCodeScanner, MainQuickTarget.SCAN),
            MainQuickActionItem(R.string.profile_my_qr, Icons.Outlined.QrCode2, MainQuickTarget.MY_QR)
        )
        MainTab.EXPLORE -> listOf(
            MainQuickActionItem(R.string.explore_moments, Icons.Outlined.Explore, MainQuickTarget.MOMENTS),
            MainQuickActionItem(R.string.explore_scan, Icons.Outlined.QrCodeScanner, MainQuickTarget.SCAN),
            MainQuickActionItem(R.string.profile_my_qr, Icons.Outlined.QrCode2, MainQuickTarget.MY_QR)
        )
        MainTab.SETTINGS -> listOf(
            MainQuickActionItem(R.string.settings_account_security, Icons.Outlined.Security, MainQuickTarget.ACCOUNT_SECURITY),
            MainQuickActionItem(R.string.settings_general, Icons.Outlined.Settings, MainQuickTarget.GENERAL_SETTINGS),
            MainQuickActionItem(R.string.profile_my_qr, Icons.Outlined.QrCode2, MainQuickTarget.MY_QR)
        )
        else -> emptyList()
    }

    val backdrop = if (LocalLiquidGlassEnabled.current) LocalLiquidGlassBackdrop.current else null
    val glassBlur = LocalLiquidGlassBlur.current
    val closeDesc = stringResource(R.string.common_close)

    AnimatedVisibility(
        visible = quickMenuTab != null && actions.isNotEmpty(),
        enter = fadeIn() + scaleIn(initialScale = 0.92f),
        exit = fadeOut() + scaleOut(targetScale = 0.92f)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.14f))
                .semantics { contentDescription = closeDesc }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss
                ),
            contentAlignment = Alignment.BottomCenter
        ) {
            val shape = RoundedCornerShape(24.dp)
            val surfaceBg = MaterialTheme.colorScheme.surfaceContainerHigh
            val glassModifier = if (backdrop != null) {
                val overlay = surfaceBg.copy(alpha = 0.78f)
                Modifier.drawBackdrop(
                    backdrop = backdrop,
                    shape = { shape },
                    effects = {
                        vibrancy()
                        blur(12.dp.toPx() * glassBlur)
                    },
                    onDrawSurface = { drawRect(overlay) }
                )
            } else {
                Modifier
            }
            Surface(
                modifier = Modifier
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(horizontal = 24.dp, vertical = 96.dp)
                    .widthIn(min = 220.dp, max = 300.dp)
                    .clip(shape)
                    .then(glassModifier),
                shape = shape,
                color = if (backdrop != null) Color.Transparent else surfaceBg,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                tonalElevation = 6.dp,
                shadowElevation = 12.dp
            ) {
                Column(modifier = Modifier.padding(vertical = 6.dp)) {
                    actions.forEachIndexed { index, item ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .clickable { onAction(item.target) }
                                .padding(horizontal = 18.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Icon(
                                imageVector = item.icon,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = stringResource(item.labelRes),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        if (index < actions.lastIndex) {
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 16.dp),
                                thickness = 0.5.dp,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                            )
                        }
                    }
                }
            }
        }
    }
}
