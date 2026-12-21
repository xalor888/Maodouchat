package com.maodouchat.watermark

import android.content.SharedPreferences
import com.maodouchat.core.model.MessageType
import com.maodouchat.core.watermark.TextWatermarkDecoder
import com.maodouchat.core.watermark.TextWatermarkFormat
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class InboundTextWatermarkInspectorTest {

    private val keyA = ByteArray(32) { i -> (i + 1).toByte() }
    private val keyB = ByteArray(32) { i -> (i + 99).toByte() }
    private val ts = 1_766_359_500_000L

    @Test
    fun `valid watermarked text passes inspection and returns metadata`() {
        val policy = OutboundTextWatermarkPolicy(
            enabled = true,
            keyProvider = { keyA },
            keyId = "w1-senderA",
            clock = { ts },
        )
        val embedded = policy.embed("可验证溯源文本", MessageType.TEXT, "alice")
        val inspector = InboundTextWatermarkInspector { kid ->
            if (kid == "w1-senderA") keyA else null
        }

        assertEquals(
            WatermarkInspection(senderId = "alice", timestampMs = ts, keyId = "w1-senderA"),
            inspector.inspect(embedded),
        )
        assertEquals(
            WatermarkInspection(senderId = "alice", timestampMs = ts, keyId = "w1-senderA"),
            InboundTextWatermarkInspector.inspect(embedded, keyA),
        )
    }

    @Test
    fun `wrong key, unknown kid, plain text, stripped text, and tampered frame return null`() {
        val policy = OutboundTextWatermarkPolicy(
            enabled = true,
            keyProvider = { keyA },
            keyId = "w1-senderA",
            clock = { ts },
        )
        val embedded = policy.embed("原文", MessageType.TEXT, "alice")
        val wrongKeyInspector = InboundTextWatermarkInspector { keyB }
        val unknownKidInspector = InboundTextWatermarkInspector { null }

        assertNull(wrongKeyInspector.inspect(embedded))
        assertNull(unknownKidInspector.inspect(embedded))
        assertNull(InboundTextWatermarkInspector.inspect("纯文本无水印", keyA))
        assertNull(InboundTextWatermarkInspector.inspect(TextWatermarkDecoder.stripZeroWidth(embedded), keyA))

        // Flip one data bit inside the zero-width frame
        val startIdx = embedded.indexOf(TextWatermarkFormat.REVERSIBLE_START) + TextWatermarkFormat.REVERSIBLE_START.length
        val flipped = if (embedded[startIdx] == TextWatermarkFormat.ZW_BIT_ZERO) {
            TextWatermarkFormat.ZW_BIT_ONE
        } else {
            TextWatermarkFormat.ZW_BIT_ZERO
        }
        val tampered = embedded.substring(0, startIdx) + flipped + embedded.substring(startIdx + 1)
        assertNull(InboundTextWatermarkInspector.inspect(tampered, keyA))
    }

    @Test
    fun `end to end round trip through WatermarkKeyStore`() {
        val backing = mutableMapOf<String, String?>()
        val prefs = object : SharedPreferences {
            override fun getAll(): MutableMap<String, *> = backing.toMutableMap()
            override fun getString(key: String?, defValue: String?): String? = backing[key] ?: defValue
            override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = defValues
            override fun getInt(key: String?, defValue: Int): Int = defValue
            override fun getLong(key: String?, defValue: Long): Long = defValue
            override fun getFloat(key: String?, defValue: Float): Float = defValue
            override fun getBoolean(key: String?, defValue: Boolean): Boolean = defValue
            override fun contains(key: String?): Boolean = backing.containsKey(key)
            override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
                override fun putString(key: String?, value: String?) = apply { if (key != null) backing[key] = value }
                override fun putStringSet(key: String?, values: MutableSet<String>?) = this
                override fun putInt(key: String?, value: Int) = this
                override fun putLong(key: String?, value: Long) = this
                override fun putFloat(key: String?, value: Float) = this
                override fun putBoolean(key: String?, value: Boolean) = this
                override fun remove(key: String?) = apply { if (key != null) backing.remove(key) }
                override fun clear() = apply { backing.clear() }
                override fun commit(): Boolean = true
                override fun apply() = Unit
            }
            override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
            override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        }
        val keyStore = WatermarkKeyStore(prefsProvider = { prefs })
        val keyId = assertNotNull(keyStore.getOrCreateActiveKeyId())
        val outbound = OutboundTextWatermarkPolicy(
            enabled = true,
            keyProvider = { keyStore.getOrCreateKey(keyId) },
            keyId = keyId,
            clock = { ts },
        )
        val inspector = InboundTextWatermarkInspector(keyStore)

        val embedded = outbound.embed("端到端密钥库测试", MessageType.TEXT, "user-9")
        assertEquals(
            WatermarkInspection(senderId = "user-9", timestampMs = ts, keyId = keyId),
            inspector.inspect(embedded),
        )
    }
}
