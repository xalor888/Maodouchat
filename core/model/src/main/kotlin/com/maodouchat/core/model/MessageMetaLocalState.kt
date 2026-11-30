package com.maodouchat.core.model

/**
 * MessageMeta 里**只在本机有意义**的状态：绝不能随消息体出站。
 *
 * - [MessageMeta.viewOnceOpened]：阅后即燃「已打开」。原会话打开过 ≠ 目标会话打开过，
 *   继承下去会让收件人拿到一张**永远打不开**的图（本地就以为已经烧掉了）。
 * - [MessageMeta.spoilerRevealed]：剧透「已揭示」。同上，继承下去等于替收件人点开了遮罩。
 *
 * 这两位在 `MessageMeta` 里是 `@Serializable` 字段，随 v2 结构化密文载荷一起走：
 * 转发出去的副本、备份还原出来的副本、跨设备同步过来的副本都会带着它们，
 * 于是「接收端本地状态」变成了「随消息传播的状态」。
 *
 * 用法：
 * - 出站（[com.maodouchat.domain.messaging.ContentPayloadCodec.encode]）先剥掉；
 * - 入站（decode）再剥一次，防御旧客户端/历史数据带过来的脏值；
 * - 本地落库**不要**剥——本地库正是这两个状态的唯一归属地。
 */
fun MessageMeta.withoutLocalOnlyState(): MessageMeta =
    if (!viewOnceOpened && !spoilerRevealed) {
        this
    } else {
        copy(viewOnceOpened = false, spoilerRevealed = false)
    }

/** 是否含有只应留在本机的状态（用于断言「出站载荷不含本地态」）。 */
fun MessageMeta.hasLocalOnlyState(): Boolean = viewOnceOpened || spoilerRevealed
