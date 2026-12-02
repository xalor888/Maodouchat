package com.maodouchat

import com.maodouchat.core.model.ApiException
import com.maodouchat.core.model.ApiFailureKind
import com.maodouchat.core.model.UserFacingErrorPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.SocketTimeoutException

class UserFacingErrorPolicyTest {

    private val fallback = "操作失败，请稍后重试"
    private val network = "网络不可用，请检查连接后重试"

    @Test
    fun internalCodeFallsBack() {
        val error = ApiException(
            kind = ApiFailureKind.HTTP,
            statusCode = 403,
            serverMessage = "group_member_limit_reached",
            serverCode = "group_member_limit_reached",
        )
        assertEquals(fallback, UserFacingErrorPolicy.resolve(error, fallback))
    }

    @Test
    fun internalErrorPrefixFallsBack() {
        val error = ApiException(
            kind = ApiFailureKind.HTTP,
            statusCode = 500,
            serverMessage = "internal_error:abc123",
        )
        assertEquals(fallback, UserFacingErrorPolicy.resolve(error, fallback))
    }

    @Test
    fun chineseServerCopyPassesThrough() {
        val error = ApiException(
            kind = ApiFailureKind.HTTP,
            statusCode = 400,
            serverMessage = "该群成员数量已达上限",
        )
        assertEquals("该群成员数量已达上限", UserFacingErrorPolicy.resolve(error, fallback))
    }

    @Test
    fun englishExceptionMessageFallsBack() {
        val error = SocketTimeoutException("timeout")
        assertEquals(
            network,
            UserFacingErrorPolicy.resolve(error, fallback, networkFallback = network),
        )
        assertFalse(UserFacingErrorPolicy.isSafeUserCopy("java.net.SocketTimeoutException: timeout"))
    }

    @Test
    fun rawExceptionClassNameIsNotSafeCopy() {
        assertFalse(UserFacingErrorPolicy.isSafeUserCopy("java.net.SocketTimeoutException: timeout"))
        assertFalse(UserFacingErrorPolicy.isSafeUserCopy("IllegalStateException: socket closed"))
        assertFalse(UserFacingErrorPolicy.isSafeUserCopy("GET https://api.example.com/groups failed"))
    }

    @Test
    fun nullAndBlankFallBack() {
        assertEquals(fallback, UserFacingErrorPolicy.resolve(null, fallback))
        assertEquals(fallback, UserFacingErrorPolicy.resolve(IllegalStateException(), fallback))
        assertEquals(fallback, UserFacingErrorPolicy.resolve(IllegalStateException("  "), fallback))
    }

    @Test
    fun networkErrorGetsActionableFallback() {
        val error = ApiException(kind = ApiFailureKind.TIMEOUT)
        assertEquals(
            network,
            UserFacingErrorPolicy.resolve(error, fallback, networkFallback = network),
        )
    }

    @Test
    fun permissionErrorGetsSettingsFallback() {
        val error = SecurityException("camera permission denied")
        val permission = "请在系统设置中允许相机权限后重试"
        assertEquals(
            permission,
            UserFacingErrorPolicy.resolve(error, fallback, permissionFallback = permission),
        )
    }

    @Test
    fun stackFragmentAndJsonFallBack() {
        assertFalse(UserFacingErrorPolicy.isSafeUserCopy("at com.example.Foo.bar(Foo.kt:12)"))
        assertFalse(UserFacingErrorPolicy.isSafeUserCopy("{\"error\":{\"code\":\"bad\"}}"))
        assertFalse(UserFacingErrorPolicy.isSafeUserCopy("用户不存在: u_123"))
        assertFalse(UserFacingErrorPolicy.isSafeUserCopy("ImageIO: failed to read image"))
        assertEquals(fallback, UserFacingErrorPolicy.sanitizeDisplayedCopy("{\"error\":\"boom\"}", fallback))
    }

    @Test
    fun plainHumanStringStays() {
        assertTrue(UserFacingErrorPolicy.isSafeUserCopy("请稍后再试"))
        assertEquals("请稍后再试", UserFacingErrorPolicy.sanitizeDisplayedCopy("请稍后再试", fallback))
        assertEquals("Please check your network and retry", UserFacingErrorPolicy.sanitizeDisplayedCopy(
            "Please check your network and retry", fallback))
        assertFalse(UserFacingErrorPolicy.isSafeUserCopy("boom"))
    }

    @Test
    fun embeddedInternalTokenFallsBack() {
        assertFalse(UserFacingErrorPolicy.isSafeUserCopy("操作失败: group_member_limit_reached"))
        assertEquals(
            fallback,
            UserFacingErrorPolicy.sanitizeDisplayedCopy(
                "操作失败: group_member_limit_reached",
                fallback,
            ),
        )
    }

    @Test
    fun chineseServerCopyIsPreservedRegardlessOfScreenLanguage() {
        // 既有约定（#2409 SecretChatStartFailureCopyTest）：服务端的人话原样保留，
        // 哪怕界面是英文。这里只挡内部码/技术串，不做语言替换。
        val englishFallback = "Operation failed"
        assertEquals(
            "该群成员数量已达上限",
            UserFacingErrorPolicy.sanitizeDisplayedCopy("该群成员数量已达上限", englishFallback),
        )
        assertEquals(
            "该群成员数量已达上限",
            UserFacingErrorPolicy.resolve(
                ApiException(
                    kind = ApiFailureKind.HTTP,
                    statusCode = 400,
                    serverMessage = "该群成员数量已达上限",
                ),
                englishFallback,
            ),
        )
        assertEquals(
            "该群成员数量已达上限",
            UserFacingErrorPolicy.sanitizeDisplayedCopy("该群成员数量已达上限", fallback),
        )
    }

    @Test
    fun englishTransportPhrasesFallBack() {
        listOf("socket closed", "Connection reset by peer", "broken pipe", "request timed out")
            .forEach { assertFalse(it, UserFacingErrorPolicy.isSafeUserCopy(it)) }
        assertTrue(UserFacingErrorPolicy.isSafeUserCopy("Please check your network and retry"))
    }

    @Test
    fun chineseQuantifierIsNotMistakenForDomain() {
        // 回归：裸域名判定曾把「2 名用户」里的「名用户」当成域名，
        // 在 IGNORE_CASE + [a-z]{2,} 下误杀整句人话（SecretChatStartFailureCopyTest 变红）。
        listOf("密聊必须且只能包含 2 名用户", "群成员上限为 50 人", "最多 3 个管理员")
            .forEach { assertTrue(it, UserFacingErrorPolicy.isSafeUserCopy(it)) }
        // 纯英文的裸域名仍然要被挡住。
        assertFalse(UserFacingErrorPolicy.isSafeUserCopy("failed to reach api.example.com"))
    }
}
