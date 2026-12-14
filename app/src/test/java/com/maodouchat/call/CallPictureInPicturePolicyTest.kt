package com.maodouchat.call

import com.maodouchat.navigation.Routes
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P0-22：`currentNavRoute` 是填充后的 URL，不能和 `Routes.CALL` 模式串做等值比较。
 */
class CallPictureInPicturePolicyTest {

    @Test
    fun `filled call route is a call route`() {
        assertTrue(CallPictureInPicturePolicy.isCallRoute("call/u1/Bob/VIDEO"))
    }

    @Test
    fun `call route pattern is a call route`() {
        assertTrue(CallPictureInPicturePolicy.isCallRoute(Routes.CALL))
    }

    @Test
    fun `incoming call route is a call route`() {
        assertTrue(CallPictureInPicturePolicy.isCallRoute(Routes.INCOMING_CALL))
    }

    @Test
    fun `other routes never enter picture in picture`() {
        assertFalse(CallPictureInPicturePolicy.isCallRoute("main"))
        assertFalse(CallPictureInPicturePolicy.isCallRoute("chats"))
        assertFalse(CallPictureInPicturePolicy.isCallRoute("chat_detail/c1"))
        assertFalse(CallPictureInPicturePolicy.isCallRoute("settings/general"))
        assertFalse(CallPictureInPicturePolicy.isCallRoute("call_log"))
        assertFalse(CallPictureInPicturePolicy.isCallRoute(null))
    }
}
