package com.maodouchat.feature.matrix.domain

data class MatrixNotificationPagePlan(
    val subscribe: List<String> = emptyList(),
    val unsubscribe: List<String> = emptyList(),
    val active: List<String> = emptyList(),
)

/**
 * Pages room-notification timeline subscriptions instead of hard-capping the
 * whole account at 30 rooms. Each update adds at most [pageSize] new rooms and
 * keeps at most [maxActive] timelines alive (oldest room is evicted first), so
 * a 100-room account is covered over four pages without unbounded resources.
 */
class MatrixNotificationTimelinePager(
    private val pageSize: Int = 30,
    private val maxActive: Int = 90,
) {
    private val active = LinkedHashSet<String>()

    fun update(allRoomIds: List<String>): MatrixNotificationPagePlan {
        val available = allRoomIds.distinct()
        val availableSet = available.toSet()
        val unsubscribe = active.filter { it !in availableSet }
        unsubscribe.forEach(active::remove)

        val subscribe = available
            .asSequence()
            .filterNot(active::contains)
            .take(pageSize)
            .toList()
        subscribe.forEach(active::add)

        val evicted = mutableListOf<String>()
        while (active.size > maxActive) {
            val oldest = active.first()
            active.remove(oldest)
            evicted += oldest
        }

        return MatrixNotificationPagePlan(
            subscribe = subscribe,
            unsubscribe = unsubscribe + evicted,
            active = active.toList(),
        )
    }

    fun reset() {
        active.clear()
    }

    fun activeRoomIds(): List<String> = active.toList()
}
