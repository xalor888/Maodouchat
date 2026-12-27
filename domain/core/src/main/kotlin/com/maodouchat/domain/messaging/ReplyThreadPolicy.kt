package com.maodouchat.domain.messaging

import com.maodouchat.core.model.Message

/**
 * 消息回复话题串（reply thread）的纯策略：本地回复计数与整串构建。
 *
 * 回复关系由 [Message.meta] 的 `replyToId` 表达，被回复消息的 id。回复可以嵌套
 * （回复的回复），嵌套回复的 `replyToId` 指向其父回复，但同属根消息的同一个串。
 *
 * 计数口径：收到与发出都算，只统计直接回复（`replyToId == 根 id`）的条数，
 * 与 Telegram 消息旁的回复数徽章一致。构建整串时递归收齐所有后代（含嵌套）。
 */
object ReplyThreadPolicy {

    /**
     * 按 reply 关系统计每条根消息的直接回复条数。
     * 0 条回复的根消息不会出现在结果里（调用方据此不显示徽章）。
     */
    fun replyCounts(messages: List<Message>): Map<String, Int> {
        val counts = HashMap<String, Int>(messages.size)
        for (message in messages) {
            val replyToId = message.parsedMeta().replyToId ?: continue
            counts[replyToId] = (counts[replyToId] ?: 0) + 1
        }
        return counts
    }

    /**
     * 构建话题串：根消息 + 全部后代回复，按时间升序。
     *
     * 后代包含嵌套回复（回复的回复），它们通过 replyToId 链最终指向根。
     * 根消息允许不在 [replies] 中（被删除后的降级场景）：调用方仍用传入的
     * [root] 占位，后代照常收齐，保证串仍能打开。
     */
    fun buildThread(root: Message, replies: List<Message>): List<Message> {
        val byId = HashMap<String, Message>(replies.size + 1)
        val childrenByParent = HashMap<String, MutableList<Message>>()
        for (message in replies) {
            byId[message.id] = message
            val replyToId = message.parsedMeta().replyToId ?: continue
            childrenByParent.getOrPut(replyToId) { ArrayList() }.add(message)
        }

        val threadIds = LinkedHashSet<String>()
        threadIds.add(root.id)
        val queue = ArrayDeque<String>()
        queue.addLast(root.id)
        while (queue.isNotEmpty()) {
            val parentId = queue.removeFirst()
            val children = childrenByParent[parentId] ?: continue
            for (child in children) {
                if (threadIds.add(child.id)) {
                    queue.addLast(child.id)
                }
            }
        }

        return threadIds.mapNotNull { id ->
            if (id == root.id) root else byId[id]
        }.sortedBy { it.timestamp }
    }

    /**
     * 每条回复在串内的缩进层级：根 = 0，直接回复 = 1，回复的回复 = 2……最多 4 层。
     * 用于串视图的缩进/分组；找不到父链（父被删）时退回 1。
     */
    fun replyDepths(root: Message, replies: List<Message>): Map<String, Int> {
        val byId = replies.associateBy { it.id }
        val resolved = HashMap<String, Int>(replies.size + 1)
        resolved[root.id] = 0
        val depths = HashMap<String, Int>(replies.size + 1)
        depths[root.id] = 0
        for (reply in replies) {
            if (reply.id == root.id) continue
            resolved[reply.id]?.let {
                depths[reply.id] = it
                continue
            }
            val chain = ArrayList<String>()
            val visited = HashSet<String>()
            var currentId: String? = reply.id
            var baseDepth = 0
            var cyclic = false
            while (currentId != null) {
                val cached = resolved[currentId]
                if (cached != null) {
                    baseDepth = cached
                    break
                }
                if (!visited.add(currentId)) {
                    cyclic = true
                    break
                }
                chain.add(currentId)
                val parent = byId[currentId]?.parsedMeta()?.replyToId
                if (parent == null || parent == root.id || parent !in byId) {
                    baseDepth = 0
                    break
                }
                currentId = parent
            }
            if (cyclic) {
                depths[reply.id] = 1
            } else {
                for (index in chain.lastIndex downTo 0) {
                    baseDepth = (baseDepth + 1).coerceAtMost(MAX_INDENT_DEPTH)
                    val nodeId = chain[index]
                    resolved[nodeId] = baseDepth
                    depths[nodeId] = baseDepth
                }
            }
        }
        return depths
    }

    private const val MAX_INDENT_DEPTH = 4
}
