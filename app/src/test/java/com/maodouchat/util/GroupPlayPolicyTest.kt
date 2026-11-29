package com.maodouchat.util

import com.maodouchat.domain.groups.GroupPlayPolicy
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 群玩法消息 wire 格式 round-trip 测试：parse(format(x)) 必须还原原始语义。
 * round-trip 断裂 = 群玩法互操作 bug（对端无法解析展示），故全量覆盖。
 */
class GroupPlayPolicyTest {

    @Test
    fun `dice round trips value and sides`() {
        val content = GroupPlayPolicy.formatDiceMessage(value = 4, sides = 20, rollerName = "Alice")
        val parsed = GroupPlayPolicy.parseDice(content)
        assertEquals(20 to 4, parsed)
    }

    @Test
    fun `dice parse rejects non dice content`() {
        assertNull(GroupPlayPolicy.parseDice("just text"))
        assertNull(GroupPlayPolicy.parseDice(""))
    }

    @Test
    fun `rollDice stays within bounds`() {
        repeat(50) {
            val v = GroupPlayPolicy.rollDice(sides = 6)
            assertTrue(v in 1..6)
        }
        // 边界钳制：过小/过大面数被约束到 2..100
        repeat(20) {
            assertTrue(GroupPlayPolicy.rollDice(sides = 1) in 1..2)
            assertTrue(GroupPlayPolicy.rollDice(sides = 10_000) in 1..100)
        }
    }

    @Test
    fun `number bomb round trips max secret and label`() {
        val content = GroupPlayPolicy.formatNumberBomb(secret = 42, max = 100, hostLabel = "Host")
        val parsed = GroupPlayPolicy.parseNumberBomb(content)
        assertEquals(Triple(100, 42, "Host started number bomb (1-100)"), parsed)
    }

    @Test
    fun `lucky draw round trips picker and target`() {
        val content = GroupPlayPolicy.formatLuckyDraw("Host", "Bob")
        val parsed = GroupPlayPolicy.parseLuckyDraw(content)
        assertNotNull(parsed)
        assertTrue(parsed.first.contains("Host") || parsed.second.contains("Bob"))
    }

    @Test
    fun `rps round trips choice`() {
        listOf("rock", "paper", "scissors").forEach { choice ->
            val parsed = GroupPlayPolicy.parseRps(GroupPlayPolicy.formatRps(choice, "Alice"))
            assertEquals(choice, parsed)
        }
    }

    @Test
    fun `reaction race round trips token`() {
        val token = GroupPlayPolicy.randomRaceToken()
        val parsed = GroupPlayPolicy.parseReactionRace(GroupPlayPolicy.formatReactionRace(token, "Host"))
        assertNotNull(parsed)
        assertEquals(token, parsed?.first)
    }

    @Test
    fun `would you rather round trips both options`() {
        val parsed = GroupPlayPolicy.parseWouldYouRather(
            GroupPlayPolicy.formatWouldYouRather("coffee", "tea", "Host")
        )
        assertNotNull(parsed)
        assertEquals("coffee", parsed?.first)
        assertEquals("tea", parsed?.second)
    }

    @Test
    fun `emoji rain round trips emoji`() {
        val parsed = GroupPlayPolicy.parseEmojiRain(GroupPlayPolicy.formatEmojiRain("Host", "🎉"))
        assertNotNull(parsed)
        assertEquals("🎉", parsed?.first)
    }

    @Test
    fun `two truths one lie round trips all three statements`() {
        val parsed = GroupPlayPolicy.parseTwoTruthsOneLie(
            GroupPlayPolicy.formatTwoTruthsOneLie("t1", "t2", "lie", "Host")
        )
        assertEquals(listOf("t1", "t2", "lie"), parsed)
    }

    @Test
    fun `quiz round trips question answer and options`() {
        val parsed = GroupPlayPolicy.parseQuiz(
            GroupPlayPolicy.formatQuiz("Q?", "A", listOf("A", "B", "C"), "Host")
        )
        assertNotNull(parsed)
        assertEquals("Q?", parsed?.first)
        assertEquals("A", parsed?.second)
        assertEquals(listOf("A", "B", "C"), parsed?.third)
    }

    @Test
    fun `quiz options with separator chars survive escaping`() {
        // 选项含分隔符 ^ 与 | 时，esc/unesc 必须保证 round-trip 不断裂
        val tricky = listOf("opt^one", "opt|two", "plain")
        val parsed = GroupPlayPolicy.parseQuiz(
            GroupPlayPolicy.formatQuiz("Q?", "A", tricky, "Host")
        )
        assertEquals(tricky, parsed?.third)
    }

    @Test
    fun `spin story countdown round trip`() {
        assertEquals("result", GroupPlayPolicy.parseSpin(GroupPlayPolicy.formatSpin("result", "Host")))
        assertEquals("seed", GroupPlayPolicy.parseStory(GroupPlayPolicy.formatStory("seed", "Host")))
        assertEquals(30, GroupPlayPolicy.parseCountdown(GroupPlayPolicy.formatCountdown(30, "Host")))
    }

    @Test
    fun `parse helpers reject foreign prefixes`() {
        assertNull(GroupPlayPolicy.parseSpin("STORY:x|y"))
        assertNull(GroupPlayPolicy.parseStory("SPIN:x|y"))
        assertNull(GroupPlayPolicy.parseCountdown("not a countdown"))
    }

    @Test
    fun `bingo round trips board cells`() {
        val board = listOf("🍎", "🚀", "🎲", "🌟", "🍀", "🎯")
        val parsed = GroupPlayPolicy.parseBingo(GroupPlayPolicy.formatBingo(board, "Host"))
        assertEquals(board, parsed)
    }

    @Test
    fun `lottery round trips winner and pool with separator chars`() {
        // 奖池是用户输入，含 ^/| 时 round-trip 不得断裂（9.224 修复点）
        val pool = listOf("alice^1", "bob|2", "carol")
        val parsed = GroupPlayPolicy.parseLottery(GroupPlayPolicy.formatLottery(pool, "alice^1", "Host"))
        assertEquals("alice^1", parsed?.first)
        assertEquals(pool, parsed?.second)
    }

    @Test
    fun `hot seat round trips target`() {
        assertEquals("Bob", GroupPlayPolicy.parseHotSeat(GroupPlayPolicy.formatHotSeat("Bob", "Host")))
        // 空白目标回退为 someone
        assertEquals("someone", GroupPlayPolicy.parseHotSeat(GroupPlayPolicy.formatHotSeat("   ", "Host")))
    }

    /**
     * G167b：**零引用成员的棘轮**。
     *
     * G166b 实测：`GroupPlayPolicy` 有 542 个成员函数，其中 **297 个在全仓库
     * （1580 个 .kt，含 app/server/core/domain/feature 与测试）一个引用都没有**——
     * 每个名字只出现在自己的定义行上。已抽样核对过若干成员（转盘/抛硬币/宾果类），也确认了没有反射分发。
     *
     * 为什么冻结而不删：这些看起来像**内容路线图**（转盘、宾果、抛硬币、记忆配对……），
     * 删不删是产品决策，不是我能单方面替用户做的。但「有 297 个死成员」这个事实
     * 必须有个东西盯着，否则它只会在某次闲聊里被提到、然后被忘掉。
     *
     * 语义：
     * - 真去删死代码 → 数字下降 → 把 [UNREFERENCED_BASELINE] 改小（**这是鼓励的工作流**）；
     * - 新增一个没人调用的成员 → 数字上升 → 红（又往路线图里加东西，至少先睁眼看一眼）。
     */
    @Test
    fun `unreferenced members only shrink`() {
        val source = File(TEST_SOURCE_ROOT, "domain/groups/src/main/kotlin/com/maodouchat/domain/groups/GroupPlayPolicy.kt")
        assertTrue(source.isFile, "GroupPlayPolicy.kt 不存在：${source.path}")
        val policyText = stripComments(source.readText())
        val members = Regex("""^    (?:internal |private )?(?:suspend )?fun (\w+)\(""", RegexOption.MULTILINE)
            .findAll(policyText).map { it.groupValues[1] }.toList()
        // G188b：这条原本写死 > 400。删掉 161 个 random* 死成员后实测 381，撞在它上面——
        // 它是「扫描口径可能坏了」的 vacuity guard，本意不是拦死代码删除。
        // 改成与实测绑定的下限（当前实测 381，留 15% 余量）：真删死代码不再误红，
        // 而口径真坏（正则失配、文件被清空）仍然会红。
        assertTrue(members.size >= 320, "成员数异常少（${members.size}）——扫描口径可能坏了")

        // 源码文本门禁约定：判决第一步必须剥注释。
        // 第一版**没剥**，结果本用例自己的 KDoc 里举例提到的 `spinWheel` 被当成了
        // 「有人引用它」——死成员数因此少了 1，而且这个数还会随我改注释而变。
        val allSources = sourcesOutsideCluster()

        val unreferenced = members.filter { name ->
            // 族外出现次数为 0 才算零引用（族内的实现/委托不算引用，见 POLICY_CLUSTER_FILES）
            allSources.sumOf { Regex("""\b${Regex.escape(name)}\b""").findAll(it).count() } == 0
        }
        assertEquals(
            UNREFERENCED_BASELINE,
            unreferenced.size,
            "GroupPlayPolicy 的零引用成员数变了。变少是好事（真删了死代码）——" +
                "把 UNREFERENCED_BASELINE 改小；变多说明又加了没人调用的成员，先确认是否有意。\n" +
                "新增的零引用成员：${unreferenced.map { it }}",
        )
    }

    /**
     * 群玩法策略族：实现按模式归族后分散在几个文件里，「零引用」必须**把整个族当作声明面**。
     *
     * 为什么（G328c 实测）：拆分后 `formatHotPotato` 这类函数的实现搬到了
     * `GroupPlayClassicPolicy`，父对象只留同名委托。旧判定按「全仓出现次数 − 本文件里的定义行」
     * 算，于是**实现文件里的那一行**被当成了外部引用 —— 10 个真正的死成员一夜之间全部「复活」，
     * 这条棘轮再也测不出死代码。改成「族外引用为零才算死」后语义恢复原意，且对后续继续拆族也成立。
     */
    private val POLICY_CLUSTER_FILES = setOf(
        "GroupPlayPolicy.kt",
        // 本轮：委托墙按目标拆出的两个新对象，属同一声明族。
        "GroupPlayClassicDelegates.kt",
        "GroupPlayModeDelegates.kt",
        "GroupPlayClassicPolicy.kt",
        "GroupPlayModePolicy.kt",
        "GroupPlayClassicDuel.kt",
        "GroupPlayClassicQuiz.kt",
        // 本轮：文字游戏簇从 Quiz 抽出为独立对象，属同一声明族。
        "GroupPlayClassicWordGames.kt",
        "GroupPlayClassicParty.kt",
        "GroupPlayClassicSprint.kt",
        "GroupPlayModeMedia.kt",
        "GroupPlayModePrivacy.kt",
        "GroupPlayModeSystem.kt",
        "GroupPlaySealPolicy.kt",
        "GroupPlayFieldEscape.kt",
    )

    /** 族外源码（已剥注释）。 */
    private fun sourcesOutsideCluster(): List<String> =
        sequenceOf("app/src", "server/src", "core", "domain", "feature")
            .map { File(TEST_SOURCE_ROOT, it) }
            .filter { it.isDirectory }
            .flatMap { it.walkTopDown().filter { f -> f.isFile && f.extension == "kt" }.asSequence() }
            .filter { it.name !in POLICY_CLUSTER_FILES }
            .map { stripComments(it.readText()) }
            .toList()

    /** G216b：零引用的 `val`/`var` 声明（口径与 fun 那条完全一致）。 */
    private fun unreferencedVals(policyText: String, allSources: List<String>): List<String> {
        val vals = Regex("""^    (?:internal |private )?(?:const )?(?:val|var) (\w+)""", RegexOption.MULTILINE)
            .findAll(policyText).map { it.groupValues[1] }.toList()
        return vals.filter { name ->
            // G328c 修复：这里原本是两个**真实的退格字符**（U+0008）而不是 `\b`，
            // 正则因此谁都匹配不到 → 每个 val 都满足 `0 - 0 == 0` → 门禁把**全部** val
            // 报成「零引用」（基线 173 就是这么来的），实际上它什么也没测。
            // 现在按「族外零引用」判定，与 fun 那条同一口径。
            allSources.sumOf { Regex("""\b${Regex.escape(name)}\b""").findAll(it).count() } == 0
        }
    }

    /**
     * G216b：零引用 val/var 棘轮。
     *
     * 基线先填 0，**让门禁自己报出真实数**（G167b 的教训：基线不能手推）。
     * 首次运行会红并打印实际零引用集合，把那个数填进常量即完成冻结。
     */
    @Test
    fun `unreferenced vals only shrink`() {
        val source = File(TEST_SOURCE_ROOT, "domain/groups/src/main/kotlin/com/maodouchat/domain/groups/GroupPlayPolicy.kt")
        assertTrue(source.isFile, "GroupPlayPolicy.kt 不存在：${source.path}")
        val policyText = stripComments(source.readText())
        val allSources = sourcesOutsideCluster()

        val vals = Regex("""^    (?:internal |private )?(?:const )?(?:val|var) (\w+)""", RegexOption.MULTILINE)
            .findAll(policyText).map { it.groupValues[1] }.toList()
        assertTrue(vals.isNotEmpty(), "没扫到任何 val/var——扫描口径可能坏了")

        val dead = unreferencedVals(policyText, allSources)
        assertEquals(
            UNREFERENCED_VAL_BASELINE,
            dead.size,
            "GroupPlayPolicy 的零引用 val/var 数变了。这是新监管面（原先只扫 fun），" +
                "首次冻结请把实际数填进 UNREFERENCED_VAL_BASELINE。\n零引用：${dead.sorted()}"
        )
    }

    /** 剥掉行注释与块注释后的源码（字符串字面量里的双斜线 与 斜线星 不误剥）。 */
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
     * G223c：**(mode, hostLabel) 形状的 format/parse 往返一致性**。
     *
     * 实现前实测：这 88 对分两类——
     * - **71 对**形如 `esc(mode.trim().take(N))`，N 为 40（68 对）或 30（3 对），
     *   所以往返必须精确等于 `mode.trim().take(N)`；
     * - **13 对**不做 take（`formatLinkLock` 等，只做前缀拼接），
     *   所以往返必须**完整**等于 `mode.trim()`。
     *
     * 两个名单都是实测提取的，写死在下面。**不用「断言是前缀」那种宽松写法**——
     * 第一版就是那么写的，结果把 `take(80)` 改成 `take(4)` 的负控制**没打红**
     * （"hell" 仍是 "hello" 的前缀），白做一次 NC。
     *
     * 输入面覆盖：普通串、含 `|`（esc 保护的定界符）、含 `^`（join 分隔符）、
     * 纯空白（trim 后为空 → parse 归一 null）、超长串（触发 take 截断）、
     * emoji/Unicode、换行。
     */
    @Test
    fun `mode and host label pairs round trip exactly`() {
        val host = "Host"
        val cases = listOf(
            "hello", "with|pipe", "with^caret", "  padded  ", "a".repeat(200),
            "\uD83C\uDF89emoji\uD83D\uDE00", "line1\nline2", "tab\there",
        )
        for ((name, limit) in MODE_HOST_LABEL_TAKE) {
            val parseName = "parse" + name.removePrefix("format")
            val formatFn = GroupPlayPolicy::class.java.getMethod(name, String::class.java, String::class.java)
            val parseFn = GroupPlayPolicy::class.java.getMethod(parseName, String::class.java)
            for (mode in cases) {
                val content = formatFn.invoke(GroupPlayPolicy, mode, host) as String
                val parsed = parseFn.invoke(GroupPlayPolicy, content) as String?
                val trimmed = mode.trim()
                if (trimmed.isEmpty()) {
                    assertNull(parsed, "$name($mode) trim 后为空，应归一为 null")
                    continue
                }
                val expected = trimmed.take(limit)
                assertEquals(
                    expected,
                    parsed,
                    "$name($mode) 往返不一致（limit=$limit）；content=$content",
                )
            }
        }
        assertEquals(84, MODE_HOST_LABEL_TAKE.size, "该形状实测 84 对，名单可能过期了")
    }


        /** G223c 实测：88 对 (mode, hostLabel) 形状的 format 名单（与 parseX 一一配对）。 */
        /**
         * G223c 实测：(mode, hostLabel) 形状共 88 对。
         * 71 对做 take（40 或 30），13 对不截断。
         * limit 为该函数的 take(N)；null 表示不截断（不在本表，见 NO_TAKE）。
         */
        /**
         * G223c 实测：(mode, hostLabel) 形状共 **84 对**（不是最初以为的 88——
         * 那是我按 parseX 名称匹配多数了 4 个）。
         * 全部都有 take：81 对 take(40)、3 对 take(30)。
         * 其中 13 对是 `GroupPlayPolicy` 委托给 `GroupPlaySealPolicy` 的单行表达式，
         * 真实 take 在被委托文件里——只扫主文件会漏掉，第一版就这么漏了 13 个，
         * 把它们误判成「不截断」，于是负控制没打红。
         */
        val MODE_HOST_LABEL_TAKE: List<Pair<String, Int>> = listOf(
            "formatAlertSprint" to 40,
            "formatBeepDash" to 40,
            "formatBlurBattle" to 40,
            "formatBuzzRelay" to 40,
            "formatCertRelay" to 40,
            "formatChatExportLock" to 40,
            "formatClickBeat" to 40,
            "formatClipDash" to 40,
            "formatCodeCheck" to 40,
            "formatContactSwap" to 40,
            "formatCopyLock" to 40,
            "formatDocHunt" to 40,
            "formatDownloadDash" to 40,
            "formatExportSeal" to 40,
            "formatFadeCircle" to 40,
            "formatFadeTimer" to 40,
            "formatFallbackDash" to 40,
            "formatFeelSprint" to 40,
            "formatFileRelay" to 40,
            "formatFontRace" to 40,
            "formatForwardSeal" to 40,
            "formatFrameHunt" to 40,
            "formatGifRelay" to 40,
            "formatInviteRace" to 30,
            "formatLastSeenSeal" to 40,
            "formatLeakSprint" to 40,
            "formatLeakWall" to 40,
            "formatLinkHunt" to 30,
            "formatLinkLock" to 40,
            "formatListBlur" to 40,
            "formatMapDash" to 40,
            "formatMarkHunt" to 40,
            "formatMarkSprint" to 40,
            "formatMentionMayhem" to 30,
            "formatMetaFence" to 40,
            "formatNotifMask" to 40,
            "formatNudgeDash" to 40,
            "formatOfflineHint" to 40,
            "formatPhotoRace" to 40,
            "formatPinDrop" to 40,
            "formatPixelQuest" to 40,
            "formatPqxdhDash" to 40,
            "formatPresenceSeal" to 40,
            "formatPreviewMask" to 40,
            "formatPreviewMute" to 40,
            "formatPromptSprint" to 40,
            "formatPushRace" to 40,
            "formatQrQuest" to 40,
            "formatQuietHour" to 40,
            "formatReactLock" to 40,
            "formatReadSeal" to 40,
            "formatRecentsHide" to 40,
            "formatRemindCircle" to 40,
            "formatReplySprint" to 40,
            "formatRewriteRelay" to 40,
            "formatRingChoir" to 40,
            "formatRingDash" to 40,
            "formatScanSprint" to 40,
            "formatSealSprint" to 40,
            "formatSecureSprint" to 40,
            "formatShieldSprint" to 40,
            "formatSlideRace" to 40,
            "formatSnapGuard" to 40,
            "formatSoundWave" to 40,
            "formatSpoilerRace" to 40,
            "formatSpringDash" to 40,
            "formatStampRelay" to 40,
            "formatStarSeal" to 40,
            "formatSuggestCircle" to 40,
            "formatSummaryCircle" to 40,
            "formatThemeSprint" to 40,
            "formatTraySeal" to 40,
            "formatTrustSprint" to 40,
            "formatTypingSeal" to 40,
            "formatUnreadRush" to 40,
            "formatUrlFence" to 40,
            "formatVaultFence" to 40,
            "formatVaultLock" to 40,
            "formatVideoStage" to 40,
            "formatVoiceRace" to 40,
            "formatVoiceRing" to 40,
            "formatWakeSprint" to 40,
            "formatWallPick" to 40,
            "formatWatermarkHunt" to 40,
        )

    /**
     * G223d：**其余「单 String 参数 + hostLabel、parse 回 String?」的 68 对**。
     *
     * G223c 覆盖了 `(mode, hostLabel)` 那 84 对；本轮把同语义但参数名不同的
     * 一批补齐（seed / prompt / topic / pair / line / token / board / window / …）。
     * 语义与 G223c 完全一致：`parseX(formatX(x, h)) == x.trim().take(N)`，
     * 只是 N 因函数而异（实测有 1/4/8/10/12/16/20/24/30/40/50/60/80/100/160 十五种）。
     *
     * **精确断言，不用「是前缀」**——G223c 第一版就是宽松断言，导致负控制打不红。
     */
    @Test
    fun `single string param pairs round trip exactly with their own limit`() {
        val host = "Host"
        val cases = listOf(
            "hello", "with|pipe", "with^caret", "  padded  ", "z".repeat(400),
            "\uD83C\uDF89emoji\uD83D\uDE00", "line1\nline2",
        )
        for ((name, limit) in SINGLE_STRING_PARAM_TAKE) {
            val formatFn = GroupPlayPolicy::class.java.getMethod(name, String::class.java, String::class.java)
            val parseFn = GroupPlayPolicy::class.java.getMethod("parse" + name.removePrefix("format"), String::class.java)
            for (value in cases) {
                val content = formatFn.invoke(GroupPlayPolicy, value, host) as String
                val parsed = parseFn.invoke(GroupPlayPolicy, content) as String?
                val trimmed = value.trim()
                if (trimmed.isEmpty()) {
                    assertNull(parsed, "$name($value) trim 后为空，应归一为 null")
                    continue
                }
                assertEquals(
                    trimmed.take(limit),
                    parsed,
                    "$name($value) 往返不一致（limit=$limit）；content=$content",
                )
            }
        }
        assertEquals(65, SINGLE_STRING_PARAM_TAKE.size, "实测 65 对（另 3 对语义特殊，见下）")
    }

    /**
     * G223d：**被跳过的那一对要留下记录**，否则将来看见手册短了一行没人知道为什么。
     *
     * `formatCoinFlip` 不做截断，而是**值归一化**：任意输入都被折成
     * "HEADS" 或 "TAILS"。它的往返语义是「归一后的值」，不是「trim().take(N)」，
     * 硬套进上面的精确断言会是错的。本轮明确跳过并记在这里。
     */
    @Test
    fun `coin flip normalizes instead of truncating so it is excluded`() {
        // 只有大小写不敏感的 "HEADS" 归一成 HEADS，其余一切（含空串、长串）都是 TAILS
        assertEquals("HEADS", GroupPlayPolicy.parseCoinFlip(GroupPlayPolicy.formatCoinFlip("heads", "Host")))
        assertEquals("HEADS", GroupPlayPolicy.parseCoinFlip(GroupPlayPolicy.formatCoinFlip("HeAdS", "Host")))
        assertEquals("TAILS", GroupPlayPolicy.parseCoinFlip(GroupPlayPolicy.formatCoinFlip("totally not heads", "Host")))
        assertEquals("TAILS", GroupPlayPolicy.parseCoinFlip(GroupPlayPolicy.formatCoinFlip("", "Host")))
        // 关键：输入再长也不会被截断成问题——它根本不走 trim().take(N) 那条路
        val longInput = "x".repeat(500)
        assertEquals("TAILS", GroupPlayPolicy.parseCoinFlip(GroupPlayPolicy.formatCoinFlip(longInput, "Host")))
    }


    /**
     * G223d：**2 对 take 前没有 trim——往返会带回首尾空白**（本轮实测抓到的真实不一致）。
     *
     * `formatSpin` / `formatSimon` 写的是 `esc(result.take(40))` /
     * `val s = seq.take(16)`，而其余 65 对都是 `trim().take(N)`。
     * 后果：`parse(format("  x  ", h))` 返回 `"  x  "` 而不是 `"x"`。
     *
     * **按目标第 (3) 条，本轮不改生产代码**——先钉住现状，是否统一由产品决策
     * （这 68 对整体是 roadmap 死代码）。这条测试的价值是：将来谁「顺手」给这 2 对
     * 补上 trim，这条会红，提醒他那是行为变更。
     */
    @Test
    fun `two pairs take before trim so they round trip with padding`() {
        assertEquals("  padded  ", GroupPlayPolicy.parseSpin(GroupPlayPolicy.formatSpin("  padded  ", "Host")))
        assertEquals("  padded  ", GroupPlayPolicy.parseSimon(GroupPlayPolicy.formatSimon("  padded  ", "Host")))
        // 对照组：同批次的 formatToast 是 trim 过的，行为不同
        assertEquals("padded", GroupPlayPolicy.parseToast(GroupPlayPolicy.formatToast("  padded  ", "Host")))
    }

    /**
     * G223d：`formatAlphabet` 是第三例语义特殊的——它**把首字母转成大写**，
     * 且 trim+take(1) 后为空时回落 "A"。往返结果是「大写首字母」而非原样输入。
     * 同样**不改生产代码**，只钉住现状。
     */
    @Test
    fun `format alphabet upper cases its single letter so it is excluded`() {
        assertEquals("H", GroupPlayPolicy.parseAlphabet(GroupPlayPolicy.formatAlphabet("hello", "Host")))
        assertEquals("H", GroupPlayPolicy.parseAlphabet(GroupPlayPolicy.formatAlphabet("  h  ", "Host")))
        assertEquals("A", GroupPlayPolicy.parseAlphabet(GroupPlayPolicy.formatAlphabet("   ", "Host")))
        assertEquals("A", GroupPlayPolicy.parseAlphabet(GroupPlayPolicy.formatAlphabet("ab", "Host")))
    }

    /**
     * G223e：**parse 返回 `Pair<String, String>?` 的 6 对同质组**。
     *
     * G223c/G223d 覆盖的都是 parse 回 `String?` 的单字段；这一组的往返要断言
     * **两个字段**：`parse(format(x, y, h)) == Pair(x.trim().take(N1), y.trim().take(N2))`。
     *
     * **顺序不能猜**：`esc(p.take(24))|esc(a.take(40))` 与反过来是两回事。
     * 所以输入面特意用**不对称长度**的输入（一个短、一个超长），
     * 若两个 N 写反了，短字段会被长 N 放过、长字段会被短 N 截断，断言立刻红。
     */
    @Test
    fun `two field pairs round trip each field with its own limit`() {
        val host = "Host"
        // 短的那个专门选得比两个 N 都短，长的选得比两个 N 都长——顺序写反必红
        val short = "ab"
        val long = "q".repeat(300)
        for ((name, firstLimit, secondLimit) in TWO_FIELD_TAKE) {
            val formatFn = GroupPlayPolicy::class.java.getMethod(name, String::class.java, String::class.java, String::class.java)
            val parseFn = GroupPlayPolicy::class.java.getMethod("parse" + name.removePrefix("format"), String::class.java)
            // 正向
            run {
                val content = formatFn.invoke(GroupPlayPolicy, short, long, host) as String
                assertEquals(
                    Pair(short.trim().take(firstLimit), long.trim().take(secondLimit)),
                    parseFn.invoke(GroupPlayPolicy, content),
                    "$name(短, 长) 往返不一致（N1=$firstLimit, N2=$secondLimit）；content=$content",
                )
            }
            // 反向：把长短对调——若 N1/N2 写反，这一组会红
            run {
                val content = formatFn.invoke(GroupPlayPolicy, long, short, host) as String
                assertEquals(
                    Pair(long.trim().take(firstLimit), short.trim().take(secondLimit)),
                    parseFn.invoke(GroupPlayPolicy, content),
                    "$name(长, 短) 往返不一致（N1=$firstLimit, N2=$secondLimit）；content=$content",
                )
            }
        }
        assertEquals(6, TWO_FIELD_TAKE.size, "实测 6 对，名单可能过期了")
    }

    /**
     * G223e：**3 对语义特殊的，单独钉住**（同 G223d 纪律：不改生产代码）。
     *
     * - `formatTrivia`：`esc(q.take(80))` **内联、没有 trim** → 往返带首尾空白；
     * - `formatScatter`：首字段 `take(2).uppercase()` → 大写；
     * - `formatTruthOrDare`：首字段归一成 "dare"/"truth"（非 "dare" 一律折成 "truth"）。
     */
    @Test
    fun `three two field pairs have special first field semantics`() {
        val host = "Host"
        // formatTrivia：无 trim
        val trivia = GroupPlayPolicy.parseTrivia(GroupPlayPolicy.formatTrivia("  padded  ", "ans", host))
        assertEquals("  padded  ", trivia?.first, "formatTrivia 首字段未 trim")
        assertEquals("ans", trivia?.second)
        // formatScatter：首字段大写且只取 2 字符
        val scatter = GroupPlayPolicy.parseScatter(GroupPlayPolicy.formatScatter("hello", "cat", host))
        assertEquals("HE", scatter?.first, "formatScatter 首字段应大写并截到 2 字符")
        assertEquals("cat", scatter?.second)
        // formatTruthOrDare：归一
        assertEquals("dare", GroupPlayPolicy.parseTruthOrDare(GroupPlayPolicy.formatTruthOrDare("DARE", "p", host))?.first)
        assertEquals("truth", GroupPlayPolicy.parseTruthOrDare(GroupPlayPolicy.formatTruthOrDare("whatever", "p", host))?.first)
        // 第二字段是正常 trim().take(80)
        assertEquals("p", GroupPlayPolicy.parseTruthOrDare(GroupPlayPolicy.formatTruthOrDare("truth", "  p  ", host))?.second)
    }

    private companion object {
        /** G223e 手册：parse 回 Pair<String,String>? 的 6 对同质组（首字段 N1，次字段 N2）。 */
        val TWO_FIELD_TAKE: List<Triple<String, Int, Int>> = listOf(
            Triple("formatEmojiQuiz", 24, 40),
            Triple("formatEmojiTranslate", 24, 40),
            Triple("formatOddOneOut", 80, 40),
            Triple("formatRiddle", 80, 40),
            Triple("formatWordHint", 60, 40),
            Triple("formatWould2", 30, 30),
        )

        /** G223d 手册：单 String 参数 + hostLabel、parse 回 String? 的 65 对及其 take(N)。 */
        val SINGLE_STRING_PARAM_TAKE: List<Pair<String, Int>> = listOf(
            "formatStory" to 160,  // seed
            "formatNeverHaveIEver" to 100,  // prompt
            "formatIcebreaker" to 100,  // prompt
            "formatMirror" to 100,  // line
            "formatMinuteTalk" to 80,  // topic
            "formatStorySwap" to 80,  // opener
            "formatKaraoke" to 80,  // line
            "formatBlindQ" to 80,  // q
            "formatFortune" to 80,  // text
            "formatDebate" to 80,  // topic
            "formatToast" to 80,  // line
            "formatTimeCapsule" to 80,  // note
            "formatHotOrNot" to 60,  // topic
            "formatDrawPrompt" to 60,  // prompt
            "formatTaboo" to 60,  // card
            "formatLightning" to 60,  // prompt
            "formatWhisper" to 60,  // prompt
            "formatQuickPoll" to 60,  // options
            "formatFactOrFiction" to 60,  // item
            "formatGeoGuess" to 50,  // clue
            "formatStorySeed" to 50,  // seed
            "formatEmojiOnly" to 50,  // prompt
            "formatDebateFlash" to 50,  // topic
            "formatMirrorEcho" to 50,  // line
            "formatSillyLaw" to 50,  // law
            "formatHotSeat" to 40,  // target
            "formatCharades" to 40,  // prompt
            "formatRapidFire" to 40,  // topic
            "formatCaptionThis" to 40,  // seed
            "formatSpyfall" to 40,  // location
            "formatTwentyQuestions" to 40,  // subject
            "formatPasswordGame" to 40,  // hint
            "formatSilentMovie" to 40,  // prompt
            "formatWordScramble" to 40,  // pair
            "formatIdeaRelay" to 40,  // seed
            "formatGratitudeRound" to 40,  // prompt
            "formatCategories" to 30,  // cat
            "formatColorWord" to 30,  // pair
            "formatSecretSignal" to 30,  // signal
            "formatMoodMeter" to 30,  // scale
            "formatRedPacketJoke" to 24,  // amountLabel
            "formatImpostor" to 24,  // word
            "formatEmojiStory" to 24,  // seed
            "formatMemoryMatch" to 24,  // board
            "formatEmojiMemory" to 24,  // board
            "formatAcrostic" to 20,  // seed
            "formatRhyme" to 20,  // seed
            "formatTwoWords" to 20,  // seed
            "formatOneWord" to 20,  // word
            "formatSpeedMath" to 20,  // q
            "formatReactionDuel" to 20,  // pair
            "formatEmojiMath" to 20,  // expr
            "formatPinTheMood" to 20,  // mood
            "formatTranslateRelay" to 20,  // pair
            "formatEmojiDuel" to 16,  // pair
            "formatTempoTap" to 12,  // beat
            "formatRevokeRush" to 10,  // window
            "formatFocusSprint" to 10,  // window
            "formatChainReact" to 8,  // seed
            "formatHideSeek" to 8,  // emoji
            "formatBlindDraw" to 8,  // token
            "formatImpulseDraw" to 8,  // token
            "formatCodeBreaker" to 8,  // code
            "formatAlphabetRace" to 4,  // start
            "formatSyncClap" to 4,  // count
        )

        /**
         * G167b 冻结值：542 个成员里 297 个零引用。
         *
         * G223c：**226**。往下调的原因是 G223c 的往返测试用反射驱动那 88 个
         * `(mode, hostLabel)` 形状的 format，函数名以字符串字面量出现在
         * `MODE_HOST_LABEL_FORMATS` 名单里，于是棘轮按「名字在族外出现」判定它们为
         * 「已被引用」。这**不是数字游戏**——那 88 个函数现在真的有测试覆盖
         * （往返断言），从「死代码」变成「有测试但无产品入口」。
         * 剩下 226 个仍是真死代码。
         */
        // G295c：14 → 10。删掉 4 个确证死成员（flipCoin / rollNumberGuess /
        // formatAnonBox / formatTruthPrompt，连带其唯一调用方 randomTruthPrompt）。
        // 这些成员的「死」是在**文件内引用、跨文件引用、派生命名配对（parseX↔formatX）、
        // 字符串字面量**四个维度都核实过之后才动手的——前三轮我依次漏掉后三者，
        // 分别把 24 个、9 个误判成死成员（详见台账 G295c）。
        // 保留 TRUTH_PREFIX / ANON_PREFIX：它们虽只被已删的 format* 使用，
        // 但 TextMessageBubble.kt 的解析分支依赖它们，删了会直接编译失败。
        /**
         * G328c：10 → **14**。这不是新增了死代码，而是**口径修正后暴露出来的**：
         * 判定从「全仓出现次数 − 本文件定义行」改成「族外引用为零」（见
         * [POLICY_CLUSTER_FILES]）之后，只被**自身已死函数**调用的 4 个 random 辅助
         * （`randomMemoryBoard` / `randomEmojiDuel` / `randomChainSeed` / `randomHideEmoji`）
         * 不再被误认为「有人用」——它们本来就是传递性死代码。
         * 棘轮方向不变：从这里开始只许降。
         *
         * 2026-11-07（§4.1 续拆，GroupPlayPolicy 迁入 :core:model）：14 → 15。
         * 不是新增死代码——`buildPollPayload` 在 main 上就是转调 `GroupPollPolicy.buildPollPayload`
         * 的薄壳，全仓无调用方；它此前不算「零引用」，只因被删的 app 侧 GroupPollPolicy.kt
         * 里有个同名定义，文本上被当成族外引用。文件删了，遮掩也没了。
         *
         * 2026-11-28（整合 199 个 fuzz PR）：15 → 5。下降来自新增 fuzz 测试真的
         * 调用了 `spinWheel` / `randomMemoryBoard` / `randomEmojiDuel` / `randomChainSeed` /
         * `randomHideEmoji`（此前它们是传递性死代码）。棘轮方向不变：只许降。
         *
         * 2026-11-29（#2261 fuzz 第二百二十二块）：5 → 0。`GroupPlayRandomDrawsFuzzTest`
         * 新调用了剩余的 5 个零引用成员（`spinWheel` / `randomMemoryBoard` /
         * `randomEmojiDuel` / `randomChainSeed` / `randomHideEmoji`），按棘轮口径复算
         * （族外零引用，含新 fuzz 文件）剩余零引用成员为空；`randomWordSeed` /
         * `randomRaceToken` / `rollDice` / `rollNumberBomb` 在此之前已有族外引用，
         * 不在 5 个之列。val 棘轮不受影响（仍为 164）。
         */
        const val UNREFERENCED_BASELINE = 0

    /**
     * G216b：`val`/`var` 声明的零引用冻结值。
     *
     * 原棘轮只扫 `fun`——GroupPlayPolicy 里另有 173 个 val/var 声明，
     * 它们完全不在监管范围内：新增一个没人用的常量不会让任何门禁变红。
     * 这是同一类「门禁只覆盖了一半」的缝。
     */
    /**
     * G328c：173 → **163**。**旧值是一个永远假的数**——那条判定里的两个正则用的不是 `\b`
     * 而是**真实的退格字符 U+0008**，于是正则谁都匹配不到、每个 val 都满足 `0 - 0 == 0`，
     * 门禁把**全部** val 报成「零引用」。也就是说这条棘轮自建立起就没在测东西，
     * 而 173 这个数被写进文档、又被审计当成「173 个 val 100% 死」引用过。
     * 修好正则 + 统一为族外零引用口径后，真实值是 163 —— 仍有 10 个前缀常量有族外引用
     * （`TextMessageBubble` 用全限定名读了 `WORD_PREFIX` / `EMOJI_RAIN_PREFIX` / `QUIZ_PREFIX` 等）。
     *
     * 2026-11-07（§4.1 续拆）：163 → 164，与 fun 那条同根因——`POLL_PREFIX` 的唯一
     * 族外文本出现也在被删的 app 侧 GroupPollPolicy.kt（同名定义）；它只被 `parsePoll`
     * 在族内使用，main 上同样无族外调用方。
     */
    const val UNREFERENCED_VAL_BASELINE = 164

        /** 仓库根（测试的 user.dir 可能是模块目录，向上找到 settings.gradle.kts + app）。 */
        val TEST_SOURCE_ROOT: File = run {
            var dir: File? = File("").absoluteFile
            while (dir != null && !(File(dir, "settings.gradle.kts").isFile && File(dir, "app").isDirectory)) {
                dir = dir.parentFile
            }
            checkNotNull(dir) { "找不到仓库根（从 ${File("").absoluteFile} 向上）" }
        }
    }
}
