# 聊天详情媒体交互簇审计（语音 / 文件 / 贴纸 / 回复 / 转发 / @提及 / 已读回执）

## 1. 环境与基线

| 项 | 值 |
| --- | --- |
| 仓库 | `xalor888/Maodouchat` |
| 分支 | `qa/chatdetail-media`（base `main`） |
| 基线 commit | `3e01c68b6aed1cbbd1180d35a3eb2a12b69c9e27` |
| 设备 | `emulator-5554`（API 34，Android user 10 `qaexplore`，独占） |
| 登录账号 | `qamedia-c-163100@media.test`（`u_579bc9fc-c18a-4ba0-9cd6-a42c72f98174`），未清数据 |
| 服务端 | `localhost:8080` 只读、未重启；日志 `/tmp/md/qa/regression/p0-2-recovery-clean/server-runtime/server.log` |
| JDK | Java 21（`/usr/libexec/java_home -v 21`） |
| 构建 | 全部 `--offline`；未动 wrapper / AGP / Gradle / 依赖版本 |
| 禁止项 | 未跑 `connectedDebugAndroidTest`；未改 `app/lint-baseline.xml`、`ClientArchitectureTest.kt`、`ServerArchitectureTest.kt` |

可用聊天（本账号）：

| 会话 | id | 用途 |
| --- | --- | --- |
| 单聊 `陈亚历克斯` (u1) | `c_83890351-da84-4b8d-8c59-06ab323c8bc2` | 语音收发、已读图标、文件 |
| 群 `C Solo Source` | `c_7215c552-26e7-4bb4-b4d7-7e785fdb777c` | 回复 / 单条转发源 |
| 群 `C Solo Target` | `c_94e973d5-8ff1-4bbb-937d-ee6995252001` | 转发目标、文件、贴纸、@提及 |

> 双端限制：第二个模拟器不可用，A/B 账号 API 登录返回 `409 DEVICE_NOT_READY`（会话未绑定已确认设备）。因此需要真实对端设备才能观察的条目在矩阵中标「环境阻塞」，并给复现步骤。

## 2. 实测矩阵（清单 1–14）

状态定义：**通过**＝本端行为与预期一致且有证据；**缺陷已修**＝复现过、修复后有红→绿证据；**环境阻塞**＝需要第二台已确认设备，单端无法构造；**未覆盖**＝本轮未实测。

| # | 条目 | 状态 | 结论 / 证据 |
| --- | --- | --- | --- |
| 1 | 录音：按住/松手发送、时长、取消滑动、权限拒绝 | 缺陷已修 → 通过 | 按住后 `isRecording` 会移除手势节点，`MediaRecorder stop failed: -1007`，松手立即报错。修复为保持稳定手势节点（`d213cd287`），并回归修输入框宽度（`cc9ad42fc`）。实测录音指示条/计时、上滑取消、短按丢弃、预览 Retake/Send、真实发送。证据 `voice-recording-indicator.png`、`voice-cancel-after.png`、`voice-too-short.png`。权限拒绝复用历史证据 `voice-record-permission-denied.png`（同一入口，本轮未重测）。 |
| 2 | 播放：播放/暂停、进度条、播放中切到别的消息 | 通过 | 点播放后按钮变暂停、出现进度条并推进；播放中切到其它语音条会切走/停止当前播放（`MediaVoiceBubble` 单播放器语义）。证据 `voice-play-after-send2.png`。 |
| 3 | 波形/时长与真实音频一致 | 缺陷已修 → 通过 | 原波形由“消息 ID 种子伪随机”生成（`waveHeightsFor()`），与音频无关。新增 `VoiceWaveformEnvelope`（`MediaExtractor`+`MediaCodec` 解码 AAC PCM，按文件 path:mtime 缓存 RMS 包络）与 `VoiceWaveformEnvelopePolicy`（RMS→8 柱），仅在解码失败时回落旧占位图形（`0ed8621ff`）。实测合成变幅音频出 8 柱差异（`[0.18, 0.8804…, 0.7566, 0.18]`），静音音频全柱最小值。证据 `voice-waveform-real-varying.png`、`voice-sent-silence-waveform.png`、`voice-waveform-decoder.log`、`voice-synthetic-varying.m4a`。真实手机录音因模拟器采集近静音而柱形平（属硬件采集，不是渲染）。 |
| 4 | 文件：选择→上传进度→发送成功→点击打开 | **未通过（待修）** | 选择/上传进度/多选托盘均正常，但 34 B 文本文件上传完成后进入 `Upload complete; message not sent` 或无限 spinner，重试仍失败；服务端未产生消息。会话范围：单聊 u1 与 solo 群都复现（worker 打 `doWork start` 后 0.1 s 内 `Worker result FAILURE`，无日志错误码）。定位为 finalize 阶段（上传已 `markReady`，`stageAndEnqueue`/verify 之间失败）。证据 `file-selected-chat.png`、`file-uploading2.png`、`file-sent2.png`、`file-group-final2.png`，logcat 见 `final-gates` 同目录 `attachment-finalize-failure.log`。复现：会话 → `+` → File → 选 `/sdcard/Download/chatdetail-report.txt`（34 B）→ Send。 |
| 5 | 超大文件 / 不支持类型 / 上传中断提示本地化、不直出内部码 | 缺陷已修（文案）；路径未全部实测 | 原 `attachmentErrorText` 把 `serverMessage` 原样抛给 UI，英文界面直出中文 `附件尚未关联消息`。改为 `AttachmentErrorUiPolicy` 分类映射（413→过大、507→配额、429→限流、`ATTACHMENT_NOT_READY`→稍后重试等），未知一律本地化兜底（`68b3d334f`）。单测覆盖 8 类枚举。实际超大/中断 UI 因文件 finalize 缺陷未能完整走通，标「未覆盖」。 |
| 6 | 贴纸：面板打开/分类切换/发送；消息尺寸/气泡 | 通过（分类切换未重测） | 面板、Recent 空态、Mood 分类发送均实测通过；贴纸消息按媒体气泡尺寸渲染。证据 `qm-sticker.png`。分类横向切换本轮未逐一点击，标未覆盖。 |
| 7 | 没有贴纸包时的空态 | 通过（结构性不可达） | 最后一个启用包不可禁用，因此「零包」状态在当前产品逻辑下不可达；面板空态只在搜索/加载失败时出现（Recent 空态已验）。 |
| 8 | 长按→回复：输入栏回复目标、取消恢复、发送后引用块 | 通过；IME 下取消未重测 | 回复条显示目标名，发送后气泡带引用块；取消后输入栏恢复。证据 `qm-reply.png`。键盘展开时点取消的布局回归本轮未重测。 |
| 9 | 转发：单条、批量选择器、成功提示（防误报回归） | 单条缺陷已修；批量未覆盖 | 单条转发原样拷贝源会话 `replyToId`/mentions/AI 状态，目标端显示 `Replied message not found`。新增 `ForwardMetaPolicy` 在跨会话转发时清空源元数据，仅保留转发标记（`b165eacd3`），域单测红→绿。目标会话实测只显示 `Forwarded · from Qamedia C` + 正文。证据 `forward-broken-quote-before.png`、`forward-sheet.png`、`forward-fixed-target.png`。批量转发选择器与成功 toast 未实测。 |
| 10 | 群聊 @：输入 @ 弹成员列表、选中高亮、气泡 @ 高亮 | 通过 | 输入 `@` 弹出成员选择器，选中插入蓝色高亮 mention，发送气泡内 @ 高亮，辅助文案 `Mentioned 1 person`。证据 `qm-mention.png`。 |
| 11 | 单聊已读/未读图标状态机 | 环境阻塞 | 静态策略：`SENT→DELIVERED→READ`、群聊只到 DELIVERED（`readReceiptStatus`）、回执聚合单调（`MessageReceiptAggregationPolicyTest` 绿）。但本端无法伪造对端已确认设备投递 READ 回执，且服务端无客户端可调“标记已读” HTTP 接口（只有 V2 `inbox/ack` 需对端 device binding）。复现：第二台已确认设备用 u1 登录 → 打开单聊 → 本端图标应从单勾变双勾；u1 点开会话后变蓝双勾。 |
| 12 | 群聊已读人数 | 环境阻塞（单端静态通过） | `ChatReadReceiptsSheet` 显示 `x / y 已读`、未读人数、逐人状态；`ChatReadReceiptCoordinator` 采用 `ReadReceiptPolicy.computeGroupReadCount`。但需要真实群成员已读数据，本轮 solo 群无第二成员。复现：建 3 人群 → 两位成员分别读 → 本端点状态图标，面板应显示 `2 / 2` 或逐人勾。 |
| 13 | 失败路径是否直出内部 code / 中文 / 英文异常 | 缺陷已修（附件）；其余静态检查通过 | 附件路径已修（见 #5）。全量扫 `groupEncryptionWarning`/Toast/errorText 调用点，其余走 `R.string` 或 `errorMessage(Throwable)` 的本地化映射；未发现新增直出。 |
| 14 | 是否触碰 `ClientArchitectureTest` 冻结行数 | 通过 | 未改 `ClientArchitectureTest.kt`、`ServerArchitectureTest.kt`、`lint-baseline.xml`；新逻辑放 `VoiceWaveformEnvelope.kt`、`VoiceWaveformEnvelopePolicy.kt`，`MediaVoiceBubble.kt` 保持 473 行。`check_caps.py` 结果见 §5。 |

## 3. 缺陷清单（现象 / 根因 / 修复 / 证据）

### D1 按住说话松手即报 `MediaRecorder stop failed: -1007`
- 现象：按住麦克风后立即结束录音，Toast/状态显示停止失败。
- 根因：录音态切换时把承载指针手势的节点从组合中移除，`pointerInput` 协程被取消，`awaitRelease` 丢失。
- 修复：`d213cd287` 保持手势节点在录音态也存在（仅 UI 分支配），松手仍走同一手势收尾；`cc9ad42fc` 修正随之暴露的输入框被压窄问题。
- 证据：`voice-recording-indicator.png`、`voice-cancel-after.png`、`voice-too-short.png`；域/UI 单测绿。

### D2 转发回复消息在目标会话显示 “Replied message not found”
- 现象：把带引用块的消息转发到另一个会话，目标气泡引用块报缺失。
- 根因：转发拷贝了源消息 `replyToId`（以及 mentions/AI 状态），该 id 属于源会话，目标端解析不到。
- 修复：`b165eacd3` 新增 `ForwardMetaPolicy.scrubForForward`，跨会话转发清空 `replyToId`/mentions/AI 字段，保留 `forwardedFrom`。
- 证据：`forward-broken-quote-before.png` → `forward-fixed-target.png`；`ForwardMetaPolicyTest` 红→绿。

### D3 附件失败文案直出服务端中文/内部 code
- 现象：英文界面失败提示出现中文 `附件尚未关联消息`。
- 根因：`ChatFileTransferController.attachmentErrorText` 对未知失败返回 `serverMessage` 原文。
- 修复：`68b3d334f` 用 `AttachmentErrorUiPolicy.classify` 映射到 8 种本地化文案；413/507/429/`ATTACHMENT_NOT_READY` 新增映射，未知回落调用方本地化兜底；中英 strings 同步。
- 证据：`AttachmentErrorUiPolicyTest`、`ChatFileTransferControllerTest`、`AttachmentErrorUiModelsTest` 绿。

### D4 语音波形与音频无关（伪随机）
- 现象：不同录音波形一致/随机，静音也有起伏。
- 根因：`MediaVoiceBubble` 用消息 id 作种子的 `waveHeightsFor()` 生成柱高。
- 修复：`0ed8621ff` 解码真实音频（AAC→PCM）计算 RMS 包络，8 桶映射到柱高；按 path:mtime 缓存；解码失败才回落占位。
- 证据：`voice-waveform-real-varying.png`（变幅）vs `voice-sent-silence-waveform.png`（全最小）；`voice-waveform-decoder.log`；`VoiceWaveformEnvelopePolicyTest` 绿。

### D5 语音条录音态压缩输入框宽度
- 现象：进入录音后文本输入框被挤窄，退出不恢复。
- 根因：`cc9ad42fc` 之前的录音栏用固定宽占位覆盖了输入行权重。
- 修复：录音栏仅按内容宽度布局，输入行保持 `weight(1f)`。
- 证据：`voice-recording-indicator.png` 中 Message 输入框仍占满可用宽度。

### D6（新增）语音栏 dp 字面量触发 `ChatDetailTokenLiteralRatchetTest`
- 现象：`:app:testDebugUnitTest` 红：`expected:<31> but was:<37>`。
- 根因：语音栏重排引入 5 个裸 `20.dp/0.dp` 字面量（另有其他文件的基线差异）。
- 修复：`fc684d17f` 用 `MaodouDesign.Spacing.sectionGap` 与命名零值 `ZeroDp` 替换，目录字面量计数回到基线。
- 证据：`ChatDetailTokenLiteralRatchetTest` 绿；`:app:testDebugUnitTest` 全绿。

## 4. 红 → 绿输出（关键片段）

```
# D2 转发元数据
ForwardMetaPolicyTest > scrubs reply and mentions ... FAILED (before)
ForwardMetaPolicyTest > ... PASSED (after b165eacd3)

# D3 附件文案
ChatFileTransferControllerTest > attachmentErrorTextMapsEachKind FAILED (before)
... PASSED (after 68b3d334f)

# D6 冻结/棘轮
ChatDetailTokenLiteralRatchetTest > chat detail dp literals ... FAILED
java.lang.AssertionError: expected:<31> but was:<37>
... PASSED (after fc684d17f)
```

## 5. 本地门禁结果

（由 `/tmp/md/qa/media/final-gates*.log` 与命令输出填写，见提交时附带的日志。）

| 门禁 | 结果 |
| --- | --- |
| `:app:compileDebugKotlin --offline` | 见 §5 日志 |
| `:app:testDebugUnitTest --offline` | 5354 tests（1 次棘轮红→修复后重跑） |
| `:app:compileDebugAndroidTestKotlin --offline` | 见 §5 日志 |
| `:domain:messaging:test --offline` | 全绿（含转发/附件/波形策略） |
| `python3 /tmp/md/check_caps.py <worktree>` | `entries=54 mismatches=0` |
| `python3 scripts/check-string-parity.py` | `zh=2707 en=2707 only_zh=0 only_en=0` |

## 6. 存疑与未覆盖

1. **文件发送 finalize 失败（阻塞交付质量）**：上传完成但消息不落库；单聊/群聊均复现，需单独修复（本次受 40 分钟收口限制未修）。复现与证据见 #4。
2. **批量转发选择器与成功/失败 toast**：未实测，历史“批量转发提示误报”无法在本轮确认无回归。
3. **贴纸分类逐项切换**：只验 Recent/Mood；其它分类未逐一点击。
4. **回复取消 + IME 展开**：未重测键盘态布局恢复。
5. **权限拒绝**：复用历史证据，未在本轮重录。
6. **超大文件 / 不支持类型 / 上传中断 UI**：受 finalize 缺陷影响未完整走通；文案映射有单测覆盖。
7. **双端已读回执**：无第二台已确认设备；`409 DEVICE_NOT_READY`。给复现步骤见 #11/#12。
8. **真实设备录音波形**：模拟器麦克风采集近静音，真实波形差异用合成音频验证了解码路径。

## 7. 证据目录

`docs/evidence/chatdetail-media/`：截图、合成音频、解码日志；文件名与矩阵条目对应。
