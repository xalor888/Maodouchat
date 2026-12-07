package com.maodouchat.ui.screen.lock

/**
 * 假聊天的预置脚本（从 `FakeChatScreen` 抽出）。
 *
 * `id` 是稳定主键：改前 LazyColumn 用 `hashCode()` 当 key，两条内容完全相同的
 * 消息会算出同一个 hash → "Key was already used" 崩溃；而且 hashCode 不是身份，
 * 内容一变整行就换了身份，滚动状态与动画全部丢失。
 */
internal data class FakeMessage(
    val id: String,
    val text: String,
    val isMine: Boolean,
    val time: String,
)

// 9.282：示例对话去客服腔——改为真实朋友间的日常对话，降低「一眼假」感
internal val fakeMessages = listOf(
    FakeMessage("m1", "晚上打球不？老地方", false, "18:02"),
    FakeMessage("m2", "几点", true, "18:05"),
    FakeMessage("m3", "七点半，老周说他也能来", false, "18:05"),
    FakeMessage("m4", "行，那我下班直接过去", true, "18:06"),
    FakeMessage("m5", "带瓶水就行，场地我订好了", false, "18:07"),
    FakeMessage("m6", "对了上次那个视频你存了吗", true, "18:09"),
    FakeMessage("m7", "存了，回去发你", false, "18:10"),
    FakeMessage("m8", "ok", true, "18:10"),
    FakeMessage("m9", "晚上见", false, "18:11"),
)

/** 假聊天列表的 key/contentType 提取（提到顶层便于断言，避免只靠肉眼检查）。 */
internal fun fakeMessageKey(message: FakeMessage): Any = message.id

internal fun fakeMessageContentType(message: FakeMessage): String =
    if (message.isMine) "fake_message_mine" else "fake_message_peer"
