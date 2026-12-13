package com.maodouchat.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp
import com.maodouchat.ui.theme.MaodouDesign

/**
 * 围栏代码块：聊天正文按原样折行；AI 回复开启 [horizontalScrollAfterLayout] 后
 * 单行代码横向滚动，长行不折、不撑破气泡。
 */
@Composable
internal fun MarkdownCodeBlock(
    code: String,
    bodyColor: Color,
    codeBackground: Color,
    allowSelection: Boolean,
    horizontalScrollAfterLayout: Boolean
) {
    val codeModifier = Modifier
        .then(if (horizontalScrollAfterLayout) Modifier else Modifier.fillMaxWidth())
        .padding(vertical = MaodouDesign.Spacing.xs)
        .background(codeBackground, RoundedCornerShape(MaodouDesign.Radius.sm))
        .padding(MaodouDesign.Spacing.compact)
    val block: @Composable () -> Unit = {
        Text(
            text = code,
            softWrap = !horizontalScrollAfterLayout,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontFamily = FontFamily.Monospace,
                lineHeight = 20.sp
            ),
            color = bodyColor,
            modifier = codeModifier
        )
    }
    val content: @Composable () -> Unit = if (horizontalScrollAfterLayout) {
        {
            Box(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
            ) {
                block()
            }
        }
    } else {
        block
    }
    if (allowSelection) {
        SelectionContainer { content() }
    } else {
        content()
    }
}
