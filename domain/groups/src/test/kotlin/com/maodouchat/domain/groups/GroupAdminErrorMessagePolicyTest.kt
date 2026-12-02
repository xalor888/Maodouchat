package com.maodouchat.domain.groups

import com.maodouchat.core.model.ApiException
import com.maodouchat.core.model.ApiFailureKind
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals

class GroupAdminErrorMessagePolicyTest {
    private fun api(code: String) =
        ApiException(kind = ApiFailureKind.HTTP, statusCode = 403, serverMessage = code, serverCode = code)

    @Test
    fun `dissolve failures map stable codes to localized kinds`() {
        assertEquals(
            GroupMutationMessage.DISSOLVE_NOT_OWNER,
            GroupAdminErrorMessagePolicy.dissolveFailure(api("GROUP_PERMISSION_DENIED")),
        )
        assertEquals(
            GroupMutationMessage.DISSOLVE_NOT_OWNER,
            GroupAdminErrorMessagePolicy.dissolveFailure(api("GROUP_ACTOR_NOT_MEMBER")),
        )
        assertEquals(
            GroupMutationMessage.DISSOLVE_CONFIRMATION_REQUIRED,
            GroupAdminErrorMessagePolicy.dissolveFailure(api("GROUP_DISSOLVE_CONFIRMATION_REQUIRED")),
        )
        assertEquals(
            GroupMutationMessage.DISSOLVE_FAILED,
            GroupAdminErrorMessagePolicy.dissolveFailure(api("GROUP_NOT_FOUND")),
        )
        assertEquals(
            GroupMutationMessage.DISSOLVE_FAILED,
            GroupAdminErrorMessagePolicy.dissolveFailure(IOException("offline")),
        )
    }

    @Test
    fun `member limit failures map stable codes to localized kinds`() {
        assertEquals(
            GroupMutationMessage.MEMBER_LIMIT_INVALID,
            GroupAdminErrorMessagePolicy.memberLimitFailure(api("GROUP_MEMBER_LIMIT_INVALID")),
        )
        assertEquals(
            GroupMutationMessage.MEMBER_LIMIT_NO_PERMISSION,
            GroupAdminErrorMessagePolicy.memberLimitFailure(api("GROUP_PERMISSION_DENIED")),
        )
        assertEquals(
            GroupMutationMessage.MEMBER_LIMIT_NO_PERMISSION,
            GroupAdminErrorMessagePolicy.memberLimitFailure(api("GROUP_ACTOR_NOT_MEMBER")),
        )
        assertEquals(
            GroupMutationMessage.MEMBER_LIMIT_FAILED,
            GroupAdminErrorMessagePolicy.memberLimitFailure(RuntimeException("boom")),
        )
    }
}
