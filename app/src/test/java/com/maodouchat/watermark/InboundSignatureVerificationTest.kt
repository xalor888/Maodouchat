package com.maodouchat.watermark

import android.content.SharedPreferences
import com.maodouchat.core.model.MessageType
import com.maodouchat.core.watermark.TextWatermarkSignedFrame
import com.maodouchat.core.watermark.WatermarkSignature
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class InboundSignatureVerificationTest {

    private val key = ByteArray(32) { i -> (i + 3).toByte() }
    private val keyId = "w1-inbound01"
    private val senderId = "u2"
    private val fixedNow = 1_766_359_999_000L
    private val prefs = InMemoryPrefsForInbound()
    private val peerStore = WatermarkPeerKeyStore(prefsProvider = { prefs })

    private fun senderPolicy(signing: WatermarkSigningKeyStore.SigningKey?) = OutboundTextWatermarkPolicy(
        enabled = true,
        keyProvider = { key },
        keyId = keyId,
        clock = { fixedNow },
        signingKeyProvider = signing?.let { { signing } },
    )

    private fun signingKey(): WatermarkSigningKeyStore.SigningKey {
        val pair = WatermarkSignature.generateKeyPair()
        return WatermarkSigningKeyStore.SigningKey(pair.private, pair.public.encoded)
    }

    private fun inspector() = InboundTextWatermarkInspector(keyResolver = { if (it == keyId) key else null }, peerKeyStore = peerStore)

    @Test
    fun `message without sw frame reports UNSIGNED`() {
        val body = senderPolicy(signing = null).embed("你好", MessageType.TEXT, senderId)
        val result = assertNotNull(inspector().inspect(body))

        assertEquals(WatermarkSignatureStatus.UNSIGNED, result.signatureStatus)
        assertNull(result.signerKeyFingerprint)
    }

    @Test
    fun `inline public key verifies as VERIFIED and is remembered for later messages`() {
        val signing = signingKey()
        val body = senderPolicy(signing = signing).embed("第一条", MessageType.TEXT, senderId, "chat-1")

        val first = assertNotNull(inspector().inspect(body))
        assertEquals(WatermarkSignatureStatus.VERIFIED, first.signatureStatus)
        assertNotNull(first.signerKeyFingerprint)
        // TOFU：首次见到的公钥已被记住
        val remembered = assertNotNull(peerStore.getKey(keyId))
        assertEquals(WatermarkSignature.keyFingerprint(signing.publicKeyDer), WatermarkSignature.keyFingerprint(remembered))
    }

    @Test
    fun `signature without public key still verifies by looking up remembered key`() {
        val signing = signingKey()
        // 先用带公钥的帧把公钥记进仓库
        assertNotNull(inspector().inspect(senderPolicy(signing = signing).embed("第一条", MessageType.TEXT, senderId, "chat-1")))

        // 再构造只有签名、没有公钥的正文
        val signature = assertNotNull(
            WatermarkSignature.sign(signing.privateKey, WatermarkSignature.canonicalPayload(senderId, fixedNow, keyId)),
        )
        val signedOnly = assertNotNull(TextWatermarkSignedFrame.encode(keyId, signature))
        val body = senderPolicy(signing = null).embed("第二条", MessageType.TEXT, senderId, "chat-1") + signedOnly

        val second = assertNotNull(inspector().inspect(body))
        assertEquals(WatermarkSignatureStatus.VERIFIED, second.signatureStatus)
    }

    @Test
    fun `tampered signature reports INVALID instead of silently passing`() {
        val signing = signingKey()
        val signature = assertNotNull(
            WatermarkSignature.sign(signing.privateKey, WatermarkSignature.canonicalPayload(senderId, fixedNow, keyId)),
        )
        val tampered = signature.copyOf().also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() }
        val frame = assertNotNull(TextWatermarkSignedFrame.encode(keyId, tampered, signing.publicKeyDer))
        val body = senderPolicy(signing = null).embed("你好", MessageType.TEXT, senderId) + frame

        assertEquals(WatermarkSignatureStatus.INVALID, assertNotNull(inspector().inspect(body)).signatureStatus)
    }

    @Test
    fun `signature bound to a different kid reports INVALID`() {
        val signing = signingKey()
        val signature = assertNotNull(
            WatermarkSignature.sign(signing.privateKey, WatermarkSignature.canonicalPayload(senderId, fixedNow, keyId)),
        )
        val frame = assertNotNull(TextWatermarkSignedFrame.encode("w1-otherkid", signature, signing.publicKeyDer))
        val body = senderPolicy(signing = null).embed("你好", MessageType.TEXT, senderId) + frame

        assertEquals(WatermarkSignatureStatus.INVALID, assertNotNull(inspector().inspect(body)).signatureStatus)
    }

    @Test
    fun `peer key store keeps the first key and refuses to overwrite on conflict`() {
        val first = WatermarkSignature.generateKeyPair().public.encoded
        val second = WatermarkSignature.generateKeyPair().public.encoded

        assertEquals(true, peerStore.remember(keyId, first))
        assertEquals(false, peerStore.remember(keyId, second), "同 kid 冲突必须拒绝覆盖")
        assertEquals(WatermarkSignature.keyFingerprint(first), WatermarkSignature.keyFingerprint(assertNotNull(peerStore.getKey(keyId))))
        assertEquals(false, peerStore.remember("", first))
        assertEquals(false, peerStore.remember(keyId, ByteArray(0)))
    }

    @Test
    fun `badge resolver propagates signature status and fingerprint`() {
        val signing = signingKey()
        val body = senderPolicy(signing = signing).embed("第一条", MessageType.TEXT, senderId, "chat-badge")
        val resolver = InboundWatermarkBadgeResolver(inspector())

        val badge = assertNotNull(resolver.resolve("m-badge", body))
        assertEquals(WatermarkSignatureStatus.VERIFIED, badge.signatureStatus)
        assertNotNull(badge.signerKeyFingerprint)
        assertEquals(keyId.take(InboundWatermarkBadgeResolver.KEY_ID_SHORT_LENGTH), badge.keyIdShort)
    }

    @Test
    fun `badge resolver reports UNSIGNED when message has no sw frame`() {
        val body = senderPolicy(signing = null).embed("你好", MessageType.TEXT, senderId)
        val resolver = InboundWatermarkBadgeResolver(inspector())

        val badge = assertNotNull(resolver.resolve("m-plain", body))
        assertEquals(WatermarkSignatureStatus.UNSIGNED, badge.signatureStatus)
        assertNull(badge.signerKeyFingerprint)
    }

    private class InMemoryPrefsForInbound : SharedPreferences {
        private val data = linkedMapOf<String, Any?>()

        override fun getAll(): MutableMap<String, *> = data.toMutableMap()
        override fun getString(key: String?, defValue: String?): String? =
            if (key != null && data.containsKey(key)) data[key] as? String else defValue
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = defValues
        override fun getInt(key: String?, defValue: Int): Int = defValue
        override fun getLong(key: String?, defValue: Long): Long = defValue
        override fun getFloat(key: String?, defValue: Float): Float = defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean =
            if (key != null && data.containsKey(key)) data[key] as? Boolean ?: defValue else defValue
        override fun contains(key: String?): Boolean = key != null && data.containsKey(key)
        override fun edit(): SharedPreferences.Editor = EditorImpl()
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

        private inner class EditorImpl : SharedPreferences.Editor {
            private val pending = linkedMapOf<String, Any?>()
            private val removals = mutableSetOf<String>()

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
            override fun remove(key: String?): SharedPreferences.Editor = apply { if (key != null) removals += key }
            override fun clear(): SharedPreferences.Editor = apply { removals += data.keys.toList() }
            override fun commit(): Boolean {
                removals.forEach(data::remove)
                data.putAll(pending)
                return true
            }
            override fun apply() { commit() }
        }
    }
}
