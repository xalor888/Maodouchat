package com.maodouchat.feature.matrix.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Local copy of the Maodouchat design tokens used by the Matrix slice.
 *
 * The source of truth is `com.maodouchat.ui.theme.MaodouDesign` in `:app`.
 * This module cannot depend on `:app` (app depends on features), so the values
 * the Matrix screens use are restated here; keep them in sync when the shared
 * tokens change.
 */
internal object MatrixDesign {
    object Spacing {
        val xs: Dp = 4.dp
        val sm: Dp = 8.dp
        val md: Dp = 12.dp
        val lg: Dp = 16.dp
        val xl: Dp = 24.dp
        val xxl: Dp = 32.dp
        val screenHorizontal: Dp = 16.dp
    }

    object Radius {
        val control: Dp = 12.dp
        val card: Dp = 16.dp
    }

    object Size {
        val primaryButtonHeight: Dp = 56.dp
        val buttonHeight: Dp = 48.dp
        val minTouchTarget: Dp = 48.dp
        val iconMedium: Dp = 24.dp
        val chatListAvatar: Dp = 56.dp
        val chatRowStart: Dp = 11.dp
        val chatRowEnd: Dp = 15.dp
        val chatAvatarGap: Dp = 16.dp
    }

    object Shapes {
        val control: RoundedCornerShape = RoundedCornerShape(Radius.control)
        val card: RoundedCornerShape = RoundedCornerShape(Radius.card)
    }
}
