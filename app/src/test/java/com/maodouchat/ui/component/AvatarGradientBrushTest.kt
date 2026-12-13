package com.maodouchat.ui.component

import com.maodouchat.domain.contacts.AvatarDisplayPolicy
import com.maodouchat.ui.theme.AvatarGradientBrushes
import com.maodouchat.ui.theme.AvatarGradients
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test

/**
 * 首字母头像的渐变画笔必须是预建常量，不能每行每帧新建。
 *
 * 会话列表每一行都有头像；改前 `Brush.linearGradient(AvatarGradients[idx])` 写在
 * 组合体里，每次重组都新建一个 Brush（含颜色 List 拷贝），滚动时每帧每行一次。
 */
class AvatarGradientBrushTest {

    @Test
    fun brushesAreStableAcrossReads() {
        assertSame(
            "重复读取应拿到同一批画笔实例",
            AvatarGradientBrushes,
            AvatarGradientBrushes,
        )
        assertSame(AvatarGradientBrushes[0], AvatarGradientBrushes[0])
    }

    @Test
    fun brushListMatchesGradientList() {
        assertEquals("画笔数量必须与渐变色板一致", AvatarGradients.size, AvatarGradientBrushes.size)
    }

    @Test
    fun differentNamesStillMapToDifferentBrushes() {
        val first = AvatarGradientBrushes[AvatarDisplayPolicy.gradientIndex("Alice", AvatarGradientBrushes.size)]
        val second = AvatarGradientBrushes[AvatarDisplayPolicy.gradientIndex("Bob", AvatarGradientBrushes.size)]
        // 不同名字不保证一定不同色（取模），但一旦色板下标不同就必须是不同的画笔。
        val firstIndex = AvatarDisplayPolicy.gradientIndex("Alice", AvatarGradientBrushes.size)
        val secondIndex = AvatarDisplayPolicy.gradientIndex("Bob", AvatarGradientBrushes.size)
        if (firstIndex != secondIndex) {
            assertNotSame(first, second)
        }
    }
}
