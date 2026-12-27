package com.maodouchat.ui.theme

import android.app.Activity
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowInsetsControllerCompat
import com.maodouchat.core.model.ThemeFamily
import com.maodouchat.domain.messaging.NightWindowPolicy
import com.maodouchat.util.ThemePreferences
import kotlinx.coroutines.launch
import ui.feice.mochi.anim.LocalMochiReduceMotion
import ui.feice.mochi.theme.MochiColorScheme
import ui.feice.mochi.theme.MochiTheme
import ui.feice.mochi.theme.defaultMotionScheme
import ui.feice.mochi.theme.defaultShapes
import ui.feice.mochi.theme.defaultTextStyles
import ui.feice.mochi.theme.darkColorScheme as mochiDarkColorScheme
import ui.feice.mochi.theme.lightColorScheme as mochiLightColorScheme

/** 单一默认浅色：白底 + 克制蓝灰墨色，完整 MD3 语义表面阶梯，不回落到默认紫。 */
val MaodouLightScheme = lightColorScheme(
    primary = Color(0xFF3A4450),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFE8EAED),
    onPrimaryContainer = Color(0xFF1A1A1A),
    secondary = Color(0xFF5C6370),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFF2F2F2),
    onSecondaryContainer = Color(0xFF1A1A1A),
    tertiary = Color(0xFF5A6570),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFE8EAED),
    onTertiaryContainer = Color(0xFF1A1A1A),
    error = Color(0xFFB3261E),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFF9DEDC),
    onErrorContainer = Color(0xFF410E0B),
    background = Color(0xFFFFFFFF),
    onBackground = Color(0xFF1A1A1A),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF1A1A1A),
    surfaceVariant = Color(0xFFF2F2F2),
    onSurfaceVariant = Color(0xFF5C6370),
    surfaceBright = Color(0xFFFFFFFF),
    surfaceDim = Color(0xFFE6E8EC),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF6F7F9),
    surfaceContainer = Color(0xFFF1F3F6),
    surfaceContainerHigh = Color(0xFFEBEEF2),
    surfaceContainerHighest = Color(0xFFE4E7EC),
    outline = Color(0xFF8A9099),
    outlineVariant = Color(0xFFE0E0E0),
    surfaceTint = Color(0xFF3A4450),
    inverseSurface = Color(0xFF1A1A1A),
    inverseOnSurface = Color(0xFFF5F5F5),
    inversePrimary = Color(0xFFC5CCD4),
    scrim = Color(0xFF000000),
)

/** 单一默认深色：中性石墨黑表面阶梯，不回落到默认紫 #141218。 */
val MaodouDarkScheme = darkColorScheme(
    primary = Color(0xFFC5CCD4),
    onPrimary = Color(0xFF1A1A1A),
    primaryContainer = Color(0xFF2A2A2A),
    onPrimaryContainer = Color(0xFFF2F2F2),
    secondary = Color(0xFFB8BEC6),
    onSecondary = Color(0xFF1A1A1A),
    secondaryContainer = Color(0xFF2A2A2A),
    onSecondaryContainer = Color(0xFFF2F2F2),
    tertiary = Color(0xFFB8BEC6),
    onTertiary = Color(0xFF1A1A1A),
    tertiaryContainer = Color(0xFF2A2A2A),
    onTertiaryContainer = Color(0xFFF2F2F2),
    error = Color(0xFFF2B8B5),
    onError = Color(0xFF601410),
    errorContainer = Color(0xFF8C1D18),
    onErrorContainer = Color(0xFFF9DEDC),
    background = Color(0xFF111111),
    onBackground = Color(0xFFF2F2F2),
    surface = Color(0xFF111111),
    onSurface = Color(0xFFF2F2F2),
    surfaceVariant = Color(0xFF2A2A2A),
    onSurfaceVariant = Color(0xFFC5CCD4),
    surfaceBright = Color(0xFF2E3136),
    surfaceDim = Color(0xFF0D0D0F),
    surfaceContainerLowest = Color(0xFF0C0C0E),
    surfaceContainerLow = Color(0xFF17181B),
    surfaceContainer = Color(0xFF1E2024),
    surfaceContainerHigh = Color(0xFF26282D),
    surfaceContainerHighest = Color(0xFF303339),
    outline = Color(0xFF8A9099),
    outlineVariant = Color(0xFF2A2A2A),
    surfaceTint = Color(0xFFC5CCD4),
    inverseSurface = Color(0xFFF2F2F2),
    inverseOnSurface = Color(0xFF1A1A1A),
    inversePrimary = Color(0xFF3A4450),
    scrim = Color(0xFF000000),
)

val MaodouchatTypography: Typography = MaodouDesign.Typography

val MaodouchatShapes: Shapes = MaodouDesign.Shapes

/** 将 Maodouchat Material 3 [ColorScheme] 映射为 [MochiColorScheme]，保证 Mochi 控件严格遵循当前主题族与强调色。 */
fun ColorScheme.toMochiColorScheme(isDark: Boolean): MochiColorScheme {
    val base = if (isDark) mochiDarkColorScheme() else mochiLightColorScheme()
    return base.copy(
        isDark = isDark,
        primary = primary,
        onPrimary = onPrimary,
        primaryContainer = primaryContainer,
        onPrimaryContainer = onPrimaryContainer,
        inversePrimary = inversePrimary,
        secondary = secondary,
        onSecondary = onSecondary,
        secondaryContainer = secondaryContainer,
        onSecondaryContainer = onSecondaryContainer,
        tertiary = tertiary,
        onTertiary = onTertiary,
        tertiaryContainer = tertiaryContainer,
        onTertiaryContainer = onTertiaryContainer,
        background = background,
        onBackground = onBackground,
        surface = surface,
        onSurface = onSurface,
        surfaceVariant = surfaceVariant,
        onSurfaceVariant = onSurfaceVariant,
        surfaceTint = surfaceTint,
        inverseSurface = inverseSurface,
        inverseOnSurface = inverseOnSurface,
        error = error,
        onError = onError,
        errorContainer = errorContainer,
        onErrorContainer = onErrorContainer,
        outline = outline,
        outlineVariant = outlineVariant,
        scrim = scrim,
        shadow = Color.Black,
        surfaceBright = surfaceBright,
        surfaceDim = surfaceDim,
        surfaceContainerLowest = surfaceContainerLowest,
        surfaceContainerLow = surfaceContainerLow,
        surfaceContainer = surfaceContainer,
        surfaceContainerHigh = surfaceContainerHigh,
        surfaceContainerHighest = surfaceContainerHighest,
    )
}

/** 当前时刻的当日分钟数（0..1439）。 */
private fun currentMinuteOfDay(): Int {
    val cal = java.util.Calendar.getInstance()
    return cal.get(java.util.Calendar.HOUR_OF_DAY) * 60 + cal.get(java.util.Calendar.MINUTE)
}

@Composable
fun MaodouchatTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    ThemePreferences.ensureSeeded(ctx)
    com.maodouchat.util.ChromePreferences.ensureSeeded(ctx)
    val themePref by ThemePreferences.mode.collectAsStateWithLifecycle()
    val themeStylePref by ThemePreferences.family.collectAsStateWithLifecycle()
    val accentPref by ThemePreferences.accent.collectAsStateWithLifecycle()
    val nightStart by ThemePreferences.nightStart.collectAsStateWithLifecycle()
    val nightEnd by ThemePreferences.nightEnd.collectAsStateWithLifecycle()
    val oledBlack by ThemePreferences.oledBlack.collectAsStateWithLifecycle()
    var currentMinute by remember { mutableIntStateOf(currentMinuteOfDay()) }
    LaunchedEffect(themePref) {
        if (themePref == "scheduled") {
            while (true) {
                currentMinute = currentMinuteOfDay()
                kotlinx.coroutines.delay(30_000L)
            }
        }
    }
    val useDark = when (themePref) {
        "dark" -> true
        "light" -> false
        "scheduled" -> NightWindowPolicy.isWithinNightWindow(currentMinute, nightStart, nightEnd)
        else -> darkTheme
    }
    val customRevision by com.maodouchat.util.CustomThemeStore.revision.collectAsStateWithLifecycle()
    val paint = remember(themeStylePref, accentPref, useDark, customRevision, oledBlack) {
        val base = resolveThemePaint(ThemeFamily.normalize(themeStylePref), useDark)
        val accent = com.maodouchat.ui.theme.accentFor(accentPref, useDark)
        var withAccent = if (accent == null) base else {
            val accessibleOnPrimary = if (contrastRatio(Color.White, accent) >= MIN_TEXT_CONTRAST) {
                Color.White
            } else {
                Color(0xFF1A1A1A)
            }
            base.copy(
                colorScheme = base.colorScheme.copy(
                    primary = accent,
                    onPrimary = accessibleOnPrimary,
                    surfaceTint = accent,
                )
            )
        }
        if (useDark && oledBlack) {
            withAccent = withAccent.copy(
                colorScheme = withAccent.colorScheme.copy(
                    background = Color.Black,
                    surface = Color(0xFF121212),
                    surfaceVariant = Color(0xFF1A1A1A),
                    surfaceBright = Color(0xFF242424),
                    surfaceDim = Color.Black,
                    surfaceContainerLowest = Color.Black,
                    surfaceContainerLow = Color(0xFF0C0C0C),
                    surfaceContainer = Color(0xFF141414),
                    surfaceContainerHigh = Color(0xFF1C1C1C),
                    surfaceContainerHighest = Color(0xFF242424),
                ),
                chatPalette = withAccent.chatPalette.copy(
                    chatBackground = Color.Black,
                    chatInputBackground = Color(0xFF121212),
                    chatElevatedSurface = Color(0xFF121212),
                    chatElevatedSurfaceHigh = Color(0xFF1A1A1A)
                )
            )
        }
        com.maodouchat.util.CustomThemeStore.applyOverrides(ctx, if (useDark) "dark" else "light", withAccent)
    }
    val motionSettings = rememberSystemMotionSettings()

    val themeKey = "$themeStylePref|$themePref|$accentPref"
    val veilAlpha = remember { Animatable(0f) }
    var lastThemeKey by remember { mutableStateOf(themeKey) }
    val veilScope = rememberCoroutineScope()
    LaunchedEffect(themeKey) {
        if (lastThemeKey != themeKey) {
            lastThemeKey = themeKey
            if (motionSettings.animationsEnabled) {
                veilScope.launch {
                    veilAlpha.snapTo(1f)
                    veilAlpha.animateTo(0f, tween(durationMillis = 340, easing = FastOutSlowInEasing))
                }
            }
        }
    }

    val view = LocalView.current
    DisposableEffect(useDark) {
        val window = (view.context as? Activity)?.window
        if (window != null) {
            WindowInsetsControllerCompat(window, view).isAppearanceLightStatusBars = !useDark
            WindowInsetsControllerCompat(window, view).isAppearanceLightNavigationBars = !useDark
        }
        onDispose {}
    }

    val mochiColors = remember(paint.colorScheme, useDark) {
        paint.colorScheme.toMochiColorScheme(isDark = useDark)
    }
    val mochiTextStyles = remember {
        defaultTextStyles().copy(
            displayLarge = MaodouchatTypography.displayLarge,
            displayMedium = MaodouchatTypography.displayMedium,
            displaySmall = MaodouchatTypography.displaySmall,
            headlineLarge = MaodouchatTypography.headlineLarge,
            headlineMedium = MaodouchatTypography.headlineMedium,
            headlineSmall = MaodouchatTypography.headlineSmall,
            titleLarge = MaodouchatTypography.titleLarge,
            titleMedium = MaodouchatTypography.titleMedium,
            titleSmall = MaodouchatTypography.titleSmall,
            bodyLarge = MaodouchatTypography.bodyLarge,
            bodyMedium = MaodouchatTypography.bodyMedium,
            bodySmall = MaodouchatTypography.bodySmall,
            labelLarge = MaodouchatTypography.labelLarge,
            labelMedium = MaodouchatTypography.labelMedium,
            labelSmall = MaodouchatTypography.labelSmall,
        )
    }
    val mochiShapes = remember {
        defaultShapes().copy(
            extraSmall = MaodouchatShapes.extraSmall,
            small = MaodouchatShapes.small,
            medium = MaodouchatShapes.medium,
            large = MaodouchatShapes.large,
            extraLarge = MaodouchatShapes.extraLarge,
        )
    }

    MochiTheme(
        colors = mochiColors,
        textStyles = mochiTextStyles,
        shapes = mochiShapes,
        motionScheme = defaultMotionScheme(),
        systemBarAppearance = false,
    ) {
        CompositionLocalProvider(
            LocalMochiReduceMotion provides !motionSettings.animationsEnabled,
            LocalChatPalette provides paint.chatPalette,
            LocalSentBubbleSpec provides paint.sentBubbleSpec,
            LocalDarkTheme provides useDark,
            LocalMotionSettings provides motionSettings,
            LocalLiquidGlassEnabled provides ThemeFamily.normalize(themeStylePref).isLiquidGlass,
            LocalLiquidGlassBlur provides 1f,
        ) {
            MaterialTheme(
                colorScheme = paint.colorScheme,
                typography = MaodouchatTypography,
                shapes = MaodouchatShapes,
            ) {
                Box {
                    content()
                    if (veilAlpha.value > 0f) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(paint.colorScheme.background.copy(alpha = veilAlpha.value))
                        )
                    }
                }
            }
        }
    }
}
