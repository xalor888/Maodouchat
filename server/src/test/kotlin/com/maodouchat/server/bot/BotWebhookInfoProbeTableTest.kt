package com.maodouchat.server.bot

import com.maodouchat.server.plugins.BOT_READ_PROBE_TABLE
import com.maodouchat.server.plugins.BOT_WEBHOOK_INFO_READ_PROBE_ROUTES
import com.maodouchat.server.plugins.BotReadProbeField
import com.maodouchat.server.plugins.BotReadProbeSpec
import com.maodouchat.server.plugins.buildBotReadProbePayload
import com.maodouchat.server.repository.BotDto
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Batch 31：`BOT_WEBHOOK_INFO_READ_PROBE_ROUTES` 字段顺序、取值与与无 DB 总表隔离的单测。
 *
 * 注：`pendingUpdateCount` 在运行时由 `configureBotReadProbeTableRoutes` 通过挂起函数
 * `BotRepository.countPendingUpdates(bot.id)`（在 `logCommand` 前）异步查询后传入；
 * 本单测无数据库，使用 `buildBotReadProbePayload` 默认值 `0L` 与显式传值 `7L` 验证渲染，不依赖 DB。
 */
class BotWebhookInfoProbeTableTest {

    private val getWebhookInfoKeys = listOf(
        "ok",
        "botId",
        "url",
        "hasCustomCertificate",
        "pendingUpdateCount",
        "maxConnections",
        "enabled",
    )

    private val webhookInfoKeys = listOf(
        "url",
        "hasCustomCertificate",
        "pendingUpdateCount",
        "signed",
        "signatureHeader",
        "maxConnections",
    )

    private val fakeBot = BotDto(
        id = "bot_wh_1",
        ownerUserId = "user_1",
        name = "Webhook Bot",
        username = "webhook_bot",
        description = "Webhook probe test",
        tokenPrefix = "mdc_bot",
        webhookUrl = null,
        enabled = true,
        createdAt = 1L,
        updatedAt = 2L,
    )

    @Test
    fun `table contains exactly two webhook info specs with exact paths and commands`() {
        assertEquals(2, BOT_WEBHOOK_INFO_READ_PROBE_ROUTES.size)
        assertEquals(
            listOf("/api/bot/getWebhookInfo" to "getWebhookInfo", "/api/bot/webhookInfo" to "webhookInfo"),
            BOT_WEBHOOK_INFO_READ_PROBE_ROUTES.map { it.path to it.command },
        )

        val basePaths = BOT_READ_PROBE_TABLE.map(BotReadProbeSpec::path).toSet()
        BOT_WEBHOOK_INFO_READ_PROBE_ROUTES.forEach { spec ->
            assertFalse(spec.path in basePaths, "${spec.path} must stay separate from DB-free BOT_READ_PROBE_TABLE")
        }
    }

    @Test
    fun `field sequences match original routes exactly and webhookInfo omits ok and botId`() {
        val byPath = BOT_WEBHOOK_INFO_READ_PROBE_ROUTES.associateBy(BotReadProbeSpec::path)

        val getSpec = byPath.getValue("/api/bot/getWebhookInfo")
        assertEquals(getWebhookInfoKeys, getSpec.fields.map(BotReadProbeField::name))
        assertEquals(listOf("pendingUpdateCount"), getSpec.fields.filter { it.usesPendingUpdates }.map { it.name })

        val infoSpec = byPath.getValue("/api/bot/webhookInfo")
        assertEquals(webhookInfoKeys, infoSpec.fields.map(BotReadProbeField::name))
        assertFalse("ok" in infoSpec.fields.map(BotReadProbeField::name), "webhookInfo must not contain ok")
        assertFalse("botId" in infoSpec.fields.map(BotReadProbeField::name), "webhookInfo must not contain botId")
        assertEquals(listOf("pendingUpdateCount"), infoSpec.fields.filter { it.usesPendingUpdates }.map { it.name })
    }

    @Test
    fun `buildBotReadProbePayload preserves key order and values without database`() {
        val byPath = BOT_WEBHOOK_INFO_READ_PROBE_ROUTES.associateBy(BotReadProbeSpec::path)
        val getSpec = byPath.getValue("/api/bot/getWebhookInfo")
        val infoSpec = byPath.getValue("/api/bot/webhookInfo")

        val getPayloadNullUrl = buildBotReadProbePayload(getSpec, fakeBot)
        assertEquals(getWebhookInfoKeys, getPayloadNullUrl.keys.toList())
        assertEquals(true, (getPayloadNullUrl["ok"] as JsonPrimitive).booleanOrNull)
        assertEquals("bot_wh_1", (getPayloadNullUrl["botId"] as JsonPrimitive).content)
        assertEquals("", (getPayloadNullUrl["url"] as JsonPrimitive).content)
        assertEquals(false, (getPayloadNullUrl["hasCustomCertificate"] as JsonPrimitive).booleanOrNull)
        assertEquals(0L, (getPayloadNullUrl["pendingUpdateCount"] as JsonPrimitive).longOrNull)
        assertEquals(40, (getPayloadNullUrl["maxConnections"] as JsonPrimitive).intOrNull)
        assertEquals(true, (getPayloadNullUrl["enabled"] as JsonPrimitive).booleanOrNull)

        val botWithHook = fakeBot.copy(webhookUrl = "https://example.com/hook", enabled = false)
        val getPayloadWithHook = buildBotReadProbePayload(getSpec, botWithHook, pendingUpdateCount = 7L)
        assertEquals("https://example.com/hook", (getPayloadWithHook["url"] as JsonPrimitive).content)
        assertEquals(7L, (getPayloadWithHook["pendingUpdateCount"] as JsonPrimitive).longOrNull)
        assertEquals(false, (getPayloadWithHook["enabled"] as JsonPrimitive).booleanOrNull)

        val infoPayloadNullUrl = buildBotReadProbePayload(infoSpec, fakeBot)
        assertEquals(webhookInfoKeys, infoPayloadNullUrl.keys.toList())
        assertFalse("ok" in infoPayloadNullUrl.keys)
        assertFalse("botId" in infoPayloadNullUrl.keys)
        assertEquals("", (infoPayloadNullUrl["url"] as JsonPrimitive).content)
        assertEquals(false, (infoPayloadNullUrl["hasCustomCertificate"] as JsonPrimitive).booleanOrNull)
        assertEquals(0L, (infoPayloadNullUrl["pendingUpdateCount"] as JsonPrimitive).longOrNull)
        assertEquals(true, (infoPayloadNullUrl["signed"] as JsonPrimitive).booleanOrNull)
        assertEquals("X-Maodouchat-Signature", (infoPayloadNullUrl["signatureHeader"] as JsonPrimitive).content)
        assertEquals(40, (infoPayloadNullUrl["maxConnections"] as JsonPrimitive).intOrNull)

        val infoPayloadWithHook = buildBotReadProbePayload(infoSpec, botWithHook, pendingUpdateCount = 7L)
        assertEquals("https://example.com/hook", (infoPayloadWithHook["url"] as JsonPrimitive).content)
        assertEquals(7L, (infoPayloadWithHook["pendingUpdateCount"] as JsonPrimitive).longOrNull)
        assertTrue(infoPayloadWithHook["signed"] is JsonPrimitive)
    }
}
