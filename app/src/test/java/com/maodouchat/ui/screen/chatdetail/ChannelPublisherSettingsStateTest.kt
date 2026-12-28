package com.maodouchat.ui.screen.chatdetail

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.R
import com.maodouchat.core.model.ChannelPublisherSettingsDto
import com.maodouchat.data.repository.ChannelPublisherSettingsRepository
import com.maodouchat.domain.groups.ChannelPublishCapability
import com.maodouchat.domain.groups.ChannelPublisherRole
import com.maodouchat.domain.groups.ChannelPublisherSettings
import com.maodouchat.domain.groups.ChannelPublisherSyncEntry
import com.maodouchat.util.ChannelPublisherSettingsChange
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ChannelPublisherSettingsStateTest {

    @get:Rule
    val compose = createComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private class FakeLifecycleOwner : LifecycleOwner {
        val registry = LifecycleRegistry(this).apply {
            currentState = Lifecycle.State.RESUMED
        }

        override val lifecycle: Lifecycle get() = registry
    }

    @Test
    fun `shouldRefreshChannelPublisherSettings filters by active user and channel`() {
        assertTrue(
            shouldRefreshChannelPublisherSettings(
                activeUserId = "u1",
                channelId = "ch_1",
                change = ChannelPublisherSettingsChange(userId = "u1", channelId = "ch_1"),
            ),
        )
        assertTrue(
            shouldRefreshChannelPublisherSettings(
                activeUserId = " u1 ",
                channelId = " ch_1 ",
                change = ChannelPublisherSettingsChange(userId = "u1", channelId = null),
            ),
        )
        assertFalse(
            shouldRefreshChannelPublisherSettings(
                activeUserId = "u1",
                channelId = "ch_1",
                change = ChannelPublisherSettingsChange(userId = "u2", channelId = "ch_1"),
            ),
        )
        assertFalse(
            shouldRefreshChannelPublisherSettings(
                activeUserId = "u1",
                channelId = "ch_1",
                change = ChannelPublisherSettingsChange(userId = "u1", channelId = "ch_2"),
            ),
        )
        assertFalse(
            shouldRefreshChannelPublisherSettings(
                activeUserId = "",
                channelId = "ch_1",
                change = ChannelPublisherSettingsChange(userId = "", channelId = "ch_1"),
            ),
        )
    }

    @Test
    fun `all role and capability labels resolve to non-blank strings`() {
        assertEquals(R.string.group_detail_role_owner, ChannelPublisherRole.OWNER.roleLabelRes())
        assertEquals(R.string.group_detail_role_admin, ChannelPublisherRole.ADMIN.roleLabelRes())
        assertNull(ChannelPublisherRole.SUBSCRIBER.roleLabelRes())

        ChannelPublisherRole.entries.forEach { role ->
            role.roleLabelRes()?.let { resId ->
                assertTrue(context.getString(resId).isNotBlank())
            }
        }
        ChannelPublishCapability.entries.forEach { capability ->
            assertTrue(context.getString(capability.capabilityLabelRes()).isNotBlank())
        }
    }

    @Test
    fun `resolveChannelPostSignature respects channel flag toggle role and custom title setting`() {
        val resolver: (Int) -> String = context::getString
        val ownerLabel = context.getString(R.string.group_detail_role_owner)
        val adminLabel = context.getString(R.string.group_detail_role_admin)

        assertNull(
            resolveChannelPostSignature(false, true, true, "Alice", "OWNER", resolver),
        )
        assertNull(
            resolveChannelPostSignature(true, false, true, "Alice", "OWNER", resolver),
        )
        assertNull(
            resolveChannelPostSignature(true, true, true, "  ", "OWNER", resolver),
        )
        assertEquals(
            "Alice · $ownerLabel",
            resolveChannelPostSignature(true, true, true, "Alice", "OWNER", resolver),
        )
        assertEquals(
            "Bob · $adminLabel",
            resolveChannelPostSignature(true, true, true, "Bob", "admin", resolver),
        )
        assertEquals(
            "Alice",
            resolveChannelPostSignature(true, true, false, "Alice", "OWNER", resolver),
        )
        assertEquals(
            "Carol",
            resolveChannelPostSignature(true, true, true, "Carol", "MEMBER", resolver),
        )
    }

    @Test
    fun `rememberChannelPublisherSettings returns defaults and skips sync when channelId is blank`() {
        var fetchCalls = 0
        val repo = ChannelPublisherSettingsRepository(
            readLocalEntry = { _, _ -> ChannelPublisherSyncEntry() },
            writeLocalEntry = { _, _, _ -> },
            fetchRemote = { _, ch ->
                fetchCalls++
                Result.success(ChannelPublisherSettingsDto(ch))
            },
            pushRemote = { _, ch, req ->
                Result.success(ChannelPublisherSettingsDto(ch, req.signMessages, req.includeCustomTitle, 1L))
            },
            ownerUserIdProvider = { "u1" },
            sessionMayContinue = { true },
        )
        var captured: ChannelPublisherSettingsState? = null
        compose.setContent {
            captured = rememberChannelPublisherSettings(channelId = "   ", repository = repo)
        }
        compose.waitForIdle()

        assertEquals(0, fetchCalls)
        assertEquals(ChannelPublisherSettings(), captured!!.settings)
        assertFalse(captured!!.update(ChannelPublisherSettings(signMessages = true)))
    }

    @Test
    fun `rememberChannelPublisherSettings syncs observes changes handles resume and guards writes`() = runTest {
        val store = mutableMapOf<String, ChannelPublisherSyncEntry>()
        val bgScope = TestScope(StandardTestDispatcher(testScheduler))
        val changes = MutableSharedFlow<ChannelPublisherSettingsChange>(extraBufferCapacity = 4)
        val lifecycleOwner = FakeLifecycleOwner()
        var activeUser = "u1"
        var mayContinue = true
        var fetchCalls = 0
        var pushCalls = 0

        val repo = ChannelPublisherSettingsRepository(
            readLocalEntry = { owner, ch -> store["$owner:$ch"] ?: ChannelPublisherSyncEntry() },
            writeLocalEntry = { owner, ch, entry -> store["$owner:$ch"] = entry },
            fetchRemote = { _, ch ->
                fetchCalls++
                Result.success(
                    ChannelPublisherSettingsDto(
                        channelId = ch,
                        signMessages = true,
                        includeCustomTitle = false,
                        version = 2L,
                        updatedAt = 20L,
                    ),
                )
            },
            pushRemote = { _, ch, req ->
                pushCalls++
                Result.success(
                    ChannelPublisherSettingsDto(
                        channelId = ch,
                        signMessages = req.signMessages,
                        includeCustomTitle = req.includeCustomTitle,
                        version = (req.expectedVersion ?: 0L) + 1L,
                        updatedAt = 30L,
                    ),
                )
            },
            ownerUserIdProvider = { activeUser },
            sessionMayContinue = { owner -> mayContinue && owner == activeUser },
            backgroundScope = bgScope,
            nowMs = { 25L },
        )

        var captured: ChannelPublisherSettingsState? = null
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides lifecycleOwner) {
                captured = rememberChannelPublisherSettings(
                    channelId = "ch_1",
                    repository = repo,
                    changes = changes,
                )
            }
        }
        compose.waitForIdle()
        assertEquals(1, fetchCalls)
        assertEquals(ChannelPublisherSettings(signMessages = true, includeCustomTitle = false), captured!!.settings)

        assertFalse(captured!!.update(ChannelPublisherSettings(signMessages = true, includeCustomTitle = false)))
        bgScope.advanceUntilIdle()
        assertEquals(0, pushCalls)

        assertTrue(captured!!.update(ChannelPublisherSettings(signMessages = true, includeCustomTitle = true)))
        bgScope.advanceUntilIdle()
        assertEquals(1, pushCalls)
        assertEquals(ChannelPublisherSettings(signMessages = true, includeCustomTitle = true), captured!!.settings)

        store["u2:ch_1"] = ChannelPublisherSyncEntry(
            settings = ChannelPublisherSettings(signMessages = false, includeCustomTitle = false),
            syncedVersion = 5L,
        )
        changes.emit(ChannelPublisherSettingsChange(userId = "u2", channelId = "ch_1"))
        compose.waitForIdle()
        assertEquals(ChannelPublisherSettings(signMessages = true, includeCustomTitle = true), captured!!.settings)

        store["u1:ch_1"] = ChannelPublisherSyncEntry(
            settings = ChannelPublisherSettings(signMessages = false, includeCustomTitle = true),
            syncedVersion = 4L,
        )
        changes.emit(ChannelPublisherSettingsChange(userId = "u1", channelId = "ch_1"))
        compose.waitForIdle()
        assertEquals(ChannelPublisherSettings(signMessages = false, includeCustomTitle = true), captured!!.settings)

        store["u1:ch_1"] = ChannelPublisherSyncEntry(
            settings = ChannelPublisherSettings(signMessages = true, includeCustomTitle = false),
            syncedVersion = 6L,
        )
        compose.runOnUiThread {
            lifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            lifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        compose.waitForIdle()
        assertEquals(ChannelPublisherSettings(signMessages = true, includeCustomTitle = false), captured!!.settings)

        mayContinue = false
        assertFalse(captured!!.update(ChannelPublisherSettings(signMessages = false, includeCustomTitle = true)))
        assertEquals(ChannelPublisherSettings(signMessages = true, includeCustomTitle = false), captured!!.settings)

        activeUser = ""
        mayContinue = true
        assertFalse(captured!!.update(ChannelPublisherSettings(signMessages = false, includeCustomTitle = false)))
    }
}
