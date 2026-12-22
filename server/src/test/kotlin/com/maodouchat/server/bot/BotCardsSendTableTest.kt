package com.maodouchat.server.bot

import com.maodouchat.server.plugins.BOT_CARDS_DATA_SEND_KINDS
import com.maodouchat.server.plugins.BOT_CARDS_FLOW_SEND_KINDS
import com.maodouchat.server.plugins.BOT_CARDS_QUOTE_SEND_KINDS
import com.maodouchat.server.plugins.BOT_CARDS_SEND_MESSAGE_TYPE
import com.maodouchat.server.plugins.BOT_CARDS_SEND_RESPONSE_KEYS
import com.maodouchat.server.plugins.BOT_CARDS_SEND_TABLE
import com.maodouchat.server.plugins.BOT_HINT_CARDS_SEND_KINDS
import com.maodouchat.server.plugins.BotCardsSendGuard
import com.maodouchat.server.plugins.BotCardsSendKind
import com.maodouchat.server.plugins.BotCardsSendSpec
import com.maodouchat.server.plugins.buildBotCardsSendResponse
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BotCardsSendTableTest {

    private data class ExpectedCardsSend(
        val path: String,
        val command: String,
        val kind: BotCardsSendKind,
        val guardErrors: List<String>,
        val missingRequiredError: String,
    )

    private val expectedEntries = listOf(
        ExpectedCardsSend(
            path = "/api/bot/sendQuoteCard",
            command = "sendQuoteCard",
            kind = BotCardsSendKind.QUOTE_CARD,
            guardErrors = listOf("markdown disabled by admin"),
            missingRequiredError = "chatId/quote required",
        ),
        ExpectedCardsSend(
            path = "/api/bot/sendBanner",
            command = "sendBanner",
            kind = BotCardsSendKind.BANNER,
            guardErrors = listOf("markdown disabled by admin"),
            missingRequiredError = "chatId/text required",
        ),
        ExpectedCardsSend(
            path = "/api/bot/sendJsonCard",
            command = "sendJsonCard",
            kind = BotCardsSendKind.JSON_CARD,
            guardErrors = listOf("markdown disabled by admin"),
            missingRequiredError = "chatId/json required",
        ),
        ExpectedCardsSend(
            path = "/api/bot/sendTimeline",
            command = "sendTimeline",
            kind = BotCardsSendKind.TIMELINE,
            guardErrors = listOf("markdown_disabled"),
            missingRequiredError = "chatId/items required",
        ),
        ExpectedCardsSend(
            path = "/api/bot/sendMetric",
            command = "sendMetric",
            kind = BotCardsSendKind.METRIC,
            guardErrors = listOf("markdown_disabled"),
            missingRequiredError = "chatId required",
        ),
        ExpectedCardsSend(
            path = "/api/bot/sendSteps",
            command = "sendSteps",
            kind = BotCardsSendKind.STEPS,
            guardErrors = listOf("markdown_disabled"),
            missingRequiredError = "chatId/steps required",
        ),
        ExpectedCardsSend(
            path = "/api/bot/sendCompare",
            command = "sendCompare",
            kind = BotCardsSendKind.COMPARE,
            guardErrors = listOf("markdown_disabled"),
            missingRequiredError = "chatId required",
        ),
        ExpectedCardsSend(
            path = "/api/bot/sendMentionCard",
            command = "sendMentionCard",
            kind = BotCardsSendKind.MENTION_CARD,
            guardErrors = listOf("markdown_disabled", "mentions_disabled"),
            missingRequiredError = "chatId required",
        ),
        ExpectedCardsSend(
            path = "/api/bot/sendNudgeCard",
            command = "sendNudgeCard",
            kind = BotCardsSendKind.NUDGE_CARD,
            guardErrors = listOf("markdown_disabled", "nudge_disabled"),
            missingRequiredError = "chatId required",
        ),
        ExpectedCardsSend(
            path = "/api/bot/sendContactCard",
            command = "sendContactCard",
            kind = BotCardsSendKind.CONTACT_CARD,
            guardErrors = listOf("markdown_disabled", "contact_card_disabled"),
            missingRequiredError = "chatId required",
        ),
    )

    @Test
    fun `table contains 10 unique card send routes with api bot prefix and disjoint cluster partitions`() {
        assertEquals(10, expectedEntries.size)
        assertEquals(10, BOT_CARDS_SEND_TABLE.size)

        val paths = BOT_CARDS_SEND_TABLE.map(BotCardsSendSpec::path)
        assertEquals(paths.size, paths.toSet().size, "duplicate paths in BOT_CARDS_SEND_TABLE")

        val commands = BOT_CARDS_SEND_TABLE.map(BotCardsSendSpec::command)
        assertEquals(commands.size, commands.toSet().size, "duplicate commands in BOT_CARDS_SEND_TABLE")

        val kinds = BOT_CARDS_SEND_TABLE.map(BotCardsSendSpec::kind)
        assertEquals(kinds.size, kinds.toSet().size, "duplicate kinds in BOT_CARDS_SEND_TABLE")
        assertEquals(BotCardsSendKind.entries.toSet(), kinds.toSet(), "enum kinds mismatch")

        val partitions = listOf(
            BOT_CARDS_QUOTE_SEND_KINDS,
            BOT_CARDS_DATA_SEND_KINDS,
            BOT_CARDS_FLOW_SEND_KINDS,
            BOT_HINT_CARDS_SEND_KINDS,
        )
        assertEquals(
            BotCardsSendKind.entries.size,
            partitions.sumOf(Set<BotCardsSendKind>::size),
            "cluster partitions must be pairwise disjoint",
        )
        assertEquals(
            BotCardsSendKind.entries.toSet(),
            partitions.flatten().toSet(),
            "cluster partitions must cover all kinds",
        )

        BOT_CARDS_SEND_TABLE.forEach { spec ->
            assertTrue(spec.path.startsWith("/api/bot/"), "expected /api/bot/ prefix for ${spec.path}")
            assertEquals("/api/bot/${spec.command}", spec.path, "path/command alignment mismatch for ${spec.path}")
        }
    }

    @Test
    fun `every spec matches exact contract for guards and missingRequiredError`() {
        assertEquals(expectedEntries.size, BOT_CARDS_SEND_TABLE.size)
        expectedEntries.zip(BOT_CARDS_SEND_TABLE).forEach { (expected, actual) ->
            assertEquals(expected.path, actual.path, "path mismatch")
            assertEquals(expected.command, actual.command, "command mismatch for ${expected.path}")
            assertEquals(expected.kind, actual.kind, "kind mismatch for ${expected.path}")
            assertEquals(
                expected.guardErrors,
                actual.guards.map(BotCardsSendGuard::error),
                "guards mismatch for ${expected.path}",
            )
            assertEquals(
                expected.missingRequiredError,
                actual.missingRequiredError,
                "missingRequiredError mismatch for ${expected.path}",
            )
        }
    }

    @Test
    fun `markdown guard wording split and 3 feature guard ordering match source`() {
        val adminMarkdownCommands = BOT_CARDS_SEND_TABLE
            .filter { it.guards.firstOrNull()?.error == "markdown disabled by admin" }
            .map(BotCardsSendSpec::command)
            .toSet()
        val codeMarkdownCommands = BOT_CARDS_SEND_TABLE
            .filter { it.guards.firstOrNull()?.error == "markdown_disabled" }
            .map(BotCardsSendSpec::command)
            .toSet()

        assertEquals(
            setOf("sendQuoteCard", "sendBanner", "sendJsonCard"),
            adminMarkdownCommands,
        )
        assertEquals(
            setOf(
                "sendTimeline",
                "sendMetric",
                "sendSteps",
                "sendCompare",
                "sendMentionCard",
                "sendNudgeCard",
                "sendContactCard",
            ),
            codeMarkdownCommands,
        )

        val extraGuarded = BOT_CARDS_SEND_TABLE
            .filter { it.guards.size > 1 }
            .associate { it.command to it.guards.map(BotCardsSendGuard::error) }
        assertEquals(
            mapOf(
                "sendMentionCard" to listOf("markdown_disabled", "mentions_disabled"),
                "sendNudgeCard" to listOf("markdown_disabled", "nudge_disabled"),
                "sendContactCard" to listOf("markdown_disabled", "contact_card_disabled"),
            ),
            extraGuarded,
        )
    }

    @Test
    fun `all 10 routes share MARKDOWN messageType and exact response key order`() {
        assertEquals("MARKDOWN", BOT_CARDS_SEND_MESSAGE_TYPE)
        assertEquals(listOf("ok", "messageId", "type"), BOT_CARDS_SEND_RESPONSE_KEYS)

        BOT_CARDS_SEND_TABLE.forEach { spec ->
            val resp = buildBotCardsSendResponse("bot_${spec.command}")
            assertEquals(
                listOf("ok", "messageId", "type"),
                resp.keys.toList(),
                "response key order mismatch for ${spec.path}",
            )
            assertEquals(true, (resp["ok"] as JsonPrimitive).booleanOrNull)
            assertEquals("bot_${spec.command}", (resp["messageId"] as JsonPrimitive).contentOrNull)
            assertEquals("MARKDOWN", (resp["type"] as JsonPrimitive).contentOrNull)
        }
    }

    @Test
    fun `parse rejects missing required fields and extracts complete fields for all 10 specs`() {
        val byKind = BOT_CARDS_SEND_TABLE.associateBy(BotCardsSendSpec::kind)

        // QUOTE_CARD
        val quote = assertNotNull(byKind[BotCardsSendKind.QUOTE_CARD])
        assertNull(quote.parse(buildJsonObject { }))
        assertNull(quote.parse(buildJsonObject { put("chatId", "c1") }))
        val quoteFull = assertNotNull(
            quote.parse(buildJsonObject { put("chatId", "c1"); put("quote", "Stay curious"); put("by", "Ada") }),
        )
        assertEquals("c1", quoteFull.chatId)
        assertEquals("Stay curious", quoteFull.text)
        assertEquals("Ada", quoteFull.secondary)
        assertEquals("> Stay curious\n— *Ada*", quote.buildContent(quoteFull))

        // BANNER
        val banner = assertNotNull(byKind[BotCardsSendKind.BANNER])
        assertNull(banner.parse(buildJsonObject { }))
        assertNull(banner.parse(buildJsonObject { put("chatId", "c1") }))
        val bannerFull = assertNotNull(
            banner.parse(buildJsonObject { put("chatId", "c1"); put("message", "Maintenance at 02:00") }),
        )
        assertEquals("Banner", bannerFull.title)
        assertEquals("Maintenance at 02:00", bannerFull.text)
        assertEquals("## Banner\nMaintenance at 02:00", banner.buildContent(bannerFull))

        // JSON_CARD
        val jsonCard = assertNotNull(byKind[BotCardsSendKind.JSON_CARD])
        assertNull(jsonCard.parse(buildJsonObject { }))
        assertNull(jsonCard.parse(buildJsonObject { put("chatId", "c1") }))
        val jsonCardFull = assertNotNull(
            jsonCard.parse(buildJsonObject { put("chatId", "c1"); put("data", buildJsonObject { put("k", 1) }) }),
        )
        assertEquals("{\"k\":1}", jsonCardFull.text)
        assertEquals("```json\n{\"k\":1}\n```", jsonCard.buildContent(jsonCardFull))

        // TIMELINE
        val timeline = assertNotNull(byKind[BotCardsSendKind.TIMELINE])
        assertNull(timeline.parse(buildJsonObject { }))
        assertNull(timeline.parse(buildJsonObject { put("chatId", "c1") }))
        val timelineFull = assertNotNull(
            timeline.parse(
                buildJsonObject {
                    put("chatId", "c1")
                    put("title", "Release")
                    put("items", buildJsonArray { add("Build"); add("Deploy") })
                },
            ),
        )
        assertEquals("Release", timelineFull.title)
        assertEquals(listOf("Build", "Deploy"), timelineFull.items)
        assertEquals("### Release\n1. Build\n2. Deploy", timeline.buildContent(timelineFull))

        // METRIC
        val metric = assertNotNull(byKind[BotCardsSendKind.METRIC])
        assertNull(metric.parse(buildJsonObject { }))
        val metricDefault = assertNotNull(metric.parse(buildJsonObject { put("chatId", "c1") }))
        assertEquals("**metric**  \n`0`", metric.buildContent(metricDefault))
        val metricFull = assertNotNull(
            metric.parse(buildJsonObject { put("chatId", "c1"); put("label", "QPS"); put("value", "1200"); put("unit", "req/s") }),
        )
        assertEquals("**QPS**  \n`1200 req/s`", metric.buildContent(metricFull))

        // STEPS
        val steps = assertNotNull(byKind[BotCardsSendKind.STEPS])
        assertNull(steps.parse(buildJsonObject { }))
        assertNull(steps.parse(buildJsonObject { put("chatId", "c1") }))
        assertNull(steps.parse(buildJsonObject { put("chatId", "c1"); put("steps", buildJsonArray { }) }))
        val stepsFull = assertNotNull(
            steps.parse(
                buildJsonObject {
                    put("chatId", "c1")
                    put("steps", buildJsonArray { add("Clone"); add("Test") })
                },
            ),
        )
        assertEquals("Steps", stepsFull.title)
        assertEquals(listOf("Clone", "Test"), stepsFull.items)
        assertEquals("### Steps\n1. Clone\n2. Test", steps.buildContent(stepsFull))

        // COMPARE
        val compare = assertNotNull(byKind[BotCardsSendKind.COMPARE])
        assertNull(compare.parse(buildJsonObject { }))
        val compareDefault = assertNotNull(compare.parse(buildJsonObject { put("chatId", "c1") }))
        assertEquals("| Left | Right |\n| --- | --- |\n| A | B |", compare.buildContent(compareDefault))
        val compareFull = assertNotNull(
            compare.parse(buildJsonObject { put("chatId", "c1"); put("left", "v1"); put("right", "v2") }),
        )
        assertEquals("| Left | Right |\n| --- | --- |\n| v1 | v2 |", compare.buildContent(compareFull))

        // MENTION_CARD
        val mention = assertNotNull(byKind[BotCardsSendKind.MENTION_CARD])
        assertNull(mention.parse(buildJsonObject { }))
        val mentionDefault = assertNotNull(mention.parse(buildJsonObject { put("chatId", "c1") }))
        assertEquals("> @mention", mention.buildContent(mentionDefault))
        val mentionFull = assertNotNull(mention.parse(buildJsonObject { put("chatId", "c1"); put("label", "alice") }))
        assertEquals("> @alice", mention.buildContent(mentionFull))

        // NUDGE_CARD
        val nudge = assertNotNull(byKind[BotCardsSendKind.NUDGE_CARD])
        assertNull(nudge.parse(buildJsonObject { }))
        val nudgeDefault = assertNotNull(nudge.parse(buildJsonObject { put("chatId", "c1") }))
        assertEquals("> ~nudge:nudge~", nudge.buildContent(nudgeDefault))
        val nudgeFull = assertNotNull(nudge.parse(buildJsonObject { put("chatId", "c1"); put("text", "ping") }))
        assertEquals("> ~nudge:ping~", nudge.buildContent(nudgeFull))

        // CONTACT_CARD
        val contact = assertNotNull(byKind[BotCardsSendKind.CONTACT_CARD])
        assertNull(contact.parse(buildJsonObject { }))
        val contactDefault = assertNotNull(contact.parse(buildJsonObject { put("chatId", "c1") }))
        assertEquals("> ~card:contact~", contact.buildContent(contactDefault))
        val contactFull = assertNotNull(contact.parse(buildJsonObject { put("chatId", "c1"); put("name", "Bob") }))
        assertEquals("> ~card:Bob~", contact.buildContent(contactFull))
    }
}
