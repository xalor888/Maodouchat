package com.maodouchat.server.plugins

/**
 * 入站 `inbox` 的**处理流水线**（B1 第七片）：把前六片按固定顺序串起来。
 *
 * 顺序（任一步失败即拒绝，且**不继续**）：
 * 1. `Signature` 头存在且可解析；
 * 2. `Digest` 与 body 匹配（签名不覆盖 body，必须单独校验）；
 * 3. `Date` 在时钟偏移窗口内；
 * 4. 解析 `keyId` 取**远端公钥**（含 owner 一致性校验）；
 * 5. 用该公钥验 `Signature`；
 * 6. **重放去重**（放在验签之后：未通过验签的请求不应占用票据容量）；
 * 7. 把 body 解析成受支持的活动（`Follow` / `Undo`）。
 *
 * ## 为什么把顺序写死在这里
 * 顺序本身就是安全属性：Digest 早于验签能挡住"签名对但 body 被改"；重放放在验签之后
 * 能避免攻击者用伪造请求刷满去重表。把它固定在一个可单测的函数里，比散落在路由里可靠。
 *
 * ## 边界
 * 本类**不**发 `Accept`、不落库、不投递——只回答「这条入站请求是否可以接受，以及它是什么」。
 */
internal class ActivityPubInboxProcessor(
    private val localBaseUrl: String,
    private val resolveKey: suspend (keyId: String) -> Result<ActivityPubRemoteKeyResolver.ResolvedKey>,
    private val replayGuard: ReplayGuard = ActivityPubReplayGuard(),
    private val clock: () -> Long = System::currentTimeMillis,
    private val clockToleranceSeconds: Long = ActivityPubSignature.DEFAULT_CLOCK_TOLERANCE_SECONDS,
) {
    /** 拒绝原因（稳定字符串，便于日志与测试断言；不是 UI 文案）。 */
    enum class RejectReason {
        MISSING_SIGNATURE,
        BAD_SIGNATURE_HEADER,
        DIGEST_MISMATCH,
        CLOCK_SKEW,
        KEY_UNRESOLVED,
        SIGNATURE_INVALID,
        REPLAYED,
        /** 签名钥的属主与活动里的 `actor` 不一致（伪造身份）。 */
        ACTOR_KEY_MISMATCH,
        UNSUPPORTED_ACTIVITY,
    }

    /** 处理结果。 */
    sealed interface Outcome {
        /** 已接受；[follow] 为 `Follow` 时非空，`Undo` 时为 null 且 [undo] 非空。 */
        data class Accepted(
            val follow: ActivityPubActivities.FollowActivity? = null,
            val undo: ActivityPubActivities.UndoActivity? = null,
            val accept: ActivityPubActivities.AcceptActivity? = null,
        ) : Outcome

        data class Rejected(val reason: RejectReason) : Outcome
    }

    /**
     * @param method HTTP 方法（小写化后参与 `(request-target)`）
     * @param path 请求路径（含 query 时由调用方决定是否拼接；本项目 inbox 无 query）
     * @param headers 头名**小写化**的映射
     */
    suspend fun process(
        method: String,
        path: String,
        headers: Map<String, String>,
        body: ByteArray,
    ): Outcome {
        val signatureHeader = headers["signature"]
        val fields = ActivityPubSignature.parseHeader(signatureHeader)
            ?: return Outcome.Rejected(
                if (signatureHeader.isNullOrBlank()) RejectReason.MISSING_SIGNATURE else RejectReason.BAD_SIGNATURE_HEADER,
            )

        if (!ActivityPubSignature.verifyDigest(body, headers["digest"])) {
            return Outcome.Rejected(RejectReason.DIGEST_MISMATCH)
        }
        if (!ActivityPubSignature.isClockSkewAcceptable(headers["date"], clock(), clockToleranceSeconds)) {
            return Outcome.Rejected(RejectReason.CLOCK_SKEW)
        }

        val keyId = fields.getValue("keyId")
        val resolved = resolveKey(keyId).getOrNull()
            ?: return Outcome.Rejected(RejectReason.KEY_UNRESOLVED)

        val names = ActivityPubSignature.headerNames(fields)
        val signingString = ActivityPubSignature.buildSigningString(names) { name ->
            when (name) {
                "(request-target)" -> "${method.lowercase()} $path"
                else -> headers[name]
            }
        } ?: return Outcome.Rejected(RejectReason.SIGNATURE_INVALID)

        if (!ActivityPubSignature.verify(resolved.publicKeyPem, signingString, fields.getValue("signature"))) {
            return Outcome.Rejected(RejectReason.SIGNATURE_INVALID)
        }

        val guardKey = replayKey(keyId, fields.getValue("signature"))
        if (!replayGuard.accept(guardKey)) return Outcome.Rejected(RejectReason.REPLAYED)

        val payload = body.toString(Charsets.UTF_8)
        ActivityPubActivities.parseFollow(payload, localBaseUrl)?.let {
            if (!actorMatchesKey(it.actorUri, resolved)) return Outcome.Rejected(RejectReason.ACTOR_KEY_MISMATCH)
            return Outcome.Accepted(follow = it)
        }
        ActivityPubActivities.parseUndo(payload, localBaseUrl)?.let {
            if (!actorMatchesKey(it.actorUri, resolved)) return Outcome.Rejected(RejectReason.ACTOR_KEY_MISMATCH)
            return Outcome.Accepted(undo = it)
        }
        ActivityPubActivities.parseAccept(payload, localBaseUrl)?.let {
            if (!actorMatchesKey(it.actorUri, resolved)) return Outcome.Rejected(RejectReason.ACTOR_KEY_MISMATCH)
            return Outcome.Accepted(accept = it)
        }
        return Outcome.Rejected(RejectReason.UNSUPPORTED_ACTIVITY)
    }

    /**
     * **签名钥的属主必须就是活动里的 `actor`**。
     *
     * 验签只证明"这把钥的持有者签了这段内容"，**不能**证明"这个 actor 发了它"：
     * 任何实例都可以用自己的钥签名，却在 body 里把 `actor` 写成别人的 URI。
     * 没有这一步，攻击者就能伪造任意 actor 的 `Follow`——而 `federation_followers`
     * 正是按 `actor` 落库的，于是"伪造订阅者"变成一条只改 body 的攻击。
     *
     * 比较采用**逐字相等**（不是忽略大小写）：URI 里的 host 大小写不敏感、path 敏感，
     * 而本仓的 actor URI 全部由己方按固定格式产出，逐字比较最不容易被绕过。
     */
    private fun actorMatchesKey(
        actorUri: String,
        resolved: ActivityPubRemoteKeyResolver.ResolvedKey,
    ): Boolean = actorUri == resolved.ownerUri

    private fun replayKey(keyId: String, signature: String): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest("$keyId|$signature".toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
