package com.maodouchat.ui.screen.chatdetail

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.maodouchat.theme.ChatPalette
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign

/**
 * W33 P2-2：聊天详情日期分隔胶囊。
 *
 * 底色与文字由**同一个 Text 节点**在一次 draw 里绘制，不套 AnimatedVisibility /
 * Crossfade，也不对文字色做任何渐变——这样进入动画的首帧就不可能「只有底没有字」。
 * 之前的实现把文字色接到 `inverseOnSurface`（深色方案下是 #1A1A1A）再压在半透明深底上，
 * 首帧测到 1.00:1（等于没有字）；#2363 已换成 ChatPalette 的 systemMessageText。
 * 这里把绘制单独抽出来并加 [dateSeparatorTextColor]/[dateSeparatorBackgroundColor]
 * 两个纯函数，回归测试直接断言颜色契约，避免以后又接回 Material 的反色槽位。
 */
@Composable
internal fun DateSeparatorCapsule(label: String, modifier: Modifier = Modifier) {
    val palette = LocalChatPalette.current
    Text(
        label,
        // TG：Theme.java:8414 chat_actionTextPaint = dp(max(16, fontSize) − 2) = 14dp，
        // Theme.java:8132 加粗——此前跟 M3 labelMedium(12sp)/Medium 走
        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
        color = dateSeparatorTextColor(palette),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .widthIn(max = MaodouDesign.Size.chatActionMaxWidth)
            .background(dateSeparatorBackgroundColor(palette), RoundedCornerShape(percent = 50))
        .padding(horizontal = MaodouDesign.Spacing.md, vertical = MaodouDesign.Spacing.hairline)
    )
}

/** 日期胶囊文字色：必须取 ChatPalette，跟着壁纸/深浅方案走。 */
internal fun dateSeparatorTextColor(palette: ChatPalette): Color = palette.systemMessageText

/** 日期胶囊底色：自带 alpha 通道，不能再乘 alpha（否则浅色下又回到 1.15:1）。 */
internal fun dateSeparatorBackgroundColor(palette: ChatPalette): Color = palette.systemMessageBackground
