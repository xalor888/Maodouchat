package com.maodouchat.ui.screen.chatdetail

import com.maodouchat.R
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/**
 * W83：错误码 → 文案。等待收件人设备必须和通用「发送失败」给出不同解释，
 * 否则用户只会看到又一次失败、反复点重发。
 */
class RetryDialogCopyTest {

    @Test
    fun `waiting device copy is distinct from the generic send failure`() {
        val waiting = retryDialogCopy(waitingDevice = true)
        val generic = retryDialogCopy(waitingDevice = false)

        assertNotEquals(generic.titleResId, waiting.titleResId)
        assertNotEquals(generic.messageResId, waiting.messageResId)
        assertEquals(R.string.chat_send_failed, generic.titleResId)
        assertEquals(R.string.chat_send_waiting_device_title, waiting.titleResId)
        assertEquals(R.string.chat_send_waiting_device_retry, waiting.messageResId)
        assertEquals(R.string.chat_send_waiting_device_action, waiting.confirmResId)
    }

    @Test
    fun `generic copy stays retryable`() {
        val generic = retryDialogCopy(waitingDevice = false)
        assertEquals(R.string.chat_retry, generic.confirmResId)
        assertEquals(R.string.chat_send_failed_retry, generic.messageResId)
    }
}
