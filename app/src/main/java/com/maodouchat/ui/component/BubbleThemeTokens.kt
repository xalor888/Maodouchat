package com.maodouchat.ui.component

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import com.maodouchat.theme.ChatPalette
import com.maodouchat.ui.theme.LocalChatBubbleColor
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.LocalDarkTheme
import com.maodouchat.ui.theme.LocalSentBubbleContent
import com.maodouchat.ui.theme.LocalSentBubbleContentSecondary
import com.maodouchat.ui.theme.MIN_TEXT_CONTRAST
import com.maodouchat.ui.theme.contrastRatio
import kotlin.math.abs

/**
 * WCAG-AA (>= 4.5:1) verified Material 3 + Telegram bubble palette for a single bubble.
 * Ensures bubbles stay opaque and readable across light, dark, AMOLED, and custom TG presets.
 */
@Immutable
internal data class BubblePaletteColors(
    val containerColor: Color,
    val isDarkContainer: Boolean,
    val primaryText: Color,
    val secondaryText: Color,
    val linkColor: Color,
    val accentColor: Color,
    val quoteBackground: Color,
    val codeBackground: Color,
    val dividerColor: Color,
    val chipBackground: Color,
    val chipContent: Color,
)

@Composable
@androidx.compose.runtime.NonRestartableComposable
internal fun rememberBubblePaletteColors(isOwnMessage: Boolean): BubblePaletteColors {
    val palette = LocalChatPalette.current
    val darkTheme = LocalDarkTheme.current
    val scheme = MaterialTheme.colorScheme
    val rawSentBg = LocalChatBubbleColor.current
    val sentContent = LocalSentBubbleContent.current
    val sentSecondary = LocalSentBubbleContentSecondary.current
    // `remember` 是 inline composable：不新增 RecomposeScope，气泡状态行可放心调用。
    return androidx.compose.runtime.remember(
        isOwnMessage, palette, darkTheme, scheme, rawSentBg, sentContent, sentSecondary,
    ) {
        bubblePaletteColorsFor(isOwnMessage, palette, darkTheme, scheme, rawSentBg, sentContent, sentSecondary)
    }
}

/** [rememberBubblePaletteColors] 的纯函数版本：不读 CompositionLocal、不产生 scope。 */
internal fun bubblePaletteColorsFor(
    isOwnMessage: Boolean,
    palette: ChatPalette,
    darkTheme: Boolean,
    scheme: androidx.compose.material3.ColorScheme,
    rawSentBg: Color,
    sentContent: Color,
    sentSecondary: Color,
): BubblePaletteColors {
    val rawContainer = if (isOwnMessage) {
        if (rawSentBg != Color.Unspecified && rawSentBg.alpha > 0f) rawSentBg.copy(alpha = 1f)
        else palette.chatBubbleReceived
    } else {
        // M3 opaque surface for incoming bubbles; guarantee high separation in dark & light modes
        if (palette.chatBubbleReceived.alpha < 1f) scheme.surfaceContainerHigh else palette.chatBubbleReceived
    }

    val isDarkContainer = rawContainer.luminance() < 0.38f
    val preferredPrimary = if (isOwnMessage) {
        sentContent
    } else {
        scheme.onSurface
    }
    val preferredSecondary = if (isOwnMessage) {
        sentSecondary
    } else {
        scheme.onSurfaceVariant
    }

    val primaryText = ensureAccessibleForeground(
        preferred = preferredPrimary,
        background = rawContainer,
        isDarkBackground = isDarkContainer,
        minRatio = MIN_TEXT_CONTRAST,
    )
    val secondaryText = ensureAccessibleForeground(
        preferred = preferredSecondary,
        background = rawContainer,
        isDarkBackground = isDarkContainer,
        minRatio = MIN_TEXT_CONTRAST,
    )
    val preferredAccent = if (isOwnMessage) {
        if (isDarkContainer) Color(0xFF93C5FD) else scheme.primary
    } else {
        scheme.primary
    }
    val accentColor = ensureAccessibleForeground(
        preferred = preferredAccent,
        background = rawContainer,
        isDarkBackground = isDarkContainer,
        minRatio = MIN_TEXT_CONTRAST,
    )
    // Link & @mention color: strictly >= 4.5:1 on both dark and light/TG-green bubbles (never faint yellow)
    val preferredLink = if (isOwnMessage && isDarkContainer) {
        Color(0xFFBAE6FD)
    } else if (darkTheme) {
        Color(0xFF7DD3FC)
    } else {
        Color(0xFF0B57D0)
    }
    val linkColor = ensureAccessibleForeground(
        preferred = preferredLink,
        background = rawContainer,
        isDarkBackground = isDarkContainer,
        minRatio = MIN_TEXT_CONTRAST,
    )

    val quoteBg = if (isDarkContainer) {
        Color.White.copy(alpha = 0.10f)
    } else {
        accentColor.copy(alpha = 0.09f)
    }
    val codeBg = if (isDarkContainer) {
        Color.Black.copy(alpha = 0.24f)
    } else {
        Color.Black.copy(alpha = 0.06f)
    }
    val dividerColor = primaryText.copy(alpha = 0.16f)
    val chipBg = if (isDarkContainer) Color.White.copy(alpha = 0.14f) else accentColor.copy(alpha = 0.12f)
    val chipContent = ensureAccessibleForeground(primaryText, rawContainer, isDarkContainer)

    return BubblePaletteColors(
        containerColor = rawContainer,
        isDarkContainer = isDarkContainer,
        primaryText = primaryText,
        secondaryText = secondaryText,
        linkColor = linkColor,
        accentColor = accentColor,
        quoteBackground = quoteBg,
        codeBackground = codeBg,
        dividerColor = dividerColor,
        chipBackground = chipBg,
        chipContent = chipContent,
    )
}

/**
 * 媒体气泡（图片/视频）右下角时间胶囊的取色：白色前景叠在黑色半透明遮罩上。
 * 与 [BubbleFooterMetaRow] 共用同一套状态行渲染，只是换一组高对比前景色。
 */
internal fun mediaOverlayBubblePaletteColors(): BubblePaletteColors = BubblePaletteColors(
    containerColor = Color.Black.copy(alpha = 0.3f),
    isDarkContainer = true,
    primaryText = Color.White,
    secondaryText = Color.White,
    linkColor = Color.White,
    accentColor = Color.White,
    quoteBackground = Color.White.copy(alpha = 0.15f),
    codeBackground = Color.Black.copy(alpha = 0.24f),
    dividerColor = Color.White.copy(alpha = 0.2f),
    chipBackground = Color.White.copy(alpha = 0.15f),
    chipContent = Color.White,
)

/**
 * Adjusts [preferred] towards high-contrast ink until WCAG AA [minRatio] is satisfied on [background].
 */
internal fun ensureAccessibleForeground(
    preferred: Color,
    background: Color,
    isDarkBackground: Boolean = background.luminance() < 0.38f,
    minRatio: Float = MIN_TEXT_CONTRAST,
): Color {
    val opaquePreferred = if (preferred.alpha < 0.99f) preferred.copy(alpha = 1f) else preferred
    if (contrastRatio(opaquePreferred, background) >= minRatio) {
        return opaquePreferred
    }
    val targetInk = if (isDarkBackground) Color(0xFFF8FAFC) else Color(0xFF0F172A)
    for (step in 1..10) {
        val candidate = lerp(opaquePreferred, targetInk, step / 10f)
        if (contrastRatio(candidate, background) >= minRatio) {
            return candidate
        }
    }
    val whiteContrast = contrastRatio(Color.White, background)
    val darkContrast = contrastRatio(Color(0xFF0F172A), background)
    return if (whiteContrast >= darkContrast) Color.White else Color(0xFF0F172A)
}

/** High-contrast accessible secondary surface text for headers/empty-states/search bars. */
@Composable
internal fun accessibleSecondaryText(): Color =
    ensureAccessibleForeground(
        preferred = LocalChatPalette.current.textSecondary,
        background = MaterialTheme.colorScheme.surface,
    )

/** High-contrast accessible hint/caption text on M3 surface containers. */
@Composable
internal fun accessibleHintText(): Color =
    ensureAccessibleForeground(
        preferred = LocalChatPalette.current.textHint,
        background = MaterialTheme.colorScheme.surfaceContainerHigh,
    )

/** Deterministic Telegram-style sender accent palette guaranteed legible on received bubble surface. */
@Composable
internal fun telegramSenderAccent(senderId: String, senderName: String, bubbleBg: Color): Color {
    val isDark = bubbleBg.luminance() < 0.38f
    val candidates = if (isDark) DARK_SENDER_COLORS else LIGHT_SENDER_COLORS
    val key = senderId.ifBlank { senderName }
    val idx = abs(key.hashCode()) % candidates.size
    return ensureAccessibleForeground(candidates[idx], bubbleBg, isDark)
}

@Composable
internal fun roleBadgeColors(role: String?): Pair<Color, Color> {
    val scheme = MaterialTheme.colorScheme
    return when (role?.uppercase()) {
        "OWNER" -> scheme.tertiaryContainer to scheme.onTertiaryContainer
        "ADMIN" -> scheme.primaryContainer to scheme.onPrimaryContainer
        else -> scheme.secondaryContainer to scheme.onSecondaryContainer
    }
}

private val LIGHT_SENDER_COLORS = listOf(
    Color(0xFFC23B2B),
    Color(0xFFB45309),
    Color(0xFF6D28D9),
    Color(0xFF15803D),
    Color(0xFF0E7490),
    Color(0xFF1D4ED8),
    Color(0xFFBE185D),
)

private val DARK_SENDER_COLORS = listOf(
    Color(0xFFFF8A80),
    Color(0xFFFFCC80),
    Color(0xFFD1C4E9),
    Color(0xFF81C784),
    Color(0xFF80DEEA),
    Color(0xFF90CAF9),
    Color(0xFFF48FB1),
)
