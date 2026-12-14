package com.maodouchat.network

import com.maodouchat.core.model.ApiException
import com.maodouchat.core.model.ApiFailureKind
import com.maodouchat.core.model.HttpResult
import kotlinx.coroutines.test.runTest
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ApiServiceExecuteForTextTest {

    private val request = Request.Builder().url("https://api.test/v1/totp").build()

    @Test
    fun `4xx body maps to ApiException with server code`() = runTest {
        val result = ApiService.executeForText(request, "totp") {
            HttpResult(
                code = 403,
                isSuccessful = false,
                body = """{"error":"denied","code":"E_DENIED"}""",
            )
        }

        val error = result.exceptionOrNull()
        assertTrue("expected ApiException, actual $error", error is ApiException)
        error as ApiException
        assertEquals(ApiFailureKind.HTTP, error.kind)
        assertEquals(403, error.statusCode)
        assertEquals("E_DENIED", error.serverCode)
        assertEquals("denied", error.serverMessage)
    }

    @Test
    fun `5xx plain text still yields ApiException not raw body`() = runTest {
        val result = ApiService.executeForText(request, "totp") {
            HttpResult(code = 503, isSuccessful = false, body = "upstream unavailable")
        }

        val error = result.exceptionOrNull()
        assertTrue("expected ApiException, actual $error", error is ApiException)
        error as ApiException
        assertEquals(ApiFailureKind.HTTP, error.kind)
        assertEquals(503, error.statusCode)
    }
}
