package com.maodouchat.domain.contacts

/**
 * 通讯录后台操作的会话门禁端口。
 *
 * 只接收期望账号 id；实时令牌与当前账号必须由 app 侧实现自行读取实时会话。
 * 调用方不得把期望账号同时当作实时账号传入，否则账号一致性检查会恒真。
 */
fun interface ContactsSessionGate {
    fun sessionMayContinue(expectedOwnerUserId: String): Boolean
}
