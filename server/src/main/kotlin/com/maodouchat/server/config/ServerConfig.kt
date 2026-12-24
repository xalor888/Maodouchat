package com.maodouchat.server.config

import org.slf4j.LoggerFactory

internal fun normalizeHttpScheme(value: String): String {
    val trimmed = value.trim().trimEnd('/')
    val schemeEnd = trimmed.indexOf("://")
    if (schemeEnd <= 0) return trimmed
    return trimmed.substring(0, schemeEnd).lowercase() + trimmed.substring(schemeEnd)
}

internal fun normalizeRedirectUri(value: String): String {
    val trimmed = value.trim()
    val schemeEnd = trimmed.indexOf("://")
    if (schemeEnd <= 0) return trimmed
    return trimmed.substring(0, schemeEnd).lowercase() + trimmed.substring(schemeEnd)
}

private fun parseAbsoluteUri(raw: String, envName: String): java.net.URI =
    try {
        java.net.URI(raw)
    } catch (e: Exception) {
        throw IllegalArgumentException("$envName must be a valid URI.", e)
    }

internal fun validateOidcConfig(
    enabled: Boolean,
    issuer: String,
    clientId: String,
    clientSecret: String,
    redirectUri: String,
    baseUrl: String,
    isProduction: Boolean,
) {
    if (!enabled) return

    val normalizedIssuer = normalizeHttpScheme(issuer)
    require(normalizedIssuer.isNotBlank()) { "OIDC_ISSUER must not be blank when OIDC_ENABLED=true." }
    require(normalizedIssuer.startsWith("https://")) { "OIDC_ISSUER must use https://." }
    val issuerUri = parseAbsoluteUri(normalizedIssuer, "OIDC_ISSUER")
    require(!issuerUri.host.isNullOrBlank()) { "OIDC_ISSUER must include a valid host." }
    require(issuerUri.rawUserInfo == null) { "OIDC_ISSUER must not contain userinfo." }
    require(issuerUri.rawQuery == null && issuerUri.rawFragment == null) {
        "OIDC_ISSUER must not contain query or fragment components."
    }

    require(clientId.isNotBlank()) { "OIDC_CLIENT_ID must not be blank when OIDC_ENABLED=true." }
    require(clientSecret.isNotBlank()) { "OIDC_CLIENT_SECRET must not be blank when OIDC_ENABLED=true." }

    val actualRedirect = normalizeRedirectUri(redirectUri)
    require(actualRedirect.isNotBlank()) { "OIDC_REDIRECT_URI must not be blank when OIDC_ENABLED=true." }
    val redirectParsed = parseAbsoluteUri(actualRedirect, "OIDC_REDIRECT_URI")
    require(!redirectParsed.host.isNullOrBlank()) { "OIDC_REDIRECT_URI must include a valid host." }
    require(redirectParsed.rawUserInfo == null) { "OIDC_REDIRECT_URI must not contain userinfo." }
    require(redirectParsed.rawQuery == null && redirectParsed.rawFragment == null) {
        "OIDC_REDIRECT_URI must not contain query or fragment components."
    }

    val isLoopbackHttp = !isProduction &&
        redirectParsed.scheme.equals("http", ignoreCase = true) &&
        (redirectParsed.host.equals("localhost", ignoreCase = true) ||
            redirectParsed.host == "127.0.0.1" ||
            redirectParsed.host == "::1" ||
            redirectParsed.host == "[::1]")
    require(redirectParsed.scheme.equals("https", ignoreCase = true) || isLoopbackHttp) {
        "OIDC_REDIRECT_URI must use https:// (http:// is allowed only for loopback in non-production)."
    }

    val expectedRedirect = "${normalizeHttpScheme(baseUrl)}${ServerConfig.OIDC_CALLBACK_PATH}"
    require(actualRedirect == expectedRedirect) {
        "OIDC_REDIRECT_URI must equal $expectedRedirect."
    }
}

/**
 * 生产环境数据库 URL 校验（纯函数，便于单测直接覆盖生产分支）。
 *
 * - `jdbc:h2:mem:` 任何档位都不允许。
 * - `jdbc:h2:file:` 仅在 `SERVER_PROFILE=lite` 且显式设置 `LITE_EMBEDDED_H2=true` 时放行。
 * - 其余（如 `jdbc:postgresql:`）放行。
 *
 * 返回 true 表示本次放行了 lite 嵌入式 H2 文件库（调用方应打印单实例限制 WARN 日志）。
 */
internal fun validateProductionDatabase(
    serverProfile: String,
    liteEmbeddedH2: Boolean,
    databaseUrl: String,
): Boolean {
    val normalizedProfile = serverProfile.trim().lowercase()
    val normalizedUrl = databaseUrl.trim().lowercase()
    require(!normalizedUrl.startsWith("jdbc:h2:mem:")) {
        "Production DATABASE_URL must be persistent; in-memory H2 is not allowed."
    }
    if (normalizedUrl.startsWith("jdbc:h2:file:")) {
        require(normalizedProfile == "lite" && liteEmbeddedH2) {
            "Production DATABASE_URL should use PostgreSQL, not file-based H2."
        }
        return true
    }
    return false
}

/**
 * 服务端运行配置。
 *
 * 生产环境请通过环境变量覆盖默认值，尤其是 JWT_SECRET、BASE_URL、DATABASE_URL。
 */
object ServerConfig {
    private val logger = LoggerFactory.getLogger(ServerConfig::class.java)

    val appEnv: String = env("APP_ENV", "development").lowercase()
    val isProduction: Boolean = appEnv == "production" || appEnv == "prod"

    /**
     * 是否启用**联邦入站接收**（B1 接线开关，默认 **false**）。
     *
     * 默认关闭是刻意的安全默认：关闭时 `POST /ap/channels/{u}/inbox` 返回 **501**，
     * 既不假装接收、也不泄露频道是否存在。只有显式设置 `FEDERATION_INBOUND_ENABLED=true`
     * 才会装配入站处理器与出站投递循环。
     */
    val federationInboundEnabled: Boolean get() =
        env("FEDERATION_INBOUND_ENABLED", "false").trim().lowercase() in setOf("1", "true", "yes", "on")

    /** 注册邮箱域名黑名单（一次性/垃圾邮箱域名，逗号分隔；空 = 不拦截）。 */
    val emailDomainBlocklist: Set<String> get() =
        env("EMAIL_DOMAIN_BLOCKLIST", "")
            .split(',')
            .map { it.trim().lowercase().removePrefix("@") }
            .filter { it.isNotBlank() }
            .toSet()

    /**
     * 宽松校验模式（仅生产环境有意义）：适用于自托管 / 小规模私人部署。
     * 开启后 SMTP 与 TURN 不再强制，无 SMTP 时验证码走日志（需 DEV_LOG_CODES=true），
     * 无 TURN 时通话降级为仅 STUN。JWT_SECRET / HTTPS BASE_URL / 持久化数据库等
     * 核心安全校验仍然强制，不会因此弱化。
     */
    val relaxedVerification: Boolean get() =
        env("RELAXED_VERIFICATION", "false").toBooleanStrictOrNull() ?: false

    val host: String = env("HOST", "0.0.0.0")
    val port: Int = env("PORT", "8080").toIntOrNull() ?: 8080

    val baseUrl: String = normalizeHttpScheme(env("BASE_URL", "http://localhost:$port"))

    val databaseUrl: String get() = env("DATABASE_URL", "jdbc:h2:mem:maodouchat;DB_CLOSE_DELAY=-1")
    val databaseDriver: String get() = env("DATABASE_DRIVER", "org.h2.Driver")
    val databaseUser: String get() = env("DATABASE_USER", "sa")
    val databasePassword: String get() = env("DATABASE_PASSWORD", "")
    /** HikariCP 连接池大小（默认 CPU*2+1，上限 64）。 */
    val databasePoolSize: Int get() =
        env("DATABASE_POOL_SIZE", "${(Runtime.getRuntime().availableProcessors() * 2 + 1).coerceAtMost(64)}")
            .toIntOrNull()?.coerceIn(2, 128) ?: (Runtime.getRuntime().availableProcessors() * 2 + 1).coerceAtMost(64)

    /**
     * 跨节点实时 fanout 的 Redis URL（如 `redis://redis:6379/0`）。
     * 空 = 单进程 [com.maodouchat.server.plugins.LocalRealtimeBus]，不建立 Redis 连接。
     */
    val redisUrl: String get() = env("REDIS_URL", "").trim()
    /** Redis pub/sub 频道；多节点必须一致。默认 `maodouchat:realtime`。 */
    val redisChannel: String get() = env("REDIS_CHANNEL", DEFAULT_REDIS_REALTIME_CHANNEL).trim()
        .ifBlank { DEFAULT_REDIS_REALTIME_CHANNEL }

    /**
     * 存储根目录。
     *
     * 用 getter 而不是 `val`：[env] 优先读环境变量、其次读系统属性，而**系统属性正是
     * 测试覆盖配置的入口**（见 Application.kt 的说明）。写成 `val` 的话，值在
     * ServerConfig 对象初始化那一刻就被焊死，之后 `System.setProperty("STORAGE_DIR", ...)`
     * 静默失效，同一 JVM 里没法让不同用例指向不同的存储根（例如「软链路径」与
     * 「普通路径」两种前缀校验场景）。本对象里其余可运行时调整的配置项也都是 getter。
     */
    val storageDir: String get() = env("STORAGE_DIR", "./uploads")
    /**
     * GitHub Actions 把 Release APK 推到本机的 Bearer token（≥16 字符）。
     * 空 = 关闭 PUT /api/internal/app-update。
     */
    val updateDeployToken: String get() = env("UPDATE_DEPLOY_TOKEN", "")

    /**
     * 运维指标令牌（G328c）。空 = `/health/metrics` 关闭（404）。
     *
     * 为什么改成默认关闭：审计点名的「未认证运维指标」，该端点无需任何凭据就返回
     * JVM 堆/运行时长、限流器的 allowed/rejected/maxBuckets/maxPerMinute（等于把全局
     * 预算告诉对方，便于贴着阈值刷）、每个缓存的 size/maxSize/ttl/hits/misses，
     * 以及在线用户数。这些都不该对匿名者开放。
     *
     * 管理后台另有权限化的观测端点（`AdminObservabilityRouting`），所以关闭公开面
     * 不会让运维失去手段；需要给外部监控（Prometheus 之类）留口时，设一个强随机值即可。
     */
    val metricsToken: String get() = env("METRICS_TOKEN", "")
    /** Trust proxy-supplied client IP headers only when the Ktor port is isolated behind a known proxy. */
    /**
      * 是否信任 `X-Real-IP` / `X-Forwarded-For`。
      *
      * **用 `by lazy` 而不是 `get()`**：它由 [com.maodouchat.server.plugins.remoteHost] 在**每个
      * 受 IP 限流的请求**上读一次，而 `env()` 每次都要走 `System.getenv` +
      * `System.getProperty`——后者是 `Properties`（继承 `Hashtable`）上的 **synchronized** 查找，
      * 多事件循环线程下会产生全局锁竞争。部署期常量没必要按请求重算。
      *
      * 保留 `by lazy` 而非直接 `= env(...)`：类初始化时不读环境，测试仍能在首次访问前用系统属性覆盖。
      */
     val trustProxyHeaders: Boolean by lazy {
         env("TRUST_PROXY_HEADERS", "false").toBooleanStrictOrNull() ?: false
     }

    /** Maximum allowed size for Base64 avatar/post image uploads (in characters). ~2 MB decoded. */
    val maxBase64ImageChars: Int get() = env("MAX_BASE64_IMAGE_CHARS", "2800000").toIntOrNull()?.coerceIn(100_000, 10_000_000) ?: 2_800_000
    /** Maximum allowed decoded image bytes. */
    val maxImageBytes: Int get() = env("MAX_IMAGE_BYTES", "2097152").toIntOrNull()?.coerceIn(100_000, 10_485_760) ?: 2 * 1024 * 1024
    /** Maximum image dimension in pixels (width or height). */
    val maxImageDimension: Int get() = env("MAX_IMAGE_DIMENSION", "4096").toIntOrNull()?.coerceIn(256, 8192) ?: 4096
    /** Maximum encrypted attachment size per object (100 MB default). */
    val maxAttachmentBytes: Long get() = env("MAX_ATTACHMENT_BYTES", "104857600").toLongOrNull()?.coerceIn(1_048_576L, 524_288_000L) ?: 104_857_600L
    /** Per-user storage quota in bytes (20 GB default, env-tunable between 1 GB and 1 TB). */
    val userStorageQuotaBytes: Long get() = env("USER_STORAGE_QUOTA_BYTES", "21474836480").toLongOrNull()?.coerceIn(1_073_741_824L, 1_099_511_627_776L) ?: 21_474_836_480L
    /**
     * `user_events` 统一同步事件日志保留天数（默认 30 天，clamp 到 1..365）。
     *
     * 安全护栏：保留窗口应显著大于客户端正常离线时长；若设备 `user_sync_points` 对应的
     * 早期事件已被清理，下次 `since=pts` 拉取会跳过已清理区间（E2EE 密文仍由设备信箱独立投递）。
     * 非法数值回退至默认值 [DEFAULT_USER_EVENT_RETENTION_DAYS]，越界值收敛到
     * [MIN_USER_EVENT_RETENTION_DAYS]..[MAX_USER_EVENT_RETENTION_DAYS]。
     */
    val userEventRetentionDays: Int get() =
        env("USER_EVENT_RETENTION_DAYS", DEFAULT_USER_EVENT_RETENTION_DAYS.toString())
            .toIntOrNull()
            ?.coerceIn(MIN_USER_EVENT_RETENTION_DAYS, MAX_USER_EVENT_RETENTION_DAYS)
            ?: DEFAULT_USER_EVENT_RETENTION_DAYS

    /**
     * Global API rate limit: requests per minute per IP for UNAUTHENTICATED requests only.
     * Authenticated requests use [authenticatedRateLimitPerMinute] keyed by user id instead,
     * so several real users behind one NAT IP can never exhaust each other's budget.
     */
    val globalRateLimitPerMinute: Int get() = env("GLOBAL_RATE_LIMIT_PER_MINUTE", "1200").toIntOrNull()?.coerceIn(30, 60_000) ?: 1200
    /**
     * Per-user rate limit: requests per minute for authenticated requests.
     * Normal client bursts (chat list + per-chat sync + prekey bundles for every group member)
     * easily reach several hundred requests in a minute, so the budget must be generous.
     */
    val authenticatedRateLimitPerMinute: Int get() = env("USER_RATE_LIMIT_PER_MINUTE", "4000").toIntOrNull()?.coerceIn(120, 120_000) ?: 4000
    /** Login/register rate limit: attempts per minute per IP. */
    val authRateLimitPerMinute: Int get() = env("AUTH_RATE_LIMIT_PER_MINUTE", "10").toIntOrNull()?.coerceIn(3, 100) ?: 10
    /** AI endpoint rate limit: requests per minute per user. */
    val aiRateLimitPerMinute: Int get() = env("AI_RATE_LIMIT_PER_MINUTE", "20").toIntOrNull()?.coerceIn(5, 200) ?: 20
    /** 请求级观测：慢请求告警阈值（毫秒，默认 1000；<=0 关闭慢请求告警）。 */
    val requestSlowMs: Int get() = env("REQUEST_SLOW_MS", "1000").toIntOrNull() ?: 1000
    /** 请求级观测：是否记录逐请求结构化日志（默认开启；健康检查与静态资源默认不记）。 */
    val requestLogEnabled: Boolean get() = env("REQUEST_LOG_ENABLED", "true").toBooleanStrictOrNull() ?: true

    /** CORS allowed origins (comma-separated). Empty means same-origin only. */
    val corsOrigins: List<String> get() = env("CORS_ORIGINS", "")
        .split(',')
        .map(::normalizeHttpScheme)
        .filter { it.isNotBlank() && (it.startsWith("http://") || it.startsWith("https://")) }
        .distinct()

    /** Whether to allow new user registration. Set to false for invite-only deployments. */
    val allowRegistration: Boolean get() = env("ALLOW_REGISTRATION", "true").toBooleanStrictOrNull() ?: true

    /**
     * 服务端部署档位：full（默认，全量功能与路由）或 lite（轻量自托管：不注册 Bot/Admin/Developer 路由面，
     * 保留核心 IM/E2EE/频道/隐私/OIDC/附件等）。未知值在 validate() 中 fail-closed。
     */
    val serverProfile: String get() = env("SERVER_PROFILE", "full").trim().lowercase()
    val isFullProfile: Boolean get() = serverProfile == "full"

    /**
     * lite 档显式允许在生产环境使用嵌入式 H2 文件库（`jdbc:h2:file:...`）。
     * 默认 false（fail-closed）；仅当 `SERVER_PROFILE=lite` 且本项为 true 时放行。
     * 嵌入式 H2 仅支持单实例部署（不支持多节点/多副本共享同一库文件），
     * 并发写与崩溃恢复能力弱于 PostgreSQL。
     */
    val liteEmbeddedH2: Boolean get() = env("LITE_EMBEDDED_H2", "false").toBooleanStrictOrNull() ?: false

    /**
     * 第三方部署可关闭官网首页（PUBLIC_SITE=false），“/” 改为展示极简服务器名片，
     * 自建服务器无需也不应替运营方展示毛豆官网。
     */
    val publicSiteEnabled: Boolean get() = env("PUBLIC_SITE", "true").toBooleanStrictOrNull() ?: true

    val openAiApiKey: String get() = env("OPENAI_API_KEY", "")
    val openAiBaseUrl: String get() = normalizeHttpScheme(env("OPENAI_BASE_URL", "https://api.openai.com/v1"))
    /** 仅给动态/评论审核用。聊天推理不走毛豆云。 */
    val openAiModel: String get() = env("OPENAI_MODEL", env("OPENAI_MODEL_LIGHT", "gpt-4o-mini"))

    /**
     * 历史 HMAC 密钥（/api/push/verify-key）。FCM 已移除，不再用于离线投递，
     * 不再因未配置而阻断自托管生产启动。
     */
    val pushHmacSecret: String get() = env("PUSH_HMAC_SECRET", "dev-only-push-hmac-secret-not-for-prod")

    /** Coturn REST-auth configuration. Credentials are minted per user and never embedded in the APK. */
    val turnUrls: List<String> get() = env("TURN_URLS", "")
        .split(',')
        .map(String::trim)
        .filter { it.startsWith("turn:") || it.startsWith("turns:") }
        .distinct()
    val turnSharedSecret: String get() = env("TURN_SHARED_SECRET", "")
    val turnCredentialTtlSeconds: Long get() = env("TURN_CREDENTIAL_TTL_SECONDS", "3600")
        .toLongOrNull()
        ?.coerceIn(300, 86_400)
        ?: 3600

    // JWT_SECRET 必须显式设置，不允许默认值 — 防止开发期的弱 secret 泄漏到生产构建
    val jwtSecret: String get() = env("JWT_SECRET", "").also {
        if (it.isBlank() && isProduction) error("JWT_SECRET environment variable is required — refusing to start without a real secret")
    }

    val seedDemoUsers: Boolean get() = env("SEED_DEMO_USERS", (!isProduction).toString()).toBooleanStrictOrNull() ?: false
    val moderatorEmails: Set<String>
        get() {
            val fallback = if (isProduction) "" else "alex@example.com"
            return env("MODERATOR_EMAILS", fallback)
                .split(',')
                .map { it.trim().lowercase() }
                .filter { it.isNotBlank() }
                .toSet()
        }

    /**
     * 超级管理员 userId 列表（配置期静态，适合小规模私人部署）。
     * 格式：逗号分隔的用户 ID，环境变量 MASTER_ADMINS。
     */
    val adminUserIds: Set<String>
        get() = env("MASTER_ADMINS", "")
            .split(',')
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .toSet()

    /**
     * 开发者账号 userId 允许列表（配置期静态，适合小规模私人部署）。
     * 格式：逗号分隔的用户 ID，环境变量 DEVELOPER_USER_IDS。
     * 失败闭合：未配置时拒绝所有开发者账号登录，防止任意已登录账号获取开发者会话。
     */
    val developerUserIds: Set<String>
        get() = env("DEVELOPER_USER_IDS", "")
            .split(',')
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .toSet()

    /**
     * 首次注册用户自动成为主管理员（一次性引导）。
     * 解决 MASTER_ADMINS 需要「先注册拿 ID、再配置、再重启」的鸡生蛋问题：
     * 自托管部署设置 true 后，第一个注册的账号自动获得完整后台权限。
     * 引导完成后应设回 false 并改用 MASTER_ADMINS（或依赖运行时集合）。
     */
    val bootstrapFirstUserAsAdmin: Boolean get() =
        env("BOOTSTRAP_FIRST_USER_AS_ADMIN", "false").toBooleanStrictOrNull() ?: false
    // SMTP 开发模式判断：必须与 env() 保持一致，同时读环境变量和系统属性
    val smtpDevMode: Boolean = env("SMTP_HOST", "").isBlank()
    val smtpHost: String get() = env("SMTP_HOST", "")

    /** OIDC / OAuth2 登录开关（默认关闭；显式设为 true 才启用并校验相关配置）。 */
    val oidcEnabled: Boolean get() = env("OIDC_ENABLED", "false").toBooleanStrictOrNull() ?: false
    /** OIDC Provider Issuer URL（HTTPS，去尾斜杠归一化）。 */
    val oidcIssuer: String get() = normalizeHttpScheme(env("OIDC_ISSUER", ""))
    /** OIDC confidential client ID。 */
    val oidcClientId: String get() = env("OIDC_CLIENT_ID", "").trim()
    /** OIDC confidential client secret（仅服务端使用）。 */
    val oidcClientSecret: String get() = env("OIDC_CLIENT_SECRET", "").trim()
    /** OIDC 回调地址（保留原始路径尾斜杠以便 validate 精确比对）。 */
    val oidcRedirectUri: String get() = normalizeRedirectUri(env("OIDC_REDIRECT_URI", ""))
    /** OIDC 请求 scopes，空格分隔；默认 `openid email profile`。 */
    val oidcScopes: String get() = env("OIDC_SCOPES", DEFAULT_OIDC_SCOPES).trim().ifBlank { DEFAULT_OIDC_SCOPES }
    /** 是否允许通过 OIDC 创建新用户（默认关闭，仅绑定已有账号）。 */
    val oidcAllowRegistration: Boolean get() = env("OIDC_ALLOW_REGISTRATION", "false").toBooleanStrictOrNull() ?: false
    /** 是否允许按已验证邮箱自动绑定已有账号（默认关闭）。 */
    val oidcAutoLinkVerifiedEmail: Boolean get() = env("OIDC_AUTO_LINK_VERIFIED_EMAIL", "false").toBooleanStrictOrNull() ?: false

    fun openaiConfigured(): Boolean = openAiApiKey.isNotBlank()
    fun turnConfigured(): Boolean = turnUrls.isNotEmpty() && turnSharedSecret.isNotBlank()
    fun smtpConfigured(): Boolean = smtpHost.isNotBlank()
    fun oidcConfigured(): Boolean =
        oidcEnabled &&
            oidcIssuer.isNotBlank() &&
            oidcClientId.isNotBlank() &&
            oidcClientSecret.isNotBlank() &&
            oidcRedirectUri.isNotBlank()
    fun jwtConfigured(): Boolean = jwtSecret.length >= 32
    fun maskHost(value: String): String {
        val host = value.trim()
        if (host.isBlank()) return ""
        if (host.length <= 4) return "••••"
        return host.take(2) + "••••" + host.takeLast(2)
    }

    fun validate() {
        // 无论生产/开发都强制校验 JWT_SECRET — 不再有弱默认值可以"漏过"
        require(jwtSecret.length >= 32) { "JWT_SECRET must be at least 32 characters." }
        require(serverProfile == "full" || serverProfile == "lite") {
            "SERVER_PROFILE must be 'full' or 'lite'."
        }
        require(
            redisUrl.isBlank() || redisUrl.startsWith("redis://") || redisUrl.startsWith("rediss://")
        ) { "REDIS_URL must start with redis:// or rediss:// (or stay empty for local-only fanout)." }
        require(userEventRetentionDays in MIN_USER_EVENT_RETENTION_DAYS..MAX_USER_EVENT_RETENTION_DAYS) {
            "USER_EVENT_RETENTION_DAYS must be between $MIN_USER_EVENT_RETENTION_DAYS and $MAX_USER_EVENT_RETENTION_DAYS."
        }

        validateOidcConfig(
            enabled = oidcEnabled,
            issuer = oidcIssuer,
            clientId = oidcClientId,
            clientSecret = oidcClientSecret,
            redirectUri = oidcRedirectUri,
            baseUrl = baseUrl,
            isProduction = isProduction,
        )

        // 校验存储目录可写（如不存在则创建）
        val storagePath = java.io.File(storageDir).apply { mkdirs() }
        require(storagePath.isDirectory && storagePath.canWrite()) {
            "STORAGE_DIR must be a writable directory: ${storagePath.absolutePath}"
        }

        if (!isProduction) return

        require(baseUrl.startsWith("https://")) { "Production BASE_URL must use https://." }
        val usingLiteEmbeddedH2 = validateProductionDatabase(
            serverProfile = serverProfile,
            liteEmbeddedH2 = liteEmbeddedH2,
            databaseUrl = databaseUrl,
        )
        if (usingLiteEmbeddedH2) {
            logger.warn(
                "LITE_EMBEDDED_H2=true: 嵌入式 H2 文件库仅支持单实例部署（不支持多节点/多副本共享同一库文件），" +
                    "并发写与崩溃恢复能力弱于 PostgreSQL，仅适用于个人/小团队自托管。"
            )
        }
        require(!seedDemoUsers) { "Production must not seed demo users." }
        require(globalRateLimitPerMinute in 30..60_000) { "Production GLOBAL_RATE_LIMIT_PER_MINUTE must be between 30 and 60000." }

        if (relaxedVerification) {
            // 宽松模式：允许自托管环境缺 SMTP / TURN / PUSH_HMAC。
            if (smtpDevMode) {
                logger.warn("RELAXED_VERIFICATION: SMTP not configured — verification codes will only be printed to logs (set DEV_LOG_CODES=true).")
            }
            if (turnUrls.isEmpty()) {
                logger.warn("RELAXED_VERIFICATION: TURN not configured — calls will use STUN only, NAT-traversal reliability is reduced.")
            }
            if (pushHmacSecret == "dev-only-push-hmac-secret-not-for-prod") {
                logger.warn("RELAXED_VERIFICATION: PUSH_HMAC_SECRET not configured (FCM removed; WebSocket keep-alive is the wake path).")
            }
            return
        }

        require(!smtpDevMode) { "Production requires SMTP_HOST; email verification dev mode is not allowed. For self-hosted deployments without SMTP set RELAXED_VERIFICATION=true." }
        require(turnUrls.isNotEmpty()) { "Production requires TURN_URLS for reliable WebRTC connectivity. For self-hosted deployments set RELAXED_VERIFICATION=true." }
        require(turnSharedSecret.length >= 32) { "Production TURN_SHARED_SECRET must be at least 32 characters." }
        // OPENAI_API_KEY is optional: used only for feed/comment moderation when that flag is on.
    }

    private fun env(name: String, defaultValue: String): String {
        // 优先取真实环境变量（生产场景），其次取系统属性（便于测试覆盖）。
        return System.getenv(name)?.takeIf { it.isNotBlank() }
            ?: System.getProperty(name)?.takeIf(String::isNotBlank)
            ?: defaultValue
    }

    const val DEFAULT_REDIS_REALTIME_CHANNEL = "maodouchat:realtime"
    const val DEFAULT_OIDC_SCOPES = "openid email profile"
    const val OIDC_CALLBACK_PATH = "/api/auth/oidc/callback"
    const val DEFAULT_USER_EVENT_RETENTION_DAYS = 30
    const val MIN_USER_EVENT_RETENTION_DAYS = 1
    const val MAX_USER_EVENT_RETENTION_DAYS = 365

    /**
     * 用途子密钥（密钥分离）。
     *
     * 为什么需要：封存发送证书（sealed-sender）与开发者会话此前都直接用 `JWT_SECRET` 做
     * HMAC 密钥。同一把密钥服务多个互不相关的协议有两个后果：
     * 1. 无法单独轮换，换掉它等于把所有 access token 一起作废；
     * 2. 任何一处协议的弱点都会波及全部（例如长度扩展、规范化歧义），审计里这条被点名。
     *
     * 默认值由主密钥按用途派生（HMAC-SHA256(master, "maodouchat/v1/<purpose>")），
     * 因此不需要任何配置变更就已分离；想真正独立轮换时，用 [envName] 单独配置即可，
     * 换掉它只影响该用途（sealed-sender 证书 24 小时内自然轮换，开发者会话 2 小时）。
     */
    // Mac 非线程安全：ThreadLocal 每线程复用一个，取用前 reset 防脏状态。
    private val hmacSha256Mac = ThreadLocal.withInitial { javax.crypto.Mac.getInstance("HmacSHA256") }

    private fun purposeSecret(purpose: String, envName: String): String {
        val explicit = env(envName, "")
        if (explicit.isNotBlank()) return explicit
        val master = jwtSecret
        if (master.isBlank()) return ""
        return try {
            val mac = hmacSha256Mac.get().apply { reset() }
            mac.init(javax.crypto.spec.SecretKeySpec(master.toByteArray(Charsets.UTF_8), "HmacSHA256"))
            mac.doFinal("maodouchat/v1/$purpose".toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        } catch (_: Exception) {
            ""
        }
    }

    /** 封存发送证书的签名密钥；可用 `SEALED_SENDER_SECRET` 独立配置。 */
    val sealedSenderSecret: String get() = purposeSecret("sealed-sender", "SEALED_SENDER_SECRET")

    /** 开发者会话（dev_session）JWT 的签名密钥；可用 `DEVELOPER_SESSION_SECRET` 独立配置。 */
    val developerSessionSecret: String get() = purposeSecret("developer-session", "DEVELOPER_SESSION_SECRET")
}
