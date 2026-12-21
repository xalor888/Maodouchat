package com.maodouchat.server.repository

import com.maodouchat.server.auth.OidcSecretCipher
import com.maodouchat.server.auth.oidcSanitizeRedirectTo
import com.maodouchat.server.auth.oidcSha256Hex
import com.maodouchat.server.db.OauthIdentities
import com.maodouchat.server.db.OidcExchangeCodes
import com.maodouchat.server.db.OidcLoginStates
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.serverTransaction
import com.maodouchat.server.model.UserResponse
import com.maodouchat.server.service.normalizedEmail
import com.maodouchat.server.service.toPrivateUser
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.jetbrains.exposed.exceptions.ExposedSQLException
import org.jetbrains.exposed.sql.ResultRow
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.lessEq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.neq
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.update
import java.security.MessageDigest

enum class OidcLoginMode(val stored: String) {
    LOGIN("login"),
    LINK("link");

    companion object {
        fun fromStored(value: String): OidcLoginMode? =
            entries.firstOrNull { it.stored == value.trim().lowercase() }
    }
}

data class ConsumedOidcState(
    val codeVerifier: String,
    val nonce: String,
    val mode: OidcLoginMode,
    val linkUserId: String?,
    val redirectTo: String?,
)

data class OidcIdentity(
    val provider: String,
    val subject: String,
    val userId: String,
    val email: String?,
    val createdAt: Long,
)

sealed interface BindIdentityResult {
    data object Ok : BindIdentityResult
    data object AlreadyBoundToOtherUser : BindIdentityResult
    data object UserAlreadyHasDifferentSubject : BindIdentityResult
    data object UserNotFound : BindIdentityResult
}

sealed interface UnlinkIdentityResult {
    data object Unlinked : UnlinkIdentityResult
    data object NotLinked : UnlinkIdentityResult
    data object LastLoginMethod : UnlinkIdentityResult
}

@Serializable
private data class EncryptedOidcStateSecrets(
    val codeVerifier: String,
    val nonce: String,
)

/**
 * OIDC state 与外部身份绑定仓储。
 *
 * - `oidc_login_states.state_hash` 仅存 SHA-256 hex；`nonce_hash` 仅存 `oidcSha256Hex(nonce)`；
 * - `oidc_login_states.code_verifier_enc` 通过 [OidcSecretCipher]（AES-256-GCM）加密存储
 *   `{codeVerifier, nonce}` JSON，保证明文 `code_verifier` 与 `nonce` 均不落盘，同时消费时可返回
 *   `nonce` 供 `OidcProviderClient.verifyIdToken` 校验，并用常量时间比对 `nonce_hash` 防止串改；
 * - 消费时通过事务内 `SELECT ... FOR UPDATE` + `DELETE` 保证单次原子消费；
 * - `oauth_identities` 仅存 `(provider, subject, user_id, email, created_at)`，不存 provider token。
 */
class OidcAuthRepository(
    private val cipher: OidcSecretCipher = OidcSecretCipher(),
) {
    /**
     * 写入一条 OIDC 登录/绑定临时状态。
     */
    suspend fun createLoginState(
        stateHash: String,
        codeVerifier: String,
        nonce: String,
        mode: OidcLoginMode,
        linkUserId: String? = null,
        redirectTo: String? = null,
        nowMs: Long = System.currentTimeMillis(),
        ttlMs: Long = DEFAULT_STATE_TTL_MS,
    ) {
        val normalizedStateHash = stateHash.trim().lowercase()
        require(SHA256_HEX_REGEX.matches(normalizedStateHash)) {
            "stateHash must be a 64-character hex SHA-256 digest."
        }
        require(codeVerifier.isNotBlank()) { "codeVerifier must not be blank." }
        require(nonce.isNotBlank()) { "nonce must not be blank." }
        require(ttlMs > 0L) { "ttlMs must be positive." }
        val normalizedLinkUserId = linkUserId?.trim()?.takeIf { it.isNotEmpty() }
        require(mode != OidcLoginMode.LINK || normalizedLinkUserId != null) {
            "linkUserId is required when mode is LINK."
        }
        require(normalizedLinkUserId == null || normalizedLinkUserId.length <= MAX_USER_ID_LENGTH) {
            "linkUserId exceeds $MAX_USER_ID_LENGTH characters."
        }
        val storedLinkUserId = if (mode == OidcLoginMode.LINK) normalizedLinkUserId else null
        val sanitizedRedirectTo = redirectTo?.let(::oidcSanitizeRedirectTo)
        val nonceHash = oidcSha256Hex(nonce)
        val encryptedSecrets = cipher.encrypt(
            stateJson.encodeToString(EncryptedOidcStateSecrets(codeVerifier = codeVerifier, nonce = nonce)),
        )
        val expiresAt = nowMs + ttlMs

        serverTransaction {
            OidcLoginStates.insert {
                it[OidcLoginStates.stateHash] = normalizedStateHash
                it[OidcLoginStates.codeVerifierEnc] = encryptedSecrets
                it[OidcLoginStates.nonceHash] = nonceHash
                it[OidcLoginStates.mode] = mode.stored
                it[OidcLoginStates.linkUserId] = storedLinkUserId
                it[OidcLoginStates.redirectTo] = sanitizedRedirectTo
                it[OidcLoginStates.createdAt] = nowMs
                it[OidcLoginStates.expiresAt] = expiresAt
            }
        }
    }

    /**
     * 原子消费一条 OIDC 登录/绑定临时状态。
     *
     * 不存在、已过期（顺手删除）、解密失败或 `nonce_hash` 不匹配时返回 `null`。
     * 并发调用同一 [stateHash] 时至多有一次返回非空。
     */
    suspend fun consumeLoginState(
        stateHash: String,
        nowMs: Long = System.currentTimeMillis(),
    ): ConsumedOidcState? {
        val normalizedStateHash = stateHash.trim().lowercase()
        if (!SHA256_HEX_REGEX.matches(normalizedStateHash)) return null
        return serverTransaction {
            val row = OidcLoginStates.selectAll()
                .where { OidcLoginStates.stateHash eq normalizedStateHash }
                .forUpdate()
                .firstOrNull()
                ?: return@serverTransaction null

            val deleted = OidcLoginStates.deleteWhere {
                OidcLoginStates.stateHash eq normalizedStateHash
            }
            if (deleted != 1) return@serverTransaction null

            if (row[OidcLoginStates.expiresAt] <= nowMs) {
                return@serverTransaction null
            }

            val mode = OidcLoginMode.fromStored(row[OidcLoginStates.mode])
                ?: return@serverTransaction null
            val decrypted = cipher.decrypt(row[OidcLoginStates.codeVerifierEnc])
                ?: return@serverTransaction null
            val secrets = try {
                stateJson.decodeFromString<EncryptedOidcStateSecrets>(decrypted)
            } catch (_: Exception) {
                return@serverTransaction null
            }
            if (secrets.codeVerifier.isBlank() || secrets.nonce.isBlank()) {
                return@serverTransaction null
            }
            val expectedNonceHash = row[OidcLoginStates.nonceHash]
            val actualNonceHash = oidcSha256Hex(secrets.nonce)
            if (!MessageDigest.isEqual(
                    expectedNonceHash.toByteArray(Charsets.UTF_8),
                    actualNonceHash.toByteArray(Charsets.UTF_8),
                )
            ) {
                return@serverTransaction null
            }

            ConsumedOidcState(
                codeVerifier = secrets.codeVerifier,
                nonce = secrets.nonce,
                mode = mode,
                linkUserId = row[OidcLoginStates.linkUserId],
                redirectTo = row[OidcLoginStates.redirectTo],
            )
        }
    }

    /** 清理已过期的 `oidc_login_states` 行，返回删除行数。 */
    suspend fun deleteExpiredLoginStates(nowMs: Long = System.currentTimeMillis()): Int =
        serverTransaction {
            OidcLoginStates.deleteWhere { OidcLoginStates.expiresAt lessEq nowMs }
        }

    /**
     * 写入一条一次性 OIDC callback exchange code（仅存 SHA-256 hex，默认 60 秒 TTL）。
     */
    suspend fun createExchangeCode(
        codeHash: String,
        userId: String,
        nowMs: Long = System.currentTimeMillis(),
        ttlMs: Long = DEFAULT_EXCHANGE_CODE_TTL_MS,
    ) {
        val normalizedCodeHash = codeHash.trim().lowercase()
        require(SHA256_HEX_REGEX.matches(normalizedCodeHash)) {
            "codeHash must be a 64-character hex SHA-256 digest."
        }
        val normUserId = userId.trim()
        require(normUserId.isNotEmpty() && normUserId.length <= MAX_USER_ID_LENGTH) {
            "userId must be 1..$MAX_USER_ID_LENGTH characters."
        }
        require(ttlMs > 0L) { "ttlMs must be positive." }
        val expiresAt = nowMs + ttlMs
        serverTransaction {
            OidcExchangeCodes.insert {
                it[OidcExchangeCodes.codeHash] = normalizedCodeHash
                it[OidcExchangeCodes.userId] = normUserId
                it[OidcExchangeCodes.createdAt] = nowMs
                it[OidcExchangeCodes.expiresAt] = expiresAt
            }
        }
    }

    /**
     * 原子单次消费一条 OIDC callback exchange code。
     *
     * 不存在或已过期（顺手删除）时返回 `null`。并发调用同一 [codeHash] 时至多有一次返回非空。
     */
    suspend fun consumeExchangeCode(
        codeHash: String,
        nowMs: Long = System.currentTimeMillis(),
    ): String? {
        val normalizedCodeHash = codeHash.trim().lowercase()
        if (!SHA256_HEX_REGEX.matches(normalizedCodeHash)) return null
        return serverTransaction {
            val row = OidcExchangeCodes.selectAll()
                .where { OidcExchangeCodes.codeHash eq normalizedCodeHash }
                .forUpdate()
                .firstOrNull()
                ?: return@serverTransaction null

            val deleted = OidcExchangeCodes.deleteWhere {
                OidcExchangeCodes.codeHash eq normalizedCodeHash
            }
            if (deleted != 1) return@serverTransaction null

            if (row[OidcExchangeCodes.expiresAt] <= nowMs) {
                return@serverTransaction null
            }

            row[OidcExchangeCodes.userId]
        }
    }

    /** 清理已过期的 `oidc_exchange_codes` 行，返回删除行数。 */
    suspend fun deleteExpiredExchangeCodes(nowMs: Long = System.currentTimeMillis()): Int =
        serverTransaction {
            OidcExchangeCodes.deleteWhere { OidcExchangeCodes.expiresAt lessEq nowMs }
        }

    /** 按 `(provider, subject)` 查询外部身份绑定。 */
    suspend fun findIdentity(provider: String, subject: String): OidcIdentity? {
        val normProvider = provider.trim()
        val normSubject = subject.trim()
        if (normProvider.isEmpty() || normSubject.isEmpty()) return null
        return serverTransaction {
            OauthIdentities.selectAll()
                .where {
                    (OauthIdentities.provider eq normProvider) and
                        (OauthIdentities.subject eq normSubject)
                }
                .firstOrNull()
                ?.toOidcIdentity()
        }
    }

    /** 列出指定用户已绑定的全部外部身份。 */
    suspend fun listIdentities(userId: String): List<OidcIdentity> {
        val normUserId = userId.trim()
        if (normUserId.isEmpty()) return emptyList()
        return serverTransaction {
            OauthIdentities.selectAll()
                .where { OauthIdentities.userId eq normUserId }
                .map { it.toOidcIdentity() }
        }
    }

    /**
     * 在事务内将 `(provider, subject)` 绑定到未注销的本地用户 [userId]。
     *
     * 同一 `(provider, subject)` 重复绑定到同一用户时幂等返回 [BindIdentityResult.Ok]
     * （若传入非空新邮箱则同步更新）。
     */
    suspend fun bindIdentity(
        provider: String,
        subject: String,
        userId: String,
        email: String? = null,
        nowMs: Long = System.currentTimeMillis(),
    ): BindIdentityResult {
        val normProvider = provider.trim()
        val normSubject = subject.trim()
        val normUserId = userId.trim()
        val normEmail = email?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        require(normProvider.isNotEmpty() && normProvider.length <= MAX_PROVIDER_LENGTH) {
            "provider must be 1..$MAX_PROVIDER_LENGTH characters."
        }
        require(normSubject.isNotEmpty() && normSubject.length <= MAX_SUBJECT_LENGTH) {
            "subject must be 1..$MAX_SUBJECT_LENGTH characters."
        }
        require(normUserId.isNotEmpty() && normUserId.length <= MAX_USER_ID_LENGTH) {
            "userId must be 1..$MAX_USER_ID_LENGTH characters."
        }
        require(normEmail == null || normEmail.length <= MAX_EMAIL_LENGTH) {
            "email exceeds $MAX_EMAIL_LENGTH characters."
        }

        return try {
            serverTransaction {
                val userExists = Users.select(Users.id)
                    .where { (Users.id eq normUserId) and Users.deletedAt.isNull() }
                    .forUpdate()
                    .firstOrNull() != null
                if (!userExists) return@serverTransaction BindIdentityResult.UserNotFound

                val existingBySubject = OauthIdentities.selectAll()
                    .where {
                        (OauthIdentities.provider eq normProvider) and
                            (OauthIdentities.subject eq normSubject)
                    }
                    .forUpdate()
                    .firstOrNull()
                if (existingBySubject != null) {
                    if (existingBySubject[OauthIdentities.userId] != normUserId) {
                        return@serverTransaction BindIdentityResult.AlreadyBoundToOtherUser
                    }
                    if (normEmail != null && existingBySubject[OauthIdentities.email] != normEmail) {
                        OauthIdentities.update(
                            where = {
                                (OauthIdentities.provider eq normProvider) and
                                    (OauthIdentities.subject eq normSubject)
                            },
                        ) {
                            it[OauthIdentities.email] = normEmail
                        }
                    }
                    return@serverTransaction BindIdentityResult.Ok
                }

                val existingByUser = OauthIdentities.selectAll()
                    .where {
                        (OauthIdentities.provider eq normProvider) and
                            (OauthIdentities.userId eq normUserId)
                    }
                    .forUpdate()
                    .firstOrNull()
                if (existingByUser != null && existingByUser[OauthIdentities.subject] != normSubject) {
                    return@serverTransaction BindIdentityResult.UserAlreadyHasDifferentSubject
                }

                OauthIdentities.insert {
                    it[OauthIdentities.provider] = normProvider
                    it[OauthIdentities.subject] = normSubject
                    it[OauthIdentities.userId] = normUserId
                    it[OauthIdentities.email] = normEmail
                    it[OauthIdentities.createdAt] = nowMs
                }
                BindIdentityResult.Ok
            }
        } catch (e: ExposedSQLException) {
            // 跨用户并发绑定同一 (provider, subject) 时，在新事务中复核冲突原因，避免污染 PG 事务状态。
            serverTransaction {
                val existingBySubject = OauthIdentities.selectAll()
                    .where {
                        (OauthIdentities.provider eq normProvider) and
                            (OauthIdentities.subject eq normSubject)
                    }
                    .firstOrNull()
                if (existingBySubject != null) {
                    return@serverTransaction if (existingBySubject[OauthIdentities.userId] == normUserId) {
                        BindIdentityResult.Ok
                    } else {
                        BindIdentityResult.AlreadyBoundToOtherUser
                    }
                }
                val existingByUser = OauthIdentities.selectAll()
                    .where {
                        (OauthIdentities.provider eq normProvider) and
                            (OauthIdentities.userId eq normUserId)
                    }
                    .firstOrNull()
                if (existingByUser != null && existingByUser[OauthIdentities.subject] != normSubject) {
                    return@serverTransaction BindIdentityResult.UserAlreadyHasDifferentSubject
                }
                throw e
            }
        }
    }

    /** 解绑指定用户在 [provider] 下的外部身份，存在并删除时返回 `true`。 */
    suspend fun unlinkIdentity(provider: String, userId: String): Boolean {
        val normProvider = provider.trim()
        val normUserId = userId.trim()
        if (normProvider.isEmpty() || normUserId.isEmpty()) return false
        return serverTransaction {
            OauthIdentities.deleteWhere {
                (OauthIdentities.provider eq normProvider) and
                    (OauthIdentities.userId eq normUserId)
            } > 0
        }
    }

    /**
     * 带防锁死校验的原子解绑：若账号无可用密码且无其他已绑定外部身份，则拒绝解绑。
     */
    suspend fun unlinkIdentitySafely(provider: String, userId: String): UnlinkIdentityResult {
        val normProvider = provider.trim()
        val normUserId = userId.trim()
        if (normProvider.isEmpty() || normUserId.isEmpty()) return UnlinkIdentityResult.NotLinked
        return serverTransaction {
            val userRow = Users.select(Users.id, Users.passwordHash, Users.deletedAt)
                .where { Users.id eq normUserId }
                .forUpdate()
                .firstOrNull()
            val existing = OauthIdentities.select(OauthIdentities.provider, OauthIdentities.subject)
                .where {
                    (OauthIdentities.provider eq normProvider) and
                        (OauthIdentities.userId eq normUserId)
                }
                .forUpdate()
                .firstOrNull()
                ?: return@serverTransaction UnlinkIdentityResult.NotLinked

            if (userRow != null && userRow[Users.deletedAt] == null) {
                val passwordHash = userRow[Users.passwordHash].trim()
                val hasUsablePassword = passwordHash.isNotEmpty() && passwordHash != "!"
                if (!hasUsablePassword) {
                    val hasOtherIdentity = OauthIdentities.select(OauthIdentities.provider)
                        .where {
                            (OauthIdentities.userId eq normUserId) and
                                (OauthIdentities.provider neq normProvider)
                        }
                        .firstOrNull() != null
                    if (!hasOtherIdentity) {
                        return@serverTransaction UnlinkIdentityResult.LastLoginMethod
                    }
                }
            }

            val deleted = OauthIdentities.deleteWhere {
                (OauthIdentities.provider eq existing[OauthIdentities.provider]) and
                    (OauthIdentities.subject eq existing[OauthIdentities.subject])
            }
            if (deleted > 0) UnlinkIdentityResult.Unlinked else UnlinkIdentityResult.NotLinked
        }
    }

    /** 按已验证邮箱查询未注销用户（调用方须先校验 ID Token 中 `email_verified == true`）。 */
    suspend fun findUserByVerifiedEmail(email: String): UserResponse? {
        val normalized = email.normalizedEmail()
        if (normalized.isEmpty()) return null
        return serverTransaction {
            Users.selectAll()
                .where { (Users.email eq normalized) and Users.deletedAt.isNull() }
                .firstOrNull()
                ?.toPrivateUser()
        }
    }

    private fun ResultRow.toOidcIdentity(): OidcIdentity = OidcIdentity(
        provider = this[OauthIdentities.provider],
        subject = this[OauthIdentities.subject],
        userId = this[OauthIdentities.userId],
        email = this[OauthIdentities.email],
        createdAt = this[OauthIdentities.createdAt],
    )

    companion object {
        const val DEFAULT_STATE_TTL_MS = 600_000L
        const val DEFAULT_EXCHANGE_CODE_TTL_MS = 60_000L
        private const val MAX_PROVIDER_LENGTH = 64
        private const val MAX_SUBJECT_LENGTH = 255
        private const val MAX_USER_ID_LENGTH = 50
        private const val MAX_EMAIL_LENGTH = 255
        private val SHA256_HEX_REGEX = Regex("^[0-9a-f]{64}$")
        private val stateJson = Json { ignoreUnknownKeys = false }
    }
}
