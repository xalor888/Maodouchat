package com.maodouchat.ui.component

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 气泡形状必须按「形状族 + 是否本人 + 是否分组边缘」复用，不能每次重组重建。
 *
 * 同一个气泡在一次组合里会调用 `resolveBubbleShape` 1~3 次（clip / border / 背景），
 * 滚动时每帧都在重组。改前每次都新建 `RoundedCornerShape` + `CornerSize`，
 * 于是每帧都有固定分配，还会让下游的 `Modifier.clip/border/background` 认为形状变了。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class BubbleShapeReuseTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun unrelatedRecompositionReusesSameShapeInstance() {
        var tick by mutableIntStateOf(0)
        val seen = mutableListOf<Shape>()

        compose.setContent {
            Column {
                tick
                seen += resolveBubbleShape(isOwnMessage = true, isGroupEdge = false)
            }
        }
        compose.waitForIdle()
        repeat(3) {
            tick++
            compose.waitForIdle()
        }

        val first = seen.first()
        assertSame(
            "无关重组重建了气泡形状——滚动时每帧都会重新分配 RoundedCornerShape",
            first,
            seen.last(),
        )
    }

    @Test
    fun differentEdgeFlagsProduceDifferentShapes() {
        val first = BubbleGroupPosition(isFirstInGroup = true, isLastInGroup = false)
        val middle = BubbleGroupPosition(isFirstInGroup = false, isLastInGroup = false)
        val shapes = mutableListOf<Shape>()
        compose.setContent {
            Column {
                CompositionLocalProvider(LocalBubbleGroupPosition provides first) {
                    shapes += resolveBubbleShape(isOwnMessage = true, isGroupEdge = false)
                }
                CompositionLocalProvider(LocalBubbleGroupPosition provides middle) {
                    shapes += resolveBubbleShape(isOwnMessage = true, isGroupEdge = false)
                }
            }
        }
        compose.waitForIdle()
        assertNotSame("分组边缘不同必须给出不同形状", shapes[0], shapes[1])
    }

    @Test
    fun geometryIsUnchangedFromPureFunction() {
        val position = BubbleGroupPosition(isFirstInGroup = true, isLastInGroup = false)
        val shapes = mutableListOf<Pair<Shape, Shape>>()
        compose.setContent {
            Column {
                CompositionLocalProvider(LocalBubbleGroupPosition provides position) {
                    val cached = resolveBubbleShape(isOwnMessage = true, isGroupEdge = false)
                    val pure = bubbleShapeFor(
                        base = com.maodouchat.ui.theme.BUBBLE_SHAPE_DEFAULT.sent,
                        isOwnMessage = true,
                        groupPosition = position,
                    )
                    shapes += cached to pure
                }
            }
        }
        compose.waitForIdle()
        val (cached, pure) = shapes.first()
        // 纯函数每次都返回新实例，所以这里比的是值相等（RoundedCornerShape 是 data class），
        // 缓存不能改变几何。
        assertEquals("缓存形状必须与纯函数结果几何一致", pure, cached)
    }
}
