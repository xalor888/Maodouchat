package com.maodouchat.security

import android.content.Context
import android.content.Intent
import androidx.core.content.edit
import java.util.UUID

/**
 * 进程内「可拉起界面 / 会产生副作用」动作的**不可伪造凭据**。
 *
 * ## 为什么需要
 * 本应用有几处 `exported=false` 的 Receiver（小组件、通知快捷回复）。长期以来代码里写着
 * "第三方广播进不来（manifest 的 exported=false 已在系统层拦截）"。**实测（API 36）不成立**：
 * `adb shell am broadcast -n <pkg>/<component>` 仍能送达，`onReceive` 会被调用
 * （`ConversationWidgetProviderInstrumentedTest#forgedOpenChatBroadcastFromShellUidIsRejected`
 * 抓到的就是这条：伪造广播真的把 `MainActivity` 拉起来了）。
 *
 * 而"按发送者 uid 判来源"这条路**天然 fail-open**：`getSentFromUid()` 只在发送方
 * `setShareIdentityEnabled(true)` 时才返回真实 uid，否则给 `-1`，而 `-1` 必须放行
 * （我们自己经 PendingIntent 投递时就是 `-1`）——于是"解析不到 uid"等于"不设防"。
 *
 * ## 做法
 * 首次生成一个随机 token 存进**本应用私有 prefs**，外部发送者读不到也猜不出；凡是
 * 能拉起界面或会改数据的动作，Intent 里必须带上它。它与 uid 无关，因此不受上面的
 * opt-in 语义影响；`exported=false` 继续作为第一道门。
 *
 * 注意：这不是加密，也没打算对抗能读应用私有目录的攻击者（那已经是 root/同 uid 场景）。
 * 它只解决"同设备上的其它应用 / shell 能伪造组件广播"这一类。
 */
object InternalIntentToken {

    const val EXTRA = "maodouchat_internal_intent_token"

    private const val PREFS = "internal_intent_token"
    private const val KEY = "token"

    /** 取（必要时生成）本机 token。读/写都是一次本地 prefs 访问，调用点在构建 Intent 时，不在热路径上。 */
    fun token(context: Context): String {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.getString(KEY, null)?.takeIf { it.isNotBlank() }?.let { return it }
        val created = UUID.randomUUID().toString()
        prefs.edit { putString(KEY, created) }
        return created
    }

    /** 该 Intent 是否带着正确的 token。 */
    fun matches(context: Context, intent: Intent): Boolean =
        intent.getStringExtra(EXTRA) == token(context)

    /** 把 token 写进 Intent（构建方用）。 */
    fun attach(context: Context, intent: Intent): Intent =
        intent.putExtra(EXTRA, token(context))
}
