# 设置二级页审计（静态 + JVM 单测）

- 仓库：`xalor888/Maodouchat`
- 基线：`origin/main` @ `3e01c68b6`
- 分支：`qa/settings-secondary`
- 范围：`app/src/main/java/com/maodouchat/ui/screen/settings/**` 及设置相关 domain 策略
- 环境约束：本轮不使用模拟器（`emulator-5554` 被其它 worker 占用），只做静态审计、JVM/Robolectric 单测与编译验证；服务端 `localhost:8080` 只读。

## 结论摘要

| 页面 | 结论 | 修复数 |
|---|---|---|
| 1 Security Center | 设备状态/错误本地化通过；设置页缺少 D10 设备身份重置入口（已修） | 1 |
| 2 Privacy | 三档在线可见性、Show status、Allow discovery 均真实落库；保存失败本地化通过 | 0 |
| 3 Notifications | 跨午夜通过；起止相同会“显示已启用但永不生效”（已修）；权限被拒无引导（已修）；预览开关持久化通过 | 2 |
| 4 General | 语言/Enter/字号/主题持久化通过；主题初始值绕过归一化（已修） | 1 |
| 5 Data & Storage | 缓存清理、自动下载持久化、失败提示通过 | 0 |
| 6 AI and privacy | 开关均持久化；未配置本机模型仍宣称“已就绪”（已修）；AI 调用记录区永远为空却可刷新（已修） | 2 |
| 7 Blocked / Reports / Posts / Starred | 空态/失败态/跳转基本通过；取消屏蔽失败在列表分支静默、隐私弹窗失败误显示空态（均已修） | 2 |
| 8 About | `versionName` 来源正确；缺少开源许可入口（已修） | 1 |
| 9 通用 | 设置页错误串统一走 `SettingsServerErrorText`；字符串中英 key 完全同步 | 0 |

## 逐页矩阵

### 1. Security Center

| 检查项 | 结论 | 证据 |
|---|---|---|
| 设备列表状态 PENDING/CONFIRMED | 通过。PENDING 有独立错误色 chip 与“等待批准”提示；CONFIRMED 参与 `confirmedDeviceCount`；当前设备不可移除 | `AccountSecurityDisplayRows.kt:54`、`SettingsAccountSecurityDevices.kt` |
| 设备确认门槛 | 通过。只有本机已 CONFIRMED 时才允许批准其它 PENDING 设备 | `SettingsAccountSecurityDevices.kt` 的 `currentDeviceConfirmed` |
| 重置设备入口可达性 | **缺陷已修**。聊天详情有 `DeviceIdentityResetBanner`，设置页此前没有入口；现在安全中心的设备区在 D10 死锁状态显示重置行与密码确认弹窗 | `SettingsDeviceIdentityResetSection.kt:43`、`SettingsAccountSecurityDevices.kt:48` |
| 错误文案本地化 | 通过。设备加载/确认/移除失败走 `SettingsServerErrorText.localize`，不直出服务端 code | `SettingsServerErrorText.kt`、`SettingsAccountSecurityScreen.kt` 的 `SettingsErrorState` |

### 2. Privacy

| 检查项 | 结论 | 证据 |
|---|---|---|
| Everyone / Contacts / Nobody 持久化 | 通过。`onlineVisibility` 进入 `SettingsPrivacyPatch` → `SettingsRepository.savePrivacy` → `ApiService.updatePrivacy`；服务端 `PrivacyService.updatePrivacyWithTransitions` 落库 | `SettingsPrivacyController.kt`、`server/.../PrivacyService.kt:28-56` |
| Show status 开关 | 通过。`showStatus` 仅在脏字段集合内提交，成功后用服务端返回值刷新基线 | 同上 |
| Allow discovery（searchable） | 通过。`searchable` 同上；服务端搜索查询按 `Users.searchable` 过滤 | `SettingsPrivacyController.kt`、`UserRepositoryQueries.kt` |
| 保存失败提示 | 通过。`settings_privacy_save_failed` 本地化兜底 | `SettingsPrivacyController.kt` |
| 脏字段/取消恢复 | 通过。取消时恢复 `loadedPrivacy` 基线；保存中忽略重复切换 | `SettingsPrivacyController.kt` |

### 3. Notifications

| 检查项 | 结论 | 证据 |
|---|---|---|
| 跨午夜窗口 | 通过。`start > end` 按跨天处理；`LocalNotificationSuppressPolicy` 已有单测 | `LocalNotificationSuppressPolicyTest.kt` |
| 开始 == 结束 | **缺陷已修**。此前只做 0–1439 钳制，保存后 `dndEnabled=true` 但抑制策略把等值窗口视为空窗口，通知照常弹出。现在 domain 层 `isEmptyWindow` 拒绝保存，弹窗内联报错并禁用保存，VM 对开关路径二次拦截 | `DndWindowPolicy.kt:17`、`SettingsNotificationDndCluster.kt:24`、`SettingsNotification.kt:396` |
| 通知预览开关 | 通过。`setPreviewEnabled` 走 `updateLocal` → `NotificationPreferences.save` + 服务端同步 | `SettingsNotificationTogglesCluster.kt`、`SettingsNotificationSyncCluster.kt` |
| 权限被拒引导 | **缺陷已修**。设置页此前从不检查系统通知权限；现在 ON_RESUME 重新检查，被拒时显示错误色横幅并可打开系统通知设置 | `SettingsNotification.kt:130`、`SettingsNotificationPermissionBanner.kt` |

### 4. General

| 检查项 | 结论 | 证据 |
|---|---|---|
| 语言切换 | 通过。`AppLocaleManager.setMode` 写 `general_settings`，33+ 走 `LocaleManager`，低版本自身 `recreate()`；无重复 recreate | `AppLocaleManager.kt:37-51`、`SettingsGeneralDisplayCluster.kt` |
| Enter to send | 通过。写入 `ComposerPreferences` 后立即回读 | `SettingsGeneral.kt:206-210` |
| 字体大小 | 通过。`ChatAppearancePreferences.setFontScale` 持久化并触发外观版本流 | `SettingsGeneralDisplayCluster.kt`、`ChatAppearancePreferences` |
| 主题跟随系统/浅色/深色/定时 | 通过。`ThemePreferences.setMode` 与云端 `ClientPrefsSync` 共用 `theme_mode`；设置页初始值改为经 `ThemeModePolicy` 归一化 | `SettingsGeneralThemeCluster.kt`、`SettingsGeneralSettingsViewModel.kt` |
| 悬浮 dock | 通过（存疑项）。`isDefaultTheme` 是硬编码 `true`，当前主题家族只有 maodou 为默认可选，功能上等价于常开；见“存疑项” | `SettingsGeneral.kt` |

### 5. Data & Storage

| 检查项 | 结论 | 证据 |
|---|---|---|
| 缓存清理 | 通过。`currentCacheBytes` 统计的四个目录与 `cleanupReturningBytes` 清理的目录一致，`before - after` 有实际意义 | `MediaCache.kt:303-326`、`SettingsGeneralCacheCluster.kt` |
| 清理失败提示 | 通过。异常走 `SettingsServerErrorText.localize(error, error_operation_failed)`；缓存大小刷新失败同样走本地化 infoMessage | `SettingsGeneralCacheCluster.kt` |
| 自动下载策略 | 通过（本机持久化）。`MediaAutoDownloadPreferences` 按账号写 `chat_display_settings`；未纳入 `ClientPrefsUpdateRequest`，属设备级偏好，见存疑项 | `MediaAutoDownloadPreferences.kt`、`SettingsGeneralDisplayCluster.kt` |

### 6. AI and privacy

| 检查项 | 结论 | 证据 |
|---|---|---|
| 各开关持久化 | 通过。总开关/本机授权/端侧安全走 `AiPrivacyPreferences`；自动翻译走 `setAutoTranslateIncoming`；图片 OCR 走 `ImageOcrPreferences`；写作风格走 `AiWritingStylePreferences` | `SettingsAiPrivacySwitchesCluster.kt`、`SettingsAiPrivacy.kt` |
| 后端/模型未配置时的诚实提示 | **缺陷已修**。此前没有 provider 配置也显示“一键开启全部 AI 体验”，顶部卡片会宣称全部就绪。现在 readiness 由 `AiSettingsReadinessPolicy` 计算，未配置本机模型时卡片显示“尚未配置本机模型：聊天内 AI 在配置前不会工作”，且不会进入“已全部开启”状态 | `AiSettingsReadinessPolicy.kt`、`SettingsAiPrivacy.kt:125-154` |
| AI 调用记录 | **缺陷已修**。客户端没有任何数据源（`auditLogs = emptyList()`），服务端 `/api/ai/audit` 路由已删除（`MinimalRouteTest` 断言 404）。此前 UI 提供“刷新”并显示“暂无记录”，等于假装可用。现在标题/hint/空态明确说明当前版本不保存也不展示记录，刷新按钮禁用为“不可用” | `SettingsAiPrivacy.kt:545`、`SettingsAiPrivacySyncCluster.kt:56`、`server/.../MinimalRouteTest.kt:1238` |
| 后端未配置时“一键开启” | 通过（与上同）。按钮不再把“全部开启”当作可用状态；文案明确要求先在下方配置服务商 | `SettingsAiPrivacy.kt` |

### 7. Blocked users / My reports / My posts / All starred messages

| 检查项 | 结论 | 证据 |
|---|---|---|
| Blocked users 空态/加载失败/重试 | 通过。空态、全屏失败态与重试按钮齐全 | `SettingsBlockedUsersScreen.kt` |
| Blocked users 取消屏蔽失败 | **缺陷已修**。此前 `error` 只在列表为空时渲染；列表非空时取消屏蔽失败完全静默。现在列表顶部渲染错误行，成功后清空错误 | `SettingsBlockedUsersScreen.kt` |
| 隐私页黑名单弹窗 | **缺陷已修**。加载/取消屏蔽失败时 `errorMessage` 未传入弹窗，`blockedUsers` 为空会误显示“没有屏蔽用户”。现在弹窗接收错误并优先显示错误，不再显示假空态 | `SettingsPrivacyCluster.kt`、`SettingsScreen.kt:316` |
| My reports 空态/加载失败/重试 | 通过。首次加载失败有全屏错误与重试；列表非空后没有刷新入口，故不存在“非空时刷新失败被吞”的可达路径 | `SettingsReports.kt` |
| My reports 列表项跳转 | 未实现（存疑项）。报告行不可点击跳到被举报的消息/帖子；导航层不在本轮可改边界 | `SettingsReports.kt` |
| My posts | 通过。设置入口跳转 `Routes.authorProfile(CurrentSession.ownerUserId())` | `MainTabPager.kt:185` |
| All starred messages | 通过。空态、失败态、重试、点击跳转消息、全局范围过滤 PIN/秘密聊天均有实现；错误文案来自 chatdetail 的 `userFacingErrorCopy`，见未修复项 | `StarredMessagesScreen.kt`、`StarredMessagesViewModel.kt` |

### 8. About / 版本信息

| 检查项 | 结论 | 证据 |
|---|---|---|
| versionName 来源 | 通过。来自 `PackageManager.getPackageInfo(...).versionName`，异常回退 `1.0.0`；版本号用于更新比较 | `AboutScreen.kt:1-80` |
| 服务器/隐私/安全摘要 | 通过 | `AboutScreen.kt` |
| 开源许可页 | **缺陷已修**。此前只有“开源地址”，没有许可入口。现在新增“开源许可”行，弹窗说明 Apache License 2.0、第三方依赖各自许可，并可打开仓库 LICENSE 全文 | `AboutScreen.kt:176-280` |

### 9. 通用检查

| 检查项 | 结论 | 证据 |
|---|---|---|
| 错误路径直出内部 code / 中文原文 / 英文异常串 | 设置页通过。通知/隐私/AI/设备/缓存/屏蔽统一走 `SettingsServerErrorText.localize` 或本地化通用兜底；新增设备重置弹窗也走本地化。chatdetail 的遗留问题见“未修复项” | `SettingsServerErrorText.kt`、各 VM/cluster |
| 开关是否真的持久化 | 通过。逐页确认写入 repository/prefs，不存在“只改 UI 不落盘”的假开关 | 见 1–8 行 |
| 文案中英同步 | 通过。`check-string-parity.py`：`zh=2747 en=2747 only_zh=0 only_en=0` | `docs/evidence/settings-secondary/gates.txt` |
| 行数上限/冻结门禁 | 通过。`check_caps.py`：`entries=54 mismatches=0`；`ClientArchitectureTest` 全绿 | `architecture-test.txt` |

## 缺陷清单（现象 / 根因 / 修复 / 证据）

### D1 勿扰计划起止相同：开关显示已启用但永不生效

- 现象：把开始与结束设成同一分钟并保存后，页面显示“每晚 22:00 – 22:00”，`dndEnabled=true`，但通知不会被抑制。
- 根因：`setDndSchedule` 只做 0–1439 钳制；`LocalNotificationSuppressPolicy` 明确把等值窗口视为空窗口。
- 修复：domain 新增 `DndWindowPolicy.isEmptyWindow`；VM 在 enabled 时拒绝保存并给本地化错误；弹窗内联报错且禁用保存。
- 证据：`dnd-red.txt`（未实现时编译红）→ `dnd-green.txt`；`DndWindowPolicyTest` 新增等值/跨夜用例。
- Commit：`324d04d2b fix(settings): 勿扰计划拒绝起止相同的空窗口`

### D2 通知权限被拒没有引导

- 现象：系统关闭通知权限后，设置页仍显示“接收新消息通知”开启，测试通知也不出现，没有任何解释或入口。
- 根因：通知页只读应用内开关，从不检查 `NotificationPostPermission`。
- 修复：新增纯策略 `NotificationPermissionGuidancePolicy`；通知页 ON_RESUME 重查权限，被拒时显示横幅并可打开系统通知设置。
- 证据：`notification-permission-red.txt`（策略缺失编译红）→ `notification-permission-green.txt`、`notification-permission-compile.txt`。
- Commit：`16a3e37f8 fix(settings): 通知页补充系统权限被拒引导`

### D3 屏蔽列表取消屏蔽失败静默

- 现象：列表里有用户时取消屏蔽失败，界面无任何反馈。
- 根因：`error` 只在 `error != null && blocked.isEmpty()` 的全屏失败态渲染。
- 修复：列表顶部渲染错误行；成功后清空错误。
- 证据：`blocked-users-compile.txt`、`blocked-users-path.txt`。
- Commit：`fcef7c316 fix(settings): 屏蔽列表取消屏蔽失败不再静默`

### D4 AI 调用记录永远为空却提供刷新

- 现象：页面显示“最近 AI 调用 / 暂无 AI 调用记录”，刷新永远无效。
- 根因：VM 每次 `refresh` 都写 `auditLogs = emptyList()`；客户端没有 audit API，服务端 `/api/ai/audit` 路由已删除。
- 修复：标题/hint/空态改为“当前版本不保存也不展示”；刷新按钮禁用并显示“不可用”。
- 证据：`ai-audit-path.txt`（客户端空列表 + 服务端无路由 + 测试断言 404）、`ai-audit-compile.txt`。
- Commit：`df60cdf51 fix(settings): AI 调用记录不再假装可用`

### D5 AI 未配置本机模型仍宣称已就绪

- 现象：没有任何 provider 配置时，“一键开启全部 AI 体验”仍显示并会进入“全部开启”。
- 根因：`allAiReady` 只检查 4 个本地开关，不检查 `LocalAiProviderStore.isConfigured`。
- 修复：新增 `AiSettingsReadinessPolicy`，readiness 纳入 provider 配置；未配置时顶部卡片显示真实提示，且不会进入“已全部开启”。
- 证据：`ai-readiness-red.txt`（策略缺失编译红）→ `ai-readiness-green.txt`、`ai-readiness-compile.txt`。
- Commit：`605e8e1d9 fix(settings): AI 未配置本机模型时不再宣称已就绪`

### D6 安全中心没有设备身份重置入口

- 现象：本机 PENDING 且无其它 CONFIRMED 设备时，用户从设置进入安全中心没有任何恢复入口；只有聊天详情有 D10 横幅。
- 根因：`DeviceIdentityResetBanner` 只挂在 chatdetail，设置页设备区未接入协调器。
- 修复：新增设置侧 `SettingsDeviceIdentityResetSection`，复用 `SignalIdentityResetCoordinator` 状态流，显示重置行 + 密码确认；错误经 `SettingsServerErrorText` 本地化。未改动 chatdetail。
- 证据：`security-reset-path.txt`、`security-reset-compile.txt`、`security-reset-token-ratchet.txt`。
- Commit：`b08f4eadd fix(settings): 安全中心补设备身份重置入口`

### D7 关于页缺少开源许可入口

- 现象：只有“开源地址”，没有许可说明。
- 根因：About 页未实现许可入口。
- 修复：新增“开源许可”行与弹窗，说明 Apache License 2.0、第三方依赖各自许可，并可打开仓库 LICENSE。
- 证据：`about-license-path.txt`、`about-license-compile.txt`、`about-license-token-ratchet.txt`。
- Commit：`aa01646d9 fix(settings): 关于页补开源许可入口`

### D8 主题初始值绕过归一化

- 现象：`theme_mode` 存在历史大小写/空白值（如 `" DARK "`）时，设置页可能显示“跟随系统”，而实际主题已按 dark 生效。
- 根因：`GeneralSettingsViewModel` 直接读 `prefs.getString("theme_mode")`，未走 `ThemeModePolicy`。
- 修复：初始值改为 `ThemePreferences.getMode(application)`（与真实主题同一来源）。
- 证据：`theme-normalize-red.txt`（`ComparisonFailure`）→ `theme-normalize-green.txt`；Robolectric 测试写入 `" DARK "` 断言 UI 状态为 `dark`。
- Commit：`90814eff1 fix(settings): 主题初始值统一走 ThemeModePolicy 归一化`

### D9 隐私页黑名单弹窗失败误显示空态

- 现象：黑名单加载失败或取消屏蔽失败时，弹窗显示“没有屏蔽用户”，错误只在弹窗外。
- 根因：`BlockedUsersDialog` 未接收 `errorMessage`，`blockedUsers.isEmpty()` 分支无条件显示空态。
- 修复：弹窗新增 `errorMessage` 参数并优先渲染错误；错误存在时不再显示空态；SettingsScreen 传入 `state.errorMessage`（保持 330 行上限不变）。
- 证据：`blocked-dialog-path.txt`、`blocked-dialog-compile.txt`。
- Commit：`5cbd6e5bf fix(settings): 黑名单弹窗失败时显示错误而非空态`

## 未修复项 / 存疑项

1. **chatdetail 的设备重置弹窗仍直出异常 `message`**：`DeviceIdentityResetCard.kt` 使用 `result.exceptionOrNull()?.message`，可能显示 `signal_identity_reset_reinitialize_failed` 这类内部串。该文件不在本轮可改边界；设置侧新入口已使用本地化兜底。建议后续由 chatdetail owner 统一。
2. **Starred messages 英文界面可能显示中文服务端错误**：`ChatDetailErrorCopy.userFacingErrorCopy` 会保留含 CJK 的 `error.message`。该文件在 chatdetail，不在本轮边界。设置页自身的错误路径均已本地化。
3. **Blocked / My reports 列表项没有跳转**：当前行不可点击跳到用户资料/被举报消息/帖子；接线需要改 `navigation/**`（本轮边界外）。My posts 与 Starred 的跳转已确认可用。
4. **通知权限只覆盖应用级权限**：横幅依据 `NotificationPostPermission.isGranted`；单个通知渠道被用户关闭（channel-level）时不会显示。修改 `notification/NotificationPostPermission` 不在本轮边界。
5. **自动下载是否应跨设备同步未定义**：`MediaAutoDownloadPreferences` 为账号隔离的本机偏好，未进入 `ClientPrefsUpdateRequest`。若产品要求跟随账号跨端，需要另立需求。
6. **悬浮 dock 的 `isDefaultTheme = true`**：条件恒真。当前主题家族中 maodou 是默认外观，若未来恢复多主题选择，应把该常量改成真实主题判断。
7. **My reports 的 `reason` 是举报时选中的本地化文本**：用户之后切换语言，历史举报原因仍显示旧语言。要修需要服务端存 reason code（超出设置页边界）。
8. **AI `effectiveEnabled` 字段语义不一致且 UI 未使用**：refresh 路径只看 `localEnabled && masterOn`，未纳入 consent/provider；当前没有调用方读取该字段。属代码整洁问题，未在本轮改动。

## 验证与证据索引

环境：`JAVA_HOME` = JDK 21；全部 Gradle 命令带 `--offline`。

| 证据 | 内容 |
|---|---|
| `dnd-red.txt` / `dnd-green.txt` | 勿扰等值窗口测试红 → 绿 |
| `notification-permission-red.txt` / `-green.txt` / `-compile.txt` | 权限引导策略红 → 绿 + app 编译 |
| `blocked-users-compile.txt` / `blocked-users-path.txt` | 屏蔽列表失败可见性修复的编译与代码路径 |
| `ai-audit-path.txt` / `ai-audit-compile.txt` | AI 调用记录无数据源/无服务端路由的证据与编译 |
| `ai-readiness-red.txt` / `-green.txt` / `-compile.txt` / `-path.txt` | AI readiness 策略红 → 绿 + 接线 |
| `security-reset-path.txt` / `-compile.txt` / `-token-ratchet.txt` | 安全中心重置入口接线、编译、dp 棘轮 |
| `about-license-path.txt` / `-compile.txt` / `-token-ratchet.txt` | 开源许可入口接线、编译、dp 棘轮 |
| `theme-normalize-red.txt` / `-green.txt` / `-path.txt` | 主题归一化 Robolectric 红 → 绿 |
| `blocked-dialog-compile.txt` / `-path.txt` | 黑名单弹窗错误显示 |
| `domain-policy-suite.txt` / `dnd-suppress-suite.txt` | 变更策略与通知抑制策略的 JVM 套件 |
| `settings-unit-suite.txt` | `com.maodouchat.ui.screen.settings.*` 全部 JVM/Robolectric 单测 |
| `architecture-test.txt` | `ClientArchitectureTest`（含行数上限/热点门禁） |
| `gates.txt` | `check_caps.py` 与 `check-string-parity.py` 输出 |

### 本机可复现命令

```bash
export JAVA_HOME=$(/usr/libexec/java_home -v 21)
./gradlew --offline :domain:messaging:test \
  --tests 'com.maodouchat.domain.messaging.DndWindowPolicyTest' \
  --tests 'com.maodouchat.domain.messaging.NotificationPermissionGuidancePolicyTest' \
  --tests 'com.maodouchat.domain.messaging.AiSettingsReadinessPolicyTest'
./gradlew --offline :app:testDebugUnitTest --tests 'com.maodouchat.ui.screen.settings.*'
./gradlew --offline :app:testDebugUnitTest --tests 'com.maodouchat.ClientArchitectureTest'
python3 /tmp/md/check_caps.py .
python3 scripts/check-string-parity.py
```

### 未覆盖原因

- **真机/模拟器交互**：本轮禁止使用 `emulator-5554`，且任务限定静态 + JVM。通知权限横幅、设备重置流程、黑名单失败态均未在设备上点击验证；已用编译、策略单测、Robolectric 与代码路径确认替代。
- **服务端只读**：未重启服务、未注入失败；隐私落库结论来自服务端代码路径确认，而非真实网络请求。
