package com.maodouchat.server

import com.maodouchat.server.plugins.ActivityPubActivities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ActivityPubActivitiesTest {

    private val base = "https://a.test"

    @Test
    fun `parses a well formed follow targeting this instance`() {
        val follow = assertNotNull(
            ActivityPubActivities.parseFollow(
                """{"@context":"https://www.w3.org/ns/activitystreams","id":"https://b.test/f/1","type":"Follow","actor":"https://b.test/u/bob","object":"https://a.test/ap/channels/news"}""",
                base,
            ),
        )
        assertEquals("https://b.test/u/bob", follow.actorUri)
        assertEquals("https://a.test/ap/channels/news", follow.objectUri)
        assertEquals("https://b.test/f/1", follow.activityId)
    }

    @Test
    fun `rejects wrong type non https actor and foreign object`() {
        assertNull(ActivityPubActivities.parseFollow("""{"type":"Undo","actor":"https://b.test/u","object":"https://a.test/ap/channels/news"}""", base))
        assertNull(ActivityPubActivities.parseFollow("""{"type":"Follow","actor":"http://b.test/u","object":"https://a.test/ap/channels/news"}""", base))
        assertNull(ActivityPubActivities.parseFollow("""{"type":"Follow","actor":"/u/bob","object":"https://a.test/ap/channels/news"}""", base))
        assertNull(
            ActivityPubActivities.parseFollow("""{"type":"Follow","actor":"https://b.test/u","object":"https://other.test/ap/channels/news"}""", base),
            "指向别的实例的 Follow 不该按本实例处理",
        )
    }

    @Test
    fun `rejects malformed json and missing fields`() {
        assertNull(ActivityPubActivities.parseFollow("not json", base))
        assertNull(ActivityPubActivities.parseFollow("""{"type":"Follow"}""", base))
        assertNull(ActivityPubActivities.parseFollow("""{"actor":"https://b.test/u","object":"https://a.test/ap/channels/news"}""", base))
        assertNull(ActivityPubActivities.parseFollow("""{"type":"Follow","actor":"https://b.test/u","object":"https://a.test/ap/channels/news"}""", ""))
    }

    @Test
    fun `accept embeds the original follow and keeps a stable field order`() {
        val follow = ActivityPubActivities.FollowActivity(
            activityId = "https://b.test/f/1",
            actorUri = "https://b.test/u/bob",
            objectUri = "https://a.test/ap/channels/news",
        )
        val accept = ActivityPubActivities.buildAccept(follow, "https://a.test/ap/channels/news", "https://a.test/ap/accept/1")

        assertEquals(
            """{"@context":"https://www.w3.org/ns/activitystreams","id":"https://a.test/ap/accept/1","type":"Accept","actor":"https://a.test/ap/channels/news","object":{"id":"https://b.test/f/1","type":"Follow","actor":"https://b.test/u/bob","object":"https://a.test/ap/channels/news"}}""",
            accept,
        )
    }

    @Test
    fun `https uri validation requires scheme and host`() {
        assertTrue(ActivityPubActivities.isHttpsUri("https://a.test/x"))
        assertFalse(ActivityPubActivities.isHttpsUri("http://a.test/x"))
        assertFalse(ActivityPubActivities.isHttpsUri("https://"))
        assertFalse(ActivityPubActivities.isHttpsUri("https://a.test/a b"))
        assertFalse(ActivityPubActivities.isHttpsUri(null))
    }

    @Test
    fun `parses undo wrapping an inline follow`() {
        val undo = assertNotNull(
            ActivityPubActivities.parseUndo(
                """{"type":"Undo","actor":"https://b.test/u/bob","object":{"type":"Follow","actor":"https://b.test/u/bob","object":"https://a.test/ap/channels/news"}}""",
                base,
            ),
        )
        assertEquals("https://b.test/u/bob", undo.actorUri)
        assertEquals("https://a.test/ap/channels/news", undo.followObjectUri)
    }

    @Test
    fun `undo rejects non follow inner type foreign target and malformed bodies`() {
        assertNull(
            ActivityPubActivities.parseUndo(
                """{"type":"Undo","actor":"https://b.test/u/bob","object":{"type":"Like","object":"https://a.test/ap/channels/news"}}""",
                base,
            ),
            "只支持撤销 Follow",
        )
        assertNull(
            ActivityPubActivities.parseUndo(
                """{"type":"Undo","actor":"https://b.test/u/bob","object":{"type":"Follow","object":"https://other.test/ap/channels/news"}}""",
                base,
            ),
        )
        assertNull(ActivityPubActivities.parseUndo("""{"type":"Undo","object":{"type":"Follow","object":"https://a.test/ap/channels/news"}}""", base))
        assertNull(ActivityPubActivities.parseUndo("not json", base))
    }

    @Test
    fun `key id maps to actor uri without fragment`() {
        assertEquals("https://b.test/users/bob", ActivityPubActivities.actorUriFromKeyId("https://b.test/users/bob#main-key"))
        assertEquals("https://b.test/ap/channels/x", ActivityPubActivities.actorUriFromKeyId("https://b.test/ap/channels/x"))
        assertNull(ActivityPubActivities.actorUriFromKeyId("http://b.test/u#k"))
        assertNull(ActivityPubActivities.actorUriFromKeyId("#main-key"))
        assertNull(ActivityPubActivities.actorUriFromKeyId(null))
    }

    @Test
    fun `parses remote actor inbox and rejects non https`() {
        assertEquals(
            "https://b.test/users/bob/inbox",
            ActivityPubActivities.parseActorInbox("""{"id":"https://b.test/users/bob","inbox":"https://b.test/users/bob/inbox"}"""),
        )
        assertNull(ActivityPubActivities.parseActorInbox("""{"id":"https://b.test/users/bob"}"""), "缺 inbox 必须返回 null")
        assertNull(ActivityPubActivities.parseActorInbox("""{"inbox":"http://b.test/inbox"}"""), "非 https 必须拒绝")
        assertNull(ActivityPubActivities.parseActorInbox("not json"))
    }

    @Test
    fun `parses incoming accept for a follow we sent`() {
        // 本实例 b.test 曾 Follow 对端 a.test 的频道 news；a.test 回 Accept。
        // 判定依据是「内层 Follow 的 actor（关注者）属于本实例」，而不是 object。
        val accept = assertNotNull(
            ActivityPubActivities.parseAccept(
                """{"type":"Accept","actor":"https://a.test/ap/channels/news","object":{"type":"Follow","actor":"https://b.test/users/bob","object":"https://a.test/ap/channels/news"}}""",
                "https://b.test",
            ),
        )
        assertEquals("https://a.test/ap/channels/news", accept.actorUri, "Accept 的 actor 是接受方（对端）")
        assertEquals("https://a.test/ap/channels/news", accept.followObjectUri, "被关注的是对端频道")
    }

    @Test
    fun `accept rejects foreign follower wrong type and non follow object`() {
        val localBase = "https://b.test"
        fun accept(actor: String, innerType: String, follower: String, target: String) =
            """{"type":"Accept","actor":"$actor","object":{"type":"$innerType","actor":"$follower","object":"$target"}}"""

        assertNull(
            ActivityPubActivities.parseAccept(accept("https://a.test/x", "Follow", "https://other.test/u/z", "https://a.test/x"), localBase),
            "关注者不在本实例 → 这不是在接受我们的 Follow",
        )
        assertNull(
            ActivityPubActivities.parseAccept(accept("https://a.test/x", "Like", "https://b.test/u/bob", "https://a.test/x"), localBase),
            "内层必须是 Follow",
        )
        assertNull(
            ActivityPubActivities.parseAccept(accept("http://a.test/x", "Follow", "https://b.test/u/bob", "https://a.test/x"), localBase),
            "http actor 必须拒绝",
        )
        assertNull(
            ActivityPubActivities.parseAccept(
                """{"type":"Follow","actor":"https://a.test/u/x","object":{"type":"Follow","actor":"https://b.test/u/bob","object":"https://a.test/x"}}""",
                localBase,
            ),
            "type 必须是 Accept",
        )
        assertNull(ActivityPubActivities.parseAccept("not json", localBase))
    }

    @Test
    fun `buildFollow produces a stable payload and rejects invalid inputs`() {
        assertEquals(
            """{"@context":"https://www.w3.org/ns/activitystreams","id":"https://a.test/f/1","type":"Follow","actor":"https://a.test/ap/channels/news","object":"https://b.test/users/bob"}""",
            ActivityPubActivities.buildFollow("https://a.test/ap/channels/news", "https://b.test/users/bob", "https://a.test/f/1"),
        )
        assertNull(ActivityPubActivities.buildFollow("http://a.test/x", "https://b.test/u", "https://a.test/f/1"), "actor 必须 https")
        assertNull(ActivityPubActivities.buildFollow("https://a.test/x", "https://b.test/u", "not-a-uri"), "id 必须 https URI")
        assertNull(ActivityPubActivities.buildFollow("https://a.test/x", "https://a.test/x", "https://a.test/f/1"), "不能关注自己")
    }
}
