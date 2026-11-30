package com.maodouchat.regression

import com.maodouchat.core.model.MessageType
import com.maodouchat.domain.messaging.isAttachmentContentCompatible
import org.junit.Ignore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 缺陷 D3 · 发送 PNG 图片被拒：「The file content does not match the selected media type」
 *
 * 对应文档：`docs/defects-audit.md` →「P1（主路径不可用）」→ D3
 *
 * 期望行为：相册里的 PNG 与 JPEG 都能作为图片发送。PNG 魔数为
 * `89 50 4E 47 0D 0A 1A 0A`（"\\x89PNG\\r\\n\\x1a\\n"）。
 *
 * 现状（main @ 5675ce01b）：`AttachmentContentPolicy.kt:8` 的 IMAGE 分支只有
 * `header.startsWith(0xFF, 0xD8, 0xFF)`，即**只认 JPEG**，PNG 被判定为内容与类型不符。
 *
 * 真机复现：附件(+) → Image → 选 PNG → Send → 顶部灰条报错，消息红色感叹号；
 * 同流程选 JPEG 正常。证据 `/tmp/md/audit/B29-state.png`、`B35-jpegsent.png`。
 *
 * 修复后删掉本文件里的 `@Ignore` 即可让它们转绿；`scripts/regression-audit.sh`
 * 会逐条打印 RED / GREEN / IGNORED（IGNORED 不算修复）。
 */
class PngAttachmentPolicyTest {

    private fun bytes(vararg values: Int): ByteArray =
        ByteArray(values.size) { values[it].toByte() }

    /** PNG 完整 8 字节签名。 */
    private val pngSignature = bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

    /** JPEG 完整 3 字节 SOI 标记，用于确认「JPEG 分支没被改坏」。 */
    private val jpegSignature = bytes(0xFF, 0xD8, 0xFF)

    @Ignore("D3 未修复：PNG 被拒——AttachmentContentPolicy 只认 JPEG 魔数")
    @Test
    fun `PNG signature is accepted as IMAGE`() {
        assertTrue(
            isAttachmentContentCompatible(MessageType.IMAGE, pngSignature),
            "PNG 魔数 89 50 4E 47 0D 0A 1A 0A 应当被接受为 MessageType.IMAGE；" +
                "当前实现只认 JPEG(FF D8 FF)，导致相册里的 PNG 全部发送失败（缺陷 D3）",
        )
    }

    @Ignore("D3 未修复：PNG 被拒——AttachmentContentPolicy 只认 JPEG 魔数")
    @Test
    fun `PNG header truncated to 4 bytes is still accepted`() {
        // 部分解码器只读前 4 字节（89 50 4E 47）就足以判定 PNG。
        assertTrue(
            isAttachmentContentCompatible(MessageType.IMAGE, pngSignature.copyOf(4)),
            "只读到 PNG 前 4 字节时也应判定为图片（缺陷 D3）",
        )
    }

    @Ignore("D3 未修复：PNG 被拒——AttachmentContentPolicy 只认 JPEG 魔数")
    @Test
    fun `JPEG signature stays accepted`() {
        assertTrue(
            isAttachmentContentCompatible(MessageType.IMAGE, jpegSignature),
            "JPEG 必须继续被接受——修复 D3 时不允许把已有格式改坏",
        )
    }

    @Ignore("D3 未修复：PNG 被拒——AttachmentContentPolicy 只认 JPEG 魔数")
    @Test
    fun `non-image bytes are rejected`() {
        // 纯文本 "hello" 不是图片，必须仍然拒绝，避免修复 D3 时把校验放宽成永远 true。
        assertEquals(
            false,
            isAttachmentContentCompatible(MessageType.IMAGE, "hello".toByteArray()),
            "非图片内容必须继续被拒绝（防止修复 D3 时把校验改成恒真）",
        )
    }
}
