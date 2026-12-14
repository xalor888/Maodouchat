package com.maodouchat.e2e

import android.util.Base64
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.maodouchat.core.model.AuthResponse
import com.maodouchat.crypto.SignalKeyExchange
import com.maodouchat.crypto.SignalProtocol
import com.maodouchat.data.local.AppDatabase
import com.maodouchat.network.ApiService
import com.maodouchat.network.TokenManager
import com.maodouchat.network.api.AuthApiClient
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.signal.libsignal.protocol.ecc.Curve
import java.util.UUID

/**
 * W26 双设备 / 重置会话 E2E。
 *
 * 复现修复前的死循环：auth session 已绑定槽位 A，本机 `localDeviceId` 漂移成 B。
 * 旧服务端把「槽位不一致」回成 `DEVICE_SESSION_CONFLICT`，旧客户端据此随机换到未释放的
 * C，第二次上传再冲突，最后把整枚本地加密状态判死。修复后服务端返回真实绑定槽位 A，
 * 客户端先对齐 A 再重传，会话和本地 identity 都保留。
 *
 * 本类还覆盖设备身份重置后的重新绑定：重置只解绑会话，不吊销登录态；下一次自愈必须
 * 能在同一枚 token 上成功，而不是 401 / 清库。
 */
@RunWith(AndroidJUnit4::class)
class DeviceSlotRecoveryHttpE2ETest {

    private val databases = mutableListOf<AppDatabase>()

    @Before
    fun requireE2eServer() {
        val enabled = InstrumentationRegistry.getArguments().getString("e2eHttp")
        org.junit.Assume.assumeTrue(
            "需要真服务端：请用 scripts/two-device-http-e2e.sh 运行（会注入 e2eHttp=1 与服务端地址）",
            enabled == "1",
        )
    }

    @After
    fun closeDatabases() {
        databases.forEach { runCatching { it.close() } }
        databases.clear()
        ApiService.clearSessionTokens()
        runCatching { TokenManager.getInstance(ApplicationProvider.getApplicationContext()).clear() }
    }

    private fun freshDatabase(): AppDatabase =
        Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            AppDatabase::class.java,
        ).build().also { databases += it }

    private fun useSession(auth: AuthResponse) {
        ApiService.clearSessionTokens()
        TokenManager.getInstance(ApplicationProvider.getApplicationContext()).saveAuthSession(
            token = auth.token,
            refreshToken = auth.refreshToken,
            userId = auth.userId,
            accessTokenExpiresAt = auth.expiresAt,
            refreshTokenExpiresAt = auth.refreshExpiresAt,
        )
    }

    @Test
    fun staleBoundSlotIsReconciledAndResetKeepsTheSessionAlive() = runBlocking {
        val suffix = UUID.randomUUID().toString().take(12)
        val email = "w26-$suffix@example.test"
        val password = "password123"
        val account = AuthApiClient.register("W26 $suffix", email, password).getOrThrow()

        useSession(account)
        val primaryDb = freshDatabase()
        val primary = SignalProtocol(
            primaryDb.signalKeyDao(),
            primaryDb.identityTrustDao(),
        )
        assertTrue("首设备初始化必须成功", primary.initialize(account.token, account.userId))
        val primaryDeviceId = primary.context.localDeviceId

        val second = AuthApiClient.login(email, password, "").getOrThrow()
        val secondaryDb = freshDatabase()
        val secondary = SignalProtocol(
            secondaryDb.signalKeyDao(),
            secondaryDb.identityTrustDao(),
        )
        useSession(second)
        assertTrue("第二台设备初始化必须成功", secondary.initialize(second.token, account.userId))
        val boundDeviceId = secondary.context.localDeviceId
        assertTrue("两台设备必须拿到不同槽位", boundDeviceId != primaryDeviceId)
        confirmSecondDevice(account, second, primary, primaryDeviceId, boundDeviceId)
        assertTrue("审批后重新初始化必须成功", secondary.initialize(second.token, account.userId))

        val identityBeforeRecovery = Base64.encodeToString(
            secondary.context.identityKeyPair.publicKey.serialize(),
            Base64.NO_WRAP,
        )
        val staleDeviceId = (2..255).first {
            it != primaryDeviceId && it != boundDeviceId
        }
        secondary.context.localDeviceId = staleDeviceId

        assertTrue(
            "绑定槽位漂移必须用同一枚会话自愈，不能随机换槽后清本地加密库",
            secondary.recoverFromConflict(second.token),
        )
        assertEquals(
            "客户端必须回到服务端绑定的槽位，而不是随机新槽位",
            boundDeviceId,
            secondary.context.localDeviceId,
        )
        assertEquals(
            "自愈不得改写本地 identity",
            identityBeforeRecovery,
            Base64.encodeToString(
                secondary.context.identityKeyPair.publicKey.serialize(),
                Base64.NO_WRAP,
            ),
        )

        useSession(second)
        val devicesAfterRecovery = SignalKeyExchange
            .fetchDevices(second.token, account.userId, boundDeviceId)
            .getOrThrow()
        assertTrue(
            "自愈后原 token 必须仍可用，且两台设备都还在",
            devicesAfterRecovery.map { it.deviceId }.containsAll(listOf(primaryDeviceId, boundDeviceId)),
        )

        ApiService.resetDeviceIdentity(second.token, password).getOrThrow()
        val afterResetDeviceId = (2..255).first {
            it != staleDeviceId && it != primaryDeviceId && it != boundDeviceId
        }
        secondary.context.localDeviceId = afterResetDeviceId
        assertTrue(
            "设备身份重置只解绑，不应让同一枚登录态无法重新注册",
            secondary.recoverFromConflict(second.token),
        )
        assertEquals(afterResetDeviceId, secondary.context.localDeviceId)
        val devicesAfterReset = SignalKeyExchange
            .fetchDevices(second.token, account.userId, afterResetDeviceId)
            .getOrThrow()
        assertEquals(
            "重置后应以同一 identity 重新发布一台设备",
            setOf(afterResetDeviceId),
            devicesAfterReset.map { it.deviceId }.toSet(),
        )
    }

    private suspend fun confirmSecondDevice(
        account: AuthResponse,
        second: AuthResponse,
        approver: SignalProtocol,
        approverDeviceId: Int,
        targetDeviceId: Int,
    ) {
        val target = SignalKeyExchange.fetchDevices(second.token, account.userId, targetDeviceId)
            .getOrThrow()
            .firstOrNull { it.deviceId == targetDeviceId }
            ?: error("服务端上找不到刚注册的设备 $targetDeviceId")
        if (target.status == "CONFIRMED") return

        val payload = buildString {
            append("maodouchat-device-confirm:v1\n")
            append(account.userId); append('\n')
            append(approverDeviceId); append('\n')
            append(targetDeviceId); append('\n')
            append(target.identityKey)
        }
        val signature = Base64.encodeToString(
            Curve.calculateSignature(
                approver.context.identityKeyPair.privateKey,
                payload.toByteArray(Charsets.UTF_8),
            ),
            Base64.NO_WRAP,
        )
        ApiService.confirmMyDevice(second.token, targetDeviceId, approverDeviceId, signature)
            .getOrThrow()
    }
}
