# 发现 / 朋友圈 实测与修复（2026-12-02）

## 结论

在 `qa/explore-feed-audit` 上完成发现页主链路实测：发帖、Feed 点赞/评论/举报、作者主页、我的动态、附近 API、空态/错误态。确认并修复 4 条用户可见缺陷：

1. 服务端内部 code 直显（`posts_disabled` / `block_report_disabled`）。
2. 801 字评论静默失败（无客户端上限、详情页不渲染错误消息）。
3. 自赞显示服务端中文原文（英文界面中英混杂）。
4. 内部 code 被抑制后，错误空态标题与正文重复。

附近页 UI 被客户端 `RuntimeFlagPolicy.FORCED_OFF_KEYS` 硬关闭；服务端 API 正常，本轮只做 API 级验证，未改该产品开关。

## 环境

- 仓库：`xalor888/Maodouchat`
- worktree：`/Users/xalor/orca/workspaces/Maodouchat/md-explore-audit`
- 分支：`qa/explore-feed-audit`
- 基线：`c8e7e01d6`（`origin/main`）
- 设备：`emulator-5554`，Android 用户 10（`qaexplore`），系统语言 `en-US`
- 8080：共享基线服务，只读验证，未重启/未杀进程
- 8082：本任务隔离实例（H2 内存库），用于运行时开关、举报、附近等需要管理员操作的用例
- 客户端：`app-debug.apk`，测试时以 `-PMAODOU_API_BASE_URL=http://10.0.2.2:8082` 构建；生产默认地址未改

## 实测矩阵

### 发帖

| 用例 | 方法 | 结果 |
|---|---|---|
| 纯文本发帖 | `POST /api/posts` | 201，Feed 可见 |
| 带图发帖 | 图片上传 + `POST /api/posts` | 上传 200，发帖 201 |
| 超长文本（>2000 字） | `POST /api/posts` | 400 `动态内容无效` |
| 空内容 | `POST /api/posts` | 400 `动态内容无效` |
| 连续快速双击发布 | UI 双击发布 | 只生成 1 条，无重复提交 |
| PUBLIC + `useDefaultVisibility=false` | `POST /api/posts` | 201，按 PUBLIC 创建 |

### Feed 交互

| 用例 | 方法 | 结果 |
|---|---|---|
| 他人点赞 / 取消赞 | UI + API | 200，计数与图标一致 |
| 自赞 | UI + API | 修复前 API 400 中文原文；修复后本地拦截并显示英文文案 |
| 800 字评论 | API | 201 |
| 801 字评论 | API / UI | 服务端 400；修复前 UI 静默，修复后输入截断为 800 并可发送 |
| 空评论 | API / UI | 服务端 400；客户端不发送 |
| 删除自己的评论 | UI | 删除成功，评论数递减 |
| 举报成功 | UI + API | 201，toast `Report submitted` |
| 举报失败（`block_report_enabled=false`） | UI | 修复前显示 `block_report_disabled`；修复后显示本地化 `Report failed, please retry` |
| 重复举报 | API | 24h 内返回同一 report id，不产生重复记录 |
| 转发 / 引用 | API / 代码检索 | 无该端点；只有系统分享 |

### 作者主页 / 我的动态

| 用例 | 方法 | 结果 |
|---|---|---|
| 进入作者主页 | UI | 正常打开，帖子列表与作者一致 |
| 返回 / 重新进入 | UI | 正常恢复 |
| 下拉刷新 | UI | 正常刷新，无重复帖子 |
| 作者主页自赞 | UI | 修复后显示本地化提示，计数不变 |
| Only mine | UI | 只显示当前用户帖子 |
| 删除自己的帖子 | UI | 删除成功；随后 `GET /api/posts/{id}` 返回 404 |
| 删除他人帖子 | API | 403 `无权删除该动态` |
| 关注 / 取关 | API / 代码检索 | 无该端点，不适用 |

### 附近

| 用例 | 方法 | 结果 |
|---|---|---|
| 8080 API（`nearby_enabled=false`） | GET/PUT | 403 `nearby_disabled` |
| 8082 API（管理员打开开关） | PUT 两个账号位置 + GET 列表 | 200，返回距离 100m / 600m |
| 客户端附近页 | UI | 显示 `This feature is disabled by admin`；被 `RuntimeFlagPolicy.FORCED_OFF_KEYS` 硬关闭，无法进入权限/列表流程 |
| 权限拒绝空态 | UI | 因上一条无法到达；未改产品开关，记为环境/设计约束 |

### 空态 / 错误态

| 用例 | 方法 | 结果 |
|---|---|---|
| 空 Feed | 清空所有帖子后刷新 | `No posts yet` + `Share the first update with your friends` |
| 断网 | 临时关闭模拟器 Wi-Fi 后刷新 | `Could not load posts` + `Check your connection and try again.` + `Retry` |
| 服务端开关关闭 | `posts_enabled=false` 后刷新 | 不再显示 `posts_disabled`，显示本地化错误与 Retry |
| 500 / internal_error | 单测覆盖 `internal_error:*` 与 `服务器内部错误: ...` | 策略回退到可读文案；隔离实例未提供故障注入端点，未制造真实 500 |

## 缺陷与修复

### D4-1 · 服务端内部 code 直显

- **现象**：英文界面错误正文/Toast 直接出现 `posts_disabled`、`block_report_disabled`；500 调试响应还可能带 `服务器内部错误: ...`。
- **根因**：`ApiException.message` 等于服务端 `serverMessage`，Explore 的 Feed、详情、评论、作者主页、附近、举报等失败路径直接透传。
- **修复**：新增 `ExploreErrorDisplayPolicy`，识别内部 code、`internal_error:*`、内部 500 详情并回退到本地化文案；所有已知 Explore 调用点接入；举报失败固定使用本地化通用文案。
- **提交**：`b839e3fa4 fix(explore): 服务端内部错误码不再直显`
- **证据**：`docs/evidence/explore/feed-internal-code-before.png`、`report-internal-code-before.png`、`feed-error-after.png`、`report-error-after.png`

### D4-2 · 801 字评论静默失败

- **现象**：详情页输入 801 字后点发送，文字仍在输入框、没有评论、没有错误提示。服务端实际返回 400 `评论内容无效`。
- **根因**：
  1. 客户端评论输入框没有 800 字上限；
  2. `PostDetailScreen` 收集了 `errorMessage/infoMessage`，但没有 toast host，也没有 `consumeMessage()`，失败消息无人渲染。
- **修复**：新增 `ExploreCommentInputPolicy`（trim、800 上限、空白/超长拒绝、输入截断）；评论输入框显示 `n/800` 并在 800 截断；详情页补 `MaodouToastHost` 与消息消费。
- **提交**：`c5be15af8 fix(explore): 评论超过 800 字不再静默失败`
- **证据**：`comment-801-before.png`、`comment-801-after.png`、`comment-error-toast-after.png`

### D4-3 · 自赞显示服务端中文原文

- **现象**：英文界面点赞自己的帖子，Toast 显示 `不能给自己的动态点赞`；API 同样返回该中文 400。
- **根因**：Feed 与作者主页都没有自赞预检，直接请求服务端后透传 message。
- **修复**：新增 `ExploreSelfLikePolicy`，两处点赞入口先本地拦截，显示中英文同步的 `explore_like_own_post`。
- **提交**：`38ef7f3d7 fix(explore): 自赞提示改为本地化文案`
- **证据**：`self-like-before.png`、`self-like-feed-after.png`、`self-like-profile-after.png`

### D4-4 · 错误空态标题与正文重复

- **现象**：内部 code 被抑制后，Feed 错误页标题和正文都显示 `Could not load posts`。
- **根因**：`explore_posts_load_failed` 同时作为标题与 fallback 正文。
- **修复**：新增 `explore_feed_load_failed_hint`（`请检查网络后重试` / `Check your connection and try again.`），只用于 fallback 正文。
- **提交**：`01a7f574e fix(explore): 错误空态补可操作提示`
- **证据**：`feed-error-after.png`

## 红 → 绿

### 错误文案 / 评论输入策略

```text
ExploreCommentInputPolicyTest > 801 characters are rejected before the server sees them FAILED
ExploreCommentInputPolicyTest > blank comment is rejected FAILED
ExploreCommentInputPolicyTest > limit truncates pasted text to 800 characters FAILED
ExploreErrorDisplayPolicyTest > code detector recognizes internal identifiers only FAILED
ExploreErrorDisplayPolicyTest > known server internal codes never reach the user FAILED
ExploreErrorDisplayPolicyTest > internal error ids never reach the user FAILED
9 tests completed, 6 failed
BUILD FAILED
```

```text
> Task :domain:conversation:test
BUILD SUCCESSFUL
18 actionable tasks: 18 executed
```

原始日志：`docs/evidence/explore/red-policies.log`、`green-policies.log`、`green-final-domain-tests.log`。

### 自赞策略

```text
e: ExploreSelfLikePolicyTest.kt:11:20 Unresolved reference 'ExploreSelfLikePolicy'
e: ExploreSelfLikePolicyTest.kt:16:21 Unresolved reference 'ExploreSelfLikePolicy'
BUILD FAILED
```

```text
> Task :domain:conversation:test
BUILD SUCCESSFUL
18 actionable tasks: 4 executed, 14 up-to-date
```

原始日志：`docs/evidence/explore/red-selflike.log`、`green-selflike.log`。

## 存疑 / 未改

- **附近 UI 硬关闭**：`domain/messaging/.../RuntimeFlagPolicy.kt` 的 `FORCED_OFF_KEYS` 包含 `nearby_enabled`，客户端读恒为 false。不是服务端开关故障；修改属于产品策略，超出本任务 App/Explore 修复边界。API 证据见 `nearby-api.txt`。
- **MediaUploadQueue 的 `error.message`**：只写入上传状态，UI 仅渲染重试图标，不直接展示文本；未证明存在用户可见泄漏，未改。
- **`ExplorePublishErrorPolicy`**：仍存在 fallback 透传服务端文案的路径，但发帖失败当前走 `ExploreErrorDisplayPolicy`；没有实测泄漏，未为改而改。
- **编辑帖子弹窗关闭时序**：代码上 `confirmEditPost()` 在异步请求前清 `isEditingPost/postPendingEditId`，存在“对话框先关”的观感风险；本轮未稳定复现，记为存疑。
- **附近权限拒绝空态**：客户端功能被硬关闭，无法到达定位授权流程；未改。
- **真实 500 注入**：隔离实例没有故障注入端点；`internal_error:*` / 内部 500 详情由单测覆盖，UI 用断网与 403 开关错误验证同一渲染路径。

## 回归

本地最终门禁（基线 `ba747a3f6`，JDK 21，全部 `--offline`）：

- `python3 /tmp/md/check_caps.py <worktree>` → `entries=54 mismatches=0`
- `./gradlew :app:testDebugUnitTest --offline` → `BUILD SUCCESSFUL in 9m 33s`（rebase 后最终树）
- `./gradlew :app:lintDebug --offline` → `BUILD SUCCESSFUL in 1m 50s`（21 warnings，0 errors）
- `./gradlew :app:assembleDebug --offline` → `BUILD SUCCESSFUL in 14s`

PR：<https://github.com/xalor888/Maodouchat/pull/2408>

CI（全部通过）：

- Android（compile + unit + lint + assemble + release dry-run）：<https://github.com/xalor888/Maodouchat/actions/runs/46813259920/job/143228503094>
- Android Instrumented：<https://github.com/xalor888/Maodouchat/actions/runs/46813259920/job/143228503262>
- Server：<https://github.com/xalor888/Maodouchat/actions/runs/46813259920/job/143228503322>
- Docker Compose Config：<https://github.com/xalor888/Maodouchat/actions/runs/46813259920/job/143228503439>

`check_caps.py` 不在 CI workflow 中，以上本地输出为准。

## 证据索引

- `docs/evidence/explore/feed-internal-code-before.png`
- `docs/evidence/explore/feed-error-after.png`
- `docs/evidence/explore/report-internal-code-before.png`
- `docs/evidence/explore/report-error-after.png`
- `docs/evidence/explore/report-success-after.png`
- `docs/evidence/explore/self-like-before.png`
- `docs/evidence/explore/self-like-feed-after.png`
- `docs/evidence/explore/self-like-profile-after.png`
- `docs/evidence/explore/comment-801-before.png`
- `docs/evidence/explore/comment-801-after.png`
- `docs/evidence/explore/comment-error-toast-after.png`
- `docs/evidence/explore/feed-empty-after.png`
- `docs/evidence/explore/feed-offline-after.png`
- `docs/evidence/explore/my-posts-deleted-after.png`
- `docs/evidence/explore/nearby-client-blocked.png`
- `docs/evidence/explore/nearby-api.txt`
- `docs/evidence/explore/red-policies.log`
- `docs/evidence/explore/green-policies.log`
- `docs/evidence/explore/green-final-domain-tests.log`
- `docs/evidence/explore/red-selflike.log`
- `docs/evidence/explore/green-selflike.log`
