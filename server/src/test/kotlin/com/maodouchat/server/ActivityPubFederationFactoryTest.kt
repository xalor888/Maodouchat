package com.maodouchat.server

import com.maodouchat.server.plugins.ActivityPubFederationFactory
import com.maodouchat.server.plugins.InMemoryActivityPubDeliveryQueue
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ActivityPubFederationFactoryTest {

    private val seed = ByteArray(32) { it.toByte() }
    private val queue = InMemoryActivityPubDeliveryQueue()

    private fun build(
        enabled: Boolean = true,
        seedBytes: ByteArray = seed,
        baseUrl: String = "https://a.test",
    ) = ActivityPubFederationFactory.build(
        enabled = enabled,
        actorSeed = seedBytes,
        baseUrl = baseUrl,
        queue = queue,
        httpGet = { 200 to """{"publicKey":{}}""" },
        httpPost = { _, _, _ -> 202 },
        clock = { 0L },
    )

    @Test
    fun `disabled returns null so the route keeps returning 501`() {
        assertNull(build(enabled = false), "关闭时不得装配任何处理器")
    }

    @Test
    fun `enabled assembles a service whose inbox is present`() {
        assertNotNull(assertNotNull(build()).inbox(), "开启后必须真的能接收（不是只有出站）")
    }

    @Test
    fun `bad seed or blank base url refuses to assemble instead of half working`() {
        assertNull(build(seedBytes = ByteArray(16)), "非 32 字节种子必须拒绝")
        assertNull(build(baseUrl = "  "), "空 baseUrl 必须拒绝")
    }
}
