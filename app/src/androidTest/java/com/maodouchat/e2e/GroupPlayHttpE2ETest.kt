package com.maodouchat.e2e

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.maodouchat.core.model.AuthResponse
import com.maodouchat.network.ApiConfig
import com.maodouchat.network.ApiService
import com.maodouchat.network.TokenManager
import com.maodouchat.network.api.AuthApiClient
import com.maodouchat.network.api.ConversationApiClient
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * 群玩法协议闭环（真服务端 + 真实 HTTP）：接龙 / 打卡 / PK / 投票。
 *
 * 一个真实群（bob 建群，david / emma 接受邀请）贯穿全部用例；每种玩法各自创建独立对象，
 * 互不共享状态，所以测试顺序无关。账号刻意避开主 E2E 类频繁使用的 alex/alice。
 *
 * 覆盖：
 * - 接龙：创建 → 两人参与 → 顺序/人数/去重 → 列表；非法标题/空内容的具体错误码；
 * - 打卡：三人签到 → 今日人数与名次 → 同日重复签到不重复计数 → 我的签到 / 排行榜；
 * - PK：创建 → 双方投票 → 改票 → 结果聚合 → 非创建者不能关 → 创建者关闭 → 关闭后投票被拒；
 * - 投票：创建 → 投票 → 改票 → 计数/我的票 → 非创建者不能关 → 关闭 → 关闭后投票被拒；
 * - 权限：非群成员对四种玩法的读写都是 403（接龙/PK 不存在与无权统一 403）。
 *
 * **不覆盖**：群玩法更新广播（`broadcastGroupPlayUpdate` 走 WebSocket，不在 HTTP 断言范围）。
 */
@RunWith(AndroidJUnit4::class)
class GroupPlayHttpE2ETest {

    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private class HttpResult(val code: Int, val body: String)
    private data class Creds(val token: String, val userId: String)

    private class Fixture(
        val owner: AuthResponse,
        val memberB: AuthResponse,
        val memberC: AuthResponse,
        val chatId: String,
    )

    private companion object {
        @Volatile private var fixture: Fixture? = null
        @Volatile private var fixtureFailure: Throwable? = null

        fun useSession(auth: AuthResponse) {
            ApiService.clearSessionTokens()
            TokenManager.getInstance(ApplicationProvider.getApplicationContext()).saveAuthSession(
                token = auth.token,
                refreshToken = auth.refreshToken,
                userId = auth.userId,
                accessTokenExpiresAt = auth.expiresAt,
                refreshTokenExpiresAt = auth.refreshExpiresAt,
            )
        }
    }

    @Before
    fun requireE2eServer() {
        val enabled = InstrumentationRegistry.getArguments().getString("e2eHttp")
        Assume.assumeTrue(
            "需要真服务端：请用 scripts/two-device-http-e2e.sh 运行（会注入 e2eHttp=1 与服务端地址）",
            enabled == "1",
        )
        fixtureFailure?.let { Assume.assumeNoException("群玩夹具已在本次运行中失败", it) }
    }

    // ---------------------------------------------------------------- fixture

    private fun ensureFixture(): Fixture = runBlocking {
        fixture?.let { return@runBlocking it }
        fixtureFailure?.let { failure ->
            Assume.assumeNoException("群玩夹具已在本次运行中失败", failure)
        }
        try {
            val owner = login("bob@example.com", "u3")
            val memberB = login("david@example.com", "u10")
            val memberC = login("emma@example.com", "u11")
            val name = "e2e-play-" + UUID.randomUUID().toString().take(6)
            useSession(owner)
            val chat = ConversationApiClient.createChat(
                owner.token,
                participantIds = listOf(memberB.userId, memberC.userId),
                isGroup = true,
                groupName = name,
            ).getOrThrow()
            check(chat.isGroup && chat.id.isNotBlank()) { "建群失败：$chat" }
            acceptInvite(memberB, chat.id)
            acceptInvite(memberC, chat.id)
            Fixture(owner, memberB, memberC, chat.id).also { fixture = it }
        } catch (error: Throwable) {
            fixtureFailure = error
            throw error
        }
    }

    private fun login(email: String, expectedUserId: String): AuthResponse = runBlocking {
        AuthApiClient.login(email, "password123", "").getOrThrow().also {
            check(it.userId == expectedUserId) { "$email 应当是 $expectedUserId，实际 ${it.userId}" }
        }
    }

    private fun acceptInvite(member: AuthResponse, chatId: String) {
        useSession(member)
        val invite = runBlocking { ApiService.getGroupInvitations(member.token).getOrThrow() }
            .firstOrNull { it.chatId == chatId && it.status == "PENDING" }
            ?: error("${member.userId} 的收件箱里没有群 $chatId 的 PENDING 邀请")
        runBlocking { ApiService.acceptGroupInvitation(member.token, invite.id).getOrThrow() }
    }

    // ---------------------------------------------------------------- helpers

    private fun baseUrl(): String {
        val url = ApiConfig.BASE_URL
        assertTrue(
            "这个用例必须跑在注入的 E2E 服务端地址上，实际 BASE_URL=$url",
            url.contains("10.0.2.2") || url.contains("127.0.0.1") || url.contains("localhost"),
        )
        return url.trimEnd('/')
    }

    private fun call(method: String, path: String, token: String?, body: String? = null): HttpResult {
        val builder = Request.Builder().url(baseUrl() + path)
        if (!token.isNullOrBlank()) builder.header("Authorization", "Bearer $token")
        when (method) {
            "GET" -> builder.get()
            "POST" -> builder.post((body ?: "{}").toRequestBody("application/json".toMediaType()))
            else -> error("unsupported $method")
        }
        http.newCall(builder.build()).execute().use { response ->
            return HttpResult(response.code, response.body?.string().orEmpty())
        }
    }

    private fun obj(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private fun JsonObject.str(key: String): String? = this[key]?.jsonPrimitive?.content
    private fun JsonObject.int(key: String): Int = this[key]?.jsonPrimitive?.intOrNull ?: 0
    private fun JsonObject.long(key: String): Long = this[key]?.jsonPrimitive?.longOrNull ?: 0L
    private fun JsonObject.bool(key: String): Boolean = this[key]?.jsonPrimitive?.booleanOrNull ?: false
    private fun JsonObject.arr(key: String): JsonArray = this[key]?.jsonArray ?: JsonArray(emptyList())

    private fun assertError(result: HttpResult, status: Int, message: String) {
        assertEquals("HTTP 状态；body=${result.body}", status, result.code)
        assertEquals(
            "错误文案；body=${result.body}",
            message,
            runCatching { obj(result.body).str("error") }.getOrNull(),
        )
    }

    private fun registerFreshAccount(tag: String): Creds {
        val email = "e2e-play-$tag-${UUID.randomUUID().toString().take(10)}@example.com"
        val result = call(
            "POST",
            "/api/auth/register",
            token = null,
            body = """{"name":"E2E $tag","email":"$email","password":"password123"}""",
        )
        assertEquals("注册必须 200；body=${result.body}", 200, result.code)
        val json = obj(result.body)
        return Creds(json["token"]!!.jsonPrimitive.content, json["userId"]!!.jsonPrimitive.content)
    }

    // ---------------------------------------------------------------- 接龙

    @Test
    fun aChainRunsCreateJoinOrderDedupAndList() {
        val f = ensureFixture()

        val created = call(
            "POST", "/api/chats/${f.chatId}/chains", f.owner.token,
            """{"title":"  周五接龙  ","topic":"带饭","maxEntries":5}""",
        )
        assertEquals("创建接龙必须 200；body=${created.body}", 200, created.code)
        val chain = obj(created.body)
        val chainId = chain.str("id") ?: error("接龙响应缺少 id：${created.body}")
        assertEquals("标题必须 trim", "周五接龙", chain.str("title"))
        assertEquals("带饭", chain.str("topic"))
        assertEquals(5, chain.int("maxEntries"))
        assertEquals(f.owner.userId, chain.str("creatorId"))
        assertTrue("新建接龙必须是 active", chain.bool("active"))
        assertEquals(0, chain.int("entryCount"))
        assertEquals(0, chain.arr("entries").size)
        assertFalse("创建者尚未参与", chain.bool("myJoined"))

        val bJoin = call(
            "POST", "/api/chains/$chainId/entries", f.memberB.token,
            """{"content":"  1. 红烧肉  "}""",
        )
        assertEquals("B 参与接龙必须 200；body=${bJoin.body}", 200, bJoin.code)
        obj(bJoin.body).also { after ->
            assertEquals(1, after.int("entryCount"))
            val entries = after.arr("entries")
            assertEquals(1, entries.size)
            val entry = entries[0].jsonObject
            assertEquals(1, entry.int("sequence"))
            assertEquals("1. 红烧肉", entry.str("content"))
            assertEquals(f.memberB.userId, entry.str("userId"))
            assertTrue("B 必须看到 myJoined=true", after.bool("myJoined"))
        }

        val cJoin = call(
            "POST", "/api/chains/$chainId/entries", f.memberC.token,
            """{"content":"2. 清蒸鱼"}""",
        )
        assertEquals("C 参与接龙必须 200；body=${cJoin.body}", 200, cJoin.code)
        assertEquals(2, obj(cJoin.body).int("entryCount"))

        // 同一人重复参与是幂等的：返回当前接龙，不追加第二条。
        val bAgain = call(
            "POST", "/api/chains/$chainId/entries", f.memberB.token,
            """{"content":"1. 红烧肉"}""",
        )
        assertEquals("重复参与必须 200；body=${bAgain.body}", 200, bAgain.code)
        assertEquals("重复参与不能追加条目", 2, obj(bAgain.body).int("entryCount"))

        val byC = call("GET", "/api/chains/$chainId", f.memberC.token)
        assertEquals(200, byC.code)
        obj(byC.body).also { detail ->
            val entries = detail.arr("entries")
            assertEquals(2, entries.size)
            assertEquals(listOf(1, 2), entries.map { it.jsonObject.int("sequence") })
            assertEquals(
                listOf(f.memberB.userId, f.memberC.userId),
                entries.map { it.jsonObject.str("userId") },
            )
            assertTrue("C 已参与", detail.bool("myJoined"))
        }

        val list = call("GET", "/api/chats/${f.chatId}/chains", f.memberB.token)
        assertEquals("接龙列表必须 200；body=${list.body}", 200, list.code)
        assertTrue("列表必须包含刚创建的接龙", list.body.contains(chainId))

        val blankTitle = call(
            "POST", "/api/chats/${f.chatId}/chains", f.owner.token,
            """{"title":"   "}""",
        )
        assertError(blankTitle, 400, "接龙标题无效")
        val blankContent = call(
            "POST", "/api/chains/$chainId/entries", f.memberB.token,
            """{"content":"   "}""",
        )
        assertError(blankContent, 400, "接龙内容无效")

        // 人数上限服务端会夹到 [2,1000]。
        val clamped = call(
            "POST", "/api/chats/${f.chatId}/chains", f.owner.token,
            """{"title":"夹取测试","maxEntries":1}""",
        )
        assertEquals(200, clamped.code)
        assertEquals("maxEntries 下限是 2", 2, obj(clamped.body).int("maxEntries"))
    }

    // ---------------------------------------------------------------- 打卡

    @Test
    fun checkInsAggregateTodayCountRankAndAreIdempotentPerDay() {
        val f = ensureFixture()

        val first = call("POST", "/api/chats/${f.chatId}/checkins", f.owner.token)
        assertEquals("签到必须 200；body=${first.body}", 200, first.code)
        val firstDto = obj(first.body)
        assertEquals(1, firstDto.int("streak"))
        assertEquals(1, firstDto.int("totalCount"))
        assertEquals("首签今日人数为 1", 1, firstDto.int("todayCount"))
        assertEquals("首签名次为 1", 1, firstDto.int("todayRank"))

        val second = call("POST", "/api/chats/${f.chatId}/checkins", f.memberB.token)
        assertEquals(200, second.code)
        val secondDto = obj(second.body)
        assertEquals(1, secondDto.int("totalCount"))
        assertEquals("第二人签到后今日人数为 2", 2, secondDto.int("todayCount"))
        assertEquals("第二人名次为 2", 2, secondDto.int("todayRank"))

        val third = call("POST", "/api/chats/${f.chatId}/checkins", f.memberC.token)
        assertEquals(200, third.code)
        val thirdDto = obj(third.body)
        assertEquals(3, thirdDto.int("todayCount"))
        assertEquals(3, thirdDto.int("todayRank"))

        // 同日重复签到：不新增 totalCount，checkedAt 不变，今日人数不变。
        val repeat = call("POST", "/api/chats/${f.chatId}/checkins", f.owner.token)
        assertEquals("重复签到必须 200；body=${repeat.body}", 200, repeat.code)
        val repeatDto = obj(repeat.body)
        assertEquals("重复签到不能累加 totalCount", 1, repeatDto.int("totalCount"))
        assertEquals("重复签到不能改变 checkedAt", firstDto.long("checkedAt"), repeatDto.long("checkedAt"))
        assertEquals("重复签到不能改变今日人数", 3, repeatDto.int("todayCount"))

        val mine = call("GET", "/api/chats/${f.chatId}/checkins/me", f.memberB.token)
        assertEquals("我的签到必须 200；body=${mine.body}", 200, mine.code)
        obj(mine.body).also {
            assertEquals(1, it.int("totalCount"))
            assertEquals(secondDto.long("checkedAt"), it.long("checkedAt"))
        }

        val rank = call("GET", "/api/chats/${f.chatId}/checkins/rank", f.owner.token)
        assertEquals("排行榜必须 200；body=${rank.body}", 200, rank.code)
        val entries = Json.parseToJsonElement(rank.body).jsonArray
        assertEquals("今日三人签到，排行榜必须三人", 3, entries.size)
        assertEquals(
            "排行榜必须覆盖三名成员",
            setOf(f.owner.userId, f.memberB.userId, f.memberC.userId),
            entries.map { it.jsonObject.str("userId") }.toSet(),
        )
        assertTrue(
            "每人都应是连续 1 天、累计 1 次",
            entries.all { it.jsonObject.int("streak") == 1 && it.jsonObject.int("totalCount") == 1 },
        )
    }

    // ---------------------------------------------------------------- PK

    @Test
    fun aPkVotesBothSidesAndOnlyTheCreatorCanCloseIt() {
        val f = ensureFixture()
        val created = call(
            "POST", "/api/chats/${f.chatId}/pk", f.owner.token,
            """{"leftTitle":"火锅","rightTitle":"烧烤"}""",
        )
        assertEquals("创建 PK 必须 200；body=${created.body}", 200, created.code)
        val pkId = obj(created.body).str("id") ?: error("PK 响应缺少 id：${created.body}")
        obj(created.body).also {
            assertEquals("火锅", it.str("leftTitle"))
            assertEquals("烧烤", it.str("rightTitle"))
            assertTrue(it.bool("active"))
            assertEquals(0, it.int("totalVoters"))
            assertNull("创建者尚未投票", it.str("myChoice"))
        }

        val bVote = call("POST", "/api/pk/$pkId/vote", f.memberB.token, """{"choice":"right"}""")
        assertEquals("B 投票必须 200；body=${bVote.body}", 200, bVote.code)
        obj(bVote.body).also {
            assertEquals(1, it.int("rightCount"))
            assertEquals(0, it.int("leftCount"))
            assertEquals(1, it.int("totalVoters"))
            assertEquals("right", it.str("myChoice"))
        }

        val cVote = call("POST", "/api/pk/$pkId/vote", f.memberC.token, """{"choice":"left"}""")
        assertEquals(200, cVote.code)
        obj(cVote.body).also {
            assertEquals(1, it.int("leftCount"))
            assertEquals(1, it.int("rightCount"))
            assertEquals(2, it.int("totalVoters"))
            assertEquals("left", it.str("myChoice"))
        }

        // 改票：同一投票人只算一票，旧票被替换。
        val changed = call("POST", "/api/pk/$pkId/vote", f.memberB.token, """{"choice":"left"}""")
        assertEquals("改票必须 200；body=${changed.body}", 200, changed.code)
        obj(changed.body).also {
            assertEquals(2, it.int("leftCount"))
            assertEquals(0, it.int("rightCount"))
            assertEquals("改票不增加选民数", 2, it.int("totalVoters"))
            assertEquals("left", it.str("myChoice"))
        }

        val byC = call("GET", "/api/pk/$pkId", f.memberC.token)
        assertEquals(200, byC.code)
        obj(byC.body).also {
            assertEquals(2, it.int("leftCount"))
            assertEquals(0, it.int("rightCount"))
            assertEquals("left", it.str("myChoice"))
        }

        assertError(
            call("POST", "/api/pk/$pkId/close", f.memberB.token),
            403,
            "只有创建者可关闭 PK",
        )
        val closed = call("POST", "/api/pk/$pkId/close", f.owner.token)
        assertEquals("创建者关闭必须 200；body=${closed.body}", 200, closed.code)
        obj(closed.body).also {
            assertFalse("关闭后 active=false", it.bool("active"))
            assertTrue("关闭必须写 closedAt", it.long("closedAt") > 0)
            assertEquals(2, it.int("leftCount"))
        }
        assertError(
            call("POST", "/api/pk/$pkId/vote", f.memberC.token, """{"choice":"right"}"""),
            400,
            "PK 投票失败：仅限群成员且未结束",
        )
        assertError(
            call(
                "POST", "/api/chats/${f.chatId}/pk", f.owner.token,
                """{"leftTitle":"  ","rightTitle":"烧烤"}""",
            ),
            400,
            "PK 双方标题无效",
        )
    }

    // ---------------------------------------------------------------- 投票

    @Test
    fun aPollCountsVotesReplacesChangedVotesAndClosesToFurtherVoting() {
        val f = ensureFixture()
        val created = call(
            "POST", "/api/chats/${f.chatId}/polls", f.owner.token,
            """{"question":"周末去哪","options":["爬山","看电影","宅家"],"multi":false,"anonymous":false}""",
        )
        assertEquals("创建投票必须 200；body=${created.body}", 200, created.code)
        val pollId = obj(created.body).str("id") ?: error("投票响应缺少 id：${created.body}")
        obj(created.body).also {
            assertEquals(listOf("爬山", "看电影", "宅家"), it.arr("options").map { o -> o.jsonPrimitive.content })
            assertEquals(listOf(0, 0, 0), it.arr("counts").map { c -> c.jsonPrimitive.content.toInt() })
            assertEquals(0, it.int("totalVoters"))
            assertFalse(it.bool("closed"))
        }

        val bVote = call("POST", "/api/polls/$pollId/vote", f.memberB.token, """{"optionIndexes":[1]}""")
        assertEquals("B 投票必须 200；body=${bVote.body}", 200, bVote.code)
        obj(bVote.body).also {
            assertEquals(listOf(0, 1, 0), it.arr("counts").map { c -> c.jsonPrimitive.content.toInt() })
            assertEquals(listOf(1), it.arr("myVotes").map { v -> v.jsonPrimitive.content.toInt() })
            assertEquals(1, it.int("totalVoters"))
        }

        val cVote = call("POST", "/api/polls/$pollId/vote", f.memberC.token, """{"optionIndexes":[2]}""")
        assertEquals(200, cVote.code)
        obj(cVote.body).also {
            assertEquals(listOf(0, 1, 1), it.arr("counts").map { count -> count.jsonPrimitive.content.toInt() })
            assertEquals(2, it.int("totalVoters"))
        }

        // 改票：旧票被清掉，选民数不变。
        val changed = call("POST", "/api/polls/$pollId/vote", f.memberB.token, """{"optionIndexes":[0]}""")
        assertEquals("改票必须 200；body=${changed.body}", 200, changed.code)
        obj(changed.body).also {
            assertEquals(listOf(1, 0, 1), it.arr("counts").map { count -> count.jsonPrimitive.content.toInt() })
            assertEquals("改票不增加选民数", 2, it.int("totalVoters"))
            assertEquals(listOf(0), it.arr("myVotes").map { vote -> vote.jsonPrimitive.content.toInt() })
        }

        val byOwner = call("GET", "/api/polls/$pollId", f.owner.token)
        assertEquals(200, byOwner.code)
        obj(byOwner.body).also {
            assertEquals(listOf(1, 0, 1), it.arr("counts").map { count -> count.jsonPrimitive.content.toInt() })
            assertTrue("查看者未投票时 myVotes 必须为空", it.arr("myVotes").isEmpty())
        }

        val list = call("GET", "/api/chats/${f.chatId}/polls", f.memberC.token)
        assertEquals("投票列表必须 200；body=${list.body}", 200, list.code)
        assertTrue("列表必须包含刚创建的投票", list.body.contains(pollId))

        // 单选投票一次提交两个选项必须整体拒绝。
        assertError(
            call("POST", "/api/polls/$pollId/vote", f.memberC.token, """{"optionIndexes":[0,1]}"""),
            400,
            "投票失败",
        )
        assertError(
            call("POST", "/api/polls/$pollId/close", f.memberB.token),
            403,
            "无法关闭投票",
        )
        val closed = call("POST", "/api/polls/$pollId/close", f.owner.token)
        assertEquals("创建者关闭必须 200；body=${closed.body}", 200, closed.code)
        assertTrue("关闭后 closed=true", obj(closed.body).bool("closed"))
        assertError(
            call("POST", "/api/polls/$pollId/vote", f.memberC.token, """{"optionIndexes":[1]}"""),
            400,
            "投票失败",
        )

        // 创建参数校验：重复选项落到仓库层 400「无法创建投票」；
        // 非原语（对象/数组）选项在解析层 400「投票选项无效」（数字会被当成文本，属于现有语义）。
        assertError(
            call(
                "POST", "/api/chats/${f.chatId}/polls", f.owner.token,
                """{"question":"重复选项","options":["A","A"]}""",
            ),
            400,
            "无法创建投票",
        )
        assertError(
            call(
                "POST", "/api/chats/${f.chatId}/polls", f.owner.token,
                """{"question":"非法选项","options":[{"x":1},"B"]}""",
            ),
            400,
            "投票选项无效",
        )
    }

    // ---------------------------------------------------------------- 权限

    @Test
    fun nonMembersCannotReadOrWriteAnyGroupPlaySurface() {
        val f = ensureFixture()
        val outsider = registerFreshAccount("outsider")

        assertError(call("GET", "/api/chats/${f.chatId}/chains", outsider.token), 403, "无权访问该群")
        assertError(
            call("POST", "/api/chats/${f.chatId}/chains", outsider.token, """{"title":"偷建"}"""),
            403,
            "无权访问该群",
        )
        assertError(call("GET", "/api/chats/${f.chatId}/checkins/me", outsider.token), 403, "无权访问该群")
        assertError(call("POST", "/api/chats/${f.chatId}/checkins", outsider.token), 403, "无权访问该群")
        assertError(call("GET", "/api/chats/${f.chatId}/pk", outsider.token), 403, "无权访问该群")
        assertError(
            call("POST", "/api/chats/${f.chatId}/pk", outsider.token, """{"leftTitle":"A","rightTitle":"B"}"""),
            403,
            "无权访问该群",
        )
        assertError(call("GET", "/api/chats/${f.chatId}/polls", outsider.token), 403, "无权访问该群")
        assertError(
            call(
                "POST", "/api/chats/${f.chatId}/polls", outsider.token,
                """{"question":"偷投票","options":["A","B"]}""",
            ),
            403,
            "无权访问该群",
        )
        // 接龙不存在与无权统一 403，避免用 id 探测存在性。
        assertError(
            call("POST", "/api/chains/chain_doesnotexist123/entries", outsider.token, """{"content":"x"}"""),
            403,
            "无权访问该群",
        )

        // 成员侧读路径保持可用（确认上面的 403 不是把整组接口都关了）。
        assertEquals(200, call("GET", "/api/chats/${f.chatId}/chains", f.owner.token).code)
        assertEquals(200, call("GET", "/api/chats/${f.chatId}/pk", f.owner.token).code)
        assertEquals(200, call("GET", "/api/chats/${f.chatId}/polls", f.owner.token).code)
        assertEquals(200, call("GET", "/api/chats/${f.chatId}/checkins/rank", f.owner.token).code)
    }
}
