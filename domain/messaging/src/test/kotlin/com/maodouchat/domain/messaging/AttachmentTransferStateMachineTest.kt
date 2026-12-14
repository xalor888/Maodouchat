package com.maodouchat.domain.messaging

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AttachmentTransferStateMachineTest {

    @Test
    fun `uploading can pause and resume`() {
        assertTrue(AttachmentTransferStateMachine.canTransition(TransferStatus.UPLOADING, TransferStatus.PAUSED))
        assertTrue(AttachmentTransferStateMachine.canTransition(TransferStatus.PAUSED, TransferStatus.UPLOADING))
    }

    @Test
    fun `committed and cancelled are terminal`() {
        TransferStatus.entries.forEach { next ->
            assertFalse(AttachmentTransferStateMachine.canTransition(TransferStatus.COMMITTED, next))
            assertFalse(AttachmentTransferStateMachine.canTransition(TransferStatus.CANCELLED, next))
        }
    }

    @Test
    fun `failure can retry from preparing or finalize an already uploaded file`() {
        assertTrue(AttachmentTransferStateMachine.canTransition(TransferStatus.FAILED, TransferStatus.PREPARING))
        assertTrue(AttachmentTransferStateMachine.canTransition(TransferStatus.FAILED, TransferStatus.FINALIZING))
        assertTrue(AttachmentTransferStateMachine.canTransition(TransferStatus.FAILED, TransferStatus.CANCELLED))
        // 未完成上传的失败仍必须重新走 PREPARING，不能直接跳回 UPLOADING
        assertFalse(AttachmentTransferStateMachine.canTransition(TransferStatus.FAILED, TransferStatus.UPLOADING))
    }

    @Test
    fun `normal flow is allowed`() {
        assertTrue(AttachmentTransferStateMachine.canTransition(TransferStatus.PREPARING, TransferStatus.UPLOADING))
        assertTrue(AttachmentTransferStateMachine.canTransition(TransferStatus.UPLOADING, TransferStatus.FINALIZING))
        assertTrue(AttachmentTransferStateMachine.canTransition(TransferStatus.FINALIZING, TransferStatus.COMMITTED))
    }

    @Test
    fun `terminal set pins exactly committed and cancelled`() {
        assertEquals(
            setOf(TransferStatus.COMMITTED, TransferStatus.CANCELLED),
            AttachmentTransferStateMachine.terminal
        )
        // 失败不是终态：它还能从准备阶段重试
        assertFalse(AttachmentTransferStateMachine.terminal.contains(TransferStatus.FAILED))
    }

    @Test
    fun `cancel is reachable before finalizing starts`() {
        listOf(
            TransferStatus.PREPARING,
            TransferStatus.UPLOADING,
            TransferStatus.PAUSED,
            TransferStatus.FAILED,
        ).forEach { from ->
            assertTrue(AttachmentTransferStateMachine.canTransition(from, TransferStatus.CANCELLED), from.name)
        }
        // finalize 一旦开始就只能成功或失败，不再接受取消
        assertFalse(AttachmentTransferStateMachine.canTransition(TransferStatus.FINALIZING, TransferStatus.CANCELLED))
    }

    @Test
    fun `failed only exits to preparing finalizing or cancelled`() {
        val allowed = setOf(
            TransferStatus.PREPARING,
            TransferStatus.FINALIZING,
            TransferStatus.CANCELLED,
        )
        TransferStatus.entries.forEach { next ->
            assertEquals(
                next in allowed,
                AttachmentTransferStateMachine.canTransition(TransferStatus.FAILED, next),
                next.name,
            )
        }
    }

    @Test
    fun `paused upload that already completed may finalize`() {
        // PAUSED 只暂停上传；上传已在暂停竞态中完成时，DAO 的 markReady/retryCompletedUpload
        // 会把 PAUSED 直接固化为 READY 并继续 finalize，因此这条转移必须放行。
        assertTrue(AttachmentTransferStateMachine.canTransition(TransferStatus.PAUSED, TransferStatus.FINALIZING))
        assertTrue(AttachmentTransferStateMachine.canTransition(TransferStatus.PAUSED, TransferStatus.UPLOADING))
        assertFalse(AttachmentTransferStateMachine.canTransition(TransferStatus.PAUSED, TransferStatus.COMMITTED))
    }

    @Test
    fun `self transitions are never allowed`() {
        TransferStatus.entries.forEach { state ->
            assertFalse(AttachmentTransferStateMachine.canTransition(state, state), state.name)
        }
    }

    @Test
    fun `non-terminal states always have an exit, terminal states have none`() {
        val nonTerminal = TransferStatus.entries - AttachmentTransferStateMachine.terminal
        nonTerminal.forEach { from ->
            assertTrue(
                TransferStatus.entries.any { next -> AttachmentTransferStateMachine.canTransition(from, next) },
                from.name
            )
        }
        AttachmentTransferStateMachine.terminal.forEach { from ->
            assertFalse(
                TransferStatus.entries.any { next -> AttachmentTransferStateMachine.canTransition(from, next) },
                from.name
            )
        }
    }
}
