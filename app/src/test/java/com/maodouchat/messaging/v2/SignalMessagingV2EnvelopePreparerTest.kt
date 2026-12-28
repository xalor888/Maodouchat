package com.maodouchat.messaging.v2

import com.maodouchat.crypto.SignalProtocol
import com.maodouchat.data.local.entity.MessagingV2OutboxEntity
import com.maodouchat.domain.messaging.DeviceCiphertext
import com.maodouchat.domain.messaging.MessagingV2ConversationSnapshot
import com.maodouchat.domain.messaging.MessagingV2DeviceTarget
import com.maodouchat.domain.messaging.MessagingV2StaleGroupControlException
import com.maodouchat.domain.messaging.MultiRecipientEnvelopePayload
import com.maodouchat.domain.messaging.NoRecipientDevicesException
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest

/**
 * Signal 信封加密准备器的第一批证据。
 *
 * 这个类决定「哪些明文、加密给哪些设备」，是客户端侧最要害的一段逻辑，
 * 而它此前零测试（`app/src/test/java/com/maodouchat/messaging/v2/` 下 20 个文件里没有它）。
 *
 * 它只依赖三个可注入的东西（`SignalProtocol` + 快照 provider + `ensureGroupReady`），
 * 所以能在 JVM 单测里把加密层替换成替身，专门验「准备器自己的守卫」：
 * 快照归属、群控过期、覆盖集合、以及明文不出现在信封里。
 */
class SignalMessagingV2EnvelopePreparerTest {

    private val protocol = mockk<SignalProtocol>()

    private val plaintextSentinel = "PLAINTEXT-SENTINEL-2f9c41d7"

    private fun outbox(
        kind: String = "DATA",
        conversationId: String = "c1",
        ownerUserId: String = "u1",
        groupRevision: Long? = null,
    ) = MessagingV2OutboxEntity(
        messageId = "m1",
        ownerUserId = ownerUserId,
        conversationId = conversationId,
        kind = kind,
        localPayload = """{"type":"TEXT","body":"$plaintextSentinel"}""",
        clientTimestamp = 1_000L,
        groupRevision = groupRevision,
    )

    private fun snapshot(
        conversationId: String = "c1",
        ownerUserId: String = "u1",
        isGroup: Boolean = false,
        memberRevision: Long = 7L,
        targets: Set<MessagingV2DeviceTarget> = setOf(MessagingV2DeviceTarget("u2", 1)),
    ) = MessagingV2ConversationSnapshot(
        conversationId = conversationId,
        ownerUserId = ownerUserId,
        isGroup = isGroup,
        memberRevision = memberRevision,
        participantUserIds = listOf("u1", "u2"),
        targets = targets,
    )

    private fun preparerFor(snapshot: MessagingV2ConversationSnapshot) =
        SignalMessagingV2EnvelopePreparer(
            signalProtocol = protocol,
            snapshotProvider = { _, _ -> snapshot },
        )

    private fun directPayload(vararg targets: MessagingV2DeviceTarget) = MultiRecipientEnvelopePayload(
        envelope = "e",
        targets = emptyList(),
        ciphertexts = targets.map {
            DeviceCiphertext(it.userId, it.deviceId, "TEXT", "CIPHER-${it.userId}-${it.deviceId}")
        },
    )

    @Test
    fun `a snapshot for another conversation is rejected before any encryption`() = runTest {
        val preparer = preparerFor(snapshot(conversationId = "other"))

        val error = assertFailsWith<IllegalArgumentException> { preparer.prepare("t", outbox()) }
        assertTrue(
            error.message!!.contains("messaging_v2_snapshot_mismatch"),
            "必须明确报出快照不匹配：${error.message}",
        )
        coVerify(exactly = 0) {
            protocol.encryptMultiRecipientContentEnvelopeForTargets(any(), any(), any(), any(), any(), any(), any(), any())
        }
    }

    @Test
    fun `a snapshot owned by another user is rejected before any encryption`() = runTest {
        val preparer = preparerFor(snapshot(ownerUserId = "someone-else"))

        val error = assertFailsWith<IllegalArgumentException> { preparer.prepare("t", outbox()) }
        assertTrue(
            error.message!!.contains("messaging_v2_snapshot_owner_mismatch"),
            "必须明确报出归属不匹配：${error.message}",
        )
        coVerify(exactly = 0) {
            protocol.encryptMultiRecipientContentEnvelopeForTargets(any(), any(), any(), any(), any(), any(), any(), any())
        }
    }

    @Test
    fun `a stale group control is rejected before any encryption`() = runTest {
        val preparer = preparerFor(
            snapshot(isGroup = true, memberRevision = 7L, targets = setOf(MessagingV2DeviceTarget("u2", 1))),
        )
        // 群控消息携带的是旧修订（5 < 7）：此时加密出去只会让成员拿到失效的 sender key。
        val stale = outbox(kind = "SENDER_KEY", groupRevision = 5L)

        assertFailsWith<MessagingV2StaleGroupControlException> { preparer.prepare("t", stale) }
        coVerify(exactly = 0) { protocol.encryptGroupContentEnvelope(any(), any(), any(), any()) }
        coVerify(exactly = 0) {
            protocol.encryptMultiRecipientContentEnvelopeForTargets(any(), any(), any(), any(), any(), any(), any(), any())
        }
    }

    @Test
    fun `group control whose envelopes do not match the snapshot are rejected`() = runTest {
        val targets = setOf(MessagingV2DeviceTarget("u2", 1), MessagingV2DeviceTarget("u3", 1))
        val preparer = preparerFor(snapshot(isGroup = true, memberRevision = 7L, targets = targets))
        // 加密层只覆盖了两个目标中的一个：直接发出去会让某个成员收不到群控消息。
        coEvery {
            protocol.encryptMultiRecipientContentEnvelopeForTargets(any(), any(), any(), any(), any(), any(), any(), any())
        } returns Result.success(directPayload(MessagingV2DeviceTarget("u2", 1)))

        val error = assertFailsWith<IllegalStateException> {
            preparer.prepare("t", outbox(kind = "KEY_REQUEST", groupRevision = 7L))
        }
        assertTrue(
            error.message!!.contains("messaging_v2_group_control_coverage_mismatch"),
            "覆盖不一致必须被拦下：${error.message}",
        )
    }

    @Test
    fun `direct send whose envelopes do not match the snapshot are rejected`() = runTest {
        val targets = setOf(MessagingV2DeviceTarget("u2", 1), MessagingV2DeviceTarget("u3", 1))
        val preparer = preparerFor(snapshot(targets = targets))
        coEvery {
            protocol.encryptMultiRecipientContentEnvelopeForTargets(any(), any(), any(), any(), any(), any(), any(), any())
        } returns Result.success(directPayload(MessagingV2DeviceTarget("u2", 1)))

        val error = assertFailsWith<IllegalStateException> { preparer.prepare("t", outbox()) }
        assertTrue(
            error.message!!.contains("messaging_v2_crypto_coverage_mismatch"),
            "覆盖不一致必须被拦下：${error.message}",
        )
    }

    @Test
    fun `a direct send with no targets encrypts nothing`() = runTest {
        val preparer = preparerFor(snapshot(targets = emptySet()))

        val prepared = preparer.prepare("t", outbox())

        assertTrue(prepared.envelopes.isEmpty(), "没有目标设备时不该产出信封：${prepared.envelopes}")
        coVerify(exactly = 0) {
            protocol.encryptMultiRecipientContentEnvelopeForTargets(any(), any(), any(), any(), any(), any(), any(), any())
        }
    }

    /**
     * 明文边界（与已立的不变量 9 呼应）：明文进加密层，密文出到信封。
     *
     * 断言刻意分三截，缺一不可：
     * 1. 加密层确实收到了明文（证明这次真的加密了，不是「什么都没做」也能过）；
     * 2. 加密层确实产出了信封（同上）；
     * 3. 信封里带的是加密层返回的密文标记，而不是明文。
     *
     * 只断言 3 会变成自证，一个什么都不做的实现也能满足「信封里没有明文」。
     */
    @Test
    fun `the plaintext goes into the cipher and never into the envelope`() = runTest {
        val sentPlaintext = slot<String>()
        coEvery {
            protocol.encryptMultiRecipientContentEnvelopeForTargets(
                token = any(),
                recipientIds = any(),
                plaintext = capture(sentPlaintext),
                payloadType = any(),
                includeCurrentUserDevices = any(),
                requiredRecipientIds = any(),
                expectedDeviceIdsByRecipient = any(),
                forceRefreshSessions = any(),
            )
        } returns Result.success(directPayload(MessagingV2DeviceTarget("u2", 1)))
        every { protocol.encryptGroupContentEnvelope(any(), any(), any(), any()) } returns
            Result.success("CIPHER-GROUP")

        val prepared = preparerFor(snapshot()).prepare("t", outbox())

        assertTrue(sentPlaintext.isCaptured, "加密层必须被真正调用")
        assertTrue(
            sentPlaintext.captured.contains(plaintextSentinel),
            "加密层收到的应当就是待加密的明文负载：${sentPlaintext.captured}",
        )
        assertEquals(1, prepared.envelopes.size, "有一个目标设备就应当产出一个信封")

        val envelope = prepared.envelopes.single()
        assertEquals("CIPHER-u2-1", envelope.ciphertext, "信封必须携带加密层返回的密文")
        assertFalse(envelope.ciphertext.contains(plaintextSentinel), "信封里出现了明文：${envelope.ciphertext}")
        assertFalse(envelope.ciphertextType.contains(plaintextSentinel))
        assertFalse(envelope.recipientUserId.contains(plaintextSentinel))
    }

    @Test
    fun `a group encryption failure surfaces instead of producing envelopes`() = runTest {
        val preparer = preparerFor(snapshot(isGroup = true, memberRevision = 7L))
        every { protocol.encryptGroupContentEnvelope(any(), any(), any(), any()) } returns
            Result.failure(IllegalStateException("crypto down"))

        val error = assertFailsWith<IllegalStateException> { preparer.prepare("t", outbox()) }
        assertTrue(error.message!!.contains("crypto down"), "加密失败必须原样上抛，不能吞成空信封：${error.message}")
    }

    @Test
    fun `a direct encryption failure surfaces instead of producing envelopes`() = runTest {
        val preparer = preparerFor(snapshot())
        coEvery {
            protocol.encryptMultiRecipientContentEnvelopeForTargets(any(), any(), any(), any(), any(), any(), any(), any())
        } returns Result.failure(IllegalStateException("crypto down"))

        val error = assertFailsWith<IllegalStateException> { preparer.prepare("t", outbox()) }
        assertTrue(error.message!!.contains("crypto down"), "加密失败必须原样上抛：${error.message}")
    }

    @Test
    fun `cancellation in the encryption layer propagates instead of becoming a failure`() = runTest {
        val preparer = preparerFor(snapshot())
        coEvery {
            protocol.encryptMultiRecipientContentEnvelopeForTargets(any(), any(), any(), any(), any(), any(), any(), any())
        } coAnswers { throw CancellationException("cancelled") }

        assertFailsWith<CancellationException> { preparer.prepare("t", outbox()) }
    }

    @Test
    fun `the token passed to prepare is the token used for encryption`() = runTest {
        val seenTokens = mutableListOf<String>()
        coEvery {
            protocol.encryptMultiRecipientContentEnvelopeForTargets(
                token = capture(seenTokens),
                recipientIds = any(),
                plaintext = any(),
                payloadType = any(),
                includeCurrentUserDevices = any(),
                requiredRecipientIds = any(),
                expectedDeviceIdsByRecipient = any(),
                forceRefreshSessions = any(),
            )
        } returns Result.success(directPayload(MessagingV2DeviceTarget("u2", 1)))
        val preparer = preparerFor(snapshot())

        preparer.prepare("token-A", outbox())
        preparer.prepare("token-B", outbox())

        assertEquals(
            listOf("token-A", "token-B"),
            seenTokens,
            "每次 prepare 的 token 必须透传给加密层，不能缓存上一个账号的",
        )
    }

    @Test
    fun `a group send fans out the sender key ciphertext to every target`() = runTest {
        val targets = setOf(MessagingV2DeviceTarget("u2", 1), MessagingV2DeviceTarget("u3", 2))
        val readyCalls = mutableListOf<Pair<String, Long>>()
        val preparer = SignalMessagingV2EnvelopePreparer(
            signalProtocol = protocol,
            snapshotProvider = { _, _ -> snapshot(isGroup = true, memberRevision = 7L, targets = targets) },
            ensureGroupReady = { groupId, epoch -> readyCalls += groupId to epoch },
        )
        every { protocol.encryptGroupContentEnvelope(any(), any(), any(), any()) } returns
            Result.success("CIPHER-GROUP")

        val prepared = preparer.prepare("t", outbox())

        assertEquals(listOf("c1" to 7L), readyCalls, "有目标设备时必须先确保群组就绪：$readyCalls")
        assertEquals(7L, prepared.groupRevision, "群发信封带的是快照的成员修订")
        assertEquals(
            listOf("u2" to 1, "u3" to 2),
            prepared.envelopes.map { it.recipientUserId to it.recipientDeviceId },
            "每个目标设备恰好一个信封，按 (userId, deviceId) 排序",
        )
        assertTrue(
            prepared.envelopes.all { it.ciphertextType == "SENDER_KEY" && it.ciphertext == "CIPHER-GROUP" },
            "群发信封全是 sender key 密文：${prepared.envelopes}",
        )
    }

    @Test
    fun `cached snapshot is reused across sends and passes expected devices`() = runTest {
        var fetchCount = 0
        val caching = CachingMessagingV2ConversationSnapshotProvider(
            delegate = { _, _ ->
                fetchCount++
                snapshot(targets = setOf(MessagingV2DeviceTarget("u2", 1), MessagingV2DeviceTarget("u2", 2)))
            },
            ownerUserId = { "u1" },
        )
        val seenExpected = mutableListOf<Map<String, Set<Int>>?>()
        val seenForceRefresh = mutableListOf<Boolean>()
        coEvery {
            protocol.encryptMultiRecipientContentEnvelopeForTargets(
                token = any(),
                recipientIds = any(),
                plaintext = any(),
                payloadType = any(),
                includeCurrentUserDevices = any(),
                requiredRecipientIds = any(),
                expectedDeviceIdsByRecipient = any(),
                forceRefreshSessions = capture(seenForceRefresh),
            )
        } answers {
            seenExpected += arg<Map<String, Set<Int>>?>(6)
            Result.success(
                directPayload(MessagingV2DeviceTarget("u2", 1), MessagingV2DeviceTarget("u2", 2)),
            )
        }
        val preparer = SignalMessagingV2EnvelopePreparer(protocol, caching)

        preparer.prepare("t", outbox())
        preparer.prepare("t", outbox())

        assertEquals(1, fetchCount, "缓存命中时不应重复拉取 snapshot")
        assertEquals<List<Map<String, Set<Int>>?>>(
            listOf(mapOf("u2" to setOf(1, 2)), mapOf("u2" to setOf(1, 2))),
            seenExpected,
        )
        assertEquals(listOf(false, false), seenForceRefresh)
    }

    @Test
    fun `requestForceRefresh bypasses cache once and clears after success`() = runTest {
        var fetchCount = 0
        val caching = CachingMessagingV2ConversationSnapshotProvider(
            delegate = { _, _ ->
                fetchCount++
                snapshot(targets = setOf(MessagingV2DeviceTarget("u2", 1)))
            },
            ownerUserId = { "u1" },
        )
        val seenForceRefresh = mutableListOf<Boolean>()
        coEvery {
            protocol.encryptMultiRecipientContentEnvelopeForTargets(
                token = any(),
                recipientIds = any(),
                plaintext = any(),
                payloadType = any(),
                includeCurrentUserDevices = any(),
                requiredRecipientIds = any(),
                expectedDeviceIdsByRecipient = any(),
                forceRefreshSessions = capture(seenForceRefresh),
            )
        } returns Result.success(directPayload(MessagingV2DeviceTarget("u2", 1)))
        val preparer = SignalMessagingV2EnvelopePreparer(protocol, caching)

        preparer.prepare("t", outbox())
        preparer.requestForceRefresh("u1", "c1")
        preparer.prepare("t", outbox())
        preparer.prepare("t", outbox())

        assertEquals(2, fetchCount, "仅强刷那一次重新拉取 snapshot，成功后恢复命中缓存")
        assertEquals(listOf(false, true, false), seenForceRefresh)
    }

    @Test
    fun `requestForceRefresh persists when prepare fails transiently`() = runTest {
        var fetchCount = 0
        var shouldFail = true
        val caching = CachingMessagingV2ConversationSnapshotProvider(
            delegate = { _, _ ->
                fetchCount++
                snapshot(targets = setOf(MessagingV2DeviceTarget("u2", 1)))
            },
            ownerUserId = { "u1" },
        )
        val seenForceRefresh = mutableListOf<Boolean>()
        coEvery {
            protocol.encryptMultiRecipientContentEnvelopeForTargets(
                token = any(),
                recipientIds = any(),
                plaintext = any(),
                payloadType = any(),
                includeCurrentUserDevices = any(),
                requiredRecipientIds = any(),
                expectedDeviceIdsByRecipient = any(),
                forceRefreshSessions = capture(seenForceRefresh),
            )
        } answers {
            if (shouldFail) Result.failure(IllegalStateException("crypto down"))
            else Result.success(directPayload(MessagingV2DeviceTarget("u2", 1)))
        }
        val preparer = SignalMessagingV2EnvelopePreparer(protocol, caching)

        preparer.requestForceRefresh("u1", "c1")
        assertFailsWith<IllegalStateException> { preparer.prepare("t", outbox()) }
        shouldFail = false
        preparer.prepare("t", outbox())

        assertEquals(2, fetchCount, "强刷未成功前不得清除待刷新标记")
        assertEquals(listOf(true, true), seenForceRefresh)
    }

    @Test
    fun `cached snapshot coverage mismatch invalidates and retries once with fresh snapshot`() = runTest {
        var fetchCount = 0
        val staleTargets = setOf(MessagingV2DeviceTarget("u2", 1))
        val freshTargets = setOf(MessagingV2DeviceTarget("u2", 1), MessagingV2DeviceTarget("u2", 2))
        val caching = CachingMessagingV2ConversationSnapshotProvider(
            delegate = { _, _ ->
                fetchCount++
                snapshot(targets = if (fetchCount == 1) staleTargets else freshTargets)
            },
            ownerUserId = { "u1" },
        )
        var encryptCalls = 0
        val seenForceRefresh = mutableListOf<Boolean>()
        coEvery {
            protocol.encryptMultiRecipientContentEnvelopeForTargets(
                token = any(),
                recipientIds = any(),
                plaintext = any(),
                payloadType = any(),
                includeCurrentUserDevices = any(),
                requiredRecipientIds = any(),
                expectedDeviceIdsByRecipient = any(),
                forceRefreshSessions = capture(seenForceRefresh),
            )
        } answers {
            encryptCalls++
            // 1st call warms cache; 2nd call hits cache and mismatches; 3rd call retries fresh.
            if (encryptCalls == 2) {
                Result.success(directPayload(MessagingV2DeviceTarget("u2", 1), MessagingV2DeviceTarget("u2", 2)))
            } else if (encryptCalls == 1) {
                Result.success(directPayload(MessagingV2DeviceTarget("u2", 1)))
            } else {
                Result.success(directPayload(MessagingV2DeviceTarget("u2", 1), MessagingV2DeviceTarget("u2", 2)))
            }
        }
        val preparer = SignalMessagingV2EnvelopePreparer(protocol, caching)

        preparer.prepare("t", outbox())
        val prepared = preparer.prepare("t", outbox())

        assertEquals(2, fetchCount, "缓存覆盖不一致时必须失效并重新拉取 snapshot")
        assertEquals(listOf(false, false, true), seenForceRefresh)
        assertEquals(
            listOf("u2" to 1, "u2" to 2),
            prepared.envelopes.map { it.recipientUserId to it.recipientDeviceId },
        )
    }

    @Test
    fun `cached snapshot no recipient devices retries once with fresh snapshot`() = runTest {
        var fetchCount = 0
        val caching = CachingMessagingV2ConversationSnapshotProvider(
            delegate = { _, _ ->
                fetchCount++
                snapshot(
                    targets = setOf(
                        MessagingV2DeviceTarget("u2", if (fetchCount == 1) 1 else 2),
                    ),
                )
            },
            ownerUserId = { "u1" },
        )
        var call = 0
        coEvery {
            protocol.encryptMultiRecipientContentEnvelopeForTargets(any(), any(), any(), any(), any(), any(), any(), any())
        } answers {
            call++
            when (call) {
                1 -> Result.success(directPayload(MessagingV2DeviceTarget("u2", 1)))
                2 -> Result.failure(NoRecipientDevicesException())
                else -> Result.success(directPayload(MessagingV2DeviceTarget("u2", 2)))
            }
        }
        val preparer = SignalMessagingV2EnvelopePreparer(protocol, caching)

        preparer.prepare("t", outbox())
        val prepared = preparer.prepare("t", outbox())

        assertEquals(2, fetchCount)
        assertEquals(listOf("u2" to 2), prepared.envelopes.map { it.recipientUserId to it.recipientDeviceId })
    }

    @Test
    fun `cached group snapshot epoch change retries once with fresh revision`() = runTest {
        var fetchCount = 0
        val caching = CachingMessagingV2ConversationSnapshotProvider(
            delegate = { _, _ ->
                fetchCount++
                snapshot(isGroup = true, memberRevision = if (fetchCount == 1) 7L else 8L)
            },
            ownerUserId = { "u1" },
        )
        val seenEpochs = mutableListOf<Long>()
        val preparer = SignalMessagingV2EnvelopePreparer(
            signalProtocol = protocol,
            snapshotProvider = caching,
            ensureGroupReady = { _, epoch ->
                seenEpochs += epoch
                if (epoch == 7L && seenEpochs.size == 2) {
                    throw IllegalStateException("sender_key_epoch_changed:task=7,live=8")
                }
            },
        )
        every { protocol.encryptGroupContentEnvelope(any(), any(), any(), any()) } returns
            Result.success("CIPHER-GROUP")

        preparer.prepare("t", outbox())
        val prepared = preparer.prepare("t", outbox())

        assertEquals(2, fetchCount)
        assertEquals(listOf(7L, 7L, 8L), seenEpochs)
        assertEquals(8L, prepared.groupRevision)
    }

    @Test
    fun `requestForceRefresh issued during in-flight prepare is preserved for next send`() = runTest {
        var fetchCount = 0
        val caching = CachingMessagingV2ConversationSnapshotProvider(
            delegate = { _, _ ->
                fetchCount++
                snapshot(targets = setOf(MessagingV2DeviceTarget("u2", 1)))
            },
            ownerUserId = { "u1" },
        )
        var encryptCalls = 0
        val seenForceRefresh = mutableListOf<Boolean>()
        val preparer = SignalMessagingV2EnvelopePreparer(protocol, caching)
        coEvery {
            protocol.encryptMultiRecipientContentEnvelopeForTargets(
                token = any(),
                recipientIds = any(),
                plaintext = any(),
                payloadType = any(),
                includeCurrentUserDevices = any(),
                requiredRecipientIds = any(),
                expectedDeviceIdsByRecipient = any(),
                forceRefreshSessions = capture(seenForceRefresh),
            )
        } answers {
            encryptCalls++
            if (encryptCalls == 1) {
                preparer.requestForceRefresh("u1", "c1")
            }
            Result.success(directPayload(MessagingV2DeviceTarget("u2", 1)))
        }

        preparer.requestForceRefresh("u1", "c1")
        preparer.prepare("t", outbox())
        preparer.prepare("t", outbox())
        preparer.prepare("t", outbox())

        assertEquals(listOf(true, true, false), seenForceRefresh)
        assertEquals(2, fetchCount)
    }
}
