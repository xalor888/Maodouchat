package com.maodouchat.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.maodouchat.domain.messaging.MdBlock
import com.maodouchat.domain.messaging.parseMarkdownBlocks
import com.maodouchat.ui.theme.MaodouDesign

/**
 * Inline Markdown 解析需扫描整段文本，此前每次重组都重跑。
 * 按 (text, bodyColor, linkColor) remember；onLinkClick 用 rememberUpdatedState 保持最新引用。
 */
@Composable
private fun rememberMarkdownInline(
    text: String,
    baseColor: Color,
    onLinkClick: (String) -> Unit,
    linkColor: Color,
): AnnotatedString {
    val currentOnLinkClick = rememberUpdatedState(onLinkClick)
    return remember(text, baseColor, linkColor) {
        inlineMarkdown(text, baseColor, { url -> currentOnLinkClick.value(url) }, linkColor)
    }
}

/**
 * Lightweight chat Markdown subset:
 * headings, bold, italic, strike, inline code, fenced code, links, lists, quotes.
 * No HTML. Safe for E2EE plaintext after local decrypt.
 */
@Composable
fun MarkdownMessageContent(
    text: String,
    isOwnMessage: Boolean,
    modifier: Modifier = Modifier,
    /** 点击消息内 URL 时回调（scheme 白名单与密聊外链拦截由调用方负责）。 */
    onLinkClick: (String) -> Unit = {},
    allowSelection: Boolean = true,
    /** AI 回复里的长代码块横向滚动，不折行、不撑破气泡；聊天正文默认保持折行。 */
    horizontalCodeScroll: Boolean = false
) {
    val tokens = rememberBubblePaletteColors(isOwnMessage = isOwnMessage)
    val bodyColor = tokens.primaryText
    val codeBg = tokens.codeBackground
    val linkColor = tokens.linkColor
    val blocks = remember(text) { parseMarkdownBlocks(text) }
    Column(modifier = modifier) {
        blocks.forEach { block ->
            when (block) {
                                is MdBlock.Hr -> {
                    androidx.compose.material3.HorizontalDivider(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = MaodouDesign.Spacing.sm),
                        color = bodyColor.copy(alpha = 0.25f)
                    )
                }
                is MdBlock.Table -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = MaodouDesign.Spacing.xs)
                            .background(codeBg, RoundedCornerShape(MaodouDesign.Radius.sm))
                            .padding(MaodouDesign.Spacing.sm)
                    ) {
                        block.rows.forEachIndexed { ri, row ->
                            Text(
                                text = row.joinToString(" | "),
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontWeight = if (ri == 0) FontWeight.Bold else FontWeight.Normal,
                                    fontFamily = FontFamily.Monospace,
                                    lineHeight = 18.sp
                                ),
                                color = bodyColor,
                                modifier = Modifier.padding(vertical = MaodouDesign.Spacing.xxs)
                            )
                        }
                    }
                }
                is MdBlock.Code -> {
                    MarkdownCodeBlock(
                        code = block.code,
                        bodyColor = bodyColor,
                        codeBackground = codeBg,
                        allowSelection = allowSelection,
                        horizontalScrollAfterLayout = horizontalCodeScroll
                    )
                }
                is MdBlock.Quote -> {
                    Text(
                        text = rememberMarkdownInline(block.text, bodyColor, onLinkClick, linkColor),
                        style = MaterialTheme.typography.bodyLarge.copy(
                            lineHeight = 22.sp,
                            fontStyle = FontStyle.Italic
                        ),
                        color = bodyColor.copy(alpha = 0.9f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = MaodouDesign.Spacing.xxs)
                            .background(codeBg, RoundedCornerShape(4.dp))
                            .padding(start = MaodouDesign.Spacing.compact, top = MaodouDesign.Spacing.xs, end = MaodouDesign.Spacing.sm, bottom = MaodouDesign.Spacing.xs)
                    )
                }
                is MdBlock.Heading -> {
                    Text(
                        text = rememberMarkdownInline(block.text, bodyColor, onLinkClick, linkColor),
                        style = when (block.level) {
                            1 -> MaterialTheme.typography.titleLarge
                            2 -> MaterialTheme.typography.titleMedium
                            else -> MaterialTheme.typography.titleSmall
                        }.copy(fontWeight = FontWeight.Bold, lineHeight = 24.sp),
                        color = bodyColor,
                        modifier = Modifier.padding(vertical = MaodouDesign.Spacing.xxs)
                    )
                }
                is MdBlock.ListItem -> {
                    Text(
                        text = rememberMarkdownInline("${block.bullet} ${block.text}", bodyColor, onLinkClick, DefaultMarkdownLinkColor),
                        style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 22.sp),
                        color = bodyColor,
                        modifier = Modifier.padding(vertical = 1.dp)
                    )
                }
                is MdBlock.Paragraph -> {
                    Text(
                        text = rememberMarkdownInline(block.text, bodyColor, onLinkClick, linkColor),
                        style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 22.sp),
                        color = bodyColor
                    )
                }
            }
        }
    }
}
