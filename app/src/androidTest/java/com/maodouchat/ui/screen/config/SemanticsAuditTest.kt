package com.maodouchat.ui.screen.config

import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.maodouchat.core.model.PostDto
import com.maodouchat.core.model.Cursor
import com.maodouchat.core.model.SecurityPreferences
import com.maodouchat.core.model.SecurityPreferencesPatch
import com.maodouchat.core.model.SettingsPrivacy
import com.maodouchat.core.model.SettingsPrivacyPatch
import com.maodouchat.core.model.SettingsProfile
import com.maodouchat.settings.repository.SettingsRepository
import com.maodouchat.core.model.SettingsSession
import com.maodouchat.ui.screen.settings.SecurityCoordinator
import com.maodouchat.ui.screen.settings.SettingsScreen
import com.maodouchat.ui.screen.settings.SettingsViewModel
import com.maodouchat.explore.repository.FeedController
import com.maodouchat.explore.repository.FeedRepository
import com.maodouchat.core.model.FeedSession
import com.maodouchat.ui.screen.explore.ExploreOrchestrator
import com.maodouchat.ui.screen.explore.ExploreScreen
import com.maodouchat.ui.screen.explore.ExploreViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import com.maodouchat.ui.screen.call.CallScreen
import com.maodouchat.domain.calls.CallState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.roundToInt

@RunWith(AndroidJUnit4::class)
class SemanticsAuditTest {

    @get:Rule
    val compose = createComposeRule()

    private companion object {
        /** Material 最小触控目标（dp）。 */
        const val MIN_TOUCH_DP = 48f
    }

    private class Issue(val label: String, val detail: String)

    private fun density(): Float =
        InstrumentationRegistry.getInstrumentation().targetContext.resources.displayMetrics.density

    /** 审计过的可点击节点数——0 说明探针瞎了，结论不可信（防自欺）。只计**已放置**（可见）节点。 */
    private var auditedClickables = 0

    /**
     * 未放置（0×0 边界）的可点击节点数——懒列表折叠在屏外、动画初帧等。
     * 它们既触摸不到、TalkBack 也读不到，不构成无障碍问题，探针**跳过两类检查**并单独计数，
     * 避免把「屏外内容」误报成「坏按钮」。
     */
    private var auditedUnplaced = 0

    /** 审计到的标题（heading）节点数——供「每屏至少一个标题」断言使用。 */
    private var auditedHeadings = 0

    /** 遍历语义树，收集「可点击但读不出名字」「触控目标过小」两类问题，并统计 heading。 */
    private fun audit(node: SemanticsNode, out: MutableList<Issue>) {
        val config = node.config
        if (config.contains(SemanticsProperties.Heading)) auditedHeadings += 1
        val clickable = config.contains(SemanticsActions.OnClick)
        val bounds = node.touchBoundsInRoot
        val placed = bounds.width > 0f && bounds.height > 0f
        if (clickable && placed) auditedClickables += 1
        if (clickable && !placed) auditedUnplaced += 1
        if (clickable && placed) {
            val texts = config.getOrNull(SemanticsProperties.Text)
                ?.joinToString("|") { it.text }.orEmpty()
            val desc = config.getOrNull(SemanticsProperties.ContentDescription)
                ?.joinToString("|").orEmpty()
            val editable = config.getOrNull(SemanticsProperties.EditableText)?.text.orEmpty()
            val name = desc.ifBlank { texts }.ifBlank { editable }.trim()
            if (name.isBlank()) {
                val childTexts = mutableListOf<String>()
                fun collectTexts(n: SemanticsNode) {
                    n.config.getOrNull(SemanticsProperties.Text)?.forEach { childTexts += it.text }
                    n.config.getOrNull(SemanticsProperties.ContentDescription)?.forEach { childTexts += it }
                    n.children.forEach { collectTexts(it) }
                }
                collectTexts(node)
                val tags = node.config.getOrNull(SemanticsProperties.TestTag)
                val role = node.config.getOrNull(SemanticsProperties.Role)
                out += Issue(
                    "clickable-without-name",
                    "id=${node.id} bounds=${node.touchBoundsInRoot} role=$role tag=$tags " +
                        "descendantTexts=${childTexts.take(6)}",
                )
            }
            val d = density()
            val wDp = bounds.width / d
            val hDp = bounds.height / d
            if (wDp < MIN_TOUCH_DP || hDp < MIN_TOUCH_DP) {
                out += Issue(
                    "touch-target-too-small",
                    "${wDp.roundToInt()}x${hDp.roundToInt()}dp id=${node.id} name=$name",
                )
            }
        }
        node.children.forEach { audit(it, out) }
    }

    /** @return (可点击节点数, heading 数, 问题列表)。多 root 场景（弹窗/权限对话框）逐个审计。 */
    private fun auditScreen(tag: String): Triple<Int, Int, List<Issue>> {
        compose.waitForIdle()
        auditedClickables = 0
        auditedHeadings = 0
        auditedUnplaced = 0
        val issues = mutableListOf<Issue>()
        compose.onAllNodes(isRoot()).fetchSemanticsNodes().forEach { audit(it, issues) }
        android.util.Log.i(
            "SemanticsAudit",
            "[$tag] 审计了 $auditedClickables 个可点击节点、$auditedHeadings 个 heading、" +
                "跳过 $auditedUnplaced 个未放置节点，问题 ${issues.size} 条",
        )
        return Triple(auditedClickables, auditedHeadings, issues)
    }

    private fun assertClean(tag: String, minClickables: Int, minHeadings: Int = 0) {
        val (count, headings, issues) = auditScreen(tag)
        assert(count >= minClickables) {
            "探针可能失明：[$tag] 只审计到 $count 个可点击节点（期望 ≥ $minClickables）"
        }
        assert(headings >= minHeadings) {
            "[$tag] 期望至少 $minHeadings 个 heading 节点（TalkBack 标题导航），实测 $headings"
        }
        assert(issues.isEmpty()) {
            "[$tag] 无障碍问题 ${issues.size} 条：\n" +
                issues.joinToString("\n") { "  - ${it.label}: ${it.detail}" }
        }
    }

    /**
     * 探针自检（负控制）：一个**故意没名字**的大点击区必须被抓到；
     * 名字齐全的屏幕必须 0 问题。没有这条，探针可能整体失明而全绿。
     */
    @Test
    fun probeDetectsDeliberatelyUnnamedButton() {
        compose.setContent {
            androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize()) {
                androidx.compose.foundation.layout.Box(
                    // 真·无名字：可点击区里**没有任何** text/contentDescription/EditableText。
                    androidx.compose.ui.Modifier
                        .size(200.dp)
                        .clickable { }
                )
            }
        }
        val (count, _, issues) = auditScreen("self-check-unnamed")
        assert(count == 1) { "自检区应只有 1 个可点击节点，实际 $count" }
        assert(issues.size == 1 && issues.single().label == "clickable-without-name") {
            "自检失败：无名字点击区未被识别，实际问题=$issues"
        }
    }

    @Test
    fun chatListSemanticsAreClean() {
        // 与 ConfigRobustnessTest 同款构造：真 Application + 真 VM（默认参数会自己装配）。
        val viewModel = com.maodouchat.ui.screen.chatlist.ChatListViewModel(
            InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
                as android.app.Application
        )
        compose.setContent {
            com.maodouchat.ui.screen.chatlist.ChatListScreen(
                viewModel = viewModel,
                onChatClick = {},
                onOpenGroupDetail = {},
                onOpenGlobalSearch = {},
                onOpenNotificationCenter = {},
                onNavigateToTab = {},
                onOpenScan = {},
            )
        }
        // 实测 12 个可点击（搜索框/文件夹 chips/顶栏图标/重试按钮…）；下界留 10 防装配漂移。
        assertClean("chatlist", minClickables = 10, minHeadings = 1)
    }

    @Test
    fun callScreenSemanticsAreClean() {
        compose.setContent {
            CallScreen(
                contactName = "alice",
                isIncoming = true,
                callState = CallState.RINGING,
            )
        }
        assertClean("call", minClickables = 2, minHeadings = 1)
    }

    // ---------- 第五、六屏：Settings / Explore（fake 复刻自 ConfigRobustnessTest 与 ExploreScreenUiTest） ----------

    private fun application(): android.app.Application =
        InstrumentationRegistry.getInstrumentation()
            .targetContext.applicationContext as android.app.Application

    /** 复刻自 ConfigRobustnessTest（SettingsRepository 7 方法全返回空/成功值）。 */
    private fun fakeSettingsRepository() = object : SettingsRepository {
        private val session = SettingsSession("owner-1")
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
            session: SettingsSession,
            patch: SecurityPreferencesPatch,
        ): Result<SecurityPreferences> = Result.success(
            SecurityPreferences(
                appLockTimeoutMinutes = 5L, screenSecureEnabled = false, sensitiveGateEnabled = false,
            )
        )
    }

    @Test
    fun settingsScreenSemanticsAreClean() {
        val repo = fakeSettingsRepository()
        val vm = SettingsViewModel(
            application = application(),
            settingsRepository = repo,
            securityCoordinator = SecurityCoordinator(repo),
        )
        compose.setContent { SettingsScreen(viewModel = vm) }
        assertClean("settings", minClickables = 3, minHeadings = 1)
    }

    /** 复刻自 ExploreScreenUiTest（5 方法 FeedRepository，logged-in + 空 feed）。 */
    private fun fakeFeedRepository(): FeedRepository = object : FeedRepository {
        override fun currentSession(): FeedSession? = FeedSession("owner-1")
        override fun isCurrent(session: FeedSession): Boolean = true
        override suspend fun load(
            session: FeedSession,
            cursor: Cursor?,
        ): Result<List<PostDto>> = Result.success(emptyList())
        override suspend fun publish(
            session: FeedSession,
            content: String,
            imageUrls: List<String>,
            visibility: String?,
        ): Result<PostDto> = Result.failure(NotImplementedError("本测试不需要发布"))
    }

    @Test
    fun exploreScreenSemanticsAreClean() {
        val feedController = FeedController(fakeFeedRepository())
        val orchestrator = ExploreOrchestrator(
            application = application(),
            scope = CoroutineScope(Dispatchers.Main),
            feedController = feedController,
        )
        val vm = ExploreViewModel(
            application = application(),
            feedController = feedController,
            orchestrator = orchestrator,
        )
        compose.setContent { ExploreScreen(viewModel = vm) }
        assertClean("explore", minClickables = 2, minHeadings = 1)
    }

    // ---------- 第七、八屏：Contacts / Login（真 VM + 真 Application，装配同 ChatListViewModel 款） ----------

    @Test
    fun contactsScreenSemanticsAreClean() {
        val vm = com.maodouchat.ui.screen.contacts.ContactsViewModel(application())
        compose.setContent {
            com.maodouchat.ui.screen.contacts.ContactsScreen(viewModel = vm)
        }
        // 实测 10 个可点击（权限说明弹窗 + 空态入口 + 顶栏）；阈值取下界 8（探针纪律：先测量再设阈值）。
        assertClean("contacts", minClickables = 8, minHeadings = 1)
    }

    @Test
    fun loginScreenSemanticsAreClean() {
        val vm = com.maodouchat.ui.screen.login.LoginViewModel(application())
        compose.setContent {
            com.maodouchat.ui.screen.login.LoginScreen(viewModel = vm)
        }
        // 实测 8 个可点击；阈值取下界 6。
        assertClean("login", minClickables = 6, minHeadings = 1)
    }

    // ---------- 第九、十、十一屏：Starred / NotificationCenter / GlobalSearch（真 VM 直构） ----------

    @Test
    fun starredMessagesScreenSemanticsAreClean() {
        val vm = com.maodouchat.ui.screen.chatdetail.StarredMessagesViewModel(
            application(), androidx.lifecycle.SavedStateHandle(),
        )
        compose.setContent {
            com.maodouchat.ui.screen.chatdetail.StarredMessagesScreen(onBack = {}, viewModel = vm)
        }
        // 实测 2 个可点击（返回 + 列表项）。
        assertClean("starred", minClickables = 2, minHeadings = 1)
    }

    @Test
    fun notificationCenterScreenSemanticsAreClean() {
        val vm = com.maodouchat.ui.screen.chatlist.NotificationCenterViewModel(application())
        compose.setContent {
            com.maodouchat.ui.screen.chatlist.NotificationCenterScreen(onBack = {}, viewModel = vm)
        }
        // 实测 3 个可点击（返回 + 列表项）。
        assertClean("notifcenter", minClickables = 2, minHeadings = 1)
    }

    @Test
    fun globalSearchScreenSemanticsAreClean() {
        val vm = com.maodouchat.ui.screen.chatlist.GlobalSearchViewModel(application())
        compose.setContent {
            com.maodouchat.ui.screen.chatlist.GlobalSearchScreen(
                onBack = {},
                onOpenResult = { _, _ -> },
                viewModel = vm,
            )
        }
        // 实测 9 个可点击（返回 + 搜索框 + 过滤 chips 等）；阈值取下界 7。
        assertClean("globalsearch", minClickables = 7, minHeadings = 1)
    }
    // ---------- 第十二~十五屏：助手 / 动态 / 媒体中心 / AI 任务（2026-09-29 扩面） ----------

    @Test
    fun maodouAgentScreenSemanticsAreClean() {
        compose.setContent {
            com.maodouchat.ui.screen.ai.MaodouAgentScreen(onBack = {}, onOpenSettings = {})
        }
        // 实测 8 个可点击（返回 + 输入/发送 + 建议 chips 等）；阈值取下界 6。
        assertClean("maodouagent", minClickables = 6, minHeadings = 1)
    }

    @Test
    fun momentsScreenSemanticsAreClean() {
        compose.setContent {
            com.maodouchat.ui.screen.explore.MomentsScreen()
        }
        // 实测 2 个可点击（返回 + 发动态入口；空态下与 call 同量级）；阈值取下界 2。
        assertClean("moments", minClickables = 2, minHeadings = 1)
    }

    @Test
    fun mediaCenterScreenSemanticsAreClean() {
        compose.setContent {
            com.maodouchat.ui.screen.chatdetail.MediaCenterScreen(onBack = {}, onOpenMessage = {})
        }
        // 实测 6 个可点击（返回 + 分类 chips + 空态重试等）；阈值取下界 4。
        assertClean("mediacenter", minClickables = 4, minHeadings = 1)
    }

    @Test
    fun aiTasksScreenSemanticsAreClean() {
        compose.setContent {
            com.maodouchat.ui.screen.chatdetail.AiTasksScreen(onBack = {})
        }
        // 实测 2 个可点击（返回 + 筛选/搜索入口；空态下）；阈值取下界 2。
        assertClean("aitasks", minClickables = 2, minHeadings = 1)
    }
    // ---------- 第十六~二十一屏：设置族（2026-09-29 扩面二） ----------

    @Test
    fun accountSecurityScreenSemanticsAreClean() {
        compose.setContent {
            com.maodouchat.ui.screen.settings.AccountSecurityScreen()
        }
        // 实测 2 个可点击（首屏返回 + 首个开关行；其余 9 个在屏外未放置，探针跳过）。
        assertClean("accountsecurity", minClickables = 2)
    }

    @Test
    fun generalSettingsScreenSemanticsAreClean() {
        compose.setContent {
            com.maodouchat.ui.screen.settings.GeneralSettingsScreen()
        }
        // 实测 17 个可点击（17 个可见 + 44 个屏外未放置被跳过），问题 0 条；阈值取下界 14（留 3 个余量）。
        // 2026-11-30（#2321）：Accent Color 从单行 horizontalScroll 改成 FlowRow 两行
        // （8 个 48dp 触控球单行放不下，最右红球被屏幕右缘裁掉一半）后，第二行位于折叠线下，
        // 探针按设计计为未放置而跳过，可见可点击数由 22 降到 17。审计目的（探针自检 +
        // 无障碍问题检测）不变：无障碍问题一条未增（实测问题 0 条），减少的只是屏外节点数。
        assertClean("generalsettings", minClickables = 14, minHeadings = 1)
    }

    @Test
    fun notificationSettingsScreenSemanticsAreClean() {
        compose.setContent {
            com.maodouchat.ui.screen.settings.NotificationSettingsScreen()
        }
        // 实测 11 个可点击（1 个屏外未放置被跳过）；阈值取下界 9。
        assertClean("notificationsettings", minClickables = 9, minHeadings = 1)
    }

    @Test
    fun moderationScreenSemanticsAreClean() {
        compose.setContent {
            com.maodouchat.ui.screen.settings.ModerationScreen()
        }
        // 实测 10 个可点击；阈值取下界 8。
        assertClean("moderation", minClickables = 8, minHeadings = 1)
    }

    @Test
    fun blockedUsersScreenSemanticsAreClean() {
        compose.setContent {
            com.maodouchat.ui.screen.settings.BlockedUsersScreen(onBack = {})
        }
        // 实测 2 个可点击（空态：返回 + 空态提示）；阈值取下界 2。
        assertClean("blockedusers", minClickables = 1, minHeadings = 1)
    }

    @Test
    fun aboutScreenSemanticsAreClean() {
        compose.setContent {
            com.maodouchat.ui.screen.settings.AboutScreen()
        }
        // 实测 3 个可点击（返回 + 版本行等）；阈值取下界 2。
        assertClean("about", minClickables = 2, minHeadings = 1)
    }
    // ---------- 第二十二~三十屏：其余设置/工具族（2026-09-29 扩面三） ----------

    @Test
    fun callHistoryScreenSemanticsAreClean() {
        compose.setContent {
            com.maodouchat.ui.screen.call.CallHistoryScreen(onBack = {}, onCall = { _, _, _ -> })
        }
        // 实测 1 个可点击（仅返回；空态列表无可点行）；阈值取下界 1。
        assertClean("callhistory", minClickables = 1, minHeadings = 1)
    }

    @Test
    fun myQrCodeScreenSemanticsAreClean() {
        compose.setContent {
            com.maodouchat.ui.screen.contacts.MyQrCodeScreen()
        }
        // 实测 8 个可点击（返回 + 保存/分享等）；阈值取下界 6。
        assertClean("myqrcode", minClickables = 6, minHeadings = 1)
    }

    @Test
    fun scanScreenSemanticsAreClean() {
        compose.setContent {
            com.maodouchat.ui.screen.contacts.ScanScreen()
        }
        // 实测本机 4 个可点击（返回 + 手电/相册等）、CI 模拟器 2 个（无摄像头能力降级）；阈值取下界 2。
        assertClean("scan", minClickables = 2, minHeadings = 1)
    }

    @Test
    fun themeEditorScreenSemanticsAreClean() {
        compose.setContent {
            com.maodouchat.ui.screen.settings.ThemeEditorScreen()
        }
        // 实测 21 个可点击（色槽/预设/保存等）；阈值取下界 17。
        assertClean("themeeditor", minClickables = 17, minHeadings = 1)
    }

    @Test
    fun themeWorkbenchScreenSemanticsAreClean() {
        compose.setContent {
            com.maodouchat.ui.screen.settings.ThemeWorkbenchScreen()
        }
        // 实测 6 个可点击；阈值取下界 5。
        assertClean("themeworkbench", minClickables = 5, minHeadings = 1)
    }

    @Test
    fun watermarkForensicScreenSemanticsAreClean() {
        compose.setContent {
            com.maodouchat.ui.screen.settings.WatermarkForensicScreen(onBack = {})
        }
        // 实测 2 个可点击（返回 + 空态/刷新）；阈值取下界 2。
        assertClean("watermarkforensic", minClickables = 2, minHeadings = 1)
    }

    @Test
    fun aiPrivacyScreenSemanticsAreClean() {
        compose.setContent {
            com.maodouchat.ui.screen.settings.AiPrivacySettingsScreen()
        }
        // 实测 9 个可点击（19 个屏外未放置被跳过）；阈值取下界 7。
        assertClean("aiprivacy", minClickables = 7, minHeadings = 1)
    }

    @Test
    fun myReportsScreenSemanticsAreClean() {
        compose.setContent {
            com.maodouchat.ui.screen.settings.MyReportsScreen()
        }
        // 实测本机 2 个可点击（空态）、CI 模拟器 1 个（加载态差异）；阈值取下界 1。
        assertClean("myreports", minClickables = 1, minHeadings = 1)
    }

    @Test
    fun serverSettingsScreenSemanticsAreClean() {
        compose.setContent {
            com.maodouchat.ui.screen.settings.ServerSettingsScreen()
        }
        // 实测 5 个可点击；阈值取下界 4。
        assertClean("serversettings", minClickables = 4, minHeadings = 1)
    }

    // ---------- 第三十一屏：会话详情（主聊天屏，真 Room 播种 + 真 VM） ----------

    @Test
    fun chatDetailScreenSemanticsAreClean() {
        // 与 ChatDetailScreenDataTest 同款构造：真 Room 播种 + SavedStateHandle 带 chatId 的真 VM。
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val db = com.maodouchat.data.local.AppDatabase.getInstance(ctx)
        kotlinx.coroutines.runBlocking {
            db.chatDao().deleteAllChats()
            db.chatDao().insertChats(
                listOf(
                    com.maodouchat.data.local.entity.ChatEntity(
                        id = "audit-chat-1",
                        isGroup = false,
                        lastMessage = "hi",
                        lastMessageTime = 1_000L,
                    )
                )
            )
        }
        val vm = com.maodouchat.ui.screen.chatdetail.ChatDetailViewModel(
            application(),
            androidx.lifecycle.SavedStateHandle(mapOf("chatId" to "audit-chat-1")),
        )
        compose.setContent {
            com.maodouchat.ui.screen.chatdetail.ChatDetailRoute(viewModel = vm)
        }
        compose.waitUntil(timeoutMillis = 10_000) {
            compose.onAllNodes(androidx.compose.ui.test.hasContentDescription(
                InstrumentationRegistry.getInstrumentation().targetContext.getString(com.maodouchat.R.string.common_back)
            )).fetchSemanticsNodes().isNotEmpty()
        }
        try {
            // 实测 11 个可点击（顶栏 6 + 输入区 5；空时间线）；阈值取下界 9。
            assertClean("chatdetail", minClickables = 9, minHeadings = 1)
        } finally {
            // 放在 finally：用例失败（如探针报问题）也必须清干净，否则残留会话行
            // 会污染后面的 chatlist 审计（本轮实测踩过：超时失败 → 残留行 → chatlist 红）。
            kotlinx.coroutines.runBlocking { db.chatDao().deleteAllChats() }
        }
    }
    // ---------- 第三十二屏：群详情（真 Room 播种群会话 + SavedStateHandle 真 VM） ----------

    @Test
    fun groupDetailScreenSemanticsAreClean() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val db = com.maodouchat.data.local.AppDatabase.getInstance(ctx)
        kotlinx.coroutines.runBlocking {
            db.chatDao().deleteAllChats()
            db.chatDao().insertChats(
                listOf(
                    com.maodouchat.data.local.entity.ChatEntity(
                        id = "audit-group-1",
                        isGroup = true,
                        lastMessage = "hi",
                        lastMessageTime = 1_000L,
                    )
                )
            )
        }
        val vm = com.maodouchat.ui.screen.chatdetail.GroupDetailViewModel(
            application(),
            androidx.lifecycle.SavedStateHandle(mapOf("chatId" to "audit-group-1")),
        )
        compose.setContent {
            com.maodouchat.ui.screen.chatdetail.GroupDetailScreen(onBack = {}, viewModel = vm)
        }
        compose.waitUntil(timeoutMillis = 10_000) {
            compose.onAllNodes(androidx.compose.ui.test.hasContentDescription(
                InstrumentationRegistry.getInstrumentation().targetContext.getString(com.maodouchat.R.string.common_back)
            )).fetchSemanticsNodes().isNotEmpty()
        }
        try {
            // 实测 15 个可点击（4 个屏外未放置被跳过）；阈值取下界 12；标题已加 heading()。
            assertClean("groupdetail", minClickables = 12, minHeadings = 1)
        } finally {
            kotlinx.coroutines.runBlocking { db.chatDao().deleteAllChats() }
        }
    }

    // ---------- 第三十三~三十六屏：群玩族（投票/签到/接龙/PK，SavedStateHandle 真 VM） ----------

    private fun groupPlaySavedState() = androidx.lifecycle.SavedStateHandle(mapOf("chatId" to "audit-group-play-1"))

    @Test
    fun groupPollScreenSemanticsAreClean() {
        val vm = com.maodouchat.ui.screen.groupplay.GroupPollViewModel(application(), groupPlaySavedState())
        compose.setContent {
            com.maodouchat.ui.screen.groupplay.GroupPollScreen(onBack = {}, viewModel = vm)
        }
        // 实测 8 个可点击（返回 + 选项/添加/两个开关行/创建等）；阈值取下界 6；标题已加 heading()。
        assertClean("grouppoll", minClickables = 6, minHeadings = 1)
    }

    @Test
    fun groupCheckinScreenSemanticsAreClean() {
        val vm = com.maodouchat.ui.screen.groupplay.GroupCheckinViewModel(application(), groupPlaySavedState())
        compose.setContent {
            com.maodouchat.ui.screen.groupplay.GroupCheckinScreen(onBack = {}, viewModel = vm)
        }
        // 实测 2 个可点击（返回 + 签到按钮）；阈值取下界 2；标题已加 heading()。
        assertClean("groupcheckin", minClickables = 2, minHeadings = 1)
    }

    @Test
    fun groupChainScreenSemanticsAreClean() {
        val vm = com.maodouchat.ui.screen.groupplay.GroupChainViewModel(application(), groupPlaySavedState())
        compose.setContent {
            com.maodouchat.ui.screen.groupplay.GroupChainScreen(onBack = {}, viewModel = vm)
        }
        // 实测 4 个可点击；阈值取下界 3；标题已加 heading()。
        assertClean("groupchain", minClickables = 3, minHeadings = 1)
    }

    @Test
    fun groupPkScreenSemanticsAreClean() {
        val vm = com.maodouchat.ui.screen.groupplay.GroupPkViewModel(application(), groupPlaySavedState())
        compose.setContent {
            com.maodouchat.ui.screen.groupplay.GroupPkScreen(onBack = {}, viewModel = vm)
        }
        // 实测 4 个可点击；阈值取下界 3；标题已加 heading()。
        assertClean("grouppk", minClickables = 3, minHeadings = 1)
    }
    // ---------- 第三十七~四十一屏：探索/联系人补充族（2026-09-29 扩面四） ----------

    @Test
    fun nearbyScreenSemanticsAreClean() {
        compose.setContent {
            com.maodouchat.ui.screen.explore.NearbyScreen()
        }
        // 实测 4 个可点击（返回 + 开关 + 权限/空态动作）；阈值取下界 3。
        assertClean("nearby", minClickables = 3)
    }

    @Test
    fun authorProfileScreenSemanticsAreClean() {
        compose.setContent {
            com.maodouchat.ui.screen.explore.AuthorProfileScreen(authorId = "audit-author-1")
        }
        // 实测 3 个可点击（返回 + 关注/发消息等空态动作）；阈值取下界 2。
        assertClean("authorprofile", minClickables = 2)
    }

    @Test
    fun postDetailScreenSemanticsAreClean() {
        compose.setContent {
            com.maodouchat.ui.screen.explore.PostDetailScreen(postId = "audit-post-1")
        }
        // 实测 3 个可点击（返回 + 点赞/评论等）；阈值取下界 2。
        assertClean("postdetail", minClickables = 2)
    }

    @Test
    fun joinGroupInviteScreenSemanticsAreClean() {
        compose.setContent {
            com.maodouchat.ui.screen.contacts.JoinGroupInviteScreen(
                inviteCode = "audit-invite-1",
                onBack = {},
                onJoined = {},
            )
        }
        // 实测 2 个可点击（返回 + 重试/加入）；阈值取下界 2。
        assertClean("joingroupinvite", minClickables = 2)
    }

    @Test
    fun developerBotsScreenSemanticsAreClean() {
        compose.setContent {
            com.maodouchat.ui.screen.settings.DeveloperBotsScreen(onBack = {})
        }
        // 实测 4 个可点击（返回 + 机器人行等）；阈值取下界 3。
        assertClean("developerbots", minClickables = 3)
    }

    // ==================================================================
    // 2026-11-30 深水区扩面：聊天详情「气泡内部」/ 多选工具条 / 长按操作面板、
    // 群玩投票卡、AI 任务行。
    //
    // 为什么另起用例而不是扩 origin/main 已有的 chatDetailScreenSemanticsAreClean：
    // 已有那条只覆盖**空时间线**（顶栏 + 输入区，实测 11 个可点击），气泡、引用块、
    // 反应条、多选工具条、长按面板一行都没渲染过——这些恰好是按钮最密的地方。
    // 所以这里按「组件 + 合成状态」再开一组，把每一块单独铺开审计。
    //
    // 群玩 / AI 任务同理：origin/main 已有 groupPoll / groupPk / groupChain /
    // groupCheckin / aiTasks 这几条**屏级**用例，但它们渲染的是「空态页面」——
    // 群玩页没有投票、任务列表没有任务行，于是
    //   - 群玩：气泡里那张 InteractivePollCard（用户真正会点的那张）从没被渲染过；
    //   - AI 任务：AiTaskRow（完成勾选框 / 加日历 / 删除）从没被渲染过。
    // 这两条「会话内形态」才是缺口，下面按组件 + 合成状态补上。
    // ==================================================================

    /**
     * 触控目标这条断言的**真实边界**（2026-11-30 在 Robolectric 上实测钉死）。
     *
     * 结论：当前 Compose（1.11.1 / BOM 2026.05.00）下，「触控目标 < 48dp」
     * 这条断言**结构上不可达**——它既不会误报，也永远不会真报，只给虚假的安全感。
     * 依据（源码）：
     * - `SemanticsConfiguration.useMinimumTouchTarget = (OnClick != null)`；
     * - `NodeCoordinator.touchBoundsInRoot()` 用 `calculateMinimumTouchTargetPadding`
     *   把任何带 OnClick 的节点撑到 `ViewConfiguration.minimumTouchTargetSize`（48dp），
     *   且向上遍历父级时 `clipBounds = false`（父级裁剪不会把它切小）；
     * - `Modifier.clickable` 自己还有 extendedTouchPadding 兜底。
     *
     * 这条用例把该事实钉死：30dp 的点击区，**布局**只有 30dp，**触控**却是 48dp。
     * 静态扫「`.size(30.dp)` → 触控目标过小」得到的结论全是假阳性——本任务的
     * 协调者当初就是这么被误导的。将来框架不再兜底、或审计改用布局尺寸时，
     * 这条用例会先红，团队再决定规则怎么改，而不是默默失效。
     */
    @Test
    fun probeTouchTargetIsEnforcedByFrameworkNotByLayout() {
        compose.setContent {
            androidx.compose.foundation.layout.Box(
                modifier = androidx.compose.ui.Modifier
                    .size(30.dp)
                    .clickable { }
            ) {
                androidx.compose.material3.Text("小目标", modifier = androidx.compose.ui.Modifier)
            }
        }
        val (count, _, issues) = auditScreen("self-check-touch-target")
        assert(count == 1) { "自检区应只有 1 个可点击节点，实际 $count" }
        // 框架把触控区撑到 48dp → 审计不会报「触控目标过小」。
        assert(issues.none { it.label == "touch-target-too-small" }) {
            "框架已把触控区撑到 48dp，不该报触控目标过小：$issues"
        }
        // 但**布局**仍然只有 30dp——这正是静态扫描看到、且是假阳性的那个数字。
        // 注意：可点击的是 root 的**子节点**，root 自身 config 里没有 OnClick，
        // 所以不能扫 root 再 filter，必须按「带点击动作」直接找节点。
        val node = compose.onNode(hasClickAction()).fetchSemanticsNode()
        val d = density()
        val layoutDp = (node.boundsInRoot.width / d).roundToInt()
        val touchDp = (node.touchBoundsInRoot.width / d).roundToInt()
        assert(layoutDp == 30) { "布局宽度应仍是 30dp（.size(30.dp)），实测 $layoutDp" }
        assert(touchDp >= 48) { "触控宽度应被框架撑到 ≥48dp，实测 $touchDp" }
    }

    /**
     * 「无名字点击区」这条探测的**正控制**（负控制在 [probeDetectsDeliberatelyUnnamedButton]）。
     *
     * 为什么必须有这条：这一条正是静态扫描最容易看走眼的形态——`IconButton` 里套一个
     * `Icon(..., contentDescription = null)`，图标按钮就彻底没名字了。若探针抓不到它，
     * 整个「可点击但读不出名字」这条断言就只剩理论价值。
     */
    @Test
    fun probeDetectsIconButtonWithoutContentDescription() {
        compose.setContent {
            androidx.compose.material3.IconButton(onClick = {}) {
                androidx.compose.material3.Icon(
                    Icons.Filled.Add,
                    contentDescription = null,
                )
            }
        }
        val (count, _, issues) = auditScreen("self-check-unnamed-icon-button")
        assert(count == 1) { "自检区应只有 1 个可点击节点，实际 $count" }
        assert(issues.size == 1 && issues.single().label == "clickable-without-name") {
            "自检失败：图标按钮没名字却未被识别，实际问题=$issues"
        }
    }

    // ---------- 聊天详情深水区（一）：消息气泡内部（状态行 / 引用块 / 反应条 / 群已读环） ----------

    private fun auditMessage(
        id: String,
        content: String = "hello",
        senderId: String = "peer-1",
        reactions: List<com.maodouchat.core.model.MessageReaction> = emptyList(),
        starred: Boolean = false,
        type: com.maodouchat.core.model.MessageType = com.maodouchat.core.model.MessageType.TEXT,
        meta: com.maodouchat.core.model.MessageMeta = com.maodouchat.core.model.MessageMeta(),
    ) = com.maodouchat.core.model.Message(
        id = id,
        chatId = "audit-chat-1",
        senderId = senderId,
        content = content,
        type = type,
        timestamp = 1_700_000_000_000L,
        reactions = reactions,
        starred = starred,
        meta = meta,
    )

    private fun auditRowState(
        message: com.maodouchat.core.model.Message,
        isOwn: Boolean = false,
        replyToPreview: com.maodouchat.domain.messaging.ReplyPreview? = null,
        groupReadCount: com.maodouchat.core.model.ReadCountUi? = null,
    ) = com.maodouchat.domain.messaging.ChatMessageRowState(
        message = message,
        isOwn = isOwn,
        showAvatar = !isOwn,
        showSenderName = !isOwn,
        isGroupEdge = true,
        senderName = if (isOwn) null else "alice",
        replyToPreview = replyToPreview,
        isSearchHit = false,
        animateEntry = false,
        isAnimatingRemoval = false,
        isSelected = false,
        selectionMode = false,
        currentUserId = "me",
        isVoiceTranscribing = false,
        isTranslating = false,
        fileTransferProgress = null,
        fileTransferState = null,
        fileTransferError = null,
        mediaDownloadFailed = false,
        safetyWarning = null,
        isGroupChat = groupReadCount != null,
        groupReadCount = groupReadCount,
    )

    @Test
    fun chatDetailMessageBubbleSemanticsAreClean() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val own = auditMessage("m-own", senderId = "me")
        val replied = auditMessage("m-replied")
        val reacted = auditMessage(
            "m-reacted",
            reactions = listOf(com.maodouchat.core.model.MessageReaction(userId = "me", emoji = "👍")),
        )
        val groupMsg = auditMessage("m-group")
        // 语音消息：气泡内有「播放/暂停圆钮」「倍速」「听筒/扬声器」三处小点击区。
        val voiceMsg = auditMessage(
            "m-voice",
            type = com.maodouchat.core.model.MessageType.VOICE,
            meta = com.maodouchat.core.model.MessageMeta(voiceDurationMs = 3_000L),
        )
        compose.setContent {
            androidx.compose.foundation.layout.Column(
                modifier = androidx.compose.ui.Modifier.fillMaxSize()
            ) {
                // 自己的消息 → 气泡下方的发送状态行（✓ 状态图标可点开阅读详情）。
                com.maodouchat.ui.screen.chatdetail.ChatMessageRow(
                    state = auditRowState(own, isOwn = true),
                    onImageClick = {}, onVideoClick = {}, onReply = {}, onReplyPreviewClick = {},
                    onBoundsMeasured = { _, _ -> }, onFileClick = {},
                    onPauseFileTransfer = {}, onResumeFileTransfer = {}, onCancelFileTransfer = {},
                    onRequestMediaAttachment = {}, onDismissSafety = null,
                    onQuickReaction = {}, onToggleSelection = {}, onLongPress = {},
                    onStatusClick = {},
                )
                // 对方消息 + 引用块（点击回跳原消息）。
                com.maodouchat.ui.screen.chatdetail.ChatMessageRow(
                    state = auditRowState(
                        replied,
                        replyToPreview = com.maodouchat.domain.messaging.ReplyPreview("bob", "原消息正文"),
                    ),
                    onImageClick = {}, onVideoClick = {}, onReply = {}, onReplyPreviewClick = {},
                    onBoundsMeasured = { _, _ -> }, onFileClick = {},
                    onPauseFileTransfer = {}, onResumeFileTransfer = {}, onCancelFileTransfer = {},
                    onRequestMediaAttachment = {}, onDismissSafety = null,
                    onQuickReaction = {}, onToggleSelection = {}, onLongPress = {},
                )
                // 带表情反应的消息 → 气泡下方反应 chip。
                com.maodouchat.ui.screen.chatdetail.ChatMessageRow(
                    state = auditRowState(reacted),
                    onImageClick = {}, onVideoClick = {}, onReply = {}, onReplyPreviewClick = {},
                    onBoundsMeasured = { _, _ -> }, onFileClick = {},
                    onPauseFileTransfer = {}, onResumeFileTransfer = {}, onCancelFileTransfer = {},
                    onRequestMediaAttachment = {}, onDismissSafety = null,
                    onQuickReaction = {}, onToggleSelection = {}, onLongPress = {},
                    onReactionClick = { _, _ -> },
                )
                // 群聊消息 → 气泡下方的已读进度环。
                com.maodouchat.ui.screen.chatdetail.ChatMessageRow(
                    state = auditRowState(groupMsg, groupReadCount = com.maodouchat.core.model.ReadCountUi(2, 5)),
                    onImageClick = {}, onVideoClick = {}, onReply = {}, onReplyPreviewClick = {},
                    onBoundsMeasured = { _, _ -> }, onFileClick = {},
                    onPauseFileTransfer = {}, onResumeFileTransfer = {}, onCancelFileTransfer = {},
                    onRequestMediaAttachment = {}, onDismissSafety = null,
                    onQuickReaction = {}, onToggleSelection = {}, onLongPress = {},
                    onStatusClick = {},
                )
                // 语音消息气泡（播放圆钮 / 倍速 / 听筒切换）。
                com.maodouchat.ui.screen.chatdetail.ChatMessageRow(
                    state = auditRowState(voiceMsg),
                    onImageClick = {}, onVideoClick = {}, onReply = {}, onReplyPreviewClick = {},
                    onBoundsMeasured = { _, _ -> }, onFileClick = {},
                    onPauseFileTransfer = {}, onResumeFileTransfer = {}, onCancelFileTransfer = {},
                    onRequestMediaAttachment = {}, onDismissSafety = null,
                    onQuickReaction = {}, onToggleSelection = {}, onLongPress = {},
                    onStatusClick = {},
                )
                // 群聊里「点击发送者名字 → 打开资料」：生产路径 onSenderClick 恒非空，
                // 所以发送者名是**真的可点**节点，名字就是那行文字。
                com.maodouchat.ui.screen.chatdetail.ChatMessageRow(
                    state = auditRowState(auditMessage("m-sender")),
                    onImageClick = {}, onVideoClick = {}, onReply = {}, onReplyPreviewClick = {},
                    onBoundsMeasured = { _, _ -> }, onFileClick = {},
                    onPauseFileTransfer = {}, onResumeFileTransfer = {}, onCancelFileTransfer = {},
                    onRequestMediaAttachment = {}, onDismissSafety = null,
                    onQuickReaction = {}, onToggleSelection = {}, onLongPress = {},
                    onSenderClick = {},
                )
            }
        }
        // 回归断言（2026-11-30 修复）：语音气泡里「扬声器 / 听筒」切换钮的可见字形
        // 只有「S」/「T」——不给描述的话 TalkBack 只会念出一个字母，
        // 用户既不知道这个钮是干什么的，也不知道当前走的是哪一路。
        assert(
            compose.onAllNodes(
                androidx.compose.ui.test.hasContentDescription(
                    ctx.getString(com.maodouchat.R.string.message_voice_speaker)
                )
            ).fetchSemanticsNodes().isNotEmpty()
        ) {
            "语音气泡的输出设备切换钮缺少可访问名称（应说明当前是扬声器还是听筒）"
        }
        // 实测 20 个可点击（气泡本体 + 发送状态行 + 引用块 + 反应 chip + 群已读环 +
        // 语音气泡的播放/倍速/听筒 + 发送者名；含屏外被裁剪的行）。
        // 阈值取下界 12——设备屏高与 Robolectric（320dp 宽）不同，落屏行数会变。
        assertClean("chatdetail-bubble", minClickables = 12, minHeadings = 0)
    }

    // ---------- 聊天详情深水区（二）：多选工具条 ----------

    @Test
    fun chatDetailSelectionToolbarSemanticsAreClean() {
        val messages = listOf(auditMessage("m-1"), auditMessage("m-2"))
        compose.setContent {
            com.maodouchat.ui.screen.chatdetail.ChatDetailSelectionToolbar(
                visible = true,
                selectedMessages = listOf(messages[0]),
                allMessages = messages,
                selectedIds = setOf("m-1"),
                chatIsGroup = false,
                myMemberRole = null,
                pinnedMessageIds = emptySet(),
                isSecretChat = false,
                preparingAttachmentMessageIds = emptySet(),
                onSelectAll = {}, onClearSelection = {}, onForward = {},
                onToggleStar = { _, _ -> }, onDelete = {}, onTogglePin = { _, _ -> },
                onCopied = {}, onCopyFailed = {},
            )
        }
        // 实测 8 个可点击（全选/清空/取消/转发/复制/置星/置顶/删除）；阈值取下界 6。
        assertClean("chatdetail-selection", minClickables = 6, minHeadings = 0)
    }

    // ---------- 聊天详情深水区（三）：长按操作面板 ----------

    @Test
    fun chatDetailLongPressPanelSemanticsAreClean() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val message = auditMessage("m-actions", senderId = "me")
        // 真 VM 需要真实 Room 里有这个会话（与已有 chatDetailScreenSemanticsAreClean 同款播种）。
        val db = com.maodouchat.data.local.AppDatabase.getInstance(ctx)
        kotlinx.coroutines.runBlocking {
            db.chatDao().deleteAllChats()
            db.chatDao().insertChats(
                listOf(
                    com.maodouchat.data.local.entity.ChatEntity(
                        id = "audit-chat-1",
                        isGroup = false,
                        lastMessage = "hi",
                        lastMessageTime = 1_000L,
                    )
                )
            )
        }
        val vm = com.maodouchat.ui.screen.chatdetail.ChatDetailViewModel(
            application(),
            androidx.lifecycle.SavedStateHandle(mapOf("chatId" to "audit-chat-1")),
        )
        compose.setContent {
            com.maodouchat.ui.screen.chatdetail.ChatDetailMessageActionsSheet(
                onMessageToActionsDismiss = {},
                chatCopiedMsg = "",
                chatTranslationCopiedMsg = "",
                chatTranscriptCopiedMsg = "",
                chatClipboardMessageLabel = "",
                chatClipboardTranslationLabel = "",
                chatClipboardTranscriptLabel = "",
                chatAiSurfacesVisible = true,
                message = message,
                state = com.maodouchat.core.model.ChatDetailUiState(
                    currentUserId = "me",
                    // AI 段落要开着才渲染（否则按钮是 disabled，探针数不到）。
                    aiEnabled = true,
                ),
                viewModel = vm,
                context = ctx,
                senderName = null,
                onMessageToActions = {}, onMessageToDelete = {}, onMessageToRevoke = {},
                onMessagesToForward = {}, onMessageToEdit = {}, onMessageToRemind = {},
                onMessageToTranslate = {}, onMessageToReport = {}, onMessageForReadReceipts = {},
                onMessageToAnalyzeImage = {}, onMessageToAnalyzeFile = {}, onMessageToInfo = {},
                onEditDraft = {}, onReplyTarget = {}, onSelectedMessageIds = {},
            )
        }
        compose.waitUntil(timeoutMillis = 10_000) {
            compose.onAllNodes(
                androidx.compose.ui.test.hasText(
                    ctx.getString(com.maodouchat.R.string.chat_message_actions)
                )
            ).fetchSemanticsNodes().isNotEmpty()
        }
        // 回归断言（2026-11-30 修复）：长按面板的标题要标成 heading，
        // TalkBack 才能在浮层内用「按标题导航」跳到它。
        assert(
            compose.onAllNodes(
                androidx.compose.ui.test.hasText(
                    ctx.getString(com.maodouchat.R.string.chat_message_actions)
                ) and androidx.compose.ui.test.isHeading()
            ).fetchSemanticsNodes().isNotEmpty()
        ) {
            "长按操作面板的标题应带 heading() 语义（TalkBack 标题导航）"
        }
        try {
            assertClean("chatdetail-longpress", minClickables = 5, minHeadings = 1)
        } finally {
            // 失败也要清干净：残留会话行会污染后面的 chatlist 审计。
            kotlinx.coroutines.runBlocking { db.chatDao().deleteAllChats() }
        }
    }

    // ---------- 聊天详情深水区（四）：附件菜单 ----------

    @Test
    fun chatDetailAttachMenuSemanticsAreClean() {
        compose.setContent {
            com.maodouchat.ui.screen.chatdetail.ChatDetailAttachMenu(
                visible = true,
                isGroup = false,
                isChannel = false,
                aiEnabled = true,
                attachmentsEnabled = true,
                value = "",
                onScheduleSend = {},
                disabledMessage = "",
                onSendImage = {},
                onSendViewOnceImage = {},
                onSendSpoilerImage = {},
                onPasteFromClipboard = {},
                onSendVideo = {},
                onSendFile = {},
                onSendCamera = {},
                onSendGif = {},
                onSendSticker = {},
                onSendLocation = {},
                onSendLiveLocation = {},
                onSendNudge = {},
                onRecordStart = {},
                isAiWorking = false,
                onLoadForwardTargets = {},
                isUpdatingAiSetting = false,
                silentSend = false,
                onToggleSilentSend = {},
                onOpenAiMenu = {},
                onOpenQuickPhrases = {},
                onOpenContactCardPicker = {},
                onDismiss = {},
            )
        }
        // 2026-12-14：附件面板改为 2×4（最多 8 个入口），实测 8 个可点击；
        // 仅收紧该项节点数下界到实测值，48dp/标签等检查保持不变。
        assertClean("chatdetail-attach", minClickables = 8, minHeadings = 0)
    }

    // ---------- 聊天详情深水区（五）：转发选择器（多选 → 转发的下一步） ----------

    @Test
    fun chatDetailForwardPickerSemanticsAreClean() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val messages = listOf(auditMessage("m-fwd-1"), auditMessage("m-fwd-2"))
        compose.setContent {
            com.maodouchat.ui.screen.chatdetail.ChatDetailForwardPicker(
                messages = messages,
                forwardTargets = listOf(
                    com.maodouchat.core.model.Chat(
                        id = "chat-1",
                        participants = listOf(com.maodouchat.core.model.User(id = "peer-1", name = "alice")),
                    ),
                ),
                currentUserId = "me",
                onCancel = {},
                onForwardBatch = { _, _, _ -> },
                onSendTextToChat = { _, _ -> },
                onSelectionCleared = {},
                onLoadForwardTargets = {},
            )
        }
        compose.waitUntil(timeoutMillis = 10_000) {
            // 传 2 条消息 → 标题是「转发 %1$d 条消息到」的格式化结果（不是「转发给」）。
            // 保留 2 条是刻意的：单条时 ForwardMergePolicy.isMergeable 为 false，
            // 「合并转发」开关根本不渲染，下面那条回归断言就失去意义。
            compose.onAllNodes(
                androidx.compose.ui.test.hasText(
                    ctx.getString(com.maodouchat.R.string.chat_forward_selected, messages.size)
                )
            ).fetchSemanticsNodes().isNotEmpty()
        }
        // 回归断言（2026-11-30 修复）：「合并转发」开关必须带标题的可访问名称——
        // 标题/副标题在左侧另一棵子树里，不给描述的话 TalkBack 只念「开关，已关闭」。
        assert(
            compose.onAllNodes(
                androidx.compose.ui.test.hasContentDescription(
                    ctx.getString(com.maodouchat.R.string.chat_forward_merge_title)
                )
            ).fetchSemanticsNodes().isNotEmpty()
        ) {
            "转发选择器的「合并转发」开关缺少可访问名称"
        }
        // 实测 6 个已放置可点击（搜索框/备注框/合并转发开关/取消/刷新/转发）；
        // 阈值取下界 5（会话行在屏外是否落屏随设备高度变化）。
        assertClean("chatdetail-forward", minClickables = 5, minHeadings = 0)
    }

    // ---------- 群玩深水区：投票卡（可投票态） ----------

    @Test
    fun groupPlayPollCardSemanticsAreClean() {
        val poll = com.maodouchat.domain.groups.PollListItem(
            id = "poll-1",
            question = "今天吃什么？",
            options = listOf("火锅", "烧烤"),
            multi = false,
            anonymous = false,
            closed = false,
            counts = listOf(3, 1),
            totalVoters = 4,
            myVotes = listOf(0),
        )
        compose.setContent {
            androidx.compose.foundation.layout.Column(
                modifier = androidx.compose.ui.Modifier.fillMaxSize()
            ) {
                com.maodouchat.ui.screen.groupplay.PollCard(
                    poll = poll,
                    voting = false,
                    onVote = {},
                    canClose = true,
                    closing = false,
                    onClose = {},
                )
            }
        }
        // 实测 3 个可点击（结束投票 + 两个选项行）；阈值取下界 2。
        assertClean("groupplay-pollcard", minClickables = 2, minHeadings = 0)
    }

    // ---------- 群玩深水区（二）：**会话内**的投票卡（群玩卡片的真实形态） ----------

    /**
     * 为什么 [groupPlayPollCardSemanticsAreClean] 之外还要这一条：
     * 群玩投票在聊天里有**两种形态**——
     * - `groupplay.PollCard`：群玩「投票管理」页里的卡片（origin/main 的 groupPoll 用例已覆盖），
     * - `ui/component/InteractivePollCard`：**聊天气泡里**那张卡，用户在对话里直接投票的那张。
     * 后者只在消息气泡里出现（TextMessageBubble → InteractivePollCard），
     * 群玩页的用例**一次都没渲染过它**——而它才是用户停留最久、点得最多的那张卡。
     */
    @Test
    fun groupPlayInConversationPollCardSemanticsAreClean() {
        val pollJson = kotlinx.serialization.json.buildJsonObject {
            put("id", kotlinx.serialization.json.JsonPrimitive("poll-1"))
            put("q", kotlinx.serialization.json.JsonPrimitive("今天吃什么？"))
            put(
                "options",
                kotlinx.serialization.json.buildJsonArray {
                    add(kotlinx.serialization.json.JsonPrimitive("火锅"))
                    add(kotlinx.serialization.json.JsonPrimitive("烧烤"))
                }
            )
        }
        compose.setContent {
            androidx.compose.foundation.layout.Column(
                modifier = androidx.compose.ui.Modifier.fillMaxSize()
            ) {
                com.maodouchat.ui.component.InteractivePollCard(
                    pollJson = pollJson,
                    isOwnMessage = false,
                    onVote = { _, _ -> },
                )
            }
        }
        // 实测 2 个可点击（两个选项行）；阈值取下界 2（选项数随投票配置变）。
        assertClean("groupplay-inchat-pollcard", minClickables = 2, minHeadings = 0)
    }

    // ---------- AI 任务深水区：任务行（完成框 / 日历 / 删除） ----------

    @Test
    fun aiTaskRowSemanticsAreClean() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val task = com.maodouchat.data.local.entity.AiTaskEntity(
            id = "task-1",
            chatId = "audit-chat-1",
            sourceQuery = "总结",
            title = "整理这周会议纪要",
            owner = "alice",
            dueText = "明天 18:00",
            dueAt = 1_700_100_000_000L,
            isCompleted = false,
        )
        compose.setContent {
            androidx.compose.foundation.layout.Column(
                modifier = androidx.compose.ui.Modifier.fillMaxSize()
            ) {
                com.maodouchat.ui.screen.chatdetail.AiTaskRow(
                    task = task,
                    isMutating = false,
                    onCompletedChange = {},
                    onAddToCalendar = {},
                    onDelete = {},
                )
            }
        }
        // 回归断言（2026-11-30 修复）：完成勾选框必须带任务标题的可访问名称——
        // 标题在右侧另一棵子树里，不给描述的话 TalkBack 只会念「复选框，未选中」。
        assert(
            compose.onAllNodes(
                androidx.compose.ui.test.hasContentDescription(
                    ctx.getString(com.maodouchat.R.string.ai_tasks_toggle_completed, task.title)
                )
            ).fetchSemanticsNodes().isNotEmpty()
        ) {
            "AI 任务行的完成勾选框缺少可访问名称（应含任务标题）"
        }
        // 实测 3 个可点击（完成勾选框 / 加日历 / 删除）；阈值取下界 2。
        assertClean("aitask-row", minClickables = 2, minHeadings = 0)
    }
}
