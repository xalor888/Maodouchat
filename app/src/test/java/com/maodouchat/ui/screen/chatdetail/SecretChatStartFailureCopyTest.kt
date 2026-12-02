package com.maodouchat.ui.screen.chatdetail

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.R
import com.maodouchat.core.model.ApiException
import com.maodouchat.core.model.ApiFailureKind
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

/**
 * 密聊发起失败：服务端 403 `secret_chat_disabled` 必须变成「密聊已由管理员关闭」，
 * 不能退化成笼统的「无法发起密聊」，更不能把内部码直出。
 *
 * 服务端 `ConversationCreateRoutes.kt:48` 返回 `ErrorResponse("secret_chat_disabled")`——
 * 该串落在 `ApiException.serverMessage`（`code` 为空），所以按 message 判定。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class SecretChatStartFailureCopyTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val fallback = app.getString(R.string.secret_chat_start_failed)

    private fun copyOf(error: Throwable): String {
        val resId = secretChatStartFailureResId(error)
        return if (resId != null) app.getString(resId) else userFacingErrorCopy(error, fallback)
    }

    @Test
    fun adminDisabledCodeMapsToDedicatedMessage() {
        val error = ApiException(
            kind = ApiFailureKind.HTTP,
            statusCode = 403,
            serverMessage = "secret_chat_disabled",
        )
        assertEquals(R.string.secret_chat_feature_disabled, secretChatStartFailureResId(error))
        assertEquals(app.getString(R.string.secret_chat_feature_disabled), copyOf(error))
    }

    @Test
    fun codeFieldIsAlsoRecognized() {
        val error = ApiException(
            kind = ApiFailureKind.HTTP,
            statusCode = 403,
            serverCode = "SECRET_CHAT_DISABLED",
        )
        assertEquals(R.string.secret_chat_feature_disabled, secretChatStartFailureResId(error))
    }

    @Test
    fun unknownForbiddenDoesNotLeakInternalCode() {
        val error = ApiException(
            kind = ApiFailureKind.HTTP,
            statusCode = 403,
            serverMessage = "channels_disabled",
        )
        assertNull(secretChatStartFailureResId(error))
        assertEquals(fallback, copyOf(error))
        assertFalse(copyOf(error).contains("channels_disabled"))
    }

    @Test
    fun networkFailureFallsBack() {
        val error = ApiException(kind = ApiFailureKind.NETWORK)
        assertNull(secretChatStartFailureResId(error))
        assertEquals(fallback, copyOf(error))
    }

    @Test
    fun humanServerCopyIsStillPreserved() {
        val error = ApiException(
            kind = ApiFailureKind.HTTP,
            statusCode = 400,
            serverMessage = "密聊必须且只能包含 2 名用户",
        )
        assertNull(secretChatStartFailureResId(error))
        assertEquals("密聊必须且只能包含 2 名用户", copyOf(error))
    }
}
