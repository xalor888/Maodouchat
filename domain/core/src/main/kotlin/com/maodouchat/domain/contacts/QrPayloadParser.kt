package com.maodouchat.domain.contacts

import com.maodouchat.core.crypto.SignalProtocolConstants
import com.maodouchat.core.model.AppLinkRouter
import com.maodouchat.core.model.sanitizeChatInviteToken
import java.nio.charset.StandardCharsets

/**
 * 纯逻辑二维码解析与严格安全校验器。
 *
 * 防御：
 * 1. 超长二维码载荷 DoS 攻击 (MAX_PAYLOAD_LENGTH)
 * 2. 跨站脚本、代码注入与路径穿越 (SQL/XSS/Traversal 特殊字符排查)
 * 3. 危险/伪造 URI Schema 拦截 (javascript:, file:, http:, content:)
 * 4. 恶意边界设备 ID、溢出与异常 Base64 编码崩溃
 */
object QrPayloadParser {

    const val MAX_PAYLOAD_LENGTH = 2048

    private const val PREFIX_SCHEME = "maodouchat:"

    private val ID_REGEX = Regex("^[a-zA-Z0-9_-]{1,64}$")
    // 邀请 token 清洗收敛至 AppLinkRouter.sanitizeChatInviteToken（与深链同事实源）。

    fun parse(rawText: String?): QrParsedPayload {
        if (rawText == null || rawText.isBlank()) {
            return QrParsedPayload.Invalid("Empty or null QR payload")
        }

        val text = rawText.trim()
        if (text.length > MAX_PAYLOAD_LENGTH) {
            return QrParsedPayload.Invalid("Payload length ${text.length} exceeds maximum allowed ($MAX_PAYLOAD_LENGTH)")
        }

        // 拦截非毛豆应用协议与危险 Scheme
        if (!text.startsWith(PREFIX_SCHEME, ignoreCase = true)) {
            val scheme = text.substringBefore(':', missingDelimiterValue = "").lowercase()
            return QrParsedPayload.Invalid("Unsupported or dangerous scheme: $scheme")
        }

        return when {
            text.startsWith(QrPayloadCodec.PREFIX_USER) ->
                parseIdPayload(text.removePrefix(QrPayloadCodec.PREFIX_USER), "user") { QrParsedPayload.User(it) }
            text.startsWith(QrPayloadCodec.PREFIX_CHAT) ->
                parseIdPayload(text.removePrefix(QrPayloadCodec.PREFIX_CHAT), "chat") { QrParsedPayload.Chat(it) }
            text.startsWith(QrPayloadCodec.PREFIX_CHAT_INVITE) ->
                parseChatInvitePayload(text.removePrefix(QrPayloadCodec.PREFIX_CHAT_INVITE))
            text.startsWith(QrPayloadCodec.PREFIX_SAFETY) ->
                parseSafetyPayload(text.removePrefix(QrPayloadCodec.PREFIX_SAFETY))
            else -> QrParsedPayload.Invalid("Unknown maodouchat QR prefix")
        }
    }

    private fun parseIdPayload(rawId: String, label: String, wrap: (String) -> QrParsedPayload): QrParsedPayload {
        val id = rawId.trim()
        if (!id.matches(ID_REGEX)) {
            return QrParsedPayload.Invalid("Malformed or dangerous $label ID in payload")
        }
        return wrap(id)
    }

    private fun parseChatInvitePayload(rawToken: String): QrParsedPayload {
        val token = AppLinkRouter.sanitizeChatInviteToken(rawToken)
            ?: return QrParsedPayload.Invalid("Malformed chat invite token in payload")
        return QrParsedPayload.ChatInvite(token)
    }

    private fun parseSafetyPayload(payload: String): QrParsedPayload {
        val parts = payload.split(":")
        return try {
            if (parts.size == 7 && parts[0] == "v2") {
                val header = parseSafetyHeader(parts, offset = 1, versionLabel = "v2")
                if (header is SafetyHeaderResult.Invalid) return header.error
                val resolved = (header as SafetyHeaderResult.Valid).header
                val ownerFingerprint = decodePart(parts[5])
                    ?: return QrParsedPayload.Invalid("Invalid owner fingerprint in safety v2")
                val peerFingerprint = decodePart(parts[6])
                    ?: return QrParsedPayload.Invalid("Invalid peer fingerprint in safety v2")
                if (!resolved.hasValidUserIds()) {
                    return QrParsedPayload.Invalid("Safety v2 user ID failed format validation")
                }

                QrParsedPayload.Safety(
                    version = 2,
                    ownerUserId = resolved.ownerUserId,
                    ownerDeviceId = resolved.ownerDeviceId,
                    peerUserId = resolved.peerUserId,
                    peerDeviceId = resolved.peerDeviceId,
                    ownerIdentityFingerprint = ownerFingerprint,
                    peerIdentityFingerprint = peerFingerprint
                )
            } else if (parts.size == 5) {
                val header = parseSafetyHeader(parts, offset = 0, versionLabel = "v1")
                if (header is SafetyHeaderResult.Invalid) return header.error
                val resolved = (header as SafetyHeaderResult.Valid).header
                val safetyCode = decodePart(parts[4]) ?: return QrParsedPayload.Invalid("Invalid safety code in safety v1")
                if (!resolved.hasValidUserIds()) {
                    return QrParsedPayload.Invalid("Safety v1 user ID failed format validation")
                }

                QrParsedPayload.Safety(
                    version = 1,
                    ownerUserId = resolved.ownerUserId,
                    ownerDeviceId = resolved.ownerDeviceId,
                    peerUserId = resolved.peerUserId,
                    peerDeviceId = resolved.peerDeviceId,
                    safetyCode = safetyCode
                )
            } else {
                QrParsedPayload.Invalid("Unrecognized safety payload segment count (${parts.size})")
            }
        } catch (t: Throwable) {
            QrParsedPayload.Invalid("Failed to parse safety payload: ${t.message}")
        }
    }

    private data class SafetyHeader(
        val ownerUserId: String,
        val ownerDeviceId: Int,
        val peerUserId: String,
        val peerDeviceId: Int,
    ) {
        fun hasValidUserIds(): Boolean =
            ownerUserId.matches(ID_REGEX) && peerUserId.matches(ID_REGEX)
    }

    private sealed interface SafetyHeaderResult {
        data class Valid(val header: SafetyHeader) : SafetyHeaderResult
        data class Invalid(val error: QrParsedPayload.Invalid) : SafetyHeaderResult
    }

    private fun parseSafetyHeader(parts: List<String>, offset: Int, versionLabel: String): SafetyHeaderResult {
        val ownerUserId = decodePart(parts[offset])
            ?: return SafetyHeaderResult.Invalid(QrParsedPayload.Invalid("Invalid owner user ID in safety $versionLabel"))
        val ownerDeviceId = parts[offset + 1].toIntOrNull()
            ?.takeIf { it in SignalProtocolConstants.MIN_DEVICE_ID..SignalProtocolConstants.MAX_DEVICE_ID }
            ?: return SafetyHeaderResult.Invalid(QrParsedPayload.Invalid("Invalid owner device ID in safety $versionLabel"))
        val peerUserId = decodePart(parts[offset + 2])
            ?: return SafetyHeaderResult.Invalid(QrParsedPayload.Invalid("Invalid peer user ID in safety $versionLabel"))
        val peerDeviceId = parts[offset + 3].toIntOrNull()
            ?.takeIf { it in SignalProtocolConstants.MIN_DEVICE_ID..SignalProtocolConstants.MAX_DEVICE_ID }
            ?: return SafetyHeaderResult.Invalid(QrParsedPayload.Invalid("Invalid peer device ID in safety $versionLabel"))
        return SafetyHeaderResult.Valid(SafetyHeader(ownerUserId, ownerDeviceId, peerUserId, peerDeviceId))
    }

    private fun decodePart(value: String): String? = runCatching {
        String(java.util.Base64.getUrlDecoder().decode(value), StandardCharsets.UTF_8)
    }.getOrNull()?.takeIf { it.isNotBlank() }
}
