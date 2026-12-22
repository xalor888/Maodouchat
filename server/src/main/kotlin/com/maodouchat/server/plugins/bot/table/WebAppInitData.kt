package com.maodouchat.server.plugins

import com.maodouchat.server.config.ServerConfig
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Bot WebApp `initData` 签发与校验纯函数模块（无 DB 状态、无新增配置项）。
 *
 * ## 线缆格式
 * ```
 * <payloadB64>.<sigB64>
 * ```
 * - `payloadB64`：紧凑 JSON `{"botId":"...","userId":"...","chatId":"..."?,"iat":<ms>,"exp":<ms>,"nonce":"..."}`
 *   的无填充 base64url（RFC 4648 §5，字符集 `[A-Za-z0-9_-]`，且强制规范编码）。
 * - `sigB64`：`HMAC-SHA256(key = jwtSecret, data = "webapp-init:" + payloadB64)` 的无填充 base64url。
 * - 默认 TTL：[DEFAULT_TTL_MS]（10 分钟 / 600,000 ms）。
 *
 * ## 密钥复用与域分离
 * - 直接复用现有 [ServerConfig.jwtSecret]，**不**新增环境变量或配置项。
 * - 签名前缀 [SIGNATURE_DOMAIN_PREFIX]（`"webapp-init:"`）提供域分离，确保同一把主密钥签出的
 *   WebApp `initData` 无法与原生 JWT（`<header>.<payload>`）混淆或相互冒充。
 * - 验签采用 [MessageDigest.isEqual] 常量时间比较，避免时序侧信道。
 *
 * ## 与 Telegram WebApp `initData` 的差异（**不兼容**）
 * 1. Telegram 采用按键名字母序排列的 query-string（`auth_date=...&query_id=...&user=...&hash=...`），
 *    并用 `HMAC-SHA256(key = HMAC-SHA256("WebAppData", bot_token), data = data_check_string)` 验签；
 *    bot 后端凭明文 `bot_token` 可在本地离线校验。
 * 2. 本服务端**不存储明文 bot token**（仅保存哈希），无法计算 `HMAC("WebAppData", bot_token)`。
 * 3. 因此本项目由平台服务端以 `jwtSecret`（带域分离前缀）签发紧凑 JSON + HMAC token；
 *    bot 后端必须携带自己的 bot token 调用 `POST /api/bot/verifyWebAppInitData` 由服务端校验身份与签名，
 *    不能套用 Telegram 客户端/后端的本地验签算法。
 *
 * ## 最小闭环边界
 * - 载荷已携带随机 128-bit `nonce`，但当前最小闭环不落盘防重放集合（重放仅受 10 分钟 TTL 约束）。
 * - 若轮换 `JWT_SECRET`，在途未过期的 `initData` 会同步失效。
 */
internal object WebAppInitData {
    /** 默认签发有效期：10 分钟。 */
    const val DEFAULT_TTL_MS: Long = 10L * 60L * 1000L

    /** HMAC 域分离前缀：避免与直接对 JWT signing input 做 HMAC 的结果混淆。 */
    const val SIGNATURE_DOMAIN_PREFIX: String = "webapp-init:"

    private const val HMAC_ALGORITHM = "HmacSHA256"
    private const val NONCE_BYTES = 16
    private const val MAX_INIT_DATA_CHARS = 4096

    private val BASE64URL_UNPADDED_REGEX = Regex("^[A-Za-z0-9_-]+$")
    private val ALLOWED_PAYLOAD_KEYS = setOf("botId", "userId", "chatId", "iat", "exp", "nonce")
    private val secureRandom = SecureRandom()
    private val urlEncoder: Base64.Encoder = Base64.getUrlEncoder().withoutPadding()
    private val urlDecoder: Base64.Decoder = Base64.getUrlDecoder()
    private val strictJson = Json { isLenient = false }

    @Volatile
    private var defaultClock: () -> Long = System::currentTimeMillis

    internal fun setClockForTest(clock: () -> Long) {
        defaultClock = clock
    }

    internal fun resetClockForTest() {
        defaultClock = System::currentTimeMillis
    }

    data class Payload(
        val botId: String,
        val userId: String,
        val chatId: String? = null,
        val iat: Long,
        val exp: Long,
        val nonce: String,
    )

    data class Issued(
        val initData: String,
        val payload: Payload,
    )

    sealed class VerifyResult {
        data class Valid(val payload: Payload) : VerifyResult()
        data object Invalid : VerifyResult()
        data object Expired : VerifyResult()
        data object BotMismatch : VerifyResult()
    }

    /**
     * 签发一条 WebApp `initData`。
     *
     * @throws IllegalStateException 当签名密钥为空时抛出。
     * @throws IllegalArgumentException 当 [botId]、[userId]、非空 [chatId]、[nonce] 为空白或 [ttlMs] <= 0 时抛出。
     */
    fun issue(
        botId: String,
        userId: String,
        chatId: String? = null,
        ttlMs: Long = DEFAULT_TTL_MS,
        nowMs: Long = defaultClock(),
        secret: String = ServerConfig.jwtSecret,
        nonce: String = generateNonce(),
    ): Issued {
        check(secret.isNotBlank()) { "JWT_SECRET must not be blank for WebApp initData signing." }
        require(botId.isNotBlank()) { "botId must not be blank" }
        require(userId.isNotBlank()) { "userId must not be blank" }
        require(chatId == null || chatId.isNotBlank()) { "chatId must not be blank when provided" }
        require(nonce.isNotBlank()) { "nonce must not be blank" }
        require(ttlMs > 0L) { "ttlMs must be positive" }
        require(nowMs >= 0L) { "nowMs must be non-negative" }

        val expiresAt = Math.addExact(nowMs, ttlMs)
        val payload = Payload(
            botId = botId,
            userId = userId,
            chatId = chatId,
            iat = nowMs,
            exp = expiresAt,
            nonce = nonce,
        )
        val payloadJson = buildJsonObject {
            put("botId", payload.botId)
            put("userId", payload.userId)
            if (payload.chatId != null) {
                put("chatId", payload.chatId)
            }
            put("iat", payload.iat)
            put("exp", payload.exp)
            put("nonce", payload.nonce)
        }.toString()

        val payloadB64 = urlEncoder.encodeToString(payloadJson.toByteArray(Charsets.UTF_8))
        val sigB64 = urlEncoder.encodeToString(signPayload(payloadB64, secret))
        return Issued(
            initData = "$payloadB64.$sigB64",
            payload = payload,
        )
    }

    /**
     * 校验一条 WebApp `initData`。
     *
     * 校验顺序：
     * 1. 非空密钥与长度上限；
     * 2. 精确两段 `<payloadB64>.<sigB64>`，且两段均为规范无填充 base64url；
     * 3. 常量时间比较 HMAC-SHA256 签名；
     * 4. 严格 UTF-8 与 JSON 载荷字段校验；
     * 5. 过期校验（`nowMs >= exp` → [VerifyResult.Expired]）；
     * 6. 若传入 [expectedBotId]，校验 `payload.botId == expectedBotId`（不匹配 → [VerifyResult.BotMismatch]）。
     */
    fun verify(
        initData: String,
        expectedBotId: String? = null,
        nowMs: Long = defaultClock(),
        secret: String = ServerConfig.jwtSecret,
    ): VerifyResult {
        if (secret.isBlank() || initData.isEmpty() || initData.length > MAX_INIT_DATA_CHARS) {
            return VerifyResult.Invalid
        }
        val dotIndex = initData.indexOf('.')
        if (dotIndex <= 0 || dotIndex >= initData.length - 1 || initData.indexOf('.', dotIndex + 1) != -1) {
            return VerifyResult.Invalid
        }
        val payloadB64 = initData.substring(0, dotIndex)
        val sigB64 = initData.substring(dotIndex + 1)

        val payloadBytes = decodeStrictBase64Url(payloadB64) ?: return VerifyResult.Invalid
        val actualSig = decodeStrictBase64Url(sigB64) ?: return VerifyResult.Invalid
        val expectedSig = signPayload(payloadB64, secret)
        if (!MessageDigest.isEqual(expectedSig, actualSig)) {
            return VerifyResult.Invalid
        }

        val payload = parsePayload(payloadBytes) ?: return VerifyResult.Invalid
        if (nowMs >= payload.exp) {
            return VerifyResult.Expired
        }
        if (expectedBotId != null && payload.botId != expectedBotId) {
            return VerifyResult.BotMismatch
        }
        return VerifyResult.Valid(payload)
    }

    private fun signPayload(payloadB64: String, secret: String): ByteArray {
        val mac = Mac.getInstance(HMAC_ALGORITHM)
        mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), HMAC_ALGORITHM))
        return mac.doFinal((SIGNATURE_DOMAIN_PREFIX + payloadB64).toByteArray(Charsets.UTF_8))
    }

    private fun generateNonce(): String {
        val bytes = ByteArray(NONCE_BYTES)
        secureRandom.nextBytes(bytes)
        return urlEncoder.encodeToString(bytes)
    }

    private fun decodeStrictBase64Url(encoded: String): ByteArray? {
        if (encoded.isEmpty() || !BASE64URL_UNPADDED_REGEX.matches(encoded)) {
            return null
        }
        val decoded = try {
            urlDecoder.decode(encoded)
        } catch (_: IllegalArgumentException) {
            return null
        }
        // 往返重编码校验：拒绝末尾未使用 bit 位非零的非规范 base64url 字符串。
        return if (urlEncoder.encodeToString(decoded) == encoded) decoded else null
    }

    private fun decodeStrictUtf8(bytes: ByteArray): String? = try {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    } catch (_: CharacterCodingException) {
        null
    }

    private fun parsePayload(bytes: ByteArray): Payload? {
        val text = decodeStrictUtf8(bytes) ?: return null
        val obj = try {
            strictJson.parseToJsonElement(text) as? JsonObject
        } catch (_: Exception) {
            return null
        } ?: return null

        if (!ALLOWED_PAYLOAD_KEYS.containsAll(obj.keys)) {
            return null
        }

        val botId = obj.requiredNonBlankString("botId") ?: return null
        val userId = obj.requiredNonBlankString("userId") ?: return null
        val chatId = when (val elem = obj["chatId"]) {
            null, is JsonNull -> null
            is JsonPrimitive -> if (elem.isString && elem.content.isNotBlank()) elem.content else return null
            else -> return null
        }
        val iat = obj.requiredLong("iat") ?: return null
        val exp = obj.requiredLong("exp") ?: return null
        val nonce = obj.requiredNonBlankString("nonce") ?: return null
        if (iat < 0L || exp <= iat) {
            return null
        }
        return Payload(
            botId = botId,
            userId = userId,
            chatId = chatId,
            iat = iat,
            exp = exp,
            nonce = nonce,
        )
    }

    private fun JsonObject.requiredNonBlankString(key: String): String? {
        val prim = this[key] as? JsonPrimitive ?: return null
        return if (prim.isString && prim.content.isNotBlank()) prim.content else null
    }

    private fun JsonObject.requiredLong(key: String): Long? {
        val prim = this[key] as? JsonPrimitive ?: return null
        return if (!prim.isString) prim.longOrNull else null
    }
}
