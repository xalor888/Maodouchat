package com.maodouchat.ui.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.maodouchat.R
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.ui.theme.LocalLiquidGlassBackdrop
import com.maodouchat.ui.theme.LocalLiquidGlassBlur
import com.maodouchat.ui.theme.glassSurface
import com.maodouchat.ui.theme.LocalLiquidGlassEnabled

@Composable
fun SearchBar(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    onSearch: (() -> Unit)? = null,
    focusRequester: FocusRequester? = null,
    useGlass: Boolean = false,
    onFocusChange: ((Boolean) -> Unit)? = null,
    trailingContent: (@Composable RowScope.() -> Unit)? = null
) {
    val resolvedPlaceholder = placeholder ?: stringResource(R.string.contacts_search)
    val focusManager = LocalFocusManager.current
    var isFocused by remember { mutableStateOf(false) }

    val glassEnabled = LocalLiquidGlassEnabled.current
    val glassBlur = LocalLiquidGlassBlur.current
    val backdrop = if (useGlass && glassEnabled) LocalLiquidGlassBackdrop.current else null
    val shape = RoundedCornerShape(MaodouDesign.Radius.sheet)

    val borderColor = animateColorAsState(
        targetValue = if (isFocused) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)
        } else {
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
        },
        label = "searchBarBorder"
    )
    val iconColor = animateColorAsState(
        targetValue = if (isFocused) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        label = "searchBarIcon"
    )
    val searchIconPainter = rememberVectorPainter(Icons.Rounded.Search)
    val searchIconDescription = stringResource(R.string.contacts_search)

    val baseSurface = MaterialTheme.colorScheme.surfaceContainerHigh
    val glassSurfaceModifier = Modifier.glassSurface(
        backdrop = backdrop,
        shape = shape,
        tint = baseSurface.copy(alpha = 0.68f),
        blurRadius = 6.dp * glassBlur,
        fallbackTint = baseSurface,
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(MaodouDesign.Size.buttonHeight)
            .then(glassSurfaceModifier)
            // 边框色只在 draw 阶段读：焦点颜色过渡期间只重画，不重组。
            // 几何与 Modifier.border 一致：内容之后绘制，描边内缩半个线宽。
            .drawWithContent {
                drawContent()
                val strokeWidthPx = 1.dp.toPx()
                val halfStroke = strokeWidthPx / 2f
                val borderSize = Size(
                    width = (size.width - strokeWidthPx).coerceAtLeast(0f),
                    height = (size.height - strokeWidthPx).coerceAtLeast(0f),
                )
                val outline = shape.createOutline(borderSize, layoutDirection, this)
                translate(left = halfStroke, top = halfStroke) {
                    drawOutline(
                        outline = outline,
                        color = borderColor.value,
                        style = Stroke(width = strokeWidthPx),
                    )
                }
            }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(MaodouDesign.Size.buttonHeight)
                .padding(start = MaodouDesign.Spacing.rowGutter, end = MaodouDesign.Spacing.xs),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(MaodouDesign.Size.iconCompact)
                    .semantics { contentDescription = searchIconDescription }
                    .drawBehind {
                        val drawScope = this
                        with(searchIconPainter) {
                            drawScope.draw(
                                size = drawScope.size,
                                colorFilter = ColorFilter.tint(iconColor.value),
                            )
                        }
                    }
            )
            Spacer(modifier = Modifier.width(MaodouDesign.Spacing.compact))
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.CenterStart
            ) {
                if (value.isEmpty()) {
                    Text(
                        text = resolvedPlaceholder,
                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 15.sp,
                        color = MaterialTheme.colorScheme.onSurface
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = {
                        focusManager.clearFocus()
                        onSearch?.invoke()
                    }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics { contentDescription = resolvedPlaceholder }
                        .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
                        .onFocusChanged {
                            isFocused = it.isFocused
                            onFocusChange?.invoke(it.isFocused)
                        }
                )
            }
            AnimatedVisibility(
                visible = value.isNotEmpty(),
                enter = fadeIn() + scaleIn(initialScale = 0.6f),
                exit = fadeOut() + scaleOut(targetScale = 0.6f)
            ) {
                IconButton(
                    onClick = { onValueChange("") },
                    modifier = Modifier.size(MaodouDesign.Size.buttonHeight),
                    colors = IconButtonDefaults.iconButtonColors(containerColor = Color.Transparent)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Clear,
                        contentDescription = stringResource(R.string.common_clear),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(MaodouDesign.Size.iconDense)
                    )
                }
            }
            if (trailingContent != null) {
                trailingContent()
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun SearchBarPreview() {
    MaterialTheme {
        SearchBar(
            value = "",
            onValueChange = {},
            modifier = Modifier.padding(MaodouDesign.Spacing.lg)
        )
    }
}
