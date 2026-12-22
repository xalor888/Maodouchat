package com.maodouchat.watermark

import android.content.SharedPreferences
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.MaodouchatApp
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageStatus
import com.maodouchat.core.model.MessageType
import com.maodouchat.core.watermark.ReversiblePayload
import com.maodouchat.core.watermark.TextWatermarkDecoder
import com.maodouchat.core.watermark.TextWatermarkEncoder
import com.maodouchat.core.watermark.TextWatermarkKeyDistribution
import com.maodouchat.data.local.AppDatabase
import com.maodouchat.data.local.entity.ChatEntity
import com.maodouchat.data.local.entity.MessagingV2InboxEntity
import com.maodouchat.data.repository.LocalMessageStore
import com.maodouchat.domain.messaging.DecodedContentPayload
import com.maodouchat.domain.messaging.MessagingV2Content
import com.maodouchat.messaging.v2.MessagingV2MessageGateway
import com.maodouchat.messaging.v2.MessagingV2Outbox
import com.maodouchat.messaging.v2.MessagingV2TimelineProjector
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class WatermarkKeyDistributionAppTest {

    private val json = Json { ignoreUnknownKeys = false; encodeDefaults = true }
    private val localKeyV1 = ByteArray(32) { i -> (i * 3 + 11).toByte() }
    private val localKeyV2 = ByteArray(32) { i -> (i * 5 + 23).toByte() }
    private val peerKey = ByteArray(32) { i -> (i * 11 + 7).toByte() }
    private val fixedNow = 1_766_400_000_000L

    private lateinit var database: AppDatabase
    private lateinit var messageStore: LocalMessageStore
    private lateinit var outbox: MessagingV2Outbox
    private lateinit var distPrefs: InMemorySharedPreferences
    private lateinit var distStore: WatermarkKeyDistributionStore
    private lateinit var keyPrefs: InMemorySharedPreferences
    private lateinit var keyStore: WatermarkKeyStore

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            AppDatabase::class.java,
        ).build()
        messageStore = LocalMessageStore(database.messageDao(), database)
        outbox = MessagingV2Outbox(
            database = database,
            dao = database.messagingV2Dao(),
            ownerUserId = { OWNER_ID },
            deviceId = { 1 },
            wakeTransport = {},
            clock = { fixedNow },
        )
        distPrefs = InMemorySharedPreferences()
        distStore = WatermarkKeyDistributionStore(prefsProvider = { distPrefs })
        keyPrefs = InMemorySharedPreferences()
        keyStore = WatermarkKeyStore(prefsProvider = { keyPrefs })
        MaodouchatApp.appInForeground = true
        MaodouchatApp.activeChatId = null
        MaodouchatApp.openChatDetailId = null
    }

    @After
    fun tearDown() {
        MaodouchatApp.appInForeground = false
        MaodouchatApp.activeChatId = null
        MaodouchatApp.openChatDetailId = null
        database.close()
    }

    private suspend fun seedChat(chatId: String = CHAT_1) {
        database.chatDao().insertChats(listOf(ChatEntity(id = chatId)))
    }

    private fun message(id: String, chatId: String, content: String) = Message(
        id = id,
        chatId = chatId,
        senderId = OWNER_ID,
        content = content,
        type = MessageType.TEXT,
        timestamp = fixedNow,
        status = MessageStatus.SENDING,
    )

    private fun gatewayWithPolicy(policy: OutboundTextWatermarkPolicy?) = MessagingV2MessageGateway(
        database = database,
        messageStore = messageStore,
        outbox = outbox,
        watermarkPolicy = policy,
    )

    private fun policyFor(kid: String, key: ByteArray) = OutboundTextWatermarkPolicy(
        enabled = true,
        keyProvider = { key },
        keyId = kid,
        clock = { fixedNow },
        distributionStoreProvider = { distStore },
    )

    private suspend fun wireBodyOf(messageId: String): String {
        val row = assertNotNull(database.messagingV2Dao().getOutbox(messageId, OWNER_ID))
        return json.decodeFromString(MessagingV2Content.serializer(), row.localPayload).body
    }

    @Test
    fun `first send includes kw1 frame, second in same chat omits it, rotating kid redistributes`() = runTest {
        seedChat(CHAT_1)
        seedChat(CHAT_2)

        val gatewayV1 = gatewayWithPolicy(policyFor("w1-alpha001", localKeyV1))

        // 1. 首次在 CHAT_1 发送：含 kw/1 + mw/1，本地 DB 保持原文
        gatewayV1.stage(
            message = message("m-1", CHAT_1, "第一条"),
            payload = DecodedContentPayload(MessageType.TEXT, "第一条"),
            groupRevision = null,
        )
        assertEquals("第一条", database.messageDao().getMessageById("m-1")?.content)
        val wire1 = wireBodyOf("m-1")
        val dist1 = assertNotNull(TextWatermarkKeyDistribution.extract(wire1))
        assertEquals("w1-alpha001", dist1.kid)
        assertContentEquals(localKeyV1, dist1.key)
        assertEquals(
            ReversiblePayload(OWNER_ID, fixedNow, "w1-alpha001"),
            TextWatermarkDecoder.extractReversible(wire1, localKeyV1),
        )
        assertTrue(distStore.isDistributed(CHAT_1, "w1-alpha001"))

        // 2. 同会话第二次发送同 kid：不含 kw/1，仍保留 mw/1
        gatewayV1.stage(
            message = message("m-2", CHAT_1, "第二条"),
            payload = DecodedContentPayload(MessageType.TEXT, "第二条"),
            groupRevision = null,
        )
        val wire2 = wireBodyOf("m-2")
        assertNull(TextWatermarkKeyDistribution.extract(wire2))
        assertEquals(
            ReversiblePayload(OWNER_ID, fixedNow, "w1-alpha001"),
            TextWatermarkDecoder.extractReversible(wire2, localKeyV1),
        )

        // 3. 不同会话 CHAT_2 首次发送：重新携带 kw/1
        gatewayV1.stage(
            message = message("m-3", CHAT_2, "新会话首条"),
            payload = DecodedContentPayload(MessageType.TEXT, "新会话首条"),
            groupRevision = null,
        )
        val wire3 = wireBodyOf("m-3")
        assertEquals("w1-alpha001", assertNotNull(TextWatermarkKeyDistribution.extract(wire3)).kid)
        assertTrue(distStore.isDistributed(CHAT_2, "w1-alpha001"))

        // 4. CHAT_1 更换 kid 后重新分发
        val gatewayV2 = gatewayWithPolicy(policyFor("w1-beta0002", localKeyV2))
        gatewayV2.stage(
            message = message("m-4", CHAT_1, "换密钥首条"),
            payload = DecodedContentPayload(MessageType.TEXT, "换密钥首条"),
            groupRevision = null,
        )
        val wire4 = wireBodyOf("m-4")
        val dist4 = assertNotNull(TextWatermarkKeyDistribution.extract(wire4))
        assertEquals("w1-beta0002", dist4.kid)
        assertContentEquals(localKeyV2, dist4.key)
        assertTrue(distStore.isDistributed(CHAT_1, "w1-beta0002"))

        // 5. clear() 后再次发送会重新分发
        assertTrue(distStore.clear())
        assertFalse(distStore.isDistributed(CHAT_1, "w1-beta0002"))
    }

    @Test
    fun `null policy never injects kw1 or mw1 frames and never touches distribution store`() = runTest {
        seedChat(CHAT_1)
        val gateway = gatewayWithPolicy(null)
        gateway.stage(
            message = message("m-off", CHAT_1, "关闭态消息"),
            payload = DecodedContentPayload(MessageType.TEXT, "关闭态消息"),
            groupRevision = null,
        )
        assertEquals("关闭态消息", wireBodyOf("m-off"))
        assertEquals(0, distPrefs.all.size)
    }

    @Test
    fun `distribution store keys do not collide across chatId and keyId boundaries`() {
        assertTrue(distStore.markDistributed("a_b", "c"))
        assertTrue(distStore.isDistributed("a_b", "c"))
        assertFalse(distStore.isDistributed("a", "b_c"))
    }

    @Test
    fun `peer key namespace is isolated from local signing and rejects shadowing`() {
        val localKey = assertNotNull(keyStore.getOrCreateKey("w1-samekid"))

        // 不允许对端覆盖或遮蔽本机已有 kid
        assertFalse(keyStore.putPeerKey("w1-samekid", peerKey))
        assertContentEquals(localKey, keyStore.getKey("w1-samekid"))
        assertNull(keyStore.getPeerKey("w1-samekid"))

        // 非法 kid / 非 32B 密钥被拒绝
        assertFalse(keyStore.putPeerKey("UPPERCASE", peerKey))
        assertFalse(keyStore.putPeerKey("w1-shortkey", ByteArray(16)))

        // 存入对端命名空间：getKey 可查到（用于验签），getPeerKey 可查到，TOFU 拒绝二次覆盖
        assertTrue(keyStore.putPeerKey("w1-peer0001", peerKey))
        assertContentEquals(peerKey, keyStore.getPeerKey("w1-peer0001"))
        assertContentEquals(peerKey, keyStore.getKey("w1-peer0001"))
        assertFalse(keyStore.putPeerKey("w1-peer0001", localKeyV2))
        assertContentEquals(peerKey, keyStore.getPeerKey("w1-peer0001"))

        // getOrCreateKey 只访问本机命名空间，绝不返回对端 key
        val newlyCreatedLocal = assertNotNull(keyStore.getOrCreateKey("w1-peer0001"))
        assertFalse(newlyCreatedLocal.contentEquals(peerKey))
        assertContentEquals(newlyCreatedLocal, keyStore.getKey("w1-peer0001"))
    }

    @Test
    fun `receiver strips kw1, stores peer key, notifies resolver clear, and verifies previously unknown watermark`() = runTest {
        // 用 core 构造一条对端发来的消息（含 mw/1 水印 + kw/1 密钥分发帧）
        val peerKid = "w1-peer9999"
        val peerPayload = ReversiblePayload(senderId = PEER_ID, timestampMs = fixedNow - 500L, keyId = peerKid)
        val plain = "对端水印消息"
        val withMw = TextWatermarkEncoder.embedReversible(plain, peerPayload, peerKey)
        val kwFrame = assertNotNull(TextWatermarkKeyDistribution.encode(peerKid, peerKey))
        val wireFromPeer = withMw + kwFrame

        // 收到对端密钥之前：inspector 与 badge resolver 都验不出（并缓存 null）
        val inspector = InboundTextWatermarkInspector(keyStore)
        val resolver = InboundWatermarkBadgeResolver(inspector)
        assertNull(inspector.inspect(withMw))
        assertNull(resolver.resolve("m-peer-1", withMw))
        assertEquals(1, resolver.cachedSize)

        // 模拟解密后进入 MessagingV2TimelineProjector
        val app = mockk<MaodouchatApp>(relaxed = true)
        every { app.database } returns database
        var notifiedUpdate = false
        val collectJob = launch(start = CoroutineStart.UNDISPATCHED) {
            InboundWatermarkBadgeResolver.peerKeyUpdates.first()
            notifiedUpdate = true
        }
        val projector = MessagingV2TimelineProjector(
            app = app,
            messageStore = messageStore,
            ownerUserId = { OWNER_ID },
            notifier = mockk(relaxed = true),
            sendDeliveryReceipt = {},
            onPeerWatermarkKey = { kid, key ->
                if (keyStore.putPeerKey(kid, key)) {
                    InboundWatermarkBadgeResolver.notifyPeerKeyStored()
                }
            },
            receiptProjector = mockk(relaxed = true),
            eventProjector = mockk(relaxed = true),
            clock = { fixedNow },
        )

        val envelope = MessagingV2InboxEntity(
            envelopeId = "env-peer-1",
            ownerUserId = OWNER_ID,
            deviceId = 1,
            sequence = 1L,
            messageId = "m-peer-1",
            conversationId = CHAT_1,
            senderUserId = PEER_ID,
            senderDeviceId = 2,
            kind = "TEXT",
            groupRevision = null,
            clientTimestamp = fixedNow - 500L,
            serverTimestamp = fixedNow,
            ciphertextType = "TEXT",
            ciphertext = "cipher",
        )
        projector.project(envelope, MessagingV2Content(type = "TEXT", body = wireFromPeer))
        collectJob.join()

        // 1. 展示与入库文本已剥离 kw/1 帧，且保留了 mw/1 帧
        val storedMessage = assertNotNull(database.messageDao().getMessageById("m-peer-1"))
        assertNull(TextWatermarkKeyDistribution.extract(storedMessage.content))
        assertFalse(storedMessage.content.contains(TextWatermarkKeyDistribution.START_SENTINEL))
        assertFalse(storedMessage.content.contains(TextWatermarkKeyDistribution.END_SENTINEL))
        assertEquals(plain, TextWatermarkDecoder.stripZeroWidth(storedMessage.content))
        assertEquals(withMw, storedMessage.content)

        // 会话预览同样不含 kw/1 帧
        val storedChat = assertNotNull(database.chatDao().getChatById(CHAT_1))
        assertNull(TextWatermarkKeyDistribution.extract(storedChat.lastMessage))

        // 2. 已触发 peerKeyUpdates 通知并写入对端命名空间
        assertTrue(notifiedUpdate)
        assertContentEquals(peerKey, keyStore.getPeerKey(peerKid))

        // 3. 存好 key 并 clear() 后，此前验不出的对端水印现在可验出
        resolver.clear()
        val expectedInspection = WatermarkInspection(
            senderId = PEER_ID,
            timestampMs = fixedNow - 500L,
            keyId = peerKid,
        )
        assertEquals(expectedInspection, inspector.inspect(storedMessage.content))
        assertEquals(
            InboundWatermarkBadgeResolver.Badge(keyIdShort = "w1-pee"),
            resolver.resolve("m-peer-1", storedMessage.content),
        )
    }

    private class InMemorySharedPreferences : SharedPreferences {
        private val data = linkedMapOf<String, Any?>()

        override fun getAll(): MutableMap<String, *> = data.toMutableMap()
        override fun getString(key: String?, defValue: String?): String? =
            if (key != null && data.containsKey(key)) data[key] as? String else defValue
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = defValues
        override fun getInt(key: String?, defValue: Int): Int = defValue
        override fun getLong(key: String?, defValue: Long): Long = defValue
        override fun getFloat(key: String?, defValue: Float): Float = defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean =
            if (key != null && data.containsKey(key)) (data[key] as? Boolean) ?: defValue else defValue
        override fun contains(key: String?): Boolean = key != null && data.containsKey(key)
        override fun edit(): SharedPreferences.Editor = EditorImpl()
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

        private inner class EditorImpl : SharedPreferences.Editor {
            private val pending = linkedMapOf<String, Any?>()
            private val removals = mutableSetOf<String>()
            private var clearAll = false

            override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }
            override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor = this
            override fun putInt(key: String?, value: Int): SharedPreferences.Editor = this
            override fun putLong(key: String?, value: Long): SharedPreferences.Editor = this
            override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = this
            override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }
            override fun remove(key: String?): SharedPreferences.Editor = apply {
                if (key != null) removals += key
            }
            override fun clear(): SharedPreferences.Editor = apply { clearAll = true }
            override fun commit(): Boolean {
                if (clearAll) data.clear()
                removals.forEach(data::remove)
                data.putAll(pending)
                return true
            }
            override fun apply() {
                commit()
            }
        }
    }

    companion object {
        private const val OWNER_ID = "owner-u1"
        private const val PEER_ID = "peer-u2"
        private const val CHAT_1 = "chat-c1"
        private const val CHAT_2 = "chat-c2"
    }
}
