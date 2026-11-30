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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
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
    val familyPref by ThemePreferences.family.collectAsState()
    val isDark = LocalDarkTheme.current
    val scrollState = rememberScrollState()

    val defaultOrder = remember { listOf("bubble", "profile", "actions", "stats") }
    var componentOrder by remember { mutableStateOf(defaultOrder) }
    var draggedIndex by remember { mutableIntStateOf(-1) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }

    val themeFamily = ThemeFamily.normalize(familyPref)
    val activePaint = remember(themeFamily, isDark) {
        resolveThemePaint(themeFamily, isDark)
    }
    val bubbleShape = remember(themeFamily) {
        bubbleShapesFor("default", themeFamily)
    }
    val cardShape = MaodouDesign.DesignShapes.card

    GlassScaffold(
        containerColor = activePaint.colorScheme.background,
        topBar = {
            GlassTopBar(
                title = "组件排版工作台",
                onBack = onBack,
                scrollState = scrollState,
                largeTitle = false,
                actions = {
                    IconButton(
                        onClick = {
                            componentOrder = defaultOrder
                            Toast.makeText(context, "已重置为默认排序", Toast.LENGTH_SHORT).show()
                        },
                    ) {
                        Icon(
                            Icons.Outlined.Refresh,
                            contentDescription = "重置",
                            tint = activePaint.chatPalette.textSecondary,
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                    LinearActionButton(
                        text = "保存",
                        onClick = {
                            Toast.makeText(context, "组件布局顺序已保存", Toast.LENGTH_SHORT).show()
                        },
                        containerColor = activePaint.colorScheme.primary,
                        contentColor = activePaint.colorScheme.onPrimary,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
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
                .padding(top = innerPadding.calculateTopPadding()),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(activePaint.colorScheme.surfaceContainerLow)
                    .padding(horizontal = MaodouDesign.Spacing.lg, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Outlined.Info,
                    contentDescription = null,
                    tint = activePaint.colorScheme.primary,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(MaodouDesign.Spacing.sm))
                Text(
                    text = "长按右侧手柄 ≡ 上下拖拽，即可调整组件在界面中的排列层叠顺序",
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
                    .padding(horizontal = MaodouDesign.Spacing.screenHorizontal, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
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
                            ThemeWorkbenchWidgetKind.BUBBLE -> "聊天消息气泡微件"
                            ThemeWorkbenchWidgetKind.PROFILE -> "联系人卡片微件"
                            ThemeWorkbenchWidgetKind.ACTIONS -> "快捷操作控制微件"
                            ThemeWorkbenchWidgetKind.STATS -> "核心指标概览微件"
                            ThemeWorkbenchWidgetKind.CUSTOM -> "自定义微件"
                        },
                        subtitle = when (themeWorkbenchWidgetKind(componentId)) {
                            ThemeWorkbenchWidgetKind.BUBBLE -> "展示消息时间线气泡排版与圆角"
                            ThemeWorkbenchWidgetKind.PROFILE -> "展示头像徽章与在线状态"
                            ThemeWorkbenchWidgetKind.ACTIONS -> "展示线性弹性微动效常用按钮"
                            ThemeWorkbenchWidgetKind.STATS -> "展示安全状态与加密消息统计"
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
                            val thresholdPx = 220f
                            if (dragOffsetY > thresholdPx && index < componentOrder.size - 1) {
                                val mutable = componentOrder.toMutableList()
                                val item = mutable.removeAt(index)
                                mutable.add(index + 1, item)
                                componentOrder = mutable
                                draggedIndex = index + 1
                                dragOffsetY -= thresholdPx
                            } else if (dragOffsetY < -thresholdPx && index > 0) {
                                val mutable = componentOrder.toMutableList()
                                val item = mutable.removeAt(index)
                                mutable.add(index - 1, item)
                                componentOrder = mutable
                                draggedIndex = index - 1
                                dragOffsetY += thresholdPx
                            }
                        },
                        onDragEnd = {
                            draggedIndex = -1
                            dragOffsetY = 0f
                        },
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
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}
