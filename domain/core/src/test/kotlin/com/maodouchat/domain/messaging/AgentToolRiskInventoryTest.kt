package com.maodouchat.domain.messaging

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 工具权限的区分只靠目录里的 Risk：READ 直接执行，WRITE/SEND 必须经用户审批。
 * 这里把 53 个工具的副作用清单钉死，新增/改级必须显式改本测试而不是悄悄放宽。
 */
class AgentToolRiskInventoryTest {

    @Test
    fun `catalog risk inventory is pinned`() {
        assertEquals(53, AgentToolPolicy.tools.size)
        assertEquals(21, AgentToolPolicy.tools.count { it.risk == Risk.READ })
        assertEquals(31, AgentToolPolicy.tools.count { it.risk == Risk.WRITE })
        assertEquals(1, AgentToolPolicy.tools.count { it.risk == Risk.SEND })
        assertEquals(
            AgentToolPolicy.tools.size,
            AgentToolPolicy.tools.map { it.name }.distinct().size,
            "duplicate tool names make the approval lookup ambiguous"
        )
    }

    @Test
    fun `every side effect tool requires user approval`() {
        AgentToolPolicy.tools.filter { it.risk != Risk.READ }.forEach { spec ->
            assertEquals(
                Approval.NEED_USER,
                AgentToolPolicy.approvalFor(spec.name, emptyMap()),
                "${spec.name} has a side effect but is not user-approved"
            )
        }
    }

    @Test
    fun `no destructive looking tool is classified as read only`() {
        val destructive = listOf(
            "send_", "delete_", "remove_", "update_", "create_", "add_", "rename_",
            "set_", "mute_", "star_", "pin_", "revoke_", "react_", "mark_", "unblock_", "block_"
        )
        AgentToolPolicy.tools
            .filter { spec -> destructive.any { spec.name.startsWith(it) } }
            .forEach { spec ->
                assertTrue(
                    spec.risk != Risk.READ,
                    "${spec.name} looks like a side effect but is risk=READ"
                )
            }
    }

    @Test
    fun `unknown tool is denied even with a token`() {
        assertEquals(Approval.DENY, AgentToolPolicy.approvalFor("dump_host_sql", emptyMap()))
    }
}
