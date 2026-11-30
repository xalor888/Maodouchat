package com.maodouchat.e2e

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.maodouchat.core.model.AuthResponse
import com.maodouchat.network.ApiConfig
import com.maodouchat.network.api.AuthApiClient
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * 发现/动态协议闭环（真服务端 + 真实 HTTP，不 mock）。
 *
 * 账号 u3/u13/u10 与其它 E2E 类错开（群成员用 u4-u6，联系人主用 u7-u13，但联系人只对
 * u9/u10 做过「发申请-撤销」、对 u13 只用举报，不建立好友关系；本类会自行重置本对账号关系，
 * 顺序无关）。
 *
 * 覆盖：
 * 1. PUBLIC 动态：发布 → 他人点赞（幂等）→ 评论 → 编辑评论 → 删评论 → 删帖；
 * 2. 可见性真实策略：PUBLIC 非好友可见；CONTACTS 仅好友可见；PRIVATE 仅作者可见；
 *    不可见时详情 404、点赞 404、评论 404；
 * 3. 只有作者能编辑/删除动态；非法可见范围/空正文被拒；
 * 4. 评论只有评论作者能编辑/删除（发帖人也不行）；评论点赞幂等；回复 parentId 正确；
 * 5. 拉黑作者后，其动态从对方详情与 feed 中消失，解除后恢复。
 *
 * 已在 emulator-5554 上通过 `scripts/two-device-http-e2e.sh` 实测。
 *
 * 注意：服务端默认启用 `rule_post_flood`（同一用户 1 分钟超过 5 条动态即 429），
 * 所以本类按用例分散作者，避免测试自身触发产品的真实限流策略。
 */
@RunWith(AndroidJUnit4::class)
class SocialPostHttpE2ETest {

    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private data class HttpResult(val code: Int, val body: String) {
        fun obj(): kotlinx.serialization.json.JsonObject? = runCatching {
            Json.parseToJsonElement(body).jsonObject
        }.getOrNull()

        fun arr(): kotlinx.serialization.json.JsonArray? = runCatching {
            Json.parseToJsonElement(body).jsonArray
        }.getOrNull()

        fun id(): String? = obj()?.get("id")?.jsonPrimitive?.content
        fun errorCode(): String? = obj()?.get("code")?.jsonPrimitive?.content
        fun message(): String = obj()?.get("error")?.jsonPrimitive?.content.orEmpty()
        fun int(field: String): Int? = obj()?.get(field)?.jsonPrimitive?.content?.toIntOrNull()
        fun bool(field: String): Boolean? = obj()?.get(field)?.jsonPrimitive?.content?.toBooleanStrictOrNull()
        fun text(field: String): String? = obj()?.get(field)?.jsonPrimitive?.content

        // 服务端 Json 没开 encodeDefaults：等于默认值的字段会被省略（如 likeCount=0、visibility=PUBLIC）。
        fun intOr(field: String, default: Int): Int = int(field) ?: default
        fun boolOr(field: String, default: Boolean): Boolean = bool(field) ?: default
        fun textOr(field: String, default: String): String = text(field) ?: default
    }

    @Before
    fun requireE2eServer() {
        val enabled = InstrumentationRegistry.getArguments().getString("e2eHttp")
        Assume.assumeTrue(
            "需要真服务端：请用 scripts/two-device-http-e2e.sh 运行（会注入 e2eHttp=1 与服务端地址）",
            enabled == "1",
        )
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

    private fun call(method: String, path: String, token: String, body: String? = null): HttpResult {
        val builder = Request.Builder().url(baseUrl() + path).header("Authorization", "Bearer $token")
        when (method) {
            "GET" -> builder.get()
            "DELETE" -> builder.delete()
            "POST" -> builder.post((body ?: "{}").toRequestBody("application/json".toMediaType()))
            "PUT" -> builder.put((body ?: "{}").toRequestBody("application/json".toMediaType()))
            else -> error("unsupported $method")
        }
        http.newCall(builder.build()).execute().use { response ->
            return HttpResult(response.code, response.body?.string().orEmpty())
        }
    }

    private fun assertError(result: HttpResult, status: Int, contains: String) {
        assertEquals("HTTP 状态；body=${result.body}", status, result.code)
        assertTrue("拒绝原因应包含「$contains」；body=${result.body}", result.message().contains(contains))
    }

    private fun login(email: String, expectedUserId: String): AuthResponse = runBlocking {
        AuthApiClient.login(email, "password123", "").getOrThrow().also {
            check(it.userId == expectedUserId) { "$email 应当是 $expectedUserId，实际 ${it.userId}" }
        }
    }

    private fun publish(auth: AuthResponse, content: String, visibility: String): HttpResult =
        call(
            "POST",
            "/api/posts",
            auth.token,
            """{"content":"$content","visibility":"$visibility","useDefaultVisibility":false}""",
        )

    private fun postIds(auth: AuthResponse, authorId: String): Set<String> {
        val result = call("GET", "/api/posts?authorId=$authorId&limit=50", auth.token)
        assertEquals("作者动态列表必须 200；body=${result.body}", 200, result.code)
        return result.arr().orEmpty().map { it.jsonObject["id"]!!.jsonPrimitive.content }.toSet()
    }

    private fun comments(auth: AuthResponse, postId: String): List<kotlinx.serialization.json.JsonObject> {
        val result = call("GET", "/api/posts/$postId/comments?limit=100", auth.token)
        assertEquals("评论列表必须 200；body=${result.body}", 200, result.code)
        return result.arr().orEmpty().map { it.jsonObject }
    }

    private fun pendingOutgoing(auth: AuthResponse): List<Pair<String, String>> {
        val result = call("GET", "/api/friends/requests/outgoing?status=PENDING&limit=100", auth.token)
        assertEquals(200, result.code)
        return result.arr().orEmpty().map {
            val obj = it.jsonObject
            obj["id"]!!.jsonPrimitive.content to obj["toUser"]!!.jsonObject["id"]!!.jsonPrimitive.content
        }
    }

    /** 把一对账号恢复到「非好友、无待处理申请、双向未拉黑」。 */
    private fun resetRelationship(a: AuthResponse, b: AuthResponse) {
        call("DELETE", "/api/users/block/${b.userId}", a.token)
        call("DELETE", "/api/users/block/${a.userId}", b.token)
        listOf(a to b.userId, b to a.userId).forEach { (requester, target) ->
            pendingOutgoing(requester)
                .filter { it.second == target }
                .forEach { (id, _) -> call("POST", "/api/friends/requests/$id/cancel", requester.token) }
        }
        call("DELETE", "/api/friends/${b.userId}", a.token)
        call("DELETE", "/api/friends/${a.userId}", b.token)
    }

    private fun makeFriends(a: AuthResponse, b: AuthResponse) {
        val created = call(
            "POST",
            "/api/friends/requests",
            a.token,
            """{"toUserId":"${b.userId}","message":"social-e2e"}""",
        )
        assertEquals("好友申请必须 201；body=${created.body}", 201, created.code)
        val accepted = call("POST", "/api/friends/requests/${created.id()!!}/accept", b.token)
        assertEquals("接受申请必须 200；body=${accepted.body}", 200, accepted.code)
    }

    private fun comment(auth: AuthResponse, postId: String, content: String, replyToId: String? = null): HttpResult {
        val body = if (replyToId == null) {
            """{"content":"$content"}"""
        } else {
            """{"content":"$content","replyToId":"$replyToId"}"""
        }
        return call("POST", "/api/posts/$postId/comments", auth.token, body)
    }

    // ---------------------------------------------------------------- tests

    @Test
    fun aPublicPostRunsThroughLikeCommentEditAndDelete() {
        val author = login("bob@example.com", "u3")
        val peer = login("sunqi@example.com", "u13")
        resetRelationship(author, peer)

        val created = publish(author, "post-flow-${UUID.randomUUID()}", "PUBLIC")
        assertEquals("发帖必须 201；body=${created.body}", 201, created.code)
        val postId = created.id() ?: error("发帖响应缺少 id")
        assertEquals("PUBLIC", created.textOr("visibility", "PUBLIC"))
        assertEquals(true, created.boolOr("isMine", false))
        assertEquals(0, created.intOr("likeCount", 0))

        // 非好友也能看 PUBLIC。
        val detail = call("GET", "/api/posts/$postId", peer.token)
        assertEquals("PUBLIC 动态非好友必须可见；body=${detail.body}", 200, detail.code)

        // 点赞：200，计数 +1，likedByMe 对点赞者为 true、对作者为 false。
        val liked = call("POST", "/api/posts/$postId/like", peer.token)
        assertEquals("点赞必须 200；body=${liked.body}", 200, liked.code)
        assertEquals(1, liked.intOr("likeCount", 0))
        assertEquals(true, liked.boolOr("likedByMe", false))
        val seenByAuthor = call("GET", "/api/posts/$postId", author.token)
        assertEquals(1, seenByAuthor.intOr("likeCount", 0))
        assertEquals(false, seenByAuthor.boolOr("likedByMe", false))
        // 重复点赞幂等：计数不涨。
        val likedAgain = call("POST", "/api/posts/$postId/like", peer.token)
        assertEquals(200, likedAgain.code)
        assertEquals("重复点赞必须幂等", 1, likedAgain.intOr("likeCount", 0))
        // 不能给自己点赞。
        assertError(call("POST", "/api/posts/$postId/like", author.token), 400, "不能给自己的动态点赞")

        // 评论 → 作者可见 → 评论作者编辑 → 再读已更新。
        val comment = comment(peer, postId, "first-comment")
        assertEquals("评论必须 201；body=${comment.body}", 201, comment.code)
        val commentId = comment.id() ?: error("评论响应缺少 id")
        assertEquals(postId, comment.text("postId"))
        val asAuthor = comments(author, postId)
        assertEquals("作者应看到 1 条评论", 1, asAuthor.size)
        assertEquals("first-comment", asAuthor.single()["content"]!!.jsonPrimitive.content)

        val edited = call("PUT", "/api/posts/$postId/comments/$commentId", peer.token, """{"content":"edited-comment"}""")
        assertEquals("评论作者编辑必须 200；body=${edited.body}", 200, edited.code)
        assertEquals("edited-comment", comments(author, postId).single()["content"]!!.jsonPrimitive.content)

        // 非作者不能删动态。
        assertError(call("DELETE", "/api/posts/$postId", peer.token), 403, "无权删除该动态")

        // 评论作者自删 → 列表清空。
        val deletedComment = call("DELETE", "/api/posts/$postId/comments/$commentId", peer.token)
        assertEquals("评论作者删除必须 200；body=${deletedComment.body}", 200, deletedComment.code)
        assertEquals("deleted", deletedComment.text("status"))
        assertTrue("删评论后列表应为空", comments(author, postId).isEmpty())

        // 作者删帖 → 详情 404、作者列表不再包含。
        val deletedPost = call("DELETE", "/api/posts/$postId", author.token)
        assertEquals("作者删帖必须 200；body=${deletedPost.body}", 200, deletedPost.code)
        assertEquals("ok", deletedPost.text("status"))
        assertEquals(404, call("GET", "/api/posts/$postId", author.token).code)
        assertFalse("删帖后不得再出现在作者动态列表", postId in postIds(author, author.userId))
        assertEquals("重复删帖必须 404", 404, call("DELETE", "/api/posts/$postId", author.token).code)
    }

    @Test
    fun postVisibilityFollowsTheRealPolicyForPublicContactsAndPrivate() {
        val author = login("emma@example.com", "u11")
        val peer = login("sunqi@example.com", "u13")
        resetRelationship(author, peer)

        val publicId = publish(author, "visibility-public-${UUID.randomUUID()}", "PUBLIC").id()!!
        val contactsId = publish(author, "visibility-contacts-${UUID.randomUUID()}", "CONTACTS").id()!!
        val privateId = publish(author, "visibility-private-${UUID.randomUUID()}", "PRIVATE").id()!!

        // 非好友：只有 PUBLIC 可见。
        assertEquals(200, call("GET", "/api/posts/$publicId", peer.token).code)
        assertEquals("CONTACTS 对非好友必须 404", 404, call("GET", "/api/posts/$contactsId", peer.token).code)
        assertEquals("PRIVATE 对非好友必须 404", 404, call("GET", "/api/posts/$privateId", peer.token).code)
        val strangerFeed = postIds(peer, author.userId)
        assertTrue("非好友的按作者 feed 必须包含 PUBLIC；实际=$strangerFeed", publicId in strangerFeed)
        assertFalse("CONTACTS 不得出现在非好友 feed；实际=$strangerFeed", contactsId in strangerFeed)
        assertFalse("PRIVATE 不得出现在非好友 feed；实际=$strangerFeed", privateId in strangerFeed)
        // 不可见时交互也必须 404（点赞/评论都先过可见性）。
        assertEquals("不可见动态点赞必须 404", 404, call("POST", "/api/posts/$privateId/like", peer.token).code)
        assertEquals("不可见动态评论必须 404", 404, comment(peer, privateId, "sneaky").code)

        // 成为好友：CONTACTS 可见，PRIVATE 仍不可见。
        makeFriends(author, peer)
        assertEquals("CONTACTS 对好友必须可见", 200, call("GET", "/api/posts/$contactsId", peer.token).code)
        assertEquals("PRIVATE 对好友也必须 404", 404, call("GET", "/api/posts/$privateId", peer.token).code)
        val contactFeed = postIds(peer, author.userId)
        assertTrue("好友 feed 必须包含 PUBLIC；实际=$contactFeed", publicId in contactFeed)
        assertTrue("好友 feed 必须包含 CONTACTS；实际=$contactFeed", contactsId in contactFeed)
        assertFalse("PRIVATE 不得出现在好友 feed；实际=$contactFeed", privateId in contactFeed)

        // 作者自己始终能看到全部三条。
        val ownFeed = postIds(author, author.userId)
        assertTrue("作者 feed 必须包含自己的 PUBLIC", publicId in ownFeed)
        assertTrue("作者 feed 必须包含自己的 CONTACTS", contactsId in ownFeed)
        assertTrue("作者 feed 必须包含自己的 PRIVATE", privateId in ownFeed)
        // 非法可见范围在发布时被拒。
        assertError(publish(author, "bad-visibility", "FRIENDS"), 400, "动态内容无效")
    }

    @Test
    fun onlyTheAuthorCanEditOrDeleteAPostAndEditsArePersisted() {
        val author = login("david@example.com", "u10")
        val peer = login("sunqi@example.com", "u13")
        resetRelationship(author, peer)
        val postId = publish(author, "edit-post-${UUID.randomUUID()}", "PUBLIC").id()!!

        assertError(call("PUT", "/api/posts/$postId", peer.token, """{"content":"hijacked"}"""), 403, "无权编辑该动态")
        assertError(call("DELETE", "/api/posts/$postId", peer.token), 403, "无权删除该动态")

        val newContent = "edited-by-author-${UUID.randomUUID()}"
        val edited = call("PUT", "/api/posts/$postId", author.token, """{"content":"$newContent"}""")
        assertEquals("作者编辑必须 200；body=${edited.body}", 200, edited.code)
        assertEquals(newContent, edited.text("content"))
        assertNotNull("编辑后必须有 editedAt", edited.obj()!!["editedAt"])
        assertEquals("重新读取必须是编辑后内容", newContent, call("GET", "/api/posts/$postId", peer.token).text("content"))

        assertError(call("PUT", "/api/posts/$postId", author.token, """{"content":"x","visibility":"FRIENDS"}"""), 400, "可见范围无效")
        assertError(call("PUT", "/api/posts/$postId", author.token, """{"content":"   "}"""), 400, "动态内容不能为空")
    }

    @Test
    fun commentAuthorshipGovernsEditAndDeleteAndRepliesCarryParentId() {
        val author = login("david@example.com", "u10")
        val commenter = login("sunqi@example.com", "u13")
        val third = login("bob@example.com", "u3")
        resetRelationship(author, commenter)
        val postId = publish(author, "comment-ownership-${UUID.randomUUID()}", "PUBLIC").id()!!

        val commentId = comment(commenter, postId, "belongs-to-commenter").id()!!
        // 第三方不能改/删别人的评论。
        assertError(
            call("PUT", "/api/posts/$postId/comments/$commentId", third.token, """{"content":"hijack"}"""),
            404,
            "评论不存在或无权编辑",
        )
        assertError(
            call("DELETE", "/api/posts/$postId/comments/$commentId", third.token),
            404,
            "评论不存在或无权删除",
        )
        // 发帖人也不能删别人的评论（服务端语义：只有评论作者能删）。
        assertError(
            call("DELETE", "/api/posts/$postId/comments/$commentId", author.token),
            404,
            "评论不存在或无权删除",
        )

        // 评论点赞幂等，且评论作者能在列表里看到 likedByMe。
        val liked = call("POST", "/api/posts/$postId/comments/$commentId/like", third.token)
        assertEquals("评论点赞必须 200；body=${liked.body}", 200, liked.code)
        assertEquals(1, liked.intOr("likeCount", 0))
        val likedAgain = call("POST", "/api/posts/$postId/comments/$commentId/like", third.token)
        assertEquals("重复评论点赞必须幂等", 1, likedAgain.intOr("likeCount", 0))
        val seenByCommenter = comments(commenter, postId).single { it["id"]!!.jsonPrimitive.content == commentId }
        assertEquals(1, seenByCommenter["likeCount"]!!.jsonPrimitive.content.toInt())
        // likedByMe 是「当前请求者是否点过赞」：评论者本人没点赞，默认 false 会被服务端省略。
        assertFalse(
            "评论者本人未点赞，likedByMe 应为 false；实际=$seenByCommenter",
            seenByCommenter["likedByMe"]?.jsonPrimitive?.content?.toBooleanStrictOrNull() ?: false,
        )
        val seenByLiker = comments(third, postId).single { it["id"]!!.jsonPrimitive.content == commentId }
        assertEquals(
            "点赞者视角 likedByMe 必须为 true；实际=$seenByLiker",
            true,
            seenByLiker["likedByMe"]!!.jsonPrimitive.content.toBooleanStrict(),
        )

        // 回复必须带 parentId。
        val reply = comment(author, postId, "reply-to-comment", replyToId = commentId)
        assertEquals("回复评论必须 201；body=${reply.body}", 201, reply.code)
        assertEquals(commentId, reply.text("parentId"))

        // 取消点赞回到 0；评论作者自删后列表只剩回复。
        val unliked = call("DELETE", "/api/posts/$postId/comments/$commentId/like", third.token)
        assertEquals("取消评论点赞必须 200", 200, unliked.code)
        assertEquals(0, unliked.intOr("likeCount", 0))
        assertEquals(200, call("DELETE", "/api/posts/$postId/comments/$commentId", commenter.token).code)
        val remaining = comments(author, postId)
        assertEquals("删除被回复的评论后，回复仍在且 parentId 被置空", 1, remaining.size)
        assertTrue("回复不应被连带删除", remaining.single()["content"]!!.jsonPrimitive.content == "reply-to-comment")
        assertTrue(
            "被回复评论删除后 parentId 应置空",
            remaining.single()["parentId"] == null ||
                remaining.single()["parentId"]!!.jsonPrimitive.content.isBlank(),
        )
    }

    @Test
    fun blockingAnAuthorHidesTheirPostsFromFeedAndDetailUntilUnblocked() {
        val author = login("david@example.com", "u10")
        val viewer = login("sunqi@example.com", "u13")
        resetRelationship(author, viewer)
        val postId = publish(author, "blocked-author-${UUID.randomUUID()}", "PUBLIC").id()!!

        assertEquals(200, call("GET", "/api/posts/$postId", viewer.token).code)
        assertTrue("拉黑前 feed 应包含该动态", postId in postIds(viewer, author.userId))

        assertEquals(200, call("POST", "/api/users/block/${author.userId}", viewer.token).code)
        assertEquals("拉黑作者后详情必须 404", 404, call("GET", "/api/posts/$postId", viewer.token).code)
        assertTrue(
            "拉黑作者后按作者 feed 必须为空",
            postIds(viewer, author.userId).isEmpty(),
        )
        // 作者自己不受影响。
        assertEquals(200, call("GET", "/api/posts/$postId", author.token).code)

        assertEquals(200, call("DELETE", "/api/users/block/${author.userId}", viewer.token).code)
        assertEquals("解除拉黑后详情恢复", 200, call("GET", "/api/posts/$postId", viewer.token).code)
        assertTrue("解除拉黑后 feed 恢复", postId in postIds(viewer, author.userId))
    }
}
