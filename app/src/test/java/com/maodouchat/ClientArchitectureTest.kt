package com.maodouchat

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * G63：轨道 C（客户端热点）的**前置边界门禁**。
 *
 * 客户端热点有一条既定原则：「这些是本项目最贵的债，但**放在最后做**：在边界门禁就位之前动它们，
 * 只会重演『表面收敛、实质未动』。」本轮就是把这句话变成可执行断言——先立门槛，再谈重构。
 *
 * 三条硬约束，全部做成**棘轮**（冻结当前实测值，只许降不许升），与 `ServerArchitectureTest` 同一思路：
 *
 * 1. `ui/` 不得直接引用 `data.local.dao`（DAO/Room 写路径只能经 ViewModel / repository）。
 *    当前实测只有 1 处违规——所以这里是**精确名单**而不是类别禁止：
 *    清掉那一处后名单变空，此后任何新增都会立刻红。
 * 2. 三个热点文件的行数上限冻结在当前值（只许降）：重构把文件拆小 → 通过；越改越胖 → 红。
 * 3. `GroupPlayPolicy` 不得出现同名重复文件（历史遗留债，精确名单见下方断言）。
 *
 * 为什么用**源码文本**而不是 ArchUnit：app 模块没有 ArchUnit 依赖，而这三条判据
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

    // ─── 1. ui/ 不得直连 DAO（精确名单棘轮） ───

    /**
     * `ui/` 下直接 import `com.maodouchat.data.local.dao.*` 的文件。
     *
     * G64 已把最后那一处（`ChatReadReceiptCoordinator` 的 `MessagingV2Dao`）改成经
     * `ReadReceiptSource` 端口注入，因此这里是**空名单**——`ui/` 层从此不允许直连任何 DAO。
     * 名单的历史值见 git；把它改回非空等于把棘轮放松，反向断言会抓住那种改动。
     */
    /**
     * `while (true)` 循环体里允许出现的挂起标记。
     *
     * `delay(` 是 LaunchedEffect 里的常见写法，但**不是唯一**：Compose 手势的
     * `awaitEachGesture { while(true) { awaitPointerEvent() } }` 靠 `await*` 挂起，
     * 渠道/流的 `while (true) { receive() }` 靠 `receive` 挂起。只看 delay 会把这些
     * 官方模式误判成「卡死循环」——所以列全，宁可放过不可误杀。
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
     * G328c：判据从「import 行以 `com.maodouchat.data.local.dao` 开头」加强为
     * 「剥掉注释与字符串内容后，源码里出现这个包名」。
     *
     * 旧判据的缺口是**全限定名直接调用**：`com.maodouchat.data.local.dao.ChatDao(db).all()`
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

    // ─── 1b. 包级分层：非 ui 包不得 import ui（G328c） ───

    /**
     * 允许「非 ui 包 → ui 包」的例外，附理由。
     *
     * 这条规则来自审计：此前有 **11 个**非 ui 文件 import `com.maodouchat.ui.*`，
     * 其中真正不合理的是 `notification/` 的通知服务（为了一个常量/一个纯文本函数被迫
     * 依赖 UI 包）、`group/` 的生命周期服务（依赖 ui 里的协调器）、`explore/usecase`
     * （依赖 ui 里的 policy 与 port）、以及一个住在 `ai/agent/` 里的 Compose 屏幕。
     * 这些已在同一次提交里逐类修掉：把纯逻辑（端口、契约、正则、文本处理）搬到中立包，
     * 把属于 UI 的文件搬回 ui/。
     *
     * 2026-09-28 收紧：只看 `import` 行存在**全限定名盲区**（与令牌读者棘轮同款病）——
     * 实测 11 个非 ui 文件以 FQ 形态引用 `com.maodouchat.ui.*`，其中 6 处是真违规
     * （首批 3 处随 #165 修：SettingsVisibilityPolicy / DecryptEnvelopeGate 迁出 ui；
     * 本批 3 处：theme 纯数据类型迁到中立 `theme/` 包、SecureSessionManager 改事件化）。
     * 判据改为在「剥注释 + 剥字符串内容」后的源码里找 `com.maodouchat.ui.` 前缀
     * （见 [stripCommentsAndStringBodies]；`ui must not import data-local daos` 同款做法）；
     * import 行本身也含该前缀，所以一次扫描同时覆盖 import 与 FQ 两种写法。
     * 包名出现在字符串里（日志、文档）不算引用，不会误伤。
     * 2026-09-28：#165 已合并，本批也收口完毕——门禁彻底落闸：offenders 必须为零，无待修表。
     *
     * 剩下的例外是**架构上正确**的方向，不是倒置：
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

    // ─── 1c. HTTP 客户端必须经共享工厂（G328c） ───

    /**
     * 除工厂自己外，任何地方都不得就地 `OkHttpClient.Builder()`。
     *
     * 审计实测 app 里有 **9 处**独立 builder。它们的超时是有意不同的（不是重复代码），
     * 但每个 `OkHttpClient` 会自建一份连接池与线程池——9 份池子，同主机连接无法复用。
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

    // ─── 1d. ui 直连 network 层的棘轮（G328c） ───

    /**
     * 判据经过两次收紧，每次都让目标更准（记录在此，避免下次又按粗略口径去数）：
     *
     * 1. 第一版数「import 了 `com.maodouchat.network` 的文件」→ 98 个。
     * 2. 发现其中 36 个**只导入 DTO**（接口契约的数据形状，不算直接发请求）→ 61 个。
     * 3. 再拆出「只读 `TokenManager`（会话令牌）」这一类 —— 那是「ui 读会话态」，
     *    与「ui 自己发请求」是两个不同的问题、不同的修法：
     *    - [frozenUiApiCallers]（**0 个，已清零**）：结构上违分层，已全部搬进 repository；
     *    - [frozenUiTokenReaders]（**2 个**，令牌自持化 + 2026-09-28 收口后由 31 一路降下来）：LoginViewModel
     *      及其拆出的同包簇 LoginSessionRestore（登录页即会话拥有者）；其余读者已改走 CurrentSession / SessionContextProvider，
     *      修法是让图片层自己拿令牌，而不是 ViewModel 传——**这才是下一段工作**，
     *      它与「调不调 API」无关，所以 api 清零不等于这条也清零。
     *
     * 两组都**只许降**：搬一个就从对应名单删一行。判据在剥注释后的正文里找符号，
     * 不按 import 行（`com.maodouchat.util.X` 这类全限定名引用也要能被抓到）。
     *
     * 2026-09-28：文件级预筛（「必须先 import com.maodouchat.network」）已删除——
     * 它让**只用全限定名**的文件整体逃逸（实测漏了 AiTasksScreen / MediaCenterScreen /
     * ExploreComposerCards 三个真读者）；三处已改走 `CurrentSession`，判据与上述措辞一致。
     *
     * ⚠️ 分类是 `when`，**一个文件只进一组**：先看 `ApiService`，再看 `TokenManager`。
     * 所以把某文件的 `ApiService` 调用搬干净、但它仍读令牌时，它会**从 api 名单移到
     * token 名单**——那是一次重分类，不是「token 名单长了」，两组之和才是总违规数
     * （G328c 全程：98 → 61 → 55 → 48 → 46 → 37 → 33 → 31 → 26 → 22 → 20 → 18 → 16 → 14 → 13 → 10）。
     * 别把它当成棘轮被放松。
     *
     * ⚠️ 名单里会**长期留下几个「只做装配」的文件**（`ChatDetailDeps`、`ChatListPorts`、
     * `ChatRealtimeController`、`GroupDetailViewModel`）：它们不读凭据，只是把 `TokenManager`
     * **实例**交给非 ui 层的工厂（`conversation/`、`messaging/v2/`、`attachment/`）或
     * `TokenManagerSessionContextProvider`。判据是文本匹配，分不清「读」与「转交」，
     * 所以它们会一直计在内。要让它们离场，得把那些工厂的入参从 `TokenManager` 换成
     * 会话提供者（`SessionContextProvider` / `() -> SessionSnapshot`）——那是非 ui 层的改动，
     * 不在本棘轮管辖范围，单独一轮做。**不要**为了让数字好看去删工厂需要的东西。
     *
     * 剩余 7 个的三类性质（G332 收口时的分类，逐个查过，不是按名字猜的）：
     * 1. **只做装配**（4）：`ChatDetailDeps`、`ChatListPorts`、`ChatRealtimeController`、
     *    `GroupDetailViewModel`——见上一段。
     * 2. **它本身就是会话的拥有者**（1）：`LoginViewModel`。登录页要判断
     *    `isLoggedIn()`、读 token/userId 去初始化 Signal 存储、读 `getAccessTokenExpiresAt()`
     *    决定要不要先刷新、登录成功后 `saveAuthSession(...)`——**它是在建立会话**，
     *    不是「拿会话去发请求」。把它改掉需要的是「会话建立门面」，不是本棘轮的目标。
     * 3. **凭据要交给协议层**（1）：`IdentityVerificationController`——
     *    `signalProtocol.getRemoteDeviceSafetyStates(token, …)`，发请求的是 crypto/signal 那条链；
     *    要让 ui 不碰令牌，得先让协议层自己取凭据。
     * 4. ~~真的还该继续拆~~：`SettingsViewModel` 已在 G332 拆完（27 处取令牌 + 22 处取身份全部收进
     *    会话层，仓库改自持凭据，文件 1223 → 1194 行并同步收紧上限）——所以现在名单只剩上面三类 6 个。
     *
     * 2026-09-28 收口后：本名单已到 **1**（仅剩 `LoginViewModel`）——「只做装配」的四个已全部离场
     * （ChatDetailDeps/ChatListPorts 装配参数自持化、ChatRealtimeController 收 SessionContextProvider、
     * GroupDetailViewModel 更早已收口），IdentityVerificationController 改走 CurrentSession.snapshot()。
     * 2026-10-10：LoginViewModel 按主题拆出 LoginSessionRestore（纯搬移，零行为改动），会话恢复一族的
     * 读令牌随之搬出——同一逻辑读者，按重分类口径加进名单（2 个），不是新增读者。
     */
    // G328c 完成：**空名单**。`ui/` 层从此不允许直连 `ApiService`/`ApiEndpointClients`——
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
        // 仅剩 LoginViewModel——登录页本身就是会话的拥有者，读凭据是其职责。
        "com/maodouchat/ui/screen/login/LoginViewModel.kt",
        // 2026-10-10：LoginViewModel 按主题拆出 LoginSessionRestore（纯搬移），会话恢复一族
        // （getUserId/getToken/过期检查/isLoggedIn）的读令牌随之搬出——同一逻辑读者，重分类加进名单。
        "com/maodouchat/ui/screen/login/LoginSessionRestore.kt",
    )

    @Test
    fun `ui must not grow its direct network usage`() {
        fun classify(): Pair<Set<String>, Set<String>> {
            val api = mutableSetOf<String>()
            val token = mutableSetOf<String>()
            ktFilesUnder(File(appMain, "com/maodouchat/ui")).forEach { file ->
                val lines = stripComments(file.readText()).lines()
                // 2026-09-28：去掉「必须先 import com.maodouchat.network」的文件级预筛——
                // 它让**全限定名读取**的文件整体逃逸（AiTasksScreen/MediaCenterScreen/
                // ExploreComposerCards 三处实测漏网）。KDoc 本就说「不按 import 行」，
                // 现在判据与措辞一致：全部 ui 文件按剥注释正文匹配。
                val body = lines.filterNot { it.startsWith("import ") }.joinToString("\n")
                val rel = file.relativeTo(appMain).path.replace('\\', '/')
                when {
                    Regex("""\bApiService\b|\bApiEndpointClients\b""").containsMatchIn(body) -> api += rel
                    // G332：判据原先只认类型名 `TokenManager`，于是**通过属性名读凭据**的文件被漏掉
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

    // ─── 2. 热点文件行数冻结（只许降） ───

    /**
     * 三个热点文件的**行数上限**，取 G63 开工时的实测值。
     *
     * 语义是「不得再增长」而不是「必须小于某个数」：重构拆小 → 上限自动有余量；
     * 但任何人往这些文件里堆代码 → 立刻红。要收紧上限，改小这里的数字即可。
     */
    /**
     * G328c：`ChatDetailRoute.kt` **3432 → 3013**——把长按消息的 450 行操作弹层
     * （`messageToActions?.let { ... }` 整块）搬成 `ChatDetailMessageActionsSheet.kt`。
     * 搬它是因为它是该文件里最大的自包含块，而热点棘轮要压的就是这个单体 composable。
     */
    /** G164b：按行数排名监控前多少个文件。改大 = 管得更宽，但要同步补上限。 */
    private val MONITORED_TOP_N = 20

    private val frozenHotspotLineCaps: Map<String, Int> = mapOf(
        // G328c：本轮「包级分层」重构（把端口/契约/纯逻辑从 ui 搬到中立包）给若干文件
        // 加了 import 行，这 7 个上限因此按**实测值**同步上调（+1..+6 行；MarkdownMessage
        // 与 MarkdownParser 是拆出 ChatMarkdown 后的净**下降**）。
        // 棘轮方向不变：从这里开始只许降。上调的原因是必要的 import，不是往里堆逻辑。

        // G343/G344/G346/G350/G351/G352：顶栏+横幅栈+搜索/多选+时间线区+上下半区弹窗簇抽出（2525 → 2277 → 2185 → 2114 → 1987 → 1691 → 1386，纯搬移），上限同步收紧（两份 map 一起改）。
        // G389：B4 本地 AI 聚合 4 个 LaunchedEffect 抽出 ChatDetailAiResultEffects（1077 → 1026，纯搬移），上限同步收紧（两份 map 一起改）。
        // 2026-10-17：删闲置 import（1017 → 1014 纯删行），上限同步收紧（两份 map 一起改）。
        // 2026-10-17：翻译语言选项簇抽出 ChatDetailTranslationOptions（1014 → 987 纯搬移），上限同步收紧（两份 map 一起改）。
        // 2026-10-17：入口三弹窗抽出 ChatDetailRouteEntryDialogs（987 → 953 纯搬移），上限同步收紧（两份 map 一起改）。
        // 2026-10-17：新设备风控提示弹窗调用点抽出 ChatDetailDeviceRiskDialog（953 → 942 纯搬移），上限同步收紧（两份 map 一起改）。
        // 2026-10-17：聊天锁门控分支抽出 ChatDetailChatLockGate（942 → 932 纯搬移），上限同步收紧（两份 map 一起改）。
        // 2026-10-17：壁纸纹理层抽出 ChatDetailBackgroundLayers、加载占位抽出 ChatDetailLockPendingIndicator（932 → 901 纯搬移），上限同步收紧（两份 map 一起改）。
        // 2026-10-17：密聊门禁副作用簇（2FA 门禁 / 设备核验 / 新设备风控）抽出 ChatDetailSecretGateEffects（901 → 843 纯搬移），上限同步收紧（两份 map 一起改）。
        // 2026-10-18：rebase 合入 #830 后，4 组副作用簇（信息/导航/截屏防护）抽出 3 个同包文件（843 → 705 纯搬移），上限同步收紧（两份 map 一起改）。
        // 2026-10-18：3 组副作用簇（密聊生命周期/滚动与加载/消息到达）抽出 3 个同包文件（705 → 639 纯搬移），上限同步收紧（两份 map 一起改）。
        // 2026-10-18：2 组剩余副作用簇（会话加密占用 LaunchedEffect+ON_RESUME、密聊/PIN 锁 FLAG_SECURE）抽出 2 个同包文件（639 → 560 纯搬移），上限同步收紧（两份 map 一起改）。
        // 2026-10-18：AI-surface 降级 LaunchedEffect 抽出 ChatDetailAiSurfaceEffects（560 → 555 纯搬移），上限同步收紧（两份 map 一起改）。
        // 2026-10-18：搜索派生量簇抽出 ChatDetailSearchDerived（555 → 534 纯搬移），上限同步收紧（两份 map 一起改）。
        // 2026-10-18：消息列表派生量簇 + 外观派生量抽出（534 → 506 纯搬移），上限同步收紧（两份 map 一起改）。
        // 2026-10-18：门禁派生量簇 + 粒子启动器抽出（506 → 488 纯搬移），上限同步收紧（两份 map 一起改）。
        // 2026-10-18：文案标签簇 + 头部状态派生抽出 ChatDetailMessageLabels（488 → 461 纯搬移），上限同步收紧（两份 map 一起改）。
        // 2026-10-18：AI 入口可见性派生 + 密聊水印 payload 抽出 ChatDetailAiSurfaceVisibility/ChatDetailSecretPagePayload（461 → 450 纯搬移），上限同步收紧（两份 map 一起改）。
                // 2026-10-18：scaffold 装配派生量（snackbar 宿主 + liquid 背景 remember）
        // 抽出 ChatDetailSnackbarHost/ChatDetailBackdropDerived，另删 8 个闲置 import
        // （450 → 435 纯搬移+纯删行），上限同步收紧（两份 map 一起改）。
        // 2026-10-18：5 个裸 remember 下沉为 remember* 接线（snackbar 宿主 + 粒子/气泡边界/禁言 tick/发送待确认 4 持有类，435 → 434 纯搬移+纯删行），上限同步收紧（两份 map 一起改）。
        // 2026-10-18：3 个裸 remember 下沉为 remember* 接线（消息操作弹层 + 密聊门禁 + AI 结果 3 持有类，434 → 433 纯搬移+纯删行），上限同步收紧（两份 map 一起改）。
        // 2026-10-18：Route 内联发信人名字解析提为顶层 resolveChatDetailSenderName（进 ChatDetailScreenHelpers，3 调用点显式传参，另删 1 闲置 Message import，433 → 421 纯搬移+纯删行），上限同步收紧（两份 map 一起改）。
        // 2026-10-18：Route 零散持有量收敛到唯一使用点（configuration/headerStatus/secretPagePayload/particleLauncher 4 个单使用点内联，413 → 408 纯内联无行为改动），上限同步收紧（两份 map 一起改）。
        // 2026-10-18：路由组装层抽出 ChatDetailGateScreen（门禁路由）/ ChatDetailContentPane（主内容组装）
        //（408 → 262 纯搬移+14 随迁闲置 import），上限同步收紧（两份 map 一起改）。
        "com/maodouchat/ui/screen/chatdetail/ChatDetailRoute.kt" to 262,
        // G345：sendNudge 抽出（2420 → 2343，纯搬移），上限同步收紧（两份 map 一起改）。
        // G346：retrySendMessage 抽出（2343 → 2275，纯搬移），上限同步收紧（两份 map 一起改）。
        // G349：sendEncryptedAttachment 抽出（2275 → 2147，纯搬移），上限同步收紧（两份 map 一起改）。
        // G350：handleGroupRevisionChanged 抽出（2147 → 2035，纯搬移），上限同步收紧（两份 map 一起改）。
        // G375：语音播放回执抽出 ChatVoicePlaybackReporter（2035 → 1998，纯搬移），上限同步收紧（两份 map 一起改）。
        // G376：消息变更（删除/批量删除/撤回/编辑）与表情回应抽出 ChatMessageMutationController（1998 → 1804，纯搬移），上限同步收紧（两份 map 一起改）。
        // G377：会话级设置开关（置顶/标记未读，乐观更新+失败回滚）抽出 ChatSettingToggleController（1804 → 1743，纯搬移），上限同步收紧（两份 map 一起改）。
        // G378：会话跳转定位抽出 ChatJumpController、截屏告警抽出 ChatCaptureAlertController（1743 → 1676，纯搬移），上限同步收紧（两份 map 一起改）。
        // G379：发送流水线（sendMessage/静默发送开关）抽出 ChatComposerSendController（1676 → 1552，纯搬移），上限同步收紧（两份 map 一起改）。
        // G380：消息展示/搜索索引（预览文案/解密回写预览/全文索引）抽出 ChatMessagePreviewController（1552 → 1464，纯搬移），上限同步收紧（两份 map 一起改）。
        // G381：内联发送（贴纸/实时位置/截屏告警文本）抽出 ChatInlineSendController（1464 → 1376，纯搬移；VM 留同签名委托）。
        // G382：名片发送抽出 ChatContactCardController（1376 → 1357，纯搬移；VM 留同签名委托）。
        // G383：AI 操作一族（observeAiOperations/commitAiMessageResult）抽出 ChatAiOperationsController
        // （1357 → 1295，纯搬移；VM 留同签名委托）。
        // G384：附件观察一族（observeAttachmentFinalizedEvents/observeAttachmentTransfers）抽出
        // ChatAttachmentObservationController（1295 → 1254，纯搬移；VM 留同签名委托），上限同步收紧（两份 map 一起改）。
        // G385：本地消息观察一族（observeLocalMessages/observeAuthoritativeMessageMutations）抽出
        // ChatMessageObservationController（1254 → 1206，纯搬移；VM 留同签名委托），上限同步收紧（两份 map 一起改）。
        // G386：消息状态观察（observeMessageStatus/emitChatReadForCurrentChat）抽出
        // ChatMessageStatusObservationController（1206 → 1124，纯搬移；VM 留同签名委托），上限同步收紧（两份 map 一起改）。
        // G387：消息加载一族抽出 ChatMessageLoadingController、cipher 占用一族抽出
        // ChatSessionCipherController（1124 → 873，纯搬移；VM 留同签名委托），上限同步收紧（两份 map 一起改）。
        // G388：会话水合一族（hydrateOutgoingChat/ownerSession/withLocalNickname）抽出
        // ChatOutgoingHydrationController、群通话入口抽出 ChatGroupCallController、
        // onCleared 收尾抽出 ChatSessionTeardownController（873 → 677，纯搬移；VM 留同签名委托），
        // 上限同步收紧（两份 map 一起改）。
        // 薄委托收尾：mergeMessages 转发删除（7 处调用点直调顶层 mergeMessageVersions，
        // 接线改 ::mergeMessageVersions）+ cleanupAttachmentForMessage 搬入
        // ChatDetailFileTransferController（VM 留一行委托），677 → 656。
        // 2026-10-17：删闲置 import（654 → 649 纯删行），上限同步收紧（两份 map 一起改）。
        "com/maodouchat/ui/screen/chatdetail/ChatDetailViewModel.kt" to 625,
        // G388：三控制器的装配 lambda 落进 ChatDetailDeps（845 → 898），挤进前 20——
        // 按实测值纳入监管（两份 map 一起加）。
        // 2026-10-16：删 50 个闲置 import（898 → 894 → 844 纯删行），上限同步收紧（两份 map 一起改）。
        // 2026-11-08：mergeMessageVersions 迁入 :core:model，ChatDetailDeps 加一行 import（809 → 810，纯接线），上限按实测同步上调（两份 map 一起改）。
        // 2026-11-08：消息变更簇迁入 :core:model，ChatDetailDeps 加一行 MessageTerminalStore import（810 → 811，纯接线），上限按实测同步上调（两份 map 一起改）。
        // 2026-11-08：群生命周期端口与 AI 记账状态迁入 :core:model，ChatDetailDeps 加两行 import（811 → 813，纯接线），上限按实测同步上调（两份 map 一起改）。
        // 2026-11-10：发送出口门面簇迁入 :domain:messaging，ChatDetailDeps 加一行 import、精简类 KDoc（813 → 807 纯删行），上限同步收紧（两份 map 一起改）。
        // 2026-11-11：发送流水线控制器迁入 :domain:messaging，ChatDetailDeps 接线 +8、纯格式并行 -9（807 → 806），上限同步收紧（两份 map 一起改）。
        // 2026-11-12：群通话入口迁入 :domain:conversation，ChatDetailDeps 接线 +3、纯格式并行 -4（806 → 805），上限同步收紧（两份 map 一起改）。
        // 2026-11-12：群修订事件处理迁入 :domain:messaging，ChatDetailDeps 接线 +5、纯格式并行 -6（805 → 804），上限同步收紧（两份 map 一起改）。
        // 2026-11-12：语音播放回执与 AI 操作两控制器迁入 :domain:messaging，ChatDetailDeps 接线 +37、纯格式并行 -42（804 → 799），上限同步收紧（两份 map 一起改）。
        // 2026-11-12：消息观察一族迁入 :domain:conversation，ChatDetailDeps 接线 +8（799 → 807，main 侧格式压缩已含本轮 -14），上限同步收紧（两份 map 一起改）。
        // 2026-11-12：消息加载/状态观察两控制器迁入 :domain:messaging，ChatDetailDeps 接线 +23、与 main 侧格式压缩重叠后净 +21（807 → 828），上限同步收紧（两份 map 一起改）。
        // 2026-11-12：会话收尾控制器迁入 :domain:messaging，ChatDetailDeps 接线净 -3、另 +1 import（828 → 826），上限同步收紧（两份 map 一起改）。
        // 2026-11-12：聊天导出控制器迁入 :domain:messaging，ChatDetailDeps 接线 +11、另 +2 import、4 处纯格式压缩对冲 -15（826 → 824），上限同步收紧（两份 map 一起改）。
        // 2026-11-12：附件传输控制器迁入 :domain:messaging，ChatDetailDeps 接线 +12、另 +1 import、两处纯格式压缩对冲 -14（824 → 823），上限同步收紧（两份 map 一起改）。
        // 2026-11-12：实时控制器迁入 :domain:messaging（重建于最新 main），ChatDetailDeps 接线 +14、另 +4 import（含补 UserNetworkRepository）、4 处纯格式压缩对冲 -15（823 → 826），上限同步收紧（两份 map 一起改）。
        // 2026-12-05：ChatDetailDeps 里 7 处原始 AppDatabase 句柄改走 ChatDetailDataAccess
        // 的工厂方法（3 个随迁 import 删除），826 → 821，上限同步收紧（两份 map 一起改）。
        "com/maodouchat/ui/screen/chatdetail/ChatDetailDeps.kt" to 821,
        // U02 延伸：ContactSubScreens 收口后（887 → 860）跌出「前 20」窗口，
        // ChatDetailAiDialogs2 首次进入窗口——按实测值纳入监管（先纳管，后续再拆）。
        // 本轮：摘要/画像/周报/分类簇搬出 ChatDetailAiSummaryDialogs（882 → 293，纯搬移；
        // 另修 CI：拆分时两段 import 头被直接拼接，合并去重 318 → 293），上限同步收紧。
        // 2026-10-17：删闲置 import（265 → 264 纯删行），上限同步收紧（两份 map 一起改）。
        "com/maodouchat/ui/screen/chatdetail/ChatDetailAiDialogs2.kt" to 264,
        // G113：以下六个文件此前**没有任何行数门禁**，是 app 内剩下的大文件。
        // 纳入棘轮，之后每拆一块就往下调。
        // 2026-10-16：删 18 个闲置 import（333 → 315 纯删行），上限同步收紧（两份 map 一起改）。
        "com/maodouchat/ui/screen/chatdetail/ChatDetailAiGeneration.kt" to 312,
        // 死 import 删除：文件 671 → 670 行，上限同步收紧（两份 map 一起改）。
        // 2026-10-08：展示行组件簇搬出同包 AccountSecurityDisplayRows.kt
        // （670 → 455 纯搬移；修 CI 时补 import 并清掉 53 个闲置 import → 402；
        // 新文件 258 行未进前 20，不纳管），两处同步收紧。
        // 2026-10-08：TotpSetupDialog 搬出同包 SettingsTotpDialog.kt（402 → 206，纯搬移；
        // 新文件 218 行未进前 20，不纳管），上限同步收紧（两份 map 一起改）。
        // 2026-10-15：util 模型拆出后 dequalify（+3 import）；修 CI 时删文件头
        // 历史注释 KDoc（209 → 194），上限同步收紧（两份 map 一起改）。
        "com/maodouchat/ui/screen/settings/SettingsAccountSecurity.kt" to 58,
        // 2026-11-30：MD3 换血新增 GlassPrimitives（玻璃 primitive 簇）进入前 20——按实测值纳管。
        "com/maodouchat/ui/theme/GlassPrimitives.kt" to 226,
        // G358：SettingsViewModel 拆分后窗口前移——SettingsGeneral 进入前 20，按实测值纳管。
        // 2026-10-08：行组件簇搬出同包 GeneralSettingsRows.kt（873 → 342 纯搬移；
        // 修 CI 时补 setValue import 并清掉 18 个闲置 import → 324；
        // 新文件 583 行未进前 20，不纳管），两处同步收紧。
        // 2026-10-17：删闲置 import（324 → 323 纯删行），上限同步收紧（两份 map 一起改）。
        "com/maodouchat/ui/screen/settings/SettingsGeneral.kt" to 256,
        // 2026-10-08：SettingsGeneral 拆小（873→342）后挤进前 20——按实测值纳入监管
        // （先纳管，后续再拆；新条目无历史基线，G165 自动跳过）。
        // 2026-10-17：群编辑/邀请二维码两个纯委托抽出 GroupDetailScreenDelegates（671 → 655 纯搬移），上限同步收紧（两份 map 一起改）。
        // 2026-10-18：成员/审计/候选三条搜索过滤派生链抽出 GroupDetailSearchDerived（655 → 597 纯搬移+单使用点内联），上限同步收紧（两份 map 一起改）。
        // 2026-10-18：对话框/搜索/展开 16 交互状态抽出 GroupDetailInteractionState（含 LaunchedEffect 清理块）+ 总览区/页签区两个内联 lambda 抽出 GroupDetailOverview/GroupDetailTabs（597 → 499 纯搬移），上限同步收紧（两份 map 一起改）。
        // 2026-10-18：7 个对话框接线块抽出 GroupDetailDialogHost + 顶栏内联 lambda 抽出 GroupDetailTopBar（499 → 367 纯搬移+16 闲置 import），上限同步收紧（两份 map 一起改）。
        // 2026-10-18：GroupDetailScreen 拆小（499 → 367）后 DeveloperBotsScreen（495）挤进前 20——按实测值纳入监管（先纳管，后续再拆；新条目无历史基线，G165 自动跳过）。
        // 2026-12-14（P1-SEC-03）：敏感 token 复制改走 SensitiveClipboard，顺带删 LocalClipboardManager/AnnotatedString import（494 → 492）。
        "com/maodouchat/ui/screen/settings/DeveloperBotsScreen.kt" to 492,
        // 2026-12-15：群管理改为分段表面后删掉 3 条 HorizontalDivider（366 → 362），上限同步收紧。
        "com/maodouchat/ui/screen/chatdetail/GroupDetailScreen.kt" to 362,
        // 通话 VM 瘦身第一批：WebRtcNativeLoadException/CallUiState/NetworkQuality/
        // GroupCallParticipantUi 纯搬移到同包 CallUiModels.kt（1536 → 1500），两处同步收紧。
        // 通话 VM 瘦身第二批：出站信令发送簇（sendSdp/sendIceCandidate/sendSignalWithFallback）
        // 纯搬移到同包 CallSignalingSender（1500 → 1449，调用点改走 sender），两处同步收紧。
        // 通话 VM 瘦身第三批：群组网格状态簇纯搬移到同包 CallGroupMesh（1449 → 1346，调用点改走 groupMesh），两处同步收紧。
        // 通话 VM 瘦身第四批：ICE 恢复簇（断线宽限/FAILED 重启退避/放弃挂断）纯搬移到同包 CallIceRecovery
        // （1346 → 1285，resetAttempts/cancel/回调改走 iceRecovery），两处同步收紧。
        // 通话 VM 瘦身第五批：振铃超时簇（去电/来电无应答挂断 + 未接记录）纯搬移到同包 CallRingingTimeout
        // （1285 → 1260，start/cancel 调用点改走 ringingTimeout），两处同步收紧。
        // 通话 VM 瘦身第六批：群 job 双 map（邀请超时/重连）收进 CallGroupMesh 内部持有
        // （1260 → 1253，answer 分支改走 groupMesh.cancelInviteTimeout，endCall 改走 groupMesh.cancelAllGroupJobs）。
        // 通话 VM 瘦身第七批：前台服务起停簇搬出为同包 CallForegroundServiceController、
        // 挂断信令发送簇搬出为同包 CallHangUpSender（1253 → 1191，调用点改走 foregroundService/hangUpSender），
        // 两处同步收紧。
        // 通话 VM 瘦身第八批：通话建立簇搬出——呼出（1:1 + 群发起）→ 同包 CallOutgoingCallController、
        // 来电（准备/接听/拒接）→ 同包 CallIncomingCallController、WebRTC 建联（manager 创建/可靠性回调）
        // → 同包 CallWebRtcSetupController（1191 → 863，VM 留同签名委托），两处同步收紧。
        // 通话 VM 瘦身第九批：入站信令簇（WS/轮询双路接收、准入/幂等/排序门闩、类型分发、
        // 群边 offer 缓冲+flush）→ 同包 CallSignalingIngressController（863 → 530，纯搬移），
        // 两处同步收紧。
        // 通话 VM 瘦身第十四批（收官）：文案委托直连（11 处 text/failureReason 接线 lambda
        // → errorMessages 方法引用，删 VM 私有转手）+ foregroundService 懒加载
        //（437 → 435，VM 只剩接线与公开 intent 委托），两处同步收紧。
        // 通话 VM 瘦身第十五批：会话/生命周期/前台服务三簇 → :domain:calls
        //（435 → 432，接线改走端口 + 纯格式压缩对冲），两处同步收紧。
        // 通话 VM 瘦身第十六批：群组网格状态簇 → :domain:calls
        // （432 → 442，接线改走 CallWebRtcSession/画像/文案端口），两处同步收紧。
        "com/maodouchat/ui/screen/call/CallViewModel.kt" to 441,
                // 2026-10-19：LikersDialog 抽出同包 ExploreLikersDialog（590 → 532 纯搬移），上限同步收紧（两份 map 一起改）。
                // 2026-12-01：Mochi 封装迁移（392 → 411）+ 三处空态抽成 ExploreFeedEmptyStates（411 → 383，纯搬移），上限同步收紧（两份 map 一起改）。
"com/maodouchat/ui/screen/explore/ExploreFeedScreen.kt" to 381,
        // G126：以下七个文件此前**没有任何行数门禁**（其中 ChatDetailMiscDialogs.kt 是
        // G108 我自己拆出来的——拆完不纳管，等于给新热点留了门）。纳入后 app 内
        // 1100+ 行源文件全部在监。
        // G390：连接统计采样簇（WebRTCConnectionStatsSnapshot + WebRTCConnectionStatsCollector）抽出（1416 → 1309，纯搬移），上限同步收紧（两份 map 一起改）。
        // 本轮：模型簇（CallState/CallType/GroupPeerConnectionState/CallIceServer）抽出 WebRTCModels.kt（1309 → 1249，纯搬移），上限同步收紧（两份 map 一起改）。
        // 2026-10-14：WebRTCException 纯搬入 WebRTCModels.kt（1249 → 1247，纯搬移），上限同步收紧（两份 map 一起改）。
        // 2026-10-17：渲染器 attach/detach 一族（7 函数）抽出 WebRTCRendererController（1247 → 1192，纯搬移；委托层保持 @Synchronized，与 onTrack 的 synchronized(this@WebRTCManager) 同一把锁），上限同步收紧（两份 map 一起改）。
        "com/maodouchat/webrtc/WebRTCManager.kt" to 1190,
        // 2026-10-16：chatlist 闲置 import 清理（122 删 + import 块 ASCII 重排，零行为改动；432 → 310），上限同步收紧（两份 map 一起改）。
                // 2026-11-30：Mochi 封装迁移（297 → 319）+ ON_RESUME 刷新簇与多选操作条抽出 ChatListScreenRefresh/ChatListBatchActions（319 → 282，纯搬移），上限同步收紧（两份 map 一起改）。
        "com/maodouchat/ui/screen/chatlist/ChatListScreen.kt" to 282,
        "com/maodouchat/ui/screen/settings/SettingsViewModel.kt" to 291,
        // 2026-10-16：explore+contacts 闲置 import 清理（ExploreFeedScreen 638 → 590、ContactsListScreen 666 → 645），两处上限同步收紧。
        // 2026-10-19：尾部 8 个对话框簇抽出同包 ContactsDialogs（645 → 474 纯搬移；AlertDialog/TextField 随迁后在母文件变闲置一并删除；另收尾部 9 空行为 2），上限同步收紧（两份 map 一起改）。
        "com/maodouchat/ui/screen/contacts/ContactsListScreen.kt" to 343,
        // 2026-11-11：会话列表加载与未接来电动作簇迁入 :domain:conversation，ChatListViewModel
        // 只改接线与 import（423 → 466）挤进前 20——按判据纳管，上限=实测行数（两份 map 一起改）。
        // 2026-11-11：设置开关簇迁入 :domain:conversation，接线改动 + 4 处纯格式折行对冲（466 → 465），上限同步收紧（两份 map 一起改）。
        // 2026-11-11：会话列表预览簇迁入 :domain:conversation，工厂接线 + 3 处纯格式折行对冲（465 → 455），上限同步收紧（两份 map 一起改）。
        "com/maodouchat/ui/screen/chatlist/ChatListViewModel.kt" to 455,
        // 2026-10-14：MdBlock 密封簇纯搬入 MarkdownMessageModels.kt（162 → 152）；2026-10-16：删 8 个闲置 import（152 → 144）。
        // 2026-12-07：围栏代码块渲染抽出 MarkdownCodeBlock（144 → 131 纯搬移），上限同步收紧（两份 map 一起改）。
        "com/maodouchat/ui/component/MarkdownMessage.kt" to 131,
        // G172：vendored 的 Compose 图标文件（androidx 包，非本项目代码）；
        // 补上它之后「app 内 1100+ 行源文件全部在监」才真正成立。
        "androidx/compose/material/icons/outlined/ExtendedOutlinedIcons.kt" to 2678,
        // 本轮：GroupPlayPolicy 拆小（858 → 601）后 ExtendedFilledIcons（652）
        // 被挤进前 20——纳管（vendored 图标文件，纯登记上限）。
        "androidx/compose/material/icons/filled/ExtendedFilledIcons.kt" to 652,
        // G163b：监控阈值从 1100 降到 1000。这 5 个文件此前卡在 1000–1100 的
        // **盲带**里——可以在无人知晓的情况下从 1000 长到 1100，只有越过 1100
        // 才会被 G172 那条抓住，那已经太晚。按当前实测值冻结，只许降不许升。
        // 通话泡瘦身第一批：链接预览簇 → LinkPreviewBubble、富文本簇 → RichTextBubble
        // （1050 → 749，纯搬移；死 import 同步清理），上限同步收紧（两份 map 一起改）。
        // 2026-10-17：辅助声明族 → TextBubbleHelpers（resolveBubbleShape/
        // ReplyTargetBar/RoleBadge 纯搬移；删 2 个闲置 import），上限同步收紧。
        // 2026-12-15（P1-UI-05）：静态浅色常量改主题色，删 2 行 import（473 → 471）。
        // 2026-12-15（气泡 chrome 统一 + reply-thread 抽翻译行）：状态行/引用块收进 UnifiedBubbleChrome（471 → 414）。
        "com/maodouchat/ui/component/TextMessageBubble.kt" to 414,
        // 本轮：分类内容簇搬出 MediaCenterCategoryContent（1048 → 377，纯搬移；
        // 另修 CI：同上，两段 import 头拼接，合并去重 417 → 377），上限同步收紧。
        "com/maodouchat/ui/screen/chatdetail/MediaCenterScreen.kt" to 277,
        // 2026-10-08：文件/语音/位置/链接列表簇（+ 搜索高亮/字节/日期/打开链接助手）搬出同包
        // 2026-10-08：媒体中心内容区按专题拆分（网格→MediaCenterContentGrid、
        // 图片预览→MediaCenterImageViewer；openLocalContent 随网格迁移，仍 internal；
        // 513 → 345，纯搬移），上限同步收紧（两份 map 一起改）。
        "com/maodouchat/ui/screen/chatdetail/MediaCenterCategoryContent.kt" to 299,
        // 2026-10-10：AppLinkRouter 按域拆簇，parseLegacyCenterDeeplink 搬到簇文件后
        // 该文件新增一行 import（479 → 480，纯接线；不是堆逻辑），上限按实测同步上调
        // （两份 map 一起改）。
        // 2026-10-17：resolvedNotificationChatId/iconForType 抽出 NotificationCenterIconUtils.kt
        // （480 → 420，纯搬移；18 个随迁 import 在母文件变闲置一并删除），上限同步收紧（两份 map 一起改）。
        // 2026-10-17：行簇抽出 NotificationCenterRows.kt（420 → 283，纯搬移；
        // 12 个随迁 import 在母文件变闲置一并删除），上限同步收紧（两份 map 一起改）。
        // 2026-10-17：通知中心对话框簇（清空确认/清会话通知/长按操作菜单）抽出
        // NotificationCenterDialogs.kt（283 → 201，纯搬移；AlertDialog/TextButton/Toast/
        // LocalContext/SuppressLint 随迁后在母文件变闲置一并删除），上限同步收紧（两份 map 一起改）。
                // 2026-11-30：Mochi 封装迁移（192 → 202）+ 顶栏抽出 NotificationCenterTopBar（202 → 169，纯搬移），上限同步收紧（两份 map 一起改）。
        "com/maodouchat/ui/screen/chatlist/NotificationCenterScreen.kt" to 169,
        // G164b：随 #454/#456 两轮合并后实测 671 行（740→671），上限同步收紧。
                // 2026-10-19：尾部两对话框抽出同包 ExplorePostDetailDialogs（671 → 621，状态走参数+回调），上限同步收紧（两份 map 一起改）。
                // 2026-10-19：评论行抽出同包 PostDetailCommentRow（621 → 488，状态走参数+回调），上限同步收紧（两份 map 一起改）。
                // 2026-10-19：头部搜索筛选簇 + 尾部对话框簇抽出同包 ExploreFeedHeader/ExploreFeedDialogs（532 → 421，状态走参数+回调），上限同步收紧（两份 map 一起改）。
                // 2026-12-01：Mochi 封装迁移（472 → 474）+ 评论操作弹层宿主抽成 ExplorePostDetailDialogHost（474 → 454，纯搬移），上限同步收紧（两份 map 一起改）。
        // 2026-12-01：动态详情 Online 归位作者信息列（454 → 441），上限同步收紧（两份 map 一起改）。
        "com/maodouchat/ui/screen/explore/ExplorePostDetailScreen.kt" to 393,
        // 2026-10-08：评论簇（打开/关闭/发送/加载更多/点赞/删除/编辑/举报/复制 +
        // 评论框字段三助手）抽出同包 ExploreCommentController（1010 → 702，纯搬移；
        // Orchestrator 留同签名委托），上限同步收紧（两份 map 一起改）。
        // 2026-10-10：按主题拆出 4 个簇文件（ExploreFeedCluster/ExploreComposerCluster/
        // ExplorePostActionsCluster/ExplorePostDetailCluster，702 → 113 纯搬移；
        // 共享状态与 helper 提为 internal，同包扩展函数），上限同步收紧（两份 map 一起改）。
        // 拆小后 SenderKeyRetryManager（593）滑进前 20——按实测值纳入监管（先纳管，后续再拆）。
        // 本轮：SenderKeyRetryManager 按簇拆出分发引擎/任务队列/模型 3 文件
        // （593 → 320，纯搬移；调用点改走 distributor/taskQueue 委托），上限同步收紧（两份 map 一起改）。
        // 拆小后 ChatDetailMessageActionsSheet（523）滑进前 20——按实测值纳入监管（两份 map 一起加）。
        "com/maodouchat/ui/screen/explore/ExploreOrchestrator.kt" to 114,
        // 2026-11-21：SenderKeyRetryTaskQueue 纯决策迁入 :domain:messaging（320 → 318：接线 +2 import、删模板 KDoc 4 行），上限同步收紧（两份 map 一起改）。
        // 2026-12-14（P1-SEC-02）：redistributeNow 复用 sessionActive 单行校验（318 → 316），上限同步收紧（两份 map 一起改）。
        "com/maodouchat/crypto/SenderKeyRetryManager.kt" to 316,
        // 2026-10-19：长按操作弹层按主题拆出复制/分享、AI 入口、消息管理三簇文件（523 → 176 纯搬移），上限同步收紧（两份 map 一起改）。
        "com/maodouchat/ui/screen/chatdetail/ChatDetailMessageActionsSheet.kt" to 146,
        // 拆小后 MediaVoiceBubble（473）滑进前 20——按实测值纳入监管（两份 map 一起加；新条目无历史基线，G165 自动跳过）。
        // 2026-12-15（P1-UI-05）：静态浅色常量改主题色，删 2 行 import（459 → 457）。
        // 2026-12-15（气泡 chrome 统一）：状态行尾部控件抽出 MediaVoiceFooterControls（457 → 429）。
        "com/maodouchat/ui/component/MediaVoiceBubble.kt" to 429,
        // 2026-12-14：气泡连发分组/状态行接线后 ChatMessageRow（415 → 430）挤进前 20——
        // 按实测值纳管（两份 map 一起加；新条目无历史基线，G165 自动跳过）。
        // 2026-12-15（气泡 chrome 统一 + reply-thread 抽等待设备行）：手势/无障碍修饰抽出 ChatMessageRowInteraction（424 → 329）。
        "com/maodouchat/ui/screen/chatdetail/ChatMessageRow.kt" to 329,
        // 拆小后 MainActivity（497）滑进前 20——按实测值纳入监管（两份 map 一起加）。
        // 2026-12-14：PiP 路由判定与参数构建抽到 CallPictureInPicture.kt（497 → 486 纯搬移+删行），上限同步收紧（两份 map 一起改）。
        "com/maodouchat/MainActivity.kt" to 486,
        "com/maodouchat/ui/screen/chatdetail/GroupDetailViewModel.kt" to 262,
        // 2026-10-08：AI 任务行组件簇（筛选条/任务行/元信息/空状态 + 日历助手）搬出同包
        // AiTaskRowCluster（807 → 580，纯搬移；AiTaskFilter 提为 internal；openTaskInCalendar 提为 internal，删文件尾悬空 @Composable），
        // 2026-10-08：状态簇（AiTasksUiState + AiTaskFilter）→ AiTasksUiState.kt、ViewModel 簇 → AiTasksViewModel.kt，
        // 界面簇留守（AiTasksScreen + AiTaskSummary），580 → 303，纯搬移；上限同步收紧（两份 map 一起改）。
        // 第 20 轮：打开待办页只清托盘（不再取消未来作业），LaunchedEffect 收缩 2 行，303 → 301，上限同步收紧（两份 map 一起改）。
        "com/maodouchat/ui/screen/chatdetail/AiTasksScreen.kt" to 301,
        // 2026-10-08：VM 簇（枚举/data/VM/RecentSearches）搬出同包 GlobalSearchViewModel.kt
        // （502 行，未进前 20 不纳管）+ UseKtx 收尾（两处 .edit().apply() → edit{}）+ 删 9 个死 import，
        // 纯搬移，上限同步收紧（两份 map 一起改）。
        // 2026-10-17：highlightedText 抽出 GlobalSearchHighlight.kt（483 → 475，纯搬移；
        // 2 个随迁 import 在母文件变闲置一并删除），上限同步收紧（两份 map 一起改）。
        // 2026-10-17：节簇抽出 GlobalSearchSections.kt（475 → 353，纯搬移；
        // 12 个随迁 import 在母文件变闲置一并删除），上限同步收紧（两份 map 一起改）。
                // 2026-11-30：Mochi 封装迁移（351 → 361）+ AI 授权弹窗抽出 GlobalSearchAiConsentDialog（361 → 346，纯搬移），上限同步收紧（两份 map 一起改）。
        "com/maodouchat/ui/screen/chatlist/GlobalSearchScreen.kt" to 346,
        // G164b：监控判据从「>1000 行」换成「行数排名前 20」，这 8 个原本在 1000 以下的
        // 文件随之进入监管范围。按当前实测值冻结，只许降不许升。
        // 2026-10-10：事件/错误枚举簇 → WebSocketEvents.kt（84）、payload 解析声明族 →
        // WebSocketPayloads.kt（119；11 个文件级 private data class 提为 internal 供同包 transport 用，
        // 另修两处遗留缩进；删 1 个闲置 import），969 → 770 纯搬移；新文件未进前 20，不纳管。
        // 2026-10-17：WebSocketTransport 整对象抽出同包 WebSocketTransport.kt
        // （770 → 100 纯搬移；新文件 675 行进前 20，按判据纳管），上限同步收紧（两份 map 一起改）。
        // 2026-11-28：1008 关闭原因分类策略迁入 :core:realtime 的 WebSocketCloseReasonPolicy，
        // 675 → 653 纯搬移，上限同步收紧（两份 map 一起改）。
        "com/maodouchat/network/WebSocketClient.kt" to 100,
        "com/maodouchat/network/WebSocketTransport.kt" to 651,
        // Markdown 瘦身第一批：行内扫描器 → MarkdownInlineParser（块级解析留守 MarkdownParser）
        // 拆分后挤进前 20 的文件：按判据纳管，上限=实测行数。
        "com/maodouchat/ui/component/MarkdownInlineParser.kt" to 834,
        // 输入栏杂项瘦身第二批：AI 条（AiOperationStatusBar/AiDraftStreamBar）→
        // ChatDetailAiComposerBars（录音/语音留守 ComposerExtras，425 → 195），上限同步收紧（两份 map 一起改）。
        "com/maodouchat/ui/screen/chatdetail/ChatDetailComposerExtras.kt" to 183,
        // 2026-10-08：贴纸簇（stickerPackLabel/PressScaleGlyphItem/StickerPackChip）搬出同包
        // ChatDetailStickerChips（545 → 466，纯搬移），上限同步收紧（两份 map 一起改）。
        // 2026-10-08：输入栏对话框簇按专题拆分（计时/日程/消息动作 → 同包
        // TimingDialogs/ScheduleDialogs/MessageDialogs；ReactionPickerRow 留守 Dialogs，
        // 466 → 72，纯搬移），上限同步收紧（两份 map 一起改）。
        "com/maodouchat/ui/screen/chatdetail/ChatDetailComposerDialogs.kt" to 72,
        // Motion 瘦身：过渡簇（rememberMotionPulse + 全部 MotionSettings.*Enter/Exit/Scale
        // 扩展）搬出同包 MotionTransitions.kt（939 → 200，纯搬移；新文件 750 行进前 20，按判据纳管），
        // 上限同步收紧（两份 map 一起改）。
        "com/maodouchat/ui/theme/Motion.kt" to 200,
        // 本轮：93 个 MotionSettings 过渡扩展按主题拆出同包 6 个簇文件（列表/聊天/弹窗/AI/设置/
        // 安全，750 → 42，纯搬移；新文件均 <652 未进前 20，top-20 构成不变，不纳管），
        // 上限同步收紧（两份 map 一起改）。
        "com/maodouchat/ui/theme/MotionTransitions.kt" to 34,
        // 2026-10-08：资料簇（ProfileCard/StatusEditorDialog/UsernameEditorDialog）→ SettingsProfileCluster.kt、
        // 隐私簇（PrivacyDialog/PrivacySwitchRow/privacyVisibilityLabel/BlockedUsersDialog）→ SettingsPrivacyCluster.kt，
        // 留守主屏 + SettingsGroup/SettingsItem（936 → 393，纯搬移；新文件未进前 20 不纳管），
        // 上限同步收紧（两份 map 一起改）。
        // 行组件按簇拆出（SwitchRow/SettingsGroup/SettingsItem → 同包两个新文件，398 → 344，纯搬移），上限同步收紧（两份 map 一起改）。
        // 2026-10-16：settings UI 簇闲置 import 清理（零行为改动；SettingsScreen 344 → 335、SettingsAccountSecurityScreen 883 → 868），上限同步收紧（两份 map 一起改）。
        // 2026-12-15：设置页改 LazyColumn + 吸顶分组，对话框/分组/搜索/列表主体分别抽到
        // SettingsScreenDialogs/SettingsScreenSections/SettingsScreenCatalogSections/SettingsHomeList
        // （330 → 181 纯搬移），上限同步收紧（两份 map 一起改）。
        "com/maodouchat/ui/screen/settings/SettingsScreen.kt" to 183,
        // 2026-12-15：设置页拆出的吸顶分组与列表主体两个新文件进入行数前 20——按实测值纳管
        // （两份 map 一起加；新条目无历史基线，G165 自动跳过）。
        "com/maodouchat/ui/screen/settings/SettingsScreenSections.kt" to 321,
        "com/maodouchat/ui/screen/settings/SettingsHomeList.kt" to 306,
        "com/maodouchat/ui/screen/settings/SettingsProfileCluster.kt" to 316,
        "com/maodouchat/ui/theme/MaodouDesign.kt" to 424,
        // 2026-10-10：ApiEndpointClients 按领域拆出 7 个簇文件（692 → 139 纯搬移；
        // 新文件最大 199 行未进前 20，不纳管），上限同步收紧（两份 map 一起改）。
        // 2026-11-06：SocialApiModels 迁入 :core:model，+6 import 由 createGroupPoll/getPostComments 并行对冲 -7 行（139 → 138），上限同步收紧（两份 map 一起改）。
        "com/maodouchat/network/api/ApiEndpointClients.kt" to 138,
        // 2026-10-17：尾部对话框簇抽出 AccountSecurityDialogs（868 → 737 纯搬移），上限同步收紧（两份 map 一起改）。
        // 2026-10-19：应用锁分区抽出 AccountSecurityAppLockSection、B2 密聊安全分区抽出
        // AccountSecuritySecretSection（737 → 346 纯搬移+14 闲置 import；appLockEnabled 留母文件走参数；
        // 新文件 234/252 行未进前 20，不纳管），上限同步收紧（两份 map 一起改）。
        // 2026-10-19：修 lint（LocalContextGetResourceValueCall 注解随分区代码迁入新文件；
        // 母文件残留的注解+import 删掉），346 → 344，上限同步收紧。
        // 2026-12-14（P1-SEC-03）：下线重复 TOTP 弹窗入口（247 → 232）。
        "com/maodouchat/ui/screen/settings/SettingsAccountSecurityScreen.kt" to 232,
        // TextMessageBubble 拆分后挤进前 20 的文件：按判据纳管，上限=实测行数。
        // 2026-10-17：chatlist 时间格式化簇/搜索建议助手抽出（纯搬移；ChatListComponents 472 → 421），
        // 2026-10-17：BottomNavBar/ArchiveSuggestionsCard 抽出两个同包新文件（纯搬移；421 → 274），
        // 上限同步收紧（两份 map 一起改）。
        // 2026-12-05：会话行 11/15 内边距与 16dp 头像间距收进 MaodouDesign（删 3 个字面量+1 个 import，251 → 250），上限同步收紧。
        "com/maodouchat/ui/screen/chatlist/ChatListComponents.kt" to 239,
        // #454/#456 合并后 ExplorePostDetailScreen（740→671）跌出前 20，
        // MaodouchatApp（700）首次进入窗口——按实测值纳入监管（先纳管，后续再拆）。
        // 2026-11-07：Message 迁入 :core:model，FQN 归一化为裸名 +1 行 import
        // （700 → 701，纯接线），上限按实测同步上调（两份 map 一起改）。
        // 2026-11-08：会话作用域事件模型迁入 :core:model（SessionScopedEvent / IncomingCallWake / OpenMissedCallsRequest / OpenContactsRequest / AttachmentFinalizedEvent 搬出，701 → 684，纯搬移），上限按实测同步收紧（两份 map 一起改）。
        "com/maodouchat/MaodouchatApp.kt" to 661,
        // 2026-10-08：SettingsScreen 拆小（936→398）后它挤进前 20——按实测值纳入监管
        // （先纳管，后续再拆；新条目无历史基线，G165 自动跳过）。
        "com/maodouchat/data/local/DatabaseMigrations.kt" to 80,
        // 2026-10-08：SettingsScreen 拆小（936→398）后 SettingsAiPrivacy 挤进前 20——按实测值纳入监管
        // （先纳管，后续再拆；新条目无历史基线，G165 自动跳过）。
        // 2026-10-17：删闲置 import（665 → 663 纯删行），上限同步收紧（两份 map 一起改）。
        "com/maodouchat/ui/screen/settings/SettingsAiPrivacy.kt" to 647,
        // 2026-10-10：ApiEndpointClients（692→139）与 DatabaseMigrations（719→80）拆小后
        // MaodouAgentScreen（618）挤进前 20 纳管；本轮按主题拆出 5 个簇文件
        // （TopBar/引导页/消息气泡簇/审批卡/输入条，618 → 124 纯搬移；新文件均未进前 20，
        // 滑入前 20 的 GroupPlayClassicDelegates（605）早已纳管），上限同步收紧。
        // 2026-10-16：BallState 提顶层加 1 行 import、删模板 KDoc 4 行（124 → 121），上限同步收紧（两处）。
        // 2026-12-08：收件箱接线下沉到 AgentContentPane、错误横幅抽 AgentErrorBanner（109 → 96），上限同步收紧（两处）。
        // 2026-12-08（第 19 轮）：「查看待办」回调复用 closingInboxFirst 组合子，关面板+跳转压成 2 行（96 → 94），上限同步收紧（两处）。
        // 2026-12-08（第 22 轮）：审批卡+输入栏收进 AgentApprovalBottomStack、滚动副作用抽 AgentScrollToLatestEffect（94 → 76），上限同步收紧（两处）。
        "com/maodouchat/ui/screen/ai/MaodouAgentScreen.kt" to 76,
        // 2026-12-14：合入 P0-08 账号门禁，单轮执行器与账号守卫分别抽出后 438 → 409，上限同步收紧（两份 map 一起改）。
        "com/maodouchat/ai/agent/MaodouAgentService.kt" to 409,
        // 2026-10-19：SettingsAccountSecurityScreen 拆小（737 → 346）掉出前 20，
        // ApiService（461 行）被挤进前 20——按判据纳管，上限=实测行数（两份 map 一起改）。
        // 2026-12-14：executeForText 错误映射抽到 ApiTextRequests.kt（460 → 459 纯搬移），上限同步收紧（两份 map 一起改）。
        "com/maodouchat/network/ApiService.kt" to 459,
        // 2026-10-19：本轮 feed 头部搜索筛选簇 + 尾部对话框簇抽出（ExploreFeedScreen 532 → 421）后
        // CallScreen（451 行）被挤进前 20——按判据纳管，上限=实测行数（两份 map 一起改）。
        // 2026-11-30：CallScreen 四态重做，玻璃控件与音频路由/群网格抽到 CallScreenControls.kt（451 → 336 纯搬移+纯删行），上限同步收紧（两份 map 一起改）。
        // 2026-12-14：显式 PiP 入口复用 CallPictureInPicture.kt（336 → 322 纯搬移+删行），上限同步收紧（两份 map 一起改）。
        "com/maodouchat/ui/screen/call/CallScreen.kt" to 322,
        // 2026-11-01：AccountIsolationPolicy 迁入 :core:session 时 SecureSessionManager +2 行 import（450 → 452）挤进前 20——按判据纳管，上限=实测行数（两份 map 一起改）。
        // 2026-12-08：登出清理 AI 收件箱勾选（+1 行 clearForUser 调用），同文件净删 1 行保持 451。
        // 2026-12-14（P1-NOTIF-04）：拆除逻辑抽到 SessionPurgeTeardown（451 → 423 纯搬移+删行），上限同步收紧（两份 map 一起改）。
        "com/maodouchat/security/SecureSessionManager.kt" to 423,
        // G164b：掉出前 20 仍留表，只许降。
        "com/maodouchat/crypto/SignalProtocol.kt" to 419,
        // 2026-11-07：群玩法策略簇迁入 :core:model 后 GroupPlayClassicPolicy（700）/
        // GroupPlayClassicDelegates（605）/ GroupPlayPolicy（600）离场，VoicePlayer（422）/
        // ContactsCreateAndScroll（435）滑进前 20——按判据纳入监管（两份 map 一起加；
        // 与之并列 435 行的 CallViewModel 早已在表内）。
        "com/maodouchat/util/VoicePlayer.kt" to 422,
        // 2026-11-30：CallScreen 缩小（451 → 336）后 MessagingV2Outbox（422）挤进前 20——按判据纳管，
        // 上限=实测行数（两份 map 一起改）。
        "com/maodouchat/messaging/v2/MessagingV2Outbox.kt" to 422,
                // 2026-11-30：Mochi 封装迁移（291 → 298）+ 新建群/新建频道弹窗抽出 ContactsCreateDialogs（298 → 87，纯搬移），上限同步收紧（两份 map 一起改）。
    )

    @Test
    fun `client hotspot files may not grow`() {
        val grown = mutableListOf<String>()
        frozenHotspotLineCaps.forEach { (relativePath, cap) ->
            val file = File(appMain, relativePath)
            assertTrue("热点文件必须存在：$relativePath") { file.isFile }
            val lines = file.readLines().size
            if (lines > cap) grown += "$relativePath: $lines 行 > 上限 $cap 行"
        }
        assertEquals(emptyList(), grown, "热点文件变大了——先拆再改，别往债里加码")
    }

    @Test
    fun `hotspot line caps only ever shrink`() {
        // 反向棘轮：如果有人**调大**了上限来放行更大的文件，这里会红。
        // 上限只能往下调（收紧），往上调必须是真的先删了代码。
        //
        // 注意：下面这份 map 是本文件里 frozenHotspotLineCaps 的**副本**，只用于
        // 「两份相等」这条弱断言（见下方 G165 的说明——真正的外部基线是与 git HEAD 比）。
        // 改上限时要**两处一起改**，否则这条会红而 G165 那条不红，容易误判。
        val currentCaps = mapOf(
            // 2026-10-17：删闲置 import（1017 → 1014 纯删行），上限同步收紧（两份 map 一起改）。
            // 2026-10-17：翻译语言选项簇抽出 ChatDetailTranslationOptions（1014 → 987 纯搬移），上限同步收紧（两份 map 一起改）。
            // 2026-10-17：入口三弹窗抽出 ChatDetailRouteEntryDialogs（987 → 953 纯搬移），上限同步收紧（两份 map 一起改）。
            // 2026-10-17：新设备风控提示弹窗调用点抽出 ChatDetailDeviceRiskDialog（953 → 942 纯搬移），上限同步收紧（两份 map 一起改）。
            // 2026-10-17：聊天锁门控分支抽出 ChatDetailChatLockGate（942 → 932 纯搬移），上限同步收紧（两份 map 一起改）。
            // 2026-10-17：壁纸纹理层抽出 ChatDetailBackgroundLayers、加载占位抽出 ChatDetailLockPendingIndicator（932 → 901 纯搬移），上限同步收紧（两份 map 一起改）。
            // 2026-10-17：密聊门禁副作用簇（2FA 门禁 / 设备核验 / 新设备风控）抽出 ChatDetailSecretGateEffects（901 → 843 纯搬移），上限同步收紧（两份 map 一起改）。
            // 2026-10-18：rebase 合入 #830 后，4 组副作用簇（信息/导航/截屏防护）抽出 3 个同包文件（843 → 705 纯搬移），上限同步收紧（两份 map 一起改）。
        // 2026-10-18：3 组副作用簇（密聊生命周期/滚动与加载/消息到达）抽出 3 个同包文件（705 → 639 纯搬移），上限同步收紧（两份 map 一起改）。
        // 2026-10-18：2 组剩余副作用簇（会话加密占用 LaunchedEffect+ON_RESUME、密聊/PIN 锁 FLAG_SECURE）抽出 2 个同包文件（639 → 560 纯搬移），上限同步收紧（两份 map 一起改）。
            // 2026-10-18：AI-surface 降级 LaunchedEffect 抽出 ChatDetailAiSurfaceEffects（560 → 555 纯搬移），上限同步收紧（两份 map 一起改）。
            // 2026-10-18：搜索派生量簇抽出 ChatDetailSearchDerived（555 → 534 纯搬移），上限同步收紧（两份 map 一起改）。
        // 2026-10-18：消息列表派生量簇 + 外观派生量抽出（534 → 506 纯搬移），上限同步收紧（两份 map 一起改）。
        // 2026-10-18：门禁派生量簇 + 粒子启动器抽出（506 → 488 纯搬移），上限同步收紧（两份 map 一起改）。
        // 2026-10-18：文案标签簇 + 头部状态派生抽出 ChatDetailMessageLabels（488 → 461 纯搬移），上限同步收紧（两份 map 一起改）。
        // 2026-10-18：AI 入口可见性派生 + 密聊水印 payload 抽出 ChatDetailAiSurfaceVisibility/ChatDetailSecretPagePayload（461 → 450 纯搬移），上限同步收紧（两份 map 一起改）。
                // 2026-10-18：scaffold 装配派生量（snackbar 宿主 + liquid 背景 remember）
        // 抽出 ChatDetailSnackbarHost/ChatDetailBackdropDerived，另删 8 个闲置 import
        // （450 → 435 纯搬移+纯删行），上限同步收紧（两份 map 一起改）。
        // 2026-10-18：5 个裸 remember 下沉为 remember* 接线（snackbar 宿主 + 粒子/气泡边界/禁言 tick/发送待确认 4 持有类，435 → 434 纯搬移+纯删行），上限同步收紧（两份 map 一起改）。
        // 2026-10-18：3 个裸 remember 下沉为 remember* 接线（消息操作弹层 + 密聊门禁 + AI 结果 3 持有类，434 → 433 纯搬移+纯删行），上限同步收紧（两份 map 一起改）。
        // 2026-10-18：Route 内联发信人名字解析提为顶层 resolveChatDetailSenderName（进 ChatDetailScreenHelpers，3 调用点显式传参，另删 1 闲置 Message import，433 → 421 纯搬移+纯删行），上限同步收紧（两份 map 一起改）。
        // 2026-10-18：Route 零散持有量收敛到唯一使用点（configuration/headerStatus/secretPagePayload/particleLauncher 4 个单使用点内联，413 → 408 纯内联无行为改动），上限同步收紧（两份 map 一起改）。
        // 2026-10-18：路由组装层抽出 ChatDetailGateScreen（门禁路由）/ ChatDetailContentPane（主内容组装）
        //（408 → 262 纯搬移+14 随迁闲置 import），上限同步收紧（两份 map 一起改）。
        "com/maodouchat/ui/screen/chatdetail/ChatDetailRoute.kt" to 262,
            // G389：B4 本地 AI 聚合 4 个 LaunchedEffect 抽出 ChatDetailAiResultEffects（1077 → 1026），上限同步收紧（两份 map 一起改）。
            // G386：ChatMessageStatusObservationController（1206 → 1124），上限同步收紧（两份 map 一起改）。
            // G387：ChatMessageLoadingController + ChatSessionCipherController（1124 → 873），上限同步收紧（两份 map 一起改）。
            // G388：ChatOutgoingHydrationController + ChatGroupCallController +
            // ChatSessionTeardownController（873 → 677），上限同步收紧（两份 map 一起改）。
            // 薄委托收尾：mergeMessages 转发删除 + cleanupAttachmentForMessage 搬入
            // ChatDetailFileTransferController（677 → 656）。
            // 2026-10-17：删闲置 import（654 → 649 纯删行），上限同步收紧（两份 map 一起改）。
            "com/maodouchat/ui/screen/chatdetail/ChatDetailViewModel.kt" to 625,
            // G388：三控制器的装配 lambda 落进 ChatDetailDeps（845 → 898），挤进前 20——
            // 按实测值纳入监管（两份 map 一起加）。
            // 2026-10-16：删 50 个闲置 import（898 → 894 → 844 纯删行），上限同步收紧（两份 map 一起改）。
            // 2026-11-08：mergeMessageVersions 迁入 :core:model，ChatDetailDeps 加一行 import（809 → 810，纯接线），上限按实测同步上调（两份 map 一起改）。
            // 2026-11-08：消息变更簇迁入 :core:model，ChatDetailDeps 加一行 MessageTerminalStore import（810 → 811，纯接线），上限按实测同步上调（两份 map 一起改）。
            // 2026-11-08：群生命周期端口与 AI 记账状态迁入 :core:model，ChatDetailDeps 加两行 import（811 → 813，纯接线），上限按实测同步上调（两份 map 一起改）。
        // 2026-11-10：发送出口门面簇迁入 :domain:messaging，ChatDetailDeps 加一行 import、精简类 KDoc（813 → 807 纯删行），上限同步收紧（两份 map 一起改）。
        // 2026-11-11：发送流水线控制器迁入 :domain:messaging，ChatDetailDeps 接线 +8、纯格式并行 -9（807 → 806），上限同步收紧（两份 map 一起改）。
            // 2026-11-12：群通话入口迁入 :domain:conversation，ChatDetailDeps 接线 +3、纯格式并行 -4（806 → 805），上限同步收紧（两份 map 一起改）。
            // 2026-11-12：群修订事件处理迁入 :domain:messaging，ChatDetailDeps 接线 +5、纯格式并行 -6（805 → 804），上限同步收紧（两份 map 一起改）。
            // 2026-11-12：语音播放回执与 AI 操作两控制器迁入 :domain:messaging，ChatDetailDeps 接线 +37、纯格式并行 -42（804 → 799），上限同步收紧（两份 map 一起改）。
                // 2026-11-12：消息观察一族迁入 :domain:conversation，ChatDetailDeps 接线 +8（799 → 807，main 侧格式压缩已含本轮 -14），上限同步收紧（两份 map 一起改）。
            // 2026-11-12：消息加载/状态观察两控制器迁入 :domain:messaging，ChatDetailDeps 接线 +23、与 main 侧格式压缩重叠后净 +21（807 → 828），上限同步收紧（两份 map 一起改）。
            // 2026-11-12：会话收尾控制器迁入 :domain:messaging，ChatDetailDeps 接线净 -3、另 +1 import（828 → 826），上限同步收紧（两份 map 一起改）。
            // 2026-11-12：聊天导出控制器迁入 :domain:messaging，ChatDetailDeps 接线 +11、另 +2 import、4 处纯格式压缩对冲 -15（826 → 824），上限同步收紧（两份 map 一起改）。
            // 2026-11-12：附件传输控制器迁入 :domain:messaging，ChatDetailDeps 接线 +12、另 +1 import、两处纯格式压缩对冲 -14（824 → 823），上限同步收紧（两份 map 一起改）。
            // 2026-11-12：实时控制器迁入 :domain:messaging（重建于最新 main），ChatDetailDeps 接线 +14、另 +4 import（含补 UserNetworkRepository）、4 处纯格式压缩对冲 -15（823 → 826），上限同步收紧（两份 map 一起改）。
            // 2026-12-05：ChatDetailDeps 7 处原始 AppDatabase 句柄收口，826 → 821（两份 map 一起改）。
            "com/maodouchat/ui/screen/chatdetail/ChatDetailDeps.kt" to 821,
        // U02 延伸：ContactSubScreens 收口后（887 → 860）跌出「前 20」窗口，
        // ChatDetailAiDialogs2 首次进入窗口——按实测值纳入监管（先纳管，后续再拆）。
        // 本轮：摘要/画像/周报/分类簇搬出 ChatDetailAiSummaryDialogs（882 → 293，纯搬移；
        // 另修 CI：拆分时两段 import 头被直接拼接，合并去重 318 → 293），上限同步收紧。
        // 2026-10-17：删闲置 import（265 → 264 纯删行），上限同步收紧（两份 map 一起改）。
        "com/maodouchat/ui/screen/chatdetail/ChatDetailAiDialogs2.kt" to 264,
            // 2026-10-16：删 18 个闲置 import（333 → 315 纯删行），上限同步收紧（两份 map 一起改）。
            "com/maodouchat/ui/screen/chatdetail/ChatDetailAiGeneration.kt" to 312,
                "com/maodouchat/ui/screen/settings/SettingsAccountSecurity.kt" to 58,
            // 2026-11-30：MD3 换血新增 GlassPrimitives 进入前 20——按实测值纳管（两份 map 一起加）。
            "com/maodouchat/ui/theme/GlassPrimitives.kt" to 226,
            // 2026-10-17：删闲置 import（324 → 323 纯删行），上限同步收紧（两份 map 一起改）。
            "com/maodouchat/ui/screen/settings/SettingsGeneral.kt" to 256,
            // 2026-10-17：群编辑/邀请二维码两个纯委托抽出 GroupDetailScreenDelegates（671 → 655 纯搬移），上限同步收紧（两份 map 一起改）。
            // 2026-10-18：成员/审计/候选三条搜索过滤派生链抽出 GroupDetailSearchDerived（655 → 597 纯搬移+单使用点内联），上限同步收紧（两份 map 一起改）。
        // 2026-10-18：对话框/搜索/展开 16 交互状态抽出 GroupDetailInteractionState（含 LaunchedEffect 清理块）+ 总览区/页签区两个内联 lambda 抽出 GroupDetailOverview/GroupDetailTabs（597 → 499 纯搬移），上限同步收紧（两份 map 一起改）。
            // 2026-10-18：7 个对话框接线块抽出 GroupDetailDialogHost + 顶栏内联 lambda 抽出 GroupDetailTopBar（499 → 367 纯搬移+16 闲置 import），上限同步收紧（两份 map 一起改）。
            // 2026-10-18：GroupDetailScreen 拆小（499 → 367）后 DeveloperBotsScreen（495）挤进前 20——按实测值纳入监管（先纳管，后续再拆；新条目无历史基线，G165 自动跳过）。
            // 2026-12-14（P1-SEC-03）：敏感 token 复制改走 SensitiveClipboard，顺带删 LocalClipboardManager/AnnotatedString import（494 → 492）。
            "com/maodouchat/ui/screen/settings/DeveloperBotsScreen.kt" to 492,
            "com/maodouchat/ui/screen/chatdetail/GroupDetailScreen.kt" to 362,
            // 通话 VM 瘦身第二批：出站信令发送簇纯搬移到同包 CallSignalingSender（1500 → 1449）。
            // 通话 VM 瘦身第三批：群组通话网格状态簇（成员连接状态/超时重连/确定性 mesh 建边）纯搬移到
            // 同包 CallGroupMesh（1449 → 1346，调用点改走 groupMesh）。
            // 通话 VM 瘦身第四批：ICE 恢复簇纯搬移到同包 CallIceRecovery（1346 → 1285）。
            // 通话 VM 瘦身第五批：振铃超时簇纯搬移到同包 CallRingingTimeout（1285 → 1260）。
            // 通话 VM 瘦身第六批：群 job 双 map（邀请超时/重连）收进 CallGroupMesh 内部（1260 → 1253）。
            // 通话 VM 瘦身第七批：前台服务起停簇 → 同包 CallForegroundServiceController、
            // 挂断信令发送簇 → 同包 CallHangUpSender（1253 → 1191）。
            // 通话 VM 瘦身第八批：通话建立簇 → 同包 CallOutgoingCallController（呼出 1:1 + 群发起）
            // + CallIncomingCallController（来电准备/接听/拒接）+ CallWebRtcSetupController
            //（manager 创建/可靠性回调），VM 留同签名委托（1191 → 863）。
            // 通话 VM 瘦身第九批：入站信令簇 → 同包 CallSignalingIngressController（863 → 530，纯搬移）。
            // 通话 VM 瘦身第十二批：媒体簇 → 同包 CallMediaController（463 → 461，
            // VM 留同签名公开委托）。
            // 通话 VM 瘦身第十四批（收官）：文案委托直连 + foregroundService 懒加载
            //（437 → 435，VM 只剩接线与公开 intent 委托）。
            // 通话 VM 瘦身第十五批：会话/生命周期/前台服务三簇 → :domain:calls
            //（435 → 432，接线改走端口 + 纯格式压缩对冲）。
            // 通话 VM 瘦身第十六批：群组网格状态簇 → :domain:calls（432 → 442）。
            "com/maodouchat/ui/screen/call/CallViewModel.kt" to 441,
                    // 2026-10-19：LikersDialog 抽出同包 ExploreLikersDialog（590 → 532 纯搬移），上限同步收紧（两份 map 一起改）。
                // 2026-12-01：Mochi 封装迁移（392 → 411）+ 三处空态抽成 ExploreFeedEmptyStates（411 → 383，纯搬移），上限同步收紧（两份 map 一起改）。
"com/maodouchat/ui/screen/explore/ExploreFeedScreen.kt" to 381,
        // G126：以下七个文件此前**没有任何行数门禁**（其中 ChatDetailMiscDialogs.kt 是
            // G108 我自己拆出来的——拆完不纳管，等于给新热点留了门）。纳入后 app 内
            // 1100+ 行源文件全部在监。
            // 2026-10-17：渲染器 attach/detach 一族（7 函数）抽出 WebRTCRendererController（1247 → 1192，纯搬移），上限同步收紧（两份 map 一起改）。
            "com/maodouchat/webrtc/WebRTCManager.kt" to 1190,
            // G390：连接统计采样簇（WebRTCConnectionStatsSnapshot + WebRTCConnectionStatsCollector）抽出（1416 → 1309，纯搬移），上限同步收紧（两份 map 一起改）。
            // 2026-10-14：WebRTCException 纯搬入 WebRTCModels.kt（1249 → 1247，纯搬移），上限同步收紧（两份 map 一起改）。
            // 本轮：模型簇（CallState/CallType/GroupPeerConnectionState/CallIceServer）抽出 WebRTCModels.kt（1309 → 1249，纯搬移），上限同步收紧（两份 map 一起改）。
                    // 2026-11-30：Mochi 封装迁移（297 → 319）+ ON_RESUME 刷新簇与多选操作条抽出 ChatListScreenRefresh/ChatListBatchActions（319 → 282，纯搬移），上限同步收紧（两份 map 一起改）。
        "com/maodouchat/ui/screen/chatlist/ChatListScreen.kt" to 282,
            "com/maodouchat/ui/screen/settings/SettingsViewModel.kt" to 291,
                // 2026-10-16：explore+contacts 闲置 import 清理（ExploreFeedScreen 638 → 590、ContactsListScreen 666 → 645），两处上限同步收紧。
                // 2026-10-19：尾部 8 个对话框簇抽出同包 ContactsDialogs（645 → 474 纯搬移），上限同步收紧。
                "com/maodouchat/ui/screen/contacts/ContactsListScreen.kt" to 343,
                // 2026-11-11：会话列表加载与未接来电动作簇迁入 :domain:conversation，ChatListViewModel
                // 只改接线与 import（423 → 466）挤进前 20——按判据纳管，上限=实测行数（两份 map 一起改）。
                // 2026-11-11：设置开关簇迁入 :domain:conversation，接线改动 + 4 处纯格式折行对冲（466 → 465），上限同步收紧（两份 map 一起改）。
                // 2026-11-11：会话列表预览簇迁入 :domain:conversation，工厂接线 + 3 处纯格式折行对冲（465 → 455），上限同步收紧（两份 map 一起改）。
                "com/maodouchat/ui/screen/chatlist/ChatListViewModel.kt" to 455,
            // 2026-10-14：MdBlock 密封簇纯搬入 MarkdownMessageModels.kt（162 → 152）；2026-10-16：删 8 个闲置 import（152 → 144）。
            // 2026-12-07：围栏代码块渲染抽出 MarkdownCodeBlock（144 → 131 纯搬移），上限同步收紧（两份 map 一起改）。
                "com/maodouchat/ui/component/MarkdownMessage.kt" to 131,
        // G172：vendored 的 Compose 图标文件（androidx 包，非本项目代码）；
        // 补上它之后「app 内 1100+ 行源文件全部在监」才真正成立。
        "androidx/compose/material/icons/outlined/ExtendedOutlinedIcons.kt" to 2678,
        // 本轮：GroupPlayPolicy 拆小（858 → 601）后 ExtendedFilledIcons（652）
        // 被挤进前 20——纳管（vendored 图标文件，纯登记上限）。
        "androidx/compose/material/icons/filled/ExtendedFilledIcons.kt" to 652,
        // G163b：阈值下探到 1000 后补入的 5 个（此前在 1000–1100 盲带里）
        // 通话泡瘦身第一批：链接预览簇 → LinkPreviewBubble、富文本簇 → RichTextBubble
        // （1050 → 749，纯搬移；死 import 同步清理），上限同步收紧（两份 map 一起改）。
        // 2026-10-17：辅助声明族 → TextBubbleHelpers（resolveBubbleShape/
        // ReplyTargetBar/RoleBadge 纯搬移；删 2 个闲置 import），上限同步收紧。
        // 2026-12-15（P1-UI-05）：静态浅色常量改主题色，删 2 行 import（473 → 471）。
        "com/maodouchat/ui/component/TextMessageBubble.kt" to 414,
        // 本轮：分类内容簇搬出 MediaCenterCategoryContent（1048 → 377，纯搬移；
        // 另修 CI：同上，两段 import 头拼接，合并去重 417 → 377），上限同步收紧。
        "com/maodouchat/ui/screen/chatdetail/MediaCenterScreen.kt" to 277,
        // 2026-10-08：文件/语音/位置/链接列表簇（+ 搜索高亮/字节/日期/打开链接助手）搬出同包
        // 2026-10-08：媒体中心内容区按专题拆分（网格→MediaCenterContentGrid、
        // 图片预览→MediaCenterImageViewer；openLocalContent 随网格迁移，仍 internal；
        // 513 → 345，纯搬移），上限同步收紧（两份 map 一起改）。
        "com/maodouchat/ui/screen/chatdetail/MediaCenterCategoryContent.kt" to 299,
        // 2026-10-10：AppLinkRouter 按域拆簇，parseLegacyCenterDeeplink 搬到簇文件后
        // 该文件新增一行 import（479 → 480，纯接线；不是堆逻辑），上限按实测同步上调
        // （两份 map 一起改）。
        // 2026-10-17：resolvedNotificationChatId/iconForType 抽出 NotificationCenterIconUtils.kt
        // （480 → 420，纯搬移；18 个随迁 import 在母文件变闲置一并删除），上限同步收紧（两份 map 一起改）。
        // 2026-10-17：行簇抽出 NotificationCenterRows.kt（420 → 283，纯搬移；
        // 12 个随迁 import 在母文件变闲置一并删除），上限同步收紧（两份 map 一起改）。
        // 2026-10-17：通知中心对话框簇（清空确认/清会话通知/长按操作菜单）抽出
        // NotificationCenterDialogs.kt（283 → 201，纯搬移；AlertDialog/TextButton/Toast/
        // LocalContext/SuppressLint 随迁后在母文件变闲置一并删除），上限同步收紧（两份 map 一起改）。
                // 2026-11-30：Mochi 封装迁移（192 → 202）+ 顶栏抽出 NotificationCenterTopBar（202 → 169，纯搬移），上限同步收紧（两份 map 一起改）。
        "com/maodouchat/ui/screen/chatlist/NotificationCenterScreen.kt" to 169,
        // G164b：随 #454/#456 两轮合并后实测 671 行（740→671），上限同步收紧。
                // 2026-10-19：尾部两对话框抽出同包 ExplorePostDetailDialogs（671 → 621，状态走参数+回调），上限同步收紧（两份 map 一起改）。
                // 2026-10-19：评论行抽出同包 PostDetailCommentRow（621 → 488，状态走参数+回调），上限同步收紧（两份 map 一起改）。
                // 2026-10-19：头部搜索筛选簇 + 尾部对话框簇抽出同包 ExploreFeedHeader/ExploreFeedDialogs（532 → 421，状态走参数+回调），上限同步收紧（两份 map 一起改）。
                // 2026-12-01：Mochi 封装迁移（472 → 474）+ 评论操作弹层宿主抽成 ExplorePostDetailDialogHost（474 → 454，纯搬移），上限同步收紧（两份 map 一起改）。
        // 2026-12-01：动态详情 Online 归位作者信息列（454 → 441），上限同步收紧（两份 map 一起改）。
        "com/maodouchat/ui/screen/explore/ExplorePostDetailScreen.kt" to 393,
        // 2026-10-08：评论簇（打开/关闭/发送/加载更多/点赞/删除/编辑/举报/复制 +
        // 评论框字段三助手）抽出同包 ExploreCommentController（1010 → 702，纯搬移；
        // Orchestrator 留同签名委托），上限同步收紧（两份 map 一起改）。
        // 2026-10-10：按主题拆出 4 个簇文件（ExploreFeedCluster/ExploreComposerCluster/
        // ExplorePostActionsCluster/ExplorePostDetailCluster，702 → 113 纯搬移；
        // 共享状态与 helper 提为 internal，同包扩展函数），上限同步收紧（两份 map 一起改）。
        // 拆小后 SenderKeyRetryManager（593）滑进前 20——按实测值纳入监管（先纳管，后续再拆）。
        // 本轮：SenderKeyRetryManager 按簇拆出分发引擎/任务队列/模型 3 文件
        // （593 → 320，纯搬移；调用点改走 distributor/taskQueue 委托），上限同步收紧（两份 map 一起改）。
        // 拆小后 ChatDetailMessageActionsSheet（523）滑进前 20——按实测值纳入监管（两份 map 一起加）。
        "com/maodouchat/ui/screen/explore/ExploreOrchestrator.kt" to 114,
        // 2026-11-21：SenderKeyRetryTaskQueue 纯决策迁入 :domain:messaging（320 → 318：接线 +2 import、删模板 KDoc 4 行），上限同步收紧（两份 map 一起改）。
        // 2026-12-14（P1-SEC-02）：redistributeNow 复用 sessionActive 单行校验（318 → 316），上限同步收紧（两份 map 一起改）。
        "com/maodouchat/crypto/SenderKeyRetryManager.kt" to 316,
        // 2026-10-19：长按操作弹层按主题拆出复制/分享、AI 入口、消息管理三簇文件（523 → 176 纯搬移），上限同步收紧（两份 map 一起改）。
        "com/maodouchat/ui/screen/chatdetail/ChatDetailMessageActionsSheet.kt" to 146,
        // 拆小后 MediaVoiceBubble（473）滑进前 20——按实测值纳入监管（两份 map 一起加；新条目无历史基线，G165 自动跳过）。
        // 2026-12-15（P1-UI-05）：静态浅色常量改主题色，删 2 行 import（459 → 457）。
        "com/maodouchat/ui/component/MediaVoiceBubble.kt" to 429,
        // 2026-12-14：气泡连发分组/状态行接线后 ChatMessageRow（415 → 430）挤进前 20——
        // 按实测值纳管（两份 map 一起加；新条目无历史基线，G165 自动跳过）。
        "com/maodouchat/ui/screen/chatdetail/ChatMessageRow.kt" to 329,
        // 拆小后 MainActivity（497）滑进前 20——按实测值纳入监管（两份 map 一起加）。
        // 2026-12-14：PiP 路由判定与参数构建抽到 CallPictureInPicture.kt（497 → 486 纯搬移+删行），上限同步收紧（两份 map 一起改）。
        "com/maodouchat/MainActivity.kt" to 486,
        "com/maodouchat/ui/screen/chatdetail/GroupDetailViewModel.kt" to 262,
        // 2026-10-08：AI 任务行组件簇（筛选条/任务行/元信息/空状态 + 日历助手）搬出同包
        // AiTaskRowCluster（807 → 580，纯搬移；AiTaskFilter 提为 internal；openTaskInCalendar 提为 internal，删文件尾悬空 @Composable），
        // 2026-10-08：状态簇（AiTasksUiState + AiTaskFilter）→ AiTasksUiState.kt、ViewModel 簇 → AiTasksViewModel.kt，
        // 界面簇留守（AiTasksScreen + AiTaskSummary），580 → 303，纯搬移；上限同步收紧（两份 map 一起改）。
        // 第 20 轮：打开待办页只清托盘（不再取消未来作业），LaunchedEffect 收缩 2 行，303 → 301，上限同步收紧（两份 map 一起改）。
        "com/maodouchat/ui/screen/chatdetail/AiTasksScreen.kt" to 301,
        // 2026-10-17：highlightedText 抽出 GlobalSearchHighlight.kt（483 → 475，纯搬移；
        // 2 个随迁 import 在母文件变闲置一并删除），上限同步收紧（两份 map 一起改）。
        // 2026-10-17：节簇抽出 GlobalSearchSections.kt（475 → 353，纯搬移；
        // 12 个随迁 import 在母文件变闲置一并删除），上限同步收紧（两份 map 一起改）。
                // 2026-11-30：Mochi 封装迁移（351 → 361）+ AI 授权弹窗抽出 GlobalSearchAiConsentDialog（361 → 346，纯搬移），上限同步收紧（两份 map 一起改）。
        "com/maodouchat/ui/screen/chatlist/GlobalSearchScreen.kt" to 346,
        // G164b：Top-20 排名门禁纳入的 8 个
        // 2026-10-17：WebSocketTransport 整对象抽出同包 WebSocketTransport.kt
        // （770 → 100 纯搬移；新文件 675 行进前 20，按判据纳管），上限同步收紧（两份 map 一起改）。
        // 2026-11-28：1008 关闭原因分类策略迁入 :core:realtime 的 WebSocketCloseReasonPolicy，
        // 675 → 653 纯搬移，上限同步收紧（两份 map 一起改）。
        "com/maodouchat/network/WebSocketClient.kt" to 100,
        "com/maodouchat/network/WebSocketTransport.kt" to 651,
        // Markdown 瘦身第一批：行内扫描器 → MarkdownInlineParser（块级解析留守 MarkdownParser）
        // 拆分后挤进前 20 的文件：按判据纳管，上限=实测行数。
        "com/maodouchat/ui/component/MarkdownInlineParser.kt" to 834,
        // 输入栏杂项瘦身第二批：AI 条（AiOperationStatusBar/AiDraftStreamBar）→
        // ChatDetailAiComposerBars（录音/语音留守 ComposerExtras，425 → 195），上限同步收紧（两份 map 一起改）。
        "com/maodouchat/ui/screen/chatdetail/ChatDetailComposerExtras.kt" to 183,
        // 2026-10-08：贴纸簇（stickerPackLabel/PressScaleGlyphItem/StickerPackChip）搬出同包
        // ChatDetailStickerChips（545 → 466，纯搬移），上限同步收紧（两份 map 一起改）。
        // 2026-10-08：输入栏对话框簇按专题拆分（计时/日程/消息动作 → 同包
        // TimingDialogs/ScheduleDialogs/MessageDialogs；ReactionPickerRow 留守 Dialogs，
        // 466 → 72，纯搬移），上限同步收紧（两份 map 一起改）。
        "com/maodouchat/ui/screen/chatdetail/ChatDetailComposerDialogs.kt" to 72,
        // Motion 瘦身：过渡簇（rememberMotionPulse + 全部 MotionSettings.*Enter/Exit/Scale
        // 扩展）搬出同包 MotionTransitions.kt（939 → 200，纯搬移；新文件 750 行进前 20，按判据纳管），
        // 上限同步收紧（两份 map 一起改）。
        "com/maodouchat/ui/theme/Motion.kt" to 200,
        // 本轮：93 个 MotionSettings 过渡扩展按主题拆出同包 6 个簇文件（列表/聊天/弹窗/AI/设置/
        // 安全，750 → 42，纯搬移；新文件均 <652 未进前 20，top-20 构成不变，不纳管），
        // 上限同步收紧（两份 map 一起改）。
        "com/maodouchat/ui/theme/MotionTransitions.kt" to 34,
        // 2026-12-15：设置页改 LazyColumn + 吸顶分组，对话框/分组/搜索/列表主体分别抽到
        // SettingsScreenDialogs/SettingsScreenSections/SettingsScreenCatalogSections/SettingsHomeList
        // （330 → 181 纯搬移），上限同步收紧（两份 map 一起改）。
        "com/maodouchat/ui/screen/settings/SettingsScreen.kt" to 183,
        // 2026-12-15：设置页拆出的吸顶分组与列表主体两个新文件进入行数前 20——按实测值纳管
        // （两份 map 一起加；新条目无历史基线，G165 自动跳过）。
        "com/maodouchat/ui/screen/settings/SettingsScreenSections.kt" to 321,
        "com/maodouchat/ui/screen/settings/SettingsHomeList.kt" to 306,
        "com/maodouchat/ui/screen/settings/SettingsProfileCluster.kt" to 316,
        "com/maodouchat/ui/theme/MaodouDesign.kt" to 424,
        // 2026-10-10：ApiEndpointClients 按领域拆出 7 个簇文件（692 → 139 纯搬移；
        // 新文件最大 199 行未进前 20，不纳管），上限同步收紧（两份 map 一起改）。
        "com/maodouchat/network/api/ApiEndpointClients.kt" to 138,
        // 2026-10-17：尾部对话框簇抽出 AccountSecurityDialogs（868 → 737 纯搬移），上限同步收紧（两份 map 一起改）。
        // 2026-10-19：应用锁分区抽出 AccountSecurityAppLockSection、B2 密聊安全分区抽出
        // AccountSecuritySecretSection（737 → 346 纯搬移+14 闲置 import；appLockEnabled 留母文件走参数；
        // 新文件 234/252 行未进前 20，不纳管），上限同步收紧（两份 map 一起改）。
        // 2026-10-19：修 lint（LocalContextGetResourceValueCall 注解随分区代码迁入新文件；
        // 母文件残留的注解+import 删掉），346 → 344，上限同步收紧。
        // 2026-12-14（P1-SEC-03）：下线重复 TOTP 弹窗入口（247 → 232）。
        "com/maodouchat/ui/screen/settings/SettingsAccountSecurityScreen.kt" to 232,
        // TextMessageBubble 拆分后挤进前 20 的文件：按判据纳管，上限=实测行数。
        // 2026-10-17：chatlist 时间格式化簇/搜索建议助手抽出（纯搬移；ChatListComponents 472 → 421），
        // 2026-10-17：BottomNavBar/ArchiveSuggestionsCard 抽出两个同包新文件（纯搬移；421 → 274），
        // 上限同步收紧（两份 map 一起改）。
        // 2026-12-05：会话行 11/15 内边距与 16dp 头像间距收进 MaodouDesign（删 3 个字面量+1 个 import，251 → 250），上限同步收紧。
        "com/maodouchat/ui/screen/chatlist/ChatListComponents.kt" to 239,
        // #454/#456 合并后 ExplorePostDetailScreen（740→671）跌出前 20，
        // MaodouchatApp（700）首次进入窗口——按实测值纳入监管（先纳管，后续再拆）。
        // 2026-11-07：Message 迁入 :core:model，FQN 归一化为裸名 +1 行 import
        // （700 → 701，纯接线），上限按实测同步上调（两份 map 一起改）。
        // 2026-11-08：会话作用域事件模型迁入 :core:model（SessionScopedEvent / IncomingCallWake / OpenMissedCallsRequest / OpenContactsRequest / AttachmentFinalizedEvent 搬出，701 → 684，纯搬移），上限按实测同步收紧（两份 map 一起改）。
        "com/maodouchat/MaodouchatApp.kt" to 661,
        // 2026-10-08：GlobalSearchScreen 拆小（991→483）后它挤进前 20——按实测值纳入监管
        // （先纳管，后续再拆；新条目无历史基线，G165 自动跳过）。
        "com/maodouchat/data/local/DatabaseMigrations.kt" to 80,
        // 2026-10-08：SettingsScreen 拆小（936→398）后 SettingsAiPrivacy 挤进前 20——按实测值纳入监管
        // （先纳管，后续再拆；新条目无历史基线，G165 自动跳过）。
        // 2026-10-17：删闲置 import（665 → 663 纯删行），上限同步收紧（两份 map 一起改）。
        "com/maodouchat/ui/screen/settings/SettingsAiPrivacy.kt" to 647,
        // 2026-10-10：ApiEndpointClients（692→139）与 DatabaseMigrations（719→80）拆小后
        // MaodouAgentScreen（618）挤进前 20 纳管；本轮按主题拆出 5 个簇文件
        // （TopBar/引导页/消息气泡簇/审批卡/输入条，618 → 124 纯搬移；新文件均未进前 20，
        // 滑入前 20 的 GroupPlayClassicDelegates（605）早已纳管），上限同步收紧。
        // 2026-10-16：BallState 提顶层加 1 行 import、删模板 KDoc 4 行（124 → 121），上限同步收紧（两处）。
        // 2026-12-08：收件箱接线下沉到 AgentContentPane、错误横幅抽 AgentErrorBanner（109 → 96），上限同步收紧（两处）。
        // 2026-12-08（第 19 轮）：「查看待办」回调复用 closingInboxFirst 组合子，关面板+跳转压成 2 行（96 → 94），上限同步收紧（两处）。
        "com/maodouchat/ui/screen/ai/MaodouAgentScreen.kt" to 76,
        // 2026-12-14：合入 P0-08 账号门禁，单轮执行器与账号守卫分别抽出后 438 → 409，上限同步收紧（两份 map 一起改）。
        "com/maodouchat/ai/agent/MaodouAgentService.kt" to 409,
        // 2026-10-19：SettingsAccountSecurityScreen 拆小（737 → 346）掉出前 20，
        // ApiService（461 行）被挤进前 20——按判据纳管，上限=实测行数（两份 map 一起改）。
        "com/maodouchat/network/ApiService.kt" to 459,
        // 2026-10-19：本轮 feed 头部搜索筛选簇 + 尾部对话框簇抽出（ExploreFeedScreen 532 → 421）后
        // CallScreen（451 行）被挤进前 20——按判据纳管，上限=实测行数（两份 map 一起改）。
        // 2026-12-14：显式 PiP 入口复用 CallPictureInPicture.kt（336 → 322 纯搬移+删行），上限同步收紧（两份 map 一起改）。
        "com/maodouchat/ui/screen/call/CallScreen.kt" to 322,
        // 2026-11-01：AccountIsolationPolicy 迁入 :core:session 时 SecureSessionManager +2 行 import（450 → 452）挤进前 20——按判据纳管，上限=实测行数（两份 map 一起改）。
        // 2026-12-08：登出清理 AI 收件箱勾选（+1 行 clearForUser 调用），同文件净删 1 行保持 451。
        // 2026-12-14（P1-NOTIF-04）：拆除逻辑抽到 SessionPurgeTeardown（451 → 423 纯搬移+删行），上限同步收紧（两份 map 一起改）。
        "com/maodouchat/security/SecureSessionManager.kt" to 423,
        // G164b：掉出前 20 仍留表，只许降。
        "com/maodouchat/crypto/SignalProtocol.kt" to 419,
        // 2026-11-07：群玩法策略簇迁入 :core:model 后 GroupPlayClassicPolicy（700）/
        // GroupPlayClassicDelegates（605）/ GroupPlayPolicy（600）离场，VoicePlayer（422）/
        // ContactsCreateAndScroll（435）滑进前 20——按判据纳入监管（两份 map 一起加；
        // 与之并列 435 行的 CallViewModel 早已在表内）。
        "com/maodouchat/util/VoicePlayer.kt" to 422,
        // 2026-11-30：CallScreen 缩小（451 → 336）后 MessagingV2Outbox（422）挤进前 20——按判据纳管，
        // 上限=实测行数（两份 map 一起改）。
        "com/maodouchat/messaging/v2/MessagingV2Outbox.kt" to 422,
                // 2026-11-30：Mochi 封装迁移（291 → 298）+ 新建群/新建频道弹窗抽出 ContactsCreateDialogs（298 → 87，纯搬移），上限同步收紧（两份 map 一起改）。
                )
        assertEquals(currentCaps, frozenHotspotLineCaps, "热点文件上限被改动了——收紧可以，放宽不行")
    }

    /**
     * G214b：**余量必须为零**——棘轮只防「长大」，不防「悄悄松动」。
     *
     * 原判据是 `lines > cap` 就红。于是**把文件拆小之后上限不会自动收紧**：
     * 拆掉 40 行、上限仍是旧值，测试照样绿，而那 40 行余量从此可以被人
     * 无声地加回来——「只许降不许升」在现实里退化成了「不许升，但可以偷偷回到原点」。
     *
     * 这条断言把语义补成「上限必须恒等于实测行数」：
     * 任何收缩都必须**在同一个提交里**同步收紧上限，否则这里红。
     */
    @Test
    fun `hotspot caps have zero slack`() {
        val slack = mutableListOf<String>()
        frozenHotspotLineCaps.forEach { (relativePath, cap) ->
            val file = File(appMain, relativePath)
            assertTrue("热点文件必须存在：$relativePath") { file.isFile }
            val lines = file.readLines().size
            if (lines != cap) {
                slack += "$relativePath: 实测 $lines 行 ≠ 上限 $cap 行（余量 ${cap - lines}）"
            }
        }
        assertEquals(
            emptyList(), slack,
            "热点文件的上限与实测不一致——拆小了就顺手把上限收紧，别留余量",
        )
    }

    /**
     * G164b：**覆盖性**检查——按行数排名前 [MONITORED_TOP_N] 的源文件必须全部已有上限。
     *
     * 这里的判据从「超过 N 行」换成了「排名前 N」，**换掉了那个要人工反复调的阈值**：
     * G172 定 1100、G163b 下探到 1000，每次下调都有一批新文件落进盲带——
     * 那是无限回归，因为阈值本身没有天然停点。
     *
     * 换成排名后语义变成「最大的那些文件必须全部有上限」：
     * - 某文件被拆小、掉出前 20 → 它的上限仍在表里（依然只许降），不需要动门禁；
     * - 某文件长大、挤进前 20 → **自动**要求纳管，不需要任何人想起「调阈值」这件事。
     */
    @Test
    fun `the largest app source files are all under a frozen cap`() {
        val bySize = ktFilesUnder(appMain)
            .map { it.relativeTo(appMain).path.replace('\\', '/') to it.readLines().size }
            .sortedByDescending { it.second }
            .take(MONITORED_TOP_N)
        val unmonitored = bySize.map { it.first }.filterNot { it in frozenHotspotLineCaps }
        assertEquals(
            emptyList<String>(),
            unmonitored,
            "这些文件已进行数前 $MONITORED_TOP_N 名却没有纳管——先拆，或至少加进行数上限表",
        )
    }

    /**
     * G165：真正的外部基线棘轮。
     *
     * 上面那条 `hotspot line caps only ever shrink` 只比较**同一文件里**的两份 mapOf，
     * 把两处一起改大它们依然相等——G164 的负控制证明了它抓不到「故意放宽」。
     *
     * 这里改成与 **git HEAD 里的上一版**解析结果比较：任何跨提交的放宽都会红。
     * 收紧自由（拆分后往下调是该鼓励的），放宽必须是真的先删了代码。
     *
     * 降级策略：git 不可用 / 本文件未被跟踪（如首次提交前）时**跳过**而非误报。
     */
    @Test
    fun `hotspot line caps may not grow across commits`() {
        val previous = previousCapsFromGitHead() ?: run {
            println("SKIP hotspot line caps may not grow across commits：拿不到 git HEAD 基线")
            return
        }
        val grown = mutableListOf<String>()
        frozenHotspotLineCaps.forEach { (path, cap) ->
            val before = previous[path] ?: return@forEach // 新纳入监管的文件，无基线可比
            if (cap > before) grown += "$path: 上限 $before -> $cap（放宽了 ${cap - before} 行）"
        }
        assertEquals(emptyList(), grown, "热点上限被放宽了——只能收紧；要放宽必须先真的删掉代码")
    }

    /**
     * 从 git HEAD 读上一版 ClientArchitectureTest.kt，解析出 frozenHotspotLineCaps。
     * 任何失败都返回 null（调用方据此跳过，而不是误报）。
     */
    private fun previousCapsFromGitHead(): Map<String, Int>? = runCatching {
        val rel = "app/src/test/java/com/maodouchat/ClientArchitectureTest.kt"
        val pb = ProcessBuilder("git", "show", "HEAD:$rel")
            .directory(repoRoot)
            .redirectErrorStream(true)
        val out = pb.start().inputStream.bufferedReader().readText()
        if (out.isBlank() || out.startsWith("fatal:")) return null
        val start = out.indexOf("private val frozenHotspotLineCaps")
        if (start < 0) return null
        val blk = out.substring(start, out.indexOf(')', out.indexOf("mapOf(", start)))
        val pattern = Regex(""""([^"]+)"\s*to\s*(\d+)""")
        pattern.findAll(blk)
            .associate { it.groupValues[1] to it.groupValues[2].toInt() }
            .takeIf { it.isNotEmpty() }
    }.getOrNull()

    // ─── 2e2. core 模块的采纳状态（不是目标状态） ───

    /**
     * 每个 core 模块**今天**有没有被生产代码用到——把「未采纳」变成一条会红的断言，
     * 而不是一句写在文档里的话。
     *
     * 为什么要这条：`settings.gradle.kts` 里列着 9 个 core 模块，但其中三个
     * （util/serialization/network）**零生产引用**，只被 `:core:testing` 的
     * testImplementation 引用。审计把这类「声明了却没用的架构」列为问题——
     * 当时处理的是 8 个连源码都没有的空壳（已删）；这三个有真实内容且带契约测试，
     * 删了等于把已设计好的边界和那份契约一起丢掉，所以选择**登记**：
     * 状态写在这里，改它就等于改架构决定，测试会逼着改的人一起更新文档。
     *
     * 判据是「零 / 非零」，不是精确条数——精确条数会让每次正常使用都红，
     * 那样的门禁只会被绕过。实测条数（G332 当时）：crypto 44、realtime 23、model 5，
     * 其余三个 0；session 自本轮起被生产代码采纳（SessionContext 迁入）。重新测量：
     * `for m in util serialization network session realtime model crypto; do
     *    grep -rn "com\.maodouchat\.core\.$m" app/src core domain server/src | grep -v "^core/$m/";
     *  done`
     */
    private val coreModulesWithZeroProductionUse: Set<String> = setOf(
        "util",
        "serialization",
    )

    @Test
    fun `core modules are either adopted by production code or explicitly registered as not yet`() {
        val coreDir = File(repoRoot, "core")
        // `testing` 不在判据内：它不是「给生产代码用的契约」，而是**契约的测试模块**，
        // 消费者是 CI 的测试任务（`gradlew :core:testing:test`），零生产引用是它的正常状态。
        val modules = coreDir.listFiles { f: File -> f.isDirectory }
            ?.map { it.name }
            ?.filterNot { it == "testing" }
            ?.sorted()
            ?: error("找不到 core/ 目录")
        val scanRoots = listOf("app/src", "core", "domain", "server/src").map { File(repoRoot, it) }
        val nowUnused = mutableListOf<String>()
        val nowUsed = mutableListOf<String>()
        modules.forEach { m ->
            val marker = "com.maodouchat.core.$m"
            val hits = scanRoots.filter { it.exists() }.sumOf { root ->
                ktFilesUnder(root)
                    .filterNot { it.path.contains("/core/$m/") }
                    .count { it.readText().contains(marker) }
            }
            if (hits == 0) nowUnused += m else nowUsed += m
        }

        val newlyUnused = nowUnused.filterNot { it in coreModulesWithZeroProductionUse }
        assertEquals(
            emptyList(),
            newlyUnused,
            "有 core 模块**变得**没人用了——要么把它删掉（连同契约测试），要么在" +
                "coreModulesWithZeroProductionUse 里登记并说明为什么留着。实际=$newlyUnused",
        )
        val newlyUsed = coreModulesWithZeroProductionUse.filter { it in nowUsed }
        assertEquals(
            emptyList(),
            newlyUsed,
            "有 core 模块**开始被生产代码采纳**（好事）——请把它从" +
                "coreModulesWithZeroProductionUse 删掉，并把它的采纳方式写进 settings.gradle.kts 的模块清单。" +
                "实际=$newlyUsed",
        )
    }

    // ─── 2f. 整屏目的地必须消费系统栏 inset（G333） ───

    /**
     * 每个导航目的地最外层那个 Screen/Route/Pane，必须自己处理系统栏 inset。
     *
     * 为什么要这条：`MainActivity` 调了 `enableEdgeToEdge()`，所以**每个整屏页面都得自己
     * 消费状态栏/手势条 inset**；靠父级 `Scaffold` 兜底是不成立的（导航宿主不给 inset）。
     * 实测踩到过：`AccountSecurityScreen` 的根布局只有 `verticalScroll + imePadding`，
     * 真机上首屏内容直接画在状态栏底下（「Devices, E2EE…」被时钟盖住）——**单元测试与
     * 语义测试都发现不了**，因为它们不渲染系统栏。
     *
     * 判据：文件里出现 `Scaffold(` / `TopAppBar(` / `statusBarsPadding` / `safeDrawingPadding` /
     * `windowInsetsPadding` / `WindowInsets` 之一即算处理过（Material3 的 `TopAppBar` 自带
     * 状态栏 inset，所以「有顶栏」也是一种正确处理）。
     *
     * 例外只登记**间接**目的地（判据只解析一层：目的地里若只是转发给另一个 Screen，
     * 真正渲染的那个 Screen 在别处处理 inset）。目前两条，都逐字查过被转发的那个：
     * `ChatDetailListPaneRoute` → `AdaptiveLayout`（两栏时列表页/详情页各自带顶栏），
     * `IncomingCallRoute` → `IncomingCallScreen` → `CallScreen.kt`（那里有 `statusBarsPadding`）。
     * 这条**不是**风格偏好——它对应的是一次真机可见的 bug。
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

    // ─── 3. GroupPlayPolicy 不得有同名重复文件 ───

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

    // ─── 4. 反假绿：门禁本身必须真的在扫东西 ───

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
    // ─── 5. Composable 不得直接抓 app 单例的 database（G71） ───

    /**
     * `ui/` 下直接抓 `MaodouchatApp.database` 的文件（Composable 内落库的典型形态）。
     *
     * `ChatDetailRoute.kt` 的「单个超长 composable」是客户端最贵的债之一。
     * 实测该文件里有 **4 处** `(appContext as MaodouchatApp).database`——全在 `LaunchedEffect` 里、
     * 也都包了 `withContext(Dispatchers.IO)`，所以**不会崩**；但它们是「UI 层直接拿数据库」的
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
     * G328c：这份名单**不再是空的**——因为判据修好了之后，实测发现它此前在说谎。
     * 旧判据是两条字面量 `contains("as com.maodouchat.MaodouchatApp).database")` 与
     * `contains("MaodouchatApp.database")`，当场就漏掉一个真实违规（当时
     * `ContactsViewModel.kt` 写的是 `(application as MaodouchatApp).database.userDao()`——
     * 非全限定转型 + 括号，两条字面量都不匹配；该文件现已还债离场）。
     * 换成两条正则后，ui/ 下实测有 9 个文件仍在从 app 容器取 `database` 造 DAO/Repository。
     *
     * 这 9 个是**真实的待还债**，不是豁免：它们要经 B02「依赖注入装配」改成构造器注入。
     * 棘轮只许降（下面的反向断言会强制：修好一个就必须从名单里删掉）。
     */
    private val frozenUiAppDatabaseGrabbers: List<String> = listOf(
        // 2026-09-28：ChatListPorts 整体迁出 ui（com/maodouchat/chatlist/ChatListPorts.kt，
        // 装配块随迁）——最后一名还债离场，名单 1 → 0（空名单 + 反向断言：新增即红）。
    )

    /**
     * G328c：判据从两条**字面量**换成正则。
     *
     * 形态 1：静态/伴随对象取用 `MaodouchatApp.database`。
     * 形态 2：两步形态——文件里既有 `as [com.maodouchat.]MaodouchatApp` 转型、又出现
     * `.database` 成员访问（`val app = application as MaodouchatApp` 之后 `app.database`，
     * 单看一行抓不到，而这正是那 9 个文件里的主要写法）。
     *
     * 形态 2 偏宽：理论上「为了别的原因转型 + 别处用到别的 .database」会误报。这是有意的取舍——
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
                // G168b：必须剥注释——否则「我们不抓单例」这类 KDoc 会把文件计成违规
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

    // ─── 6. while(true) 必须包在 LaunchedEffect 里且带 delay（G71） ───

    /**
     * 热点文件里的裸 `while (true)` 是主线程死循环的经典形态。
     *
     * `ChatDetailRoute.kt`「内含 while(true) 每 60s 写库」是已知的 UI 内落库样本。实测只有一处，
     * 且它**合规**：包在 `LaunchedEffect` 里、循环体第一件事就是 `delay(10 * 60 * 1000L)`。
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
            // 先用花配平算出「每一行是否处于 LaunchedEffect 块内」——只看上方最近的一次出现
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
                // (a) 含**挂起**点（delay / awaitPointerEvent / awaitFirstDown / receive 等）——
                //     否则协程取消不生效，UI 卡死；
                // (b) 含 `break` / `return` —— CAS 重试循环（`_uiState.compareAndSet(...)` 直到成功）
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
        // LaunchedEffect + delay 原样保留——门禁跟着搬，不放空炮。
        val route = File(appMain, "com/maodouchat/ui/screen/chatdetail/ChatDetailSecretChatEffects.kt")
        assertTrue("ChatDetailSecretChatEffects.kt 必须存在") { route.isFile }
        // G168b：剥注释——否则注释掉的 `while (true)` 会让这条自检「假通过」
        val text = stripComments(route.readText())
        assertTrue("该文件应当含 LaunchedEffect（否则上面的循环契约是空转）") {
            text.contains("LaunchedEffect")
        }
        assertTrue("该文件应当含 while (true)（已知的那处 UI 内落库）") {
            text.contains("while (true)")
        }
    }

    // ─── 4. UI 直连持久层的逐文件命中棘轮（G156b 从死门禁移植） ───

    /**
     * 直接摸持久层/全局单例的符号（G156b 从 `ClientHotspotRatchetTest` 移植）。
     *
     * **移植的原因**：那个门禁 3 条用例**全是红的**（基线冻结在 G63 的 5048/3131/2298，
     * 而热点早被拆到 3538/3102/2209；两个持久化基线还引用着已删除的
     * `SettingsSubScreens.kt` / `SettingsSubViewModels.kt`），而且它自己的 KDoc 承认
     * **CI 从不调用 `:core:testing:test`**——即这个门禁从来没有任何一次真正拦住过什么。
     *
     * **修掉的一处度量错误**：原门禁直接 `text.contains(symbol)` 数原始文本。
     * G184–G192 抽 dialog 时我给每个新文件写了同一条 KDoc「**拆解约束**：不抓任何全局单例、
     * 不读数据库、不 import `MaodouchatApp`」——**这句话本身含有 `MaodouchatApp`**。
     * 于是_raw_ 计数从「17 文件 / 84 处」虚增到「65 文件 / 129 处」：
     * 48 个文件纯粹因为「声明自己不碰单例」而被计成违规。
     * 现在改成在 [stripComments] 之后的源码上计数——真实值是
     * **20 文件 / 83 处**（`@Composable` 口径），与原门禁开工时基本持平。
     * ChatDetailRoute 状态收口第二十批把 Route 的最后 2 处（ON_RESUME 里的
     * `activeChatOpenedAtMs` 读写）挪进 crypto 包的 `SessionCipherOccupancy` 后，
     * 真实值变为 **19 文件 / 81 处**——`ChatDetailRoute.kt` 彻底退出两份预算。
     */
    private val directPersistenceSymbols = listOf("database.", "secretChatDao", "MaodouchatApp")

    /**
     * 判据的模式版本：`database.` 只认**应用库访问**——`android.database.ContentObserver`
     * 这类框架 import 不是直连持久层。实测（2026-09-27）ui/ 下只有 `theme/Motion.kt` 的
     * ContentObserver import 命中过这个误报；改成负向断言后它归零，条目随之删除。
     * 其余两个符号仍按子串计（`secretChatDao`/`MaodouchatApp` 不存在同形的框架前缀）。
     */
    private val directPersistencePatterns = listOf(
        Regex("""(?<!android\.)\bdatabase\."""),
        Regex(Regex.escape("secretChatDao")),
        Regex(Regex.escape("MaodouchatApp")),
        // 2026-12-05：补上第三条静默通道——`AppDatabase.getInstance(context)` 与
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
     * G182d：**stripComments 自己的负控制，固化成常驻测试**。
     *
     * 源码文本门禁约定的第 2 条写着「剥注释本身要过负控制」，但此前它只是文档里的一句话——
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

    // G182d：三个定界符一律用拼接构造，源文本里不出现字面实例（这条门禁自己也受管辖）
    private val slashStar = "/" + "*"
    private val starSlash = "*" + "/"
    private val slashSlash = "/" + "/"

    /**
     * 抽出「紧邻 @Test 函数的 KDoc」的 (行号, 正文)。正文不含首尾定界符。
     *
     * 开口必须**位于行首**（前面只有空白）才算 KDoc——写在代码字符串里的同名片段不算。
     *
     * G182d 踩过两次，都是字面量拼错的：
     * (a) 一版把开口当成「两个斜线星拼接」，真值是四字符的斜线星加斜线星；
     *     而 KDoc 开口是斜线星星（三字符）——indexOf 与正则自然都匹配不上，
     *     门禁空转，被下面的防空转断言抓住；
     * (b) 更讽刺的是，本想把 (a) 写进这段 KDoc 说明，结果写的时候贴了那两个符号的
     *     字面实例，其中星斜线**真的把这段 KDoc 提前结束**，报 Unclosed comment。
     *     这正是这条门禁要防的事——所以按同一约定，这里只用文字。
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
     * G182d：**任何 @Test 函数的 KDoc 里不得出现注释定界符的字面实例**。
     *
     * 这是源码文本门禁约定第 3 条的固化。
     *
     * 实测（G182d）：Kotlin 的块注释是**可嵌套**的，所以 KDoc 里出现斜线星会**再开一层**
     * 注释，出现星斜线会提前结束——两者都会**编译失败**，由编译器强制，
     * 测试门禁抓不到（我试过，两次都是 compileDebugUnitTestKotlin FAILED）。
     * 因此这条门禁真正能守的只有**双斜线**：它能编译通过，却会污染任何
     * 「按出现次数判罚」的粗粒度门禁——G156b 正是这么虚增 55% 的。
     *
     * 按同一约定，文中提这三个符号时用文字（斜线星 / 星斜线 / 双斜线）或拼接。
     * **本文件自己也在这条规则管辖之内**：上面这段 KDoc 和下面的常量都靠字符串
     * 拼接构造，源文本里没有任何字面实例——所以不需要给门禁自己开豁免口。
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
    // G328c：`ChatDetailViewModel` 36 -> 35——附件传输族（10 个方法）抽到
    // `ChatDetailFileTransferController` 时，VM 里的 1 处直连持久层命中随之消失。
    // 新控制器本身 0 命中（它只经 messageRepo / intentController 干活，
    // 且刻意不接收 app 单例——两个仓库动作以 lambda 注入）。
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
        // 19 → 0：共享 `app` 属性删除——ChatDetailDeps 的 18 处 `host.app.*`
        // 改走非 ui 的访问口（ChatDetailAccess / ChatDetailDataAccess /
        // SecretChatCapabilities / NotificationCenterAccess / GroupDetailAccess /
        // SignalProtocolAccess），AI 扩展只拿 Context 的改走 `getApplication()`，
        // 条目删除。
        // 2026-09-28：ChatDetailDeps 的 17 处 app.database 直连全部改走非 ui 的
        // chatdetail/ChatDetailDataAccess（DAI/仓库/传输源/可见性写回），条目删除；
        // 仅剩 LoginViewModel 是「会话拥有者」性质（建会话）；ChatDetailViewModel 的共享 app 属性已删除。
        // 群详情 VM 收口：`import MaodouchatApp` + `application as MaodouchatApp` 删除——
        // 实时分发器走 AppRuntime.realtimeDispatcherOrNull（非 app 实例 → 不订阅）、
        // userRepository 走 AppRepositories.users（同一 UserDao）、密聊能力走
        // SecretChatCapabilities.forChat（#109 同款）、群消息协调器装配 +
        // groupMembershipStore 收进非 ui 的 com.maodouchat.group.GroupDetailAccess，
        // 2 → 0，条目删除。
        // 通讯录收口：ContactsRepository 3 → 0（条目删除），ContactsViewModel 10 → 3
        //（剩余 3 处是 `import MaodouchatApp` + 通知中心静态发射 + `as?` 取实时事件分发器，
        // 均非持久层直连）。
        // 通讯录收口续：3 处全部迁出——静态发射走 NotificationCenterAccess.repository、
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
     * 它抓的是「UI 层直接取原始库句柄」——两种写法里既没有 `database.` 也没有应用类名，
     * 所以 `database.` / `secretChatDao` / `MaodouchatApp` 三条老正则一个都看不见：
     *   1. `AppDatabase.getInstance(application).userDao()`（MyQrCodeViewModel 旧写法）
     *   2. 刻意改名的 `appDatabase` 属性（ChatDetailDeps 旧写法，7 处句柄）
     *
     * 这条自检固定住「新判据确实命中原文本」，同时确认剥注释后不误报「我们不取 AppDatabase」
     * 这类 KDoc 声明——否则门禁会重演 G156b 那种注释虚增。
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

    // ─── 5. 全仓库测试态势（G157b） ───

    /**
     * 当前**有测试源文件**的模块（G157b 实测：21 个模块里只有这 5 个）。
     *
     * 冻结它有两个作用：
     * - 新建模块却没写测试 → 逼人确认「这个模块该不该有测试」是个决定，不是默认没有；
     * - 删掉某个模块的测试 → 必须同步改这里，让「测试在消失」至少有一次显式确认。
     */
    private val modulesWithTests: Set<String> = setOf(
        "core/crypto",
        // G328c：core/model、core/network、core/serialization、core/util 此前**零测试**
        // （审计点名的「零覆盖模块」）。本轮给四个冻结契约各补了一组契约测试
        // （共 22 例：空值拒绝、id 格式与唯一性、Json 严格/前向兼容之别、
        // NetworkResult 不吞错误信息），故这份名单从 5 个变成 9 个。
        "core/model",
        "core/network",
        "core/realtime",
        "core/serialization",
        "core/session",
        "core/testing",
        "core/util",
        "domain/messaging",
        "domain/conversation",
        "domain/contacts",
        "domain/groups",
        // #1674：新建 :domain:calls 并随迁首个测试（CallLogPolicyTest），
        // 有测试的模块集合刻意 +1。
        "domain/calls",
        // Maodouchat_Matrix phase one: new :feature:matrix module with its own
        // protocol tests (HttpMatrixApiTest + opt-in live homeserver test).
        "feature/matrix",
    )

    @Test
    fun `the set of modules that own tests only changes deliberately`() {
        val actual = listOf("core", "domain", "feature")
            .map { File(repoRoot, it) }
            .filter { it.isDirectory }
            .flatMap { root ->
                root.walkTopDown()
                    .filter { it.isDirectory && it.name == "test" }
                    .filter { testDir -> testDir.walkTopDown().any { it.isFile && it.extension == "kt" } }
                    // src/test 的上级是 src，再上一级才是模块目录
                    .map { testDir ->
                        testDir.parentFile.parentFile.toRelativeString(repoRoot).replace('\\', '/')
                    }
                    .toList()
            }
            .toSortedSet()
        assertEquals(
            modulesWithTests.sorted(),
            actual.toList(),
            "有测试源文件的模块集合变了。新增模块若没有测试，请确认这是有意的；" +
                "删掉测试则同步改小 modulesWithTests。",
        )
    }

    @Test
    fun `the orphan gate module still owns a real test`() {
        val coreTesting = File(repoRoot, "core/testing/src/test")
        assertTrue(coreTesting.isDirectory, "core/testing/src/test 不存在")
        // 必须剥注释：否则把 `// @ArchTest` 注释掉也算「还有测试」——
        // 这正是 G156b（持久化计数）、G155b（文档追溯门禁）踩过的同一个坑的第三次。
        val texts = ktFilesUnder(coreTesting).map { stripComments(it.readText()) }
        assertTrue(texts.isNotEmpty(), "core/testing/src/test 下没有任何 .kt——孤儿模块的测试被删光了")
        // 注意：ArchUnit 规则用的是 @ArchTest（挂在 val 上），不是 @Test。
        // 只认 @Test 会把这个模块唯一的测试误判成空壳。
        assertTrue(
            texts.any { it.contains("@Test") || it.contains("@ArchTest") },
            "core/testing/src/test 下没有任何 @Test/@ArchTest——又一个不会被 CI 调用的空壳门禁",
        )
    }

    /**
     * G158b：[stripComments] 的自检——「源码文本判决第一步必须剥注释」这一工程约定的「可执行」部分。
     *
     * 为什么要单测它：本项目四套源码文本门禁里有三套都因为「不剥注释」而误判过
     * （G155b/G156b/G157b）。`stripComments` 现在是这些门禁的共同地基，
     * 它一旦被改坏，**所有依赖它的门禁会一起静默通过**——那比没有门禁更糟。
     */
    @Test
    fun `stripComments really strips comments and never eats string literals`() {
        val fixture = """
            val a = "MaodouchatApp"      // 字符串字面量里的符号必须保留
            // val b = MaodouchatApp     ← 行注释里的必须消失
            /* val c = MaodouchatApp */  ← 块注释里的必须消失
            val d = MaodouchatApp        ← 真实代码里的必须保留
            val e = "http://x/*.y"       ← 字符串里的双斜线不是注释
        """.trimIndent()

        val code = stripComments(fixture)

        // 真实代码与字符串字面量各保留一处
        assertEquals(2, Regex("MaodouchatApp").findAll(code).count(), "字符串字面量与真实代码里的符号都应保留")
        // 注释里的两处必须消失
        assertFalse(code.contains("val b ="), "行注释没被剥掉")
        assertFalse(code.contains("val c ="), "块注释没被剥掉")
        // 字符串字面量里的双斜线 / 星 不能触发注释
        assertTrue(code.contains("http://x/*.y"), "字符串字面量被误剥")
        // 注释本体必须消失。注意不能 blanket 断言「不含 斜线星」——
        // fixture 的字符串字面量里故意放了 `http://x/*.y`，那是**代码**，必须保留。
        // （第一版就在这里写错： blanket 断言把自己 fixture 里的合法内容判成残留。）
        // 上面两条已足以证明注释被剥掉。不要在加第三条「注释正文也消失」——
        // fixture 第三行 `*/ ← 块注释里的必须消失` 里，`*/` 之后的部分**是代码**，
        // 解析器保留它是正确的（我第一版就这么误判了一次）。
        assertFalse(code.contains("// val b"), "行注释残留")
        assertFalse(code.contains("/* val c"), "块注释残留")
    }

    /**
     * G169b：同一构建内 `stripComments` 的多份拷贝必须**文本一致**。
     *
     * 它是拷贝-粘贴出来的助手函数，已经有 4 份、漂成过 3 个变体
     * （`MessagingInvariantTraceabilityTest` 里 `var i` 声明在 `var state` 之前）。
     * 漂移目前只是美观问题，但真正危险的是将来有人「优化」其中一份
     * ——比如动了字符串状态的处理——于是四套门禁对同一段代码给出**不同判决**，
     * 而没有任何东西会报警。
     *
     * `server/` 是独立 Gradle 构建，跨构建无法共享实现，所以 server 侧有它自己
     * 的一条等价门禁；**两侧之间靠人工同步**——改任一份都要改另一份。
     */
    /**
     * G182g：**「哪套门禁受管辖」必须与事实一致**。
     *
     * 该约定开头原本写「本项目有四套读源码文本下结论的门禁」，把
     * `core/testing/ArchitectureTest` 也列进去了。**实测（G182g）它是 ArchUnit 的
     * `@AnalyzeClasses`，读的是编译后的字节码，不是源码文本**——注释在字节码里
     * 根本不存在，所以它对那三条规则天然免疫。
     *
     * 真正受管辖的是 **3 套**：
     *   1. `app/src/test/.../ClientArchitectureTest.kt`
     *   2. `server/src/test/.../architecture/ServerArchitectureTest.kt`
     *   3. `server/src/test/.../messaging/MessagingInvariantTraceabilityTest.kt`
     *
     * 这条测试冻结这个集合：**将来新增第四套源码文本门禁时必须同步更新这个集合**，
     * 否则这里红——避免「以为有四套、实际五套」那种文档与事实漂移。
     *
     * 注意：这是**枚举而非特征识别**。用特征（比如「含 stripComments」）自动发现
     * 新门禁听起来更美，但不含 stripComments 的门禁恰是违反第 1 条的——
     * 特征识别会系统性地漏掉最该抓的那些。宁可穷举 + 冻结。
     */
    @Test
    fun `the source-text gate inventory is pinned`() {
        val expected = setOf(
            "app/src/test/java/com/maodouchat/ClientArchitectureTest.kt",
            "app/src/test/java/com/maodouchat/regression/GlassCapsuleDeadCodeTest.kt",
            "server/src/test/kotlin/com/maodouchat/server/architecture/ServerArchitectureTest.kt",
            "server/src/test/kotlin/com/maodouchat/server/messaging/MessagingInvariantTraceabilityTest.kt",
            // 第五份拷贝，本身不是门禁（G167b/G216b 的零引用棘轮），但受 copy-consistency 管辖
            "app/src/test/java/com/maodouchat/util/GroupPlayPolicyTest.kt",
        )
        val actual = mutableSetOf<String>()
        // app 侧与 server 侧分两个根扫——server/ 是独立 Gradle 构建
        for (root in listOf(File(repoRoot, "app/src/test"), File(repoRoot, "server/src/test"))) {
            if (!root.isDirectory) continue
            root.walkTopDown()
                .filter { it.isFile && it.extension == "kt" && it.readText().contains("private fun stripComments(") }
                .forEach { actual.add(it.relativeTo(repoRoot).path.replace('\\', '/')) }
        }
        // 冻结的是「所有带 stripComments 的文件」而不只是那三套门禁：
        // GroupPlayPolicyTest 里也有第五份拷贝（G167b/G216b 的零引用棘轮复用它），
        // 它自己不是门禁，但那份拷贝同样受 copy-consistency 管辖
        // （app 侧的同一测试扫整个 app/src/test）。
        // 所以这里冻住完整的 4 个文件——将来无论新增门禁还是新增复用方，
        // 都必须同步更新本测试的 expected 清单。
        assertEquals(
            expected,
            actual,
            "带 stripComments 的文件集合变了。若新增了一套源码文本门禁或新的复用方，" +
                "请同步更新本测试的 expected 门禁清单。",
        )
        expected.forEach { path ->
            val f = File(repoRoot, path)
            assertTrue(f.isFile, "清单里的门禁不存在了：$path")
            assertTrue(
                f.readText().contains("readText()"),
                "$path 不读源码文本——它不该在管辖清单里",
            )
        }
    }

    @Test
    fun `every copy of stripComments in this build is textually identical`() {
        val copies = ktFilesUnder(File(repoRoot, "app/src/test"))
            .filter { it.readText().contains("private fun stripComments(") }
            .map { it.relativeTo(repoRoot).path.replace('\\', '/') to extractStripComments(it.readText()) }
            .toMap()
        assertTrue(copies.size >= 2, "app 侧应该至少有 2 份 stripComments，实际 ${copies.size} 份")
        val distinct = copies.values.distinct()
        assertEquals(
            1,
            distinct.size,
            "stripComments 的拷贝漂移了——它们必须逐字相同：" +
                copies.entries.joinToString("\n") { "${it.key}: ${if (it.value == distinct.first()) "相同" else "**不同**"}" },
        )
    }

    /** 从源文件里切出 `stripComments` 函数体（用于比对多份拷贝是否一致）。 */
    private fun extractStripComments(source: String): String {
        val start = source.indexOf("private fun stripComments(")
        assertTrue("文件里没有 stripComments") { start >= 0 }
        // 从函数签名的行首开始，到第一个单独一行的 `    }` 结束
        val lineStart = source.lastIndexOf('\n', start) + 1
        val end = source.indexOf("\n    }\n", start)
        assertTrue("找不到 stripComments 的结束") { end >= 0 }
        return source.substring(lineStart, end + 6).trim()
    }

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
