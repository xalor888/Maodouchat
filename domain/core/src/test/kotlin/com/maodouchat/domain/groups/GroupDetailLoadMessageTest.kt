package com.maodouchat.domain.groups

import kotlin.test.Test
import kotlin.test.assertEquals

class GroupDetailLoadMessageTest {

    private fun feedback(serverCode: String?, detail: String? = "internal detail"): GroupMutationFeedback =
        GroupMutationFeedback(
            kind = GroupMutationFeedbackKind.ERROR_PERMISSION,
            action = GroupMutationAction.LOAD,
            detail = detail,
            serverCode = serverCode,
        )

    @Test
    fun `maps known stable server codes to localized message kinds`() {
        assertEquals(
            GroupDetailLoadMessage.ERROR_NOT_MEMBER,
            groupDetailFailureMessage(feedback("GROUP_ACTOR_NOT_MEMBER"), GroupDetailLoadMessage.LOAD_FAILED),
        )
        assertEquals(
            GroupDetailLoadMessage.ERROR_NOT_MEMBER,
            groupDetailFailureMessage(feedback("NOT_PARTICIPANT"), GroupDetailLoadMessage.INVITE_FAILED),
        )
        assertEquals(
            GroupDetailLoadMessage.ERROR_PERMISSION_DENIED,
            groupDetailFailureMessage(feedback("GROUP_PERMISSION_DENIED"), GroupDetailLoadMessage.LOAD_FAILED),
        )
        assertEquals(
            GroupDetailLoadMessage.ERROR_GROUP_NOT_FOUND,
            groupDetailFailureMessage(feedback("GROUP_NOT_FOUND"), GroupDetailLoadMessage.LOAD_FAILED),
        )
        assertEquals(
            GroupDetailLoadMessage.ERROR_GROUP_NOT_FOUND,
            groupDetailFailureMessage(feedback("CHAT_NOT_FOUND"), GroupDetailLoadMessage.INVITE_FAILED),
        )
    }

    @Test
    fun `falls back for unknown or null codes without inspecting detail text`() {
        assertEquals(
            GroupDetailLoadMessage.LOAD_FAILED,
            groupDetailFailureMessage(feedback("UNKNOWN", detail = "GROUP_PERMISSION_DENIED"), GroupDetailLoadMessage.LOAD_FAILED),
        )
        assertEquals(
            GroupDetailLoadMessage.INVITE_FAILED,
            groupDetailFailureMessage(feedback(null, detail = "CHAT_NOT_FOUND"), GroupDetailLoadMessage.INVITE_FAILED),
        )
    }
}
