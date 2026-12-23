package com.maodouchat.watermark

import android.content.SharedPreferences
import com.maodouchat.core.model.MessageType
import com.maodouchat.core.watermark.TextWatermarkKeyDistribution
import com.maodouchat.core.watermark.TextWatermarkSignedFrame
import com.maodouchat.core.watermark.WatermarkSignature
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OutboundWatermarkSigningTest {

    private val testKey = ByteArray(32) { i -> (i + 11).toByte() }
    private val fixedNow = 1_766_359_122_000L
    private val senderId = "u1"
    private val keyId = "w1-sign001"

    private fun signingKey(): WatermarkSigningKeyStore.SigningKey {
        val pair = WatermarkSignature.generateKeyPair()
        return WatermarkSigningKeyStore.SigningKey(pair.private, pair.public.encoded)
    }

    private fun policy(
        key: WatermarkSigningKeyStore.SigningKey?,
        store: WatermarkKeyDistributionStore? = null,
    ) = OutboundTextWatermarkPolicy(
        enabled = true,
        keyProvider = { testKey },
        keyId = keyId,
        clock = { fixedNow },
        distributionStoreProvider = store?.let { { it } },
        signingKeyProvider = key?.let { { key } },
    )

    @Test
    fun `signing disabled leaves no sw frame so old behaviour is unchanged`() {
        val body = policy(key = null).embed("你好", MessageType.TEXT, senderId, "c1")

        assertNull(TextWatermarkSignedFrame.extract(body))
    }

    @Test
    fun `enabled signing appends verifiable sw frame over canonical payload`() {
        val key = signingKey()
        val body = policy(key = key, store = null).embed("你好", MessageType.TEXT, senderId, "c1")

        val frame = assertNotNull(TextWatermarkSignedFrame.extract(body))
        assertTrue(frame.signature.isNotEmpty())
        assertTrue(
            WatermarkSignature.verify(
                key.publicKeyDer,
                WatermarkSignature.canonicalPayload(senderId, fixedNow, keyId),
                frame.signature,
            ),
            "接收方用 canonicalPayload 重算后应能验签",
        )
    }

    @Test
    fun `first send includes public key and marks fingerprint so later sends omit it`() {
        val key = signingKey()
        // 注意：prefs 实例必须复用——每次调用 provider 都新建一份 in-memory prefs 会让写入丢失
        val prefs = InMemorySharedPreferencesForSigning()
        val store = WatermarkKeyDistributionStore(prefsProvider = { prefs })
        val policy = policy(key = key, store = store)

        val first = assertNotNull(
            TextWatermarkSignedFrame.extract(policy.embed("第一条", MessageType.TEXT, senderId, "c1")),
        )
        val fingerprint = assertNotNull(WatermarkSignature.keyFingerprint(key.publicKeyDer))
        assertNotNull(first.publicKeyDer, "首次应携带公钥")
        assertTrue(store.isDistributed("c1", "sig-$fingerprint"))

        val second = assertNotNull(TextWatermarkSignedFrame.extract(policy.embed("第二条", MessageType.TEXT, senderId, "c1")))
        assertNull(second.publicKeyDer, "同会话后续消息不应重复携带公钥")
        assertTrue(
            WatermarkSignature.verify(
                key.publicKeyDer,
                WatermarkSignature.canonicalPayload(senderId, fixedNow, keyId),
                second.signature,
            ),
        )
    }
    private class InMemorySharedPreferencesForSigning(
        private val commitSucceeds: Boolean = true,
    ) : SharedPreferences {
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
                if (!commitSucceeds) return false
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

}
