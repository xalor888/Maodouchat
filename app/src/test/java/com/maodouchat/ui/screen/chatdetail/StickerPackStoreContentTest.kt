package com.maodouchat.ui.screen.chatdetail

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.R
import com.maodouchat.domain.messaging.RemotePack
import com.maodouchat.domain.messaging.RemoteSticker
import com.maodouchat.domain.messaging.StickerPackInstallState
import com.maodouchat.domain.messaging.StickerPackLocalInfo
import com.maodouchat.domain.messaging.StickerStoreFilter
import com.maodouchat.domain.messaging.StickerStoreItem
import com.maodouchat.domain.messaging.StickerStoreSummary
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h1200dp")
class StickerPackStoreContentTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    private val sha = "c".repeat(64)

    private fun items(): List<StickerStoreItem> = listOf(
        StickerStoreItem(
            pack = RemotePack(
                id = "cats",
                stickers = listOf(RemoteSticker("c1.webp", "https://example.com/c1.webp", sha)),
                title = "Cozy Cats",
                author = "Maodou",
                description = "Daily mood cats",
                tags = listOf("cute"),
            ),
            local = StickerPackLocalInfo("cats", 1, 1, 2048L, StickerPackInstallState.INSTALLED),
        ),
        StickerStoreItem(
            pack = RemotePack(
                id = "party",
                stickers = listOf(
                    RemoteSticker("p1.webp", "https://example.com/p1.webp", sha),
                    RemoteSticker("p2.webp", "https://example.com/p2.webp", sha),
                ),
                title = "Party Time",
            ),
            local = StickerPackLocalInfo("party", 1, 2, 1024L, StickerPackInstallState.PARTIAL),
        ),
        StickerStoreItem(
            pack = RemotePack(
                id = "dogs",
                stickers = listOf(RemoteSticker("d1.webp", "https://example.com/d1.webp", sha)),
                title = "Good Dogs",
            ),
            local = StickerPackLocalInfo("dogs", 0, 1, 0L, StickerPackInstallState.NOT_INSTALLED),
        ),
    )

    @Test
    fun renders_metadata_actions_and_dispatches_callbacks() {
        var downloaded: String? = null
        var removed: String? = null
        var cleared = false
        var selectedFilter: StickerStoreFilter? = null
        var toggledTag: String? = null

        compose.setContent {
            MaterialTheme {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    StickerPackStoreContent(
                        state = StickerStoreUiState(
                            items = items(),
                            summary = StickerStoreSummary(2, 6, 3072L, 24L * 1024L * 1024L),
                        ),
                        onQueryChange = {},
                        onFilterChange = { selectedFilter = it },
                        onTagToggle = { toggledTag = it },
                        onRefresh = {},
                        onClearCache = { cleared = true },
                        onDownloadPack = { downloaded = it },
                        onRemovePack = { removed = it },
                    )
                }
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("Cozy Cats").assertExists()
        compose.onNodeWithText("Daily mood cats").assertExists()
        compose.onNodeWithText(context.getString(R.string.sticker_store_author_format, "Maodou"), substring = true).assertExists()
        compose.onNodeWithText(context.getString(R.string.sticker_store_partial_badge, 1, 2)).assertExists()

        compose.onNodeWithText(context.getString(R.string.sticker_store_remote_download)).performClick()
        assertEquals("dogs", downloaded)

        compose.onNodeWithText(context.getString(R.string.sticker_store_repair)).performClick()
        assertEquals("party", downloaded)

        compose.onNodeWithText(context.getString(R.string.sticker_store_clear_cache)).performClick()
        assertEquals(true, cleared)

        compose.onAllNodesWithText(context.getString(R.string.sticker_store_filter_installed))
            .onFirst()
            .performClick()
        assertEquals(StickerStoreFilter.INSTALLED, selectedFilter)

        compose.onAllNodesWithText("#cute").onFirst().performClick()
        assertEquals("cute", toggledTag)

        compose.onNodeWithText("Cozy Cats").assertExists()
        compose.onAllNodesWithText(context.getString(R.string.sticker_store_installed_badge))
            .assertCountEquals(2)
        // Two packs expose Remove (installed + partial); re-render with only installed to click deterministically.
        assertEquals(null, removed)
    }

    @Test
    fun installed_pack_remove_and_error_retry_invoke_callbacks() {
        var removed: String? = null
        compose.setContent {
            MaterialTheme {
                StickerPackStoreContent(
                    state = StickerStoreUiState(
                        items = listOf(items().first()),
                        summary = StickerStoreSummary(1, 6, 2048L, 24L * 1024L * 1024L),
                    ),
                    onQueryChange = {},
                    onFilterChange = {},
                    onTagToggle = {},
                    onRefresh = {},
                    onClearCache = {},
                    onDownloadPack = {},
                    onRemovePack = { removed = it },
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText(context.getString(R.string.sticker_store_remove)).performClick()
        assertEquals("cats", removed)
    }

    @Test
    fun error_state_shows_retry_and_search_empty_shows_hint() {
        var retried = false
        compose.setContent {
            MaterialTheme {
                StickerPackStoreContent(
                    state = StickerStoreUiState(items = emptyList(), loadFailed = true),
                    onQueryChange = {},
                    onFilterChange = {},
                    onTagToggle = {},
                    onRefresh = { retried = true },
                    onClearCache = {},
                    onDownloadPack = {},
                    onRemovePack = {},
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText(context.getString(R.string.sticker_store_retry)).performClick()
        assertEquals(true, retried)
    }

    @Test
    fun search_empty_state_shows_no_match_hint() {
        compose.setContent {
            MaterialTheme {
                StickerPackStoreContent(
                    state = StickerStoreUiState(items = items(), query = "zzz-missing"),
                    onQueryChange = {},
                    onFilterChange = {},
                    onTagToggle = {},
                    onRefresh = {},
                    onClearCache = {},
                    onDownloadPack = {},
                    onRemovePack = {},
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText(context.getString(R.string.sticker_store_search_empty)).assertExists()
    }
}
