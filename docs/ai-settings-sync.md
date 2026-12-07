# AI 设置跨设备同步

## 结论

- **已做**：模型名、温度 / topP / maxTokens、系统提示词按账号同步。
- **未做**：AI 会话历史（含消息正文）不跨设备同步，本轮也没有新增上传通道。

## 为什么设置可以同步

这些字段都是非敏感偏好，数据量小，不包含连接凭据：

- `model`
- `temperature` / `topP` / `maxTokens`
- `systemPrompt`

**API key、baseUrl、额外请求头始终只在本机加密存储**（`LocalAiProviderStore`），
服务端表 `ai_user_settings` 没有对应列。设备 B 拉到的只是模型名与采样参数，
仍需自己填写端点地址与密钥。

## 接口

- `GET /api/ai/settings`：返回当前账号设置；无记录时返回默认值（`updatedAt = 0`）。
- `PUT /api/ai/settings`：按字段部分更新，服务端做 trim / 截断 / 范围收敛。

鉴权与其它客户端接口一致（`auth-jwt`）。同一账号的两个 access token 可分别
模拟设备 A / B；`AiSettingsRouteTest` 用两次登录验证 A 写、B 读。

## 客户端合并规则

1. 本机保存 provider 后立即推送 `/api/ai/settings`，并记录 `local_dirty_at`。
2. 进入 AI 页时先 `GET`；只有 `remote.updatedAt > local_dirty_at` 才覆盖本地，
   避免刚保存的本地值被旧快照回冲。
3. 只有远端 `model` 非空才覆盖 provider；新设备无 provider 时用默认草稿承接
   模型名与采样参数，端点与密钥仍留空，等待用户填写。
4. `systemPrompt` 写入 `AiTurnOverrides.customSystemPrompt`，由
   `agentSystemPrompt` 追加到系统提示词末尾，并明确标注“不可覆盖安全规则”。

## 会话历史为什么没做

会话历史存在本机 Room（`agent_sessions`），正文是设备本地明文。按现有产品契约：

- 人对人 / 群聊正文是 E2EE，服务端只存密文信封；
- AI 会话正文与聊天明文同源，上传到服务端等于绕过 E2EE，也违反“禁止要求用户把
  聊天明文贴到服务器”的既有规则；
- 跨设备还原还需要设备私钥 / 会话密钥的迁移方案，这不是一张表能解决的。

因此本轮的 `/api/ai/sessions` 只保留设计位，没有落库与路由；等 E2EE 设备迁移方案
确定后再做。当前换设备只恢复设置，不恢复历史，这是有意的边界。
