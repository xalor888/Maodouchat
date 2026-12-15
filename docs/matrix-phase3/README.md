# Maodouchat_Matrix 第三期

分支：`Maodouchat_Matrix`（独立分支，不开 main PR）。

三期把 Matrix 客户端与主应用能力接通：房间/消息搜索、房间内 AI 操作、
主题/语言跟随、通知渠道与免打扰联动。主线业务模块（`domain:*`、
`chatdetail` 等）未改动。

## 1. 搜索

- 房间搜索：`MatrixSearchPolicy.filterRooms` 匹配显示名、canonical alias、
  alternative aliases 和房间 topic，大小写不敏感。SDK 房间映射读取
  `RoomInfo.canonicalAlias` / `alternativeAliases`；HTTP 降级路径解析
  `m.room.canonical_alias`。
- 消息搜索（跨历史）：先搜已加载窗口，再按页回溯房间历史（每页 50 条，最多 30 页
  ≈ 1500 条；命中满 200 条即提前停止），因此能搜到从未加载进内存的历史消息。
  SDK 路径用 `Timeline.paginateBackwards`；HTTP 降级路径用
  `HttpMatrixApi.fetchMessagesPage(session, roomId, from, limit)` 解析
  `/messages?dir=b` 响应里的 `end` 分页 token（缺失/为空即到尽头），
  两条路径共用 `MatrixHttpHistoryPager` 的合并规则（event id 去重 + 时间排序）
  与 `MatrixHistorySearchPolicy` 的分页上限/提前停止。
  Matrix 切片没有自己的消息表：SDK 的加密 SQLite store 就是持久层，翻页是唯一的
  历史读取方式，所以没有 Room schema 变更、也不需要迁移；HTTP 降级是明文 JSON，
  不落盘。
  `hasSearchableText` 会跳过未解密成功的加密占位消息（正文是本地占位文案，
  不是对话内容），同一 event id 只产出一条结果；匹配对双方做 NFKC + 小写归一
  （全角拉丁 `ＷＯＲＬＤ`、组合重音 `CAFÉ` 都能命中），结果按时间倒序。
- 历史页翻进来的是同一条 live timeline，所以点击历史命中仍能滚到原消息并高亮，
  不需要额外的事件定位请求。
- 跳转：点击结果关闭搜索、滚到对应消息并高亮 2.5 秒。
- 状态：`Idle / Searching / Results / Empty / Failed` 五态；失败显示错误和
  重试（按页回溯期间 `Searching` 会带上已加载页数），`CancellationException`
  原样重抛，不吞取消。HTTP 降级路径的畸形响应按「空页 + 到尽头」处理，不崩进程。
- 证据：`screenshots/01-room-alias-search.png`、`02-message-search.png`、
  `03-message-jump-highlight.png`、`04-message-search-empty-zh.png`。

## 2. AI

- 复用 `LocalAiGateway`、`LocalAiProviderStore`、`AiPrivacyPreferences` 和现有
  鉴权/模型配置，没有新增 HTTP 客户端。
- `AppMatrixAiService` 是 app 侧的薄适配层，feature 只依赖 `MatrixAiService`
  端口；可用状态区分 `MISSING_PROVIDER` / `CONSENT_REQUIRED` / `READY`。
- 上下文口径与主应用 `buildSummaryAiContextMessages` 对齐：只把 TEXT/NOTICE
  的真实文本交给模型，图片/文件消息体只是文件名或 `[图片]` 占位，不再当对话内容。
- 房间页：`AI 总结`；消息长按：翻译为中文 / English、AI 回复建议。
- 回复建议点击后填入输入框；空结果、未配置模型、未授权、请求失败都有明确
  错误对话框，不静默失败。
- 证据：`07-ai-provider-missing.png`、`08-ai-translate-provider-missing.png`。
- 接线自证：`AppMatrixAiServiceTest` 打桩 `LocalAiGateway` / `AiPrivacyPreferences`，
  验证三种可用状态、`MatrixMessage → AiContextMessage` 映射（发送者回退到
  senderId localpart）、翻译目标语言与回复建议条数都确实交给既有网关。
- 限制：隔离包内没有主账号 AI provider/consent，本轮仍未做真实模型调用；
  真机验证的是“未配置时明确报错”和完整操作入口，模型调用本身仍是
  `环境阻塞`（需要一套可用 provider 凭据）。

## 3. 主题与语言

- `MatrixHostSettings` 直接委托 `ThemePreferences`（模式/深浅色、主题族、
  强调色）和 `AppLocaleManager`（语言）。
- `MatrixActivity` 继续使用 `MaodouchatTheme`；Matrix UI 只取
  `MaterialTheme.colorScheme`，没有硬编码浅色。
- 所有 Matrix UI 文案进入 `feature/matrix/src/main/res/values` 与
  `values-en`，`MatrixLocalizationTest` 校验两份 key 完全一致。
- 证据：`09-light-zh-teal.png`、`10-chat-light-zh.png`（浅色 + teal 强调色 +
  中文）；深色英文见 01–03。

## 4. 通知

- 新消息走主应用 `NotificationInfrastructure.CHANNEL_MESSAGES`（`messages_v4`），
  复用主渠道的铃声/振动/预览配置。
- `MatrixNotificationCenter` 在每次投递前读取：
  `NotificationPreferences.notificationsEnabled / previewEnabled / soundEnabled /
  dndEnabled / dndStartMinute / dndEndMinute`，并用
  `LocalNotificationSuppressPolicy` 判断勿扰；前台打开同房间仍不通知。
- 与主应用对齐的另外三项：App 锁开启时正文同样脱敏
  （`NotificationInfrastructure.shouldHideSensitiveDetails`）；声音叠加服务端
  `RuntimeFlags.NOTIFICATION_SOUND`（`effectiveSoundEnabled`）；投递前权限被撤销
  时不抛 `SecurityException` 崩进程。
- 点击通知携带 room id，`MatrixActivity` 直接打开对应房间。
- 证据：`05-notification-messages-v4.png`、`06-notification-open-room.png`；
  `dumpsys notification` 显示 `channel=messages_v4`、`android.title=Beta Room`、
  `android.text=p3bob_1797247537: bob background notification`。
  `MatrixNotificationCenterTest`（Robolectric）直接检查投出去的通知：渠道 id、
  正文、App 锁下的脱敏正文、服务端关声音后的静音、全局关闭时零投递。

## 5. 验证

JVM：

```bash
./gradlew :feature:matrix:testDebugUnitTest --max-workers=2 --offline
```

结果：81 个测试，80 通过，1 跳过（`MatrixLiveHomeserverTest` 需要显式环境变量），
0 失败。

App 宿主测试（Matrix 适配层 + 设置 + 通知）：

```bash
JAVA_HOME=<JBR-21> ./gradlew :app:testDebugUnitTest \
  --tests "com.maodouchat.matrix.*" --max-workers=2 --offline
```

结果：11 / 11 通过（`AppMatrixAiServiceTest` 5、`MatrixNotificationCenterTest` 4、
`MatrixHostSettingsTest` 2）。默认 JDK 27 下 Robolectric 4.11.1 的 ASM 不支持
class-file 71，仓库现有 Robolectric 测试也会同样失败；本结果使用 JDK 21。

构建：

```bash
JAVA_HOME=<JBR-21> ./gradlew :app:assembleDebug --max-workers=2 --offline \
  -PMAODOU_APPLICATION_ID=com.maodouchat.matrix \
  -PMAODOU_MATRIX_HOMESERVER=http://127.0.0.1:18008
```

真机：Android 16 AVD `test`（`emulator-5556`），隔离包
`com.maodouchat.matrix`，Dendrite `http://127.0.0.1:18008` 经
`adb reverse` 访问。测试房间/账号为一次性本地数据，不进入生产。
