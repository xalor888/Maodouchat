package com.maodouchat.domain.conversation

// 自赞判定：服务端会拒绝（中文原文），客户端先拦截并给出本地化文案。
object ExploreSelfLikePolicy {
    fun isSelfLike(currentUserId: String, authorId: String): Boolean =
        currentUserId.isNotBlank() && currentUserId == authorId
}
