package com.maodouchat.util

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.maodouchat.core.model.Flag
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * `RuntimeFlags` 的覆盖。
 *
 * 为什么值得单独立项：它被 83 个文件引用，却一条测试都没有。
 * 而它身上有两个不经测试就会悄悄漂掉的性质：
 *
 * 1. `NEARBY` 是硬编码强制关闭的
 *    （`isEnabled` 开头走 `RuntimeFlagPolicy.isForcedOff`，
 *    `setEnabled` 里也被压成 `false`）。这是产品的 kill switch；
 *    没有测试的话，重构时那两行很容易被当成冗余删掉，
 *    于是一个已下线的功能悄无声息地复活。
 * 2. 开关要能真的存进去、读出来。`setEnabled` 后 `isEnabled` 必须回读一致，
 *    否则「用户在设置里关了某功能却没生效」这类问题无从定位。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class RuntimeFlagsTest {

    private val ctx: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Before
    fun reset() {
        ctx.getSharedPreferences("maodou_runtime_flags", Context.MODE_PRIVATE)
            .edit().clear().apply()
    }

    @After
    fun tearDown() {
        ctx.getSharedPreferences("maodou_runtime_flags", Context.MODE_PRIVATE)
            .edit().clear().apply()
    }

    @Test
    fun retiredFlagsStayDisabledNoMatterWhat() {
        // 关停中的开关：即使显式 setEnabled(true)，也必须读回 false。
        listOf(RuntimeFlags.NEARBY).forEach { flag ->
            RuntimeFlags.setEnabled(ctx, flag, true)
            check(!RuntimeFlags.isEnabled(ctx, flag)) {
                "${flag.key} 是已下线的功能，必须永远读回 false——" +
                    "isEnabled 开头的强制关闭判断被删掉了吗？"
            }
        }
    }

    @Test
    fun retiredFlagsCannotBeReEnabledByTheirStoredValue() {
        // 就算底层 prefs 里被直接写成 true（例如旧版本残留、手工注入），
        // isEnabled 也要压回 false。这才是 kill switch 的意义。
        val prefs = ctx.getSharedPreferences("maodou_runtime_flags", Context.MODE_PRIVATE)
        listOf(RuntimeFlags.NEARBY).forEach { flag ->
            prefs.edit().putBoolean(flag.key, true).apply()
            check(!RuntimeFlags.isEnabled(ctx, flag)) {
                "${flag.key} 的存储值被写成 true，isEnabled 仍必须返回 false"
            }
        }
    }

    @Test
    fun enabledFlagRoundTripsThroughPrefs() {
        // 普通开关：关掉再打开，必须原样读回。
        RuntimeFlags.setEnabled(ctx, RuntimeFlags.CHAT_MUTE, false)
        check(!RuntimeFlags.isEnabled(ctx, RuntimeFlags.CHAT_MUTE)) { "关闭后应读回 false" }
        RuntimeFlags.setEnabled(ctx, RuntimeFlags.CHAT_MUTE, true)
        check(RuntimeFlags.isEnabled(ctx, RuntimeFlags.CHAT_MUTE)) { "开启后应读回 true" }
    }

    @Test
    fun defaultIsUsedWhenNothingStored() {
        // 没写过的开关应回落到 Flag 声明里的 default。
        check(RuntimeFlags.isEnabled(ctx, RuntimeFlags.MARKDOWN)) {
            "MARKDOWN 默认 true，未设置时应为 true"
        }
        check(!RuntimeFlags.isEnabled(ctx, RuntimeFlags.FAKE_CHAT)) {
            "FAKE_CHAT 默认 false，未设置时应为 false"
        }
    }

    @Test
    fun everyFlagKeyIsUnique() {
        // 键重复会让两个开关互相顶掉，合并自 98 个 *Prefs 文件最容易出这种错。
        val keys = RuntimeFlags::class.java.declaredFields
            .filter { it.type == Flag::class.java }
            .map { it.isAccessible = true; it.get(null) as Flag }
            .map { it.key }
        check(keys.isNotEmpty()) { "没枚举到任何 Flag" }
        val dup = keys.groupBy { it }.filter { it.value.size > 1 }.keys
        check(dup.isEmpty()) { "Flag key 重复：$dup" }
    }

    @Test
    fun settingOneFlagDoesNotDisturbOthers() {
        RuntimeFlags.setEnabled(ctx, RuntimeFlags.CHAT_MUTE, false)
        check(RuntimeFlags.isEnabled(ctx, RuntimeFlags.MARKDOWN)) { "改 CHAT_MUTE 不应影响 MARKDOWN" }
        check(RuntimeFlags.isEnabled(ctx, RuntimeFlags.AI_MASTER)) { "改 CHAT_MUTE 不应影响 AI_MASTER" }
        RuntimeFlags.setEnabled(ctx, RuntimeFlags.CHAT_MUTE, true)
    }

    @Test
    fun clearingPrefsFallsBackToDefaults() {
        // 存储被清空（卸载残留/手工删除）后，读数应回到声明的 default。
        RuntimeFlags.setEnabled(ctx, RuntimeFlags.CHAT_MUTE, false)
        ctx.getSharedPreferences("maodou_runtime_flags", Context.MODE_PRIVATE)
            .edit().clear().apply()
        check(RuntimeFlags.isEnabled(ctx, RuntimeFlags.CHAT_MUTE)) { "清空后 CHAT_MUTE 应回到默认 true" }
        check(!RuntimeFlags.isEnabled(ctx, RuntimeFlags.FAKE_CHAT)) { "清空后 FAKE_CHAT 应回到默认 false" }
    }

    @Test
    fun setEnabledIsIdempotent() {
        repeat(3) { RuntimeFlags.setEnabled(ctx, RuntimeFlags.CHAT_ARCHIVE, false) }
        check(!RuntimeFlags.isEnabled(ctx, RuntimeFlags.CHAT_ARCHIVE)) { "重复关闭应稳定读回 false" }
        repeat(3) { RuntimeFlags.setEnabled(ctx, RuntimeFlags.CHAT_ARCHIVE, true) }
        check(RuntimeFlags.isEnabled(ctx, RuntimeFlags.CHAT_ARCHIVE)) { "重复开启应稳定读回 true" }
    }

    @Test
    fun ordinaryDefaultFalseFlagCanBeEnabled() {
        // FAKE_CHAT 默认 false 但不是 kill switch：必须能被打开（与 NEARBY 对照）。
        RuntimeFlags.setEnabled(ctx, RuntimeFlags.FAKE_CHAT, true)
        check(RuntimeFlags.isEnabled(ctx, RuntimeFlags.FAKE_CHAT)) { "FAKE_CHAT 不是下线开关，打开后应读回 true" }
        RuntimeFlags.setEnabled(ctx, RuntimeFlags.NEARBY, true)
        check(!RuntimeFlags.isEnabled(ctx, RuntimeFlags.NEARBY)) { "NEARBY 是 kill switch，打开也必须读回 false" }
    }

    @Test
    fun chatExportDefaultsOnAndObeysAdminToggle() {
        check(RuntimeFlags.isEnabled(ctx, RuntimeFlags.CHAT_EXPORT)) { "CHAT_EXPORT 默认应开启" }
        RuntimeFlags.setEnabled(ctx, RuntimeFlags.CHAT_EXPORT, false)
        check(!RuntimeFlags.isEnabled(ctx, RuntimeFlags.CHAT_EXPORT)) { "管理员关闭 CHAT_EXPORT 后应读回 false" }
        RuntimeFlags.setEnabled(ctx, RuntimeFlags.CHAT_EXPORT, true)
        check(RuntimeFlags.isEnabled(ctx, RuntimeFlags.CHAT_EXPORT)) { "重新开启 CHAT_EXPORT 后应读回 true" }
    }

    @Test
    fun everyFlagKeyEndsWithEnabledSuffix() {
        // key 命名约定钉住：合并来的 98 个文件里漏改一个后缀，读写的就是另一个键。
        val bad = RuntimeFlags::class.java.declaredFields
            .filter { it.type == Flag::class.java }
            .map { it.isAccessible = true; (it.get(null) as Flag).key }
            .filter { !it.endsWith("_enabled") }
        check(bad.isEmpty()) { "Flag key 必须以 _enabled 结尾：$bad" }
    }
}
