package com.maodouchat.bootstrap

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class AppBootstrapCoordinatorTest {

    private fun coordinator(
        executed: MutableList<AppBootstrapStep>,
        failures: MutableList<Pair<AppBootstrapStep, Throwable>> = mutableListOf(),
        failingStep: AppBootstrapStep? = null,
        failure: Throwable = IllegalStateException("boom"),
    ): AppBootstrapCoordinator {
        fun action(step: AppBootstrapStep): () -> Unit = {
            executed += step
            if (step == failingStep) throw failure
        }
        return AppBootstrapCoordinator(
            resetAudioMode = action(AppBootstrapStep.RESET_AUDIO_MODE),
            initApiConfig = action(AppBootstrapStep.INIT_API_CONFIG),
            loadPlugins = action(AppBootstrapStep.LOAD_PLUGINS),
            refreshServerIdentity = action(AppBootstrapStep.REFRESH_SERVER_IDENTITY),
            initTokenManager = action(AppBootstrapStep.INIT_TOKEN_MANAGER),
            installWebSocketClient = action(AppBootstrapStep.INSTALL_WEB_SOCKET_CLIENT),
            startWebSocketEventBridge = action(AppBootstrapStep.START_WEB_SOCKET_EVENT_BRIDGE),
            schedulePushRegistration = action(AppBootstrapStep.SCHEDULE_PUSH_REGISTRATION),
            restoreLauncherComponent = action(AppBootstrapStep.RESTORE_LAUNCHER_COMPONENT),
            markApplicationInit = action(AppBootstrapStep.MARK_APPLICATION_INIT),
            rebuildImageLoader = action(AppBootstrapStep.REBUILD_IMAGE_LOADER),
            ensureNotificationChannels = action(AppBootstrapStep.ENSURE_NOTIFICATION_CHANNELS),
            ensurePushKeepAlive = action(AppBootstrapStep.ENSURE_PUSH_KEEP_ALIVE),
            registerPhoneAccount = action(AppBootstrapStep.REGISTER_PHONE_ACCOUNT),
            startTypingPresence = action(AppBootstrapStep.START_TYPING_PRESENCE),
            onFailure = { step, error -> failures += step to error },
        )
    }

    @Test
    fun `runs all bootstrap steps in explicit dependency order`() {
        val executed = mutableListOf<AppBootstrapStep>()
        coordinator(executed).run()

        assertEquals(AppBootstrapStep.entries.toList(), executed)
        assertTrue(executed.indexOf(AppBootstrapStep.INIT_API_CONFIG) < executed.indexOf(AppBootstrapStep.REFRESH_SERVER_IDENTITY))
        assertTrue(executed.indexOf(AppBootstrapStep.INIT_API_CONFIG) < executed.indexOf(AppBootstrapStep.REBUILD_IMAGE_LOADER))
        assertTrue(executed.indexOf(AppBootstrapStep.INIT_TOKEN_MANAGER) < executed.indexOf(AppBootstrapStep.INSTALL_WEB_SOCKET_CLIENT))
        assertTrue(executed.indexOf(AppBootstrapStep.INIT_TOKEN_MANAGER) < executed.indexOf(AppBootstrapStep.RESTORE_LAUNCHER_COMPONENT))
        assertTrue(executed.indexOf(AppBootstrapStep.INIT_TOKEN_MANAGER) < executed.indexOf(AppBootstrapStep.REBUILD_IMAGE_LOADER))
        assertTrue(executed.indexOf(AppBootstrapStep.INSTALL_WEB_SOCKET_CLIENT) < executed.indexOf(AppBootstrapStep.START_WEB_SOCKET_EVENT_BRIDGE))
    }

    @Test
    fun `best effort failures are reported and do not block remaining steps`() {
        listOf(
            AppBootstrapStep.RESET_AUDIO_MODE,
            AppBootstrapStep.LOAD_PLUGINS,
            AppBootstrapStep.RESTORE_LAUNCHER_COMPONENT,
        ).forEach { failingStep ->
            val executed = mutableListOf<AppBootstrapStep>()
            val failures = mutableListOf<Pair<AppBootstrapStep, Throwable>>()
            coordinator(executed, failures, failingStep = failingStep).run()

            assertEquals(AppBootstrapStep.entries.toList(), executed)
            assertEquals(listOf(failingStep), failures.map { it.first })
        }
    }

    @Test
    fun `required step failure aborts bootstrap immediately`() {
        val executed = mutableListOf<AppBootstrapStep>()
        assertFailsWith<IllegalStateException> {
            coordinator(executed, failingStep = AppBootstrapStep.INIT_API_CONFIG).run()
        }

        assertEquals(
            listOf(AppBootstrapStep.RESET_AUDIO_MODE, AppBootstrapStep.INIT_API_CONFIG),
            executed,
        )
    }
}
