package com.maodouchat.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MiniAppBridgePolicyTest {

    @Test
    fun `close message is recognised`() {
        assertEquals(MiniAppBridgePolicy.HostMessage.Close, MiniAppBridgePolicy.parseHostMessage("""{"type":"close"}"""))
    }

    @Test
    fun `setTitle strips control chars and truncates`() {
        val msg = MiniAppBridgePolicy.parseHostMessage("""{"type":"setTitle","title":"  Hi\u0007 there  "}""")
        assertEquals(MiniAppBridgePolicy.HostMessage.SetTitle("Hi there"), msg)
        val long = MiniAppBridgePolicy.parseHostMessage("""{"type":"setTitle","title":"${"a".repeat(200)}"}""")
        assertEquals(MiniAppBridgePolicy.HostMessage.SetTitle("a".repeat(MiniAppBridgePolicy.MAX_TITLE_CHARS)), long)
    }

    @Test
    fun `unknown or malformed messages are ignored`() {
        assertNull(MiniAppBridgePolicy.parseHostMessage("""{"type":"exec","code":"alert(1)"}"""))
        assertNull(MiniAppBridgePolicy.parseHostMessage("""{"type":"setTitle","title":"   "}"""))
        assertNull(MiniAppBridgePolicy.parseHostMessage("not json"))
        assertNull(MiniAppBridgePolicy.parseHostMessage(""))
        assertNull(MiniAppBridgePolicy.parseHostMessage(null))
        // 超长消息：用 payload 撑爆上限（尾随空白会被 trim 掉，测不出长度上限）
        assertNull(
            MiniAppBridgePolicy.parseHostMessage(
                """{"type":"close","pad":"${"x".repeat(MiniAppBridgePolicy.MAX_MESSAGE_CHARS)}"}"""
            )
        )
    }
}
