package com.maodouchat.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChannelFederationPolicyTest {

    @Test
    fun `parseFollowers reads actor uri and optional name`() {
        val rows = ChannelFederationPolicy.parseFollowers(
            """{"channelActorUri":"https://a.test/ap/channels/news","followers":[{"id":"f1","actorUri":"https://b.test/users/bob","actorName":"Bob","followedAt":1},{"id":"f2","actorUri":"https://c.test/users/carol","followedAt":2}]}"""
        )
        assertEquals(2, rows.size)
        assertEquals("https://b.test/users/bob", rows[0].actorUri)
        assertEquals("Bob", rows[0].actorName)
        assertNull(rows[1].actorName)
    }

    @Test
    fun `parseFollowers tolerates bad json and rows without actor uri`() {
        assertTrue(ChannelFederationPolicy.parseFollowers("not json").isEmpty())
        assertTrue(ChannelFederationPolicy.parseFollowers("""{"followers":[{"id":"x"}]}""").isEmpty())
        assertTrue(ChannelFederationPolicy.parseFollowers("""{"channelActorUri":"x"}""").isEmpty())
    }

    @Test
    fun `parseFollowing maps status to accepted flag`() {
        val rows = ChannelFederationPolicy.parseFollowing(
            """{"following":[{"id":"g1","actorUri":"https://b.test/users/bob","status":"ACCEPTED"},{"id":"g2","actorUri":"https://c.test/users/carol","status":"PENDING"}]}"""
        )
        assertEquals(2, rows.size)
        assertTrue(rows[0].accepted)
        assertFalse(rows[1].accepted)
        assertEquals("PENDING", rows[1].status)
    }

    @Test
    fun `isAcceptableActorUri mirrors server rule`() {
        assertTrue(ChannelFederationPolicy.isAcceptableActorUri("https://b.test/users/bob"))
        assertFalse(ChannelFederationPolicy.isAcceptableActorUri("http://b.test/users/bob"))
        assertFalse(ChannelFederationPolicy.isAcceptableActorUri("https://"))
        assertFalse(ChannelFederationPolicy.isAcceptableActorUri("https://b.test/ users/bob"))
        assertFalse(ChannelFederationPolicy.isAcceptableActorUri("https://x.test/" + "a".repeat(600)))
        assertFalse(ChannelFederationPolicy.isAcceptableActorUri(""))
    }

    @Test
    fun `parseFollowAccepted needs ok true and activity id`() {
        assertEquals("https://a.test/ap/follow/1", ChannelFederationPolicy.parseFollowAccepted("""{"ok":true,"activityId":"https://a.test/ap/follow/1"}"""))
        assertNull(ChannelFederationPolicy.parseFollowAccepted("""{"ok":false,"activityId":"x"}"""))
        assertNull(ChannelFederationPolicy.parseFollowAccepted("""{"ok":true}"""))
        assertNull(ChannelFederationPolicy.parseFollowAccepted("garbage"))
    }
}
