package com.maodouchat.ui.theme.tokens

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import com.maodouchat.ui.theme.Background
import com.maodouchat.ui.theme.Error
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.ui.theme.MaodouDimens
import com.maodouchat.ui.theme.OnlineGreen
import com.maodouchat.ui.theme.Primary
import com.maodouchat.ui.theme.Surface
import com.maodouchat.ui.theme.TextPrimary
import com.maodouchat.ui.theme.TextSecondary
import com.maodouchat.ui.theme.UnreadRed

/**
 * Unified semantic design tokens across the Maodouchat application.
 * Delegates spacing, shape, and elevation tokens to [MaodouDesign].
 */
object MaodouDesignTokens {

    object Spacing {
        val ScreenPadding: Dp = MaodouDimens.ScreenPadding
        val SectionGap: Dp = MaodouDimens.SectionGap
        val ItemGap: Dp = MaodouDimens.ItemGap
        val SmallGap: Dp = MaodouDimens.SmallGap
        val TinyGap: Dp = MaodouDimens.TinyGap
    }

    object Shapes {
        val Card: Shape = MaodouDesign.DesignShapes.card
        val Control: Shape = MaodouDesign.DesignShapes.control
        val Small: Shape = MaodouDesign.DesignShapes.small
        val Large: Shape = MaodouDesign.DesignShapes.large
        val Full: Shape = MaodouDesign.DesignShapes.full
    }

    object Elevation {
        val None: Dp = MaodouDesign.Elevation.none
        val Low: Dp = MaodouDesign.Elevation.card
        val Medium: Dp = MaodouDesign.Elevation.floating
        val High: Dp = MaodouDesign.Elevation.dialog
    }

    object Semantics {
        val PrimaryColor: Color = Primary
        val BackgroundColor: Color = Background
        val SurfaceColor: Color = Surface
        val PrimaryText: Color = TextPrimary
        val SecondaryText: Color = TextSecondary
        val ErrorColor: Color = Error
        val SuccessColor: Color = OnlineGreen
        val BadgeColor: Color = UnreadRed
    }
}
