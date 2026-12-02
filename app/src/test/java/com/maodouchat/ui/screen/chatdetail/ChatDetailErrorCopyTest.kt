package com.maodouchat.ui.screen.chatdetail

import com.maodouchat.core.model.ApiException
import com.maodouchat.core.model.ApiFailureKind
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 失败横幅不得直出内部码 / 原始异常细节（D2 同类）。
 */
class ChatDetailErrorCopyTest {

    private val fallback = "无法完成操作，请稍后重试"

    @Test
    fun internalServerCodeFallsBackToUserCopy() {
        val error = ApiException(
            kind = ApiFailureKind.HTTP,
            statusCode = 403,
            serverMessage = "secret_chat_disabled",
        )
        assertEquals(fallback, userFacingErrorCopy(error, fallback))
    }

    @Test
    fun developmentStackTraceDetailFallsBackToUserCopy() {
        val error = ApiException(
            kind = ApiFailureKind.HTTP,
            statusCode = 500,
            serverMessage = "服务器内部错误: java.lang.IllegalStateException: boom",
        )
        assertEquals(fallback, userFacingErrorCopy(error, fallback))
    }

    @Test
    fun modelGatewayPayloadNeverReachesUser() {
        val error = IllegalStateException("模型接口 400: {\"error\":{\"message\":\"context_length_exceeded\"}}")
        assertEquals(fallback, userFacingErrorCopy(error, fallback))
    }

    @Test
    fun plainNetworkFailureFallsBackToUserCopy() {
        val error = ApiException(kind = ApiFailureKind.NETWORK)
        assertEquals(fallback, userFacingErrorCopy(error, fallback))
    }

    @Test
    fun existingChineseServerCopyIsKept() {
        val error = ApiException(
            kind = ApiFailureKind.HTTP,
            statusCode = 403,
            serverMessage = "群聊暂不支持阅后即焚",
        )
        assertEquals("群聊暂不支持阅后即焚", userFacingErrorCopy(error, fallback))
    }

    @Test
    fun missingProviderGuidanceIsKept() {
        val error = IllegalStateException(
            "请先在设置 → AI 与隐私中填写本机模型、Key 和上下文。聊天明文不会发到毛豆服务器。"
        )
        assertEquals(
            "请先在设置 → AI 与隐私中填写本机模型、Key 和上下文。聊天明文不会发到毛豆服务器。",
            userFacingErrorCopy(error, fallback),
        )
    }
}
