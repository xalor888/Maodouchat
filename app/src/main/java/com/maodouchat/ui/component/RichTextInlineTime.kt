package com.maodouchat.ui.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle

/**
 * 普通文本气泡的正文（可选带 TG 式行尾时间戳）。
 *
 * 改前这段 `buildAnnotatedString` 直接写在组合体内：每次重组都重建 AnnotatedString
 * 和它的 span 列表。滚动时每个可见气泡每帧都在重组，这是每帧的固定分配。
 * 现在按「正文 + 时间戳 + 时间戳颜色」缓存——三者不变就复用同一实例。
 */
@Composable
internal fun rememberInlineTimestampedText(
    cleanText: String,
    inlineTimeSuffix: String?,
    inlineTimeColor: Color,
): AnnotatedString = remember(cleanText, inlineTimeSuffix, inlineTimeColor) {
    if (inlineTimeSuffix == null) {
        AnnotatedString(cleanText)
    } else {
        buildAnnotatedString {
            append(cleanText)
            // 两空格间隔 + 12sp 次色，与正文同段落自然折行（TG 式行尾时间戳）。
            append("  ")
            withStyle(SpanStyle(fontSize = bubbleInlineTimeFontSize, color = inlineTimeColor)) {
                append(inlineTimeSuffix)
            }
        }
    }
}
