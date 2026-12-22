package com.maodouchat.core.watermark

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TextWatermarkKeyDistributionTest {

    private val keyA = ByteArray(32) { i -> (i * 7 + 3).toByte() }
    private val keyB = ByteArray(32) { i -> (255 - i * 5).toByte() }

    @Test
    fun encodeExtractRoundTripCoversMinTypicalAndMaxKeyIds() {
        val cases = listOf("a", "w1-a1b2c3d4", "k".repeat(32), "0-9-a-z-key")
        for (kid in cases) {
            val frame = assertNotNull(TextWatermarkKeyDistribution.encode(kid, keyA), "kid=$kid")
            val wrapped = "你好世界 👨‍👩‍👧 $frame 尾注"
            val dist = assertNotNull(TextWatermarkKeyDistribution.extract(wrapped), "kid=$kid")
            assertEquals(kid, dist.kid)
            assertContentEquals(keyA, dist.key)
            assertEquals(TextWatermarkKeyDistribution.KEY_BYTES, dist.key.size)
        }
    }

    @Test
    fun invalidKidAndNon32ByteKeyReturnNull() {
        val invalidKids = listOf(
            "",
            "a".repeat(33),
            "W1-abc",
            "w1_abc",
            "w1 abc",
            "中文",
            "w1-abc\n",
            "w1-abc!",
        )
        for (kid in invalidKids) {
            assertNull(TextWatermarkKeyDistribution.encode(kid, keyA), "Should reject kid='$kid'")
        }

        assertNull(TextWatermarkKeyDistribution.encode("w1-valid", ByteArray(0)))
        assertNull(TextWatermarkKeyDistribution.encode("w1-valid", ByteArray(31)))
        assertNull(TextWatermarkKeyDistribution.encode("w1-valid", ByteArray(33)))
    }

    @Test
    fun truncatedAndMalformedFramesReturnNullWithoutThrowing() {
        val valid = assertNotNull(TextWatermarkKeyDistribution.encode("w1-a1b2c3d4", keyA))

        // 截断结束定界符
        assertNull(TextWatermarkKeyDistribution.extract(valid.dropLast(1)))
        assertNull(TextWatermarkKeyDistribution.extract(valid.dropLast(3)))
        // 截断起始定界符
        assertNull(TextWatermarkKeyDistribution.extract(valid.drop(1)))
        assertNull(TextWatermarkKeyDistribution.extract(valid.drop(3)))

        // 数据段内插入普通可见字符
        val dataStart = TextWatermarkKeyDistribution.START_SENTINEL.length
        val withNoise = valid.substring(0, dataStart + 10) + "X" + valid.substring(dataStart + 10)
        assertNull(TextWatermarkKeyDistribution.extract(withNoise))

        // 长度非 5 的倍数（多一个零宽 bit）
        val badBitLen = valid.substring(0, dataStart + 1) +
            TextWatermarkFormat.ZW_BIT_ZERO +
            valid.substring(dataStart + 1)
        assertNull(TextWatermarkKeyDistribution.extract(badBitLen))

        // 超长位数据流
        val oversized = TextWatermarkKeyDistribution.START_SENTINEL +
            TextWatermarkFormat.ZW_BIT_ZERO.toString().repeat(TextWatermarkKeyDistribution.MAX_ZWC_BITS + 5) +
            TextWatermarkKeyDistribution.END_SENTINEL
        assertNull(TextWatermarkKeyDistribution.extract(oversized))

        // 错误版本头（"mw/1" 而非 "kw/1"）
        val badVersion = ByteArray(TextWatermarkKeyDistribution.MIN_FRAME_BYTES)
        "mw/1|".toByteArray(Charsets.US_ASCII).copyInto(badVersion, 0)
        badVersion[5] = 1
        badVersion[6] = 'a'.code.toByte()
        keyA.copyInto(badVersion, 7)
        assertNull(TextWatermarkKeyDistribution.extract(encodeRawFrame(badVersion)))

        // 非法 Base32 尾部非零填充位（39B -> 63 chars, 63*5=315 bits vs 39*8=312 bits, 末尾 3 bit 应为 0）
        val endIdx = valid.lastIndexOf(TextWatermarkKeyDistribution.END_SENTINEL)
        val nonZeroPad = TextWatermarkKeyDistribution.encode("a", keyA)!!
        val padPos = nonZeroPad.length - TextWatermarkKeyDistribution.END_SENTINEL.length - 1
        assertNull(TextWatermarkKeyDistribution.extract(flipBit(nonZeroPad, padPos)))
        assertTrue(endIdx > dataStart)

        // kidLen 越界（33）且总长匹配 6+33+32
        val badKidLen = ByteArray(6 + 33 + 32)
        "kw/1|".toByteArray(Charsets.US_ASCII).copyInto(badKidLen, 0)
        badKidLen[5] = 33
        for (i in 6 until 39) badKidLen[i] = 'a'.code.toByte()
        keyA.copyInto(badKidLen, 39)
        assertNull(TextWatermarkKeyDistribution.extract(encodeRawFrame(badKidLen)))

        // kid 包含大写非法字符
        val badKidChar = ByteArray(6 + 2 + 32)
        "kw/1|".toByteArray(Charsets.US_ASCII).copyInto(badKidChar, 0)
        badKidChar[5] = 2
        badKidChar[6] = 'a'.code.toByte()
        badKidChar[7] = 'B'.code.toByte()
        keyA.copyInto(badKidChar, 8)
        assertNull(TextWatermarkKeyDistribution.extract(encodeRawFrame(badKidChar)))
    }

    @Test
    fun stripRemovesOnlyKwFramesAndPreservesPlainTextAndMwFrames() {
        val plain = "正文保留 👨‍👩‍👧 100%"
        val payload = ReversiblePayload(senderId = "alice", timestampMs = 1_766_359_800_000L, keyId = "w1-peer1234")
        val withMw = TextWatermarkEncoder.embedReversible(plain, payload, keyA)
        val marker = byteArrayOf(0x12, 0x34)
        val withMwAndToken = TextWatermarkEncoder.embedInvisibleToken(withMw, marker)
        val kw1 = assertNotNull(TextWatermarkKeyDistribution.encode("w1-peer1234", keyA))
        val kw2 = assertNotNull(TextWatermarkKeyDistribution.encode("w1-other567", keyB))

        // mw/1 + kw/1 共存时两者都可独立提取
        val combinedMwKw = withMw + kw1
        assertEquals(payload, TextWatermarkDecoder.extractReversible(combinedMwKw, keyA))
        assertEquals(
            TextWatermarkKeyDistribution.Distribution("w1-peer1234", keyA),
            TextWatermarkKeyDistribution.extract(combinedMwKw),
        )
        assertEquals(withMw, TextWatermarkKeyDistribution.strip(combinedMwKw))

        // 混合多帧：只删 kw/1，保留正文、mw/1、模式 B TOKEN 不动
        val multi = "$kw1$withMwAndToken$kw2"
        val stripped = TextWatermarkKeyDistribution.strip(multi)
        assertEquals(withMwAndToken, stripped)
        assertEquals(payload, TextWatermarkDecoder.extractReversible(stripped, keyA))
        assertTrue(TextWatermarkDecoder.hasInvisibleMarker(stripped, marker))
        assertNull(TextWatermarkKeyDistribution.extract(stripped))

        // 孤立未闭合起始定界符不得误删后续普通文本与 mw/1
        val withOrphan = TextWatermarkKeyDistribution.START_SENTINEL + withMw
        val strippedOrphan = TextWatermarkKeyDistribution.strip(withOrphan)
        assertTrue(strippedOrphan.endsWith(withMw))
        assertEquals(payload, TextWatermarkDecoder.extractReversible(strippedOrphan, keyA))
    }

    @Test
    fun extractReturnsFirstValidFrameWhenMultipleFramesPresent() {
        val kwFirst = assertNotNull(TextWatermarkKeyDistribution.encode("w1-first001", keyA))
        val kwSecond = assertNotNull(TextWatermarkKeyDistribution.encode("w1-second02", keyB))
        val badFrame = TextWatermarkKeyDistribution.START_SENTINEL +
            TextWatermarkFormat.ZW_BIT_ZERO.toString().repeat(TextWatermarkKeyDistribution.MIN_ZWC_BITS) +
            TextWatermarkKeyDistribution.END_SENTINEL

        // 两个合法帧 -> 取第一个
        val extracted = assertNotNull(TextWatermarkKeyDistribution.extract("a $kwFirst b $kwSecond c"))
        assertEquals("w1-first001", extracted.kid)
        assertContentEquals(keyA, extracted.key)

        // 前面一个损坏帧、后面一个合法帧 -> 跳过损坏帧取第一个合法帧
        val afterBad = assertNotNull(TextWatermarkKeyDistribution.extract("x $badFrame y $kwSecond z"))
        assertEquals("w1-second02", afterBad.kid)
        assertContentEquals(keyB, afterBad.key)
    }

    @Test
    fun delimitersDoNotCollideWithMwSentinelsAndToStringRedactsKey() {
        val allSentinels = setOf(
            TextWatermarkFormat.REVERSIBLE_START,
            TextWatermarkFormat.REVERSIBLE_END,
            TextWatermarkFormat.TOKEN_START,
            TextWatermarkFormat.TOKEN_END,
            TextWatermarkKeyDistribution.START_SENTINEL,
            TextWatermarkKeyDistribution.END_SENTINEL,
        )
        assertEquals(6, allSentinels.size)

        val d1 = TextWatermarkKeyDistribution.Distribution("w1-abc", keyA.copyOf())
        val d2 = TextWatermarkKeyDistribution.Distribution("w1-abc", keyA.copyOf())
        assertEquals(d1, d2)
        assertEquals(d1.hashCode(), d2.hashCode())
        assertEquals("Distribution(kid=w1-abc, key=<32B>)", d1.toString())
        assertFalse(d1.toString().contains(keyA.joinToString("") { "%02x".format(it) }))
    }

    private fun encodeRawFrame(frame: ByteArray): String = ZeroWidthCodec.encodeFrame(
        base32 = Base32Codec.encode(frame),
        startSentinel = TextWatermarkKeyDistribution.START_SENTINEL,
        endSentinel = TextWatermarkKeyDistribution.END_SENTINEL,
    )

    private fun flipBit(text: String, index: Int): String {
        val flipped = when (text[index]) {
            TextWatermarkFormat.ZW_BIT_ZERO -> TextWatermarkFormat.ZW_BIT_ONE
            TextWatermarkFormat.ZW_BIT_ONE -> TextWatermarkFormat.ZW_BIT_ZERO
            else -> error("Expected bit char at $index")
        }
        return text.substring(0, index) + flipped + text.substring(index + 1)
    }
}
