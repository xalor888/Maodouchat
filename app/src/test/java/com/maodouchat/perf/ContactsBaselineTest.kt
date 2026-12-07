package com.maodouchat.perf

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.User
import com.maodouchat.ui.screen.contacts.ContactItem
import kotlinx.coroutines.runBlocking
import org.junit.AfterClass
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 联系人页基线（第 10 轮新增，此前从未量过）。
 *
 * 口径与 [RenderBaselineReportTest] 一致：`RecompositionCounter.scopeEnters`，GPU 无关。
 * 联系人页的首帧由 `ContactsMainListArea` 承担，但它需要整块 `ContactsUiState`；
 * 这里量的是它真正的行组件 [ContactItem]——单行冷组合、以及逐行滚动 20 行的累计。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ContactsBaselineTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun users(count: Int): List<User> = List(count) { index ->
        User(
            id = "user-$index",
            name = "联系人 $index",
            isOnline = index % 3 == 0,
            status = if (index % 5 == 0) "忙碌" else "",
        )
    }

    @Test
    fun contactRowColdComposition() {
        val user = users(1).first()
        var n by mutableIntStateOf(0)
        compose.setContent {
            MaterialTheme {
                key(n) {
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        items(listOf(user), key = { it.id }) { ContactItem(user = it, onClick = {}) }
                    }
                }
            }
        }
        compose.waitForIdle()
        val counter = RecompositionCounter()
        counter.attach(compose)
        counter.reset()
        n += 1
        compose.waitForIdle()
        val enters = counter.scopeEnters
        counter.close()
        RenderReport.record(
            "contacts_row_cold",
            enters,
            "scope_enters",
            "jvm-robolectric",
            "cold composition of one contact row (incl. LazyColumn)",
        )
        assertTrue("联系人行冷组合 $enters 超出上限 $CONTACT_ROW_COLD_CAP", enters <= CONTACT_ROW_COLD_CAP)
    }

    @Test
    fun contactListScrollTwentyRows() {
        val listState = LazyListState()
        val data = users(50)
        compose.setContent {
            MaterialTheme {
                LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                    items(data, key = { it.id }) { user -> ContactItem(user = user, onClick = {}) }
                }
            }
        }
        compose.waitForIdle()
        val counter = RecompositionCounter()
        counter.attach(compose)
        counter.reset()
        repeat(20) { step -> runBlocking { listState.scrollToItem(step + 1) } }
        compose.waitForIdle()
        val enters = counter.scopeEnters
        counter.close()
        RenderReport.record(
            "contacts_scroll_20_rows",
            enters,
            "scope_enters",
            "jvm-robolectric",
            "scroll 20 rows one by one",
        )
        assertTrue(
            "联系人列表逐行滚动 20 行进入 $enters 个 scope，超出上限 $CONTACT_SCROLL_20_CAP",
            enters <= CONTACT_SCROLL_20_CAP,
        )
    }

    companion object {
        /** 单行冷组合（含 LazyColumn 容器）实测上限。 */
        const val CONTACT_ROW_COLD_CAP = 31

        /** 逐行滚动 20 行实测上限。 */
        const val CONTACT_SCROLL_20_CAP = 401

        @JvmStatic
        @AfterClass
        fun flushReport() {
            RenderReport.flush()
        }
    }
}
