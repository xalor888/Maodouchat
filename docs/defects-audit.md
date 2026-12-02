# Maodouchat 全功能实测缺陷清单（2026-11-30）

> 只读审计：本文档是唯一产出，**未修改任何生产代码**。
> 基线：`origin/main` @ `d4905a1ef`，设备安装包为同提交本地 debug 构建（48,149,814 B）。
> 设备：`emulator-5554`（AVD `kdtest34`，1080×2340 @440dpi），深色模式切换验证。
> 服务端：`http://localhost:8080`，`/api/health` 返回 `{"status":"ready"}`（database / migrations / storage / backgroundTasks 全 ok）。

## 摘要

- 覆盖：**6 / 12 个功能簇**（登录、会话列表、聊天详情、群聊、设置、搜索）；实际点测 **约 78 个功能点**
- 待测范围（`docs/feature-inventory.md` 中标注「完整 / 基本完整」的条目）：**约 178 条**（172 条「完整」+ 3 条「基本完整」+ 3 条「完整*」）
- 确认缺陷：**10 条**（P0 崩溃/数据丢失 3 条、P1 主路径不可用 3 条、P2 体验缺陷 4 条）
- 修复进度（**2026-12-01 00:55 复核后更新**）：**10 条全部已修**，均已合并到 main。
  - D1 → 输入栏 modifier 丢失（`ChatDetailComposerInput.kt:102` 已用 `modifier = modifier`）
  - D2 + D3 → PR #2303（`d9ec01306`）一次性修掉「错误码泄漏」与「PNG/WebP 被拒」
  - D4 → PR #2300（`9e921e99f`）
  - D5 → PR #2301（`d4e071614`）深色判定改 `LocalDarkTheme.current`；拖拽改
    `draggable(startDragImmediately = true)`（`ThemeWorkbenchWidgets.kt:124`），父级 `verticalScroll` 抢不到手势
  - D6 → PR #2301（`d4e071614`）隐私弹窗改用 `SettingsSegmentedRow`（等宽 `weight(1f)` + `maxLines=1`）
  - D7 → PR #2297（`f2244df52`）
  - D8 + D9 → PR #2300（`9e921e99f`）
  - D10 → PR #2306（`c489568b7`）新增 `DeviceRegistryReset.kt` + `SignalKeyDeviceResetRoutes.kt`（用户主动放弃旧身份的唯一出路）
  - 复核方法：逐条读 `origin/main` 当前源码确认修复点仍在，不是只看 PR 标题
- 存疑：**2 条**（复现不稳定，未计入主清单）
- 未覆盖：6 个功能簇（通话、群玩、AI、锁屏/密聊、通讯录交互、发现），原因见文末

**历史最重要的三条（均已修复，保留作背景）**：输入栏按钮被挤出屏幕（D1）、E2EE 失败时泄漏内部错误码（D2）、
单设备用户重装后永久失去加密能力（D10）。三条都在 2026-11-30 当天修复并合并。

> ⚠️ **本文档的正文条目是 2026-11-30 的原始审计快照，未逐条改写。**
> 判断某条是否仍未修时，**以本条摘要 + `git log` 为准**，不要只读下面的正文。
> 本文档的「未覆盖」6 个功能簇已于 2026-12-01 01:00 派 worker 补测（`/tmp/md/qa/w32/`）。

---

## 缺陷清单

### P0（崩溃 / 数据丢失 / 功能完全不可用）

#### D1 · 聊天输入栏的发送 / 表情 / AI 按钮被挤出屏幕，真机上无法点击发送

- **严重度**：P0 · 功能完全不可用（主路径「发文本消息」只能靠「回车发送」开关绕行）
✅ **已修复** — `ChatDetailComposerInput.kt:102` 已改用传入的 `modifier = modifier`（D1 根因是声明了形参却写成字面量 `Modifier`，导致调用方的 `Modifier.weight(1f)` 被丢弃）
- **位置**：`app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailComposerInput.kt:55-60`（声明了 `modifier` 形参但未使用，第 60 行写成字面量 `Modifier`）；调用方 `app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailComposerMainRow.kt:117` 传入的 `Modifier.weight(1f)` 被丢弃
- **复现**：
  1. 打开任一单聊（例：Chats → `Alice Test`）
  2. 观察底部输入栏：只有左侧 `+`（Attachments）和输入框
  3. `uiautomator dump` 检查：输入栏只有 `Attachments`（x=66）与 `EditText`（x=595，宽 948），**不存在** Send / Emoji / AI 节点
- **期望**：输入框按 `weight(1f)` 只占剩余宽度，右侧依次可见表情、发送按钮（有文本时发送按钮应可用）
- **实际**：输入框 `fillMaxWidth()` 吃掉整行宽度，右侧所有按钮被布局到 1080px 屏幕外，用户无法点击发送；只能去 设置 → General → 打开 `Enter to send` 后按软键盘回车发送
- **证据**：`/tmp/md/audit/C29-composer-repro.png`（输入栏仅 `+` 与输入框）、`/tmp/md/audit/B06-composer-p0.png`、`/tmp/md/audit/B08-sent.png`
- **疑似根因**：`ChatDetailComposerInput` 的 `Box(modifier = Modifier ...)` 应为 `Box(modifier = modifier ...)`。该缺陷由拆分提交 `d79623015`（G63–G164 组件拆分）引入，属「纯搬移」时漏传参数

#### D2 · 发送失败时把内部错误码 `signal_local_crypto_not_ready` 直接展示给用户，且无任何补救入口

- **严重度**：P0 · 功能完全不可用（单聊与群聊的 E2EE 发送全部失败且无自助恢复路径）
✅ **已修复** — PR #2303（`d9ec01306`）发送失败不再把 `result.error.message` 当用户文案，改走 `sendRejectMessage(decision.reason)` 的用户可读映射
- **位置**：`domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/ChatComposerSendController.kt:157`
  `groupEncryptionWarning = result.error.message?.take(120) ?: text(sendFailedRes)`
- **复现**：
  1. 用甲账号（`a@test.local`）登录，进入单聊
  2. 输入任意文本并发送
  3. 观察聊天页顶部与消息气泡
- **期望**：给用户可理解的中文/英文说明（例「此设备尚未完成加密握手」）并提供「重试 / 查看设备 / 批准设备」入口
- **实际**：同一屏同时出现三条互相矛盾的信息：① 灰条横幅标题直接是内部错误码 `signal_local_crypto_not_ready`；② 红条 `No secure session yet. A safety number appears after an encrypted message is sent or received.`；③ 消息气泡红色感叹号 + `Send failed` + `Reply`。且全屏没有任何重试或设备批准按钮
- **证据**：`/tmp/md/audit/B18-sent.png`（单聊）、`/tmp/md/audit/B54-groupsent.png`（群聊）、`/tmp/md/audit/C29-composer-repro.png`
- **疑似根因**：`DefaultOutgoingConversationResolver.kt:149` 抛 `LocalCryptoNotReadyException`，其注释称 "callers may retry without user action"，但 UI 层直接把 `error.message` 当展示文案；`SignalDeviceIdCoordinator.kt:165-205` 的 PENDING 设备无自助批准入口
- **环境说明**：触发条件是本机设备处于 `PENDING`（服务端「首设备自确认、后续新设备需批准」策略）。**这是真实产品缺陷**（错误码泄漏 + 无恢复路径），但「为什么这台设备是 PENDING」属测试环境限制，见文末
- **关联**：「为什么这台设备是 PENDING 且永远无法变 CONFIRMED」的根因见 **D10**（身份死锁）。D2 是表现层，D10 是根因层

#### D10 · 单设备用户重装 App 后永久失去加密能力（身份死锁）

- **严重度**：P0 · 数据丢失 + 功能完全不可用（旧 identity 私钥随重装丢失，且账号再也无法产生任何可用的 E2EE 身份）
✅ **已修复** — PR #2306（`c489568b7`）：新增 `DeviceRegistry.resetDeviceIdentity()` + `SignalKeyDeviceResetRoutes.kt`，密码/验证码二次确认后可主动清空旧身份（`LAST_CONFIRMED` 保护不被绕过，是互补关系）
- **位置**（三处策略叠加，缺一条账号级重置路径）：
  - `server/src/main/kotlin/com/maodouchat/server/repository/DeviceRegistryConfirmation.kt:37`（`if (deviceId == approverDeviceId)` → 自批一律拒绝）
  - `server/src/main/kotlin/com/maodouchat/server/repository/DeviceRegistryLifecycle.kt:58`（`LAST_CONFIRMED`：最后一个已确认设备删不掉）
  - `server/src/main/kotlin/com/maodouchat/server/repository/DeviceRegistryRegistration.kt:50-66`（`initialDeviceStatus`：只要存在其它设备行/其它设备的 key，新设备一律 `PENDING`）
- **复现**（对本地 H2 服务端，main `c7d5276a2` 跑完整 API 复现）：
  1. 注册 → `POST /api/keys/upload` device1 identity=A → 200，首设备自确认 `CONFIRMED`
  2. 重新登录 → `POST /api/keys/upload` device1 identity=B → 409 `DEVICE_IDENTITY_MISMATCH`
  3. 客户端 recovery 换 device2 上传 B → 200，但 `status=PENDING`（因已有 device1 行）
  4. `POST /api/keys/devices/2/confirm {approverDeviceId:2}` → 403 设备批准证明无效（`confirmDevice` 拒绝自批）
  5. `DELETE /api/keys/devices/1`（最后一个 CONFIRMED）→ 400 至少保留一个已确认设备
- **期望**：用户在「本账号已无其它 CONFIRMED 设备」时，能通过密码二次确认把加密身份重置到当前设备，重置后首设备自确认 `CONFIRMED`，E2EE 恢复正常
- **实际**：新设备永远 `PENDING` 且无法自批、旧设备删不掉、旧 identity 私钥已随重装丢失 → `signal_local_crypto_not_ready` 永久存在，所有 E2EE 消息永久发不出去，客户端无任何恢复入口。**单设备用户重装 App = 账号加密能力永久死亡**
- **证据**：API 级复现，无 UI 截图（见文末截图索引）
- **修复方向**：新增 `POST /api/keys/devices/reset`（密码二次确认）+ 客户端在「无其它 CONFIRMED 设备」时提供重置入口
- **备注**：本次审计的真机环境正是落在这个状态（设备 246/252 永久 PENDING），这也是 D2 里那条 `signal_local_crypto_not_ready` 横幅的实际来源

### P1（主路径不可用）

#### D3 · 发送 PNG 图片被拒：「The file content does not match the selected media type」

- **严重度**：P1 · 主路径不可用（相册里最常见的截图格式 PNG 完全无法发送）
✅ **已修复** — PR #2303（`d9ec01306`）`AttachmentContentPolicy.kt` 的 IMAGE 分支已接受 JPEG + PNG 签名 + WebP（RIFF…WEBP）
- **位置**：`domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/AttachmentContentPolicy.kt:8`
  `MessageType.IMAGE -> header.startsWith(0xFF, 0xD8, 0xFF)` —— **只接受 JPEG**
- **复现**：
  1. 把一张 PNG 放到相册（本次用 `/sdcard/Pictures/audit-test.png`，已 media scan）
  2. 进入单聊 → 点 `+`（Attachments）→ `Image` → 选该 PNG → `Send`
  3. 再用同目录 `audit-test.jpg` 重复一次作对照
- **期望**：PNG 与 JPEG 都能作为图片发送（PNG 魔数 `89 50 4E 47`）
- **实际**：PNG 被拒，顶部灰条 `The file content does not match the selected media type`，消息显示红色感叹号；同流程选 JPEG 则正常发出
- **证据**：`/tmp/md/audit/B29-state.png`（PNG 报错）、`/tmp/md/audit/B35-jpegsent.png`（JPEG 成功对照）
- **二次复现（2026-11-30 09:40，独立账号）**：`/tmp/md/audit/R24-after-send.png`。logcat 原文：
  `W ChatDetailViewModel: com.maodouchat.domain.messaging.AttachmentCryptoException: UNSUPPORTED_MEDIA_CONTENT`
  `at com.maodouchat.attachment.AttachmentContentInspectorKt.validateAttachmentContent(AttachmentContentInspector.kt:25)`
  `at com.maodouchat.attachment.DefaultAttachmentPreparationService.prepare-BWLJW6A(AttachmentPreparationService.kt:53)`
- **疑似根因**：`AttachmentContentPolicy` 的 IMAGE 分支只列了 JPEG 魔数；调用侧 `app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailMedia.kt:93` 对所有相册图片一律用 `MessageType.IMAGE`，未按实际格式分流；`app/src/main/java/com/maodouchat/attachment/AttachmentContentInspector.kt:25` 抛 `UNSUPPORTED_MEDIA_CONTENT` → `ChatFileTransferController.kt:214` → 文案 `chat_attachment_content_mismatch`

#### D4 · 会话列表「+」菜单里的「Start group chat / New channel」都只是跳到通讯录 Tab，不打开对应创建页

- **严重度**：P1 · 主路径不可用（入口语义与行为不符，用户找不到建群/建频道页）
- **状态**：✅ **已修复** — PR #2300（`9e921e99f`）在两份实现里都补上了 `ContactsCreateIntent.request(NEW_GROUP / NEW_CHANNEL)`；回归测试 `ChatListFabRoutingTest` 已转 **GREEN**
- **位置**：`app/src/main/java/com/maodouchat/ui/screen/chatlist/ChatListFab.kt:64-80`（三处 `onClick` 都只有 `onNavigateToTab(MainTab.CONTACTS)`）；同一逻辑在 `app/src/main/java/com/maodouchat/ui/screen/chatlist/ChatListScaffoldChrome.kt:186-200` 重复一份
- **复现**：
  1. 在 Chats 页点右上角 `+`
  2. 点 `Start group chat`
  3. 观察落点
- **期望**：直接进入建群页（选成员 + 填群名）
- **实际**：只切到 `Contacts` 标签页，用户必须再自己找到 `New group` 才能建群；`New channel` 同样只切 Tab
- **证据**：`/tmp/md/audit/B47-newgroup.png`（点了 Start group chat）、`/tmp/md/audit/B48-contacts.png`（落到 Contacts 列表）
- **二次复现（2026-11-30 09:28，独立账号 `u_be95d3c3`）**：三个菜单项逐个点，落点全部是 `Contacts` Tab，且没有打开任何建群/建频道页。截图 `/tmp/md/audit/R02-group-tap.png`（Start group chat）、`/tmp/md/audit/R03-channel-tap.png`（New channel）、`/tmp/md/audit/R04-addcontact-tap.png`（Add contact）；菜单本身在 `/tmp/md/audit/R01-fab-menu.png`
- **对照（正常路径）**：Contacts → `New group` → 填名 → 勾成员 → `Create` 可成功建群（`/tmp/md/audit/B49-newgroup.png`、`/tmp/md/audit/B52-groupcreated.png`，建出 `Audit Group Test`）

#### D5 · 「组件排版工作台」在跟随系统深色时整页白底，且拖拽排序完全不生效

- **严重度**：P1 · 主路径不可用（页面在深色模式下不可读；页面唯一功能「拖拽排序」无效）
✅ **已修复** — PR #2301（`d4e071614`）：深色判定改 `LocalDarkTheme.current`；拖拽改 `draggable(startDragImmediately = true)`，手柄一按下就消费事件，父级 `verticalScroll` 抢不到手势
- **位置**：
  - 深色判定：`app/src/main/java/com/maodouchat/ui/screen/settings/ThemeWorkbenchScreen.kt:72` `val isDark = currentMode == "dark"` —— 忽略 `system` / `scheduled`
  - 拖拽阈值：同文件 `:221` `val thresholdPx = 220f`（与 `ThemeWorkbenchWidgets.kt:110` 的 `detectDragGestures` 组合）
- **复现**：
  1. 设置 → General → Theme 选 `System`（设备 `general_settings.xml` 中 `theme_mode=system`）
  2. 系统深色模式下进入 设置 → General → `组件排版工作台`
  3. 观察整页背景；再长按右侧 `≡` 手柄向上拖到第一个卡片上方，松手
- **期望**：① 背景跟随深色（同页 General/Edit Theme 均正确深色）；② 拖拽后卡片顺序改变
- **实际**：① 整页纯白底 + 深色文字，与其他页面严重不一致（`Edit Theme` 用 `MaterialTheme.colorScheme.background`，正常）；② 顺序完全不变，实测 3 次（700ms 滑动、2000ms 滑动、`input draganddrop` 1500ms）均无变化，前后 uiautomator 节点顺序完全一致
- **证据**：`/tmp/md/audit/C24-drag-slow.png`（白底工作台，4 张卡片顺序未变）、`/tmp/md/audit/C22-workbench-before.png`、`/tmp/md/audit/C25-general-back.png`（同设备同模式下 General 页正常深色，作为对照）
- **疑似根因**：深色部分用 `currentMode == "dark"` 而非 `MaodouchatTheme` 的 `useDark`（`ui/theme/Theme.kt:157-161` 已正确处理 `system`/`scheduled`/`oledBlack`）。拖拽部分：`detectDragGestures` 只在 36dp 手柄上，`verticalScroll` 父容器会抢手势，长距离拖拽时 `dragOffsetY` 达不到 220px 阈值（未最终定位）

### P2（体验缺陷）

#### D6 · 隐私对话框「Nobody」选项被挤成两行「Nobod / y」

- **严重度**：P2 · 体验缺陷（选项文字断行，视觉明显异常）
✅ **已修复** — PR #2301（`d4e071614`）：隐私弹窗改用 `SettingsSegmentedRow`（每段 `weight(1f)` + `maxLines = 1` + 省略号），宽度永远三等分
- **位置**：`app/src/main/java/com/maodouchat/ui/screen/settings/SettingsPrivacyCluster.kt:65-77`
  `Row(horizontalArrangement = Arrangement.spacedBy(8.dp))` 内三个 `FilterChip`，`label = { Text(label) }` 未限制 `maxLines`
- **复现**：
  1. 设置 → `Privacy`
  2. 看「Who can see you online」这一行
- **期望**：三个选项 `Everyone / Contacts / Nobody` 单行显示
- **实际**：第三个选项断行为 `Nobod` + `y`（uiautomator 中该节点 bounds 为 131×89，其余两个为 154×45，高度翻倍即为断行证据）
- **证据**：`/tmp/md/audit/C12-privacy.png`、`/tmp/md/audit/C15-privacy-reopen.png`、`/tmp/md/audit/C19-priv-reopen2.png`
- **说明**：功能本身正常——点 `Contacts` 再 `Save`，重开对话框仍保持 `Contacts`（已实测持久化）

#### D7 · 会话列表草稿前缀与内容粘连：「Draftaudit test 001」

- **严重度**：P2 · 体验缺陷
- **状态**：✅ **已修复** — PR #2297（`f2244df52`）把资源改成 `Draft · ` / `草稿 · `；回归测试 `DraftPrefixFormatTest` 已由 IGNORED 转 **GREEN**
- **位置**：`app/src/main/java/com/maodouchat/ui/screen/chatlist/ChatListComponents.kt:120`
  `stringResource(R.string.chat_draft_prefix) + draftText`（缺分隔符；`values-en/strings.xml:365` 的 `Draft` 与 `values/strings.xml:356` 的 `草稿` 都无尾随空格）
- **复现**：
  1. 进入任一会话，输入 `audit test 001` 但不发送
  2. 用界面左上角返回按钮回到 Chats 列表
  3. 看该会话副标题
- **期望**：`Draft · audit test 001` 或 `Draft: audit test 001`
- **实际**：`Draftaudit test 001`（中文本地化下为 `草稿audit test 001`）
- **证据**：`/tmp/md/audit/B13-general2.png`、`/tmp/md/audit/B43-list.png`
- **二次复现（2026-11-30 09:38 / 09:41，独立账号）**：草稿正文含空格时同样粘连。
  `/tmp/md/audit/R19-draft-typed.png`（聊天页输入 `draft probe 001`，受 adb 空格截断只进了 `draft`）→
  `/tmp/md/audit/R20-list-draft.png`（列表显示 `Draftdraft`）；
  再用无空格串复现 `/tmp/md/audit/R22-list-draft2.png`（`DraftdraftDRAFTPROBE`）；
  最后补齐带空格正文 `/tmp/md/audit/R25-draft-spaced.png`（`DraftdraftDRAFTPROBEaudit test 001`）。三次均为「前缀 + 正文，零分隔符」

#### D8 · 附件菜单发送后不自动收起

- **严重度**：P2 · 体验缺陷（遮挡消息区，需手动关闭）
- **状态**：✅ **已修复** — PR #2300（`9e921e99f`）
- **位置**：未定位（`ChatDetailComposer.kt:155` 的 `showAttachMenu` 状态在发送回调中未复位）
- **复现**：
  1. 进入单聊 → 点 `+` → `Image` → 选图 → `Send`
  2. 消息发出后观察底部
- **期望**：发送成功后附件九宫格自动收起，回到正常输入栏
- **实际**：九宫格仍停留在屏幕上，需再点一次 `+` 或返回键才消失
- **证据**：`/tmp/md/audit/B29-state.png`、`/tmp/md/audit/B35-jpegsent.png`
- **二次复现（2026-11-30 09:40，独立账号）**：`/tmp/md/audit/R24-after-send.png`——图片 `Send` 之后（且这次还发送失败）附件九宫格仍然展开并占据约半屏（Image / Send view-once / Spoiler / Paste / Video / File / Voice / Location / Live location / Schedule / Quick phrase / Contact / Silent send 全部可见），消息区被压到只剩一条缝。用户必须再点一次 `+` 才能收起

#### D9 · 全局搜索的类型筛选（Images / Files）结果为空时无空态文案

- **严重度**：P2 · 体验缺陷（用户无法区分「无结果」与「页面卡死/加载中」）
- **状态**：✅ **已修复** — PR #2300（`9e921e99f`）为带筛选的空结果补了空态（`GlobalSearchEmptyText.kt`）
- **位置**：未定位（全局搜索分页结果为空的分支缺少空态 Composable；已有文案 `chat_search_no_results` / `chat_semantic_search_no_results` 未被该分支使用）
- **复现**：
  1. Chats → 搜索图标进全局搜索
  2. 点 `Images` 筛选（查询框为空，或有查询但无命中，均如此）
  3. 对照：点 `All` 筛选
- **期望**：任何类型筛选无结果时都显示空态，例如 `No matching images` / `No matching files`
- **实际**：`Images` 整页纯空白、无任何文字；`Files` 同样纯空白。只有 `All` 分支有空态 `No relevant messages found`
- **证据**：`/tmp/md/audit/R05-images-empty.png`（Images 空态，整页空白）、`/tmp/md/audit/R08-images-nohit.png`（Images + 无命中查询，仍空白）、`/tmp/md/audit/R09-files-empty.png`（Files 同样空白）、对照 `/tmp/md/audit/R07-all-nohit.png`（All 显示 `No relevant messages found`）；早期证据 `/tmp/md/audit/B41-images-filter.png`、`/tmp/md/audit/B40-searchresults.png`、`/tmp/md/audit/B42-images-empty-query.png`

---

## 已排除的误报（保留排查记录，防止后人重复踩坑）

### X1 · 「发送失败的图片气泡渲染成空会话列表占位 UI」——**误报，非缺陷**

- **曾被当成**：图片消息气泡里出现了 `No chats yet` / `Add friend or scan a code to start your first encrypted chat` / `Add contact` + `Scan`，看起来像把聊天列表的空态 Composable 误用成了图片占位符（P1，功能不可用）
- **排查结论**：**气泡渲染是正确的**——它显示的就是我选中的那张图片本身
- **证据链**：
  1. `/tmp/md/audit/R24-after-send.png`：气泡内是 `No chats yet` 卡片 + 右下角 `Send failed`
  2. `/tmp/md/audit/R26-picker.png`：重新打开同一个相册选图器，`Recent` 九宫格里全是审计过程中留在设备上的 **App 截图**——包括登录页（还带着输入到一半的 `a@test.local`）、注册页、以及**一张内容就是 `No chats yet` 空会话列表**的截图
  3. 也就是说，我选中的那张「照片」本身就是一张 App 截图，气泡如实渲染了它
- **为什么容易误判**：审计设备 `/sdcard/Pictures` 里混入了大量 App 自身截图，选图时从缩略图分辨不出内容；再加上该消息同时处于 `Send failed` 状态，视觉上很像「占位 UI 错乱」
- **如何避免**：真机验证图片气泡时，必须先把一张**内容已知且唯一**的测试图推入相册（本次的 `audit-test.jpg` / `audit-test.png`），不要用设备上来源不明的截图
- **结论**：不计入缺陷清单，D1–D10 编号不变

### X2 · 「应用锁在进程恢复后被绕过」——**主 Activity 不成立；小组件配置页成立并已修**

- **曾被当成**：`AppLockGate` 用 `rememberSaveable(locked) { mutableStateOf(!locked) }`，
  解锁后 `unlocked=true` 进入 Activity saved state，进程重建后直接渲染 content。
- **主 Activity 结论：不成立（误报）**。`MainActivity` 的 `onUnlocked` 会先
  `surfaceGateController.onAppLockUnlocked(...)`，把 `showAppLock` 置 `false`，整个
  `AppLockGate` 离开 composition。解锁状态下 saved state 中没有这个 Composable 的
  `unlocked=true`，所以进程重建时 `initialState()` 仍走 `shouldLock()`，先显示锁屏。
  原探针（只 `locked=true`、从不解锁）得到 content=0，不能作为安全证明；它根本没走到
  “解锁后再恢复”的状态。
- **小组件配置页：成立（真缺陷）**。`ConversationWidgetConfigActivity` 的 `onUnlocked`
  只把 `requiresUnlock=false`，`AppLockGate` 仍留在 composition。解锁后保存 / 恢复时，
  `locked` 已是 `false`，`unlocked` 被 `rememberSaveable` 存为 `true`；若随后任务以
  `locked=true` 重建（新进程恢复），gate 优先恢复 `unlocked=true`，直接渲染会话选择内容。
- **复现证据**：
  - Robolectric：`app/src/test/java/com/maodouchat/security/AppLockGateRestoreTest.kt`
    用真实 `BiometricPrompt` ViewModel 成功回调解锁；修复前
    `MAIN_RESTORED_CONTENT=0`、`WIDGET_RESTORED_CONTENT=1`（红灯），修复后均为 0。
    原始日志与 XML 在 `docs/evidence/applock/`。
  - 设备：基线包解锁小组件配置页 → HOME（Android “不保留活动”保存 icicle 并销毁
    Activity）→ `kill -9`（`pidof` 为空，任务仍保留 `mHaveState=true`）→ 重开同一 task，
    直接显示 `Widget settings`，无锁屏
    （`docs/evidence/applock/2026-12-02-device-baseline-process-death-content.png`）；
    修复包同流程先出 `Unlock Maodouchat`
    （`docs/evidence/applock/2026-12-02-device-fixed-process-death-locked.png`）。
- **修复**：`AppLockGate` 的 `unlocked` 改为进程内 `remember(locked)`，不写 saved state；
  `locked` 变化时仍重新按当前锁状态初始化。`AppLockPolicy` / `AppLockManager` 未放宽。
- **回归单测**：`AppLockManagerProcessRestoreTest` 固定“进程内标记为 null ⇒
  `shouldLock=true`”。
- **结论**：主 Activity 的假设排除；小组件配置页的恢复绕过按缺陷修复，编号记为 **X2**。

---

## 存疑（复现不稳定，需后续确认）

### S1 · 详情页按系统返回键偶发落到「通讯录」Tab 而非「会话」列表

- 首次观察到：Chats → 会话 → 按系统 Back → 落到 `Contacts` 页（`/tmp/md/audit/B56-back2.png`），再按 Back 直接回 launcher（`/tmp/md/audit/B57-back3.png`，logcat `topResumedActivity=NexusLauncherActivity`）
- **复现尝试**：按同一路径重试 3 次，**3/3 都正确回到 Chats 列表**（`/tmp/md/audit/C28-back-run1.png` 等）
- 疑点：`app/src/main/AndroidManifest.xml:54` 开了 `android:enableOnBackInvokedCallback="true"`，而 `ChatDetailBackHandler.kt:14` 的 `BackHandler` 只在「溢出菜单 / 多选 / 搜索条」打开时 `enabled`；其余情况返回交给 NavController 默认行为。首次那条路径经过了 `Settings → General → 工作台` 的多次进出，怀疑与 Tab 状态被 `AppNavigationEvents` 改写有关，未定位
- **建议**：等主路径稳定后，专门用「进详情 → 返回 → 连续 20 次」的脚本压测

### S2 · 设置页滚动到中段时底部行被悬浮胶囊 dock 遮挡

- 观察到：设置页滚到中段，`Share profile` / `About` 被胶囊 dock 压住（`/tmp/md/audit/D04-dark-settings.png`）
- 但滚到最底后两行完全可见（`/tmp/md/audit/D06-settings-bottom.png`），说明是滚动过程中的瞬时遮挡而非永久遮挡
- 相关代码：`app/src/main/java/com/maodouchat/ui/screen/settings/SettingsScreen.kt:241` 用 `Spacer(Modifier.height(FloatingBottomBarContentPadding + 72.dp))` 塞在 `verticalScroll` 的 Column 里；正确做法见 `app/src/main/java/com/maodouchat/ui/screen/chatlist/ChatListContent.kt:201`（`LazyColumn` 的 `contentPadding`）
- **存疑原因**：属滚动过程中的视觉重叠，是否算缺陷取决于产品预期，未复现为永久遮挡

---

## 已实测正常（计入覆盖）

- **登录**：`a@test.local` / `Test1234!` 密码登录成功，token 持久化，冷启动恢复登录态（×10 次无崩溃）
- **会话列表**：4+1 个会话渲染；文件夹芯片 `All / Unread / Groups / Direct / New folder / Manage folders`；顶部 4 个图标 `Search / Notification Center / Archived / Add contact`；`+` 菜单 5 项齐全
- **聊天详情头部**：`Safety number / Voice call / Video call / More` 齐全
- **附件菜单 12 项**：`Image / Send view-once photo / Spoiler photo / Paste image / Video / File / Voice / Location / Live location / Schedule send / Quick phrases / Contact / Silent send`
- **相册选图流程**：选图 → 预览（`Send image / Choose again / Cancel / Send`）→ 发送，JPEG 可成功
- **全局搜索**：能搜到 `audit test 001`（`/tmp/md/audit/B40-searchresults.png`），`Recent searches` + `Clear` 正常
- **建群（正确路径）**：Contacts → `New group` → 填名 → 勾成员 → `Create`，建出 `Audit Group Test`
- **通知设置（完整覆盖 6 个开关 + 3 个选择器）**：
  - 总开关关闭后 5 个子项全部正确置灰（`enabled=false`），重新打开后恢复
  - `Message sounds` / `Vibration` / `Notification previews` / `AI task reminders` 逐个切换均生效，离开页面再回来状态保持
  - `Send test notification` 真的发出通知（`adb shell cmd notification list` 可见 tag `maodouchat_test`，有提示音）
  - `Call ringtone` / `Group ringtone` 正确拉起系统铃声选择器
  - `Do-not-disturb schedule` 对话框可开关、快捷区间（`Night 22–7` / `Noon 12–14` / `Sleep 0–8`）可点、`Save` 后摘要更新为 `Every night 00:00 – 08:00`，改回 `Night 22–7` 后摘要恢复 `Every night 22:00 – 07:00`
- **隐私对话框**：`Everyone / Contacts / Nobody` 可切换，`Show status` / `Allow discovery` 开关可用，`Save` 后重开保持选中项（持久化正常，仅文案断行见 D6）
- **设置各二级页**：`Security Center`（显示 `End-to-end encryption is not ready` + `0 confirmed devices`）、`My reports`、`Blocked users`、`My posts`、`All starred messages`、`Notifications`、`Privacy`、`AI and privacy`、`General` 全部可打开并正确返回
- **深色模式**：Chats / Explore(Feed) / Settings / 各设置子页均无白块黑字（唯一例外是 D5 的工作台）

---

## 未覆盖

以下功能簇**没有实测**，原因写在各条后面。后续 worker 修完上面 9 条后应优先补测这些。

| 功能簇 | 未覆盖原因 |
|---|---|
| 1. 注册 / 找回密码完整闭环 | ✅ **2026-12-02 已补测跑通**（`qa/auth-register-reset-loop`，独立 8081 实例 + `DEV_LOG_CODES=true`）：注册 API 与 UI 均完成、注册后自动登录；找回密码重置后新密码登录 200、旧密码登录 401；账号枚举无泄漏，5 次失败 / 15 分钟锁定实测生效。首轮发现的 4 条已处理：弱密码返回 `PASSWORD_TOO_SHORT`、邮箱格式先于验证码校验、7 位强度最高 `FAIR`；重复邮箱 409 复核为正确 REST 语义且客户端已映射，无需修改。红绿输出与 8081 复跑证据见 `docs/evidence/qa-auth/`。 |
| 3. 聊天详情：语音 / 文件 / 位置 / 贴纸 / 回复 / 转发 / 编辑 / 撤回 / 删除 / 复制 / 翻译 / @提及 / 已读回执 | 只验证了附件菜单入口存在与图片发送；其余需要双端可见性（已读回执、撤回、回复）或时间不足。**注意**：所有这些操作都要经过 D1 的输入栏，发送侧大概率同样受阻 |
| 4. 群聊：拉人 / 踢人 / 管理员 / 群公告 / 群设置 / 退群 | 只测了建群；成员管理需要第二个可交互账号 |
| 5. 通讯录：好友申请 / 备注 / 分组 / 拉黑 / 举报 / 二维码 | 只看了列表渲染与 `New group` 入口 |
| 6. 发现：发帖 / 点赞 / 评论 / 附近 / 朋友圈 | ✅ **2026-12-02 已补测**（`qa/explore-feed-audit`）：发帖/点赞/评论/举报/作者主页/我的动态/空态错误态完成 API+UI 实测；修复内部 code 直显、801 字评论静默失败、自赞中文原文、错误空态重复标题 4 条缺陷。附近 UI 被 `RuntimeFlagPolicy.FORCED_OFF_KEYS` 硬关闭，仅完成 API 验证。证据与红绿输出见 `docs/explore-audit.md`、`docs/evidence/explore/`。 |
| 8. 通话：音频 / 视频 / 来电 / 拒接 / 挂断 / 群通话 | ✅ **2026-12-02 已补测单端可验证部分**（`qa/call-secretchat-audit`）：入口与功能开关、来电拒接/挂断/超时三条终态（fake 状态机）、静音/视频/切摄像头接线、弱网/CONNECTION_STATS 提示、权限拒绝降级、客户端通话记录与未接计数全部由单测覆盖；服务端信令用真实 REST 验证了 offer/pending/reject/hang-up、自呼 400、目标不存在 404、无共同会话 403、被拉黑 403、邀请限流 429（`Retry-After: 60`）、ICE 配置 200。**发现并修复 2 条错误文案缺陷**：普通 `Throwable.message` 与控制器 catch 的 `e.message` 会经 `%1$s` 模板直出（原始 socket 主机名 / WebRTC 内部 token），中英同步修掉（commit `df390d327`、`6a21db821`）。**环境阻塞**：双端 WebRTC 媒体面（麦克风/摄像头/编解码/弱网恢复）与通知点击→来电页真实链路需第二台设备，本机只有一台 AVD 且被其它 worker 占用；服务端**没有**通话历史/未接计数 REST 存储，计数只在客户端本地。详见 `docs/call-secretchat-audit.md`。 |
| 9. 群玩：接龙 / 打卡 / PK / 投票 | ✅ **2026-12-02 已补测**（`qa/groupplay-ai-audit`，`localhost:8080` 真实双账号）：投票创建/投票/改票/关闭/票数一致/0 票无 NaN/非成员拦截、接龙发起/参与/重复幂等/顺序、打卡重复与连续天数、PK 双方计分/改票/结束态均通过；发现并修复 1 条内部 code 直出（`polls_disabled`），接龙无结束入口/端点、投票选项上限 12 与任务书 2~10 不一致记为存疑。证据 `docs/groupplay-ai-audit.md`、`docs/evidence/groupplay-ai/`。 |
| 10. AI：对话 / 摘要 / 翻译 / 智能回复 | ✅ **2026-12-02 已静态审计 + 离线验证**（`qa/groupplay-ai-audit`）：确认本地服务端无 chat inference 端点（`/api/ai/chat` 404）、宿主无模型 key、设备侧无 provider，**AI 后端未配置，无法端到端验证流式/停止/重试**；已修复 Agent 错误横幅直出上游 JSON，并补齐 401/403、429、超时、断网、5xx、禁用/未配置 provider 的分类文案（中英同步，7 个单测通过）。摘要/翻译/智能回复的无上下文提示、4000 字截断与 chatdetail 错误文案过滤已静态核对；工具审批无超时、Agent 无显式重试记为存疑。证据 `docs/groupplay-ai-audit.md`、`docs/evidence/groupplay-ai/`。 |
| 11. 锁屏 / 应用锁 / 密聊 | ✅ **2026-12-02 已补测单端可验证部分**（`qa/call-secretchat-audit`）：应用锁开/关、错误 PIN 5 次→30s 锁定、进程恢复仍锁定（X2/#2401 已修，未重复修）、密聊入口条件提示、`secret_chat_disabled`→「密聊已由管理员关闭」（修复 commit `bd140dad0`）、盲水印嵌取 7/7、密聊拒绝转发/复制/导出/搜索 21/21、`FLAG_SECURE`+最近任务快照隐藏、通知正文打码、发送失败三分类本地化全部由单测/静态核对覆盖；`POST /api/chats chatType=SECRET` 实测 201。**环境阻塞**：真实 Signal `CONFIRMED` 下的密聊收发（本机 PENDING、无第二台已确认设备）；设备 PENDING 的自助恢复卡片存在，但其失败对话框仍直出 `exception.message`（`DeviceIdentityResetCard.kt` 在允许编辑边界外，记为存疑）。详见 `docs/call-secretchat-audit.md`。 |
| 12. 搜索：聊天内搜索 / 搜索历史持久化 | 只测了全局搜索；聊天内搜索未进 |
| 13. 通知中心 / 推送投递 | ✅ **2026-12-02 已补测（WS 链路）**：本仓库无 FCM/厂商推送（`FcmPushService.isConfigured=false`），验证了 WS 在线投递、断网恢复后 durable-inbox 补投且不重复、单聊/群聊通知标题正文、预览关闭脱敏、静音不投递、后台/前台/杀进程点击定位、通知中心筛选/未读/删除，以及 Android 13 权限拒绝后的 banner 与系统设置入口。真实 FCM、头像 bitmap 和同一安装内账号切换未验证（环境/边界限制），详见 `docs/notif-push-audit.md` 与 `docs/evidence/notif-push/`。 |

### 测试环境限制（与真实缺陷严格区分）

1. **无法做双端收发**：乙账号（`b@test.local`）在服务端 `GET /api/keys/{userId}/devices` 下**没有任何 Signal 设备**；甲账号设备为 `91(CONFIRMED)` + `246/252(PENDING)`。`PENDING` 设备需在另一端批准才能建立加密会话，本次无法自助批准。因此**所有 E2EE 发送都会失败**——这是 D2 的触发条件，但「发不出去」本身不是 bug，D2 的 bug 是错误码泄漏 + 无恢复入口；「为什么会永久 PENDING」的根因是 D10。
2. **只有一台模拟器**：宿主 24GB 内存，第二台 AVD 启动后数十秒即被系统回收（已试 headless 与带窗口两次），因此所有需要双端的场景（通话、已读回执、群成员管理）都无法验证。
3. **审计期间设备曾被他人覆盖安装**：08:20 左右设备上被装过另一分支（PR #2294）的包，导致登录态下冷启动 100% 崩溃（RenderThread 栈溢出，`libhwui.so prepareTreeImpl` 递归）。恢复为 `origin/main` 基线包后恢复正常，**本文档所有结论均基于恢复后的基线包**。该崩溃属另一分支问题，不计入 main 的缺陷清单。
4. **本地 H2 服务端账号被重置过**：09:30 复查时 `POST /api/auth/login` 用 `a@test.local / Test1234!` 返回的是 `u_be95d3c3-10fe-4152-be93-39186a02ca19`（`atest`），`b@test.local` 不存在——即服务端已不是审计开始时的数据集，甲的会话列表为空。为完成 D3/D7/D8 的真机复现，我通过公开 API 重新注册了 `b@test.local` 并建了一条 `a↔b` 单聊（`c_08d464a4-b7ef-4c47-af2c-9acd337a0434`）。**这是测试数据重建，不是产品缺陷**；也因此 D7/D8 的会话 ID 与首轮（`c_1681bdd0-…`）不同。

---

## 截图索引

全部截图位于 `/tmp/md/audit/`，已打包为 `/tmp/md/audit-shots.tar.gz`。

> 2026-11-30 09:28–09:41 的二次复现证据以 `R` 前缀命名（`R01`–`R25`），在同一目录下。

| 缺陷 | 截图 |
|---|---|
| D1 | `C29-composer-repro.png`、`B06-composer-p0.png`、`B08-sent.png` |
| D2 | `B18-sent.png`、`B54-groupsent.png`、`C29-composer-repro.png` |
| D3 | `R24-after-send.png`、`B29-state.png`（PNG 失败）、`B35-jpegsent.png`（JPEG 成功） |
| D4 | `R01-fab-menu.png`、`R02-group-tap.png`、`R03-channel-tap.png`、`R04-addcontact-tap.png`、`B47-newgroup.png`、`B48-contacts.png`、`B49-newgroup.png`、`B52-groupcreated.png` |
| D5 | `C24-drag-slow.png`、`C22-workbench-before.png`、`C25-general-back.png` |
| D6 | `C12-privacy.png`、`C15-privacy-reopen.png`、`C19-priv-reopen2.png` |
| D7 | `R19-draft-typed.png`、`R20-list-draft.png`、`R22-list-draft2.png`、`R25-draft-spaced.png`、`B13-general2.png`、`B43-list.png` |
| D8 | `R24-after-send.png`、`B29-state.png`、`B35-jpegsent.png` |
| D9 | `R05-images-empty.png`、`R08-images-nohit.png`、`R09-files-empty.png`、`R07-all-nohit.png`（对照）、`B41-images-filter.png`、`B40-searchresults.png`、`B42-images-empty-query.png` |
| D10 | API 级复现，无 UI 截图 |
| S1 | `B56-back2.png`、`B57-back3.png`、`C28-back-run1..3.png` |
| S2 | `D04-dark-settings.png`、`D06-settings-bottom.png` |
