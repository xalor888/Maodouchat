package com.maodouchat.ui.theme

import androidx.compose.ui.unit.Dp

/** Legacy dimension facade delegating to [MaodouDesign] for backward compatibility. */
object MaodouDimens {
    val ScreenPadding: Dp get() = MaodouDesign.Spacing.screenHorizontal
    val SectionGap: Dp get() = MaodouDesign.Spacing.xl
    val ItemGap: Dp get() = MaodouDesign.Spacing.itemGap
    val SmallGap: Dp get() = MaodouDesign.Spacing.smallGap
    val TinyGap: Dp get() = MaodouDesign.Spacing.tinyGap

    val CardRadius: Dp get() = MaodouDesign.Radius.card
    val ControlRadius: Dp get() = MaodouDesign.Radius.control
    val SmallRadius: Dp get() = MaodouDesign.Radius.sm

    val TopBarHeight: Dp get() = MaodouDesign.Size.topBarHeight
    val BottomBarHeight: Dp get() = MaodouDesign.Size.bottomBarHeight
    val PrimaryButtonHeight: Dp get() = MaodouDesign.Size.primaryButtonHeight

    val IconSmall: Dp get() = MaodouDesign.Size.iconSmall
    val IconMedium: Dp get() = MaodouDesign.Size.iconMedium
    val IconLarge: Dp get() = MaodouDesign.Size.iconLarge
    val EmptyIcon: Dp get() = MaodouDesign.Size.emptyIcon
}
