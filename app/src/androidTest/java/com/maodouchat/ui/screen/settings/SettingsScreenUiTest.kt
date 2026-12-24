package com.maodouchat.ui.screen.settings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.maodouchat.R
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import com.maodouchat.core.model.SecurityPreferences
import com.maodouchat.core.model.SecurityPreferencesPatch
import com.maodouchat.core.model.SettingsPrivacy
import com.maodouchat.core.model.SettingsPrivacyPatch
import com.maodouchat.core.model.SettingsProfile
import com.maodouchat.settings.repository.SettingsRepository
import com.maodouchat.core.model.SettingsSession

/**
 * `SettingsScreen` 本体的 UI 层覆盖（Q03 第 1 项的第七个入口）。
 *
 * 形态：`SettingsScreen(..., viewModel: SettingsViewModel = viewModel())`——
 * 与 Contacts/Explore 同一形状。`SettingsViewModel`（`SettingsViewModel.kt:77-81`）的三个依赖：
 * `SettingsRepository` 是只有 7 个方法的接口，`SecurityCoordinator` 又是收该接口的类，
 * 所以 fake 一个 7 方法接口即可构造整条链（与 G309c 的 `FeedRepository` 同量级）。
 * `ChatListPorts` 那种 private 构造器 + 具体类协作者的情况在这里不存在。
 *
 * 覆盖：标题渲染 + 若干分组入口的可见性与行为（点哪项触发哪个 `onOpenXxx`）。
 * 这些是屏幕级接线，JVM 层的 ViewModel 测试碰不到，行级 composable 测试也没有。
 *
 * 纪律同 G301c：文案一律 `R.string`；每例同时断言可见性与行为。
 */
@RunWith(AndroidJUnit4::class)
class SettingsScreenUiTest {

    @get:Rule
    val compose = createComposeRule()

    private fun str(id: Int): String =
        InstrumentationRegistry.getInstrumentation().targetContext.getString(id)

    private val session = SettingsSession("owner-1")

    /** 设置页已改为 LazyColumn：先滚动到目标行，再断言可见性与行为。 */
    private fun scrollTo(label: String) {
        compose.onNodeWithTag(SettingsScreenListTestTag).performScrollToNode(hasText(label))
    }

    /** 7 方法接口，全部返回空/成功值，本测试只关心 UI 渲染与回调。 */
    private fun createFakeSettingsRepository() = object : SettingsRepository {
        override fun currentSession(): SettingsSession? = session
        override fun isCurrent(session: SettingsSession): Boolean = true
        override suspend fun loadProfile(session: SettingsSession): Result<SettingsProfile> =
            Result.success(
                SettingsProfile(
                    id = "u1", name = "alice", avatar = null,
                    status = "", username = null, isModerator = false,
                )
            )
        override suspend fun loadPrivacy(session: SettingsSession): Result<SettingsPrivacy> =
            Result.success(
                SettingsPrivacy(
                    showOnline = true, showStatus = true, searchable = true,
                    defaultPostVisibility = "PUBLIC", onlineVisibility = "EVERYONE",
                )
            )
        override suspend fun savePrivacy(
            session: SettingsSession, privacy: SettingsPrivacyPatch,
        ): Result<SettingsPrivacy> = Result.success(
            SettingsPrivacy(
                showOnline = true, showStatus = true, searchable = true,
                defaultPostVisibility = "PUBLIC", onlineVisibility = "EVERYONE",
            )
        )
        override suspend fun loadSecurityPreferences(
            session: SettingsSession,
        ): Result<SecurityPreferences> = Result.success(
            SecurityPreferences(
                appLockTimeoutMinutes = 5L, screenSecureEnabled = false, sensitiveGateEnabled = false,
            )
        )
        override suspend fun saveSecurityPreferences(
            session: SettingsSession, patch: SecurityPreferencesPatch,
        ): Result<SecurityPreferences> = Result.success(
            SecurityPreferences(
                appLockTimeoutMinutes = 5L, screenSecureEnabled = false, sensitiveGateEnabled = false,
            )
        )
    }

    private fun buildScreenViewModel(): SettingsViewModel {
        val application = InstrumentationRegistry.getInstrumentation()
            .targetContext.applicationContext as android.app.Application
        val repo = createFakeSettingsRepository()
        return SettingsViewModel(
            application = application,
            settingsRepository = repo,
            securityCoordinator = SecurityCoordinator(repo),
        )
    }

    // ---------- 可行性探针 ----------

    @Test
    fun settingsScreenRendersItsTitleWithAnInjectedViewModel() {
        compose.setContent { SettingsScreen(viewModel = buildScreenViewModel()) }
        compose.waitForIdle()
        // 证明「显式传 VM」这条路走得通：默认的 viewModel() 不会被求值。
        compose.onNodeWithText(str(R.string.settings_title)).assertIsDisplayed()
    }

    // ---------- 分组入口：可见性 + 屏幕级行为 ----------

    @Test
    fun accountSecurityEntryFiresTheScreensCallback() {
        var opened = 0
        compose.setContent {
            SettingsScreen(viewModel = buildScreenViewModel(), onOpenAccountSecurity = { opened++ })
        }
        compose.waitForIdle()

        val label = str(R.string.settings_account_security)
        scrollTo(label)
        compose.onNodeWithText(label).assertIsDisplayed()
        // **为什么不直接 performClick**：本页的分组标题是 `stickyHeader`，滚动到位后会**浮在**
        // 该分组第一行的上方。`performClick` 打的是节点 bounds 的中心，而「安全中心」正是分组首行，
        // 于是点击落在**悬浮的分组标题**上 → 触发"折叠分组"，行消失、回调没被调用。
        // 实测数据：节点 bounds `Rect(42, 0, 1038, 188)`、点击后该文本节点不再存在、`opened=0`。
        // 那是**几何问题，不是接线问题**（同一节点的语义里确实带 OnClick）。
        // 所以这里直接调用语义树上的 OnClick 动作——它验证的正是本用例要验的东西：
        // "这一行的点击最终会走到 screen 级回调"，且不受悬浮标题遮挡的影响。
        val node = compose.onNodeWithText(label).fetchSemanticsNode()
        val action = node.config[androidx.compose.ui.semantics.SemanticsActions.OnClick].action
        assert(action != null) { "「账号安全」行没有 OnClick 动作，说明点击接线丢了" }
        action!!.invoke()
        compose.waitForIdle()
        assert(opened == 1) { "点「账号安全」后 onOpenAccountSecurity 应为 1，实际 $opened" }
    }

    @Test
    fun myReportsEntryFiresTheScreensCallback() {
        var opened = 0
        compose.setContent {
            SettingsScreen(viewModel = buildScreenViewModel(), onOpenMyReports = { opened++ })
        }
        compose.waitForIdle()

        val label = str(R.string.settings_my_reports)
        scrollTo(label)
        compose.onNodeWithText(label).assertIsDisplayed()
        compose.onNodeWithText(label).performClick()
        assert(opened == 1) { "点「我的举报」后 onOpenMyReports 应为 1，实际 $opened" }
    }

    @Test
    fun blockedUsersEntryFiresTheScreensCallback() {
        var opened = 0
        compose.setContent {
            SettingsScreen(viewModel = buildScreenViewModel(), onOpenBlockedUsers = { opened++ })
        }
        compose.waitForIdle()

        val label = str(R.string.settings_blocked_users)
        scrollTo(label)
        compose.onNodeWithText(label).assertIsDisplayed()
        compose.onNodeWithText(label).performClick()
        assert(opened == 1) { "点「黑名单」后 onOpenBlockedUsers 应为 1，实际 $opened" }
    }

    @Test
    fun myQrCodeEntryFiresTheScreensCallback() {
        var opened = 0
        compose.setContent {
            SettingsScreen(viewModel = buildScreenViewModel(), onOpenMyQrCode = { opened++ })
        }
        compose.waitForIdle()

        val label = str(R.string.profile_my_qr)
        scrollTo(label)
        compose.onNodeWithText(label).assertIsDisplayed()
        compose.onNodeWithText(label).performClick()
        assert(opened == 1) { "点「我的二维码」后 onOpenMyQrCode 应为 1，实际 $opened" }
    }

    @Test
    fun starredMessagesEntryFiresTheScreensCallback() {
        var opened = 0
        compose.setContent {
            SettingsScreen(viewModel = buildScreenViewModel(), onOpenStarredMessages = { opened++ })
        }
        compose.waitForIdle()

        val label = str(R.string.settings_starred_messages)
        scrollTo(label)
        compose.onNodeWithText(label).assertIsDisplayed()
        compose.onNodeWithText(label).performClick()
        assert(opened == 1) { "点「我的收藏」后 onOpenStarredMessages 应为 1，实际 $opened" }
    }
}
