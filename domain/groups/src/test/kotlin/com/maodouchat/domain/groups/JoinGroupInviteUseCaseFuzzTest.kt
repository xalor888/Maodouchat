package com.maodouchat.domain.groups

import com.maodouchat.core.model.ApiException
import com.maodouchat.core.model.ApiFailureKind
import com.maodouchat.core.model.ChatDto
import com.maodouchat.core.model.Kind
import kotlinx.coroutines.runBlocking
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

// fuzz 第二百三十块：JoinGroupInviteUseCase。扫码加群的判定链：邀请码
// 先走严格 token 再走短码、会话门禁两次（进 join 前、成功后各一次）、
// tokenProvider 调两次（第二次空白回落第一次）、失败按 QrScan反馈映射。
// 期望模型按生产代码手写；token/gate/join 三路都用脚本化替身。

private sealed interface JoinOutcome230 {
    data class Success(val chat: ChatDto) : JoinOutcome230
    data class Failure(val error: Throwable) : JoinOutcome230
    data class Throw(val error: Throwable) : JoinOutcome230
}

private class ScriptedToken230(private val values: List<String>) {
    var calls = 0
    operator fun invoke(): String {
        val v = values.getOrElse(calls) { values.last() }
        calls++
        return v
    }
}

private class ScriptedGate230(private val values: List<Boolean>) {
    var calls = 0
    operator fun invoke(): Boolean {
        val v = values.getOrElse(calls) { values.last() }
        calls++
        return v
    }
}

private fun sanitizeTokenOracle230(raw: String): String? {
    val single = raw.trim()
    if (single.any { it == '/' || it == '?' || it == '#' }) return null
    if (single.length !in 32..80) return null
    if (single.any { !(it.isLetterOrDigit() || it == '_' || it == '-') }) return null
    return single
}

private fun sanitizeInviteOracle230(raw: String): String? {
    val single = raw.substringBefore('/').substringBefore('?').substringBefore('#').trim().take(80)
    if (single.isBlank()) return null
    if (single.any { !(it.isLetterOrDigit() || it == '_' || it == '-') }) return null
    return single
}

private fun feedbackOracle230(
    httpStatus: Int?,
    serverCode: String?,
    serverMessage: String?,
    isNetwork: Boolean,
    isTimeout: Boolean,
): Feedback {
    if (isNetwork || isTimeout) return Feedback(Kind.NETWORK, serverCode = serverCode, retryable = true)
    val code = serverCode?.trim()?.uppercase().orEmpty()
    when (code) {
        "GROUP_INVITE_BLOCKED" -> return Feedback(Kind.INVITE_BLOCKED, serverCode = code)
        "GROUP_MEMBER_LIMIT_EXCEEDED" -> return Feedback(Kind.GROUP_FULL, serverCode = code)
    }
    return when (httpStatus) {
        401 -> Feedback(Kind.SESSION_EXPIRED, serverCode = code.ifBlank { null })
        400, 404 -> Feedback(Kind.INVITE_INVALID_OR_EXPIRED, serverCode = code.ifBlank { null })
        403 -> Feedback(Kind.INVITE_BLOCKED, serverCode = code.ifBlank { null })
        409 -> Feedback(Kind.GROUP_FULL, serverCode = code.ifBlank { null })
        else -> {
            val msg = serverMessage.orEmpty()
            when {
                msg.contains("屏蔽") || msg.contains("block", ignoreCase = true) ->
                    Feedback(Kind.INVITE_BLOCKED, serverCode = code.ifBlank { null })
                msg.contains("上限") || msg.contains("limit", ignoreCase = true) ->
                    Feedback(Kind.GROUP_FULL, serverCode = code.ifBlank { null })
                msg.contains("失效") || msg.contains("无效") || msg.contains("expired", ignoreCase = true) ->
                    Feedback(Kind.INVITE_INVALID_OR_EXPIRED, serverCode = code.ifBlank { null })
                else -> Feedback(Kind.UNKNOWN, serverCode = code.ifBlank { null }, retryable = true)
            }
        }
    }
}

// 预期结果 + 预期 join 调用（token、code）+ 各替身的调用次数。
private data class ExpectedJoin230(
    val result: JoinGroupInviteResult,
    val joinCalls: List<Pair<String, String>>,
    val tokenCalls: Int,
    val gateCalls: Int,
)

private fun expectedJoin230(
    inviteCode: String,
    tokenScript: List<String>,
    owner: String,
    gateScript: List<Boolean>,
    outcome: JoinOutcome230,
): ExpectedJoin230 {
    var ti = 0
    var gi = 0
    fun nextToken(): String {
        val v = tokenScript.getOrElse(ti) { tokenScript.last() }
        ti++
        return v
    }
    fun nextGate(): Boolean {
        val v = gateScript.getOrElse(gi) { gateScript.last() }
        gi++
        return v
    }
    val code = sanitizeTokenOracle230(inviteCode) ?: sanitizeInviteOracle230(inviteCode)
        ?: return ExpectedJoin230(JoinGroupInviteResult.InvalidCode, emptyList(), 0, 0)
    val auth = nextToken().trim()
    if (auth.isBlank() || owner.trim().isBlank() || !nextGate()) {
        return ExpectedJoin230(
            JoinGroupInviteResult.Failed(Feedback(Kind.SESSION_EXPIRED)),
            emptyList(), ti, gi,
        )
    }
    val liveAuth = nextToken().trim().ifBlank { auth }
    val calls = listOf(liveAuth to code)
    return when (outcome) {
        is JoinOutcome230.Success -> {
            if (!nextGate()) ExpectedJoin230(JoinGroupInviteResult.Aborted, calls, ti, gi)
            else ExpectedJoin230(JoinGroupInviteResult.Joined(outcome.chat), calls, ti, gi)
        }
        is JoinOutcome230.Failure, is JoinOutcome230.Throw -> {
            val error = when (outcome) {
                is JoinOutcome230.Failure -> outcome.error
                is JoinOutcome230.Throw -> outcome.error
                else -> error("unreachable")
            }
            val api = error as? ApiException
            ExpectedJoin230(
                JoinGroupInviteResult.Failed(
                    feedbackOracle230(
                        httpStatus = api?.statusCode,
                        serverCode = api?.serverCode,
                        serverMessage = api?.serverMessage ?: error.message,
                        isNetwork = api?.kind == ApiFailureKind.NETWORK,
                        isTimeout = api?.kind == ApiFailureKind.TIMEOUT,
                    ),
                ),
                calls, ti, gi,
            )
        }
    }
}

class JoinGroupInviteUseCaseFuzzTest {

    private val invitePool230 = listOf(
        "", " ", "abc", "a_b-c9", "邀请码", "A".repeat(31), "A".repeat(32),
        "A".repeat(40), "A".repeat(80), "A".repeat(81), "A".repeat(100),
        "abc/def", "abc?x=1", "abc#frag", "a b", "A".repeat(40) + " ",
        " " + "A".repeat(40), "A".repeat(40) + "/extra", "A".repeat(32) + "?q=1",
        "ab/", "ab?", "/", "?", "#", "A".repeat(79) + "!", "a".repeat(200),
        "Ab3_-x".repeat(6), "A".repeat(31) + "?", "code with space",
    )
    private val tokenPool230 = listOf("", " ", "tok", "  tok2  ", "t".repeat(5), "live-token")
    private val ownerPool230 = listOf("u1", "", "  ", "u-2")
    private val gatePool230 = listOf(
        listOf(true), listOf(false), listOf(true, false),
        listOf(false, true), listOf(true, true), listOf(false, false),
    )
    private val statusPool230 = listOf<Int?>(null, 200, 400, 401, 403, 404, 409, 500)
    private val serverCodePool230 = listOf<String?>(
        null, "", "GROUP_INVITE_BLOCKED", " group_member_limit_exceeded ",
        "OTHER", "group_invite_blocked", "  GROUP_MEMBER_LIMIT_EXCEEDED",
    )
    private val serverMessagePool230 = listOf<String?>(
        null, "", "被屏蔽了", "已达上限", "邀请已失效", "blocked by admin",
        "limit reached", "expired link", "oops", "该邀请无效",
    )
    private val kindPool230 = listOf(
        ApiFailureKind.HTTP, ApiFailureKind.NETWORK,
        ApiFailureKind.TIMEOUT, ApiFailureKind.UNEXPECTED,
    )

    private fun randomOutcome230(r: Random): JoinOutcome230 {
        val chat = ChatDto(id = "g" + r.nextInt(100), isGroup = true, groupName = "Team")
        return when (r.nextInt(4)) {
            0 -> JoinOutcome230.Success(chat)
            1 -> JoinOutcome230.Failure(
                ApiException(
                    kind = kindPool230.random(r),
                    statusCode = statusPool230.random(r),
                    serverMessage = serverMessagePool230.random(r),
                    serverCode = serverCodePool230.random(r),
                ),
            )
            2 -> JoinOutcome230.Failure(RuntimeException("boom-" + r.nextInt(10)))
            else -> JoinOutcome230.Throw(IllegalStateException("throw-" + r.nextInt(10)))
        }
    }

    private fun buildUseCase230(
        token: ScriptedToken230,
        owner: String,
        gate: ScriptedGate230,
        outcome: JoinOutcome230,
        joinCalls: MutableList<Pair<String, String>>,
    ): JoinGroupInviteUseCase = JoinGroupInviteUseCase(
        tokenProvider = { token() },
        userIdProvider = { owner },
        sessionGate = { gate() },
        join = { authToken, invite ->
            joinCalls += authToken to invite
            when (outcome) {
                is JoinOutcome230.Success -> Result.success(outcome.chat)
                is JoinOutcome230.Failure -> Result.failure(outcome.error)
                is JoinOutcome230.Throw -> throw outcome.error
            }
        },
    )

    @Test
    fun randomCases() = runBlocking {
        val r = Random(230303)
        repeat(300) { i ->
            val invite = invitePool230.random(r)
            val tokenScript = List(1 + r.nextInt(3)) { tokenPool230.random(r) }
            val owner = ownerPool230.random(r)
            val gateScript = gatePool230.random(r)
            val outcome = randomOutcome230(r)
            val token = ScriptedToken230(tokenScript)
            val gate = ScriptedGate230(gateScript)
            val joinCalls = mutableListOf<Pair<String, String>>()
            val useCase = buildUseCase230(token, owner, gate, outcome, joinCalls)

            val got = useCase.join(invite)
            val want = expectedJoin230(invite, tokenScript, owner, gateScript, outcome)
            assertEquals(want.result, got, "case=$i invite=<$invite>")
            assertEquals(want.joinCalls, joinCalls, "case=$i join calls")
            assertEquals(want.tokenCalls, token.calls, "case=$i token calls")
            assertEquals(want.gateCalls, gate.calls, "case=$i gate calls")
        }
    }

    @Test
    fun boundaryCases() = runBlocking {
        // token 长度边界：31 走短码、32 走严格 token、80 仍是 token、81 被短码截到 80。
        val seen = mutableListOf<Pair<String, String>>()
        val ok = JoinGroupInviteUseCase(
            tokenProvider = { "tok" }, userIdProvider = { "u1" }, sessionGate = { true },
            join = { auth, code -> seen += auth to code; Result.success(ChatDto(id = "g1")) },
        )
        for ((invite, wantCode) in listOf(
            "A".repeat(31) to "A".repeat(31),
            "A".repeat(32) to "A".repeat(32),
            "A".repeat(80) to "A".repeat(80),
            "A".repeat(81) to "A".repeat(80),
            "abc/def" to "abc",
            "abc?x" to "abc",
            "A".repeat(31) + "?" to "A".repeat(31),
        )) {
            seen.clear()
            val result = ok.join(invite)
            assertIs<JoinGroupInviteResult.Joined>(result, "invite len=${invite.length}")
            assertEquals(listOf("tok" to wantCode), seen, "invite=<$invite>")
        }
        // 以下全是无效码，join 一次也不调。
        for (bad in listOf("", " ", "/", "?", "#", "a b", "ab cd", "A".repeat(79) + "!")) {
            seen.clear()
            assertIs<JoinGroupInviteResult.InvalidCode>(ok.join(bad), "bad=<$bad>")
            assertTrue(seen.isEmpty(), "bad=<$bad> must not call join")
        }
        // token 两次调用：第二次空白回落第一次，第二次新值则用新值。
        val rotating = mutableListOf<String>()
        var rotatingCalls = 0
        val rotatingTokens = listOf("tok1", "tok2")
        val rotatingUseCase = JoinGroupInviteUseCase(
            tokenProvider = { rotatingTokens[rotatingCalls++] },
            userIdProvider = { "u1" }, sessionGate = { true },
            join = { auth, _ -> rotating += auth; Result.success(ChatDto(id = "g1")) },
        )
        rotatingUseCase.join("A".repeat(40))
        assertEquals(listOf("tok2"), rotating)
        val blankSecond = JoinGroupInviteUseCase(
            tokenProvider = { if (rotatingCalls++ == 0) "tok1" else "   " },
            userIdProvider = { "u1" }, sessionGate = { true },
            join = { auth, _ -> rotating += auth; Result.success(ChatDto(id = "g1")) },
        )
        rotatingCalls = 0
        rotating.clear()
        blankSecond.join("A".repeat(40))
        assertEquals(listOf("tok1"), rotating)
    }

    @Test
    fun pinnedCases() = runBlocking {
        // 成功后门禁掉了：Aborted，不导航。
        var gateCalls = 0
        val chat = ChatDto(id = "g1", isGroup = true, groupName = "Team")
        val aborting = JoinGroupInviteUseCase(
            tokenProvider = { "tok" }, userIdProvider = { "u1" },
            sessionGate = { ++gateCalls < 2 },
            join = { _, _ -> Result.success(chat) },
        )
        assertIs<JoinGroupInviteResult.Aborted>(aborting.join("A".repeat(40)))
        assertEquals(2, gateCalls)
        // 失败映射钉住：401、网络、超时、普通异常各一。
        suspend fun failedWith(error: Throwable): JoinGroupInviteResult.Failed {
            val useCase = JoinGroupInviteUseCase(
                tokenProvider = { "tok" }, userIdProvider = { "u1" }, sessionGate = { true },
                join = { _, _ -> Result.failure(error) },
            )
            val result = useCase.join("A".repeat(40))
            assertIs<JoinGroupInviteResult.Failed>(result)
            return result
        }
        assertEquals(
            Kind.SESSION_EXPIRED,
            failedWith(ApiException(ApiFailureKind.HTTP, statusCode = 401)).feedback.kind,
        )
        assertEquals(
            Feedback(Kind.NETWORK, serverCode = "X1", retryable = true),
            failedWith(
                ApiException(ApiFailureKind.NETWORK, statusCode = 500, serverCode = "X1"),
            ).feedback,
        )
        assertEquals(
            Kind.NETWORK,
            failedWith(ApiException(ApiFailureKind.TIMEOUT, statusCode = null)).feedback.kind,
        )
        assertEquals(
            Feedback(Kind.UNKNOWN, retryable = true),
            failedWith(RuntimeException("boom")).feedback,
        )
        // 服务端码优先于状态码；码带空白/小写也认。
        assertEquals(
            Feedback(Kind.GROUP_FULL, serverCode = "GROUP_MEMBER_LIMIT_EXCEEDED"),
            failedWith(
                ApiException(
                    ApiFailureKind.HTTP, statusCode = 401,
                    serverCode = " group_member_limit_exceeded ",
                ),
            ).feedback,
        )
        assertEquals(
            Kind.INVITE_INVALID_OR_EXPIRED,
            failedWith(
                ApiException(ApiFailureKind.HTTP, statusCode = 500, serverMessage = "邀请已失效"),
            ).feedback.kind,
        )
        // join 抛异常与返回失败结果走同一条映射。
        val throwing = JoinGroupInviteUseCase(
            tokenProvider = { "tok" }, userIdProvider = { "u1" }, sessionGate = { true },
            join = { _, _ -> throw IllegalStateException("boom") },
        )
        val thrown = throwing.join("A".repeat(40))
        assertIs<JoinGroupInviteResult.Failed>(thrown)
        assertEquals(Kind.UNKNOWN, thrown.feedback.kind)
        assertTrue(thrown.feedback.retryable)
    }

    @Test
    fun sessionGateFailures() = runBlocking {
        // 空 token / 空 owner / 门禁 false：都是 SESSION_EXPIRED，且不调 join。
        for ((token, owner, gate) in listOf(
            Triple("", "u1", true),
            Triple("   ", "u1", true),
            Triple("tok", "", true),
            Triple("tok", "  ", true),
            Triple("tok", "u1", false),
        )) {
            var joinCalls = 0
            val useCase = JoinGroupInviteUseCase(
                tokenProvider = { token }, userIdProvider = { owner }, sessionGate = { gate },
                join = { _, _ -> joinCalls++; Result.success(ChatDto(id = "g1")) },
            )
            val result = useCase.join("A".repeat(40))
            assertIs<JoinGroupInviteResult.Failed>(result, "token=<$token> owner=<$owner> gate=$gate")
            assertEquals(Kind.SESSION_EXPIRED, result.feedback.kind)
            assertEquals(0, joinCalls)
        }
        // 无效码在会话检查之前：即使 token 为空也是 InvalidCode。
        val useCase = JoinGroupInviteUseCase(
            tokenProvider = { "" }, userIdProvider = { "" }, sessionGate = { false },
            join = { _, _ -> error("must not call") },
        )
        assertEquals(JoinGroupInviteResult.InvalidCode, useCase.join(""))
    }
}
