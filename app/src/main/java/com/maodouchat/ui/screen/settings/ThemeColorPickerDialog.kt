package com.maodouchat.ui.screen.settings

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.util.CustomThemeStore

/**
 * 取色器：M3 底部 sheet，实时色卡预览 + 预设色板 + 最近使用 + RGB 滑杆 + HEX 输入。
 *
 * 改动色值即刻反映到顶部大色卡与 HEX 文本（`picked` 由滑杆/色板/HEX 共同驱动），
 * 关闭时才算「完成」写回槽位，避免滑杆过程反复落盘。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ColorPickerDialog(
    title: String,
    initial: Color,
    recent: List<Color> = emptyList(),
    onColorChange: ((Color) -> Unit)? = null,
    onDismiss: () -> Unit,
    onPick: (Color) -> Unit
) {
    var r by remember { mutableFloatStateOf(initial.red) }
    var g by remember { mutableFloatStateOf(initial.green) }
    var b by remember { mutableFloatStateOf(initial.blue) }
    val picked = Color(r, g, b)
    val presets = remember {
        listOf(
            Color(0xFF3390EC), Color(0xFF2f7cf6), Color(0xFF34C759), Color(0xFFFF9500),
            Color(0xFFFF2D55), Color(0xFFAF52DE), Color(0xFF5856D6), Color(0xFF00C7BE),
            Color(0xFFEFFDDE), Color(0xFF2B5278), Color(0xFF0E1621), Color(0xFFF5F8FA),
            Color(0xFFFFFFFF), Color(0xFF1C1C1E), Color(0xFF8E8E93), Color(0xFF000000)
        )
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = MaodouDesign.Spacing.lg)
                .padding(bottom = MaodouDesign.Spacing.lg),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.md))

            // 实时色卡预览 + HEX（任何输入都立刻反映到这里）
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(RoundedCornerShape(MaodouDesign.Radius.md))
                        .background(picked)
                        .border(MaodouDesign.Stroke.thin, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(MaodouDesign.Radius.md)),
                )
                Spacer(modifier = Modifier.width(MaodouDesign.Spacing.md))
                Text(
                    text = CustomThemeStore.formatArgb(picked),
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.lg))

            if (recent.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.settings_theme_color_recent),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
                SwatchRow(colors = recent) { p -> r = p.red; g = p.green; b = p.blue }
                Spacer(modifier = Modifier.height(MaodouDesign.Spacing.lg))
            }

            Text(
                text = stringResource(R.string.settings_theme_color_presets),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
                verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
            ) {
                presets.forEach { p ->
                    Swatch(color = p, selected = p == picked) { r = p.red; g = p.green; b = p.blue }
                }
            }
            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.lg))

            RgbSlider(R.string.theme_color_red, r, Color.Red) { r = it }
            RgbSlider(R.string.theme_color_green, g, Color.Green) { g = it }
            RgbSlider(R.string.theme_color_blue, b, Color.Blue) { b = it }
            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))

            var hexInput by remember { mutableStateOf(CustomThemeStore.formatArgb(picked).removePrefix("#")) }
            var userEdited by remember { mutableStateOf(false) }
            LaunchedEffect(picked) {
                hexInput = CustomThemeStore.formatArgb(picked).removePrefix("#")
                if (userEdited) {
                    onColorChange?.invoke(picked)
                } else {
                    userEdited = true
                }
            }
            OutlinedTextField(
                value = hexInput,
                onValueChange = { v ->
                    hexInput = v.filter { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' }.take(8)
                    if (hexInput.length == 6 || hexInput.length == 8) {
                        parseHexColor(hexInput)?.let { c ->
                            r = c.red; g = c.green; b = c.blue
                        }
                    }
                },
                label = { Text("HEX") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.lg))
            Button(
                onClick = { onPick(picked) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.settings_theme_color_pick))
            }
        }
    }
}

@Composable
private fun SwatchRow(colors: List<Color>, onPick: (Color) -> Unit) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
        verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
    ) {
        colors.forEach { p ->
            Swatch(color = p, selected = false, onPick = onPick)
        }
    }
}

@Composable
private fun Swatch(color: Color, selected: Boolean, onPick: (Color) -> Unit) {
    val hex = CustomThemeStore.formatArgb(color)
    val ringColor = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    Box(
        modifier = Modifier
            .size(MaodouDesign.Size.controlTile)
            .clip(CircleShape)
            .background(color)
            .border(if (selected) MaodouDesign.Stroke.emphasis else MaodouDesign.Stroke.thin, ringColor, CircleShape)
            .clickable { onPick(color) }
            .semantics { contentDescription = hex },
    )
}

@Composable
private fun RgbSlider(labelRes: Int, value: Float, tint: Color, onChange: (Float) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(labelRes), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(MaodouDesign.Size.iconCompact))
        Slider(
            value = value,
            onValueChange = onChange,
            modifier = Modifier.weight(1f),
            colors = SliderDefaults.colors(thumbColor = tint, activeTrackColor = tint),
        )
        Text((value * 255).toInt().toString(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(MaodouDesign.Size.actionButton))
    }
}

