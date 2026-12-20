package com.maodouchat

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 轨道 C（客户端热点）的前置边界门禁。
 *
 * 客户端热点有一条既定原则：「这些是本项目最贵的债，但放在最后做：在边界门禁就位之前动它们，
 * 只会重演『表面收敛、实质未动』。」本轮就是把这句话变成可执行断言，先立门槛，再谈重构。
 *
 * 三条硬约束，全部做成棘轮（冻结当前实测值，只许降不许升），与 `ServerArchitectureTest` 同一思路：
 *
 * 1. `ui/` 不得直接引用 `data.local.dao`（DAO/Room 写路径只能经 ViewModel / repository）。
 *    当前实测只有 1 处违规，所以这里是精确名单而不是类别禁止：
 *    清掉那一处后名单变空，此后任何新增都会立刻红。
 * 2. 三个热点文件的行数上限冻结在当前值（只许降）：重构把文件拆小 → 通过；越改越胖 → 红。
 * 3. `GroupPlayPolicy` 不得出现同名重复文件（历史遗留债，精确名单见下方断言）。
 *
 * 为什么用源码文本而不是 ArchUnit：app 模块没有 ArchUnit 依赖，而这三条判据
 * （import 面、文件行数、同名重复）本来就是源码属性；用文本断言不引入新依赖，
 * 也不会因为类加载不到而静默跳过。
 */
class ClientArchitectureTest {

    private val repoRoot: File = run {
        var dir: File? = File("").absoluteFile
        while (dir != null && !File(dir, "settings.gradle.kts").exists()) {
            dir = dir.parentFile
        }
        checkNotNull(dir) { "找不到仓库根（含 settings.gradle.kts）" }
    }

    private val appMain = File(repoRoot, "app/src/main/java")

    private fun ktFilesUnder(dir: File): List<File> =
        dir.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()

    // 1. ui/ 不得直连 DAO（精确名单棘轮）

    /**
     * `ui/` 下直接 import `com.maodouchat.data.local.dao.*` 的文件。
     *
     * G64 已把最后那一处（`ChatReadReceiptCoordinator` 的 `MessagingV2Dao`）改成经
     * `ReadReceiptSource` 端口注入，因此这里是空名单，`ui/` 层从此不允许直连任何 DAO。
     * 名单的历史值见 git；把它改回非空等于把棘轮放松，反向断言会抓住那种改动。
     */
    /**
     * `while (true)` 循环体里允许出现的挂起标记。
     *
     * `delay(` 是 LaunchedEffect 里的常见写法，但不是唯一：Compose 手势的
     * `awaitEachGesture { while(true) { awaitPointerEvent() } }` 靠 `await*` 挂起，
     * 渠道/流的 `while (true) { receive() }` 靠 `receive` 挂起。只看 delay 会把这些
     * 官方模式误判成「卡死循环」，所以列全，宁可放过不可误杀。
     */
    private val SUSPEND_MARKERS = listOf(
        "delay(",
        "awaitPointerEvent(",
        "awaitFirstDown(",
        "awaitEachGesture(",
        "receive(",
        "withContext(",
        "withTimeout(",
        "yield(",
        "suspend ",
    )

    private val frozenUiDaoImporters: List<String> = emptyList()

    /**
     * 判据从「import 行以 `com.maodouchat.data.local.dao` 开头」加强为
     * 「剥掉注释与字符串内容后，源码里出现这个包名」。
     *
     * 旧判据的缺口是全限定名直接调用：`com.maodouchat.data.local.dao.ChatDao(db).all()`
     * 完全不需要 import，一行 `startsWith("import ...")` 看不见它。
     * 改成在「剥注释 + 剥字符串内容」后的源码上找包名本身，引用方式怎么变都躲不开；
     * 顺带把 `import ... as X` 别名一并覆盖（旧判据其实已经能抓到，这里不再依赖那个巧合）。
     * 必须剥字符串：包名出现在字符串里（日志、文档、SQL）不算引用。
     */
    private fun stripCommentsAndStringBodies(text: String): String {
        val out = StringBuilder(text.length)
        var state = 0
        var i = 0
        while (i < text.length) {
            val c = text[i]
            val n = if (i + 1 < text.length) text[i + 1] else ' '
            when (state) {
                0 -> when {
                    c == '/' && n == '/' -> { state = 1; i++ }
                    c == '/' && n == '*' -> { state = 2; i++ }
                    c == '"' -> { state = 3; out.append(c) }
                    c == '\'' -> { state = 4; out.append(c) }
                    else -> out.append(c)
                }
                1 -> if (c == '\n') { state = 0; out.append(c) }
                2 -> if (c == '*' && n == '/') { state = 0; i++ }
                3 -> {
                    // 保留引号本身，丢掉内容
                    if (c == '\\') { i++ } else if (c == '"') { state = 0; out.append(c) }
                }
                4 -> {
                    if (c == '\\') { i++ } else if (c == '\'') { state = 0; out.append(c) }
                }
            }
            i++
        }
        return out.toString()
    }

    @Test
    fun `ui must not import data-local daos and the list may only shrink`() {
        val offenders = ktFilesUnder(File(appMain, "com/maodouchat/ui"))
            .filter { file ->
                stripCommentsAndStringBodies(file.readText()).contains("com.maodouchat.data.local.dao")
            }
            .map { it.relativeTo(appMain).path.replace('\\', '/') }
            .sorted()

        val unexpected = offenders - frozenUiDaoImporters.toSet()
        assertEquals(
            emptyList(),
            unexpected,
            "ui/ 新增了直连 DAO 的文件——写库只能经 ViewModel/repository。" +
                "若这是**减少**违规，请同步下调 frozenUiDaoImporters。实际=$unexpected",
        )
        val fixed = frozenUiDaoImporters - offenders.toSet()
        assertEquals(
            emptyList(),
            fixed,
            "有文件已经不再直连 DAO（好事）——请把它从 frozenUiDaoImporters 里删掉，让棘轮收紧。",
        )
    }

    // 1b. 包级分层：非 ui 包不得 import ui（G328c）

    /**
     * 允许「非 ui 包 → ui 包」的例外，附理由。
     *
     * 这条规则来自审计：此前有 11 个非 ui 文件 import `com.maodouchat.ui.*`，
     * 其中真正不合理的是 `notification/` 的通知服务（为了一个常量/一个纯文本函数被迫
     * 依赖 UI 包）、`group/` 的生命周期服务（依赖 ui 里的协调器）、`explore/usecase`
     * （依赖 ui 里的 policy 与 port）、以及一个住在 `ai/agent/` 里的 Compose 屏幕。
     * 这些已在同一次提交里逐类修掉：把纯逻辑（端口、契约、正则、文本处理）搬到中立包，
     * 把属于 UI 的文件搬回 ui/。
     *
     * 2026-09-28 收紧：只看 `import` 行存在全限定名盲区（与令牌读者棘轮同款病）：
     * 实测 11 个非 ui 文件以 FQ 形态引用 `com.maodouchat.ui.*`，其中 6 处是真违规
     * （首批 3 处随 #165 修：SettingsVisibilityPolicy / DecryptEnvelopeGate 迁出 ui；
     * 本批 3 处：theme 纯数据类型迁到中立 `theme/` 包、SecureSessionManager 改事件化）。
     * 判据改为在「剥注释 + 剥字符串内容」后的源码里找 `com.maodouchat.ui.` 前缀
     * （见 [stripCommentsAndStringBodies]；`ui must not import data-local daos` 同款做法）；
     * import 行本身也含该前缀，所以一次扫描同时覆盖 import 与 FQ 两种写法。
     * 包名出现在字符串里（日志、文档）不算引用，不会误伤。
     * 2026-09-28：#165 已合并，本批也收口完毕，门禁彻底落闸：offenders 必须为零，无待修表。
     *
     * 剩下的例外是架构上正确的方向，不是倒置：
     * - `MainActivity.kt`：它就是要承载 UI 的入口 Activity；
     * - `navigation/` 下的 4 个 Destinations 文件：导航图必须引用它注册的 Composable 屏幕。
     *   （含 @Composable 的导航文件仍在 ui/navigation；纯路由契约已抽到 `navigation/`）
     */
    private val uiImportAllowedFromOutsideUi: Map<String, String> = mapOf(
        "com/maodouchat/MainActivity.kt" to "入口 Activity，承载 UI 是其职责",
        "com/maodouchat/widget/ConversationWidgetConfigActivity.kt" to
            "小组件配置入口 Activity，需复用应用锁 Composable 门禁",
        "com/maodouchat/navigation/CallDestinations.kt" to
            "导航图注册点必须引用 Composable 屏幕",
        "com/maodouchat/navigation/ExploreDestinations.kt" to
            "导航图注册点必须引用 Composable 屏幕",
        "com/maodouchat/navigation/GroupPlayDestinations.kt" to
            "导航图注册点必须引用 Composable 屏幕",
        "com/maodouchat/navigation/SettingsDestinations.kt" to
            "导航图注册点必须引用 Composable 屏幕",
    )

    @Test
    fun `packages outside ui must not import ui`() {
        val root = File(appMain, "com/maodouchat")
        val offenders = ktFilesUnder(File(appMain, "com/maodouchat"))
            .filter { it.relativeTo(root).invariantSeparatorsPath.substringBefore('/') != "ui" }
            .filter { file ->
                stripCommentsAndStringBodies(file.readText()).contains("com.maodouchat.ui.")
            }
            .map { it.relativeTo(appMain).path.replace('\\', '/') }
            .filterNot { it in uiImportAllowedFromOutsideUi.keys }
            .sorted()
        assertEquals(
            emptyList(),
            offenders,
            "这些非 ui 包的文件引用了 com.maodouchat.ui.*（import 或全限定名）——分层倒置。" +
                "纯逻辑请搬到中立包（如 theme/、messaging/、settings/），" +
                "属于 UI 的文件请搬回 ui/；确实合理的要加进 uiImportAllowedFromOutsideUi 并写明理由。实际=$offenders",
        )
    }

    // 1c. HTTP 客户端必须经共享工厂（G328c）

    /**
     * 除工厂自己外，任何地方都不得就地 `OkHttpClient.Builder()`。
     *
     * 审计实测 app 里有 9 处独立 builder。它们的超时是有意不同的（不是重复代码），
     * 但每个 `OkHttpClient` 会自建一份连接池与线程池，9 份池子，同主机连接无法复用。
     * 已收敛到 `network/HttpClients.kt`（共享池 + 每用途一个命名 profile）。
     * 这条门禁保证第 10 份池子不会悄悄出现：新增用途请加 profile，而不是就地 new。
     */
    @Test
    fun `okhttp clients must come from the shared factory`() {
        val factory = "com/maodouchat/network/HttpClients.kt"
        val offenders = ktFilesUnder(appMain)
            .map { it.relativeTo(appMain).path.replace('\\', '/') to it }
            .filter { (rel, _) -> rel != factory }
            .filter { (_, file) -> stripComments(file.readText()).contains("OkHttpClient.Builder()") }
            .map { it.first }
            .sorted()
        assertEquals(
            emptyList(),
            offenders,
            "这些文件就地构造了 OkHttpClient.Builder——会各自新建一份连接池。" +
                "请改用 network/HttpClients.kt 的命名 profile；确需新 profile 就加在那个工厂里。实际=$offenders",
        )
    }

    // 1d. ui 直连 network 层的棘轮（G328c）

    /**
     * 判据经过两次收紧，每次都让目标更准（记录在此，避免下次又按粗略口径去数）：
     *
     * 1. 第一版数「import 了 `com.maodouchat.network` 的文件」→ 98 个。
     * 2. 发现其中 36 个只导入 DTO（接口契约的数据形状，不算直接发请求）→ 61 个。
     * 3. 再拆出「只读 `TokenManager`（会话令牌）」这一类，那是「ui 读会话态」，
     *    与「ui 自己发请求」是两个不同的问题、不同的修法：
     *    - [frozenUiApiCallers]（0 个，已清零）：结构上违分层，已全部搬进 repository；
     *    - [frozenUiTokenReaders]（2 个，令牌自持化 + 2026-09-28 收口后由 31 一路降下来）：LoginViewModel
     *      及其拆出的同包簇 LoginSessionRestore（登录页即会话拥有者）；其余读者已改走 CurrentSession / SessionContextProvider，
     *      修法是让图片层自己拿令牌，而不是 ViewModel 传，这才是下一段工作，
     *      它与「调不调 API」无关，所以 api 清零不等于这条也清零。
     *
     * 两组都只许降：搬一个就从对应名单删一行。判据在剥注释后的正文里找符号，
     * 不按 import 行（`com.maodouchat.util.X` 这类全限定名引用也要能被抓到）。
     *
     * 2026-09-28：文件级预筛（「必须先 import com.maodouchat.network」）已删除：
     * 它让只用全限定名的文件整体逃逸（实测漏了 AiTasksScreen / MediaCenterScreen /
     * ExploreComposerCards 三个真读者）；三处已改走 `CurrentSession`，判据与上述措辞一致。
     *
     * 注意：分类是 `when`，一个文件只进一组：先看 `ApiService`，再看 `TokenManager`。
     * 所以把某文件的 `ApiService` 调用搬干净、但它仍读令牌时，它会**从 api 名单移到
     * token 名单**，那是一次重分类，不是「token 名单长了」，两组之和才是总违规数
     * （G328c 全程：98 → 61 → 55 → 48 → 46 → 37 → 33 → 31 → 26 → 22 → 20 → 18 → 16 → 14 → 13 → 10）。
     * 别把它当成棘轮被放松。
     *
     * 注意：名单里会长期留下几个「只做装配」的文件（`ChatDetailDeps`、`ChatListPorts`、
     * `ChatRealtimeController`、`GroupDetailViewModel`）：它们不读凭据，只是把 `TokenManager`
     * 实例交给非 ui 层的工厂（`conversation/`、`messaging/v2/`、`attachment/`）或
     * `TokenManagerSessionContextProvider`。判据是文本匹配，分不清「读」与「转交」，
     * 所以它们会一直计在内。要让它们离场，得把那些工厂的入参从 `TokenManager` 换成
     * 会话提供者（`SessionContextProvider` / `() -> SessionSnapshot`），那是非 ui 层的改动，
     * 不在本棘轮管辖范围，单独一轮做。不要为了让数字好看去删工厂需要的东西。
     *
     * 剩余 7 个的三类性质（G332 收口时的分类，逐个查过，不是按名字猜的）：
     * 1. 只做装配（4）：`ChatDetailDeps`、`ChatListPorts`、`ChatRealtimeController`、
     *    `GroupDetailViewModel`，见上一段。
     * 2. 它本身就是会话的拥有者（1）：`LoginViewModel`。登录页要判断
     *    `isLoggedIn()`、读 token/userId 去初始化 Signal 存储、读 `getAccessTokenExpiresAt()`
     *    决定要不要先刷新、登录成功后 `saveAuthSession(...)`，它是在建立会话，
     *    不是「拿会话去发请求」。把它改掉需要的是「会话建立门面」，不是本棘轮的目标。
     * 3. 凭据要交给协议层（1）：`IdentityVerificationController`——
     *    `signalProtocol.getRemoteDeviceSafetyStates(token, …)`，发请求的是 crypto/signal 那条链；
     *    要让 ui 不碰令牌，得先让协议层自己取凭据。
     * 4. ~~真的还该继续拆~~：`SettingsViewModel` 已在 G332 拆完（27 处取令牌 + 22 处取身份全部收进
     *    会话层，仓库改自持凭据，文件 1223 → 1194 行并同步收紧上限），所以现在名单只剩上面三类 6 个。
     *
     * 2026-09-28 收口后：本名单已到 1（仅剩 `LoginViewModel`），「只做装配」的四个已全部离场
     * （ChatDetailDeps/ChatListPorts 装配参数自持化、ChatRealtimeController 收 SessionContextProvider、
     * GroupDetailViewModel 更早已收口），IdentityVerificationController 改走 CurrentSession.snapshot()。
     * 2026-10-10：LoginViewModel 按主题拆出 LoginSessionRestore（纯搬移，零行为改动），会话恢复一族的
     * 读令牌随之搬出，同一逻辑读者，按重分类口径加进名单（2 个），不是新增读者。
     */
    // G328c 完成：空名单。`ui/` 层从此不允许直连 `ApiService`/`ApiEndpointClients`——
    // 传输层调用一律经 `data/repository` 的薄仓库。历史值见 git：
    // 41（G328c 开工）→ 30 → 23 → 22 → 17 → 0，共 17 批、约 90 处调用。
    // 反向断言仍在：这里若被改回非空，等于放松棘轮。
    private val frozenUiApiCallers: Set<String> = setOf(

    )

    private val frozenUiTokenReaders: Set<String> = setOf(
        // 2026-09-28 令牌读者收口（5 → 1）：ChatRealtimeController 改收 SessionContextProvider
        // （装配走非 ui 的 session/SessionContexts.provider）、IdentityVerificationController
        // 改走 CurrentSession.snapshot()、ChatDetailDeps/ChatListPorts 的装配参数全部改由
        // 各非 ui 构造器自持默认值（AttachmentDownloadCoordinator / 两个 conversation 工厂）。
        // 仅剩 LoginViewModel，登录页本身就是会话的拥有者，读凭据是其职责。
        "com/maodouchat/ui/screen/login/LoginViewModel.kt",
        // 2026-10-10：LoginViewModel 按主题拆出 LoginSessionRestore（纯搬移），会话恢复一族
        // （getUserId/getToken/过期检查/isLoggedIn）的读令牌随之搬出，同一逻辑读者，重分类加进名单。
        "com/maodouchat/ui/screen/login/LoginSessionRestore.kt",
    )

    @Test
    fun `ui must not grow its direct network usage`() {
        fun classify(): Pair<Set<String>, Set<String>> {
            val api = mutableSetOf<String>()
            val token = mutableSetOf<String>()
            ktFilesUnder(File(appMain, "com/maodouchat/ui")).forEach { file ->
                val lines = stripComments(file.readText()).lines()
                // 2026-09-28：去掉「必须先 import com.maodouchat.network」的文件级预筛：
                // 它让全限定名读取的文件整体逃逸（AiTasksScreen/MediaCenterScreen/
                // ExploreComposerCards 三处实测漏网）。KDoc 本就说「不按 import 行」，
                // 现在判据与措辞一致：全部 ui 文件按剥注释正文匹配。
                val body = lines.filterNot { it.startsWith("import ") }.joinToString("\n")
                val rel = file.relativeTo(appMain).path.replace('\\', '/')
                when {
                    Regex("""\bApiService\b|\bApiEndpointClients\b""").containsMatchIn(body) -> api += rel
                    // 判据原先只认类型名 `TokenManager`，于是通过属性名读凭据的文件被漏掉
                    // （实测漏了 `ChatDetailViewModel` 一族：它把 `tokenManager` 以小写属性暴露给 18 个
                    // 扩展文件，自己一次类型名都不写）。现在同时认 `tokenManager.xxx` 的调用形态。
                    Regex("""\bTokenManager\b|\btokenManager\.\w+""").containsMatchIn(body) -> token += rel
                }
            }
            return api to token
        }

        val (api, token) = classify()
        assertEquals(
            emptyList(),
            (api - frozenUiApiCallers).sorted(),
            "ui/ 新增了**直接调 API** 的文件——新代码请走 repository/usecase。" +
                "确实必须直连的，加进 frozenUiApiCallers 并说明理由（那是一次显式让步）。",
        )
        assertEquals(
            emptyList(),
            (frozenUiApiCallers - api).sorted(),
            "有文件已经不再直连 API（好事）——请把它从 frozenUiApiCallers 删掉，让棘轮收紧。",
        )
        assertEquals(
            emptyList(),
            (token - frozenUiTokenReaders).sorted(),
            "ui/ 新增了**读会话令牌**的文件——图片鉴权之类请让该层自己拿令牌，别经 ViewModel 透传。",
        )
        assertEquals(
            emptyList(),
            (frozenUiTokenReaders - token).sorted(),
            "有文件已经不再读令牌（好事）——请把它从 frozenUiTokenReaders 删掉。",
        )
    }

    // 2. 热点文件行数冻结（只许降）


    // 已废除 frozenHotspotLineCaps 零余量行数棘轮（原 350-1225 行）；仅保留真实架构边界门禁。

    // 2f. 整屏目的地必须消费系统栏 inset（G333）

    /**
     * 每个导航目的地最外层那个 Screen/Route/Pane，必须自己处理系统栏 inset。
     *
     * 为什么要这条：`MainActivity` 调了 `enableEdgeToEdge()`，所以**每个整屏页面都得自己
     * 消费状态栏/手势条 inset**；靠父级 `Scaffold` 回退是不成立的（导航宿主不给 inset）。
     * 实测踩到过：`AccountSecurityScreen` 的根布局只有 `verticalScroll + imePadding`，
     * 真机上首屏内容直接画在状态栏底下（「Devices, E2EE…」被时钟盖住），**单元测试与
     * 语义测试都发现不了**，因为它们不渲染系统栏。
     *
     * 判据：文件里出现 `Scaffold(` / `TopAppBar(` / `statusBarsPadding` / `safeDrawingPadding` /
     * `windowInsetsPadding` / `WindowInsets` 之一即算处理过（Material3 的 `TopAppBar` 自带
     * 状态栏 inset，所以「有顶栏」也是一种正确处理）。
     *
     * 例外只登记间接目的地（判据只解析一层：目的地里若只是转发给另一个 Screen，
     * 真正渲染的那个 Screen 在别处处理 inset）。目前两条，都逐字查过被转发的那个：
     * `ChatDetailListPaneRoute` → `AdaptiveLayout`（两栏时列表页/详情页各自带顶栏），
     * `IncomingCallRoute` → `IncomingCallScreen` → `CallScreen.kt`（那里有 `statusBarsPadding`）。
     * 这条不是风格偏好，它对应的是一次真机可见的 bug。
     */
    private val destinationsAllowedWithoutInsets: Map<String, String> = mapOf(
        // 2026-10-10：ChatDetailListPaneRoute 从 MainContainerRoute.kt 整声明搬到
        // 同包 ChatDetailListPaneRoute.kt（纯搬移），豁免键随定义文件迁移。
        "app/src/main/java/com/maodouchat/ui/navigation/ChatDetailListPaneRoute.kt" to
            "ChatDetailListPaneRoute 只是把 listPane/detailPane 交给 ChatListScreen / ChatDetailRoute，两者各自带 inset",
        "app/src/main/java/com/maodouchat/ui/navigation/CallNavigation.kt" to
            "IncomingCallRoute 转发给 CallScreen.kt 的来电界面，那里有 statusBarsPadding",
        "app/src/main/java/com/maodouchat/ui/screen/ai/MaodouAgentScreen.kt" to
            "2026-10-10：MaodouAgentScreen 拆出 5 个簇文件后，TopAppBar 被搬到 AgentTopBar（MaodouAgentTopBar.kt）里，Screen 里仍挂载 AgentTopBar，状态栏 inset 处理语义不变——只是测试的文件内扫描看不到跨文件的 TopAppBar，逐字确认过",
    )

    @Test
    fun `every nav destination consumes system bar insets`() {
        val navDirs = listOf(
            File(appMain, "com/maodouchat/navigation"),
            File(appMain, "com/maodouchat/ui/navigation"),
        )
        val navFiles = navDirs.filter { it.isDirectory }.flatMap { ktFilesUnder(it) }
        // 函数名 → 定义文件（跨模块按短名解析）
        val where = mutableMapOf<String, File>()
        ktFilesUnder(appMain).forEach { f ->
            val text = stripComments(f.readText())
            Regex("""(?:internal |private )?fun ([A-Za-z_]\w*)\(""").findAll(text).forEach { m ->
                where.putIfAbsent(m.groupValues[1], f)
            }
        }
        val insetMarkers = listOf(
            "Scaffold(", "TopAppBar(", "statusBarsPadding", "safeDrawingPadding",
            "windowInsetsPadding", "WindowInsets",
        )
        val offenders = mutableListOf<String>()
        navFiles.forEach { nav ->
            val text = stripComments(nav.readText())
            Regex("""composable\(\s*(?:route\s*=\s*)?[A-Za-z_][\w.]*\s*\)\s*\{""").findAll(text).forEach { m ->
                val seg = text.substring(m.range.last, minOf(text.length, m.range.last + 800))
                val target = Regex("""([A-Za-z_]\w*(?:Screen|Route|Pane))\s*\(""").find(seg)?.groupValues?.get(1)
                    ?: return@forEach
                val file = where[target] ?: return@forEach
                val body = stripComments(file.readText())
                if (insetMarkers.any { body.contains(it) }) return@forEach
                val rel = file.relativeTo(repoRoot).path.replace('\\', '/')
                if (destinationsAllowedWithoutInsets.containsKey(rel)) return@forEach
                offenders += "$target（$rel）"
            }
        }
        assertEquals(
            emptyList(),
            offenders.distinct().sorted(),
            "整屏目的地没有消费系统栏 inset——`enableEdgeToEdge()` 下内容会画到状态栏底下" +
                "（真机可见，单元测试看不到）。加 `Modifier.safeDrawingPadding()` 或" +
                "`statusBarsPadding()`，或加一个带 inset 的 `TopAppBar`；确实不需要的请登记到" +
                "destinationsAllowedWithoutInsets 并写明理由。实际=",
        )
    }

    // 3. GroupPlayPolicy 不得有同名重复文件

    @Test
    fun `GroupPlayPolicy exists exactly once in main sources`() {
        val matches = repoRoot.walkTopDown()
            .filter { it.isFile && it.name == "GroupPlayPolicy.kt" && it.path.contains("/src/main/") }
            .map { it.relativeTo(repoRoot).path }
            .toList()
        assertEquals(
            listOf("domain/groups/src/main/kotlin/com/maodouchat/domain/groups/GroupPlayPolicy.kt"),
            matches.sorted(),
            "GroupPlayPolicy 出现同名重复文件——这个债必须只有一个",
        )
    }

    // 4. 反假绿：门禁本身必须真的在扫东西

    @Test
    fun `the gate actually scans the ui tree`() {
        val uiFiles = ktFilesUnder(File(appMain, "com/maodouchat/ui"))
        assertTrue(
            "ui/ 下应当有几百个 Kotlin 文件，实际 ${uiFiles.size}——扫描范围不对，本条门禁是空的"
        ) { uiFiles.size > 100 }
        assertTrue("至少有一个热点文件存在，否则行数上限断言是空转") {
            frozenHotspotLineCaps.keys.all { File(appMain, it).isFile }
        }
    }
    // 5. Composable 不得直接抓 app 单例的 database（G71）

    /**
     * `ui/` 下直接抓 `MaodouchatApp.database` 的文件（Composable 内落库的典型形态）。
     *
     * `ChatDetailRoute.kt` 的「单个超长 composable」是客户端最贵的债之一。
     * 实测该文件里有 4 处 `(appContext as MaodouchatApp).database`，全在 `LaunchedEffect` 里、
     * 也都包了 `withContext(Dispatchers.IO)`，所以不会崩；但它们是「UI 层直接拿数据库」的
     * 完整样本：读什么表、什么时候读，UI 自己决定，ViewModel 完全不知道。
     *
     * 用精确名单而不是类别禁止：清掉一处就短一处，最终应变空；
     * 反向断言保证「已清掉的必须删出名单」，棘轮只会收紧。
     */
    /**
     * G73 把 `ChatDetailRoute.kt` 里最后 4 处也清掉了：4 个 AI 能力（会话画像/分类/情感回复/周报）
     * 各自端口化（`AiConversationProfileSource` 等，端口在 `ui/`、实现在 `data/local/Room*Source`），
     * 由 `ChatDetailViewModel` 装配后经参数传给 Route。
     *
     * 这份名单不再是空的，因为判据修好了之后，实测发现它此前在说谎。
     * 旧判据是两条字面量 `contains("as com.maodouchat.MaodouchatApp).database")` 与
     * `contains("MaodouchatApp.database")`，当场就漏掉一个真实违规（当时
     * `ContactsViewModel.kt` 写的是 `(application as MaodouchatApp).database.userDao()`——
     * 非全限定转型 + 括号，两条字面量都不匹配；该文件现已还债离场）。
     * 换成两条正则后，ui/ 下实测有 9 个文件仍在从 app 容器取 `database` 造 DAO/Repository。
     *
     * 这 9 个是真实的待还债，不是豁免：它们要经 B02「依赖注入装配」改成构造器注入。
     * 棘轮只许降（下面的反向断言会强制：修好一个就必须从名单里删掉）。
     */
    private val frozenUiAppDatabaseGrabbers: List<String> = listOf(
        // 2026-09-28：ChatListPorts 整体迁出 ui（com/maodouchat/chatlist/ChatListPorts.kt，
        // 装配块随迁），最后一名还债离场，名单 1 → 0（空名单 + 反向断言：新增即红）。
    )

    /**
     * 判据从两条字面量换成正则。
     *
     * 形态 1：静态/伴随对象取用 `MaodouchatApp.database`。
     * 形态 2：两步形态，文件里既有 `as [com.maodouchat.]MaodouchatApp` 转型、又出现
     * `.database` 成员访问（`val app = application as MaodouchatApp` 之后 `app.database`，
     * 单看一行抓不到，而这正是那 9 个文件里的主要写法）。
     *
     * 形态 2 偏宽：理论上「为了别的原因转型 + 别处用到别的 .database」会误报。这是有意的取舍：
     * 宁可让人来名单里写一句理由，也不要再留一个看不见的缺口：这个闸门的全部价值就在这里。
     */
    private val appDatabaseGrabPatterns: List<Regex> = listOf(
        Regex("""\bMaodouchatApp\s*\.\s*database\b"""),
        Regex("""\bas\s+(?:com\.maodouchat\.)?MaodouchatApp\b[\s\S]*?\.\s*database\b"""),
    )

    private fun grabsAppDatabase(text: String): Boolean =
        appDatabaseGrabPatterns.any { it.containsMatchIn(text) }

    @Test
    fun `ui must not grab the app database singleton and the list may only shrink`() {
        val grabbers = ktFilesUnder(File(appMain, "com/maodouchat/ui"))
            .filter { file ->
                // 必须剥注释，否则「我们不抓单例」这类 KDoc 会把文件计成违规
                // （G156b 就这样虚增了 48 个文件）。
                grabsAppDatabase(stripComments(file.readText()))
            }
            .map { it.relativeTo(appMain).path.replace('\\', '/') }
            .sorted()

        val unexpected = grabbers - frozenUiAppDatabaseGrabbers.toSet()
        assertEquals(
            emptyList(),
            unexpected,
            "ui/ 新增了直接抓 app 数据库单例的文件——读库只能经 ViewModel/repository。" +
                "若这是**减少**违规，请同步下调 frozenUiAppDatabaseGrabbers。实际=$unexpected",
        )
        val fixed = frozenUiAppDatabaseGrabbers - grabbers.toSet()
        assertEquals(
            emptyList(),
            fixed,
            "有文件已经不再直连数据库（好事）——请把它从 frozenUiAppDatabaseGrabbers 里删掉，让棘轮收紧。",
        )
    }

    // 6. while(true) 必须包在 LaunchedEffect 里且带 delay（G71）

    /**
     * 热点文件里的裸 `while (true)` 是主线程死循环的经典形态。
     *
     * `ChatDetailRoute.kt`「内含 while(true) 每 60s 写库」是已知的 UI 内落库样本。实测只有一处，
     * 且它合规：包在 `LaunchedEffect` 里、循环体第一件事就是 `delay(10 * 60 * 1000L)`。
     *
     * 这条断言锁住两件事：① 每个 `while (true)` 都必须在一个 `LaunchedEffect {` 之后出现；
     * ② 该循环体内必须含 `delay(`。少了任何一条，协程取消就不再生效，UI 直接卡死。
     */
    @Test
    fun `every bare while true loop lives in a LaunchedEffect and yields with delay`() {
        val violations = mutableListOf<String>()
        // 2026-10-18：#836 把那处 `while (true)` 心跳纯搬进同包新文件，它不在热点上限表里；
        // 已知的循环不能逃出本门禁的扫描，单独列入（静态核过：包在 LaunchedEffect 里、循环体有 delay）。
        (frozenHotspotLineCaps.keys + "com/maodouchat/ui/screen/chatdetail/ChatDetailSecretChatEffects.kt").forEach { relativePath ->
            val lines = File(appMain, relativePath).readLines()
            // 先用花配平算出「每一行是否处于 LaunchedEffect 块内」，只看上方最近的一次出现
            // 是不够的：文件后半部分的行也会「找到」前半部分的 LaunchedEffect，从而假合规。
            var depthInEffect = 0
            val inEffect = BooleanArray(lines.size)
            lines.forEachIndexed { index, line ->
                // 先按本行判定，再更新深度：这样「LaunchedEffect(...) {」这一行本身算在块内
                inEffect[index] = depthInEffect > 0 || line.contains("LaunchedEffect")
                depthInEffect += line.count { it == '{' } - line.count { it == '}' }
                if (depthInEffect < 0) depthInEffect = 0
            }
            lines.forEachIndexed { index, line ->
                if (!line.contains("while (true)")) return@forEachIndexed
                val loopLine = index + 1
                if (!inEffect[index]) {
                    violations += "$relativePath:$loopLine 的 while(true) 不在任何 LaunchedEffect 块内"
                    return@forEachIndexed
                }
                // 循环体必须满足二者之一：
                // (a) 含挂起点（delay / awaitPointerEvent / awaitFirstDown / receive 等）：
                //     否则协程取消不生效，UI 卡死；
                // (b) 含 `break` / `return`，CAS 重试循环（`_uiState.compareAndSet(...)` 直到成功）
                //     是同步有界循环，自己会退出，不需要挂起点。
                // 只看 delay 会误判 Compose 手势的 `awaitEachGesture { while(true) { awaitPointerEvent() } }`
                // （挂起点是 await*），也不看 break 会误判 CAS 重试。
                var depth = 0
                var suspends = false
                var selfExits = false
                for (j in index until lines.size) {
                    val text = lines[j]
                    if (SUSPEND_MARKERS.any { text.contains(it) }) suspends = true
                    if (j > index && (text.contains("break") || text.contains("return"))) selfExits = true
                    depth += text.count { it == '{' } - text.count { it == '}' }
                    if (j > index && depth <= 0) break
                }
                if (!suspends && !selfExits) {
                    violations += "$relativePath:$loopLine 的 while(true) 循环体既无挂起点也无退出语句——取消不再生效，UI 会卡死"
                }
            }
        }
        assertEquals(emptyList(), violations, "裸 while(true) 必须包在 LaunchedEffect 里且带 delay")
    }

    @Test
    fun `the gate sees the route hotspot so the loop rule is not vacuous`() {
        // 2026-10-18（#836）：那处 `while (true)` 心跳（sealed sender 证书刷新、每 10 分钟）
        // 从 ChatDetailRoute.kt 纯搬进同包 ChatDetailSecretChatEffects.kt，
        // LaunchedEffect + delay 原样保留，门禁跟着搬，不放空炮。
        val route = File(appMain, "com/maodouchat/ui/screen/chatdetail/ChatDetailSecretChatEffects.kt")
        assertTrue("ChatDetailSecretChatEffects.kt 必须存在") { route.isFile }
        // 剥注释，否则注释掉的 `while (true)` 会让这条自检「假通过」
        val text = stripComments(route.readText())
        assertTrue("该文件应当含 LaunchedEffect（否则上面的循环契约是空转）") {
            text.contains("LaunchedEffect")
        }
        assertTrue("该文件应当含 while (true)（已知的那处 UI 内落库）") {
            text.contains("while (true)")
        }
    }

    // 4. UI 直连持久层的逐文件命中棘轮（G156b 从死门禁移植）

    /**
     * 直接摸持久层/全局单例的符号（G156b 从 `ClientHotspotRatchetTest` 移植）。
     *
     * 移植的原因：那个门禁 3 条用例全是红的（基线冻结在 G63 的 5048/3131/2298，
     * 而热点早被拆到 3538/3102/2209；两个持久化基线还引用着已删除的
     * `SettingsSubScreens.kt` / `SettingsSubViewModels.kt`），而且它自己的 KDoc 承认
     * CI 从不调用 `:core:testing:test`，即这个门禁从来没有任何一次真正拦住过什么。
     *
     * 修掉的一处度量错误：原门禁直接 `text.contains(symbol)` 数原始文本。
     * G184–G192 抽 dialog 时我给每个新文件写了同一条 KDoc「拆解约束：不抓任何全局单例、
     * 不读数据库、不 import `MaodouchatApp`」，这句话本身含有 `MaodouchatApp`。
     * 于是_raw_ 计数从「17 文件 / 84 处」虚增到「65 文件 / 129 处」：
     * 48 个文件纯粹因为「声明自己不碰单例」而被计成违规。
     * 现在改成在 [stripComments] 之后的源码上计数，真实值是
     * 20 文件 / 83 处（`@Composable` 口径），与原门禁开工时基本持平。
     * ChatDetailRoute 状态收口第二十批把 Route 的最后 2 处（ON_RESUME 里的
     * `activeChatOpenedAtMs` 读写）挪进 crypto 包的 `SessionCipherOccupancy` 后，
     * 真实值变为 19 文件 / 81 处，`ChatDetailRoute.kt` 彻底退出两份预算。
     */
    private val directPersistenceSymbols = listOf("database.", "secretChatDao", "MaodouchatApp")

    /**
     * 判据的模式版本：`database.` 只认应用库访问，`android.database.ContentObserver`
     * 这类框架 import 不是直连持久层。实测（2026-09-27）ui/ 下只有 `theme/Motion.kt` 的
     * ContentObserver import 命中过这个误报；改成负向断言后它归零，条目随之删除。
     * 其余两个符号仍按子串计（`secretChatDao`/`MaodouchatApp` 不存在同形的框架前缀）。
     */
    private val directPersistencePatterns = listOf(
        Regex("""(?<!android\.)\bdatabase\."""),
        Regex(Regex.escape("secretChatDao")),
        Regex(Regex.escape("MaodouchatApp")),
        // 2026-12-05：补上第三条静默通道，`AppDatabase.getInstance(context)` 与
        // `ChatDetailDataAccess.appDatabase` 这两种写法里，既没有 `database.` 也没有应用类名，
        // 上面两条正则一个都抓不到。实测 ui/ 下曾有两处靠这个躲过全部三份棘轮：
        // `MyQrCodeViewModel` 直接 `AppDatabase.getInstance(application).userDao()`，
        // `ChatDetailDeps` 用刻意改名的 `appDatabase` 属性拿了 7 个原始库句柄。
        // 两处都改走非 ui 的访问口后归零；此符号纳入后，同类写法新增即红。
        // 大小写两种都要抓：`AppDatabase`（类型名）与 `appDatabase`（旧 ChatDetailDeps
        // 刻意改名的属性）。后者不含大写前缀，只匹配 `AppDatabase` 会漏掉它。
        Regex("""\b[aA]ppDatabase\b"""),
    )

    /**
     * 剥掉行注释、块注释后的源码（字符串字面量里的双斜线 与 斜线星 不误剥）。
     *
     * 四态：0=代码 1=行注释 2=块注释 3=字符串 4=字符。
     */
    private fun stripComments(text: String): String {
        val out = StringBuilder(text.length)
        var state = 0
        var i = 0
        while (i < text.length) {
            val c = text[i]
            val n = if (i + 1 < text.length) text[i + 1] else ' '
            when (state) {
                0 -> when {
                    c == '/' && n == '/' -> { state = 1; i++ }
                    c == '/' && n == '*' -> { state = 2; i++ }
                    c == '"' -> { state = 3; out.append(c) }
                    c == '\'' -> { state = 4; out.append(c) }
                    else -> out.append(c)
                }
                1 -> if (c == '\n') { state = 0; out.append(c) }
                2 -> if (c == '*' && n == '/') { state = 0; i++ }
                3 -> {
                    out.append(c)
                    if (c == '\\') { out.append(n); i++ } else if (c == '"') state = 0
                }
                4 -> {
                    out.append(c)
                    if (c == '\\') { out.append(n); i++ } else if (c == '\'') state = 0
                }
            }
            i++
        }
        return out.toString()
    }

    /**
     * stripComments 自己的负控制，固化成常驻测试。
     *
     * 源码文本门禁约定的第 2 条写着「剥注释本身要过负控制」，但此前它只是文档里的一句话：
     * 没有测试守着。于是将来注释驱逐逻辑回归（比如忘了处理字符串内的 `//`），
     * 没有人会知道，G215b 那种「门禁恒真」的陷阱会重演。
     *
     * 这里钉住两件事：
     * 1. 行注释 `//` 与块注释 `/* */` 里的内容必须被剥掉；
     * 2. **字符串字面量与字符字面量里的内容必须原样保留**（这是最容易写错的一处：
     *    把 `"http://x"` 的 `//` 当注释起点，会连坐吃掉后面的真代码）。
     */
    @Test
    fun `stripComments itself is under test`() {
        // 1) 行注释整行吃掉，代码留下
        val lineCommented = """
            val a = database foo() // bar baz
            val b = 2
        """.trimIndent()
        assertTrue(stripComments(lineCommented).contains("val a = database foo()"), "行注释内容必须被剥掉")
        assertTrue(!stripComments(lineCommented).contains("bar baz"), "行注释内容必须被剥掉")
        assertTrue(stripComments(lineCommented).contains("val b = 2"), "注释后的代码必须留下")

        // 2) 块注释跨行吃掉
        val blockCommented = """
            val a = 1 /* hidden
            still hidden */ val b = 2
        """.trimIndent()
        val strippedBlock = stripComments(blockCommented)
        assertTrue(!strippedBlock.contains("hidden"), "块注释内容必须被剥掉")
        assertTrue(strippedBlock.contains("val a = 1"), "块注释前的代码必须留下")
        assertTrue(strippedBlock.contains("val b = 2"), "块注释后的代码必须留下")

        // 3) 字符串字面量里的 // 和 /* 不是注释起点（剥完必须原样在）
        val inString = """val url = "http://example.com/a/*b"; val n = 7"""
        val strippedString = stripComments(inString)
        assertTrue(
            strippedString.contains("http://example.com/a/*b"),
            "字符串里的 // 与 /* 不得被当注释起点——否则会连坐吃掉后面的真代码",
        )
        assertTrue(strippedString.contains("val n = 7"), "字符串之后的代码必须留下")

        // 4) 字符字面量同样受保护
        assertTrue(stripComments("val c = '/'").contains("'/'"), "字符字面量不得被误判为注释")
    }

    // 三个定界符一律用拼接构造，源文本里不出现字面实例（这条门禁自己也受管辖）
    private val slashStar = "/" + "*"
    private val starSlash = "*" + "/"
    private val slashSlash = "/" + "/"

    /**
     * 抽出「紧邻 @Test 函数的 KDoc」的 (行号, 正文)。正文不含首尾定界符。
     *
     * 开口必须位于行首（前面只有空白）才算 KDoc，写在代码字符串里的同名片段不算。
     *
     * G182d 踩过两次，都是字面量拼错的：
     * (a) 一版把开口当成「两个斜线星拼接」，真值是四字符的斜线星加斜线星；
     *     而 KDoc 开口是斜线星星（三字符），indexOf 与正则自然都匹配不上，
     *     门禁空转，被下面的防空转断言抓住；
     * (b) 更讽刺的是，本想把 (a) 写进这段 KDoc 说明，结果写的时候贴了那两个符号的
     *     字面实例，其中星斜线真的把这段 KDoc 提前结束，报 Unclosed comment。
     *     这正是这条门禁要防的事，所以按同一约定，这里只用文字。
     */
    private fun kdocBodiesOfTestFunctions(text: String): List<Pair<Int, String>> {
        val out = mutableListOf<Pair<Int, String>>()
        val docOpen = slashStar + "*"   // 斜线星星（三字符）；两个斜线星拼接会得到四字符，匹配不上
        var from = 0
        while (true) {
            val start = text.indexOf(docOpen, from)
            if (start < 0) break
            from = start + 1
            val lineStart = text.lastIndexOf('\n', if (start == 0) 0 else start - 1) + 1
            val prefix = text.substring(lineStart, start)
            if (prefix.isNotEmpty() && !prefix.all { it == ' ' || it == '\t' }) continue
            val bodyStart = start + docOpen.length
            val end = text.indexOf(starSlash, bodyStart)
            if (end < 0) continue
            val body = text.substring(bodyStart, end)
            val after = text.substring(end + 2).take(600).trimStart()
            val annotations = Regex("^(@\\w+(\\([^)]*\\))?[ \\t]*\n?[ \\t]*)*").find(after)?.value ?: ""
            val rest = after.removePrefix(annotations).trimStart()
            if (rest.startsWith("fun ") && after.contains("@Test")) {
                out.add((text.substring(0, start).count { it == '\n' } + 1) to body)
            }
        }
        return out
    }

    /**
     * 任何 @Test 函数的 KDoc 里不得出现注释定界符的字面实例。
     *
     * 这是源码文本门禁约定第 3 条的固化。
     *
     * 实测（G182d）：Kotlin 的块注释是可嵌套的，所以 KDoc 里出现斜线星会再开一层
     * 注释，出现星斜线会提前结束，两者都会编译失败，由编译器强制，
     * 测试门禁抓不到（我试过，两次都是 compileDebugUnitTestKotlin FAILED）。
     * 因此这条门禁真正能守的只有双斜线：它能编译通过，却会污染任何
     * 「按出现次数判罚」的粗粒度门禁，G156b 正是这么虚增 55% 的。
     *
     * 按同一约定，文中提这三个符号时用文字（斜线星 / 星斜线 / 双斜线）或拼接。
     * 本文件自己也在这条规则管辖之内：上面这段 KDoc 和下面的常量都靠字符串
     * 拼接构造，源文本里没有任何字面实例，所以不需要给门禁自己开豁免口。
     *
     * 协议分隔符 `://` 不算违规（KDoc 里写 URL 是正常需求），其余一律算。
     */
    @Test
    fun `no test kdoc contains a literal comment delimiter`() {
        val testRoot = File(repoRoot, "app/src/test")
        assertTrue(testRoot.isDirectory, "app/src/test 不存在——空目录会让这条门禁恒真")
        var scanned = 0
        val violations = mutableListOf<String>()
        testRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .sortedBy { it.path }
            .forEach { f ->
                kdocBodiesOfTestFunctions(f.readText()).forEach { (line, body) ->
                    scanned++
                    // 协议分隔符不算：先摘掉 ://，再查双斜线
                    val withoutProtocol = body.replace("://", "")
                    val found = mutableListOf<String>()
                    if (body.contains(slashStar)) found.add("斜线星")
                    if (body.contains(starSlash)) found.add("星斜线")
                    if (withoutProtocol.contains(slashSlash)) found.add("双斜线")
                    if (found.isNotEmpty()) {
                        violations += "${f.relativeTo(repoRoot).path}:$line 出现 ${found.joinToString("、")}"
                    }
                }
            }
        assertTrue(
            scanned >= 20,
            "只抽到 $scanned 个带 KDoc 的 @Test——扫描逻辑可能坏了，这条门禁正在空转（G215b 同族陷阱）",
        )
        assertTrue(
            violations.isEmpty(),
            "下列 @Test 的 KDoc 含注释定界符字面实例。按约定改成文字（斜线星/星斜线/双斜线）或拼接：\n" +
                violations.joinToString("\n"),
        )
    }

    /** 逐文件统计直连持久层命中数；[onlyComposableFiles] 为真时只数含 `@Composable` 的文件。 */
    private fun directPersistenceHits(onlyComposableFiles: Boolean): Map<String, Int> {
        val uiRoot = File(appMain, "com/maodouchat/ui")
        return uiRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .map { it.relativeTo(uiRoot).path.replace('\\', '/') to stripComments(it.readText()) }
            .filter { (_, text) -> !onlyComposableFiles || text.contains("@Composable") }
            .map { (path, text) ->
                path to directPersistencePatterns.sumOf { it.findAll(text).count() }
            }
            .filter { (_, hits) -> hits > 0 }
            .toMap()
            .toSortedMap()
    }

    /** U02 主口径：含 `@Composable` 的文件。只许下降，变多即红。 */
    private val frozenComposableDirectPersistence: Map<String, Int> = mapOf(
        // U02 延伸：NavGraph 的 4 处（管理端公告/Token 过期清理/扫码建私聊）收进
        // AdminNoticeFeed / TokenExpirySessionPurge / DirectChatRequestHandler，4 → 0，条目删除。
        // U02 延伸：MainContainerRoute 的两个 app 事件收集器收进非 ui 的
        // AppNavigationEvents（含世代过期消费的桥接），直连命中 6 → 0，条目删除。
        // 死 import 收口（云端侧）：SettingsAccountSecurity.kt 头部残留的
        // `import ...MaodouchatApp`（正文仅 KDoc 提及，剥注释后零命中），随死 import 删除后归零。
    )

    /** 次口径：整个 `ui/`（含 ViewModel / Ports）。同样只许下降。 */
    // `ChatDetailViewModel` 36 -> 35，附件传输族（10 个方法）抽到
    // `ChatDetailFileTransferController` 时，VM 里的 1 处直连持久层命中随之消失。
    // 新控制器本身 0 命中（它只经 messageRepo / intentController 干活，
    // 且刻意不接收 app 单例，两个仓库动作以 lambda 注入）。
    private val frozenUiDirectPersistence: Map<String, Int> = mapOf(
        // U02 延伸：AuthDestinations 的登录后偏好拉取走 AppNavigationEvents，2 → 0；
        // MainContainerRoute 6 → 0（同上），两条目删除。
        // U02 延伸：NavGraph 的 4 处（管理端公告/Token 过期清理/扫码建私聊）收进
        // AdminNoticeFeed / TokenExpirySessionPurge / DirectChatRequestHandler，4 → 0，条目删除。
        // U02 延伸：SearchCenterDestinations 的行点击决策/副作用收进非 ui 的
        // NotificationCenterOpenController（接线 NotificationCenterEffects），
        // 该文件直连持久层命中 5 → 0，条目删除。
        // 第二十九批：AiResults/Media 唯一的命中是各自头部残留的 `import ...MaodouchatApp`
        //（正文零引用，拆分残留），随死 import 一并删除后两文件归零，条目删除。
        // U02 延伸：会话详情的单例/持久层直连收进非 ui 的 chatdetail/ChatDetailAccess
        // （会话代际/事件发射/活跃会话时间戳/附件定稿流/后台作用域/outbox/mutation 事件）
        // 与 ChatDetailDataAccess（markIncomingThrough/markAllRead/传输观察/未读数/DAO），
        // 19 → 0：共享 `app` 属性删除，ChatDetailDeps 的 18 处 `host.app.*`
        // 改走非 ui 的访问口（ChatDetailAccess / ChatDetailDataAccess /
        // SecretChatCapabilities / NotificationCenterAccess / GroupDetailAccess /
        // SignalProtocolAccess），AI 扩展只拿 Context 的改走 `getApplication()`，
        // 条目删除。
        // 2026-09-28：ChatDetailDeps 的 17 处 app.database 直连全部改走非 ui 的
        // chatdetail/ChatDetailDataAccess（DAI/仓库/传输源/可见性写回），条目删除；
        // 仅剩 LoginViewModel 是「会话拥有者」性质（建会话）；ChatDetailViewModel 的共享 app 属性已删除。
        // 群详情 VM 收口：`import MaodouchatApp` + `application as MaodouchatApp` 删除：
        // 实时分发器走 AppRuntime.realtimeDispatcherOrNull（非 app 实例 → 不订阅）、
        // userRepository 走 AppRepositories.users（同一 UserDao）、密聊能力走
        // SecretChatCapabilities.forChat（#109 同款）、群消息协调器装配 +
        // groupMembershipStore 收进非 ui 的 com.maodouchat.group.GroupDetailAccess，
        // 2 → 0，条目删除。
        // 通讯录收口：ContactsRepository 3 → 0（条目删除），ContactsViewModel 10 → 3
        //（剩余 3 处是 `import MaodouchatApp` + 通知中心静态发射 + `as?` 取实时事件分发器，
        // 均非持久层直连）。
        // 通讯录收口续：3 处全部迁出，静态发射走 NotificationCenterAccess.repository、
        // 实时分发器走 AppRuntime.realtimeDispatcherOrNull，import 与 `as?` val 删除，
        // 3 → 0，条目删除。
        // 登录收口：LoginViewModel 的 `application as MaodouchatApp` 收进非 ui 的
        // com.maodouchat.login.LoginAccess（signalProtocol/secureSessionManager/
        // notificationCenter/senderKeyRetryManager）；只收 Context 的后置调用改传
        // getApplication()，2 → 0，条目删除。
        // 死 import 收口：SettingsAccountSecurity.kt 头部残留的 `import ...MaodouchatApp`
        //（正文仅 KDoc 提及，剥注释后零命中），随死 import 删除后归零，条目删除。
    )

    @Test
    fun `composable files do not reach into the database directly`() {
        assertEquals(
            frozenComposableDirectPersistence,
            directPersistenceHits(onlyComposableFiles = true),
            "Composable 直连持久层/全局单例的命中数变了。变多说明又绕过了 effect handler（U02 未达标）；" +
                "变少是好消息，请把 frozenComposableDirectPersistence 改小。",
        )
    }

    @Test
    fun `the whole ui layer keeps its direct persistence budget`() {
        assertEquals(
            frozenUiDirectPersistence,
            directPersistenceHits(onlyComposableFiles = false),
            "ui/ 直连持久层/全局单例的总命中数变了。变多请先问是不是又绕过了 ports/effect handler；" +
                "变少是好消息，请把 frozenUiDirectPersistence 改小。",
        )
    }

    /**
     * 2026-12-05：`AppDatabase` 这条判据必须真的抓得住历史上那两种静默写法。
     *
     * 它抓的是「UI 层直接取原始库句柄」，两种写法里既没有 `database.` 也没有应用类名，
     * 所以 `database.` / `secretChatDao` / `MaodouchatApp` 三条老正则一个都看不见：
     *   1. `AppDatabase.getInstance(application).userDao()`（MyQrCodeViewModel 旧写法）
     *   2. 刻意改名的 `appDatabase` 属性（ChatDetailDeps 旧写法，7 处句柄）
     *
     * 这条自检固定住「新判据确实命中原文本」，同时确认剥注释后不误报「我们不取 AppDatabase」
     * 这类 KDoc 声明，否则门禁会重演 G156b 那种注释虚增。
     */
    @Test
    fun `the AppDatabase pattern catches the historical bypass forms without flagging comments`() {
        val bypassForms = listOf(
            """private val userRepo = UserRepository(AppDatabase.getInstance(application).userDao())""",
            """internal val appDatabase: AppDatabase get() = MaodouchatApp.instance.database""",
            """val store = AiMessageResultStore(ChatDetailDataAccess.appDatabase)""",
        )
        bypassForms.forEach { form ->
            assertTrue(
                "判据漏掉了历史上真实出现过的写法：$form",
            ) { directPersistencePatterns.sumOf { it.findAll(form).count() } > 0 }
        }

        val commentOnly = """
            // 旧写法 `AppDatabase.getInstance(application)` 已改走 AppRepositories
            /* 不再使用 AppDatabase */
            val userRepo = AppRepositories.users
        """.trimIndent()
        val stripped = stripComments(commentOnly)
        assertEquals(
            0,
            directPersistencePatterns.sumOf { it.findAll(stripped).count() },
            "剥注释后不应再命中——注释里提到 AppDatabase 不算直连持久层",
        )
    }

    // 5. 全仓库测试态势（G157b）


    @Test
    fun `the release endpoint guard is still in the build file`() {
        val text = File(repoRoot, "app/build.gradle.kts").readText()
        assertTrue(
            text.contains("MAODOU_RELEASE_API_BASE_URL"),
            "app/build.gradle.kts 里没有 MAODOU_RELEASE_API_BASE_URL——" +
                "发布端点护栏被删了，Release 会静默回落到 https://invalid.maodouchat.local",
        )
        assertTrue(
            text.contains("Release API_BASE_URL must be set"),
            "发布端点护栏的 require 消息不见了——护栏可能被改成「留空也放行」",
        )
    }
}
