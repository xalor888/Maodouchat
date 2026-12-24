package com.maodouchat.ui.screen.settings

import com.maodouchat.core.model.ServerInfo
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 「我的机器人」入口的可见性。
 *
 * 为什么要单测：这个判断决定 **lite 档自托管用户会不会点进一个 404**。
 * 三条分支都必须钉住，尤其是"信息还没拉到"这一条——
 * 如果把它当成"不可用"，一次网络抖动就会把功能藏起来，比 404 更糟。
 */
class ShouldShowBotEntryTest {

    private fun info(bots: Boolean) = ServerInfo(
        name = "s", description = "", announcement = "", contactUrl = "",
        version = "1", registrationOpen = true, baseUrl = "https://example.test",
        botFeaturesAvailable = bots,
    )

    @Test
    fun `hides the entry only when the server explicitly says bots are unavailable`() {
        assertFalse(shouldShowBotEntry(info(bots = false)), "服务端说不可用 → 必须隐藏（lite 档没有 /api/bots）")
    }

    @Test
    fun `keeps the entry when the server says bots are available`() {
        assertTrue(shouldShowBotEntry(info(bots = true)), "full 档必须展示")
    }

    @Test
    fun `keeps the entry when server info has not been loaded yet`() {
        assertTrue(
            shouldShowBotEntry(null),
            "还没拉到 /api/server/info 时必须照常展示——一次网络失败不该把功能藏掉",
        )
    }
}
