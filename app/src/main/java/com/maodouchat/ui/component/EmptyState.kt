package com.maodouchat.ui.component

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.SearchOff
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.maodouchat.core.model.EmptyStateType
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.ui.theme.LocalMotionSettings

@Composable
fun EmptyState(
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    title: String,
    subtitle: String? = null,
    actionText: String? = null,
    onAction: (() -> Unit)? = null,
    secondaryActionText: String? = null,
    onSecondaryAction: (() -> Unit)? = null,
    type: EmptyStateType = EmptyStateType.GENERIC
) {
    val motion = LocalMotionSettings.current
    var animPlayed by remember { mutableStateOf(!motion.animationsEnabled) }
    LaunchedEffect(Unit) { animPlayed = true }

    val resolvedIcon = icon ?: when (type) {
        EmptyStateType.CHAT_LIST -> Icons.Outlined.ChatBubbleOutline
        EmptyStateType.SEARCH -> Icons.Outlined.SearchOff
        EmptyStateType.CONTACTS -> Icons.Outlined.Inbox
        EmptyStateType.MOMENTS -> Icons.Outlined.Inbox
        EmptyStateType.NETWORK_ERROR -> Icons.Outlined.WifiOff
        EmptyStateType.GENERIC -> Icons.Outlined.ErrorOutline
    }

    // Start visible on frame 0 (never alpha = 0f) to prevent blank empty states inside LazyColumn
    val iconScale by animateFloatAsState(
        targetValue = if (animPlayed) 1f else 0.94f,
        animationSpec = if (motion.animationsEnabled) {
            motion.springSpec(dampingRatio = 0.72f, stiffness = 360f)
        } else {
            snap()
        },
        label = "emptyStateIconScale"
    )

    BoxWithConstraints(
        modifier = modifier,
        contentAlignment = Alignment.Center
    ) {
        val sizingModifier = if (constraints.hasBoundedHeight) {
            Modifier
                .fillMaxSize()
                .padding(horizontal = MaodouDesign.Spacing.xxl, vertical = MaodouDesign.Spacing.xl)
        } else {
            Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 260.dp)
                .padding(horizontal = MaodouDesign.Spacing.xl, vertical = MaodouDesign.Spacing.xxl)
        }

        Box(
            modifier = sizingModifier,
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(96.dp)
                        .graphicsLayer {
                            scaleX = iconScale
                            scaleY = iconScale
                        }
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.30f))
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        border = BorderStroke(
                            1.dp,
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                        ),
                        tonalElevation = MaodouDesign.Elevation.card,
                        modifier = Modifier.size(72.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = resolvedIcon,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(34.dp)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(18.dp))

                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center
                )

                if (subtitle != null) {
                    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.tight))
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }

                if (actionText != null && onAction != null) {
                    Spacer(modifier = Modifier.height(18.dp))
                    if (secondaryActionText != null && onSecondaryAction != null) {
                        Row(
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Button(
                                onClick = onAction,
                                modifier = Modifier.defaultMinSize(minHeight = MaodouDesign.Size.buttonHeight)
                            ) {
                                Text(actionText)
                            }
                            Spacer(modifier = Modifier.width(MaodouDesign.Spacing.compact))
                            OutlinedButton(
                                onClick = onSecondaryAction,
                                modifier = Modifier.defaultMinSize(minHeight = MaodouDesign.Size.minTouchTarget)
                            ) {
                                Text(secondaryActionText)
                            }
                        }
                    } else {
                        FilledTonalButton(
                            onClick = onAction,
                            modifier = Modifier.defaultMinSize(minHeight = MaodouDesign.Size.expressionCell)
                        ) {
                            Text(actionText)
                        }
                    }
                }
            }
        }
    }
}
