package com.maodouchat.ui.component

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.sp

internal const val INLINE_RULE_NOT_MATCHED = -1
internal const val INLINE_RULE_UNCLOSED = -2

private data class DelimitedInlineRule(
    val open: String,
    val close: String,
    val style: (Color) -> SpanStyle,
)

private val DELIMITED_INLINE_RULES: List<DelimitedInlineRule> = listOf(
    DelimitedInlineRule(
        open = "**",
        close = "**",
        style = { baseColor -> SpanStyle(fontWeight = FontWeight.Bold, color = baseColor) },
    ),
    DelimitedInlineRule(
        open = "~~cite:",
        close = "~~",
        style = { baseColor ->
            SpanStyle(fontStyle = FontStyle.Italic, color = baseColor.copy(alpha = 0.85f))
        },
    ),
    DelimitedInlineRule(
        open = "~~sub:",
        close = "~~",
        style = { baseColor ->
            SpanStyle(
                fontSize = 11.sp,
                color = baseColor.copy(alpha = 0.9f),
                baselineShift = BaselineShift(-0.25f),
            )
        },
    ),
    DelimitedInlineRule(
        open = "~~",
        close = "~~",
        style = { baseColor ->
            SpanStyle(textDecoration = TextDecoration.LineThrough, color = baseColor)
        },
    ),
    DelimitedInlineRule(
        open = "||",
        close = "||",
        style = { baseColor ->
            SpanStyle(
                color = baseColor.copy(alpha = 0.02f),
                background = baseColor.copy(alpha = 0.55f),
                fontWeight = FontWeight.Medium,
            )
        },
    ),
    DelimitedInlineRule(
        open = "==",
        close = "==",
        style = { baseColor ->
            SpanStyle(
                background = baseColor.copy(alpha = 0.18f),
                color = baseColor,
                fontWeight = FontWeight.Medium,
            )
        },
    ),
    DelimitedInlineRule(
        open = "++",
        close = "++",
        style = { baseColor ->
            SpanStyle(textDecoration = TextDecoration.Underline, color = baseColor)
        },
    ),
    DelimitedInlineRule(
        open = "^sup:",
        close = "^",
        style = { baseColor ->
            SpanStyle(
                fontSize = 11.sp,
                color = baseColor.copy(alpha = 0.9f),
                baselineShift = BaselineShift(0.35f),
            )
        },
    ),
    DelimitedInlineRule(
        open = "[[",
        close = "]]",
        style = { baseColor ->
            SpanStyle(
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                background = baseColor.copy(alpha = 0.12f),
                color = baseColor,
            )
        },
    ),
    DelimitedInlineRule(
        open = "%%",
        close = "%%",
        style = { baseColor ->
            SpanStyle(
                background = baseColor.copy(alpha = 0.16f),
                color = baseColor,
                fontWeight = FontWeight.Medium,
            )
        },
    ),
    DelimitedInlineRule(
        open = "__",
        close = "__",
        style = { baseColor ->
            SpanStyle(textDecoration = TextDecoration.Underline, color = baseColor)
        },
    ),
    DelimitedInlineRule(
        open = "`",
        close = "`",
        style = { baseColor ->
            SpanStyle(
                fontFamily = FontFamily.Monospace,
                background = Color.Black.copy(alpha = 0.12f),
                color = baseColor,
            )
        },
    ),
    DelimitedInlineRule(
        open = "*",
        close = "*",
        style = { baseColor -> SpanStyle(fontStyle = FontStyle.Italic, color = baseColor) },
    ),
)

private val DELIMITED_RULES_BY_FIRST_CHAR: Map<Char, List<DelimitedInlineRule>> =
    DELIMITED_INLINE_RULES.groupBy { it.open.first() }

internal fun AnnotatedString.Builder.tryAppendDelimitedRule(
    text: String,
    start: Int,
    baseColor: Color,
    beforeEmit: () -> Unit,
): Int {
    val candidates = DELIMITED_RULES_BY_FIRST_CHAR[text[start]] ?: return INLINE_RULE_NOT_MATCHED
    val matchedRule = candidates.firstOrNull { text.startsWith(it.open, start) }
        ?: return INLINE_RULE_NOT_MATCHED
    val contentStart = start + matchedRule.open.length
    val closeIndex = text.indexOf(matchedRule.close, contentStart)
    if (closeIndex <= start) return INLINE_RULE_UNCLOSED
    beforeEmit()
    withStyle(matchedRule.style(baseColor)) {
        append(text.substring(contentStart, closeIndex))
    }
    return closeIndex + matchedRule.close.length
}
