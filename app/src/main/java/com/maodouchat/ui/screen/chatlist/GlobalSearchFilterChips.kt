package com.maodouchat.ui.screen.chatlist

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.maodouchat.ui.theme.MaodouDesign
import androidx.compose.ui.unit.dp

/**
 * 全局搜索类型筛选（D9 空态修复的配套 MD3 收敛）。
 *
 * 原实现把 FilterChip 强压到 28.dp 高，低于 MD3 的 48.dp 最小触达高度，
 * 长英文标签（Messages / Images / Files）在窄屏上也会被竖向裁切。
 * 这里改用 MD3 默认高度与设计系统间距，并按可用宽度自动换行。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun GlobalSearchFilterChips(
    selected: SearchFilterType,
    onSelect: (SearchFilterType) -> Unit,
    modifier: Modifier = Modifier
) {
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs),
        verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xxs)
    ) {
        SearchFilterType.entries.forEach { filter ->
            val isSelected = selected == filter
            FilterChip(
                selected = isSelected,
                onClick = { onSelect(filter) },
                label = {
                    Text(
                        stringResource(filter.labelRes),
                        style = MaterialTheme.typography.labelMedium
                    )
                },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    containerColor = MaterialTheme.colorScheme.surface,
                    labelColor = MaterialTheme.colorScheme.onSurfaceVariant
                ),
                border = FilterChipDefaults.filterChipBorder(
                    enabled = true,
                    selected = isSelected,
                    borderColor = MaterialTheme.colorScheme.outlineVariant,
                    selectedBorderColor = MaterialTheme.colorScheme.outlineVariant
                )
            )
        }
    }
}
