package com.maodouchat.server.db

import org.jetbrains.exposed.sql.Table

/** OIDC 授权码 + PKCE 登录/绑定临时状态（10 分钟 TTL，回调时原子单次消费）。 */
object OidcLoginStates : Table("oidc_login_states") {
    val stateHash = varchar("state_hash", 64)
    val codeVerifierEnc = text("code_verifier_enc")
    val nonceHash = varchar("nonce_hash", 64)
    val mode = varchar("mode", 16)
    val linkUserId = varchar("link_user_id", 50).nullable()
    val redirectTo = varchar("redirect_to", 512).nullable()
    val createdAt = long("created_at")
    val expiresAt = long("expires_at")
    override val primaryKey = PrimaryKey(stateHash, name = "pk_oidc_login_states")

    init {
        index("idx_oidc_login_states_expires_at", false, expiresAt)
    }
}

/** 外部 OIDC Provider 身份与本地用户绑定关系（不存 provider access/refresh token）。 */
object OauthIdentities : Table("oauth_identities") {
    val provider = varchar("provider", 64)
    val subject = varchar("subject", 255)
    val userId = varchar("user_id", 50)
    val email = varchar("email", 255).nullable()
    val createdAt = long("created_at")
    override val primaryKey = PrimaryKey(provider, subject, name = "pk_oauth_identities")

    init {
        uniqueIndex("uq_oauth_identities_provider_user", provider, userId)
        index("idx_oauth_identities_user_id", false, userId)
    }
}

/** OIDC 回调签发的一次性短码（60 秒 TTL，供客户端换取 access/refresh，避免 token 暴露在 URL）。 */
object OidcExchangeCodes : Table("oidc_exchange_codes") {
    val codeHash = varchar("code_hash", 64)
    val userId = varchar("user_id", 50)
    val createdAt = long("created_at")
    val expiresAt = long("expires_at")
    override val primaryKey = PrimaryKey(codeHash, name = "pk_oidc_exchange_codes")

    init {
        index("idx_oidc_exchange_codes_expires_at", false, expiresAt)
    }
}
