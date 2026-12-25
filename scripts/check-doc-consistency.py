#!/usr/bin/env python3
"""验收文档一致性检查（Python 版，逐行精确匹配）。

背景（docs/rescue-final-report.md §7.3）：复核意见点名过「文档口径冲突」，
人工同步数字极易漂移（Round 89 抓到过 3119/592/250/1277 的残留）。

规则：每个指标在每份文档里用**带标签的正则**抽取（避免误抓别的指标），
然后要求「所有被抽到的值只有一个」。任何冲突 → 退出码 1。

用法：python3 scripts/check-doc-consistency.py
"""
from __future__ import annotations

# 被跳过的现实对账项（没有测试产物/找不到文件时）。它们意味着"这次验得比平时少"，
# 必须在最终结论里**显式报出来**——否则 CI 上看不出覆盖面缩水。
_SKIPPED: list[str] = []
# 已实际执行对账的指标名（用于在结论行里**自报覆盖面**，避免文档里手写一个会过期的数字）
_CHECKED: list[str] = []


def _skip(name: str, reason: str) -> None:
    _SKIPPED.append(f"{name}（{reason}）")
    print(f"[doc-consistency] 跳过 {name} 对账：{reason}", file=sys.stderr)

import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
DOCS = {
    "final": ROOT / "docs/rescue-final-report.md",
    "status": ROOT / "docs/rescue-status-report.md",
    "matrix": ROOT / "docs/rescue-acceptance-matrix.md",
    "roadmap": ROOT / "docs/rescue-roadmap.md",
}

# 指标 → [(标签正则, 数值正则在标签行内的位置)]，标签用来锁定「这是哪个指标」
METRICS: dict[str, list[tuple[str, str]]] = {
    "server tests": [
        (r"server 全量", r"(\d{3,5}) tests"),
        (r"gradlew test`", r"\*\*(\d{3,5}) tests"),
    ],
    "app tests": [
        (r":app:testDebugUnitTest", r"(\d{4}) tests"),
        (r"\| app \|", r"(\d{4}) tests"),
    ],
    "core tests": [
        (r"\| core \|", r"(\d{3,5}) tests"),
        (r"(?<!domain):core:test`", r"\*\*(\d{3,5}) tests"),
    ],
    "domain tests": [
        (r"\| domain:core \|", r"(\d{3,5}) tests"),
        (r":domain:core:test`", r"\*\*(\d{3,5}) tests"),
    ],
    "matrix tests": [
        (r"\| feature:matrix \||:feature:matrix:test`", r"(\d{2,4}) tests"),
    ],
    "string parity": [
        (r"字符串 parity|check-string-parity", r"zh ?= ?en ?= ?\*{0,2}(\d{4})"),
        (r"字符串 parity|check-string-parity", r"zh=(\d{4}) en=\d{4}"),
    ],
    "api runtime routes": [
        (r"路由不变量|运行时 \*\*\d+\*\*|运行时 /api", r"运行时 \*\*(\d{3})\*\*"),
    ],
    "api literal baseline": [
        (r"路由不变量|源码字面量", r"源码字面量 \*\*(\d{3})\*\*"),
    ],
    # bot 表驱动文件数（`ls …/bot/table/*.kt | wc -l`）。此前这个数字在文档里出现过
    # "30 表 / 178 spec" 这种**第二半无法复现**的写法（见 rescue-progress Round 343），
    # 统一成单一措辞后纳入交叉核对，避免再漂。
    "bot table files": [
        # 标签放宽：文档里的写法有 "bot 表驱动"、"**Bot 路由表驱动**" 等几种，
        # 第一版用严格字面 `bot 表驱动` 只能匹配到一部分文档，等于**只在一个来源上"一致"**——
        # 两向测试（把某份文档改成 31）立刻暴露了这一点。
        (r"(?i)bot.{0,8}表驱动", r"\*\*(\d+) 个表文件\*\*"),
    ],
    # `bot/routes/` 下的手写装配文件数（重构尾数，会随批次下降；写死在这里就必须与磁盘一致）
    "bot route files": [
        (r"bot/routes", r"\*\*(\d+) 个文件\*\*"),
    ],
    "non-api surface": [
        (r"非 /api|公开面", r"公开面 \*\*(\d{2})\*\*"),
    ],
    "e2e assertions": [
        (r"sync-http-e2e|Phase 4 实网 e2e|实网 e2e", r"(\d{2}) 断言"),
    ],
}

REQUIRED_SECTIONS = [
    ("final", "## 2."),
    ("final", "## 7."),
    ("final", "## 8."),
    ("matrix", "## A."),
    ("matrix", "## I."),
    ("roadmap", "## A."),
]



# 「已退役的错误陈述」黑名单：这些说法曾经为真、现在确定不成立。
# 一旦在四份验收文档里重新出现，说明有人把旧快照粘回来了（本仓已发生多次），必须失败。
# 只扫四份验收文档，不扫 rescue-progress.md —— 那里是历史记录，旧值本就该保留。
#
# **约定**：`why` 里别写死数字。本会话反复踩到"注释里的数字自己先过期"——
# 失败提示本该告诉人正确值，结果给出的是另一个旧值，比不给更糟。需要具体值时指向实测命令。
RETIRED_CLAIMS: list[tuple[str, str]] = [
    ("is-ancestor` 仍为 false", "Matrix 分支已真实合并（3ff1aeca8），ancestry 为 0"),
    ("17 张表 / 177 条", "Bot 表驱动已推进（张数/spec 数以 `bash scripts/verify-fast.sh` 第 6 项实测为准，勿在此写死）"),
    ("331→260", "源码字面量基线现为 331→241"),
    ("仍未做端到端实网联调", "scripts/sync-http-e2e.sh 已有 51 断言全 PASS"),
    ("接收侧徽标展示（`InboundTextWatermarkInspector` 已有 API 未接 UI）", "三档徽标已接 UI（6e33ff715）"),
    ("评论通知/实时推送、讨论群消息镜像", "评论数/通知/实时刷新均已完成；镜像仅剩发帖路径接线"),
    ("12 个模块", "settings 现为 4 个模块（:app :core :domain:core :feature:matrix）"),
    ("非 `/api` 公开面 52 条", "非 /api 公开面现为 54 条（含 AP outbox / followers）"),
    ("表驱动 19 张", "bot 表驱动已推进（以 verify-fast 实测为准，勿在此写死）"),
    ("独立复核整改 Round 53", "状态报告已同步到 Round 156+（旧轮次口径会误导复核者）"),
    ("1324 / 6354 / 1449 / 6939", "这组数字全部过期；实际值见 docs/rescue-status-report.md 的实跑表（写在这里会再次过时）"),
    ("非 `/api` 公开面 | 52", "非 /api 公开面现为 54"),
]

# 状态报告里**禁止出现轮次号**：轮次每轮都变，写进去必然过期。
# 复核曾据此指出"Round 31 / Round 60 口径冲突，维护者难以判断真实剩余项"——
# 根治办法不是"记得改"，而是根本不写。
ROUND_NUMBER_BAN = [
    ("docs/rescue-status-report.md", r"Round\s*\d+"),
]


# 文档之间"一致"不等于"与现实一致"：五份文档可以一起把 6397 抄成共识，而实际是 6400。
# 这里把几个能直接从 JUnit XML 读到的口径与文档值对账——只在测试结果存在时生效，
# 没有产物就明说"跳过"，绝不假装验过。
def check_against_test_results() -> list[str]:
    """把文档里的关键数字与 `build/test-results/**` 的实际结果对账。

    文档之间"一致"不等于"与现实一致"：五份文档可以一起把 6397 抄成共识，而实际是 6400。
    只在测试结果存在时生效；没有产物就明说"跳过"，绝不假装验过。
    """
    import xml.etree.ElementTree as ET

    problems: list[str] = []
    targets = [
        ("server tests", ["server/build/test-results/test", "server/build/test-results/testSharedJvm"]),
        ("app tests", ["app/build/test-results/testDebugUnitTest"]),
        ("core tests", ["core/model/build/test-results/test"]),
        ("domain tests", ["domain/core/build/test-results/test"]),
        ("matrix tests", ["feature/matrix/build/test-results/testDebugUnitTest"]),
    ]

    def _claimed(metric: str) -> set[int]:
        """把文档里该指标出现的所有取值收集出来（跳过历史语境行与组合行）。"""
        values: set[int] = set()
        for _name, path in DOCS.items():
            for line in path.read_text(encoding="utf-8").splitlines():
                if any(marker in line for marker in ("当时", "历史", "此前", "曾 ", "baseline")):
                    continue
                if len(re.findall(r"\*\*\d+ (?:tests|断言)", line)) > 1:
                    continue
                for label_re, value_re in METRICS[metric]:
                    if re.search(label_re, line):
                        m = re.search(value_re, line)
                        if m:
                            values.add(int(m.group(1)))
        return values

    def _report(metric: str, actual: int) -> None:
        _CHECKED.append(metric)
        for value in sorted(_claimed(metric)):
            if value != actual:
                problems.append(
                    f"{metric}：文档写 {value}，但实测是 {actual}（文档之间一致 ≠ 与现实一致）"
                )

    # 字符串 parity：直接跑检查器，解析 `zh=N`
    parity = subprocess.run(
        [sys.executable, str(ROOT / "scripts/check-string-parity.py")],
        capture_output=True, text=True, cwd=ROOT,
    )
    m = re.search(r"zh=(\d+)", parity.stdout + parity.stderr)
    if m:
        _report("string parity", int(m.group(1)))
    else:
        _skip("string parity", "检查器没有输出计数")

    # `/api/bot/*` 运行时条数（文档写 247）：直接数冻结快照里含 " /api/bot/" 的行
    snap = ROOT / "server/src/test/kotlin/com/maodouchat/server/ApiRouteSurfaceSnapshot.kt"
    if snap.exists():
        bot_routes = sum(1 for line in snap.read_text(encoding="utf-8").splitlines() if " /api/bot/" in line)
        _CHECKED.append("bot runtime routes")
        claimed_bot: set[int] = set()
        for _name, path in DOCS.items():
            for line in path.read_text(encoding="utf-8").splitlines():
                if any(m in line for m in ("当时", "历史", "此前", "曾 ", "baseline")):
                    continue
                for mm in re.finditer(r"`/api/bot/\*` \*\*(\d+) 条\*\*", line):
                    claimed_bot.add(int(mm.group(1)))
        for value in sorted(claimed_bot):
            if value != bot_routes:
                problems.append(
                    f"`/api/bot/*` 运行时条数：文档写 {value}，实测 {bot_routes}（文档之间一致 ≠ 与现实一致）"
                )
    else:
        _skip("bot runtime routes", "找不到冻结快照")

    # **代码规模表**（`rescue-status-report.md` §1）：生产/测试/合计的文件与行数。
    # 这张表此前长期过期且无人发现——因为它的"重算命令"自己有分类 bug（漏算 androidTest），
    # 谁按那条命令算都对不上。现在由这里重算并比对。
    size_doc = DOCS["status"]
    if size_doc.exists():
        files = [
            f for f in subprocess.check_output(
                ["git", "ls-files", "*.kt", "*.java"], cwd=ROOT, text=True
            ).split("\n")
            if f and "/build/" not in f and not f.startswith("reference/")
        ]
        prod = test = 0
        pf = tf = 0
        for f in files:
            try:
                n = sum(1 for _ in open(ROOT / f, encoding="utf-8", errors="ignore"))
            except OSError:
                continue
            # androidTest 是测试，不是生产——这条判据本身就是修复的一部分。
            if "/src/test/" in f or "/androidTest/" in f:
                test += n
                tf += 1
            else:
                prod += n
                pf += 1
        actual_size = {
            "生产": (pf, prod),
            "测试": (tf, test),
            "合计": (pf + tf, prod + test),
        }
        _CHECKED.append("code size")
        text = size_doc.read_text(encoding="utf-8")
        for label, (af, al) in actual_size.items():
            m = re.search(rf"^\| {label} \| ([\d,]+) \| ([\d,]+) \|$", text, re.MULTILINE)
            if not m:
                problems.append(f"code size：`rescue-status-report.md` §1 找不到「{label}」行")
                continue
            df = int(m.group(1).replace(",", ""))
            dl = int(m.group(2).replace(",", ""))
            if df != af or dl != al:
                problems.append(
                    f"code size（{label}）：文档写 {df:,} 文件 / {dl:,} 行，实测 {af:,} / {al:,}"
                    "（文档之间一致 ≠ 与现实一致）"
                )
    else:
        _skip("code size", "找不到状态报告")

    # 三大重构文件的"当前行数"：**按文件名锚定**提取（同一行可能并排放三个指标，
    # 通用的 METRICS 机制会张冠李戴——第一版就是这么错的，报出"WebRTCManager 写了 570"）。
    for label, filename, search_dir in (
        ("ChatDetailViewModel", "ChatDetailViewModel.kt", ROOT / "app"),
        ("WebRTCManager", "WebRTCManager.kt", ROOT / "app"),
        ("MaodouchatApp", "MaodouchatApp.kt", ROOT / "app"),
    ):
        found = list(search_dir.rglob(filename))
        if not found:
            _skip(f"{label} 行数", f"找不到 {filename}")
            continue
        actual_lines = len(found[0].read_text(encoding="utf-8").splitlines())
        _CHECKED.append(f"{label} 行数")
        # `ChatDetailViewModel` 631→**570**  或  `WebRTCManager` 1189→395
        # 收紧：要求"大数 → 小数"（重构都是行数下降），否则像
        # "`ChatDetailViewModel` … 2930" 这类同段其它数字会被误当成行数。
        pattern = re.compile(
            re.escape(f"`{label}`") + r"[^\n`]{0,40}?(\d{2,5})\s*→\s*\*{0,2}(\d{2,5})\*{0,2}"
        )
        claimed_lines: set[int] = set()
        for _name, path in DOCS.items():
            for line in path.read_text(encoding="utf-8").splitlines():
                if any(marker in line for marker in ("当时", "历史", "此前", "曾 ", "baseline")):
                    continue
                for m in pattern.finditer(line):
                    before, after = int(m.group(1)), int(m.group(2))
                    if before > after >= 50:      # 只接受"行数下降"的陈述
                        claimed_lines.add(after)
        for value in sorted(claimed_lines):
            if value != actual_lines:
                problems.append(
                    f"{label} 行数：文档写 {value}，但文件实际是 {actual_lines} 行"
                    "（文档之间一致 ≠ 与现实一致）"
                )

    # **Net LOC**：唯一"负值"指标，直接跑 `git diff --shortstat` 对账。
    # 三份文档曾各写一个数（−291,812 / −311,684 / −296,772），谁都不对——
    # 这类"看起来很硬"的指标最容易各处各写一份。
    # **锚定到报告头部声称的快照 HEAD**：Net LOC 每提交都在变，
    # 若拿当前 HEAD 比，文档永远"刚写完就过期"。文档里的数是"截至快照"的口径。
    report_head = ROOT / "docs/rescue-final-report.md"
    snapshot = None
    if report_head.exists():
        mh = re.search(r"HEAD\s*`([0-9a-f]{7,40})`", report_head.read_text(encoding="utf-8")[:4000])
        snapshot = mh.group(1) if mh else None
    if not snapshot:
        _skip("Net LOC", "报告头部没有快照 HEAD")
        snapshot = None
    diff = subprocess.run(
        ["git", "diff", "--shortstat", f"802e09dc0..{snapshot or 'HEAD'}"],
        cwd=ROOT, capture_output=True, text=True,
    )
    m = re.search(r"(\d+) insertions?\(\+\)(?:, (\d+) deletions?\(-\))?", diff.stdout)
    if m:
        _CHECKED.append("Net LOC")
        net = int(m.group(1)) - int(m.group(2) or 0)
        claimed_net: set[int] = set()
        for _name, path in DOCS.items():
            for line in path.read_text(encoding="utf-8").splitlines():
                for mm in re.finditer(r"净[^\d−]{0,10}−([\d,]+)\s*行", line):
                    claimed_net.add(int(mm.group(1).replace(",", "")))
        for value in sorted(claimed_net):
            if value != abs(net):
                problems.append(
                    f"Net LOC：文档写 −{value:,}，但 `802e09dc0..{snapshot}` 实测是 −{abs(net):,}"
                    "（文档之间一致 ≠ 与现实一致）"
                )
    else:
        _skip("Net LOC", "git diff 没有输出")

    # bot/routes 手写装配文件：直接数磁盘
    bot_routes = ROOT / "server/src/main/kotlin/com/maodouchat/server/plugins/bot/routes"
    if bot_routes.is_dir():
        _report("bot route files", len(list(bot_routes.glob("*.kt"))))
    else:
        _skip("bot route files", "目录不存在")

    # 非 /api 公开面：冻结集合的条目数（`FROZEN_NON_API_ROUTES`）
    non_api = ROOT / "server/src/test/kotlin/com/maodouchat/server/NonApiSurfaceRouteInvarianceTest.kt"
    if non_api.exists():
        body = non_api.read_text(encoding="utf-8")
        start = body.find("FROZEN_NON_API_ROUTES: Set<String> = setOf(")
        if start >= 0:
            tail = body[start:]
            end = tail.find("\n    )")
            block = tail[: end if end > 0 else len(tail)]
            _report("non-api surface", len(re.findall(r'^\s+"', block, re.MULTILINE)))
        else:
            _skip("non-api surface", "找不到冻结集合")
    else:
        _skip("non-api surface", "找不到该测试文件")

    # /api 运行时路由：冻结快照的条目数
    snapshot = ROOT / "server/src/test/kotlin/com/maodouchat/server/ApiRouteSurfaceSnapshot.kt"
    if snapshot.exists():
        count = sum(
            1 for line in snapshot.read_text(encoding="utf-8").splitlines()
            if re.match(r'^\s{4}"', line)
        )
        _report("api runtime routes", count)
    else:
        _skip("api runtime routes", "找不到冻结快照")
    for metric, dirs in targets:
        existing = [d for d in dirs if (ROOT / d).is_dir()]
        if not existing:
            _skip(metric, "没有测试结果目录")
            continue
        actual = 0
        for d in existing:
            for xml_path in (ROOT / d).glob("TEST-*.xml"):
                try:
                    root = ET.parse(xml_path).getroot()
                except ET.ParseError:
                    continue
                actual += int(root.get("tests", 0))
        if actual == 0:
            _skip(metric, "XML 里没有用例")
            continue
        # **子集运行防护**：`gradlew test --tests '*FooTest*'` 会用「只跑了 FooTest」的结果
        # 覆盖 `build/test-results/test/`，此时 XML 里的用例数远小于全量。
        # 这种情况下对账会报"文档写 1452、实测 6"这种假错——所以要识别并跳过（跳过会在结论行里显式报出）。
        claimed_max = max(_claimed(metric), default=0)
        if claimed_max and actual < claimed_max * 0.5:
            _skip(metric, f"本次疑似只跑了子集（XML 实际 {actual} < 文档声称 {claimed_max} 的一半）")
            continue

        _report(metric, actual)
    return problems


def check_round_numbers() -> list[str]:
    import re as _re

    problems: list[str] = []
    for rel, pattern in ROUND_NUMBER_BAN:
        path = ROOT / rel
        if not path.exists():
            continue
        for lineno, line in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
            if _re.search(pattern, line):
                problems.append(
                    f"{rel}:{lineno} 出现轮次号（每轮必过期，改成描述当前状态）：{line.strip()[:80]}"
                )
    return problems


# `## 6.` 是"最小核对路径"——复核者会照着敲的**命令块**。它行尾注释里的数字
# （"20 PASS"、"15 个阶段"、"1611 / 0"）此前不被任何对账覆盖，我一次就写错了三处。
# **规矩：这一节的行尾注释不许写会过期的数字，一律指向 §2 的权威表。**
VERIFICATION_PATH_DIGIT = re.compile(r"#.*?(?:\d+\s*(?:PASS|个阶段|项\b)|\b\d+\s*/\s*\d+)")


# "现实对账 **13 项**" 这类**自指**计数：它描述的是检查器自己的覆盖面，
# 只能由检查器报（结论行里），文档里写死必过期。我上一轮就在索引页写了"13 项"（实际 14）。
COVERAGE_CLAIM = re.compile(r"现实对账[^。\n]{0,12}?\*{0,2}(\d+)\s*项")


def check_coverage_claims() -> list[str]:
    problems: list[str] = []
    # **索引页也要扫**：我上一轮写死"13 项"就是在 `rescue-index.md` 里，而它不在 `DOCS` 里，
    # 第一版规则因此完全没覆盖到犯错的那个文件（变异测试才暴露）。
    targets = list(DOCS.values()) + [ROOT / "docs/rescue-index.md"]
    for path in targets:
        if not path.exists():
            continue
        for lineno, line in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
            if COVERAGE_CLAIM.search(line):
                problems.append(
                    f"{path.relative_to(ROOT)}:{lineno} 在文档里写死了「现实对账 N 项」（该数由检查器自报）：{line.strip()[:80]}"
                )
    return problems


# **已被证伪的措辞禁令**：这些句子曾经是真的，现在都已被代码推翻。
# 它们不会被任何"跨文档同值"或"现实对账"抓到——因为它们是**叙述**，不是数字。
# 一旦有人（包括我）从旧文档里复制回来，这里立刻失败。
STALE_CLAIMS: list[tuple[str, str]] = [
    ("实现未开始", "沙箱内核与干跑端点都已落地（见 roadmap B6 行）"),
    ("尚未接入任何执行链", "已有 1 个生产消费方：POST /api/plugins/wasm/dry-run"),
    ("没传 `inboxProcessor`", "AuthRoutesAssembly 已传 inboxProcessor = federationService?.inbox()"),
    ("inbox 仍是 501", "仅在 FEDERATION_INBOUND_ENABLED 关闭时才是 501"),
    ("联邦投递（Follow/签名）尚未实现", "签名/队列/worker/Follow·Accept/重放票据都已落地"),
    ("联邦投递（delivery/Follow/签名）尚未实现", "同上"),
]


def check_stale_claims() -> list[str]:
    """扫描全部验收文档 + 索引页，禁止已被代码推翻的措辞"""

    problems: list[str] = []
    targets = list(DOCS.values()) + [
        ROOT / "docs/rescue-index.md",
        ROOT / "docs/b1-wiring-patch.md",
        # 交接文档同样是"下一个人会照着读"的入口，必须一起扫
        ROOT / "docs/handoff-next-hour.md",
    ]
    for path in targets:
        if not path.exists():
            continue
        for lineno, line in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
            for phrase, why in STALE_CLAIMS:
                if phrase in line:
                    problems.append(
                        f"{path.relative_to(ROOT)}:{lineno} 含已被证伪的措辞「{phrase}」——{why}"
                    )
    return problems


def check_verification_path_comments() -> list[str]:
    report = ROOT / "docs/rescue-final-report.md"
    if not report.exists():
        return []
    problems: list[str] = []
    in_section = False
    for lineno, line in enumerate(report.read_text(encoding="utf-8").splitlines(), 1):
        if line.startswith("## 6."):
            in_section = True
            continue
        if in_section and line.startswith("## 7."):
            break
        if in_section and VERIFICATION_PATH_DIGIT.search(line):
            problems.append(f"docs/rescue-final-report.md:{lineno} §6 的行尾注释里写了会过期的数字：{line.strip()[:80]}")
    return problems


def main() -> int:
    failures: list[str] = []

    for name, path in DOCS.items():
        if not path.exists():
            failures.append(f"缺少文档 {path.relative_to(ROOT)}")
    if failures:
        for f in failures:
            print(f"FAIL: {f}", file=sys.stderr)
        return 1

    reality_problems = check_against_test_results()
    if reality_problems:
        for f in reality_problems:
            print(f"FAIL: {f}", file=sys.stderr)
        return 1

    stale_problems = check_stale_claims()
    if stale_problems:
        for f in stale_problems:
            print(f"FAIL: {f}", file=sys.stderr)
        return 1

    cov_problems = check_coverage_claims()
    if cov_problems:
        for f in cov_problems:
            print(f"FAIL: {f}", file=sys.stderr)
        return 1

    vp_problems = check_verification_path_comments()
    if vp_problems:
        for f in vp_problems:
            print(f"FAIL: {f}", file=sys.stderr)
        return 1

    round_problems = check_round_numbers()
    if round_problems:
        for f in round_problems:
            print(f"FAIL: {f}", file=sys.stderr)
        return 1

    texts = {name: path.read_text(encoding="utf-8").splitlines() for name, path in DOCS.items()}

    # 已退役陈述不得复活
    for name, lines in texts.items():
        joined = "\n".join(lines)
        for claim, why in RETIRED_CLAIMS:
            if claim in joined:
                failures.append(
                    f"{DOCS[name].name} 出现已退役陈述「{claim}」：{why}"
                )
    if failures:
        for f in failures:
            print(f"FAIL: {f}", file=sys.stderr)
        print("[doc-consistency] 有未通过项", file=sys.stderr)
        return 1

    for metric, rules in METRICS.items():
        found: dict[str, set[str]] = {}
        for name, lines in texts.items():
            values: set[str] = set()
            for line in lines:
                # 跳过「历史/当时」语境行与「组合行」（同一行含多个指标值），它们本就允许出现旧值
                if any(marker in line for marker in ("当时", "历史", "此前", "曾 ", "baseline")):
                    continue
                if len(re.findall(r"\*\*\d+ (?:tests|断言)", line)) > 1:
                    continue
                for label_re, value_re in rules:
                    if re.search(label_re, line):
                        m = re.search(value_re, line)
                        if m:
                            values.add(m.group(1))
            if values:
                found[name] = values
        if not found:
            print(f"SKIP: {metric}（文档未记录）")
            continue
        all_values = set().union(*found.values())
        if len(all_values) == 1:
            print(f"PASS: {metric} 一致：{sorted(all_values)[0]}")
        else:
            detail = "; ".join(f"{k}={sorted(v)}" for k, v in sorted(found.items()))
            failures.append(f"{metric} 取值冲突：{sorted(all_values)}（{detail}）")

    for doc, marker in REQUIRED_SECTIONS:
        body = "\n".join(texts[doc])
        if re.search(r"^" + re.escape(marker), body, re.MULTILINE):
            print(f"PASS: {DOCS[doc].name} 含章节 {marker}")
        else:
            failures.append(f"{DOCS[doc].name} 缺少章节 {marker}")

    if failures:
        for f in failures:
            print(f"FAIL: {f}", file=sys.stderr)
        print("[doc-consistency] 有未通过项", file=sys.stderr)
        return 1
    # **自报覆盖面**：把"这次实际对账了几项"打出来。文档里不要再手写这个数字——
    # 我刚刚就因为手写"11 项"而说错了（实际是 13 项：五套测试 + parity + 两组冻结集合 + bot 两处计数 + 三个文件行数 + Net LOC）。
    if _SKIPPED:
        print(f"[doc-consistency] 全部通过（交叉核对全绿；现实对账**{len(_CHECKED)} 项已对、"
              f"跳过 {len(_SKIPPED)} 项**：" + "、".join(_SKIPPED) + "）")
    else:
        print(f"[doc-consistency] 全部通过（含全部现实对账 {len(_CHECKED)} 项，无跳过）")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
