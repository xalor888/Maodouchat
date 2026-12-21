package com.maodouchat.domain.messaging

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.test.runTest

class AgentTextCompletionBudgetTest {

    private val provider = LocalAiProvider(
        id = "p1",
        name = "test",
        baseUrl = "https://example.invalid",
        model = "m",
        apiKey = "k",
    )

    @Test
    fun `default cap stays at eight thousand`() = runTest {
        var seen = ""
        AgentTextCompletion.completeText(provider, "i", "x".repeat(9_000), null) { _, messages, _, _ ->
            seen = messages.last().content
            LocalAiCompletion.Text("ok")
        }
        assertEquals(8_000, seen.length)
    }

    @Test
    fun `explicit unread budget allows twelve thousand`() = runTest {
        var seen = ""
        AgentTextCompletion.completeText(
            provider,
            "i",
            "x".repeat(13_000),
            null,
            maxContentChars = AgentUnreadDigestPolicy.MAX_INPUT_CHARS,
        ) { _, messages, _, _ ->
            seen = messages.last().content
            LocalAiCompletion.Text("ok")
        }
        assertEquals(12_000, seen.length)
    }
}
