package com.maodouchat.domain.conversation

import com.maodouchat.core.model.ApiException
import com.maodouchat.core.model.ApiFailureKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ExploreErrorDisplayPolicyTest {

    private fun api(
        message: String?,
        code: String? = null,
        status: Int = 403,
    ) = ApiException(
        kind = ApiFailureKind.HTTP,
        statusCode = status,
        serverMessage = message,
        serverCode = code,
    )

    @Test
    fun `known server internal codes never reach the user`() {
        listOf("posts_disabled", "nearby_disabled", "block_report_disabled", "feature_disabled_by_admin")
            .forEach { code ->
                assertEquals(
                    "Could not load",
                    ExploreErrorDisplayPolicy.message(api(code), "Could not load"),
                    "raw internal code leaked: $code",
                )
            }
    }

    @Test
    fun `internal error ids never reach the user`() {
        assertEquals(
            "Could not load",
            ExploreErrorDisplayPolicy.message(api("internal_error:abcd1234"), "Could not load"),
        )
        assertEquals(
            "Could not load",
            ExploreErrorDisplayPolicy.message(
                api("服务器内部错误: java.lang.IllegalStateException: boom", code = "internal_error:abcd1234"),
                "Could not load",
            ),
        )
    }

    @Test
    fun `human readable server detail is preserved`() {
        val restriction = "你已被限制发布动态，解除时间 2026-08-01"
        assertEquals(restriction, ExploreErrorDisplayPolicy.message(api(restriction), "发布失败"))
        assertEquals(
            "操作过于频繁，请稍后再试",
            ExploreErrorDisplayPolicy.message(api("操作过于频繁，请稍后再试", status = 429), "操作失败"),
        )
    }

    @Test
    fun `blank server message falls back while non server exception text is preserved`() {
        assertEquals("fallback", ExploreErrorDisplayPolicy.message(api("   "), "fallback"))
        assertEquals("socket closed", ExploreErrorDisplayPolicy.message(RuntimeException("socket closed"), "fallback"))
        assertEquals("fallback", ExploreErrorDisplayPolicy.message(RuntimeException(), "fallback"))
        assertEquals("fallback", ExploreErrorDisplayPolicy.message(null, "fallback"))
    }

    @Test
    fun `code detector recognizes internal identifiers only`() {
        assertTrue(ExploreErrorDisplayPolicy.isInternalCode("posts_disabled"))
        assertTrue(ExploreErrorDisplayPolicy.isInternalCode("internal_error:abcd1234"))
        assertTrue(ExploreErrorDisplayPolicy.isInternalCode("SESSION_CHANGED"))
        assertTrue(!ExploreErrorDisplayPolicy.isInternalCode("操作过于频繁，请稍后再试"))
        assertTrue(!ExploreErrorDisplayPolicy.isInternalCode("You are restricted from posting"))
    }
}
