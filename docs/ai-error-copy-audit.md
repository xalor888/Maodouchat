# AI 错误/状态文案审计（第 10 轮）

范围：AI 页、AI 与隐私设置、chatdetail 的 AI 面板、全局 AI 搜索、本机模型网关。
只审计用户可见文案；模型请求体与工具回执原文不在范围内。

## 1. 结论

- AI 相关 50 个 `R.string` 引用全部同时存在于 `values/` 与 `values-en/`。
- 9 类 Agent 错误（禁用、未配置、鉴权、限流、超时、断网、5xx、上游、未知）
  都有中英双语文案；上游 JSON 只在分类器里读，横幅只显示分类文案。
- chatdetail 的摘要/翻译/文件/图片/语音/画像/周报失败均走
  `userFacingErrorCopy` 或固定资源，不直出 `Throwable.message`。
- 全局文本搜索与 AI 语义搜索都走 `UserFacingErrorPolicy` / 本地化兜底。
- 本轮修复：工具卡只在 `ToolFinished` 后出现，但英文仍写 `Running tool`；
  已改成 `Tool: …`，中文同步改成 `工具：…`。

## 2. 路径清单

| 入口 | 文案来源 | 原始错误是否可见 |
| --- | --- | --- |
| Agent 错误横幅 | `AgentErrorPresentationPolicy` → `agent_error_*` | 否，仅分类 |
| Agent 工具卡 | `ai_tool_running` / #2454 的 `ai_tool_failed` | 完成态摘要；失败态由 #2454 隐藏原文 |
| chatdetail AI 摘要/翻译/文件/图片/语音 | `userFacingErrorCopy` + `chat_ai_*_failed` | 否 |
| chatdetail 画像/周报/分类 | 固定 `chat_ai_*_failed` / `ai_enhance_classify_failed` | 否 |
| 全局搜索 / AI 语义搜索 | `UserFacingErrorPolicy` + `global_search_*` | 否 |
| AI 与隐私保存/刷新 | `SettingsServerErrorText.localize` | 已知 code 映射，其余消毒后回退 |
| AI 设置同步（#2463） | 无错误文案 | 失败静默，见已知限制 |

## 3. 校验

- `python3 scripts/check-string-parity.py`：`zh=2770 en=2770 only_zh=0 only_en=0`
- `values-en` 中 AI 文案抽查：无中文残留（仅语言名称本身为中文）
- AI 文案占位符差异：0（`%1$s` / `%2$d` 等逐条比对）

## 4. 已知限制

- #2454 仍在 OPEN：`origin/main` 的工具失败回执仍会把 `Error: ...` 英文原文显示在
  工具卡里；该 PR 已改为本地化「工具执行失败」，本轮不重复改同一段代码。
- #2463 的云端同步失败是静默的（本机保存成功但 push 失败没有提示）；属于行为缺口，
  不是文案缺失，未在本轮改。
