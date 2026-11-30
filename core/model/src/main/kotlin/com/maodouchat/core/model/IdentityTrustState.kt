package com.maodouchat.core.model

/**
 * 身份信任状态（M03）：UNKNOWN 未验证 / TRUSTED 已建会话但未核对安全码 / VERIFIED 已验证安全码 /
 * CHANGED 对方身份密钥已变更 / NOT_ESTABLISHED 一个设备都没有、加密会话尚未建立。
 *
 * NOT_ESTABLISHED 与 UNKNOWN 必须区分：前者是「还没有任何设备/会话」，不该提示；
 * 后者是「有设备但安全码没核对」，该弱提示。新增值放在末尾，避免扰动既有 ordinal。
 */
enum class IdentityTrustState { UNKNOWN, TRUSTED, VERIFIED, CHANGED, NOT_ESTABLISHED }
