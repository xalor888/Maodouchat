package com.maodouchat.server.service

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AiGatewayEstimateFuzzTest {
    private val svc = AiGatewayService()

    @Test
    fun `empty input estimates to one token`() {
        assertEquals(0, svc.estimateInputChars(emptyList()))
        assertEquals(1L, svc.estimateInputTokens(emptyList()))
    }

    @Test
    fun `only string primitives count toward chars`() {
        val input = listOf(
            OpenAiInputMessage("developer", JsonPrimitive("hello")),
            OpenAiInputMessage("user", JsonPrimitive(42)),
            OpenAiInputMessage("user", JsonPrimitive(true)),
            OpenAiInputMessage("user", JsonNull),
            OpenAiInputMessage("user", JsonArray(listOf(JsonPrimitive("no")))),
            OpenAiInputMessage("user", JsonObject(mapOf("x" to JsonPrimitive("no")))),
            // One astral char counts as two UTF-16 code units.
            OpenAiInputMessage("user", JsonPrimitive("😀"))
        )
        assertEquals(7, svc.estimateInputChars(input))
        assertEquals(1L, svc.estimateInputTokens(input))
    }

    @Test
    fun `tokens are chars divided by four with a floor of one`() {
        fun tokensOf(n: Int): Long {
            val msg = OpenAiInputMessage("user", JsonPrimitive("a".repeat(n)))
            return svc.estimateInputTokens(listOf(msg))
        }
        assertEquals(1L, tokensOf(0))
        assertEquals(1L, tokensOf(3))
        assertEquals(1L, tokensOf(4))
        assertEquals(1L, tokensOf(7))
        assertEquals(2L, tokensOf(8))
        assertEquals(25L, tokensOf(100))
    }

    @Test
    fun `error message extracted from nested error object`() {
        assertEquals("bad key", svc.extractErrorMessage("""{"error": {"message": "bad key", "type": "auth"}}"""))
        assertEquals("42", svc.extractErrorMessage("""{"error": {"message": 42}}"""))
        assertNull(svc.extractErrorMessage("""{"error": {"message": null}}"""))
        assertNull(svc.extractErrorMessage("""{"error": "oops"}"""))
        assertNull(svc.extractErrorMessage("""{}"""))
        assertNull(svc.extractErrorMessage("""[]"""))
        assertNull(svc.extractErrorMessage("not json"))
        assertNull(svc.extractErrorMessage(""))
    }

    @Test
    fun `chat request maps roles and content`() {
        val input = listOf(
            OpenAiInputMessage("developer", JsonPrimitive("sys")),
            OpenAiInputMessage("SYSTEM", JsonPrimitive("sys2")),
            OpenAiInputMessage("assistant", JsonPrimitive("hi")),
            OpenAiInputMessage("weird-role", JsonPrimitive("yo")),
            OpenAiInputMessage("user", JsonArray(listOf(JsonPrimitive("a")))),
            OpenAiInputMessage("user", JsonArray(listOf(
                JsonObject(mapOf(
                    "type" to JsonPrimitive("input_image"),
                    "image_url" to JsonPrimitive("https://x")
                ))
            )))
        )
        val req = svc.buildChatRequest("gpt-x", input, 180)
        assertEquals("gpt-x", req.model)
        assertEquals(180, req.maxTokens)
        assertTrue(!req.stream)
        assertEquals(listOf("system", "system", "assistant", "user", "user", "user"), req.messages.map { it.role })
        assertEquals(JsonPrimitive("sys"), req.messages[0].content)
        assertTrue(req.messages[4].content is JsonArray)
        // Image parts are normalized to {"type": "image_url", "image_url": {"url": ...}}.
        val imagePart = (req.messages[5].content as JsonArray)[0].jsonObject
        assertEquals("image_url", imagePart["type"]?.jsonPrimitive?.content)
        assertEquals("https://x", imagePart["image_url"]?.jsonObject?.get("url")?.jsonPrimitive?.content)
    }
}
