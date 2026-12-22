package com.maodouchat.matrix

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.ai.AiPrivacyPreferences
import com.maodouchat.ai.agent.LocalAiGateway
import com.maodouchat.domain.messaging.AiContextMessage
import com.maodouchat.feature.matrix.domain.MatrixAiAvailability
import com.maodouchat.feature.matrix.domain.MatrixAiPolicy
import com.maodouchat.feature.matrix.domain.MatrixAiService
import com.maodouchat.feature.matrix.domain.MatrixMessage
import com.maodouchat.ui.matrix.AppMatrixAiService
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Phase 3 自证：Matrix 房间里的 AI 操作必须走主应用已有的本机模型入口，
 * 而不是在 Matrix 侧另起一套 HTTP 客户端或 provider 存储。
 *
 * 这里把 [LocalAiGateway] / [AiPrivacyPreferences] 两个
 * 既有对象打桩，验证 [AppMatrixAiService] 的可用性判定与三个动作的参数映射，
 * 即 Matrix 侧只做「上下文整形 + 结果清洗」，模型调用本身完全委托给现有链路。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AppMatrixAiServiceTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private lateinit var service: MatrixAiService

    @Before
    fun setUp() {
        mockkObject(AiPrivacyPreferences)
        mockkObject(LocalAiGateway)
        service = AppMatrixAiService(app)
    }

    @After
    fun tearDown() {
        unmockkObject(LocalAiGateway)
        unmockkObject(AiPrivacyPreferences)
    }

    @Test
    fun `availability reports missing provider before consent is checked`() {
        every { LocalAiGateway.configured(app) } returns false
        every { AiPrivacyPreferences.consentAccepted(app) } returns true
        every { AiPrivacyPreferences.userEnabled(app) } returns true

        assertEquals(MatrixAiAvailability.MISSING_PROVIDER, service.availability())
    }

    @Test
    fun `availability requires consent and the user switch together`() {
        every { LocalAiGateway.configured(app) } returns true
        every { AiPrivacyPreferences.consentAccepted(app) } returns false
        every { AiPrivacyPreferences.userEnabled(app) } returns true
        assertEquals(MatrixAiAvailability.CONSENT_REQUIRED, service.availability())

        every { AiPrivacyPreferences.consentAccepted(app) } returns true
        every { AiPrivacyPreferences.userEnabled(app) } returns false
        assertEquals(MatrixAiAvailability.CONSENT_REQUIRED, service.availability())

        every { AiPrivacyPreferences.consentAccepted(app) } returns true
        every { AiPrivacyPreferences.userEnabled(app) } returns true
        assertEquals(MatrixAiAvailability.READY, service.availability())
    }

    @Test
    fun `summarize hands the shaped context to the existing gateway`() = runBlocking {
        val captured = mutableListOf<List<AiContextMessage>>()
        coEvery {
            LocalAiGateway.summarize(any(), any(), any())
        } answers {
            captured += arg<List<AiContextMessage>>(1)
            Result.success("summary text")
        }

        val result = service.summarize(messages())

        assertEquals("summary text", result.getOrNull())
        assertEquals(2, captured.single().size)
        assertEquals("Alice", captured.single()[0].sender)
        assertEquals("hello", captured.single()[0].text)
        // senderName 缺失时回退到 senderId 的 localpart，而不是整条 matrix id。
        assertEquals("bob", captured.single()[1].sender)
    }

    @Test
    fun `translate forwards the text and the target language unchanged`() = runBlocking {
        var seenText: String? = null
        var seenTarget: String? = null
        coEvery { LocalAiGateway.translate(any(), any(), any()) } answers {
            seenText = arg(1)
            seenTarget = arg(2)
            Result.success("translated")
        }

        val result = service.translate("你好", "English")

        assertEquals("translated", result.getOrNull())
        assertEquals("你好", seenText)
        assertEquals("English", seenTarget)
    }

    @Test
    fun `suggestReplies asks the gateway for the Matrix reply cap`() = runBlocking {
        var seenCount = -1
        coEvery { LocalAiGateway.suggestReplies(any(), any(), any(), any()) } answers {
            seenCount = arg(3)
            Result.success(listOf("a", "b"))
        }

        val result = service.suggestReplies(messages())

        assertEquals(listOf("a", "b"), result.getOrNull())
        assertEquals(MatrixAiPolicy.MAX_REPLY_SUGGESTIONS, seenCount)
    }

    private fun messages(): List<MatrixMessage> = listOf(
        MatrixMessage(
            eventId = "\$a",
            roomId = "!room:mdmatrix.local",
            senderId = "@alice:mdmatrix.local",
            senderName = "Alice",
            body = "hello",
            timestamp = 1_700_000_000_000,
            isOwn = false,
        ),
        MatrixMessage(
            eventId = "\$b",
            roomId = "!room:mdmatrix.local",
            senderId = "@bob:mdmatrix.local",
            senderName = null,
            body = "world",
            timestamp = 1_700_000_001_000,
            isOwn = false,
        ),
    )
}
