package com.maodouchat.ui.component

import android.view.View
import android.view.Window
import android.view.WindowManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import coil.compose.AsyncImage
import com.maodouchat.domain.conversation.MediaViewerPolicy
import kotlinx.coroutines.launch

@Composable
fun ZoomableAsyncImage(
    model: Any?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    onSingleTap: (() -> Unit)? = null,
    secretPayload: ByteArray? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val scaleAnimatable = remember { Animatable(1f) }
    val offsetX = remember { Animatable(0f) }
    val offsetY = remember { Animatable(0f) }

    var currentScale by remember { androidx.compose.runtime.mutableFloatStateOf(1f) }
    var currentOffset by remember { androidx.compose.runtime.mutableStateOf(Offset.Zero) }

    val springSpec = spring<Float>(
        dampingRatio = Spring.DampingRatioMediumBouncy,
        stiffness = Spring.StiffnessLow
    )

    LaunchedEffect(scaleAnimatable.value) {
        currentScale = scaleAnimatable.value
    }
    // 桥接 offsetX/offsetY 到 currentOffset，否则双击缩放的回中动画无法生效（动画死代码）
    LaunchedEffect(offsetX.value, offsetY.value) {
        currentOffset = currentOffset.copy(x = offsetX.value, y = offsetY.value)
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectTransformGestures { _, pan, zoom, _ ->
                    val next = MediaViewerPolicy.clampScale(currentScale * zoom)
                    currentScale = next
                    if (next > 1.01f) {
                        currentOffset += pan
                    } else {
                        currentOffset = Offset.Zero
                    }
                }
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onDoubleTap = {
                        val target = MediaViewerPolicy.nextDoubleTapScale(currentScale)
                        scope.launch {
                            launch {
                                scaleAnimatable.animateTo(
                                    targetValue = target,
                                    animationSpec = springSpec
                                )
                            }
                            if (target <= 1.01f) {
                                launch {
                                    offsetX.animateTo(0f, springSpec)
                                    offsetY.animateTo(0f, springSpec)
                                }
                            }
                        }
                    },
                    onTap = {
                        if (currentScale > 1.05f) {
                            scope.launch {
                                launch {
                                    scaleAnimatable.animateTo(1f, springSpec)
                                }
                                launch {
                                    offsetX.animateTo(0f, springSpec)
                                    offsetY.animateTo(0f, springSpec)
                                }
                            }
                        } else {
                            onSingleTap?.invoke()
                        }
                    }
                )
            }
    ) {
        AsyncImage(
            model = when (model) {
                is String, is android.net.Uri, is java.io.File ->
                    OwnerScopedImageKeys.request(
                        context = context,
                        data = model,
                        sizeWidth = 2048,
                        sizeHeight = 2048,
                        secretPayload = secretPayload,
                    )
                else -> model
            },
            contentDescription = contentDescription,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = currentScale
                    scaleY = currentScale
                    translationX = currentOffset.x
                    translationY = currentOffset.y
                }
        )
    }
}

/**
 * P0-02：全屏媒体 Dialog 必须把 `FLAG_SECURE` 挂在 `DialogWindowProvider.window` 上。
 *
 * 不能拿 `LocalContext` 强转 Activity 去改宿主窗口——那既保护不了 Dialog 自己，
 * 又会在关闭时把宿主 Activity 进入前已有的 `FLAG_SECURE` 误清掉。这里记录进入前的
 * flags，`onDispose` 原样恢复，绝不触碰宿主窗口。
 */
@Composable
internal fun SecretDialogWindowPrivacy(isSecretChat: Boolean) {
    val view = LocalView.current
    DisposableEffect(view, isSecretChat) {
        val window = resolveDialogWindow(view)
        if (window == null) {
            return@DisposableEffect onDispose {}
        }
        val originalFlags = window.attributes.flags
        if (isSecretChat) {
            val attrs = window.attributes
            attrs.flags = attrs.flags or WindowManager.LayoutParams.FLAG_SECURE
            window.attributes = attrs
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        onDispose {
            if (isSecretChat) {
                val attrs = window.attributes
                attrs.flags = originalFlags
                window.attributes = attrs
                if (originalFlags and WindowManager.LayoutParams.FLAG_SECURE != 0) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
            }
        }
    }
}

private fun resolveDialogWindow(view: View): Window? {
    if (view is DialogWindowProvider) return view.window
    var parent = view.parent
    while (parent != null) {
        if (parent is DialogWindowProvider) return parent.window
        parent = (parent as? View)?.parent
    }
    return null
}
