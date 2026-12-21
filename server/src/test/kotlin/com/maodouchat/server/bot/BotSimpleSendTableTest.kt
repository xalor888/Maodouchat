package com.maodouchat.server.bot

import com.maodouchat.server.plugins.BOT_SIMPLE_SEND_TABLE
import com.maodouchat.server.plugins.BotSimpleSendFields
import com.maodouchat.server.plugins.BotSimpleSendKind
import com.maodouchat.server.plugins.BotSimpleSendSpec
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BotSimpleSendTableTest {

    private data class ExpectedSimpleSend(
        val path: String,
        val command: String,
        val kind: BotSimpleSendKind,
        val hasGuard: Boolean,
        val disabledError: String?,
        val missingRequiredError: String,
        val messageType: String,
    )

    private val expectedEntries = listOf(
        ExpectedSimpleSend(
            path = "/api/bot/sendToast",
            command = "sendToast",
            kind = BotSimpleSendKind.TOAST,
            hasGuard = false,
            disabledError = null,
            missingRequiredError = "chatId/text required",
            messageType = "SYSTEM",
        ),
        ExpectedSimpleSend(
            path = "/api/bot/sendKeyValue",
            command = "sendKeyValue",
            kind = BotSimpleSendKind.KEY_VALUE,
            hasGuard = true,
            disabledError = "markdown disabled by admin",
            missingRequiredError = "chatId required",
            messageType = "MARKDOWN",
        ),
        ExpectedSimpleSend(
            path = "/api/bot/sendNotice",
            command = "sendNotice",
            kind = BotSimpleSendKind.NOTICE,
            hasGuard = false,
            disabledError = null,
            missingRequiredError = "chatId/text required",
            messageType = "SYSTEM",
        ),
    )

    @Test
    fun `table contains 3 unique simple send routes with api bot prefix`() {
        assertEquals(3, expectedEntries.size)
        assertEquals(3, BOT_SIMPLE_SEND_TABLE.size)

        val paths = BOT_SIMPLE_SEND_TABLE.map(BotSimpleSendSpec::path)
        assertEquals(paths.size, paths.toSet().size, "duplicate paths in BOT_SIMPLE_SEND_TABLE")

        val commands = BOT_SIMPLE_SEND_TABLE.map(BotSimpleSendSpec::command)
        assertEquals(commands.size, commands.toSet().size, "duplicate commands in BOT_SIMPLE_SEND_TABLE")

        val kinds = BOT_SIMPLE_SEND_TABLE.map(BotSimpleSendSpec::kind)
        assertEquals(kinds.size, kinds.toSet().size, "duplicate kinds in BOT_SIMPLE_SEND_TABLE")

        BOT_SIMPLE_SEND_TABLE.forEach { spec ->
            assertTrue(spec.path.startsWith("/api/bot/"), "expected /api/bot/ prefix for ${spec.path}")
            assertEquals("/api/bot/${spec.command}", spec.path, "path/command alignment mismatch for ${spec.path}")
        }
    }

    @Test
    fun `every spec matches exact contract for guard missing error and message type`() {
        assertEquals(expectedEntries.size, BOT_SIMPLE_SEND_TABLE.size)
        expectedEntries.zip(BOT_SIMPLE_SEND_TABLE).forEach { (expected, actual) ->
            assertEquals(expected.path, actual.path, "path mismatch")
            assertEquals(expected.command, actual.command, "command mismatch for ${expected.path}")
            assertEquals(expected.kind, actual.kind, "kind mismatch for ${expected.path}")
            if (expected.hasGuard) {
                val guard = assertNotNull(actual.guard, "expected guard for ${expected.path}")
                assertNotNull(guard.predicate as (() -> Boolean)?, "guard predicate must not be null for ${expected.path}")
                assertEquals(expected.disabledError, guard.disabledError, "disabledError mismatch for ${expected.path}")
            } else {
                assertNull(actual.guard, "expected no guard for ${expected.path}")
            }
            assertEquals(
                expected.missingRequiredError,
                actual.missingRequiredError,
                "missingRequiredError mismatch for ${expected.path}",
            )
            assertEquals(expected.messageType, actual.messageType, "messageType mismatch for ${expected.path}")
        }
    }

    @Test
    fun `guard missingRequiredError messageType and content builders preserve per-endpoint differences`() {
        val byKind = BOT_SIMPLE_SEND_TABLE.associateBy(BotSimpleSendSpec::kind)
        val keyValue = assertNotNull(byKind[BotSimpleSendKind.KEY_VALUE])
        val notice = assertNotNull(byKind[BotSimpleSendKind.NOTICE])
        val toast = assertNotNull(byKind[BotSimpleSendKind.TOAST])

        // 守卫差异：仅 sendKeyValue 有 markdown 开关守卫，另两条无守卫。
        assertEquals(1, BOT_SIMPLE_SEND_TABLE.count { it.guard != null })
        assertEquals("markdown disabled by admin", keyValue.guard?.disabledError)
        assertNull(notice.guard)
        assertNull(toast.guard)

        // 缺失字段文案与消息类型差异：sendKeyValue 与 sendNotice/sendToast 不同。
        assertEquals(
            setOf("chatId required", "chatId/text required"),
            BOT_SIMPLE_SEND_TABLE.map(BotSimpleSendSpec::missingRequiredError).toSet(),
        )
        assertEquals("chatId required", keyValue.missingRequiredError)
        assertEquals("chatId/text required", notice.missingRequiredError)
        assertEquals("chatId/text required", toast.missingRequiredError)

        assertEquals(
            setOf("MARKDOWN", "SYSTEM"),
            BOT_SIMPLE_SEND_TABLE.map(BotSimpleSendSpec::messageType).toSet(),
        )
        assertEquals("MARKDOWN", keyValue.messageType)
        assertEquals("SYSTEM", notice.messageType)
        assertEquals("SYSTEM", toast.messageType)

        // 内容文案互不相同。
        val sample = BotSimpleSendFields(chatId = "c1", text = "hello", value = "world")
        val rendered = BOT_SIMPLE_SEND_TABLE.map { it.buildContent(sample) }
        assertEquals(3, rendered.toSet().size, "expected distinct content templates across 3 simple send specs")
        assertEquals("TOAST: hello", toast.buildContent(sample))
        assertEquals("`hello` = **world**", keyValue.buildContent(sample))
        assertEquals("NOTICE: hello", notice.buildContent(sample))
    }

    @Test
    fun `keyValue spec parses chatId key value with defaults and rejects missing chatId`() {
        val spec = BOT_SIMPLE_SEND_TABLE.first { it.kind == BotSimpleSendKind.KEY_VALUE }

        assertNull(spec.parse(buildJsonObject { }))
        assertNull(spec.parse(buildJsonObject { put("key", "k"); put("value", "v") }))
        assertNull(spec.parse(buildJsonObject { put("chatId", "   ") }))

        val defaultFields = assertNotNull(spec.parse(buildJsonObject { put("chatId", "c1") }))
        assertEquals("c1", defaultFields.chatId)
        assertEquals("key", defaultFields.text)
        assertEquals("", defaultFields.value)
        assertEquals("`key` = ****", spec.buildContent(defaultFields))

        val fullFields = assertNotNull(
            spec.parse(
                buildJsonObject {
                    put("chatId", "c2")
                    put("key", "status")
                    put("value", "healthy")
                },
            ),
        )
        assertEquals("c2", fullFields.chatId)
        assertEquals("status", fullFields.text)
        assertEquals("healthy", fullFields.value)
        assertEquals("`status` = **healthy**", spec.buildContent(fullFields))

        val truncated = assertNotNull(
            spec.parse(
                buildJsonObject {
                    put("chatId", "c3")
                    put("key", "k".repeat(60))
                    put("value", "v".repeat(150))
                },
            ),
        )
        assertEquals(40, truncated.text.length)
        assertEquals(120, truncated.value.length)
    }

    @Test
    fun `notice spec parses chatId text or message alias and rejects missing required fields`() {
        val spec = BOT_SIMPLE_SEND_TABLE.first { it.kind == BotSimpleSendKind.NOTICE }

        assertNull(spec.parse(buildJsonObject { }))
        assertNull(spec.parse(buildJsonObject { put("chatId", "c1") }))
        assertNull(spec.parse(buildJsonObject { put("text", "hi") }))
        assertNull(spec.parse(buildJsonObject { put("chatId", "c1"); put("text", "   ") }))

        val direct = assertNotNull(
            spec.parse(
                buildJsonObject {
                    put("chatId", "c1")
                    put("text", "maintenance window")
                },
            ),
        )
        assertEquals("c1", direct.chatId)
        assertEquals("maintenance window", direct.text)
        assertEquals("", direct.value)
        assertEquals("NOTICE: maintenance window", spec.buildContent(direct))

        val alias = assertNotNull(
            spec.parse(
                buildJsonObject {
                    put("chatId", "c2")
                    put("message", "x".repeat(350))
                },
            ),
        )
        assertEquals("c2", alias.chatId)
        assertEquals(300, alias.text.length)
        assertEquals("", alias.value)
        assertEquals("NOTICE: " + "x".repeat(300), spec.buildContent(alias))
    }

    @Test
    fun `toast spec parses chatId text or message alias and rejects missing required fields`() {
        val spec = BOT_SIMPLE_SEND_TABLE.first { it.kind == BotSimpleSendKind.TOAST }

        assertNull(spec.parse(buildJsonObject { }))
        assertNull(spec.parse(buildJsonObject { put("chatId", "c1") }))
        assertNull(spec.parse(buildJsonObject { put("text", "hi") }))
        assertNull(spec.parse(buildJsonObject { put("chatId", "c1"); put("text", "   ") }))

        val direct = assertNotNull(
            spec.parse(
                buildJsonObject {
                    put("chatId", "c1")
                    put("text", "saved")
                },
            ),
        )
        assertEquals("c1", direct.chatId)
        assertEquals("saved", direct.text)
        assertEquals("", direct.value)
        assertEquals("TOAST: saved", spec.buildContent(direct))

        val alias = assertNotNull(
            spec.parse(
                buildJsonObject {
                    put("chatId", "c2")
                    put("message", "y".repeat(250))
                },
            ),
        )
        assertEquals("c2", alias.chatId)
        assertEquals(200, alias.text.length)
        assertEquals("", alias.value)
        assertEquals("TOAST: " + "y".repeat(200), spec.buildContent(alias))
    }
}
