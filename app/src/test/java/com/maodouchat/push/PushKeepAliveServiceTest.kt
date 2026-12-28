package com.maodouchat.push

import android.app.Application
import android.content.Context
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.wifi.WifiManager
import android.os.PowerManager
import androidx.test.core.app.ApplicationProvider
import com.maodouchat.domain.conversation.PushTransport
import com.maodouchat.domain.conversation.PushTransportState
import com.maodouchat.network.TokenManager
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetwork

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PushKeepAliveServiceTest {

    private lateinit var application: Application
    private lateinit var transport: RecordingPushTransport
    private var serviceController: ServiceController<PushKeepAliveService>? = null

    @Before
    fun setUp() {
        application = ApplicationProvider.getApplicationContext()
        PushKeepAlive.suppressResurrection = false
        transport = RecordingPushTransport()

        mockkObject(TokenManager.Companion)
        val tokenManager = mockk<TokenManager>()
        every { tokenManager.getToken() } returns "token"
        every { tokenManager.getUserId() } returns "owner"
        every { TokenManager.getInstance(any()) } returns tokenManager
        mockkStatic("com.maodouchat.push.PushTransportKt")
        every { androidPushTransport(any()) } returns transport
        shadowOf(application).clearStartedServices()
    }

    @After
    fun tearDown() {
        serviceController?.destroy()
        PushKeepAlive.suppressResurrection = false
        unmockkAll()
    }

    @Test
    fun `timeout stops service and prevents daemon resurrection`() {
        val controller = createService()
        val service = controller.get()
        val timeoutCallback = PushKeepAliveService::class.java.declaredMethods.singleOrNull {
            it.name == "onTimeout" && it.parameterCount == 2
        }
        assertNotNull("service must override onTimeout(startId, fgsType)", timeoutCallback)
        shadowOf(application).clearStartedServices()

        timeoutCallback!!.apply { isAccessible = true }
            .invoke(service, 7, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)

        assertTrue("onTimeout must stop the timed-out foreground service", shadowOf(service).isStoppedBySelf)
        controller.destroy()
        assertTrue(
            "timeout must not let onDestroy resurrect PushDaemonService",
            shadowOf(application).getAllStartedServices().none {
                it.component?.className == PushDaemonService::class.java.name
            },
        )
    }

    @Test
    fun `network lost unbinds process and next network available still reconnects`() {
        val service = createService().get()
        val connectivityManager = service.getSystemService(ConnectivityManager::class.java)
        val callback = shadowOf(connectivityManager).getNetworkCallbacks().single()
        val firstNetwork = ShadowNetwork.newInstance(101)
        val secondNetwork = ShadowNetwork.newInstance(102)

        callback.onAvailable(firstNetwork)
        assertEquals(firstNetwork, connectivityManager.boundNetworkForProcess)
        assertEquals(1, transport.networkAvailableCalls)

        callback.onLost(firstNetwork)
        assertNull("network loss must clear the process network binding", connectivityManager.boundNetworkForProcess)

        callback.onAvailable(secondNetwork)
        assertEquals(secondNetwork, connectivityManager.boundNetworkForProcess)
        assertEquals(2, transport.networkAvailableCalls)
    }

    @Test
    fun `destroy cancels scope and releases resources idempotently`() {
        val controller = createService()
        val service = controller.get()
        val scope = readField<CoroutineScope>(service, "scope")
        val wakeLock = readField<PowerManager.WakeLock>(service, "wakeLock")
        val wifiLock = readField<WifiManager.WifiLock>(service, "wifiLock")
        val connectivityManager = service.getSystemService(ConnectivityManager::class.java)
        val callback = shadowOf(connectivityManager).getNetworkCallbacks().single()
        callback.onAvailable(ShadowNetwork.newInstance(103))
        val pendingCoroutine = scope.launch { awaitCancellation() }

        assertTrue(scope.isActive)
        assertTrue(pendingCoroutine.isActive)
        assertTrue(wakeLock.isHeld)
        assertTrue(wifiLock.isHeld)
        assertTrue(shadowOf(connectivityManager).getNetworkCallbacks().isNotEmpty())

        PushKeepAlive.suppressResurrection = true
        controller.destroy()

        assertFalse("destroy must cancel the service-owned coroutine scope", scope.isActive)
        assertTrue("destroy must cancel coroutines owned by the service", pendingCoroutine.isCancelled)
        assertFalse(wakeLock.isHeld)
        assertFalse(wifiLock.isHeld)
        assertTrue(shadowOf(connectivityManager).getNetworkCallbacks().isEmpty())
        assertNull(connectivityManager.boundNetworkForProcess)

        service.onDestroy()
    }

    private fun createService(): ServiceController<PushKeepAliveService> =
        Robolectric.buildService(PushKeepAliveService::class.java)
            .create()
            .also { serviceController = it }

    @Suppress("UNCHECKED_CAST")
    private fun <T : Any> readField(service: PushKeepAliveService, name: String): T {
        val field = PushKeepAliveService::class.java.getDeclaredField(name).apply { isAccessible = true }
        return field.get(service) as T
    }

    private class RecordingPushTransport : PushTransport {
        var networkAvailableCalls = 0

        override fun ensureForegroundConnection(): PushTransportState =
            PushTransportState.Connected("owner")

        override fun onNetworkAvailable(): PushTransportState {
            networkAvailableCalls++
            return PushTransportState.Connected("owner")
        }

        override fun stop() = Unit
    }
}
