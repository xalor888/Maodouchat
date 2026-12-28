package com.maodouchat.ui.component

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.buildAnnotatedString

/** Markdown 行内渲染：按首字符分派至语法规则、波浪标签注册表与链接扫描器。 */
internal fun inlineMarkdown(
    text: String,
    baseColor: Color,
    onLinkClick: (String) -> Unit = {},
    linkColor: Color = DefaultMarkdownLinkColor,
): AnnotatedString = buildAnnotatedString {
    var index = 0
    var plainStart = 0
    val flushPlain = {
        if (plainStart < index) {
            append(text, plainStart, index)
            plainStart = index
        }
    }
    while (index < text.length) {
        val nextIndex = when (text[index]) {
            '~' -> {
                val delimited = tryAppendDelimitedRule(text, index, baseColor, flushPlain)
                if (delimited != INLINE_RULE_NOT_MATCHED) {
                    delimited
                } else {
                    tryAppendInlineTag(text, index, baseColor, flushPlain)
                }
            }
            '[' -> {
                val delimited = tryAppendDelimitedRule(text, index, baseColor, flushPlain)
                if (delimited != INLINE_RULE_NOT_MATCHED) {
                    delimited
                } else {
                    tryAppendMarkdownLink(text, index, linkColor, onLinkClick, flushPlain)
                }
            }
            'h' -> tryAppendBareUrl(text, index, linkColor, onLinkClick, flushPlain)
            else -> tryAppendDelimitedRule(text, index, baseColor, flushPlain)
        }
        if (nextIndex >= 0) {
            index = nextIndex
            plainStart = nextIndex
        } else {
            index++
        }
    }
    flushPlain()
}
