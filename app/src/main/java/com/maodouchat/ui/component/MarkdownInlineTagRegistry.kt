package com.maodouchat.ui.component

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle

internal enum class InlineTagClosingMode {
    CLOSED_NON_EMPTY,
    CLOSED_ALLOW_EMPTY,
    OPEN_ENDED,
}

internal data class InlineTagStyle(
    val color: Color? = null,
    val baseAlpha: Float = 1f,
    val fontWeight: FontWeight? = null,
    val fontStyle: FontStyle? = null,
    val fontFamily: FontFamily? = null,
    val textDecoration: TextDecoration? = null,
) {
    fun toSpanStyle(baseColor: Color): SpanStyle = SpanStyle(
        color = color ?: if (baseAlpha == 1f) baseColor else baseColor.copy(alpha = baseAlpha),
        fontWeight = fontWeight,
        fontStyle = fontStyle,
        fontFamily = fontFamily,
        textDecoration = textDecoration,
    )
}

internal data class InlineTagSpec(
    val closingMode: InlineTagClosingMode,
    val style: InlineTagStyle,
    val bodyPrefix: String = "",
)

private fun closedTag(
    color: Color? = null,
    baseAlpha: Float = 1f,
    fontWeight: FontWeight? = null,
    fontStyle: FontStyle? = null,
    fontFamily: FontFamily? = null,
    textDecoration: TextDecoration? = null,
    bodyPrefix: String = "",
    allowEmpty: Boolean = false,
): InlineTagSpec = InlineTagSpec(
    closingMode = if (allowEmpty) InlineTagClosingMode.CLOSED_ALLOW_EMPTY else InlineTagClosingMode.CLOSED_NON_EMPTY,
    style = InlineTagStyle(
        color = color,
        baseAlpha = baseAlpha,
        fontWeight = fontWeight,
        fontStyle = fontStyle,
        fontFamily = fontFamily,
        textDecoration = textDecoration,
    ),
    bodyPrefix = bodyPrefix,
)

private fun openTag(
    color: Color,
    fontWeight: FontWeight? = null,
    fontStyle: FontStyle? = null,
): InlineTagSpec = InlineTagSpec(
    closingMode = InlineTagClosingMode.OPEN_ENDED,
    style = InlineTagStyle(
        color = color,
        fontWeight = fontWeight,
        fontStyle = fontStyle,
    ),
)

internal val INLINE_TAG_SPECS: Map<String, InlineTagSpec> = mapOf(
    "pin" to closedTag(fontWeight = FontWeight.Bold, textDecoration = TextDecoration.Underline),
    "at" to closedTag(color = Color(0xFF4FC3F7), fontWeight = FontWeight.SemiBold, bodyPrefix = "@"),
    "inv" to closedTag(color = Color(0xFFAED581), fontFamily = FontFamily.Monospace),
    "nudge" to closedTag(color = Color(0xFFFFAB91), fontWeight = FontWeight.SemiBold),
    "code" to closedTag(color = Color(0xFF80DEEA), fontFamily = FontFamily.Monospace),
    "qr" to closedTag(color = Color(0xFF81D4FA), fontWeight = FontWeight.SemiBold),
    "card" to closedTag(color = Color(0xFFCE93D8), fontFamily = FontFamily.Monospace),
    "blur" to closedTag(color = Color(0xFFB0BEC5), fontStyle = FontStyle.Italic),
    "dl" to closedTag(color = Color(0xFF90CAF9), fontWeight = FontWeight.Medium),
    "loc" to closedTag(color = Color(0xFFA5D6A7), fontWeight = FontWeight.SemiBold),
    "file" to closedTag(color = Color(0xFFFFCC80), fontFamily = FontFamily.Monospace),
    "sec" to closedTag(color = Color(0xFFEF9A9A), fontWeight = FontWeight.Bold),
    "wm" to closedTag(color = Color(0xFFB39DDB), fontStyle = FontStyle.Italic),
    "img" to closedTag(color = Color(0xFF80CBC4), fontWeight = FontWeight.SemiBold),
    "vid" to closedTag(color = Color(0xFFEF9A9A), fontWeight = FontWeight.SemiBold),
    "sum" to closedTag(color = Color(0xFF9FA8DA), fontStyle = FontStyle.Italic),
    "rw" to closedTag(color = Color(0xFFFFE082), fontFamily = FontFamily.Monospace),
    "draft" to closedTag(baseAlpha = 0.88f, fontStyle = FontStyle.Italic),
    "tr" to closedTag(color = Color(0xFF64B5F6), fontWeight = FontWeight.Medium),
    "poll" to closedTag(color = Color(0xFF81C784), fontWeight = FontWeight.SemiBold),
    "app" to closedTag(baseAlpha = 0.9f, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace),
    "lock" to closedTag(baseAlpha = 0.92f, fontWeight = FontWeight.Medium, fontFamily = FontFamily.Monospace),
    "warn" to closedTag(color = Color(0xFFFFB74D), fontWeight = FontWeight.SemiBold),
    "tip" to closedTag(baseAlpha = 0.9f, fontWeight = FontWeight.Medium),
    "note" to closedTag(baseAlpha = 0.85f, fontStyle = FontStyle.Italic),
    "abbr" to closedTag(baseAlpha = 0.9f, fontWeight = FontWeight.SemiBold),
    "cite" to closedTag(baseAlpha = 0.85f, fontStyle = FontStyle.Italic, allowEmpty = true),
    "df" to openTag(color = Color(0xFF6A1B9A), fontWeight = FontWeight.SemiBold),
    "sm" to openTag(color = Color(0xFF00695C), fontStyle = FontStyle.Italic),
    "gf" to openTag(color = Color(0xFFE65100), fontWeight = FontWeight.SemiBold),
    "vc" to openTag(color = Color(0xFF1565C0), fontWeight = FontWeight.SemiBold),
    "vd" to openTag(color = Color(0xFFAD1457), fontWeight = FontWeight.SemiBold),
    "wp" to openTag(color = Color(0xFF00897B), fontWeight = FontWeight.SemiBold),
    "fs" to openTag(color = Color(0xFF5D4037), fontStyle = FontStyle.Italic),
    "ur" to openTag(color = Color(0xFFC62828), fontWeight = FontWeight.SemiBold),
    "rg" to openTag(color = Color(0xFF6A1B9A), fontStyle = FontStyle.Italic),
    "sd" to openTag(color = Color(0xFF0277BD), fontWeight = FontWeight.SemiBold),
    "pv" to openTag(color = Color(0xFF546E7A), fontStyle = FontStyle.Italic),
    "ph" to openTag(color = Color(0xFF2E7D32), fontWeight = FontWeight.SemiBold),
    "tk" to openTag(color = Color(0xFFEF6C00), fontStyle = FontStyle.Italic),
    "qd" to openTag(color = Color(0xFF37474F), fontWeight = FontWeight.SemiBold),
    "oa" to openTag(color = Color(0xFF00695C), fontStyle = FontStyle.Italic),
    "cl" to openTag(color = Color(0xFF00838F), fontWeight = FontWeight.SemiBold),
    "hz" to openTag(color = Color(0xFF6A1B9A), fontStyle = FontStyle.Italic),
    "an" to openTag(color = Color(0xFF283593), fontWeight = FontWeight.SemiBold),
    "nv" to openTag(color = Color(0xFF00838F), fontStyle = FontStyle.Italic),
    "sh" to openTag(color = Color(0xFFC62828), fontWeight = FontWeight.SemiBold),
    "cp" to openTag(color = Color(0xFF6A1B9A), fontWeight = FontWeight.SemiBold),
    "ex" to openTag(color = Color(0xFFAD1457), fontWeight = FontWeight.SemiBold),
    "lw" to openTag(color = Color(0xFFB71C1C), fontWeight = FontWeight.Bold),
    "fw" to openTag(color = Color(0xFF1565C0), fontWeight = FontWeight.SemiBold),
    "ce" to openTag(color = Color(0xFF2E7D32), fontWeight = FontWeight.SemiBold),
    "vf" to openTag(color = Color(0xFF4A148C), fontWeight = FontWeight.Bold),
    "ss" to openTag(color = Color(0xFF00695C), fontWeight = FontWeight.SemiBold),
    "pq" to openTag(color = Color(0xFF283593), fontWeight = FontWeight.SemiBold),
    "cr" to openTag(color = Color(0xFF37474F), fontWeight = FontWeight.Bold),
    "mk" to openTag(color = Color(0xFF5D4037), fontWeight = FontWeight.SemiBold),
    "ft" to openTag(color = Color(0xFF00695C), fontStyle = FontStyle.Italic),
    "sr" to openTag(color = Color(0xFF4527A0), fontWeight = FontWeight.SemiBold),
    "ll" to openTag(color = Color(0xFF0277BD), fontWeight = FontWeight.SemiBold),
    "pm" to openTag(color = Color(0xFF546E7A), fontStyle = FontStyle.Italic),
    "uf" to openTag(color = Color(0xFFBF360C), fontWeight = FontWeight.Bold),
    "rx" to openTag(color = Color(0xFF6A1B9A), fontWeight = FontWeight.SemiBold),
    "st" to openTag(color = Color(0xFFF9A825), fontStyle = FontStyle.Italic),
    "mf" to openTag(color = Color(0xFF37474F), fontWeight = FontWeight.Bold),
    "tp" to openTag(color = Color(0xFF00838F), fontStyle = FontStyle.Italic),
    "rr" to openTag(color = Color(0xFFAD1457), fontWeight = FontWeight.SemiBold),
    "ps" to openTag(color = Color(0xFF6A1B9A), fontStyle = FontStyle.Italic),
    "ls" to openTag(color = Color(0xFF5D4037), fontWeight = FontWeight.SemiBold),
    "rc" to openTag(color = Color(0xFF455A64), fontStyle = FontStyle.Italic),
    "az" to openTag(color = Color(0xFF3949AB), fontWeight = FontWeight.SemiBold),
    "ga" to openTag(color = Color(0xFF00838F), fontStyle = FontStyle.Italic),
    "sg" to openTag(color = Color(0xFF00897B), fontWeight = FontWeight.SemiBold),
    "tx" to openTag(color = Color(0xFF5E35B1), fontStyle = FontStyle.Italic),
)

private val MAX_INLINE_TAG_NAME_LENGTH: Int = INLINE_TAG_SPECS.keys.maxOf { it.length }

private fun findTagColonIndex(text: String, start: Int): Int {
    val limit = (start + MAX_INLINE_TAG_NAME_LENGTH + 1).coerceAtMost(text.length - 1)
    var cursor = start + 1
    while (cursor <= limit) {
        val ch = text[cursor]
        if (ch == ':') return cursor
        if (ch !in 'a'..'z') return -1
        cursor++
    }
    return -1
}

internal fun AnnotatedString.Builder.tryAppendInlineTag(
    text: String,
    start: Int,
    baseColor: Color,
    beforeEmit: () -> Unit,
): Int {
    val colonIndex = findTagColonIndex(text, start)
    if (colonIndex <= start + 1) return INLINE_RULE_NOT_MATCHED
    val spec = INLINE_TAG_SPECS[text.substring(start + 1, colonIndex)]
        ?: return INLINE_RULE_NOT_MATCHED
    val contentStart = colonIndex + 1
    val tildeIndex = text.indexOf('~', contentStart)
    val bodyEnd: Int
    val nextIndex: Int
    when (spec.closingMode) {
        InlineTagClosingMode.CLOSED_NON_EMPTY -> {
            if (tildeIndex <= contentStart) return INLINE_RULE_UNCLOSED
            bodyEnd = tildeIndex
            nextIndex = tildeIndex + 1
        }
        InlineTagClosingMode.CLOSED_ALLOW_EMPTY -> {
            if (tildeIndex < contentStart) return INLINE_RULE_UNCLOSED
            bodyEnd = tildeIndex
            nextIndex = tildeIndex + 1
        }
        InlineTagClosingMode.OPEN_ENDED -> {
            bodyEnd = if (tildeIndex < 0) text.length else tildeIndex
            nextIndex = if (tildeIndex >= 0) tildeIndex + 1 else text.length
        }
    }
    beforeEmit()
    withStyle(spec.style.toSpanStyle(baseColor)) {
        if (spec.bodyPrefix.isNotEmpty()) {
            append(spec.bodyPrefix)
        }
        append(text.substring(contentStart, bodyEnd))
    }
    return nextIndex
}
