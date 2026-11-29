package com.maodouchat.server.watermark

import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.CRC32
import javax.imageio.ImageIO
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * fuzz 240：管理端水印提取的守卫层与 demo 往返。
 * 干净图永不误报、demo 往返载荷与独立 FNV-1a 复算一致。
 */
class AdminWatermarkExtractorFuzzTest {

    private enum class PngKind240 { RANDOM, CLEAN, IHDR_ONLY, TRUNCATED }

    private fun pngDims240(bytes: ByteArray): Pair<Int, Int>? {
        if (bytes.size < 24) return null
        val sig = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        if (!bytes.copyOfRange(0, 8).contentEquals(sig)) return null
        if (bytes.copyOfRange(12, 16).toString(Charsets.US_ASCII) != "IHDR") return null
        fun be(i: Int): Int = ((bytes[i].toInt() and 0xFF) shl 24) or
            ((bytes[i + 1].toInt() and 0xFF) shl 16) or
            ((bytes[i + 2].toInt() and 0xFF) shl 8) or (bytes[i + 3].toInt() and 0xFF)
        return be(16) to be(20)
    }

    // 守卫的独立复算：只依赖 PNG 头结构与输入来源，不走生产解码。
    private fun bytesOracle240(bytes: ByteArray, kind: PngKind240): ExtractResult {
        if (bytes.isEmpty()) return ExtractResult(false, message = "empty_bytes")
        val dims = pngDims240(bytes)
        if (dims != null) {
            val (w, h) = dims
            if (w > AdminWatermarkExtractor.MAX_DIMENSION || h > AdminWatermarkExtractor.MAX_DIMENSION ||
                w.toLong() * h > AdminWatermarkExtractor.MAX_PIXELS
            ) {
                return ExtractResult(false, width = w, height = h, message = "image_too_large")
            }
        }
        if (kind != PngKind240.CLEAN) return ExtractResult(false, message = "unsupported_image")
        val (w, h) = dims ?: return ExtractResult(false, message = "unsupported_image")
        if (w < 64 || h < 64) return ExtractResult(false, width = w, height = h, message = "image_too_small")
        return ExtractResult(false, width = w, height = h, message = "no_watermark")
    }

    // Java Base64 解码器的实测规则：无填充尾单元（长 %4==2/3）照收，
    // 长 %4==1 抛错；'=' 只许出现在末尾 1-2 个且总长 %4==0。
    private fun isJavaBase64(s: String): Boolean {
        if (s.isEmpty()) return true
        var padStart = s.length
        for (i in s.indices) {
            val c = s[i]
            if (c == '=') {
                if (i < padStart) padStart = i
            } else if (c !in 'A'..'Z' && c !in 'a'..'z' && c !in '0'..'9' && c != '+' && c != '/') {
                return false
            }
        }
        val pad = s.length - padStart
        if (pad > 0) {
            for (i in padStart until s.length) if (s[i] != '=') return false
            if (pad > 2) return false
            if (s.length % 4 != 0) return false
        } else if (s.length % 4 == 1) {
            return false
        }
        return true
    }

    private fun base64Oracle240(raw: String, kind: PngKind240): ExtractResult {
        val t = raw.trim()
        if (t.isBlank()) return ExtractResult(false, message = "empty_payload")
        val b64 = if ("base64," in t) t.substringAfter("base64,") else t
        if (!isJavaBase64(b64)) return ExtractResult(false, message = "invalid_base64")
        val decoded = try {
            Base64.getDecoder().decode(b64)
        } catch (_: IllegalArgumentException) {
            return ExtractResult(false, message = "invalid_base64")
        }
        return bytesOracle240(decoded, kind)
    }

    private fun solidPng240(width: Int, height: Int, rgb: Int): ByteArray {
        val img = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        g.color = java.awt.Color(rgb)
        g.fillRect(0, 0, width, height)
        g.dispose()
        val out = ByteArrayOutputStream()
        ImageIO.write(img, "png", out)
        return out.toByteArray()
    }

    private fun gradientPng240(width: Int, height: Int): ByteArray {
        val img = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val v = (x * 255 / maxOf(1, width - 1) + y * 255 / maxOf(1, height - 1)) / 2
                img.setRGB(x, y, (v shl 16) or (v shl 8) or v)
            }
        }
        val out = ByteArrayOutputStream()
        ImageIO.write(img, "png", out)
        return out.toByteArray()
    }

    private fun ihdrOnlyPng240(width: Int, height: Int): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        fun chunk(type: String, data: ByteArray) {
            val crc = CRC32()
            crc.update(type.toByteArray(Charsets.US_ASCII))
            crc.update(data)
            out.write((data.size shr 24) and 0xFF)
            out.write((data.size shr 16) and 0xFF)
            out.write((data.size shr 8) and 0xFF)
            out.write(data.size and 0xFF)
            out.write(type.toByteArray(Charsets.US_ASCII))
            out.write(data)
            val c = crc.value
            out.write((c shr 24).toInt() and 0xFF)
            out.write((c shr 16).toInt() and 0xFF)
            out.write((c shr 8).toInt() and 0xFF)
            out.write(c.toInt() and 0xFF)
        }
        val ihdr = ByteArray(13)
        ihdr[0] = (width shr 24).toByte()
        ihdr[1] = (width shr 16).toByte()
        ihdr[2] = (width shr 8).toByte()
        ihdr[3] = width.toByte()
        ihdr[4] = (height shr 24).toByte()
        ihdr[5] = (height shr 16).toByte()
        ihdr[6] = (height shr 8).toByte()
        ihdr[7] = height.toByte()
        ihdr[8] = 8
        ihdr[9] = 2
        chunk("IHDR", ihdr)
        chunk("IEND", ByteArray(0))
        return out.toByteArray()
    }

    // FNV-1a 64 位取低 48 位、字段间以 0x2F 分隔的独立复算，与生产同规约不同实现。
    private fun fnvPayloadHex240(userId: String?, chatId: String?, deviceHint: String?): String {
        var hash = 0xCBF29CE484222325UL
        val prime = 0x100000001B3UL
        fun mix(s: String?) {
            if (s.isNullOrEmpty()) return
            for (b in s.toByteArray(Charsets.UTF_8)) {
                hash = hash xor (b.toLong() and 0xFFL).toULong()
                hash *= prime
            }
            hash = hash xor 0x2FUL
            hash *= prime
        }
        mix(userId)
        mix(chatId)
        mix(deviceHint)
        val low48 = hash and 0xFFFFFFFFFFFFUL
        val sb = StringBuilder(12)
        for (i in 0 until 6) {
            val v = ((low48 shr (i * 8)) and 0xFFUL).toInt()
            sb.append("0123456789abcdef"[v ushr 4]).append("0123456789abcdef"[v and 0x0F])
        }
        return sb.toString()
    }

    private fun assertSameResult(expected: ExtractResult, actual: ExtractResult) {
        assertEquals(expected.found, actual.found, "found mismatch for ${expected.message}")
        assertEquals(expected.message, actual.message)
        assertEquals(expected.width, actual.width, "width mismatch for ${expected.message}")
        assertEquals(expected.height, actual.height, "height mismatch for ${expected.message}")
    }

    @Test
    fun randomBase64GuardsMatchOracle() {
        val r = Random(240101)
        val cleanDims = listOf(32 to 32, 63 to 64, 64 to 64, 100 to 80, 256 to 200)
        val hugeDims = listOf(9000 to 9000, 8193 to 64, 8192 to 8192, 8192 to 1953, 8192 to 1954)
        repeat(300) {
            val roll = r.nextInt(10)
            val input: String
            val kind: PngKind240
            when (roll) {
                0 -> {
                    input = if (r.nextBoolean()) "" else "   \n\t "
                    kind = PngKind240.RANDOM
                }
                1 -> {
                    val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/=! -_"
                    val len = r.nextInt(1, 40)
                    input = buildString { repeat(len) { append(alphabet[r.nextInt(alphabet.length)]) } }
                    kind = PngKind240.RANDOM
                }
                2, 3, 4 -> {
                    val bytes = ByteArray(r.nextInt(10, 300)) { r.nextInt(256).toByte() }
                    if (bytes.isNotEmpty() && bytes[0] == 0xFF.toByte()) bytes[0] = 0x00
                    input = Base64.getEncoder().encodeToString(bytes)
                    kind = PngKind240.RANDOM
                }
                5, 6 -> {
                    val (w, h) = cleanDims[r.nextInt(cleanDims.size)]
                    val bytes = if (r.nextBoolean()) solidPng240(w, h, r.nextInt(0x1000000)) else gradientPng240(w, h)
                    input = Base64.getEncoder().encodeToString(bytes)
                    kind = PngKind240.CLEAN
                }
                7 -> {
                    val (w, h) = hugeDims[r.nextInt(hugeDims.size)]
                    val bytes = ihdrOnlyPng240(w, h)
                    input = Base64.getEncoder().encodeToString(bytes)
                    kind = PngKind240.IHDR_ONLY
                }
                8 -> {
                    val bytes = solidPng240(64, 64, 0x336699)
                    input = "data:image/png;base64," + Base64.getEncoder().encodeToString(bytes)
                    kind = PngKind240.CLEAN
                }
                else -> {
                    val bytes = solidPng240(64, 64, 0x123456)
                    input = "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(bytes)
                    kind = PngKind240.CLEAN
                }
            }
            val expected = base64Oracle240(input, kind)
            val actual = AdminWatermarkExtractor.extractFromBase64(input)
            assertSameResult(expected, actual)
        }
    }

    @Test
    fun randomBytesGuardsMatchOracle() {
        val r = Random(240102)
        val cleanDims = listOf(32 to 32, 63 to 64, 64 to 64, 100 to 80, 256 to 200)
        val hugeDims = listOf(9000 to 9000, 8193 to 64, 8192 to 8192, 8192 to 1953, 8192 to 1954)
        repeat(300) {
            val roll = r.nextInt(10)
            val bytes: ByteArray
            val kind: PngKind240
            when (roll) {
                0 -> {
                    bytes = ByteArray(0)
                    kind = PngKind240.RANDOM
                }
                1, 2, 3 -> {
                    bytes = ByteArray(r.nextInt(1, 300)) { r.nextInt(256).toByte() }
                    if (bytes.isNotEmpty() && bytes[0] == 0xFF.toByte()) bytes[0] = 0x00
                    kind = PngKind240.RANDOM
                }
                4, 5, 6 -> {
                    val (w, h) = cleanDims[r.nextInt(cleanDims.size)]
                    bytes = if (r.nextBoolean()) solidPng240(w, h, r.nextInt(0x1000000)) else gradientPng240(w, h)
                    kind = PngKind240.CLEAN
                }
                7, 8 -> {
                    val (w, h) = hugeDims[r.nextInt(hugeDims.size)]
                    bytes = ihdrOnlyPng240(w, h)
                    kind = PngKind240.IHDR_ONLY
                }
                else -> {
                    val full = solidPng240(128, 128, 0x445566)
                    bytes = full.copyOfRange(0, r.nextInt(30, full.size / 2))
                    kind = PngKind240.TRUNCATED
                }
            }
            val expected = bytesOracle240(bytes, kind)
            val actual = AdminWatermarkExtractor.extractFromBytes(bytes)
            assertSameResult(expected, actual)
        }
    }

    @Test
    fun pinnedImageGuards() {
        val cases = listOf(
            ByteArray(0) to ExtractResult(false, message = "empty_bytes"),
            "hello".toByteArray(Charsets.UTF_8) to ExtractResult(false, message = "unsupported_image"),
            solidPng240(32, 32, 0xFF0000) to ExtractResult(false, width = 32, height = 32, message = "image_too_small"),
            solidPng240(63, 64, 0x00FF00) to ExtractResult(false, width = 63, height = 64, message = "image_too_small"),
            solidPng240(64, 63, 0x0000FF) to ExtractResult(false, width = 64, height = 63, message = "image_too_small"),
            solidPng240(64, 64, 0x336699) to ExtractResult(false, width = 64, height = 64, message = "no_watermark"),
            gradientPng240(100, 80) to ExtractResult(false, width = 100, height = 80, message = "no_watermark"),
            ihdrOnlyPng240(8192, 8192) to ExtractResult(false, width = 8192, height = 8192, message = "image_too_large"),
            ihdrOnlyPng240(8193, 64) to ExtractResult(false, width = 8193, height = 64, message = "image_too_large"),
            ihdrOnlyPng240(8192, 1953) to ExtractResult(false, message = "unsupported_image"),
            ihdrOnlyPng240(8192, 1954) to ExtractResult(false, width = 8192, height = 1954, message = "image_too_large"),
            ihdrOnlyPng240(100, 100) to ExtractResult(false, message = "unsupported_image"),
        )
        for ((bytes, expected) in cases) {
            assertSameResult(expected, AdminWatermarkExtractor.extractFromBytes(bytes))
        }
        assertSameResult(ExtractResult(false, message = "empty_payload"), AdminWatermarkExtractor.extractFromBase64(""))
        assertSameResult(ExtractResult(false, message = "empty_payload"), AdminWatermarkExtractor.extractFromBase64("   "))
        assertSameResult(ExtractResult(false, message = "invalid_base64"), AdminWatermarkExtractor.extractFromBase64("!!!"))
        assertSameResult(ExtractResult(false, message = "invalid_base64"), AdminWatermarkExtractor.extractFromBase64("A"))
        assertSameResult(ExtractResult(false, message = "invalid_base64"), AdminWatermarkExtractor.extractFromBase64("AB="))
        assertSameResult(ExtractResult(false, message = "invalid_base64"), AdminWatermarkExtractor.extractFromBase64("ABC=="))
        assertSameResult(ExtractResult(false, message = "invalid_base64"), AdminWatermarkExtractor.extractFromBase64("AB=C"))
        assertSameResult(ExtractResult(false, message = "invalid_base64"), AdminWatermarkExtractor.extractFromBase64("A==="))
        // 无填充尾单元照收：7 字符解出 "hello"，进 bytes 守卫得 unsupported_image。
        assertSameResult(ExtractResult(false, message = "unsupported_image"), AdminWatermarkExtractor.extractFromBase64("aGVsbG8"))
        assertSameResult(ExtractResult(false, message = "unsupported_image"), AdminWatermarkExtractor.extractFromBase64("AB"))
        assertSameResult(ExtractResult(false, message = "unsupported_image"), AdminWatermarkExtractor.extractFromBase64("aGVsbG8="))
        val clean64 = Base64.getEncoder().encodeToString(solidPng240(64, 64, 0x336699))
        assertSameResult(
            ExtractResult(false, width = 64, height = 64, message = "no_watermark"),
            AdminWatermarkExtractor.extractFromBase64("data:image/png;base64,$clean64"),
        )
        assertSameResult(
            ExtractResult(false, message = "empty_bytes"),
            AdminWatermarkExtractor.extractFromBase64("data:image/png;base64,"),
        )
    }

    @Test
    fun demoRoundTripIsDeterministic() {
        val first = AdminWatermarkExtractor.embedDemoPngBase64("alice", "chat-1")
        val second = AdminWatermarkExtractor.embedDemoPngBase64("alice", "chat-1")
        assertEquals(first, second, "demo png must be deterministic")
        val expectedHex = fnvPayloadHex240("alice", "chat-1", "admin")
        // Python 探针独立复算的 FNV-1a 值（probe_fuzz240.py），与上面复算交叉验证。
        assertEquals("a12a73acec19", expectedHex)
        assertEquals("56e8e1d1e27c", fnvPayloadHex240("bob", "chat-1", "admin"))
        assertEquals("32b718720766", fnvPayloadHex240("alice", "chat-2", "admin"))
        assertEquals("ee8f0739ab81", fnvPayloadHex240("alice", "chat-1", "other"))
        assertEquals("011dd7c359af", fnvPayloadHex240("", "", "admin"))
        println("DEMO_HEX alice/chat-1/admin = $expectedHex")

        val found = AdminWatermarkExtractor.extractFromBase64(first)
        assertTrue(found.found)
        assertEquals("ok", found.message)
        assertEquals(256, found.width)
        assertEquals(256, found.height)
        assertEquals(expectedHex, found.payloadHex)
        assertTrue(found.payloadHex!!.matches(Regex("[0-9a-f]{12}")))

        val bytes = Base64.getDecoder().decode(first)
        val fromBytes = AdminWatermarkExtractor.extractFromBytes(bytes)
        assertTrue(fromBytes.found)
        assertEquals(expectedHex, fromBytes.payloadHex)
        val image = ImageIO.read(bytes.inputStream())
        val fromImage = AdminWatermarkExtractor.extractFromImage(image)
        assertTrue(fromImage.found)
        assertEquals(expectedHex, fromImage.payloadHex)

        val otherUser = AdminWatermarkExtractor.extractFromBase64(AdminWatermarkExtractor.embedDemoPngBase64("bob", "chat-1"))
        assertTrue(otherUser.found)
        assertEquals(fnvPayloadHex240("bob", "chat-1", "admin"), otherUser.payloadHex)
        assertNotEquals(expectedHex, otherUser.payloadHex)

        val otherChat = AdminWatermarkExtractor.extractFromBase64(AdminWatermarkExtractor.embedDemoPngBase64("alice", "chat-2"))
        assertTrue(otherChat.found)
        assertEquals(fnvPayloadHex240("alice", "chat-2", "admin"), otherChat.payloadHex)
        assertNotEquals(expectedHex, otherChat.payloadHex)

        val otherHint = AdminWatermarkExtractor.extractFromBase64(AdminWatermarkExtractor.embedDemoPngBase64("alice", "chat-1", "other"))
        assertTrue(otherHint.found)
        assertEquals(fnvPayloadHex240("alice", "chat-1", "other"), otherHint.payloadHex)
        assertNotEquals(expectedHex, otherHint.payloadHex)

        val emptyIds = AdminWatermarkExtractor.extractFromBase64(AdminWatermarkExtractor.embedDemoPngBase64("", ""))
        assertTrue(emptyIds.found)
        assertEquals(fnvPayloadHex240("", "", "admin"), emptyIds.payloadHex)

        assertFalse(AdminWatermarkExtractor.extractFromBytes(ByteArray(0)).found)
        assertFalse(AdminWatermarkExtractor.extractFromBase64("").found)
    }
}
