package com.maodouchat.server.bot

import com.maodouchat.server.plugins.BOT_STATUS_PUSH_SEND_KINDS
import com.maodouchat.server.plugins.BOT_WIDGETS_SEND_KINDS
import com.maodouchat.server.plugins.BOT_WIDGETS_STATUS_SEND_TABLE
import com.maodouchat.server.plugins.BotWidgetsStatusFields
import com.maodouchat.server.plugins.BotWidgetsStatusGuard
import com.maodouchat.server.plugins.BotWidgetsStatusKind
import com.maodouchat.server.plugins.BotWidgetsStatusSpec
import com.maodouchat.server.plugins.buildBotWidgetsStatusResponse
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonArray
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BotWidgetsStatusSendTableTest {

    private data class ExpectedWidgetsStatus(
        val path: String,
        val command: String,
        val kind: BotWidgetsStatusKind,
        val guardErrors: List<String>,
        val missingRequiredError: String,
        val messageType: String,
        val responseKeys: List<String>,
    )

    private val expectedEntries = listOf(
        ExpectedWidgetsStatus(
            path = "/api/bot/sendStatus",
            command = "sendStatus",
            kind = BotWidgetsStatusKind.STATUS,
            guardErrors = emptyList(),
            missingRequiredError = "chatId/text required",
            messageType = "SYSTEM",
            responseKeys = listOf("ok", "messageId", "type"),
        ),
        ExpectedWidgetsStatus(
            path = "/api/bot/sendHr",
            command = "sendHr",
            kind = BotWidgetsStatusKind.HR,
            guardErrors = listOf("markdown disabled by admin"),
            missingRequiredError = "chatId required",
            messageType = "MARKDOWN",
            responseKeys = listOf("ok", "messageId", "type"),
        ),
        ExpectedWidgetsStatus(
            path = "/api/bot/sendTable",
            command = "sendTable",
            kind = BotWidgetsStatusKind.TABLE,
            guardErrors = listOf("markdown disabled by admin"),
            missingRequiredError = "chatId/headers/rows required",
            messageType = "MARKDOWN",
            responseKeys = listOf("ok", "messageId", "type", "rows"),
        ),
        ExpectedWidgetsStatus(
            path = "/api/bot/sendBadge",
            command = "sendBadge",
            kind = BotWidgetsStatusKind.BADGE,
            guardErrors = listOf("markdown disabled by admin"),
            missingRequiredError = "chatId required",
            messageType = "MARKDOWN",
            responseKeys = listOf("ok", "messageId", "type"),
        ),
        ExpectedWidgetsStatus(
            path = "/api/bot/sendProgress",
            command = "sendProgress",
            kind = BotWidgetsStatusKind.PROGRESS,
            guardErrors = listOf("markdown disabled by admin"),
            missingRequiredError = "chatId required",
            messageType = "MARKDOWN",
            responseKeys = listOf("ok", "messageId", "percent"),
        ),
        ExpectedWidgetsStatus(
            path = "/api/bot/sendCountdown",
            command = "sendCountdown",
            kind = BotWidgetsStatusKind.COUNTDOWN,
            guardErrors = listOf("markdown disabled by admin"),
            missingRequiredError = "chatId required",
            messageType = "MARKDOWN",
            responseKeys = listOf("ok", "messageId", "seconds"),
        ),
        ExpectedWidgetsStatus(
            path = "/api/bot/sendAlert",
            command = "sendAlert",
            kind = BotWidgetsStatusKind.ALERT,
            guardErrors = emptyList(),
            missingRequiredError = "chatId/text required",
            messageType = "SYSTEM",
            responseKeys = listOf("ok", "messageId", "type", "level"),
        ),
        ExpectedWidgetsStatus(
            path = "/api/bot/sendRemind",
            command = "sendRemind",
            kind = BotWidgetsStatusKind.REMIND,
            guardErrors = emptyList(),
            missingRequiredError = "chatId/text required",
            messageType = "SYSTEM",
            responseKeys = listOf("ok", "messageId", "type"),
        ),
        ExpectedWidgetsStatus(
            path = "/api/bot/sendDivider",
            command = "sendDivider",
            kind = BotWidgetsStatusKind.DIVIDER,
            guardErrors = listOf("markdown disabled by admin"),
            missingRequiredError = "chatId required",
            messageType = "MARKDOWN",
            responseKeys = listOf("ok", "messageId", "type"),
        ),
    )

    @Test
    fun `table contains 9 unique widgets and status push routes with api bot prefix`() {
        assertEquals(9, expectedEntries.size)
        assertEquals(9, BOT_WIDGETS_STATUS_SEND_TABLE.size)

        val paths = BOT_WIDGETS_STATUS_SEND_TABLE.map(BotWidgetsStatusSpec::path)
        assertEquals(paths.size, paths.toSet().size, "duplicate paths in BOT_WIDGETS_STATUS_SEND_TABLE")

        val commands = BOT_WIDGETS_STATUS_SEND_TABLE.map(BotWidgetsStatusSpec::command)
        assertEquals(commands.size, commands.toSet().size, "duplicate commands in BOT_WIDGETS_STATUS_SEND_TABLE")

        val kinds = BOT_WIDGETS_STATUS_SEND_TABLE.map(BotWidgetsStatusSpec::kind)
        assertEquals(kinds.size, kinds.toSet().size, "duplicate kinds in BOT_WIDGETS_STATUS_SEND_TABLE")
        assertEquals(BotWidgetsStatusKind.entries.toSet(), kinds.toSet(), "enum kinds mismatch")

        assertEquals(emptySet(), BOT_WIDGETS_SEND_KINDS intersect BOT_STATUS_PUSH_SEND_KINDS)
        assertEquals(
            BotWidgetsStatusKind.entries.toSet(),
            BOT_WIDGETS_SEND_KINDS union BOT_STATUS_PUSH_SEND_KINDS,
        )

        BOT_WIDGETS_STATUS_SEND_TABLE.forEach { spec ->
            assertTrue(spec.path.startsWith("/api/bot/"), "expected /api/bot/ prefix for ${spec.path}")
            assertEquals("/api/bot/${spec.command}", spec.path, "path/command alignment mismatch for ${spec.path}")
        }
    }

    @Test
    fun `every spec matches exact contract for guards missingRequiredError messageType and responseKeys`() {
        assertEquals(expectedEntries.size, BOT_WIDGETS_STATUS_SEND_TABLE.size)
        expectedEntries.zip(BOT_WIDGETS_STATUS_SEND_TABLE).forEach { (expected, actual) ->
            assertEquals(expected.path, actual.path, "path mismatch")
            assertEquals(expected.command, actual.command, "command mismatch for ${expected.path}")
            assertEquals(expected.kind, actual.kind, "kind mismatch for ${expected.path}")
            assertEquals(
                expected.guardErrors,
                actual.guards.map(BotWidgetsStatusGuard::error),
                "guards mismatch for ${expected.path}",
            )
            assertEquals(
                expected.missingRequiredError,
                actual.missingRequiredError,
                "missingRequiredError mismatch for ${expected.path}",
            )
            assertEquals(expected.messageType, actual.messageType, "messageType mismatch for ${expected.path}")
            assertEquals(expected.responseKeys, actual.responseKeys, "responseKeys mismatch for ${expected.path}")
        }
    }

    @Test
    fun `table preserves 6 guarded MARKDOWN routes and 3 unguarded SYSTEM routes`() {
        val markdownSpecs = BOT_WIDGETS_STATUS_SEND_TABLE.filter { it.messageType == "MARKDOWN" }
        val systemSpecs = BOT_WIDGETS_STATUS_SEND_TABLE.filter { it.messageType == "SYSTEM" }

        assertEquals(6, markdownSpecs.size)
        assertEquals(3, systemSpecs.size)

        markdownSpecs.forEach { spec ->
            assertEquals(
                listOf("markdown disabled by admin"),
                spec.guards.map(BotWidgetsStatusGuard::error),
                "expected markdown guard for ${spec.path}",
            )
        }
        systemSpecs.forEach { spec ->
            assertTrue(spec.guards.isEmpty(), "expected no guard for ${spec.path}")
        }
    }

    @Test
    fun `parse rejects missing required fields and extracts complete fields for all 9 specs`() {
        val byKind = BOT_WIDGETS_STATUS_SEND_TABLE.associateBy(BotWidgetsStatusSpec::kind)

        // HR
        val hr = assertNotNull(byKind[BotWidgetsStatusKind.HR])
        assertNull(hr.parse(buildJsonObject { }))
        assertNull(hr.parse(buildJsonObject { put("chatId", "   ") }))
        val hrEmpty = assertNotNull(hr.parse(buildJsonObject { put("chatId", "c1") }))
        assertEquals("---", hr.buildContent(hrEmpty))
        val hrFull = assertNotNull(hr.parse(buildJsonObject { put("chatId", "c1"); put("text", "section") }))
        assertEquals("c1", hrFull.chatId)
        assertEquals("section", hrFull.text)
        assertEquals("---\nsection\n---", hr.buildContent(hrFull))

        // TABLE (includes .take(4000) truncation matching original route)
        val table = assertNotNull(byKind[BotWidgetsStatusKind.TABLE])
        assertNull(table.parse(buildJsonObject { }))
        assertNull(table.parse(buildJsonObject { put("chatId", "c1") }))
        assertNull(
            table.parse(
                buildJsonObject {
                    put("chatId", "c1")
                    put("headers", buildJsonArray { add("A") })
                },
            ),
        )
        val tableFull = assertNotNull(
            table.parse(
                buildJsonObject {
                    put("chatId", "c1")
                    put("headers", buildJsonArray { add("K"); add("V") })
                    put(
                        "rows",
                        buildJsonArray {
                            addJsonArray { add("cpu"); add("42%") }
                            addJsonArray { add("mem"); add("60%") }
                        },
                    )
                },
            ),
        )
        assertEquals(listOf("K", "V"), tableFull.headers)
        assertEquals(listOf(listOf("cpu", "42%"), listOf("mem", "60%")), tableFull.rows)
        assertEquals(
            "| K | V |\n| --- | --- |\n| cpu | 42% |\n| mem | 60% |",
            table.buildContent(tableFull),
        )
        val hugeHeaders = (1..8).map { "H".repeat(40) }
        val hugeRows = (1..20).map { (1..8).map { "V".repeat(40) } }
        assertTrue(table.buildContent(BotWidgetsStatusFields("c1", headers = hugeHeaders, rows = hugeRows)).length <= 4000)

        // BADGE
        val badge = assertNotNull(byKind[BotWidgetsStatusKind.BADGE])
        assertNull(badge.parse(buildJsonObject { }))
        val badgeDefault = assertNotNull(badge.parse(buildJsonObject { put("chatId", "c1") }))
        assertEquals("**badge**: ``", badge.buildContent(badgeDefault))
        val badgeFull = assertNotNull(
            badge.parse(buildJsonObject { put("chatId", "c1"); put("label", "env"); put("value", "prod") }),
        )
        assertEquals("**env**: `prod`", badge.buildContent(badgeFull))

        // STATUS (inline "STATUS: $text")
        val status = assertNotNull(byKind[BotWidgetsStatusKind.STATUS])
        assertNull(status.parse(buildJsonObject { }))
        assertNull(status.parse(buildJsonObject { put("chatId", "c1") }))
        val statusAlias = assertNotNull(status.parse(buildJsonObject { put("chatId", "c1"); put("status", "ok") }))
        assertEquals("STATUS: ok", status.buildContent(statusAlias))

        // DIVIDER
        val divider = assertNotNull(byKind[BotWidgetsStatusKind.DIVIDER])
        assertNull(divider.parse(buildJsonObject { }))
        val dividerFull = assertNotNull(divider.parse(buildJsonObject { put("chatId", "c1"); put("label", "step 2") }))
        assertEquals("---\n**step 2**\n---", divider.buildContent(dividerFull))

        // PROGRESS
        val progress = assertNotNull(byKind[BotWidgetsStatusKind.PROGRESS])
        assertNull(progress.parse(buildJsonObject { }))
        val progressFull = assertNotNull(
            progress.parse(buildJsonObject { put("chatId", "c1"); put("title", "Build"); put("percent", 120) }),
        )
        assertEquals("Build", progressFull.label)
        assertEquals(100, progressFull.percent)
        assertEquals("**Build**\n`[##########]` 100%", progress.buildContent(progressFull))

        // COUNTDOWN
        val countdown = assertNotNull(byKind[BotWidgetsStatusKind.COUNTDOWN])
        assertNull(countdown.parse(buildJsonObject { }))
        val countdownDefault = assertNotNull(countdown.parse(buildJsonObject { put("chatId", "c1") }))
        assertEquals("Countdown", countdownDefault.label)
        assertEquals(60, countdownDefault.seconds)
        assertEquals("**Countdown**\n`T-60s`", countdown.buildContent(countdownDefault))
        val countdownFull = assertNotNull(
            countdown.parse(buildJsonObject { put("chatId", "c1"); put("title", "Launch"); put("seconds", 15) }),
        )
        assertEquals("**Launch**\n`T-15s`", countdown.buildContent(countdownFull))

        // ALERT
        val alert = assertNotNull(byKind[BotWidgetsStatusKind.ALERT])
        assertNull(alert.parse(buildJsonObject { }))
        assertNull(alert.parse(buildJsonObject { put("chatId", "c1") }))
        val alertFull = assertNotNull(
            alert.parse(buildJsonObject { put("chatId", "c1"); put("message", "disk full"); put("level", "warn") }),
        )
        assertEquals("disk full", alertFull.text)
        assertEquals("warn", alertFull.level)
        assertEquals("ALERT[warn]: disk full", alert.buildContent(alertFull))

        // REMIND
        val remind = assertNotNull(byKind[BotWidgetsStatusKind.REMIND])
        assertNull(remind.parse(buildJsonObject { }))
        assertNull(remind.parse(buildJsonObject { put("chatId", "c1") }))
        val remindFull = assertNotNull(remind.parse(buildJsonObject { put("chatId", "c1"); put("text", "standup") }))
        assertEquals("REMIND: standup", remind.buildContent(remindFull))
    }

    @Test
    fun `response builder preserves exact key order and per-endpoint extra fields`() {
        val byKind = BOT_WIDGETS_STATUS_SEND_TABLE.associateBy(BotWidgetsStatusSpec::kind)

        val tableResp = buildBotWidgetsStatusResponse(
            spec = assertNotNull(byKind[BotWidgetsStatusKind.TABLE]),
            messageId = "bot_1",
            fields = BotWidgetsStatusFields("c1", rows = listOf(listOf("a"), listOf("b"))),
        )
        assertEquals(listOf("ok", "messageId", "type", "rows"), tableResp.keys.toList())
        assertEquals(true, (tableResp["ok"] as JsonPrimitive).booleanOrNull)
        assertEquals("bot_1", (tableResp["messageId"] as JsonPrimitive).contentOrNull)
        assertEquals("MARKDOWN", (tableResp["type"] as JsonPrimitive).contentOrNull)
        assertEquals(2, (tableResp["rows"] as JsonPrimitive).intOrNull)

        val progressResp = buildBotWidgetsStatusResponse(
            spec = assertNotNull(byKind[BotWidgetsStatusKind.PROGRESS]),
            messageId = "bot_2",
            fields = BotWidgetsStatusFields("c1", percent = 55),
        )
        assertEquals(listOf("ok", "messageId", "percent"), progressResp.keys.toList())
        assertEquals(55, (progressResp["percent"] as JsonPrimitive).intOrNull)

        val countdownResp = buildBotWidgetsStatusResponse(
            spec = assertNotNull(byKind[BotWidgetsStatusKind.COUNTDOWN]),
            messageId = "bot_3",
            fields = BotWidgetsStatusFields("c1", seconds = 30),
        )
        assertEquals(listOf("ok", "messageId", "seconds"), countdownResp.keys.toList())
        assertEquals(30, (countdownResp["seconds"] as JsonPrimitive).intOrNull)

        val alertResp = buildBotWidgetsStatusResponse(
            spec = assertNotNull(byKind[BotWidgetsStatusKind.ALERT]),
            messageId = "bot_4",
            fields = BotWidgetsStatusFields("c1", level = "critical"),
        )
        assertEquals(listOf("ok", "messageId", "type", "level"), alertResp.keys.toList())
        assertEquals("SYSTEM", (alertResp["type"] as JsonPrimitive).contentOrNull)
        assertEquals("critical", (alertResp["level"] as JsonPrimitive).contentOrNull)

        listOf(
            BotWidgetsStatusKind.STATUS to "SYSTEM",
            BotWidgetsStatusKind.HR to "MARKDOWN",
            BotWidgetsStatusKind.BADGE to "MARKDOWN",
            BotWidgetsStatusKind.REMIND to "SYSTEM",
            BotWidgetsStatusKind.DIVIDER to "MARKDOWN",
        ).forEach { (kind, expectedType) ->
            val resp = buildBotWidgetsStatusResponse(
                spec = assertNotNull(byKind[kind]),
                messageId = "bot_x",
                fields = BotWidgetsStatusFields("c1"),
            )
            assertEquals(listOf("ok", "messageId", "type"), resp.keys.toList(), "key order mismatch for $kind")
            assertEquals(expectedType, (resp["type"] as JsonPrimitive).contentOrNull, "type mismatch for $kind")
        }
    }
}
