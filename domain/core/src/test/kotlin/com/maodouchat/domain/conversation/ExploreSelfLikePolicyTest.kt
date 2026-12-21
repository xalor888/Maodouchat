package com.maodouchat.domain.conversation

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ExploreSelfLikePolicyTest {

    @Test
    fun `post author cannot like their own post`() {
        assertTrue(ExploreSelfLikePolicy.isSelfLike("user-a", "user-a"))
    }

    @Test
    fun `other users and missing ids are not self likes`() {
        assertFalse(ExploreSelfLikePolicy.isSelfLike("user-a", "user-b"))
        assertFalse(ExploreSelfLikePolicy.isSelfLike("", "user-a"))
        assertFalse(ExploreSelfLikePolicy.isSelfLike("user-a", ""))
    }
}
