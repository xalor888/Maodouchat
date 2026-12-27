package com.maodouchat.ui.screen.settings

import android.widget.Toast
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.maodouchat.R
import com.maodouchat.core.model.ThemeFamily
import com.maodouchat.domain.messaging.ThemeWorkbenchWidgetKind
import com.maodouchat.domain.messaging.themeWorkbenchWidgetKind
import com.maodouchat.ui.component.LinearActionButton
import com.maodouchat.ui.theme.GlassScaffold
import com.maodouchat.ui.theme.GlassTopBar
import com.maodouchat.ui.theme.LocalDarkTheme
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.ui.theme.bubbleShapesFor
import com.maodouchat.ui.theme.resolveThemePaint
import com.maodouchat.util.ThemePreferences

/**
 * 客户端组件拖拽排版工作台。
 * 修复：改读 LocalDarkTheme.current + ThemePreferences.family，避免在系统深色或定时深色下停留在浅色。
 */
@Composable
fun ThemeWorkbenchScreen(onBack: () -> Unit = {}) {
    val context = LocalContext.current
    val familyPref by ThemePreferences.family.collectAsStateWithLifecycle()
    val isDark = LocalDarkTheme.current
    val scrollState = rememberScrollState()

    val defaultOrder = remember { listOf("bubble", "profile", "actions", "stats") }
    // 顺序落盘：进页面读上次保存的顺序，保存/重置都写回（此前只在内存里，退出重进就丢）。
    var componentOrder by remember { mutableStateOf(WorkbenchOrderPrefs.read(context, defaultOrder)) }
    var draggedIndex by remember { mutableIntStateOf(-1) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    // 每个微件的实测高度（px）：换位阈值用「越过相邻项一半」，不再写死 220px。
    val itemHeights = remember { mutableStateMapOf<String, Int>() }

    val themeFamily = ThemeFamily.normalize(familyPref)
    val activePaint = remember(themeFamily, isDark) {
        resolveThemePaint(themeFamily, isDark)
    }
    val bubbleShape = remember(themeFamily) {
        bubbleShapesFor("default", themeFamily)
    }
    val cardShape = MaodouDesign.DesignShapes.card
    // 组合期解析文案：在 onClick 里用 context.getString 会被 Compose lint 判为
    // LocalContextGetResourceValueCall（配置变更不会失效），这里提前取好。
    val resetDoneText = stringResource(R.string.settings_theme_workbench_reset_done)
    val savedText = stringResource(R.string.settings_theme_workbench_saved)

    GlassScaffold(
        containerColor = activePaint.colorScheme.background,
        topBar = {
            GlassTopBar(
                title = stringResource(R.string.settings_theme_workbench_title),
                onBack = onBack,
                scrollState = scrollState,
                largeTitle = false,
                actions = {
                    IconButton(
                        onClick = {
                            componentOrder = defaultOrder
                            WorkbenchOrderPrefs.write(context, defaultOrder)
                            Toast.makeText(context, resetDoneText, Toast.LENGTH_SHORT).show()
                        },
                    ) {
                        Icon(
                            Icons.Outlined.Refresh,
                            contentDescription = stringResource(R.string.theme_reset_all),
                            tint = activePaint.chatPalette.textSecondary,
                        )
                    }
                    Spacer(Modifier.width(MaodouDesign.Spacing.xs))
                    LinearActionButton(
                        text = stringResource(R.string.common_save),
                        onClick = {
                            WorkbenchOrderPrefs.write(context, componentOrder)
                            Toast.makeText(context, savedText, Toast.LENGTH_SHORT).show()
                        },
                        containerColor = activePaint.colorScheme.primary,
                        contentColor = activePaint.colorScheme.onPrimary,
                        contentPadding = PaddingValues(horizontal = MaodouDesign.Spacing.rowGutter, vertical = MaodouDesign.Spacing.tight),
                    )
                    Spacer(Modifier.width(MaodouDesign.Spacing.xs))
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .imePadding()
                .padding(
                    top = innerPadding.calculateTopPadding(),
                    // 二级页：内容避让系统导航栏，滚到底不压字。
                    bottom = rememberSecondaryScreenBottomPadding(),
                ),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(activePaint.colorScheme.surfaceContainerLow)
                    .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.compact),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Outlined.Info,
                    contentDescription = null,
                    tint = activePaint.colorScheme.primary,
                    modifier = Modifier.size(MaodouDesign.Size.iconSmall),
                )
                Spacer(Modifier.width(MaodouDesign.Spacing.sm))
                Text(
                    text = stringResource(R.string.settings_theme_workbench_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = activePaint.chatPalette.textSecondary,
                )
            }
            HorizontalDivider(color = activePaint.colorScheme.outlineVariant.copy(alpha = 0.35f))

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(scrollState)
                    .padding(horizontal = MaodouDesign.Spacing.screenHorizontal, vertical = MaodouDesign.Spacing.rowGutter),
                verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.rowGutter),
            ) {
                componentOrder.forEachIndexed { index, componentId ->
                    val isBeingDragged = draggedIndex == index
                    val elevation by animateDpAsState(
                        targetValue = if (isBeingDragged) MaodouDesign.Elevation.dialog else MaodouDesign.Elevation.subtle,
                        animationSpec = spring(dampingRatio = 0.75f, stiffness = 400f),
                        label = "widgetElevation",
                    )
                    val scale by animateFloatAsState(
                        targetValue = if (isBeingDragged) 1.03f else 1f,
                        animationSpec = spring(dampingRatio = 0.75f, stiffness = 400f),
                        label = "widgetScale",
                    )

                    DraggableWidgetWrapper(
                        title = when (themeWorkbenchWidgetKind(componentId)) {
                            ThemeWorkbenchWidgetKind.BUBBLE -> stringResource(R.string.settings_theme_widget_bubble_title)
                            ThemeWorkbenchWidgetKind.PROFILE -> stringResource(R.string.settings_theme_widget_profile_title)
                            ThemeWorkbenchWidgetKind.ACTIONS -> stringResource(R.string.settings_theme_widget_actions_title)
                            ThemeWorkbenchWidgetKind.STATS -> stringResource(R.string.settings_theme_widget_stats_title)
                            ThemeWorkbenchWidgetKind.CUSTOM -> stringResource(R.string.settings_theme_widget_custom_title)
                        },
                        subtitle = when (themeWorkbenchWidgetKind(componentId)) {
                            ThemeWorkbenchWidgetKind.BUBBLE -> stringResource(R.string.settings_theme_widget_bubble_subtitle)
                            ThemeWorkbenchWidgetKind.PROFILE -> stringResource(R.string.settings_theme_widget_profile_subtitle)
                            ThemeWorkbenchWidgetKind.ACTIONS -> stringResource(R.string.settings_theme_widget_actions_subtitle)
                            ThemeWorkbenchWidgetKind.STATS -> stringResource(R.string.settings_theme_widget_stats_subtitle)
                            ThemeWorkbenchWidgetKind.CUSTOM -> ""
                        },
                        paint = activePaint,
                        cardShape = cardShape,
                        elevation = elevation,
                        scale = scale,
                        isBeingDragged = isBeingDragged,
                        offsetY = if (isBeingDragged) dragOffsetY else 0f,
                        onDragStart = {
                            draggedIndex = index
                            dragOffsetY = 0f
                        },
                        onDrag = { deltaY ->
                            dragOffsetY += deltaY
                            // 向下换位：越过相邻项高度的一半即换；向上换位同理。缺实测高度时回落到
                            // 240px（旧绝对值），保证首帧也能换位。
                            val downThreshold = (itemHeights[componentOrder.getOrNull(index + 1)] ?: 240) * 0.5f
                            val upThreshold = (itemHeights[componentOrder.getOrNull(index - 1)] ?: 240) * 0.5f
                            if (dragOffsetY > downThreshold && index < componentOrder.size - 1) {
                                val mutable = componentOrder.toMutableList()
                                val item = mutable.removeAt(index)
                                mutable.add(index + 1, item)
                                componentOrder = mutable
                                draggedIndex = index + 1
                                dragOffsetY -= downThreshold
                            } else if (dragOffsetY < -upThreshold && index > 0) {
                                val mutable = componentOrder.toMutableList()
                                val item = mutable.removeAt(index)
                                mutable.add(index - 1, item)
                                componentOrder = mutable
                                draggedIndex = index - 1
                                dragOffsetY += upThreshold
                            }
                        },
                        onDragEnd = {
                            draggedIndex = -1
                            dragOffsetY = 0f
                        },
                        onHeightChanged = { px -> itemHeights[componentId] = px },
                    ) {
                        when (themeWorkbenchWidgetKind(componentId)) {
                            ThemeWorkbenchWidgetKind.BUBBLE -> ChatBubblePreviewWidget(activePaint, bubbleShape)
                            ThemeWorkbenchWidgetKind.PROFILE -> ContactProfileWidget(activePaint, cardShape)
                            ThemeWorkbenchWidgetKind.ACTIONS -> QuickActionsWidget(activePaint, cardShape)
                            ThemeWorkbenchWidgetKind.STATS -> StatsTileWidget(activePaint, cardShape)
                            ThemeWorkbenchWidgetKind.CUSTOM -> {}
                        }
                    }
                }
                Spacer(Modifier.height(MaodouDesign.Spacing.lg))
            }
        }
    }
}
