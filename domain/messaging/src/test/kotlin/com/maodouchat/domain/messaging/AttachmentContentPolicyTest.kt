package com.maodouchat.domain.messaging

import com.maodouchat.core.model.MessageType
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * D3：`MessageType.IMAGE` 此前只认 JPEG 的 `FF D8 FF`，相册截图（PNG）与
 * 系统相机常见的 WebP 都被判成「内容与声明类型不符」而拒发。这里锁定
 * IMAGE 分支同时接受 JPEG / PNG / WebP，且 GIF 走独立分支（IMAGE 不接受 GIF）。
 */
class AttachmentContentPolicyTest {

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }
    private fun ascii(s: String) = ByteArray(s.length) { s[it].code.toByte() }

    private val pngSignature = bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    private fun webp(payload: ByteArray = bytes(0x00, 0x00, 0x00, 0x00)) =
        ascii("RIFF") + payload + ascii("WEBP")

    @Test
    fun `jpeg is accepted as image`() {
        assertTrue(isAttachmentContentCompatible(MessageType.IMAGE, bytes(0xFF, 0xD8, 0xFF)))
        assertTrue(isAttachmentContentCompatible(MessageType.IMAGE, bytes(0xFF, 0xD8, 0xFF, 0xE0, 0x00, 0x10)))
    }

    @Test
    fun `png is accepted as image`() {
        assertTrue(isAttachmentContentCompatible(MessageType.IMAGE, pngSignature))
        // 真实 PNG 头之后还有 IHDR 长度/类型，签名匹配不依赖后续字节。
        assertTrue(isAttachmentContentCompatible(MessageType.IMAGE, pngSignature + bytes(0x00, 0x00, 0x00, 0x0D)))
    }

    @Test
    fun `webp is accepted as image`() {
        assertTrue(isAttachmentContentCompatible(MessageType.IMAGE, webp()))
        assertTrue(isAttachmentContentCompatible(MessageType.IMAGE, webp(bytes(0x24, 0x00, 0x00, 0x00))))
    }

    @Test
    fun `gif declared as image is rejected`() {
        assertFalse(isAttachmentContentCompatible(MessageType.IMAGE, ascii("GIF87a")))
        assertFalse(isAttachmentContentCompatible(MessageType.IMAGE, ascii("GIF89a")))
        // GIF 走自己的分支仍然通过。
        assertTrue(isAttachmentContentCompatible(MessageType.GIF, ascii("GIF89a")))
    }

    @Test
    fun `random bytes are rejected as image`() {
        assertFalse(isAttachmentContentCompatible(MessageType.IMAGE, bytes(0x00, 0x01, 0x02, 0x03, 0x04)))
        assertFalse(isAttachmentContentCompatible(MessageType.IMAGE, ascii("not an image")))
        // 形似但非法的头也要拒。
        assertFalse(isAttachmentContentCompatible(MessageType.IMAGE, bytes(0xFF, 0xD8, 0xFE)))
        assertFalse(isAttachmentContentCompatible(MessageType.IMAGE, bytes(0x89, 0x50, 0x4E, 0x47)))
        assertFalse(isAttachmentContentCompatible(MessageType.IMAGE, ascii("RIFF????WAVE")))
    }

    @Test
    fun `empty header is rejected as image`() {
        assertFalse(isAttachmentContentCompatible(MessageType.IMAGE, ByteArray(0)))
    }
}
