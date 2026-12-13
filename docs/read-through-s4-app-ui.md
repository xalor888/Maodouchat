# Maodouchat Android App UI 只读通读审计报告（切片 S4）

> **审计性质**：严格只读静态通读（不改任何生产代码、测试、构建文件、主题 token；不运行模拟器、仪器测试或全量 Gradle）。
> **基线提交**：`origin/main` @ `0f59d95e4`（分支 `xalor888/md-read-s4`）。
> **审计范围**：`app/src/main/java/com/maodouchat/ui/**` 全部生产 Kotlin 源码，按需只读核对 `MainActivity.kt`、ViewModel/Coordinator 及 `:domain:*` 接线。
> **去重声明**：通读前已对照 `docs/full-project-refactor-checklist.md`（§7 U01–U07、§8 P01–P10）、`docs/chatdetail-audit.md`、`docs/chatdetail-media-audit.md`、`docs/chatdetail-remainder-audit.md`、`docs/explore-audit.md`、`docs/settings-secondary-audit.md`、`docs/contacts-audit.md`、`docs/telegram-parity.md`、`docs/defects-audit.md`、`docs/feature-inventory.md` 以及 `call-secretchat`/`group-members`/`notif-search-media` 既有审计结论；本文**不重复**已追踪或已修复项，仅报告本次新确证缺陷、已有修复的残余/回归缺口，以及与历史度量/清单的实测偏差。

---

## 1. 已有线索核实与全模块度量

### 1.1 范围与规模实测（含与任务书口径差异说明）

```sh
python3 - <<'PY'
import os
ui_root = "app/src/main/java/com/maodouchat/ui"
subs = {}
tf = tl = 0
for dp, _, fns in os.walk(ui_root):
    for fn in fns:
        if not fn.endswith(".kt"): continue
        p = os.path.join(dp, fn)
        rel = os.path.relpath(p, ui_root)
        top = rel.split(os.sep)[0]
        sub = f"screen/{rel.split(os.sep)[1]}" if top == "screen" else top
        n = sum(1 for _ in open(p, encoding="utf-8"))
        tf += 1; tl += n
        subs[sub] = (subs.get(sub, (0, 0))[0] + 1, subs.get(sub, (0, 0))[1] + n)
        subs[f"_top_{top}"] = (subs.get(f"_top_{top}", (0, 0))[0] + 1, subs.get(f"_top_{top}", (0, 0))[1] + n)
print(f"TOTAL ui/: {tf} files / {tl} lines")
for k in sorted(subs): print(f"  {k}: {subs[k][0]} files / {subs[k][1]} lines")
PY
```

| 子目录 | 文件数 | 行数 | 备注 |
|---|---:|---:|---|
| `ui/screen/chatdetail/` | 214 | 31,442 | 最大子域（含 `group/` 子包） |
| `ui/screen/settings/` | 71 | 13,250 | 含主题编辑器/工作台、TOTP、Bot、法证水印 |
| `ui/screen/chatlist/` | 49 | 6,749 | 会话列表、全局搜索、文件夹、通知中心 |
| `ui/screen/explore/` | 36 | 6,816 | 动态流、发帖、评论、图片查看器、附近的人 |
| `ui/screen/contacts/` | 20 | 3,974 | 通讯录、扫码、名片二维码、公开资料页 |
| `ui/screen/call/` | 16 | 2,517 | 音视频通话、群通话、通话记录 |
| `ui/screen/login/` | 11 | 1,523 | 登录/注册/找回密码、认证错误策略 |
| `ui/screen/groupplay/` | 9 | 1,993 | 投票/签到/接龙/PK |
| `ui/screen/ai/` | 8 | 927 | Maodou Agent 对话、工具审批卡片 |
| `ui/screen/lock/` | 3 | 830 | 应用锁门闩、PIN 锁屏、伪装假聊天 |
| **`ui/screen/` 小计** | **437** | **70,021** | |
| `ui/component/` | 63 | 10,809 | 消息气泡、全屏相册、头像、玻璃顶栏、Mochi 封装 |
| `ui/theme/` | 22 | 3,674 | 配色、设计 token、动效、LiquidGlass 原语 |
| `ui/navigation/` | 12 | 1,691 | 顶层路由、Tab 分页、双栏宿主页、来电路由 |
| `ui/layout/` | 2 | 335 | 窗口分级与可拖拽双栏分割布局 |
| **`ui/**` 实测总计** | **536** | **86,530** | |

> **口径核实**：任务书给出“545 文件 / 87,203 行”，差额为 9 个**不在 `ui/` 下**但路径/文件名含 `ui` 的非 UI 文件（如 `QuickReply*`、`PostLoginGuidePreferences`、`QuickPhrasePreferences`、`ChatQuietHoursStore`、`AiProfileBuild`）。`ui/**` 真实总计为 **536 文件 / 86,530 行**（按五个一级子目录相加 `437+63+22+12+2 = 536` 与任务书细分完全一致）。

### 1.2 历史线索与关键指标实测

| 历史线索 / 检查项 | 记忆 / 历史值 | `0f59d95e4` 实测值 | 核实结论 |
|---|---|---|---|
| Mochi 外部依赖引用 | “197 处外部引用全在 settings” | 外部 `ui.feice.mochi.*` import 仅 **4 文件 / 29 条**（`ui/component/mochi/MaodouMochi{Controls,Feedback,List}.kt` + `ui/theme/Theme.kt`）；内部 `ui.component.mochi.*` 封装已被 **111 个 screen 文件**引用：`chatdetail` 36、`settings` 30、`explore` 19、`chatlist` 17、`contacts` 9；而 `ai`/`call`/`groupplay`/`lock`/`login` 为 **0** | **已过时**：已收敛经封装层出仓并推广到 5 个主域，但 5 个次域仍 100% 裸 Material3 |
| `ui/` 硬编码 `.dp` | “2,724 处” | **380 处**（`theme/` token 定义占 **175**；`theme/` 外剩余 **205**：`component` 108、`chatdetail` 22、`explore` 16、`chatlist` 14、`settings` 9、`ai` 8、`call` 8、`groupplay` 7、`contacts` 5、`lock` 5、`navigation` 2、`login` 1、`layout` 0） | **大幅下降，但引入副作用**：批量替换留下 **33 处**语义错位（将 `MaodouDesign.Elevation.*` 当 `strokeWidth`/`padding`/`spacedBy`/`BorderStroke` 使用，见 C-22） |
| `ui/` 硬编码 `Color(0x...)` | “89 处合法在 ThemeEditorPresets.kt” | 共 **676 处 / 17 文件**：`theme/` 占 473；`ThemeEditorPresets.kt`(73) + `ThemeColorPickerDialog.kt`(16) 合计 **89 处**；**其余 114 处**落在 `theme/` 与主题编辑器外（`MarkdownInlineParser.kt` 67、`BubbleThemeTokens.kt` 22、`screen/call/*` 19、`LiquidBottomTabs.kt` 2、`ParticleDeleteEffect.kt` 1、`UnifiedBubbleChrome.kt` 1）；另有 `Color.<Named>` 在 `theme/` 外 **166 处 / 44 文件** | **部分准确**：89 处是 `ThemeEditorPresets` + `ThemeColorPickerDialog` 之和；此外还有 114 处散落于组件与通话页 |
| 静态浅色 `Color.kt` 常量误用 | 未记录 | `theme/` 外 **16 文件** import 静态 `OnSurface`/`Surface`/`Divider`（其中 **14 文件**直接用静态浅色 `OnSurface = Color(0xFF191C1D)`，深色模式黑字压黑底，见 C-07） | **新发现系统性缺陷** |
| `collectAsState()` vs `WithLifecycle` | 未记录 | `ui/` 中裸 `collectAsState()` **35 处** vs `collectAsStateWithLifecycle()` **37 处** | 多数为单例偏好 `StateFlow`，但含 2 处高频 `VoicePlayer.state`（见 C-15） |
| `Lazy*` 列表缺 `key=` | 未记录 | 全 `ui/` 仅 **1 处**缺失：`SettingsTotpDialog.kt:104`（`items(backupCodes.orEmpty())`） | 整体纪律极好，仅此 1 处漏网 |
| `ClipDescription.EXTRA_IS_SENSITIVE` | 未记录 | 全 `app/src/main/` **0 处** | TOTP 密钥与 Bot Bearer Token 均明文暴露于 Android 13+ 剪贴板浮层（见 C-10） |
| `ui/` 硬编码中文字符串 | 未记录 | 代码字面量 **42 处**（排除注释）：`AuthErrorPolicy.kt` 与 `SettingsServerErrorText.kt` 属服务端错误匹配词典；`MediaLocationStickerBubbles.kt:88` / `MediaCenterCategoryLists.kt:196` 匹配 `"当前位置"`；`ChatDetailTranslationOptions.kt:8` 为 `"中文"` 翻译目标名；**`FakeChatScreen.kt:211-219` 9 条直接向用户展示的硬编码中文**（见 C-18） | 英文环境下假聊天直接穿帮 |
| `SemanticsAuditTest` 覆盖边界 | “只统计已放置节点，勿用静态正则判 a11y” | **核实属实**：`app/src/androidTest/java/com/maodouchat/ui/screen/config/SemanticsAuditTest.kt:64-85,732-775` 跳过 `bounds.width<=0 \|\| height<=0` 未放置节点；且触控目标校验读 `node.touchBoundsInRoot`，Compose Material3 控件 `minimumInteractiveComponentSize` 使 `<48dp` 断言结构性难以触发，且测试多仅覆盖空态 | 不能把 `SemanticsAuditTest` 全绿当成无障碍无缺陷 |

关键测量命令（均在 `app/src/main/java/com/maodouchat/ui` 实测）：

```sh
# 1. collectAsState vs collectAsStateWithLifecycle
grep -rn '\.collectAsState(' app/src/main/java/com/maodouchat/ui | wc -l          # 35
grep -rn '\.collectAsStateWithLifecycle(' app/src/main/java/com/maodouchat/ui | wc -l  # 37

# 2. EXTRA_IS_SENSITIVE 全 app 检索
grep -rn 'EXTRA_IS_SENSITIVE' app/src/main | wc -l                               # 0

# 3. 静态浅色 OnSurface/Surface/Divider 在 theme/ 外引用
grep -rn '^import com\.maodouchat\.ui\.theme\.\(OnSurface\|Surface\|Divider\)' \
  app/src/main/java/com/maodouchat/ui --exclude-dir=theme                        # 16 files (14 OnSurface)

# 4. MaodouDesign.Elevation 语义误用
grep -rnE '(padding|spacedBy|strokeWidth|width|height|size|border|Spacer).*MaodouDesign\.Elevation\.' \
  app/src/main/java/com/maodouchat/ui | wc -l                                    # 33
```

---

## 2. 模块结构与依赖关系

### 2.1 分层与入口拓扑

```
MainActivity (497L)
 └─ MaodouchatTheme (ui/theme/Theme.kt — 主题/动效/LiquidGlass/ChatPalette 根 Provider)
     └─ AppLockGate (ui/screen/lock/ — 应用锁 / 伪装假聊天拦截层)
         └─ MaodouchatNavGraph (ui/navigation/NavGraph.kt)
             ├─ LoginRoute (screen/login/)
             ├─ MainContainerRoute (navigation/MainContainerRoute.kt)
             │   ├─ Compact: HorizontalPager(MainTabPager) + LiquidBottomTabs
             │   └─ Expanded: AdaptiveTwoPaneLayout(ui/layout/) + NavigationRailBar
             │       ├─ Left: MainTabPager (ChatList / Contacts / Explore / Settings)
             │       └─ Right: TwoPaneDetailHost (嵌套 NavHost → ChatDetail)
             ├─ ChatDestinations (ChatDetail / GroupDetail / GroupEdit / GroupInviteQr / MediaCenter / Starred / AiTasks)
             ├─ CallDestinations & CallNavigation (去电 / 来电 / 通话记录)
             ├─ ContactsDestinations / ExploreDestinations / GroupPlayDestinations / SettingsDestinations / AiDestinations
             └─ 共享层: ui/component/ (气泡、全屏查看器、头像、Mochi 封装) + ui/theme/ (Token、Glass、Motion)
```

### 2.2 架构健康度概览

- **正面演进**：`ui/` 中对 `AppDatabase`/`secretChatDao`/`MaodouchatApp` 的直接持久化访问已由 `ClientArchitectureTest` 压至 0；`ChatDetailScreen.kt` 收敛为 42 行入口，`ChatDetailViewModel.kt` 由清单记载的 3,131 行瘦身至 641 行（102 个方法，装配收拢到 821 行的 `ChatDetailDeps.kt`）；全 `ui/` 几乎所有 `Lazy*` 列表都带稳定 `key` 与 `contentType`。
- **结构性短板**：
  1. **密聊/PIN 隐私防护分散在页面侧**（`ChatDetailWindowPrivacyEffects`、`FullscreenMediaGalleryDialog`、`ChatDetailFullscreenMedia`、`MediaCenterScreen`、`StarredMessagesScreen`、`AiTasksScreen`、`ChatListScreenDialogs`），缺乏统一的“窗口安全 + 导出/复制/外部打开门禁”，导致多处旁路泄漏（C-02、C-03、C-04、C-09）。
  2. **Navigation Compose 2.7.7 + `launchSingleTop` 与无 key `viewModel()` 冲突**，叠加多组未用 `rememberUpdatedState` 的协程/副作用，引发来电接听闪退、双栏切会话粘滞、Tab 指示器卡死（C-01、C-05、C-08）。
  3. **多套并行 UI 机制未收口**：两套全屏媒体查看器（`ChatDetailFullscreenMedia` vs `FullscreenMediaGalleryDialog`）、两套 TOTP 管理界面（`TotpSetupDialog` vs `SettingsTotpSection`）、两套设计 token（`MaodouDesign` vs 死代码 `MaodouDesignTokens`）、三套玻璃原语（`glassSurface` / `liquidGlass` / `FloatingGlassTopBar`）各自为政，维护成本与回归面大。

---

## 3. 确证缺陷清单

> 严重度约定：**P0** = 主流程断裂、安全/密聊隐私实质性击穿；**P1** = 核心体验/暗黑模式不可读/功能失效/合规隐患；**P2** = 性能劣化、无障碍/国际化缺口、状态管理缺陷、死代码。

### 3.1 P0：主流程断裂与密聊/安全防线击穿

#### C-01【P0】来电接听后立即自动退出页面并挂断通话
- **位置**：`app/src/main/java/com/maodouchat/ui/navigation/CallNavigation.kt:53,72,95-98`（对照 `domain/calls/src/main/kotlin/com/maodouchat/domain/calls/IncomingCallCoordinator.kt:22-37,60-67`）
- **关键代码**：
```kotlin
// CallNavigation.kt:53
val incomingCall = IncomingCallCoordinator.peekPending()
...
// CallNavigation.kt:71-73 (LaunchedEffect(pendingAccept))
viewModel.answerCall(...)
IncomingCallCoordinator.consumePending() // 将 IncomingCallCoordinator._pending 置 null
...
// CallNavigation.kt:95-98
if (incomingCall == null) {
    LaunchedEffect(Unit) { navController.popBackStack() }
    return
}
```
- **成因与影响**：`incomingCall` 在每次重组时直接调用无 `remember` 的 `IncomingCallCoordinator.peekPending()`。用户点击接听后，`LaunchedEffect(pendingAccept)` 调用 `answerCall(...)` 并紧接着调用 `consumePending()` 清空 `_pending`。随后 `viewModel.callState` 切换为 `CONNECTING`/`CONNECTED` 触发重组，`:53` 立刻读到 `null`，命中 `:95-98` 执行 `navController.popBackStack()`，把 `INCOMING_CALL` 路由弹出、销毁 `CallViewModel` 并挂断刚接通的通话。此外 `IncomingCallRoute` 缺少 `BackHandler`（去电页 `CallDestinations.kt:97` 有保护），系统返回键可直接退毁通话页。
- **修复方向**：用 `remember(entry.id) { IncomingCallCoordinator.peekPending() }` 固定路由生命周期内的来电快照，或仅在 `callState == IDLE && !pendingAccept` 且 `incomingCall == null` 时才 `popBackStack()`；同时补齐 `BackHandler`。

#### C-02【P0】`MediaCenterViewModel` 首帧刷新即清空 `isSecretChat`，导致密聊媒体中心防导出、盲水印与禁磁盘缓存全部失效，且视频/文件/链接直出外部应用
- **位置**：
  - `app/src/main/java/com/maodouchat/ui/screen/chatdetail/MediaCenterScreen.kt:85-89,104,135,142,181-198,234-239`（`MediaCenterUiState.isSecretChat` 默认 `false`，见 `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/MediaCenterModels.kt:42`）
  - `app/src/main/java/com/maodouchat/ui/screen/chatdetail/MediaCenterContentGrid.kt:90-91,127-137`
  - `app/src/main/java/com/maodouchat/ui/screen/chatdetail/MediaCenterCategoryLists.kt:77,252`
- **关键代码**：
```kotlin
// MediaCenterScreen.kt:104 -> 先写入 isSecretChat = secret (true)
_uiState.update { it.copy(isChatLocked = false, chatName = displayName, isSecretChat = secret) }
observeMedia(displayName)

// MediaCenterScreen.kt:191-198 -> Room Flow 首帧回调直接 new 新对象，漏传 isSecretChat，被重置为 false！
_uiState.update {
    MediaCenterUiState(
        items = buildMediaCenterItems(messages),
        isLoading = false,
        isChatLocked = false,
        chatName = displayName,
    )
}
```
```kotlin
// MediaCenterContentGrid.kt:90-91 & MediaCenterCategoryLists.kt:77（未检查 secretChatId）
if (message.type == MessageType.VIDEO) {
    openLocalContent(context, message.parsedContent(), message.parsedMeta().fileMimeType)
}
// openLocalContent 通过 FileProvider + FLAG_GRANT_READ_URI_PERMISSION 调起外部 ACTION_VIEW 应用
```
- **成因与影响**：
  1. 密聊打开媒体中心（或群详情内嵌媒体 Tab）后，Room Flow 立即触发一次 emission，`:191-198`（及锁定分支 `:181-188`）未保留 `it.isSecretChat`，瞬间把 `isSecretChat` 抹回 `false`。连锁击穿四层防线：`saveMessageMedia`/`shareMessageMedia` 绕过 `MediaExportResult.SecretBlocked` 允许随意保存到相册/分享；整页盲水印 `secretPagePayload` 变为 `null`；网格缩略图 `gridSecretPayload` 变为 `null`（既无盲水印又恢复 Coil 明文落盘缓存）；传给 `FullscreenMediaGalleryDialog` 的 `isSecretChat` 也变成 `false`。
  2. 即便不触发上述抹零，`MediaGrid` 点视频与 `FileList` 点文件仍直接调用 `openLocalContent` 把解密后的本地密聊文件经 `FileProvider` 授权给第三方播放器/文档应用；`LinkList` 点链接（`:252`）也绕过 `SECRET_EXTERNAL_LINK_BLOCK`。
  3. `MediaCenterViewModel.init`（`:86`）标记 `SecretChatSession.markSurfaceActive(chatId)` 后在 `onCleared()` 从未清理，退出密聊媒体中心后标记残留。
- **修复方向**：`:181-198` 改为 `it.copy(...)` 保留 `isSecretChat`；密聊下禁止 `openLocalContent` 外跳（视频改走内置受保护播放器，文件阻断或仅内预览）且 `LinkList` 接入 `SECRET_EXTERNAL_LINK_BLOCK`；`onCleared()` 清理 surface marker。

#### C-03【P0】聊天页与媒体中心两套全屏媒体查看器全部击穿密聊 `FLAG_SECURE`、盲水印与禁盘缓存
- **位置**：
  - `app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailFullscreenMedia.kt:71-95,215-244`（由 `ChatDetailLowerDialogHost.kt:208,216` 调用）
  - `app/src/main/java/com/maodouchat/ui/component/FullscreenMediaGalleryDialog.kt:123-134,152-157`（由 `MediaCenterCategoryContent.kt:163` 调用）
  - `app/src/main/java/com/maodouchat/ui/component/ZoomableAsyncImage.kt:110-118` + `OwnerScopedImageKeys.kt:68-72`
- **关键代码**：
```kotlin
// FullscreenMediaGalleryDialog.kt:123-134
val window = (context as? Activity)?.window
DisposableEffect(isSecretChat) {
    if (isSecretChat && window != null) {
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
    onDispose {
        if (isSecretChat && window != null) {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) // 误清底层 Activity 的 FLAG_SECURE！
        }
    }
}
```
- **成因与影响**：
  1. Compose `Dialog` 拥有独立的 `DialogWindow`，不继承宿主 `Activity.window` 的 `FLAG_SECURE`。
  2. 聊天页全屏图片/视频查看器（`ChatDetailFullscreenMedia.kt` 的 `FullscreenImageDialog` 与 `FullscreenVideoDialog`）**完全未设置 `FLAG_SECURE`**，在密聊点开任意大图/视频即可自由截屏与录屏。
  3. 媒体中心全屏相册（`FullscreenMediaGalleryDialog.kt:123-134`）虽然写了 `FLAG_SECURE`，但错设在 `(context as? Activity)?.window` 而非 `(LocalView.current.parent as? DialogWindowProvider)?.window`——导致弹窗本身依然可截屏，且关闭弹窗时 `onDispose` 调用 `window.clearFlags(FLAG_SECURE)` **反向拆除了底层密聊页乃至全局防截屏开关的 `FLAG_SECURE`**。
  4. 两处全屏查看器（`ChatDetailFullscreenMedia.kt:91-95` 与 `FullscreenMediaGalleryDialog.kt:152-157`）都向 `ZoomableAsyncImage` 传入裸 URI 字符串，`ZoomableAsyncImage.kt:112-117` 调用 `OwnerScopedImageKeys.request(..., secretPayload = null)`，导致密聊原图既不叠加频域盲水印，又跳过 `DiskCachePolicy.DISABLED` 将明文原图写入 Coil 磁盘缓存。
- **修复方向**：为两套 `Dialog` 统一在 `DialogWindowProvider.window` 上按 `isSecretChat || globalScreenSecure` 设置 `FLAG_SECURE`（禁止触碰 Activity window）；`ZoomableAsyncImage` 接受 `secretPayload` 透传给 `OwnerScopedImageKeys.request`。

#### C-04【P0】密聊复制/转发防线两处旁路（语音转写 + 星标消息），且三处 `ChatLockGate` 漏挂 `FLAG_SECURE`
- **位置**：
  - `app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailMessageCopyActions.kt:200-210`
  - `app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailTimelineSection.kt:126-130`
  - `app/src/main/java/com/maodouchat/ui/screen/chatdetail/StarredMessagesScreen.kt:117-124,212-216`
  - `app/src/main/java/com/maodouchat/ui/screen/chatdetail/MediaCenterScreen.kt:241-260`、`AiTasksScreen.kt:99-118`
- **关键代码**：
```kotlin
// ChatDetailMessageCopyActions.kt:199-209 (isMessageCopyable 守卫已在 L199 闭合！)
    }
    if (message.type == MessageType.VOICE && !voiceTranscript.isNullOrBlank()) {
        TextButton(onClick = {
            clipboard.setPrimaryClip(ClipData.newPlainText(chatClipboardTranscriptLabel, voiceTranscript))
```
```kotlin
// StarredMessagesScreen.kt:212-216 (无 isSecretChat / SECRET_COPY_BLOCK 检查)
onCopy = {
    clipboard.setPrimaryClip(ClipData.newPlainText(..., starredCopyPreview))
```
- **成因与影响**：
  1. 开启 `SECRET_COPY_BLOCK` 的密聊中，普通文本复制被拦截，但语音消息的转写文本可通过气泡按钮（`ChatDetailTimelineSection.kt:126`）与长按菜单（`ChatDetailMessageCopyActions.kt:200`，位于 `isMessageCopyable` 块之外）直接复制到系统剪贴板；星标页长按（`StarredMessagesScreen.kt:212`）同样无密聊门禁。
  2. `ChatDetailWindowPrivacyEffects.kt:38-46` 专门为 PIN 输入页 `ChatLockGate` 调用 `MainActivity.notifyChatLockSurfaceChanged(true)` 开启 `FLAG_SECURE`，但 `MediaCenterScreen.kt:241`、`StarredMessagesScreen.kt:117`、`AiTasksScreen.kt:99` 渲染同一 `ChatLockGate` 时均漏调该通知，全局防截屏关闭时三处 PIN 输入页可被录屏窃取。
- **修复方向**：将语音转写复制与星标复制纳入 `SECRET_COPY_BLOCK` 门控；把 `notifyChatLockSurfaceChanged` 下沉到 `ChatLockGate` 内部 `DisposableEffect` 统一兜底。

#### C-05【P0】平板/折叠屏双栏切会话与单聊跳转密聊复用旧 `ChatDetailViewModel`（界面冻结在上一会话），且双栏丢 `messageId` 与回调
- **位置**：
  - `app/src/main/java/com/maodouchat/ui/navigation/MainContainerRoute.kt:229`
  - `app/src/main/java/com/maodouchat/ui/navigation/AdaptiveChatDetailDestination.kt:33-59,75`
  - `app/src/main/java/com/maodouchat/ui/navigation/TwoPaneDetailHost.kt:75-128`
  - `app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailScreen.kt:23` + `ChatDetailViewModel.kt:36`
- **关键代码**：
```kotlin
// MainContainerRoute.kt:229
detailNavController.navigate(Routes.chatDetailTwoPane(chatId)) { launchSingleTop = true }
// AdaptiveChatDetailDestination.kt:75
navController.navigate(Routes.chatDetail(secretChatId)) { launchSingleTop = true }
// ChatDetailViewModel.kt:36
val chatId: String = savedStateHandle["chatId"] ?: "" // 仅在 init 读取一次
```
- **成因与影响**：项目使用 Navigation Compose `2.7.7`（`app/build.gradle.kts:342`），同路由模式（`chat/{chatId}`）配合 `launchSingleTop = true` 会复用当前栈顶 `NavBackStackEntry` 及其 `ViewModelStore`（仅更新 `arguments`）。`ChatDetailScreen` 使用无 `key` 的 `viewModel()`，且 `ChatDetailViewModel` 只在构造函数里读取一次 `savedStateHandle["chatId"]`，导致：
  1. 双栏模式在左栏点击会话 B 时，右栏仍展示会话 A 的消息与发送目标；
  2. 手机端在普通单聊内点击“发起密聊”（`AdaptiveChatDetailDestination.kt:75`）以 `launchSingleTop = true` 跳转同一 `CHAT_DETAIL` 路由时，同样复用普通单聊的 `ChatDetailViewModel`，用户以为进了密聊实际发到普通会话！
  3. 附属缺口：`AdaptiveChatDetailDestination.kt:33-59` 在 Expanded 模式下跳转 `chatDetailTwoPane(chatId)` 丢弃了 `messageId`（通知/搜索/星标跳特定消息失效）；`TwoPaneDetailHost.kt:85-127` 未向 `ChatDetailPaneContent` 传入 `onOpenProfile` 与 `onOpenCallHistory`（且 `ChatDetailTimelineItems.kt:297,305` 对非空 lambda 做了恒真 `if (onOpenProfile != null)` 判空，点击名片/发送者彻底无响应无提示）。
- **修复方向**：为 `ChatDetailScreen` 传 `viewModel(key = chatId)` 或移除同路由不同 `chatId` 时的 `launchSingleTop = true`（改用 `popUpTo` 替换）；双栏路由补传 `messageId`、`onOpenProfile`、`onOpenCallHistory`。

---

### 3.2 P1：安全门禁绕过、状态与生命周期缺陷、深浅色不可读

#### C-06【P1】通话画中画 `setAutoEnterEnabled(true)` 只开不关：挂断后按 Home 整应用误进 PiP
- **位置**：`app/src/main/java/com/maodouchat/ui/screen/call/CallScreen.kt:211-228`、`app/src/main/java/com/maodouchat/MainActivity.kt:363-371`
- **关键代码**：
```kotlin
// CallScreen.kt:223 & MainActivity.kt:369
builder.setAutoEnterEnabled(true).setSourceRectHint(rect)
activity.enterPictureInPictureMode(builder.build())
```
- **成因与影响**：全仓库仅此两处调用 `setAutoEnterEnabled(true)`，**零处**调用 `setPictureInPictureParams(...setAutoEnterEnabled(false))`。在 Android 12+（API 31+），用户只要在一次通话中点最小化或按 Home 进入过 PiP，通话结束后 `MainActivity` 的 PiP 参数仍保持 `autoEnterEnabled = true`，后续在聊天列表、设置、甚至密聊/登录页按 Home 都会自动缩进画中画小窗。
- **修复方向**：在 `CallScreen` 的 `DisposableEffect` `onDispose` 及 `MainActivity` 路由离开 `CALL`/`INCOMING_CALL` 时，调用 `setPictureInPictureParams(Builder().setAutoEnterEnabled(false).build())`。

#### C-07【P1】深浅色双面文字不可读：14 文件引用静态浅色 `OnSurface` + 浅色模式气泡外元信息用 80% 白色
- **位置**：
  - **深色模式不可读（14 文件 import 静态 `OnSurface = Color(0xFF191C1D)`）**：
    - 气泡层：`ui/component/MediaVoiceBubble.kt:284,433`、`FileMessageRenderer.kt:138`、`MediaLocationStickerBubbles.kt:154`、`TextMessageBubble.kt:214,224,426,520,553`
    - 聊天页输入框/弹窗层（10 文件）：`ChatSearchBar.kt:109-110`、`ChatDetailMessageDialogs.kt:100-101`、`ChatDetailSafetyCode.kt:166-167`、`ChatDetailReadReceiptsSheet.kt:175-176`、`ChatDetailTextAssistDialogs.kt:89-90`、`ChatDetailAiSummaryDialogs.kt:152,231-232`、`ChatDetailComposerMessageDialogs.kt:78,92-93`、`ChatDetailComposerTimingDialogs.kt:75,152`、`ChatDetailContactCards.kt:283`、`ChatDetailScheduleDialogs.kt:158`
  - **浅色模式不可读**：`ui/component/TextMessageBubble.kt:594-649`（`:602,611,627,636`）与 `ui/component/BubbleTimeHelpers.kt:58`
- **关键代码**：
```kotlin
// ChatSearchBar.kt:109-110 (以及其余 9 个 chatdetail 弹窗/输入框)
focusedTextColor = OnSurface,   // Color(0xFF191C1D) 硬编码近黑色！
unfocusedTextColor = OnSurface,

// TextMessageBubble.kt:594-636 (该 Row 渲染在气泡外侧浅色聊天背景上！)
color = if (isOwnMessage) LocalSentBubbleContentSecondary.current else TextHint // 0xCCFFFFFF 半透白字压浅灰背景！
```
- **成因与影响**：深色模式下（背景 `#161A20`/`#1E2229`），对方语音时长/转写、文件名、位置标题、群玩法/翻译/安全警告，以及聊天搜索框、消息编辑框、安全码输入框、已读筛选框输入的文字全部呈现近黑色，几乎不可辨认；反之浅色模式下，自己发送消息的气泡外底栏（星标、静音、Markdown 时间、“已编辑”、阅后即焚倒计时）误用气泡内白字 token `LocalSentBubbleContentSecondary`（`0xCCFFFFFF`），在浅色背景上几乎隐形。
- **修复方向**：14 文件全部将静态 `OnSurface` 替换为 `MaterialTheme.colorScheme.onSurface`（同批次清理 `Avatar.kt:168` 静态 `Surface` 与 `AdaptiveLayout.kt:224` 静态 `Divider`）；气泡外底栏统一使用 `LocalChatPalette.current.textHint` / `textSecondary`。

#### C-08【P1】`MainTabPager` 闭包捕获陈旧 `selectedTab`，左滑回“聊天”后底栏高亮卡死且在“设置”页锁死手势
- **位置**：`app/src/main/java/com/maodouchat/ui/navigation/MainTabPager.kt:69-73`（联动 `MainContainerRoute.kt:265`）
- **关键代码**：
```kotlin
LaunchedEffect(pagerState) {
    snapshotFlow { pagerState.settledPage }.collect { page ->
        if (page != selectedTab) onSelectedTabChange(page)
    }
}
```
- **成因与影响**：`LaunchedEffect(pagerState)` 仅在初始化启动一次，捕获初始 `selectedTab = 0`。当用户点底栏切到第 1/2 页，再手势滑回第 0 页（Chats）时，`page (0) != selectedTab (0)` 恒为 `false`，`onSelectedTabChange(0)` 被跳过——页面已回到 Chats，但底栏高亮卡在旧 Tab；若 `selectedTab` 停在 `SETTINGS(3)`，还会把 `userScrollEnabled = selectedTab < MainTab.SETTINGS` 锁死为 `false`。
- **修复方向**：使用 `val currentSelectedTab by rememberUpdatedState(selectedTab)`，并比较 `if (page != currentSelectedTab)`。

#### C-09【P1】会话列表长按菜单对密聊/PIN 锁会话多处泄密并绕过 `SensitiveActionGate`，且 E2EE 身份变化标记仍用 `participants.firstOrNull()`
- **位置**：
  - `app/src/main/java/com/maodouchat/ui/screen/chatlist/ChatListScreenDialogs.kt:111-160,224-239`（对接 `domain/conversation/src/main/kotlin/com/maodouchat/domain/conversation/ChatListLocalCleanupCoordinator.kt:26-48`）
  - `app/src/main/java/com/maodouchat/ui/screen/chatlist/ChatListContent.kt:385`
- **关键代码**：
```kotlin
// ChatListScreenDialogs.kt:124, 150, 231-234
val name = chat.copyableName() // 密聊直接暴露真实对方昵称到剪贴板
...
// 清空本地历史确认弹窗：密聊暴露真实名称，且直接调用 clearLocalChatHistory 绕过 PIN 锁与 SensitiveActionGate
viewModel.clearLocalChatHistory(chat.id)

// ChatListContent.kt:385
identityChanged = !chat.isGroup && chat.participants.firstOrNull()?.id in state.identityChangedUserIds,
```
- **成因与影响**：
  1. 会话列表长按密聊或 PIN 锁会话时：可“复制名称”泄露真实联系人名、“查看资料”直达真实对方资料页、“清空本地聊天记录”在弹窗里展示真实名称并直接擦除本地明文（既不验 PIN 锁也不走 `ChatDetailRouteEntryDialogs.kt:28` 的 `SensitiveActionGate`）。
  2. `ChatListContent.kt:385` 仍取 `participants.firstOrNull()?.id` 而非 `ChatPeerPolicy.peer(chat, currentUserId)?.id`，若当前用户是单聊 `participants[0]`，对方密钥变更警示红标将被静默吞掉。
- **修复方向**：长按菜单按 `isSecret`/`isLocked` 收敛操作项（清空历史须经 PIN 验证或 `SensitiveActionGate`）；`:385` 改用 `ChatPeerPolicy.peer`。

#### C-10【P1】TOTP 管理双 UI 冲突、`TotpSetupDialog` 禁用 2FA 绕过 `SensitiveActionGate`、敏感凭据复制零 `EXTRA_IS_SENSITIVE`
- **位置**：
  - `app/src/main/java/com/maodouchat/ui/screen/settings/SettingsAccountSecurityScreen.kt:174,219`
  - `app/src/main/java/com/maodouchat/ui/screen/settings/SettingsTotpDialog.kt:104,139,203-214`
  - `app/src/main/java/com/maodouchat/ui/screen/settings/SettingsTotpSection.kt:148,170`
  - `app/src/main/java/com/maodouchat/ui/screen/settings/DeveloperBotsScreen.kt:216`
- **关键代码**：
```kotlin
// SettingsAccountSecurityScreen.kt:174 & 219 — 同一页面挂载两套互不同步的 TOTP UI
if (showTotpDialog) TotpSetupDialog(...)
...
SettingsTotpSection(userId = state.userId)

// SettingsTotpDialog.kt:203-214 — 禁用 TOTP 无 SensitiveActionGate 二次验证、也无 enabled = confirmEnabled 校验！
TextButton(onClick = {
    scope.launch {
        AccountSecurityNetworkRepository().disableTotp(token, confirmCode.trim()) ...
```
- **成因与影响**：
  1. 账号安全页同时存在 `TotpSetupDialog` 与 `SettingsTotpSection` 两套独立维护网络状态的组件，在一处启用/禁用不会刷新另一处，且两者均绕过清单 P05 宣称已落地的 `TotpCoordinator`（后者全仓 0 生产调用）。
  2. `TotpSetupDialog` 的禁用按钮既不调 `SensitiveActionGate.confirm(DISABLE_TOTP)`，也不检查 `confirmCode` 长度（与 `SettingsTotpSection` 行为割裂）。
  3. TOTP 密钥、`otpauth://` URI、恢复码及一次性 Bot Bearer Token（`DeveloperBotsScreen.kt:216`）全部明文写入剪贴板，全 app 0 处设置 `ClipDescription.EXTRA_IS_SENSITIVE = true`，在 Android 13+ 系统剪贴板预览浮层与输入法历史中直接暴露凭据。
- **修复方向**：下线重复入口，将 TOTP UI 统一收敛至 `TotpCoordinator`；封装敏感剪贴板工具类统一附加 `EXTRA_IS_SENSITIVE`。

#### C-11【P1】`LoginViewModel` 登录后置初始化在页面弹出瞬间被 `viewModelScope` 取消
- **位置**：`app/src/main/java/com/maodouchat/ui/screen/login/LoginViewModel.kt:314-328`
- **关键代码**：
```kotlin
_uiState.update { it.copy(isLoading = false, isLoggedIn = true) } // L314: 立刻触发 navController.navigate(MAIN) { popUpTo(LOGIN) { inclusive = true } }
runCatching { PushRegistrationManager.refreshRegistration(getApplication()) }
runCatching { com.maodouchat.push.PushKeepAlive.startIfEnabled(getApplication()) }
...
runCatching { com.maodouchat.crypto.SenderKeyRetryManager.processDueTasks(getApplication()) } // L326-328
```
- **成因与影响**：`:314` 置 `isLoggedIn = true` 后，`LoginScreen` 的 `LaunchedEffect` 立即执行 `popUpTo(Routes.LOGIN) { inclusive = true }` 销毁 `LoginViewModel` 并取消 `viewModelScope`。紧跟其后的推送注册刷新、保活启动、AI 提醒恢复、附件对账、SenderKey 重试在挂起点被中途取消，且 `runCatching` 把 `CancellationException` 静默吞成普通 `Log.w`，导致刚登录时推送与待发密钥任务漏跑。
- **修复方向**：将 L316–328 移入 `applicationScope`（或登录完成回调的 App 级协调器），不要挂在即将销毁的 `LoginViewModel.viewModelScope` 下，并避免 `runCatching` 吞 `CancellationException`。

#### C-12【P1】扫码页后台不释放相机 + 相册选图被强行拉伸成 `1600×1600` 正方形
- **位置**：`app/src/main/java/com/maodouchat/ui/screen/contacts/ScanScreen.kt:150-178`、`ScanScreenState.kt:221-225`
- **关键代码**：
```kotlin
// ScanScreen.kt:150-178 — 仅在 onDispose 调用 pause()，无 LifecycleEventObserver 监听 ON_PAUSE/ON_RESUME
barcodeView.resume()
...
// ScanScreenState.kt:221-225 (API 28+)
val maxSide = 1600
decoder.setTargetSize(maxSide, maxSide) // 强制等宽高 1600x1600，未按 info.size 等比缩放！
```
- **成因与影响**：切后台或锁屏时 `ScanScreen` 仍在导航栈顶，`onDispose` 不触发，相机保持占用（耗电并阻塞系统相机）；API 28+ 从相册识别长截图二维码时，`setTargetSize(1600, 1600)` 破坏纵横比导致二维码畸变识别失败，且解码出的 `Bitmap` 未回收。
- **修复方向**：增加 `LifecycleEventObserver` 在 `ON_PAUSE`/`ON_RESUME` 暂停/恢复 `barcodeView`；按 `info.size` 等比计算 `targetWidth`/`targetHeight` 并在识别后 `recycle()`。

#### C-13【P1】阅后即焚视频打开后重复触发下载 + 聊天长按分享本地文件暴露 `file://` URI 静默失败
- **位置**：
  - `app/src/main/java/com/maodouchat/ui/component/MediaVideoBubble.kt:85-93`（对照 `MediaImageVideoBubbles.kt:104`）
  - `app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailMessageCopyActions.kt:109-117,172-187`
- **关键代码**：
```kotlin
// MediaVideoBubble.kt:85-88 (缺 !viewOnceLocked 守卫)
val needsDownload = remember(presentation.id, attachment?.attachmentId, mediaContent) {
    attachment != null && !localAvailable && !attachment.localPath.isNullOrBlank().not()...
}
// ChatDetailMessageCopyActions.kt:112 (未走 FileProvider，Android 7+ 抛 FileUriExposedException 被 L117 runCatching 吞掉)
putExtra(android.content.Intent.EXTRA_STREAM, contentUri.toUri())
```
- **成因与影响**：阅后即焚视频被点开清除本地文件后，`MediaVideoBubble` 因漏判 `!viewOnceLocked` 会立刻重新触发 `onRequestAttachment` 试图再次下载；长按菜单中“分享消息”（`:109-117`）对 `file://` 路径未转 `FileProvider` URI，在 Android 7+ 静默抛 `FileUriExposedException` 无任何提示；且同一菜单里存在两个重复的分享入口（`:139` `chat_share_message` 与 `:187` `chat_share`），后者还跳过 `WireEnvelopePreviewPolicy.redactedIfWire`，解密失败时会直接把密文信封分享出去。
- **修复方向**：`MediaVideoBubble` 对齐 `ImageBubble` 补 `!viewOnceLocked`；合并两处分享按钮并统一走 `MediaExport.share`（`FileProvider` + 密文脱敏）。

#### C-14【P1】多处主线程同步阻塞 IO / 位图编解码，及 SAF 导出失败误报成功
- **位置**：
  - `app/src/main/java/com/maodouchat/ui/screen/explore/ExploreImageViewer.kt:121-155,180`
  - `app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailFullscreenMedia.kt:167,205,273`
  - `app/src/main/java/com/maodouchat/ui/screen/call/CallHistoryScreen.kt:91`
  - `app/src/main/java/com/maodouchat/ui/screen/chatdetail/group/GroupInviteQrScreen.kt:232-234`
  - `app/src/main/java/com/maodouchat/ui/screen/settings/ThemeEditorScreen.kt:80-100`
  - `app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailComposerSection.kt:151`
- **关键代码**：
```kotlin
// ThemeEditorScreen.kt:92-99 — 主线程同步写 SAF 流，且 runCatching 失败仍置 exportDone = true！
runCatching {
    context.contentResolver.openOutputStream(uri)?.use { ... }
}
exportDone = true

// ChatDetailFullscreenMedia.kt:205, 273 — 组合期内直接调用回调 + 主线程同步保存视频
if (videoContent.isNullOrBlank()) { onDismiss(); return }
...
val saved = com.maodouchat.util.MediaExport.saveToGallery(...) // 无 Dispatchers.IO
```
- **成因与影响**：动态大图保存/分享、全屏视频保存到相册、全屏图片分享、通话记录首次读盘（`CallLogStore.list`）、720×720 群二维码生成、`.attheme` 导入导出均在主线程执行同步磁盘/编解码 IO；`ExploreImageViewer.kt:121` 还在 `cacheDir` 泄漏临时文件，`ExploreImageViewer.kt:180` 与 `ChatDetailComposerSection.kt:151` 无 `inSampleSize` 解码任意大图存在 OOM 风险；`ThemeEditorScreen.kt:98` 导出失败仍向用户展示导出成功。
- **修复方向**：上述 IO/位图任务全部切到 `Dispatchers.IO` 并加 `inSampleSize` 采样上限；`ThemeEditorScreen` 仅在 `isSuccess` 时置 `exportDone = true`；`FullscreenVideoDialog` 将空内容关闭移入 `LaunchedEffect`。

---

### 3.3 P2：重组与帧预算、无障碍、国际化、设计系统与死代码

#### C-15【P2】高频每帧重组与绘制分配（根主题幕布、语音气泡、缩放图、AI 流式光标、聊天底纹、拖拽分割线）
- **位置**：
  - `app/src/main/java/com/maodouchat/ui/theme/Theme.kt:332-336`
  - `app/src/main/java/com/maodouchat/ui/component/MediaVoiceBubble.kt:111,115,156` + `ChatDetailComposerExtras.kt:118`
  - `app/src/main/java/com/maodouchat/ui/component/ZoomableAsyncImage.kt:49-55,61-106`
  - `app/src/main/java/com/maodouchat/ui/screen/ai/MaodouAgentBubbles.kt:181-198` + `MaodouAgentScreen.kt:41-44`
  - `app/src/main/java/com/maodouchat/ui/component/ChatBackgroundPattern.kt:29-56`
  - `app/src/main/java/com/maodouchat/ui/component/Avatar.kt:121-159` + `MediaLocationStickerBubbles.kt:112-117`
  - `app/src/main/java/com/maodouchat/ui/layout/AdaptiveLayout.kt:132,225-241`
  - `app/src/main/java/com/maodouchat/ui/theme/liquidglass/InteractiveHighlight.kt:69`
- **关键问题汇总**：
  1. `Theme.kt:332-336` 在根 `MaodouchatTheme` 组合阶段直接读 `veilAlpha.value`，切主题过渡期每帧（60–120fps）重组整棵应用树（应用 `graphicsLayer { alpha = veilAlpha.value }` 下推到绘制阶段）。
  2. `MediaVoiceBubble.kt:111` 在每条可见语音气泡内裸 `VoicePlayer.state.collectAsState()`（无 lifecycle 且全屏广播，播放 1 条时屏幕内所有语音气泡每 tick 重组，并在 `:156` 每帧新建 `Brush.linearGradient`）；且 `:115` `remember(message.id)` 固定 `isVoicePlayed`，暂停后未播红点会重新冒出。
  3. `ZoomableAsyncImage.kt:49-55` 使用 `LaunchedEffect(scaleAnimatable.value)` 与 `LaunchedEffect(offsetX.value, offsetY.value)`，动画期间每帧取消重启协程；双指缩放未同步 `Animatable` 破坏双击复位；`detectTransformGestures` 在 1x 缩放时也抢占 `HorizontalPager` 单指横滑；X/Y 复位串行而非并行 `launch`。
  4. `MaodouAgentBubbles.kt:181-198` 用 `rememberInfiniteTransition`（且忽略 `LocalMotionSettings`）每帧重建整段 `AnnotatedString`（与 `:245` 注释声称“静态光标”自相矛盾）；`MaodouAgentScreen.kt:41-44` 以 `streamingText` 为键在每个 token 取消重启 `animateScrollToItem(messages.size)`（且 `messages.size` 含隐藏的 `system` 消息索引越界风险）。
  5. `ChatBackgroundPattern.kt:29-56` 每次重绘分配约 200+ 个 `Path`/`Stroke` 对象（缺 `drawWithCache`）；`Avatar.kt:121-159` 每个在线头像各自开一个 `rememberInfiniteTransition`；`MediaLocationStickerBubbles.kt:112-117` 对静态位置消息也无限跑脉冲动画（且外跳 `geo:` 缺 `SECRET_EXTERNAL_LINK_BLOCK`）；`AdaptiveLayout.kt:132` 在 `detectDragGestures` 每像素移动写一次 `SharedPreferences`（应改在 `onDragEnd`）；`InteractiveHighlight.kt:69` 按压时每帧在 `onDraw` 分配 `ShaderBrush`。

#### C-16【P2】长列表嵌套滚动与 `TextMessageBubble` 重组期未缓存硬编码英文分支
- **位置**：
  - `app/src/main/java/com/maodouchat/ui/screen/chatdetail/GroupDetailScreen.kt:135,348-360`
  - `app/src/main/java/com/maodouchat/ui/component/TextMessageBubble.kt:250-421,431,618`
- **关键代码**：
```kotlin
// GroupDetailScreen.kt:349-358 (外层已是 LazyColumn，内层再嵌套 fillMaxSize 的 LazyVerticalGrid/LazyColumn)
item(key = "media_content", contentType = "media_content") {
    MediaCenterCategoryContent(..., modifier = Modifier.fillMaxWidth().heightIn(min = ..., max = 560.dp))
}
// TextMessageBubble.kt:251, 316 (170 行无 remember 的英文硬编码分支，且 :251/:253 与 :316 存在重复不可达分支)
GroupPlayPolicy.parseDice(parsedBody)?.let { (sides, value) -> return@run "Dice $value / $sides" }
```
- **成因与影响**：群详情切换到媒体/文件/语音/链接 Tab 时，同轴嵌套两个懒加载列表产生滑动手势冲突且被强行截断在 560dp 高度内；`TextMessageBubble` 在每次重组重复执行约 170 行 `GroupPlayPolicy` 解析并直出未本地化的英文文案（以及重复的 `RuntimeFlags`/`looksLikeMarkdown` 判断）。
- **修复方向**：群详情媒体 Tab 改由外层 `LazyColumn` 直接承载或切为 `NestedScroll` 分离；`TextMessageBubble` 将 `GroupPlay` 渲染移入 `remember(message.id, parsedBody)` 并接 `stringResource`。

#### C-17【P2】无障碍缺陷：液态底栏 TalkBack 双重朗读、`NavigationRailBar` 缺 Tab 语义、未命名按钮与缺失 `imePadding`
- **位置**：
  - `app/src/main/java/com/maodouchat/ui/theme/liquidglass/LiquidNavigation.kt:114-138,202-219`
  - `app/src/main/java/com/maodouchat/ui/component/NavigationRailBar.kt:162-167`
  - `app/src/main/java/com/maodouchat/ui/screen/lock/FakeChatScreen.kt:164-177`
  - `app/src/main/java/com/maodouchat/ui/screen/groupplay/GroupPlayComponents.kt:61,98-108`
  - `app/src/main/java/com/maodouchat/ui/screen/settings/DeveloperBotsScreen.kt:61-494`
  - `app/src/main/java/com/maodouchat/ui/layout/AdaptiveLayout.kt:220-241`
- **成因与影响**：
  1. `LiquidBottomTabs` 用两层叠放的 `Row` 渲染底栏，上层仅做视觉折射的非交互 `Row`（`LiquidNavigation.kt:202-219`）未加 `clearAndSetSemantics {}`，TalkBack 会把每个底部 Tab 连续朗读**两遍**；且 `:114` `dragAnimation = remember(animationScope, tabsCount)` 漏传 `tabWidth`、`isLtr`、`onTabSelected`，横竖屏切换或 RTL 变更后拖拽手势落点错位。
  2. `NavigationRailBar.kt:162-167` 自定义 `.clickable` 缺少 `role = Role.Tab` 与 `selected` 语义；`FakeChatScreen.kt:164-177` 顶栏两个 `IconButton` 的 `contentDescription = null`；`AdaptiveLayout.kt:220-241` 4dp 拖拽分割线无语义说明且无扩展触控区。
  3. `GroupPlayComponents.kt:61` KDoc 承诺整页 `.imePadding()` 但实现未加；`DeveloperBotsScreen.kt` 缺顶栏 `heading()` 语义与 `.imePadding()`。

#### C-18【P2】国际化缺陷：假聊天 9 条硬编码中文在英文界面穿帮、交互卡片/群玩法直出英文、系统取消按钮混用 `android.R.string.cancel`
- **位置**：
  - `app/src/main/java/com/maodouchat/ui/screen/lock/FakeChatScreen.kt:211-219`
  - `app/src/main/java/com/maodouchat/ui/component/MediaInteractiveCards.kt:135`（`"closed · "`）
  - `app/src/main/java/com/maodouchat/ui/component/TextMessageBubble.kt:250-421`（30+ 处英文 GroupPlay 文案）
  - `app/src/main/java/com/maodouchat/ui/screen/settings/DeveloperBotsScreen.kt:489`（`android.R.string.cancel`）
- **成因与影响**：英文系统语言下开启应用锁伪装模式，`FakeChatScreen` 气泡仍固定显示 `"晚上打球不？老地方"` 等 9 条硬编码中文，立刻暴露伪装身份；`MediaInteractiveCards.kt:135` 投票已关闭状态与 `TextMessageBubble` 群玩法摘要在中文界面直出英文。

#### C-19【P2】状态所有权、并发覆盖与界面交互逻辑 Bug（8 处）
- **位置与详情**：
  1. **`ContactsListScreen.kt:148-150`**：`LaunchedEffect(visibleIncoming.size, visibleInvites.size)` 把**搜索过滤后**的条数回写为底栏未处理好友徽标，用户输入搜索词会把真实角标误清为 0。
  2. **`SettingsScreen.kt:111-116`**：顶层 `LaunchedEffect(state.errorMessage)` 立即弹 Snackbar 并调 `viewModel.clearErrorMessage()`，同时擦掉“改状态/改用户名/黑名单”弹窗内展示的错误提示。
  3. **`DeveloperBotsScreen.kt:61-494`**：整页无 ViewModel，Composable 直接持全部可变状态并 6 处直调 `BotNetworkRepository()`，且一次性 `lastToken` 用 `remember` 而非 `rememberSaveable`（旋屏即永久丢失不可再次查看的 Token）。
  4. **`MediaInteractiveCards.kt:66,94-102,182`**：Composable 内直接调用 `GroupPollNetworkRepository().getPoll(...)`，且把 `meta.rawJson?.toString()` 作为 `remember` 键导致每次重组序列化整份 JSON。
  5. **`GroupPlay` 4 个 ViewModel（`GroupPollViewModel`/`GroupCheckinViewModel`/`GroupChainViewModel`/`GroupPkViewModel`）**：全部使用非原子 `_uiState.value = _uiState.value.copy(...)` 且网络调用缺 `try/catch`（如 `GroupPollViewModel.vote` 抛异常会让 `votingPollId` 永久卡死不可再投）。
  6. **`FullscreenMediaGalleryDialog.kt:288-333`**：`FullscreenVideoPage` 的 `setOnPreparedListener` 捕获首次创建时的 `isActivePage`（未用 `rememberUpdatedState`），用户快速滑走后视频缓冲完毕仍会在后台非当前页出声，且缺 `setOnErrorListener`。
  7. **`CallHistoryScreen.kt:224,298,338`**：群通话历史行仍渲染单聊回拨图标且长按/点击“查看资料”传入空 `peerId`；`ChatDetailTimelineItems.kt:266-271` + `ChatDetailTimelineSection.kt:126-130` 复制语音转写会连弹**两次** Toast 且 `:267` 多余取了一次未使用的 `ClipboardManager`；`MarkdownMessage.kt:128` 列表项漏传 `linkColor`；`NavGraph.kt:105-116` 以 `currentRoute` 为键，每次从二级页返回 `MAIN` 都重复拉取 `/public/updates`。

#### C-20【P2】Liquid Glass `LocalBackdropLayerScope` 防自采样守卫不一致
- **位置**：
  - `app/src/main/java/com/maodouchat/ui/theme/BackdropScope.kt:17-42`（注释明确：采样层内自采样 `layerBackdrop` 会触发 `libhwui.so RenderNode::prepareTreeImpl` 512 帧栈溢出 SIGSEGV）
  - `app/src/main/java/com/maodouchat/ui/theme/GlassPrimitives.kt:458`、`LiquidGlass.kt`、`ui/component/FloatingGlassTopBar.kt:100-112`
  - `app/src/main/java/com/maodouchat/ui/navigation/MainContainerRoute.kt:251,339`、`ui/screen/chatdetail/ChatDetailContentPane.kt:156`
- **成因与影响**：只有 `glassSurface` 检查了 `LocalBackdropLayerScope.current`，且只有 `MainTabPager.kt:84` 提供了 `LocalBackdropLayerScope provides true`。`GlassScaffold`（`GlassPrimitives.kt:458`）、`ChatDetailContentPane.kt:156` 以及 `MainContainerRoute.kt:339` 挂了 `.layerBackdrop(...)` 却未向下提供 `LocalBackdropLayerScope provides true`；同时 `FloatingGlassTopBar.kt:100-112` 与 `liquidGlass` 直接调用 `drawBackdrop(...)` 完全不检查 `LocalBackdropLayerScope`。目前未崩仅依赖调用位置巧合不在层内，一旦未来在 `GlassScaffold`/聊天体内部复用玻璃组件即触发 native SIGSEGV。

#### C-21【P2】设计系统混用与 33 处 `MaodouDesign.Elevation.*` 语义错位
- **位置**：
  - 33 处将 `MaodouDesign.Elevation.{none,subtle,card,floating}` 错用作 `strokeWidth`、`padding`、`Arrangement.spacedBy`、`BorderStroke`：例如 `ContactsListScreen.kt:223`（`vertical = Elevation.floating`）、`ContactsListScreen.kt:322`（`strokeWidth = Spacing.dense`）、`DeviceIdentityResetCard.kt:148`（`strokeWidth = Elevation.card`）、`GroupDetailScreen.kt:137`（`spacedBy(Elevation.none)`）、`ChatDetailTimelineItems.kt:181`（`padding(top = Elevation.none)`）以及 18 处 `CircularProgressIndicator(strokeWidth = Elevation.card)`。
  - Mochi 与裸 Material3 分裂：`ai`/`call`/`groupplay`/`lock`/`login` 共 5 个子域 0 处使用 `ui.component.mochi.*` 封装，弹窗/按钮/开关视觉语言与主域割裂。

#### C-22【P2】已确认死代码（6 个整文件零生产引用 + 1 个不可达弹窗 + 53+ 处未引用原语）
通过全仓 `app/src/main/java` 与 `app/src/{test,androidTest}/java` 符号索引核验：
1. **整文件零生产调用（6 个文件，共 787 行）**：
   - `ui/theme/tokens/MaodouDesignTokens.kt`（56 行，0 生产引用，1 测试引用；与清单 P04 `[x]` 冲突，且内部硬编码浅色常量）
   - `ui/theme/LiquidPress.kt`（162 行，0 生产 / 0 测试）
   - `ui/component/SwipeActionButton.kt`（64 行，0 生产 / 0 测试）
   - `ui/component/UnifiedBubbleChrome.kt`（280 行，5 个顶层 Composable，0 生产 / 0 测试）
   - `ui/component/AnimatedMessageBubble.kt`（40+ 行，0 生产 / 0 测试）
   - `ui/screen/chatdetail/ChatDetailGlassBars.kt`（185 行，3 个顶层函数，0 生产 / 0 测试）
2. **不可达死弹窗**：`ui/screen/chatdetail/ChatDetailMessageActionsDialog.kt`（由 `ChatDetailMutationConfirmDialogs.kt:62` 读 `messageActions.messageToCopy` 渲染，但 `messageToCopy` 仅在 `ChatDetailMessageActionState.kt:36` 初始化为 `null` 并在 `:67` 置 `null`，全仓无任何非空赋值点）。
3. **未引用主题/动效符号**：`MotionListTransitions.kt`（25/26 未用）、`MotionChatTransitions.kt`（11/13 未用）、`MotionDialogTransitions.kt`（13/14 未用）合计 **49 个**未用转场函数；`GlassPrimitives.kt` 中的 `GlassSurface`/`GlassCapsule` 与 `LiquidGlass.kt` 中的 `LiquidGlassSurface`/`liquidGlassTopAppBarColors` 均 0 生产调用。全 `ui/` 非 `private` 顶层声明共有 174 个在其余生产文件中 0 引用（其中 141 个连测试都 0 引用，33 个仅测试引用）。

---

## 4. 疑似清单（需运行或真机验证）

| 编号 | 位置 | 现象与假设 | 为什么暂列疑似（需真机/运行验证） |
|---|---|---|---|
| **S-01** | `ui/screen/chatdetail/AiTasksScreen.kt:246` + `AiTaskRowCluster.kt:200-223` | 密聊产生的 AI 任务（若存在历史遗留任务）点击“添加到系统日历”时，`openTaskInCalendar` 会将标题/描述通过隐式 Intent 发往第三方日历应用，未检查 `state.isSecretChat` | 需结合运行时 AI 任务提取是否 100% 在密聊阶段阻断入库，以及“旧密聊切换前已生成任务”场景是否可达 |
| **S-02** | `ui/navigation/MainContainerRoute.kt:245-269` vs `:339` + `ui/component/FloatingGlassTopBar.kt:63` | 平板双栏模式右栏若渲染未自备 `LocalLiquidGlassBackdrop` 的页面，会继承左栏 `MainContainerRoute` 提供的 `liquidBackdrop`，造成顶栏模糊层错采左栏内容 | 目前右栏主承载 `ChatDetailContentPane` 会自建 `chatLiquidBackdrop` 覆盖，需在真机/平板双栏核验右栏切换空态或子路由时是否出现错位模糊 |
| **S-03** | `ui/screen/chatdetail/ChatDetailScrollEffects.kt:23-39` | `LaunchedEffect` 键包含 `reversedChatItems.size`，加载更早历史分页使列表变长时也会重跑 `onLatestMessage` | `scroll.onLatestMessage` 内部可能通过 `lastSeenLatestId` 去重，需实测分页加载期间若恰好有新消息到达时是否错滚回底部 |
| **S-04** | `ui/screen/chatdetail/ChatDetailComposerSection.kt:154-158` | 剪贴板粘贴图片在 `cacheDir/attachment-sources/paste_*.png` 生成临时 PNG；若用户在发送确认弹窗点取消，文件不会删除 | 需核对应用启动或定时清理任务是否会定期清扫 `cacheDir/attachment-sources/` |
| **S-05** | `ui/screen/chatdetail/group/GroupInviteQrScreen.kt:178-179,194` | 切换群邀请码有效期/最大使用次数仅改本地状态，不自动刷新二维码也不提示“需点击右上角刷新才生效” | 属交互预期问题，需结合产品设计确认“防止误操作立即吊销旧二维码”是否为有意防呆 |
| **S-06** | `ui/component/ZoomableAsyncImage.kt:61-106` | 在 1x 缩放态下 `detectTransformGestures` 消费手势可能阻碍 `FullscreenMediaGalleryDialog` 的 `HorizontalPager` 左右翻页 | 需真机多指/单指触摸实测 Compose 1.7+ 手势分派下的翻页是否完全卡死或仅偶发抢断 |

---

## 5. 取舍清单（有意为之，不列为缺陷）

1. **`AuthErrorPolicy.kt` 与 `SettingsServerErrorText.kt` 内的中文字符串字面量**：二者是把服务端历史中文错误文案映射为客户端 `R.string.*` 的兼容词典，并非面向用户的硬编码文案，属于合理适配层。
2. **`ChatDetailRoute` 的 15+ 个 `rememberChatDetail*State()` 拆分持有类**：虽增加参数传递长度，但已附带 `Saver` 并将局部弹窗/草稿状态与 `ChatDetailUiState` 解耦，避免打开弹窗触发全消息列表重组，属合理工程权衡。
3. **`ThemeEditorPresets.kt`（73 处）与 `ThemeColorPickerDialog.kt`（16 处）共 89 处 `Color(0x...)`**：预设调色板与颜色选择器本身定义色值数据，不构成设计 token 违规。
4. **35 处裸 `collectAsState()` 中除 `VoicePlayer.state` 外的 33 处低频单例偏好流**：如 `ThemePreferences`、`ChromePreferences`、`ServerIdentity` 等极低频 `StateFlow`，后台几乎无发射，虽建议统一为 `collectAsStateWithLifecycle()` 以保一致性，但不构成实质性能/电量故障。
5. **`ChatDetailMessageCopyActions.kt:211-220` 在密聊中仍允许“复制消息 ID”**：代码注释明确说明“ID 本身不涉密，用于反查排障”，属于刻意保留的运维逃生口。
6. **`ClientArchitectureTest` 允许 `ChatDetailDeps.kt` 作为装配层持有 `chatDraftDao` / `signalProtocol`**：UI Composable 本身零直访 DB，由装配文件集中注入，符合当前阶段架构约束。

---

## 6. 与 `docs/full-project-refactor-checklist.md` §7（U01–U07）与 §8（P01–P10）对照

| 清单项 | 清单状态 | 本次 S4 实测现状 | 偏差判定 |
|---|---|---|---|
| **U01** Chat Detail 状态与用例编排 | `[x]` | `ChatDetailViewModel.kt` 已瘦身至 641 行（102 方法），`ChatDetailDeps.kt` 821 行承担装配；但双栏与跳密聊复用旧 VM 实例（C-05），且 `ChatDetailDisappearing`/`ChatDetailFeatureGates`/`ChatDetailSecretChat` 等扩展文件仍直建 `*NetworkRepository()` | **基本完成，存复用回归（C-05）** |
| **U02** Chat Detail Compose 页面 | `[x]` | `ChatDetailScreen.kt` 42 行，`ui/` 直访 DB 确为 0；但两套全屏查看器破坏密聊 `FLAG_SECURE`/盲水印（C-03），10 个 chatdetail 弹窗深色模式黑字压黑底（C-07），且残留死文件 `ChatDetailGlassBars.kt` 与死弹窗 `ChatDetailMessageActionsDialog.kt`（C-22） | **勾了但存 P0/P1 隐私与暗黑回归** |
| **U03** 消息气泡与内容渲染 | `[x]` | 渲染器拆分已落地；但 4 个气泡文件深色模式硬用静态 `OnSurface`、浅色模式气泡外底栏用白字（C-07），`MediaVoiceBubble` 每 tick 全列表重组（C-15），`MediaVideoBubble` 阅后即焚重下（C-13），`TextMessageBubble` 含 170 行未缓存英文 GroupPlay 分支（C-16），`UnifiedBubbleChrome.kt`/`AnimatedMessageBubble.kt` 沦为死代码（C-22） | **勾了但暗黑/浅色对比度与性能未收口** |
| **U04** Composer、草稿、回复、提及 | `[x]` | 胶囊输入栏、草稿、回复/编辑已落地；`ChatDetailComposerExtras.kt:118` 仍裸 `collectAsState()`，剪贴板粘贴图无 `inSampleSize` 解码（C-14） | **基本名实相符**（2 处轻度问题） |
| **U05** Chat List、文件夹、搜索、通知中心 | `[x]` | 列表结构与 `LazyColumn` 键规范到位；但长按菜单对密聊/PIN 锁泄密且绕过 `SensitiveActionGate`，且 `ChatListContent.kt:385` 残存 `participants.firstOrNull()` 吞掉 E2EE 身份变更提示（C-09） | **勾了存在 P1 隐私与 E2EE 残余缺口** |
| **U06** 群详情、成员管理、邀请与群玩法 | `[~]` | 清单已诚实标 `[~]`（`GroupPlayPolicy` 未拆完）；本次补充：`GroupDetailScreen` 内嵌 `MediaCenterCategoryContent` 造成嵌套同轴滚动（C-16），`GroupInviteQrScreen` 主线程生成 720px QR（C-14），4 个 GroupPlay VM 缺原子 `.update` 与 `try/catch`、`GroupPlayComponents` 缺 `.imePadding()`（C-17、C-19） | **标注 `[~]` 准确，补充 4 项新缺陷** |
| **U07** 媒体中心、星标、搜索、导出、链接预览 | `[x]` | **`MediaCenterScreen.kt:191-198` 首帧把 `isSecretChat` 抹回 `false`**，击穿防导出/盲水印/禁盘缓存；视频/文件直调 `openLocalContent` 外泄、链接跳过外链拦截（C-02）；星标长按复制跳过密聊门禁、三处 `ChatLockGate` 缺 `FLAG_SECURE`（C-04） | **严重虚勾：存在 P0 密聊防线击穿** |
| **P01** 通讯录、好友申请、备注、二维码 | `[x]` | 用例化已落地；但 `ScanScreen` 切后台漏释放相机、相册选图强拉 1600×1600（C-12），`ContactsListScreen` 搜索结果反向覆盖好友未读角标（C-19） | **勾了存在 P1 相机/扫码与角标 Bug** |
| **P02** Explore、动态、评论、作者页 | `[x]` | `ExploreViewModel` 瘦身到位；但 `ExploreImageViewer` 保存/分享在主线程执行、泄漏临时文件、无采样解码大图（C-14） | **基本名实相符**（图片查看器 IO 待修） |
| **P03** 音视频通话与 WebRTC | `[~]` | 来电页接听后因 `peekPending()` 重组变 `null` **直接弹出并挂断通话**（C-01，P0）；PiP `setAutoEnterEnabled(true)` 只开不关（C-06）；`CallHistoryScreen` 主线程读盘且群通话误展单聊操作（C-14、C-19） | **标注 `[~]`，但需补记 P0 接听闪退阻塞** |
| **P04** 设置、主题、语言与多端偏好 | `[x]` | 清单宣称建立 `MaodouDesignTokens` 并消除设置页裸网络调用——**实测与事实相反**：`MaodouDesignTokens.kt` 生产 0 调用（C-22）；`DeveloperBotsScreen` 无 VM 且 6 处直调 `BotNetworkRepository`（C-19）；`ThemeEditorScreen` 主线程 SAF 写盘且失败误报成功（C-14）；`SettingsScreen` Snackbar 误清弹窗错误（C-19）；33 处 `Elevation` token 语义误用（C-21） | **勾了但多项宣称未落地** |
| **P05** 安全中心、应用锁、PIN、TOTP、设备 | `[x]` | 清单宣称 `TotpCoordinator` 统一状态机且假聊天/防截屏完备——**实测不符**：`TotpCoordinator` 0 生产调用，页面并存两套裸网 TOTP UI 且 `TotpSetupDialog` 禁用 2FA 绕过 `SensitiveActionGate`（C-10）；全仓 0 处 `EXTRA_IS_SENSITIVE`（C-10）；`FakeChatScreen` 9 条硬编码中文英文界面穿帮（C-18）；三处 `ChatLockGate` 漏 `FLAG_SECURE`（C-04） | **勾了但存在多处安全与伪装缺口** |
| **P06** AI、本地 Agent、改写、摘要、工具 | `[~]` | 交互界面已落地；`MaodouAgentBubbles` 光标动画无视减动效且每帧重建 `AnnotatedString`，`MaodouAgentScreen` 每 token 重启滚动动画（C-15） | **标注 `[~]` 准确** |
| **P07** Push、后台保活与本地通知 | `[~]` | 非 UI 主体，但 UI 侧 `LoginViewModel.kt:314-328` 在 `viewModelScope` 被导航销毁的竞态窗口内触发推送刷新与保活启动（C-11） | **补充登录接线回归（C-11）** |
| **P08** Navigation、Activity、深链与系统入口 | `[~]` | `CallNavigation` 接听闪退（C-01）、双栏与跳密聊 `launchSingleTop` 复用旧 VM（C-05）、`MainTabPager` 陈旧 `selectedTab` 卡死底栏（C-08）、`NavGraph` 每次回主页重查更新（C-19） | **标注 `[~]` 准确，导航核心体验缺口多** |
| **P09** Widget、应用更新、安装与发布渠道 | `[x]` | 主要逻辑在非 UI 层；UI 侧仅 `NavGraph.kt:105` 重复拉更新（C-19） | **UI 侧基本无重大偏差** |
| **P10** 性能、无障碍、国际化与 UI 稳定性 | `[ ]` | 与本次发现高度一致：`SemanticsAuditTest` 结构性漏检、液态底栏 TalkBack 双读（C-17）、14 文件深色模式不可读（C-07）、多处主线程 IO 与每帧重组（C-14、C-15） | **标注 `[ ]` 准确** |

---

## 7. 这个模块最该先修的 3 件事

1. **立即止血 3 个 P0 级主链路与密聊防线击穿（低改动、高收益）**：
   - 修复 `CallNavigation.kt:53,72,95-98`（缓存来电快照 + 补 `BackHandler`），恢复来电接通能力（C-01）；同时在挂断/离开通话路由时重置 `setAutoEnterEnabled(false)`（C-06）。
   - 修复 `MediaCenterScreen.kt:181-198` 抹零 `isSecretChat`、拦截 `MediaCenterContentGrid`/`MediaCenterCategoryLists` 密聊外跳与 `ChatDetailMessageCopyActions`/`StarredMessagesScreen` 密聊复制旁路，并为 `FullscreenImageDialog`/`FullscreenVideoDialog`/`FullscreenMediaGalleryDialog`（设在 `DialogWindowProvider.window` 上）及 `ChatLockGate` 统一兜底 `FLAG_SECURE` + 盲水印 + 禁盘缓存（C-02、C-03、C-04）。
   - 修复 `MainContainerRoute.kt:229` 与 `AdaptiveChatDetailDestination.kt:75` 的 `launchSingleTop` 复用旧 `ChatDetailViewModel`（改为按 `chatId` 建 key 或非复用替换），消除双栏切会话与“单聊转密聊误发普通聊”风险（C-05）。

2. **统一修补深浅色不可读与导航/安全基础体验（集中批次收口）**：
   - 一次性替换 `theme/` 外 14 个文件的静态 `OnSurface`（以及 `Avatar`/`AdaptiveLayout` 静态 `Surface`/`Divider`）与 `TextMessageBubble`/`BubbleTimeHelpers` 气泡外白字，消除深浅色模式文字隐形（C-07）；顺手清理 33 处 `MaodouDesign.Elevation.*` 语义误用（C-21）。
   - 收口 `MainTabPager` 的 `rememberUpdatedState(selectedTab)`（C-08）、`LoginViewModel` 登录后置任务迁至 `applicationScope`（C-11）、`ChatListScreenDialogs` 密聊/PIN 锁门禁与 `ChatListContent.kt:385` `ChatPeerPolicy.peer`（C-09）、TOTP 统一接入 `TotpCoordinator` + 全仓敏感复制补 `EXTRA_IS_SENSITIVE`（C-10）。

3. **清理主线程阻塞、高频重组与已确证死代码（提升流畅度与可维护性）**：
   - 将 `ExploreImageViewer`、`ChatDetailFullscreenMedia`、`CallHistoryScreen`、`GroupInviteQrScreen`、`ThemeEditorScreen` 的同步磁盘/位图操作迁离主线程并补 `inSampleSize`（C-14）；修 `ScanScreen` 后台相机生命周期与相册等比缩放（C-12）。
   - 下推 `Theme.kt:332` `veilAlpha` 到 `graphicsLayer`，拆分 `MediaVoiceBubble` 的 `VoicePlayer.state` 订阅范围，修复 `ZoomableAsyncImage` 每帧重启 `LaunchedEffect` 及 `LiquidNavigation` TalkBack 双读（C-15、C-17）。
   - 删除已确证 0 生产引用的 6 个死文件（787 行）与死弹窗 `ChatDetailMessageActionsDialog`，消解“两套并行机制”造成的持续回归面（C-22）。

---

## 8. 未覆盖部分与通读边界

为保证审计结论诚实可复核，以下边界明确说明**未做全量逐行通读或未运行验证**：

1. **非逐行精读的文件分层**：
   - 本次逐行精读覆盖了全部核心入口、导航、布局、主题/玻璃原语、核心消息气泡、全屏查看器、来电/通话、登录、锁屏/假聊天、AI Agent、群玩法、会话列表、动态流与看图、通讯录与扫码、设置安全/TOTP/Bot/主题、以及聊天详情主路由/时间线/输入区/媒体中心/星标/AI 任务/群详情/群编辑/群二维码等主干文件（约 120+ 个核心文件，占高风险代码主体）。
   - 其余约 380+ 个拆分子文件（主要为 `screen/chatdetail/` 下纯搬移的细粒度状态持有类、单功能弹窗与菜单项、`screen/settings/` 其余二级配置页、`screen/explore/` 发帖/附近的人子组件、`screen/chatlist/` 文件夹/公告/通知中心子文件、`screen/contacts/` 资料与备注子文件）通过**全量自动化静态扫描**（静态 token 引用、`collectAsState`、`Lazy*` 键、剪贴板/导出/Intent、主线程 IO/DAO/网络直调、硬编码中英文、死符号索引）+ 命中热点逐文件复核完成，**未做逐行人工朗读**，不声称 536 文件 100% 逐行读完。
2. **未覆盖的目录与测试代码**：
   - 未通读 `app/src/test/**`、`app/src/androidTest/**`（仅精读 `SemanticsAuditTest.kt` 与抽检 `ClientArchitectureTest.kt`）。
   - 未通读 `app/src/main/res/**`（XML 字符串资源、主题 XML、`file_paths.xml`、`AndroidManifest.xml`），因此未审计中英文 `strings.xml` 漏翻、AI 腔文案润色或复数规则。
   - 非 `ui/` 业务代码（`MainActivity.kt`、`domain/`、`data/`、`security/`、`crypto/`）仅做接线按需核对，不替代对应切片（S1/S2/S3）的独立通读。
3. **未做运行时验证**：
   - 遵守只读与宿主机模拟器归属约束，未运行 `./gradlew` 构建、单元测试、Compose 截图测试或真机 TalkBack/暗黑/折叠屏/横屏实测；§4 所列疑似项（S-01–S-06）及视觉重叠/动画掉帧定量数据需在真机或基准环境下补测确认。
