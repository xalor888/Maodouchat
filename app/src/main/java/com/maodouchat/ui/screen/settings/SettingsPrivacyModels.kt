package com.maodouchat.ui.screen.settings

import com.maodouchat.core.model.PresenceExceptionsDto
import com.maodouchat.core.model.UserDto

internal enum class PresenceExceptionMode {
    DEFAULT,
    ALLOW,
    DENY,
}

internal data class PresenceExceptionsPayload(
    val allow: List<String>,
    val deny: List<String>,
)

internal data class PresenceExceptionsLoadData(
    val friends: List<UserDto>,
    val exceptions: PresenceExceptionsDto,
)

internal fun buildPresenceExceptionModes(
    allow: List<String>,
    deny: List<String>,
): Map<String, PresenceExceptionMode> {
    val result = linkedMapOf<String, PresenceExceptionMode>()
    allow.asSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .forEach { result[it] = PresenceExceptionMode.ALLOW }
    deny.asSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .forEach { result[it] = PresenceExceptionMode.DENY }
    return result
}

internal fun presenceExceptionModeFor(
    userId: String,
    modes: Map<String, PresenceExceptionMode>,
): PresenceExceptionMode = modes[userId.trim()] ?: PresenceExceptionMode.DEFAULT

internal fun withPresenceExceptionMode(
    modes: Map<String, PresenceExceptionMode>,
    userId: String,
    mode: PresenceExceptionMode,
): Map<String, PresenceExceptionMode> {
    val key = userId.trim()
    if (key.isEmpty()) return modes
    return if (mode == PresenceExceptionMode.DEFAULT) {
        modes - key
    } else {
        modes + (key to mode)
    }
}

internal fun buildPresenceExceptionsPayload(
    modes: Map<String, PresenceExceptionMode>,
): PresenceExceptionsPayload {
    val allow = linkedSetOf<String>()
    val deny = linkedSetOf<String>()
    modes.forEach { (rawId, mode) ->
        val id = rawId.trim()
        if (id.isEmpty()) return@forEach
        when (mode) {
            PresenceExceptionMode.ALLOW -> allow += id
            PresenceExceptionMode.DENY -> deny += id
            PresenceExceptionMode.DEFAULT -> Unit
        }
    }
    allow.removeAll(deny)
    return PresenceExceptionsPayload(
        allow = allow.toList(),
        deny = deny.toList(),
    )
}

internal fun filterBlockedDialogUsers(
    users: List<UserDto>,
    query: String,
): List<UserDto> {
    val trimmedQuery = query.trim()
    if (trimmedQuery.isEmpty()) return users
    return users.filter { user ->
        user.name.contains(trimmedQuery, ignoreCase = true) ||
            user.id.contains(trimmedQuery, ignoreCase = true) ||
            user.status.contains(trimmedQuery, ignoreCase = true)
    }
}
