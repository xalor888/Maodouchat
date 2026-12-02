# 全应用内部错误串直出治理（2026-12-02）

## 问题

多个屏幕把 `Throwable.message` / `ApiException.serverMessage` 原样写进用户可见文案。服务端
`error` 字段既可能是人话，也可能是 `internal_error:*`、`group_member_limit_reached` 这类
内部码，开发和弱网场景还可能带异常类名、堆栈、URL、JSON。D2 的教训是：同一屏里内部码与
本地化提示会互相矛盾，用户看到的是「操作失败」旁边的 `java.net.SocketTimeoutException`。

## 统一策略

新增纯 Kotlin `core/model/.../UserFacingErrorPolicy.kt`（不依赖 Android，可 JVM 单测）：

- `resolve(error, fallback, networkFallback, permissionFallback)`：异常 → 用户一句话。
  网络/超时/权限分别走调用方提供的本地化文案；其余走服务端人话消毒。
- `sanitizeDisplayedCopy(raw, fallback)`：只消毒已经拿到的字符串（状态里历史存下的
  `error.message`），内部码/技术串/JSON/堆栈一律回退。
- `isSafeUserCopy(raw)`：判定单条文案能否展示。

拦截规则：内部 code（含嵌入句中的）、`internal_error:*`、`服务器内部错误`、异常类名/包名/
堆栈、JSON、URL/本机地址、裸域名（仅纯 ASCII 文本）、换行/Tab、代理对残留、超长文本、
纯 ASCII 短 token。

## 修复清单

| 簇 | 文件 | 原问题 | 修法 |
|---|---|---|---|
| chatdetail 横幅 | `ChatDetailBanners.kt`、`ChatDetailFeatureGates.kt`、`ChatDetailLiveLocationSharing.kt`、`ChatDetailTimelineSection.kt` | 群加密/实时位置回调把 `e.message` 写进 warning | 走 `resolve`，网络/权限给本地化文案 |
| chatdetail 身份重置 | `DeviceIdentityResetCard.kt` | `result.exceptionOrNull()?.message` 直出 | 走 `resolve`，异常对象保留用于分类 |
| chatdetail 群弹窗 | `group/GroupDetailDialogs.kt` | 操作失败直出异常串 | 走 `sanitizeDisplayedCopy` |
| 会话列表/搜索 | `ChatListContent.kt`、`ChatListScreen.kt`、`GlobalSearchAiCluster.kt` | 搜索/AI 错误直出 | 走 Policy；AI 错误保留可操作提示 |
| 通讯录 | `ContactsDialogs.kt`、`MyQrCodeViewModel.kt`、`ScanScreenDialogs.kt` | 二维码/扫码/好友请求错误直出 | 走 Policy，内部码回退本地文案 |
| 发现/朋友圈 | `AuthorProfileScreen.kt`、`ExploreComposerCluster.kt`、`ExploreFeedScreen.kt`、`ExploreMomentsScreen.kt`、`ExploreNearbyScreen.kt`、`ExplorePostDetailScreen.kt`、`ExploreUiState.kt`、`PublicProfileScreen.kt` | `state.errorMessage` / `e.localizedMessage` 直出 | 在状态赋值与展示边界双层消毒 |
| 群玩 | `GroupChainScreen.kt`、`GroupCheckinScreen.kt`、`GroupPkScreen.kt`、`GroupPlayComponents.kt`、`GroupPollScreen.kt` | 接龙/签到/PK/投票错误直出 | 统一走 Policy；保留服务端人话 |
| 登录 | `LoginViewModel.kt` | `toUserFacingMessage` 后仍可能带内部串 | 追加 `sanitizeDisplayedCopy` |
| 设置 | `AiPrivacySettingsRows.kt`、`SettingsServerErrorText.kt` | 服务端错误文本清洗与 Policy 重复/不一致 | 合并到 `isSafeUserCopy`，语言匹配规则保留 |
| 导航 | `NavGraph.kt` | 创建会话失败 Toast 直出 `outcome.message` | 走 `sanitizeDisplayedCopy` |
| 领域层 | `domain/messaging/ChatFileTransferController.kt` | 附件失败曾透传 `serverMessage` | main 的 #2413 已改成一律本地化兜底（比本策略更严格），本 PR 保留该行为、不重复改 |

## 守卫测试（防回归）

`app/src/test/java/com/maodouchat/UserFacingErrorDirectReadGuardTest.kt` 全量扫描
`app/src/main/java/com/maodouchat/ui/**/*.kt`，禁止 `exceptionOrNull()?.message` /
`error.message` 等直出（日志行、三个既有适配器、`GroupPollScreen` 原始读取除外）。

**RED → GREEN 双向验证：**

- 在 `origin/main` 的 UI 代码上只放守卫测试与 Policy：**FAILED**，抓到 9 处直出，
  明细见 `docs/evidence/error-copy-sweep/red-guard-offenders.txt`。
- 应用本 PR 的 UI/Policy 改动后：`UserFacingErrorDirectReadGuardTest` 2/2、
  `UserFacingErrorPolicyTest` 14/14 全绿。

## 回归修复（本轮新发现）

全量 `:app:testDebugUnitTest` 发现 `SecretChatStartFailureCopyTest.humanServerCopyIsStillPreserved`
变红。根因不是测试写错，而是 Policy 的两条规则误伤人话：

1. 「英文界面遇到中文服务端文案就回退」违反 #2409 的既有约定（人话原样保留）→ 删除该规则；
2. 裸域名正则在 `IGNORE_CASE` 下把「2 名用户」的「名用户」当域名 → 裸域名只对纯 ASCII
   文本生效，并补 `chineseQuantifierIsNotMistakenForDomain` 回归用例。

## 门禁结果

- `:app:compileDebugKotlin --offline`：BUILD SUCCESSFUL
- `:app:compileDebugAndroidTestKotlin --offline`：BUILD SUCCESSFUL
- `:app:testDebugUnitTest --offline`：**5370 tests，0 failed**
- `scripts/check-string-parity.py`：zh=2747 en=2747，only_zh=0 only_en=0
- `/tmp/md/check_caps.py`：entries=54，mismatches=0
- 未触碰 `app/lint-baseline.xml` / `ClientArchitectureTest.frozenHotspotLineCaps`

## 未覆盖 / 已知限制

- 本轮只做静态策略与 JVM/Robolectric 单测，未跑真机截图；UI 文案变化在 CI Instrumented 覆盖。
- 服务端返回的「人话」无法可靠判定语言，按 #2409 约定保留原文；若后续要做语言一致性，
  应在服务端按 `Accept-Language` 返回，而不是客户端猜。
- 守卫测试按语法扫描，不覆盖动态拼接（如 `"$prefix: $message"`）；新增此类写法仍需 review。
