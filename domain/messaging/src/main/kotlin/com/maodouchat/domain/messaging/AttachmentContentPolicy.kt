package com.maodouchat.domain.messaging

import com.maodouchat.core.model.MessageType

/** 附件内容兼容判定：按文件头魔数校验声明类型与实际内容是否相符。 */
fun isAttachmentContentCompatible(type: MessageType, header: ByteArray): Boolean = when (type) {
    MessageType.FILE -> true
    // 相册里的截图多为 PNG，WebP 也是系统相机/相册的常见输出；三者共用 IMAGE 类型。
    MessageType.IMAGE -> header.startsWith(0xFF, 0xD8, 0xFF) || header.hasPngSignature() || header.isWebp()
    MessageType.GIF -> header.asciiPrefix("GIF87a") || header.asciiPrefix("GIF89a")
    MessageType.VIDEO -> header.hasIsoBaseMediaBrand() || header.startsWith(0x1A, 0x45, 0xDF, 0xA3)
    MessageType.VOICE -> header.hasIsoBaseMediaBrand()
    else -> false
}

/** PNG：89 50 4E 47 0D 0A 1A 0A（8 字节完整签名，含 CRLF/EOF 检查位）。 */
private fun ByteArray.hasPngSignature(): Boolean =
    startsWith(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

/** WebP：RIFF 容器，`RIFF....WEBP`（4 字节长度字段不校验）。 */
private fun ByteArray.isWebp(): Boolean =
    asciiPrefix("RIFF") && size >= 12 &&
        this[8] == 'W'.code.toByte() && this[9] == 'E'.code.toByte() &&
        this[10] == 'B'.code.toByte() && this[11] == 'P'.code.toByte()

private fun ByteArray.hasIsoBaseMediaBrand(): Boolean =
    size >= 8 && this[4] == 'f'.code.toByte() && this[5] == 't'.code.toByte() &&
        this[6] == 'y'.code.toByte() && this[7] == 'p'.code.toByte()

private fun ByteArray.asciiPrefix(value: String): Boolean =
    size >= value.length && value.indices.all { this[it] == value[it].code.toByte() }

private fun ByteArray.startsWith(vararg values: Int): Boolean =
    size >= values.size && values.indices.all { (this[it].toInt() and 0xFF) == values[it] }
