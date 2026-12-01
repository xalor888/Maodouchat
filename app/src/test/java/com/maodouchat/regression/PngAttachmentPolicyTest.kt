package com.maodouchat.regression

import com.maodouchat.core.model.MessageType
import com.maodouchat.domain.messaging.isAttachmentContentCompatible
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 缺陷 D3 · 发送 PNG 图片被拒：「The file content does not match the selected media type」
 *
 * 对应文档：`docs/defects-audit.md` →「P1」→ D3
 *
 * 生产修复（main @ d9ec01306，PR #2303）：`AttachmentContentPolicy.kt` 的 IMAGE 分支
 * 从「只认 JPEG `FF D8 FF`」改为 JPEG + PNG 完整 8 字节签名 + WebP（RIFF…WEBP）。
 *
 * 本测试直接调用真实 `isAttachmentContentCompatible`（无本地包装、无旧签名），覆盖
 * PNG 完整/截断签名、JPEG、WebP、非图片拒绝，并钉住「放宽只发生在 IMAGE」这条边界——
 * FILE / GIF / VIDEO / VOICE 各自的分支行为不能被 PNG 修复顺手改松。
 */
class PngAttachmentPolicyTest {

    private fun bytes(vararg values: Int): ByteArray =
        ByteArray(values.size) { values[it].toByte() }

    private fun ascii(value: String): ByteArray =
        ByteArray(value.length) { value[it].code.toByte() }

    /** PNG 完整 8 字节签名：89 50 4E 47 0D 0A 1A 0A。 */
    private val pngSignature = bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

    /** PNG 前 4 字节（89 50 4E 47）——不足以通过完整签名校验。 */
    private val pngPrefix4 = pngSignature.copyOf(4)

    /** JPEG 完整 3 字节 SOI 标记，用于确认「JPEG 分支没被改坏」。 */
    private val jpegSignature = bytes(0xFF, 0xD8, 0xFF)

    /** WebP：RIFF 容器，`RIFF<4 字节长度>WEBP`。 */
    private val webpSignature = ascii("RIFF") + bytes(0x24, 0x00, 0x00, 0x00) + ascii("WEBP")

    @Test
    fun `PNG full 8 byte signature is accepted as IMAGE`() {
        assertTrue(
            isAttachmentContentCompatible(MessageType.IMAGE, pngSignature),
            "PNG 完整 8 字节魔数 89 50 4E 47 0D 0A 1A 0A 应当被接受为 IMAGE（D3）",
        )
        // 真实 PNG 在签名后还有 IHDR，匹配不应依赖后续字节。
        assertTrue(
            isAttachmentContentCompatible(MessageType.IMAGE, pngSignature + bytes(0x00, 0x00, 0x00, 0x0D)),
            "PNG 签名后跟 IHDR 长度字段时仍应被接受",
        )
    }

    @Test
    fun `PNG truncated to 4 bytes is rejected`() {
        // 当前生产实现要求完整 8 字节签名（含 0D 0A 1A 0A 检查位）。
        // 只读前 4 字节 89 50 4E 47 不足以证明是合法 PNG，必须继续拒绝——
        // 这条同时防止「为了修 D3 把 PNG 分支缩成 4 字节前缀」的隐性放宽。
        assertFalse(
            isAttachmentContentCompatible(MessageType.IMAGE, pngPrefix4),
            "PNG 前 4 字节不足以通过完整签名校验，必须拒绝",
        )
        assertFalse(
            isAttachmentContentCompatible(
                MessageType.IMAGE,
                bytes(0x89, 0x50, 0x4E, 0x47, 0x00, 0x00, 0x00, 0x00),
            ),
            "前 4 字节正确但校验位错误（非 0D 0A 1A 0A）必须拒绝",
        )
    }

    @Test
    fun `JPEG signature stays accepted`() {
        assertTrue(
            isAttachmentContentCompatible(MessageType.IMAGE, jpegSignature),
            "JPEG 必须继续被接受——修复 D3 时不允许把已有格式改坏",
        )
    }

    @Test
    fun `WebP signature is accepted as IMAGE`() {
        assertTrue(
            isAttachmentContentCompatible(MessageType.IMAGE, webpSignature),
            "WebP（RIFF…WEBP）应当被接受为 IMAGE（D3 同批修复）",
        )
    }

    @Test
    fun `non image bytes are rejected`() {
        // 纯文本 "hello" 不是图片，必须仍然拒绝，避免修复 D3 时把校验放宽成永远 true。
        assertFalse(
            isAttachmentContentCompatible(MessageType.IMAGE, ascii("hello")),
            "非图片内容必须继续被拒绝（防止把 IMAGE 校验改成恒真）",
        )
        assertFalse(
            isAttachmentContentCompatible(MessageType.IMAGE, ByteArray(0)),
            "空文件头必须拒绝为 IMAGE",
        )
    }

    @Test
    fun `PNG widening applies to IMAGE only and leaves other types unchanged`() {
        // 边界：PNG 签名只该在 IMAGE 分支被接受。若有人把 hasPngSignature() 提到
        // 顶层无条件放行，下面四条会立刻红。
        assertEquals(
            true,
            isAttachmentContentCompatible(MessageType.FILE, pngSignature),
            "FILE 一直放行任意内容（含 PNG），行为不得改变",
        )
        assertFalse(
            isAttachmentContentCompatible(MessageType.GIF, pngSignature),
            "GIF 分支不得因 D3 而接受 PNG",
        )
        assertFalse(
            isAttachmentContentCompatible(MessageType.VIDEO, pngSignature),
            "VIDEO 分支不得因 D3 而接受 PNG",
        )
        assertFalse(
            isAttachmentContentCompatible(MessageType.VOICE, pngSignature),
            "VOICE 分支不得因 D3 而接受 PNG",
        )
        // 对照：各类型原有合法内容仍然通过，证明上面的拒绝不是「全盘拒绝」的假绿。
        assertTrue(
            isAttachmentContentCompatible(MessageType.GIF, ascii("GIF89a")),
            "GIF89a 必须继续被 GIF 接受",
        )
        assertTrue(
            isAttachmentContentCompatible(MessageType.VIDEO, bytes(0x1A, 0x45, 0xDF, 0xA3)),
            "EBML 视频头必须继续被 VIDEO 接受",
        )
        assertTrue(
            isAttachmentContentCompatible(MessageType.VOICE, ascii("\u0000\u0000\u0000\u0018ftypM4A ")),
            "ISO BMFF 音频头必须继续被 VOICE 接受",
        )
    }
}
