package com.maodouchat.ui.screen.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.domain.messaging.AccentColorKind
import com.maodouchat.domain.messaging.NightWindowPolicy
import com.maodouchat.domain.messaging.accentColorKind
import com.maodouchat.ui.component.mochi.MaodouChip
import com.maodouchat.ui.component.mochi.MaodouDialog
import com.maodouchat.ui.component.mochi.MaodouListSwitchRow
import com.maodouchat.ui.component.mochi.MaodouSegmentedControl
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign

/** 通用设置页的主题相关行组件，统一接入 Mochi/MD3 控件并修正深色对比度与 48dp 触控区。 */
@Composable
internal fun AccentColorRow(
    current: String,
    onChange: (String) -> Unit
) {
    val isDark = com.maodouchat.ui.theme.LocalDarkTheme.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.md),
    ) {
        Text(
            stringResource(R.string.general_accent_title),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xxs))
        Text(
            stringResource(R.string.general_accent_subtitle),
            style = MaterialTheme.typography.bodySmall,
            color = LocalChatPalette.current.textSecondary,
        )
        Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
        FlowRow(
            modifier = Modifier
                .fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs),
            verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs),
            maxItemsInEachRow = 4,
        ) {
            val defaultSelected = current == "none"
            val defaultLabel = stringResource(R.string.general_accent_default_short)
            Box(
                modifier = Modifier
                    .size(MaodouDesign.Size.minTouchTarget)
                    .clip(CircleShape)
                    .semantics { contentDescription = defaultLabel }
                    .clickable { onChange("none") },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(MaodouDesign.Size.listRowIcon)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                        .then(
                            if (defaultSelected) {
                                Modifier.border(MaodouDesign.Stroke.emphasis, MaterialTheme.colorScheme.primary, CircleShape)
                            } else {
                                Modifier.border(MaodouDesign.Stroke.thin, MaterialTheme.colorScheme.outlineVariant, CircleShape)
                            }
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        defaultLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            com.maodouchat.ui.theme.ACCENT_OPTIONS.forEach { option ->
                val selected = current == option.id
                val color = if (isDark) option.dark else option.light
                val accentLabel = stringResource(
                    when (accentColorKind(option.id)) {
                        AccentColorKind.BLUE -> R.string.general_accent_blue
                        AccentColorKind.GREEN -> R.string.general_accent_green
                        AccentColorKind.PURPLE -> R.string.general_accent_purple
                        AccentColorKind.ORANGE -> R.string.general_accent_orange
                        AccentColorKind.PINK -> R.string.general_accent_pink
                        AccentColorKind.RED -> R.string.general_accent_red
                        AccentColorKind.TEAL -> R.string.general_accent_teal
                    }
                )
                Box(
                    modifier = Modifier
                        .size(MaodouDesign.Size.minTouchTarget)
                        .clip(CircleShape)
                        .semantics { contentDescription = accentLabel }
                        .clickable { onChange(option.id) },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(MaodouDesign.Size.listRowIcon)
                            .clip(CircleShape)
                            .background(color)
                            .then(
                                if (selected) {
                                    Modifier.border(2.5.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                                } else {
                                    Modifier.border(MaodouDesign.Stroke.thin, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f), CircleShape)
                                }
                            )
                    )
                }
            }
        }
    }
}

@Composable
internal fun ChatBubbleShapeRow(
    current: String,
    onChange: (String) -> Unit
) {
    val options = listOf(
        "default" to stringResource(R.string.general_bubble_shape_default),
        "tg" to stringResource(R.string.general_bubble_shape_tg),
        "round" to stringResource(R.string.general_bubble_shape_round),
    )
    val selectedIdx = options.indexOfFirst { it.first == current }.coerceAtLeast(0)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.md),
    ) {
        Text(
            stringResource(R.string.general_bubble_shape_title),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
        MaodouSegmentedControl(
            selectedIndex = selectedIdx,
            onSelect = { idx -> onChange(options[idx].first) },
            items = options.map { it.second },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
internal fun ThemeRow(currentTheme: String, onThemeChange: (String) -> Unit) {
    val options = listOf(
        "system" to stringResource(R.string.general_theme_system),
        "light" to stringResource(R.string.general_theme_light),
        "dark" to stringResource(R.string.general_theme_dark),
        "scheduled" to stringResource(R.string.general_theme_scheduled),
    )
    val selectedIdx = options.indexOfFirst { it.first == currentTheme }.coerceAtLeast(0)
    Column(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.md),
        ) {
            Text(
                stringResource(R.string.general_theme_title),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
            MaodouSegmentedControl(
                selectedIndex = selectedIdx,
                onSelect = { idx -> onThemeChange(options[idx].first) },
                items = options.map { it.second },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (currentTheme == "scheduled") {
            NightWindowRow()
        }
        if (currentTheme == "dark" || currentTheme == "system" || currentTheme == "scheduled") {
            OledBlackRow()
        }
    }
}

@Composable
internal fun OledBlackRow() {
    val context = LocalContext.current
    val oledBlack by com.maodouchat.util.ThemePreferences.oledBlack.collectAsStateWithLifecycle()
    MaodouListSwitchRow(
        title = stringResource(R.string.general_oled_black_title),
        subtitle = stringResource(R.string.general_oled_black_subtitle),
        checked = oledBlack,
        onCheckedChange = { com.maodouchat.util.ThemePreferences.setOledBlack(context, it) },
    )
}

@Composable
internal fun NightWindowRow() {
    val context = LocalContext.current
    val nightStart by com.maodouchat.util.ThemePreferences.nightStart.collectAsStateWithLifecycle()
    val nightEnd by com.maodouchat.util.ThemePreferences.nightEnd.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<String?>(null) }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.xs),
    ) {
        Text(
            stringResource(R.string.general_night_window_title),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = { editing = "start" }) {
            Text(NightWindowPolicy.formatNightWindowHour(nightStart), color = MaterialTheme.colorScheme.primary)
        }
        Text("→", style = MaterialTheme.typography.bodyMedium, color = LocalChatPalette.current.textSecondary)
        TextButton(onClick = { editing = "end" }) {
            Text(NightWindowPolicy.formatNightWindowHour(nightEnd), color = MaterialTheme.colorScheme.primary)
        }
    }
    if (editing != null) {
        val isStart = editing == "start"
        MaodouDialog(
            onDismissRequest = { editing = null },
            title = stringResource(if (isStart) R.string.general_night_start else R.string.general_night_end),
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { editing = null }) {
                    Text(stringResource(R.string.common_cancel), color = LocalChatPalette.current.textSecondary)
                }
            },
        ) {
            Column(
                modifier = Modifier
                    .height(280.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                for (hour in 0..23) {
                    TextButton(
                        onClick = {
                            if (isStart) {
                                com.maodouchat.util.ThemePreferences.setNightWindow(context, hour * 60, nightEnd)
                            } else {
                                com.maodouchat.util.ThemePreferences.setNightWindow(context, nightStart, hour * 60)
                            }
                            editing = null
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            NightWindowPolicy.formatNightWindowHour(hour * 60),
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun ThemeChoiceChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    leading: (@Composable () -> Unit)? = null
) {
    MaodouChip(
        label = label,
        selected = selected,
        onClick = onClick,
        leadingIcon = leading,
    )
}
