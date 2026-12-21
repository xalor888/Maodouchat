package com.maodouchat.feature.matrix.domain

/**
 * Platform-free mirror of the Rust SDK's `TimelineDiff` family.
 *
 * Keeping the reducer independent from `org.matrix.rustcomponents.sdk` means
 * the ordering rules (append / set / remove / reset) can be exercised by JVM
 * unit tests, while [com.maodouchat.feature.matrix.data.MatrixRustSdk] only
 * translates SDK objects into these updates.
 */
sealed interface MatrixTimelineUpdate {
    data class Append(val values: List<MatrixMessage>) : MatrixTimelineUpdate
    data class PushBack(val value: MatrixMessage) : MatrixTimelineUpdate
    data class PushFront(val value: MatrixMessage) : MatrixTimelineUpdate
    data class Insert(val index: Int, val value: MatrixMessage) : MatrixTimelineUpdate
    data class Set(val index: Int, val value: MatrixMessage) : MatrixTimelineUpdate
    data class Remove(val index: Int) : MatrixTimelineUpdate
    data class Truncate(val length: Int) : MatrixTimelineUpdate
    data class Reset(val values: List<MatrixMessage>) : MatrixTimelineUpdate
    data object PopBack : MatrixTimelineUpdate
    data object PopFront : MatrixTimelineUpdate
    data object Clear : MatrixTimelineUpdate
}

fun List<MatrixMessage>.applyTimelineUpdate(update: MatrixTimelineUpdate): List<MatrixMessage> {
    val result = toMutableList()
    when (update) {
        is MatrixTimelineUpdate.Append -> result.addAll(update.values)
        is MatrixTimelineUpdate.PushBack -> result.add(update.value)
        is MatrixTimelineUpdate.PushFront -> result.add(0, update.value)
        is MatrixTimelineUpdate.Insert ->
            if (update.index in 0..result.size) result.add(update.index, update.value)
        is MatrixTimelineUpdate.Set ->
            if (update.index in result.indices) result[update.index] = update.value
        is MatrixTimelineUpdate.Remove ->
            if (update.index in result.indices) result.removeAt(update.index)
        is MatrixTimelineUpdate.Truncate ->
            if (update.length in 0..result.size) result.subList(update.length, result.size).clear()
        is MatrixTimelineUpdate.Reset -> {
            result.clear()
            result.addAll(update.values)
        }
        MatrixTimelineUpdate.PopBack -> if (result.isNotEmpty()) result.removeAt(result.lastIndex)
        MatrixTimelineUpdate.PopFront -> if (result.isNotEmpty()) result.removeAt(0)
        MatrixTimelineUpdate.Clear -> result.clear()
    }
    return result.reconcileLocalEchoes()
}

fun List<MatrixMessage>.applyTimelineUpdates(updates: List<MatrixTimelineUpdate>): List<MatrixMessage> =
    updates.fold(this) { items, update -> items.applyTimelineUpdate(update) }

/**
 * The SDK can expose a local transaction item and then the remote echo as two
 * separate timeline entries. Once the real event is present, the optimistic
 * "sending" row with the same sender/body is redundant; failed sends are kept
 * so the UI can still show the failure state.
 */
fun List<MatrixMessage>.reconcileLocalEchoes(): List<MatrixMessage> {
    val remoteKeys = filterNot { it.eventId.startsWith("local-") }
        .map { it.senderId to it.body }
        .toSet()
    return filterNot { message ->
        message.eventId.startsWith("local-") &&
            message.sendState != MatrixMessage.SendState.FAILED &&
            (message.senderId to message.body) in remoteKeys
    }
}
