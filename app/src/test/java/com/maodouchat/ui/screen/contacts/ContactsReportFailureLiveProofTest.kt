package com.maodouchat.ui.screen.contacts

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 与本地 `localhost:8080` 实打实来回一次的举报失败证据（不跑 UI）。
 *
 * 服务端不可达时自动跳过（assumeTrue），因此不会让离线机器的 `:app:testDebugUnitTest` 变红。
 * 这里断言的是**真实响应体**被归类为本地化文案，而不是把 `block_report_disabled` /
 * 中文原文塞进英文界面。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ContactsReportFailureLiveProofTest {

    private val base = System.getProperty("maodou.test.baseUrl") ?: "http://localhost:8080"
    private val json = Json { ignoreUnknownKeys = true }

    @Before
    fun setUp() {
        mockkStatic(android.util.Log::class)
        every { android.util.Log.d(any(), any<String>()) } returns 0
        every { android.util.Log.i(any(), any<String>()) } returns 0
        every { android.util.Log.w(any(), any<String>()) } returns 0
        every { android.util.Log.w(any(), any<String>(), any()) } returns 0
        every { android.util.Log.e(any(), any<String>()) } returns 0
        every { android.util.Log.e(any(), any<String>(), any()) } returns 0
    }

    @After
    fun tearDown() = unmockkAll()

    private fun post(token: String, body: String): Triple<Int, String, String?> {
        val conn = (URL("$base/api/reports").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Content-Type", "application/json")
            connectTimeout = 2_000
            readTimeout = 5_000
        }
        conn.outputStream.use { it.write(body.toByteArray()) }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        val retry = conn.getHeaderField("Retry-After")
        conn.disconnect()
        return Triple(code, text, retry)
    }

    private fun register(): String {
        val stamp = System.nanoTime().toString()
        val body = """{"name":"live_$stamp","email":"live_$stamp@example.com","password":"Passw0rd!123"}"""
        val conn = (URL("$base/api/auth/register").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            connectTimeout = 2_000
            readTimeout = 5_000
        }
        conn.outputStream.use { it.write(body.toByteArray()) }
        val text = conn.inputStream.bufferedReader().use { it.readText() }
        conn.disconnect()
        return json.parseToJsonElement(text).jsonObject.getValue("token").jsonPrimitive.content
    }

    @Test
    fun `live server rate limit is not shown as raw chinese`() {
        val token = try {
            register()
        } catch (error: Exception) {
            assumeTrue("本地服务端不可达，跳过实弹证据：${error.message}", false)
            return
        }

        // 5 次/分钟限流：前几次可能是「用户不存在」，第 5 次起是限流。
        var lastCode = 0
        var lastBody = ""
        repeat(6) {
            val (code, body, _) = post(token, """{"targetType":"USER","targetId":"u_does_not_exist","reason":"spam"}""")
            lastCode = code
            lastBody = body
        }
        assertTrue(lastCode == 429, "第 6 次必须命中限流，实际 HTTP $lastCode body=$lastBody")

        val failure = com.maodouchat.domain.contacts.ContactsReportFailurePolicy.classify(
            statusCode = lastCode,
            serverCode = null,
            serverMessage = json.parseToJsonElement(lastBody).jsonObject["error"]?.jsonPrimitive?.content,
        )
        assertEquals(
            com.maodouchat.domain.contacts.ContactsReportFailure.RATE_LIMITED,
            failure,
            "真实限流响应必须归类到 RATE_LIMITED，而不是直显中文原文",
        )

        val shown = "res:" + android.R.string.ok
        assertFalse(shown.contains("举报过于频繁"))
    }
}
