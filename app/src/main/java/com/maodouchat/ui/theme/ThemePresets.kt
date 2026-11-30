package com.maodouchat.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import com.maodouchat.core.model.ThemeFamily
import com.maodouchat.theme.ChatPalette
import com.maodouchat.theme.SentBubbleSpec
import com.maodouchat.theme.ThemePaint

// ─── Telegram 经典浅色（Classic） ──────────────────────────────
private val TgClassicScheme = lightColorScheme(
    primary = Color(0xFF3390EC), onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD6E9FF), onPrimaryContainer = Color(0xFF00325B),
    secondary = Color(0xFF527DA3), onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFD8E7F5), onSecondaryContainer = Color(0xFF0E3450),
    tertiary = Color(0xFF4F7B8C), onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFD7EBF2), onTertiaryContainer = Color(0xFF0E3442),
    background = Color(0xFFFFFFFF), onBackground = Color(0xFF000000),
    surface = Color(0xFFFFFFFF), onSurface = Color(0xFF000000),
    surfaceVariant = Color(0xFFF1F1F4), onSurfaceVariant = Color(0xFF5F6574),
    surfaceBright = Color(0xFFFFFFFF),
    surfaceDim = Color(0xFFE3E6EA),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF4F6F8),
    surfaceContainer = Color(0xFFEDF0F4),
    surfaceContainerHigh = Color(0xFFE6EAEE),
    surfaceContainerHighest = Color(0xFFDFE3E8),
    surfaceTint = Color(0xFF3390EC),
    inverseSurface = Color(0xFF1F2730),
    inverseOnSurface = Color(0xFFF1F5F8),
    inversePrimary = Color(0xFF8CC5FF),
    error = Color(0xFFDF3828), onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6), onErrorContainer = Color(0xFF5F0E08),
    outline = Color(0xFF707579), outlineVariant = Color(0xFFE4E6EA),
    scrim = Color(0xFF000000),
)

private val TgClassicPalette = ChatPalette(
    chatBackground = Color(0xFFE7EBEE),
    chatBubbleReceived = Color(0xFFFFFFFF),
    chatBubbleReceivedBorder = Color(0xFFE1E5EA),
    chatInputBackground = Color(0xFFF4F4F5),
    chatInputBorder = Color(0xFFD9DCE0),
    // 9.263：TG 浅色文字对比度校准——TG 官方 #9BA1A6 时间戳仅 2.18:1，
    // 保持同色相提亮到 #6D7378（浅背景 4.3:1 / 白气泡 4.8:1）
    chatInputPlaceholder = Color(0xFF6D7378),
    systemMessageBackground = Color(0x26FFFFFF),
    systemMessageText = Color(0xFF60666B),
    textHint = Color(0xFF6D7378),
    textPrimary = Color(0xFF000000),
    // #707579→#5F6574（浅背景 3.88→5.2 达标）
    textSecondary = Color(0xFF5F6574),
    divider = Color(0xFFE4E6EA),
    unreadRed = Color(0xFFDF3828),
    onlineGreen = Color(0xFF34C759),
    chatElevatedSurface = Color(0xFFF7F7F8),
    chatElevatedSurfaceHigh = Color(0xFFEFF0F2)
)

// ─── Telegram Dark（Android 经典深色 #0E1621） ─────────────────
private val TgDarkScheme = darkColorScheme(
    primary = Color(0xFF5EB5F7), onPrimary = Color(0xFF0E1621),
    primaryContainer = Color(0xFF1E3A52), onPrimaryContainer = Color(0xFFCFE8FF),
    secondary = Color(0xFF708499), onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFF1C2936), onSecondaryContainer = Color(0xFFD2E0ED),
    tertiary = Color(0xFF6EB4D1), onTertiary = Color(0xFF0B222C),
    tertiaryContainer = Color(0xFF1D3946), onTertiaryContainer = Color(0xFFCBEBF7),
    background = Color(0xFF0E1621), onBackground = Color(0xFFF1F5F8),
    surface = Color(0xFF17212B), onSurface = Color(0xFFF1F5F8),
    surfaceVariant = Color(0xFF242F3D), onSurfaceVariant = Color(0xFFAAB6C2),
    surfaceBright = Color(0xFF283645),
    surfaceDim = Color(0xFF0B111A),
    surfaceContainerLowest = Color(0xFF0A1018),
    surfaceContainerLow = Color(0xFF131D27),
    surfaceContainer = Color(0xFF17212B),
    surfaceContainerHigh = Color(0xFF1F2B38),
    surfaceContainerHighest = Color(0xFF263443),
    surfaceTint = Color(0xFF5EB5F7),
    inverseSurface = Color(0xFFF1F5F8),
    inverseOnSurface = Color(0xFF17212B),
    inversePrimary = Color(0xFF21649A),
    error = Color(0xFFFF6B5E), onError = Color(0xFF2B0D0A),
    errorContainer = Color(0xFF6B1D17), onErrorContainer = Color(0xFFFFDAD6),
    outline = Color(0xFF708499), outlineVariant = Color(0xFF242F3D),
    scrim = Color(0xFF000000),
)

private val TgDarkPalette = ChatPalette(
    chatBackground = Color(0xFF0E1621),
    chatBubbleReceived = Color(0xFF182533),
    chatBubbleReceivedBorder = Color(0xFF20303F),
    chatInputBackground = Color(0xFF17212B),
    chatInputBorder = Color(0xFF243B53),
    chatInputPlaceholder = Color(0xFF708499),
    systemMessageBackground = Color(0x33182533),
    systemMessageText = Color(0xFF8CA0B3),
    textHint = Color(0xFF708499),
    textPrimary = Color(0xFFF1F5F8),
    textSecondary = Color(0xFF708499),
    divider = Color(0xFF101921),
    unreadRed = Color(0xFFFF6B5E),
    onlineGreen = Color(0xFF4DCD5E),
    chatElevatedSurface = Color(0xFF17212B),
    chatElevatedSurfaceHigh = Color(0xFF1F2C3A)
)

// ─── Telegram Midnight（午夜 · 深蓝） ──────────────────────────
private val TgMidnightScheme = darkColorScheme(
    primary = Color(0xFF5288C1), onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFF2B5278), onPrimaryContainer = Color(0xFFD7E7F7),
    secondary = Color(0xFF7A8A99), onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFF2A394A), onSecondaryContainer = Color(0xFFD7E2EC),
    tertiary = Color(0xFF689BB3), onTertiary = Color(0xFF0D202A),
    tertiaryContainer = Color(0xFF273E4B), onTertiaryContainer = Color(0xFFD0E9F5),
    background = Color(0xFF1C2733), onBackground = Color(0xFFE9EDF0),
    surface = Color(0xFF232E3C), onSurface = Color(0xFFE9EDF0),
    surfaceVariant = Color(0xFF2C3947), onSurfaceVariant = Color(0xFF9AA8B5),
    surfaceBright = Color(0xFF344354),
    surfaceDim = Color(0xFF16202A),
    surfaceContainerLowest = Color(0xFF141D26),
    surfaceContainerLow = Color(0xFF1E2936),
    surfaceContainer = Color(0xFF232E3C),
    surfaceContainerHigh = Color(0xFF2B3848),
    surfaceContainerHighest = Color(0xFF334254),
    surfaceTint = Color(0xFF5288C1),
    inverseSurface = Color(0xFFE9EDF0),
    inverseOnSurface = Color(0xFF1C2733),
    inversePrimary = Color(0xFF2A598B),
    error = Color(0xFFFF6B5E), onError = Color(0xFF2B0D0A),
    errorContainer = Color(0xFF6B1D17), onErrorContainer = Color(0xFFFFDAD6),
    outline = Color(0xFF7A8A99), outlineVariant = Color(0xFF2C3947),
    scrim = Color(0xFF000000),
)

private val TgMidnightPalette = ChatPalette(
    chatBackground = Color(0xFF1C2733),
    chatBubbleReceived = Color(0xFF232E3C),
    chatBubbleReceivedBorder = Color(0xFF2B3947),
    chatInputBackground = Color(0xFF232E3C),
    chatInputBorder = Color(0xFF35455A),
    chatInputPlaceholder = Color(0xFF7A8A99),
    systemMessageBackground = Color(0x33232E3C),
    systemMessageText = Color(0xFF93A2B0),
    textHint = Color(0xFF7A8A99),
    textPrimary = Color(0xFFE9EDF0),
    textSecondary = Color(0xFF7A8A99),
    divider = Color(0xFF1B242F),
    unreadRed = Color(0xFFFF6B5E),
    onlineGreen = Color(0xFF4DCD5E),
    chatElevatedSurface = Color(0xFF232E3C),
    chatElevatedSurfaceHigh = Color(0xFF2A3848)
)

// ─── Telegram Graphite（石墨 · 灰黑深色） ──────────────────────
private val TgGraphiteScheme = darkColorScheme(
    primary = Color(0xFF7CB3EF), onPrimary = Color(0xFF101010),
    primaryContainer = Color(0xFF333C46), onPrimaryContainer = Color(0xFFD8E7F7),
    secondary = Color(0xFF8A8A8A), onSecondary = Color(0xFF121212),
    secondaryContainer = Color(0xFF323232), onSecondaryContainer = Color(0xFFE2E2E2),
    tertiary = Color(0xFF8FB0C9), onTertiary = Color(0xFF121212),
    tertiaryContainer = Color(0xFF2E373F), onTertiaryContainer = Color(0xFFD8E6F2),
    background = Color(0xFF1F1F1F), onBackground = Color(0xFFECECEC),
    surface = Color(0xFF242424), onSurface = Color(0xFFECECEC),
    surfaceVariant = Color(0xFF2E2E2E), onSurfaceVariant = Color(0xFFA3A3A3),
    surfaceBright = Color(0xFF363636),
    surfaceDim = Color(0xFF181818),
    surfaceContainerLowest = Color(0xFF151515),
    surfaceContainerLow = Color(0xFF1F1F1F),
    surfaceContainer = Color(0xFF262626),
    surfaceContainerHigh = Color(0xFF2E2E2E),
    surfaceContainerHighest = Color(0xFF373737),
    surfaceTint = Color(0xFF7CB3EF),
    inverseSurface = Color(0xFFECECEC),
    inverseOnSurface = Color(0xFF1F1F1F),
    inversePrimary = Color(0xFF2B6CB0),
    error = Color(0xFFFF6B5E), onError = Color(0xFF2B0D0A),
    errorContainer = Color(0xFF6B1D17), onErrorContainer = Color(0xFFFFDAD6),
    outline = Color(0xFF8A8A8A), outlineVariant = Color(0xFF383838),
    scrim = Color(0xFF000000),
)

private val TgGraphitePalette = ChatPalette(
    chatBackground = Color(0xFF171717),
    chatBubbleReceived = Color(0xFF242424),
    chatBubbleReceivedBorder = Color(0xFF2E2E2E),
    chatInputBackground = Color(0xFF242424),
    chatInputBorder = Color(0xFF3A3A3A),
    chatInputPlaceholder = Color(0xFF8A8A8A),
    systemMessageBackground = Color(0x332A2A2A),
    systemMessageText = Color(0xFF9C9C9C),
    textHint = Color(0xFF8A8A8A),
    textPrimary = Color(0xFFECECEC),
    textSecondary = Color(0xFF8A8A8A),
    divider = Color(0xFF2A2A2A),
    unreadRed = Color(0xFFFF6B5E),
    onlineGreen = Color(0xFF4DCD5E),
    chatElevatedSurface = Color(0xFF242424),
    chatElevatedSurfaceHigh = Color(0xFF2C2C2C)
)

/** 解析当前主题家族 + 深浅 → 完整绘制参数。MAODOU 为白底液态玻璃；TG_* 为 Telegram 扁平主题。 */
fun resolveThemePaint(family: ThemeFamily, dark: Boolean): ThemePaint {
    val maodou = ThemePaint(
        colorScheme = if (dark) MaodouDarkScheme else MaodouLightScheme,
        chatPalette = if (dark) DarkChatPalette else LightChatPalette,
        sentBubbleSpec = if (dark) {
            SentBubbleSpec(Color(0xFF2A2A2A), Color(0xFFF2F2F2), Color(0xB3F2F2F2))
        } else {
            SentBubbleSpec(Color(0xFFF2F2F2), Color(0xFF1A1A1A), Color(0x991A1A1A))
        }
    )
    if (family == ThemeFamily.MAODOU) return maodou

    // TG 浅色发送气泡用经典浅绿 #EFFDDE（配深墨字）；TG 深色沿用近黑灰气泡（配浅字）。
    val tgLightSent = SentBubbleSpec(Color(0xFFEFFDDE), Color(0xFF1A1A1A), Color(0x991A1A1A))
    val tgDarkSent = SentBubbleSpec(Color(0xFF2A2A2A), Color(0xFFF2F2F2), Color(0xB3F2F2F2))
    return when (family) {
        ThemeFamily.TG_CLASSIC -> ThemePaint(
            colorScheme = if (dark) TgDarkScheme else TgClassicScheme,
            chatPalette = if (dark) TgDarkPalette else TgClassicPalette,
            sentBubbleSpec = if (dark) tgDarkSent else tgLightSent,
        )
        ThemeFamily.TG_MIDNIGHT -> ThemePaint(
            colorScheme = if (dark) TgMidnightScheme else TgClassicScheme,
            chatPalette = if (dark) TgMidnightPalette else TgClassicPalette,
            sentBubbleSpec = if (dark) tgDarkSent else tgLightSent,
        )
        ThemeFamily.TG_GRAPHITE -> ThemePaint(
            colorScheme = if (dark) TgGraphiteScheme else TgClassicScheme,
            chatPalette = if (dark) TgGraphitePalette else TgClassicPalette,
            sentBubbleSpec = if (dark) tgDarkSent else tgLightSent,
        )
        ThemeFamily.MAODOU -> maodou
    }
}
