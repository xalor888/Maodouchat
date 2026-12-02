package com.maodouchat.ui.screen.call

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.R
import com.maodouchat.domain.calls.FailureOperation
import com.maodouchat.domain.calls.SignalingException
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.net.SocketTimeoutException
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 通话错误文案不得直出原始 `Throwable.message` / 内部细节。
 *
 * 背景：`CallErrorReason` 对普通异常走 `CallErrorText.Literal(error.message)`（原样透传），
 * `CallOutgoingCallController` / `CallIncomingCallController` / `CallSignalingIngressController`
 * 又把 `e.message` 直接塞进 `%1$s`。于是一次 `SocketTimeoutException` 会在通话页红色横幅里
 * 显示 `failed to connect to /10.0.2.2 (port 8080) ...` 之类的英文系统串；WebRTC 异常则显示
 * `peer connection unavailable` / `microphone_permission_required` 这类内部词。
 *
 * 判据：交给 UI 的文案必须来自 `strings.xml`（中英同步），不含内部码/主机名/异常类名。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class CallErrorMessagesTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val messages = CallErrorMessages(app)

    @Test
    fun socketTimeoutMessageIsNotShownRaw() {
        val raw = "failed to connect to /10.0.2.2 (port 8080) from /10.0.2.16 (port 51234) " +
            "after 10000ms: isConnected failed: ECONNREFUSED"
        val copy = messages.failureReason(SocketTimeoutException(raw))
        assertFalse(copy.contains("10.0.2.2"), "raw socket text leaked: $copy")
        assertFalse(copy.contains("ECONNREFUSED"), "raw socket text leaked: $copy")
        assertFalse(copy.contains("failed to connect"), "raw English exception text leaked: $copy")
        assertEquals(app.getString(R.string.call_network_error), copy)
    }

    @Test
    fun webrtcInternalTokensAreLocalized() {
        assertEquals(
            app.getString(R.string.call_microphone_permission_required),
            messages.failureReason(IllegalStateException("microphone_permission_required")),
        )
        assertEquals(
            app.getString(R.string.call_camera_permission_required),
            messages.failureReason(IllegalStateException("camera_permission_required")),
        )
        assertEquals(
            app.getString(R.string.call_setup_failed),
            messages.failureReason(IllegalStateException("peer connection unavailable")),
        )
    }

    @Test
    fun genericEnglishMessageDoesNotReachUser() {
        val copy = messages.failureReason(RuntimeException("set local offer failed: boom"))
        assertEquals(app.getString(R.string.call_network_error), copy)
    }

    @Test
    fun signalingErrorsKeepExistingMapping() {
        assertEquals(
            app.getString(R.string.call_network_error),
            messages.failureReason(SignalingException(FailureOperation.FETCH, statusCode = 500)),
        )
        assertEquals(
            app.getString(R.string.call_error_forbidden),
            messages.failureReason(SignalingException(FailureOperation.SEND, statusCode = 403)),
        )
    }

    @Test
    fun noCallStringLeaksInternalSnakeCaseCodes() {
        val ids = listOf(
            R.string.call_network_error,
            R.string.call_operation_failed,
            R.string.call_setup_failed,
            R.string.call_microphone_permission_required,
            R.string.call_camera_permission_required,
        )
        ids.forEach { id ->
            val copy = app.getString(id)
            assertTrue(copy.isNotBlank(), "empty copy for $id")
            listOf("_permission_", "signal_", "webrtc_", "Exception", "{}").forEach { token ->
                assertFalse(copy.contains(token), "internal token '$token' in $id: $copy")
            }
        }
    }

    /**
     * 控制器 catch 分支把 `e.message` 直接塞进格式化模板
     * （`call_initialization_failed` / `call_answer_failed` / `call_group_start_failed` /
     * `call_handle_signaling_failed` / `call_webrtc_download_failed`）。
     * 这条路径绕开了 `failureReason`，所以 `text()` 自己也要拒收技术串。
     */
    @Test
    fun formattedDetailTemplatesNeverRenderRawThrowableText() {
        val socket = "failed to connect to /10.0.2.2 (port 8080) after 10000ms"
        listOf(
            R.string.call_initialization_failed,
            R.string.call_answer_failed,
            R.string.call_group_start_failed,
            R.string.call_handle_signaling_failed,
        ).forEach { id ->
            val copy = messages.text(id, socket)
            assertFalse(copy.contains("10.0.2.2"), "raw host leaked via $id: $copy")
            assertFalse(copy.contains("failed to connect"), "raw English leaked via $id: $copy")
        }
        val setup = messages.text(R.string.call_initialization_failed, "peer connection unavailable")
        assertFalse(setup.contains("peer connection"), "raw WebRTC token leaked: $setup")
    }

    @Test
    fun formattedDetailTemplatesKeepLocalizedHumanCopy() {
        val human = app.getString(R.string.call_setup_failed)
        assertEquals(
            app.getString(R.string.call_initialization_failed, human),
            messages.text(R.string.call_initialization_failed, human),
        )
    }

}
