package com.maodouchat.ui.component

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.LinkInteractionListener
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle

internal val DefaultMarkdownLinkColor = Color(0xFF0B57D0)

private fun isUrlStopChar(ch: Char): Boolean =
    ch.isWhitespace() || ch == '<' || ch == '>' || ch == '"' || ch == '\''

private fun isUrlTrailingPunctuation(ch: Char): Boolean =
    ch == '.' || ch == ',' || ch == ';' || ch == ':' ||
        ch == '!' || ch == '?' || ch == ')' || ch == ']' || ch == '}'

internal fun scanBareUrlEnd(text: String, start: Int): Int {
    if (!text.startsWith("http://", start) && !text.startsWith("https://", start)) {
        return INLINE_RULE_NOT_MATCHED
    }
    var endUrl = start
    while (endUrl < text.length && !isUrlStopChar(text[endUrl])) {
        endUrl++
    }
    while (endUrl > start && isUrlTrailingPunctuation(text[endUrl - 1])) {
        endUrl--
    }
    return endUrl
}

internal fun AnnotatedString.Builder.tryAppendMarkdownLink(
    text: String,
    start: Int,
    linkColor: Color,
    onLinkClick: (String) -> Unit,
    beforeEmit: () -> Unit,
): Int {
    val closeBracket = text.indexOf("](", start)
    val closeParen = if (closeBracket > start) text.indexOf(')', closeBracket + 2) else -1
    if (closeBracket <= start || closeParen <= closeBracket) return INLINE_RULE_NOT_MATCHED
    val label = text.substring(start + 1, closeBracket)
    val linkUrl = text.substring(closeBracket + 2, closeParen)
    beforeEmit()
    withLink(
        LinkAnnotation.Clickable(
            tag = linkUrl,
            linkInteractionListener = LinkInteractionListener { onLinkClick(linkUrl) },
        )
    ) {
        withStyle(
            SpanStyle(
                color = linkColor,
                textDecoration = TextDecoration.Underline,
                fontWeight = FontWeight.Medium,
            )
        ) {
            append(label)
        }
    }
    return closeParen + 1
}

internal fun AnnotatedString.Builder.tryAppendBareUrl(
    text: String,
    start: Int,
    linkColor: Color,
    onLinkClick: (String) -> Unit,
    beforeEmit: () -> Unit,
): Int {
    val endUrl = scanBareUrlEnd(text, start)
    if (endUrl < 0) return INLINE_RULE_NOT_MATCHED
    val url = text.substring(start, endUrl)
    beforeEmit()
    withLink(
        LinkAnnotation.Clickable(
            tag = url,
            linkInteractionListener = LinkInteractionListener { onLinkClick(url) },
        )
    ) {
        withStyle(
            SpanStyle(
                color = linkColor,
                textDecoration = TextDecoration.Underline,
            )
        ) {
            append(url)
        }
    }
    return endUrl
}
