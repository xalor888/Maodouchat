package com.maodouchat.crypto

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.crypto.SignalDeviceIdRecoveryPolicy
import com.maodouchat.core.crypto.SignalExchangeException
import com.maodouchat.core.crypto.SignalExchangeFailure
import com.maodouchat.data.local.AppDatabase
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class SignalDeviceIdCoordinatorTest {

    private lateinit var database: AppDatabase

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            AppDatabase::class.java,
        ).build()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun serverBoundSlotIsAdoptedAndPersistedOnlyAfterUploadSucceeds() = runTest {
        val context = context(localDeviceId = 9)
        val coordinator = SignalDeviceIdCoordinator(context)
        coordinator.verifyPublication = { Result.success(Unit) }
        coordinator.occupiedDeviceIdsFetcher = { Result.success(setOf(7, 8)) }
        val requested = mutableListOf<Int>()
        var calls = 0

        val result = coordinator.uploadKeysWithDeviceIdRecovery("token") { deviceId ->
            requested += deviceId
            if (calls++ == 0) {
                Result.failure(
                    SignalExchangeException(
                        failure = SignalExchangeFailure.HTTP,
                        statusCode = 409,
                        serverCode = SignalDeviceIdRecoveryPolicy.DEVICE_SESSION_SLOT_MISMATCH_CODE,
                        boundDeviceId = 7,
                    )
                )
            } else {
                Result.success(Unit)
            }
        }

        assertTrue(result.isSuccess, result.exceptionOrNull()?.toString())
        assertEquals(listOf(9, 7), requested, "只能按服务端绑定槽位重试，不能随机换槽")
        assertEquals(7, context.localDeviceId)
        assertEquals("7", persistedDeviceId(context.currentUserId!!))
    }

    @Test
    fun failedRecoveryNeverPersistsTheCandidateSlotEarly() = runTest {
        val context = context(localDeviceId = 9)
        val coordinator = SignalDeviceIdCoordinator(context)
        coordinator.verifyPublication = { Result.success(Unit) }
        coordinator.occupiedDeviceIdsFetcher = { Result.success(setOf(7)) }
        val requested = mutableListOf<Int>()

        val result = coordinator.uploadKeysWithDeviceIdRecovery("token") { deviceId ->
            requested += deviceId
            Result.failure(identityMismatch())
        }

        assertTrue(result.isFailure)
        assertEquals(9, requested.first())
        assertTrue(requested.size <= 2, "单轮最多两次，必须低于服务端 3 次吊销阈值")
        assertEquals(9, context.localDeviceId, "上传失败时不得提前改写 localDeviceId")
        assertNull(persistedDeviceId(context.currentUserId!!), "上传失败时不得持久化候选槽位")
    }

    @Test
    fun legacySessionConflictStopsWithoutChangingTheDeviceId() = runTest {
        val context = context(localDeviceId = 9)
        val coordinator = SignalDeviceIdCoordinator(context)
        var verified = false
        coordinator.verifyPublication = {
            verified = true
            Result.success(Unit)
        }
        val requested = mutableListOf<Int>()

        val result = coordinator.uploadKeysWithDeviceIdRecovery("token") { deviceId ->
            requested += deviceId
            Result.failure(
                SignalExchangeException(
                    failure = SignalExchangeFailure.HTTP,
                    statusCode = 409,
                    serverCode = SignalDeviceIdRecoveryPolicy.DEVICE_SESSION_CONFLICT_CODE,
                )
            )
        }

        assertTrue(result.isFailure)
        assertEquals(listOf(9), requested, "旧会话冲突没有释放绑定，不得试第二个随机槽位")
        assertEquals(9, context.localDeviceId)
        assertNull(persistedDeviceId(context.currentUserId!!))
        assertTrue(!verified)
    }

    private fun context(localDeviceId: Int): SignalProtocolContext =
        SignalProtocolContext(database.signalKeyDao(), database.identityTrustDao()).also {
            it.currentUserId = "u1"
            it.generateIdentityKeys()
            it.localDeviceId = localDeviceId
            it.identityRestoredFromStore = false
        }

    private suspend fun persistedDeviceId(userId: String): String? =
        database.signalKeyDao().getKey("user:$userId:device_id")?.keyData

    private fun identityMismatch(): SignalExchangeException =
        SignalExchangeException(
            failure = SignalExchangeFailure.HTTP,
            statusCode = 409,
            serverCode = SignalDeviceIdRecoveryPolicy.DEVICE_IDENTITY_MISMATCH_CODE,
        )
}
