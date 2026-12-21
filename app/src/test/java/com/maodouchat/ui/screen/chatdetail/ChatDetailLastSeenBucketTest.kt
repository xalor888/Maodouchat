package com.maodouchat.ui.screen.chatdetail

import com.maodouchat.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 服务端 `UserResponse.lastSeenBucket` 模糊档位到客户端文案资源的映射规则。
 */
class ChatDetailLastSeenBucketTest {

    @Test
    fun knownVisibleBucketsMapToDedicatedResources() {
        assertEquals(R.string.user_last_seen_recently, lastSeenBucketLabelResId("RECENTLY"))
        assertEquals(R.string.user_last_seen_within_week, lastSeenBucketLabelResId("WITHIN_WEEK"))
        assertEquals(R.string.user_last_seen_within_month, lastSeenBucketLabelResId("WITHIN_MONTH"))
        assertEquals(R.string.user_last_seen_long_ago, lastSeenBucketLabelResId("LONG_AGO"))
    }

    @Test
    fun matchingIsCaseAndWhitespaceTolerant() {
        assertEquals(R.string.user_last_seen_recently, lastSeenBucketLabelResId("  recently "))
        assertEquals(R.string.user_last_seen_within_week, lastSeenBucketLabelResId("within_week"))
    }

    @Test
    fun hiddenUnknownBlankAndFutureValuesFallbackToNull() {
        assertNull(lastSeenBucketLabelResId("HIDDEN"))
        assertNull(lastSeenBucketLabelResId("UNKNOWN"))
        assertNull(lastSeenBucketLabelResId("hidden"))
        assertNull(lastSeenBucketLabelResId(null))
        assertNull(lastSeenBucketLabelResId(""))
        assertNull(lastSeenBucketLabelResId("   "))
        assertNull(lastSeenBucketLabelResId("SOME_FUTURE_BUCKET"))
    }
}
