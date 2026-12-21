package com.maodouchat.crypto

import com.maodouchat.core.crypto.DevicePreKeyBundleResponse
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.signal.libsignal.protocol.IdentityKeyPair
import org.signal.libsignal.protocol.SignalProtocolAddress
import org.signal.libsignal.protocol.ecc.Curve
import org.signal.libsignal.protocol.state.PreKeyBundle
import org.signal.libsignal.protocol.state.PreKeyRecord
import org.signal.libsignal.protocol.state.SessionRecord
import org.signal.libsignal.protocol.state.SignedPreKeyRecord
import org.signal.libsignal.protocol.util.KeyHelper
import java.util.Base64
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SignalSessionManagerFastPathTest {

    private lateinit var store: PersistentSignalProtocolStore
    private lateinit var context: SignalProtocolContext
    private lateinit var manager: SignalSessionManager
    private val activeSessions = mutableSetOf<SignalProtocolAddress>()

    @Before
    fun setUp() {
        mockkObject(SignalKeyExchange)
        activeSessions.clear()
        val localIdentity = IdentityKeyPair.generate()
        val localRegId = KeyHelper.generateRegistrationId(false)
        store = mockk<PersistentSignalProtocolStore>(relaxed = true)
        every { store.persistenceFailure() } returns null
        every { store.identityKeyPair } returns localIdentity
        every { store.localRegistrationId } returns localRegId
        every { store.isTrustedIdentity(any(), any(), any()) } returns true
        every { store.saveIdentity(any(), any()) } returns true
        every { store.loadSession(any()) } answers { SessionRecord() }
        every { store.containsSession(any()) } answers {
            firstArg<SignalProtocolAddress>() in activeSessions
        }
        every { store.getSessionAddresses() } answers {
            activeSessions.toList()
        }
        every { store.storeSession(any(), any()) } answers {
            activeSessions += firstArg<SignalProtocolAddress>()
        }

        context = SignalProtocolContext(
            signalKeyDao = mockk(relaxed = true),
            identityTrustDao = mockk(relaxed = true),
        ).apply {
            currentUserId = "u1"
            localDeviceId = 1
            protocolStore = store
        }
        manager = SignalSessionManager(context, mockk(relaxed = true))
    }

    @After
    fun tearDown() {
        unmockkObject(SignalKeyExchange)
    }

    private fun validBundle(userId: String, deviceId: Int): DevicePreKeyBundleResponse {
        val identityKeyPair = IdentityKeyPair.generate()
        val spkKeyPair = Curve.generateKeyPair()
        val spkSignature = Curve.calculateSignature(identityKeyPair.privateKey, spkKeyPair.publicKey.serialize())
        val signedPreKey = SignedPreKeyRecord(1, 1L, spkKeyPair, spkSignature)
        val preKey = PreKeyRecord(1, Curve.generateKeyPair())
        val regId = KeyHelper.generateRegistrationId(false)
        val bundle = DevicePreKeyBundleResponse(
            userId = userId,
            deviceId = deviceId,
            registrationId = regId,
            identityKey = Base64.getEncoder().encodeToString(identityKeyPair.publicKey.serialize()),
            signedPreKeyId = signedPreKey.id,
            signedPreKey = Base64.getEncoder().encodeToString(signedPreKey.keyPair.publicKey.serialize()),
            signedPreKeySignature = Base64.getEncoder().encodeToString(signedPreKey.signature),
            preKeyId = preKey.id,
            preKey = Base64.getEncoder().encodeToString(preKey.keyPair.publicKey.serialize()),
        )
        every { with(SignalKeyExchange) { bundle.toSignalPreKeyBundle() } } returns PreKeyBundle(
            regId,
            deviceId,
            preKey.id,
            preKey.keyPair.publicKey,
            signedPreKey.id,
            signedPreKey.keyPair.publicKey,
            signedPreKey.signature,
            identityKeyPair.publicKey,
        )
        return bundle
    }

    @Test
    fun expectedDevicesWithActiveSessionsSkipAllPreKeyFetches() = runTest {
        activeSessions += SignalProtocolAddress("u2", 1)
        activeSessions += SignalProtocolAddress("u2", 2)

        val coverage = manager.ensureSessionsDetailed(
            token = "t",
            recipientId = "u2",
            expectedDeviceIds = setOf(1, 2),
        ).getOrThrow()

        assertEquals(listOf(1, 2), coverage.candidateDeviceIds)
        assertEquals(listOf(1, 2), coverage.establishedDeviceIds)
        assertTrue(coverage.failuresByDevice.isEmpty())
        coVerify(exactly = 0) { SignalKeyExchange.fetchCompatibleDevicePreKeyBundles(any(), any()) }
        coVerify(exactly = 0) { SignalKeyExchange.fetchDevicePreKeyBundle(any(), any(), any()) }
    }

    @Test
    fun expectedDevicesFetchOnlyMissingDeviceBundle() = runTest {
        activeSessions += SignalProtocolAddress("u2", 1)
        coEvery { SignalKeyExchange.fetchDevicePreKeyBundle("t", "u2", 2) } returns
            Result.success(validBundle("u2", 2))

        val coverage = manager.ensureSessionsDetailed(
            token = "t",
            recipientId = "u2",
            expectedDeviceIds = setOf(1, 2),
        ).getOrThrow()

        assertEquals(listOf(1, 2), coverage.candidateDeviceIds)
        assertEquals(listOf(1, 2), coverage.establishedDeviceIds)
        assertTrue(coverage.failuresByDevice.isEmpty())
        coVerify(exactly = 0) { SignalKeyExchange.fetchCompatibleDevicePreKeyBundles(any(), any()) }
        coVerify(exactly = 0) { SignalKeyExchange.fetchDevicePreKeyBundle("t", "u2", 1) }
        coVerify(exactly = 1) { SignalKeyExchange.fetchDevicePreKeyBundle("t", "u2", 2) }
    }

    @Test
    fun nullExpectedDevicesWithActiveSessionsStillDiscoverNewDevices() = runTest {
        activeSessions += SignalProtocolAddress("u2", 1)
        activeSessions += SignalProtocolAddress("u2", 3)
        coEvery { SignalKeyExchange.fetchCompatibleDevicePreKeyBundles("t", "u2") } returns
            Result.success(listOf(validBundle("u2", 1), validBundle("u2", 3), validBundle("u2", 5)))

        val coverage = manager.ensureSessionsDetailed(
            token = "t",
            recipientId = "u2",
        ).getOrThrow()

        // 无快照期望设备时不得凭本地旧会话集跳过发现，否则会漏掉对端新设备 5。
        assertTrue(5 in coverage.candidateDeviceIds)
        coVerify(exactly = 1) { SignalKeyExchange.fetchCompatibleDevicePreKeyBundles("t", "u2") }
    }

    @Test
    fun forceRefreshFetchesBundlesEvenWhenActiveSessionsExist() = runTest {
        activeSessions += SignalProtocolAddress("u2", 1)
        coEvery { SignalKeyExchange.fetchCompatibleDevicePreKeyBundles("t", "u2") } returns
            Result.success(listOf(validBundle("u2", 1), validBundle("u2", 2)))
        coEvery { SignalKeyExchange.fetchDevicePreKeyBundle("t", "u2", 2) } returns
            Result.success(validBundle("u2", 2))

        val coverage = manager.ensureSessionsDetailed(
            token = "t",
            recipientId = "u2",
            expectedDeviceIds = setOf(1),
            forceRefresh = true,
        ).getOrThrow()

        assertEquals(listOf(1, 2), coverage.candidateDeviceIds)
        assertEquals(listOf(1, 2), coverage.establishedDeviceIds)
        coVerify(exactly = 1) { SignalKeyExchange.fetchCompatibleDevicePreKeyBundles("t", "u2") }
        coVerify(exactly = 0) { SignalKeyExchange.fetchDevicePreKeyBundle("t", "u2", 1) }
        coVerify(exactly = 1) { SignalKeyExchange.fetchDevicePreKeyBundle("t", "u2", 2) }
    }

    @Test
    fun sessionMarkedForReestablishmentIsRefetched() = runTest {
        activeSessions += SignalProtocolAddress("u2", 2)
        context.sessionsRequiringReestablishment += "u2|2"
        coEvery { SignalKeyExchange.fetchDevicePreKeyBundle("t", "u2", 2) } returns
            Result.success(validBundle("u2", 2))

        val coverage = manager.ensureSessionsDetailed(
            token = "t",
            recipientId = "u2",
            expectedDeviceIds = setOf(2),
        ).getOrThrow()

        assertEquals(listOf(2), coverage.establishedDeviceIds)
        assertTrue("u2|2" !in context.sessionsRequiringReestablishment)
        coVerify(exactly = 1) { SignalKeyExchange.fetchDevicePreKeyBundle("t", "u2", 2) }
    }
}
