package com.maodouchat.server.service

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Fuzz block 248, cluster A: runtime config value parsing and validation.
 * Covers RuntimeConfigService.get/getBoolean/getInt/getLong/normalize/defaults,
 * RuntimeSettingsRegistry.spec, and the extension getters in the
 * RuntimeConfig* files — all read through the registry defaults (no DB is
 * ever touched; refreshIfStale fails silently without a database and the
 * cache stays empty). NOTE: RuntimeSettingsRegistryTest already covers
 * normalize with a few hand cases; this file adds the differential probe
 * (probe_fuzz248.py replays ~1000 random keys/values against the same
 * entry points).
 */
class RuntimeConfigFuzzTest {

    // Test-local oracles (reimplementations, suffixed 248).
    private fun parseBool248(raw: String, default: Boolean): Boolean {
        return when (raw.trim().lowercase()) {
            "1", "true", "yes", "on" -> true
            "0", "false", "no", "off" -> false
            else -> default
        }
    }

    private fun parseInt248(raw: String, default: Int): Int = raw.toIntOrNull() ?: default

    private fun parseLong248(raw: String, default: Long): Long = raw.toLongOrNull() ?: default

    private fun normalizeOracle248(key: String, value: String): String? {
        val spec = RuntimeSettingsRegistry.spec(key) ?: return null
        val raw = value.trim().take(4_000)
        return when (spec.type) {
            RuntimeSettingType.BOOLEAN -> when (raw.lowercase()) {
                "1", "true", "yes", "on" -> "true"
                "0", "false", "no", "off" -> "false"
                else -> null
            }
            RuntimeSettingType.INT -> raw.toIntOrNull()
                ?.takeIf { (spec.min == null || it >= spec.min) && (spec.max == null || it <= spec.max) }
                ?.toString()
            RuntimeSettingType.LONG -> raw.toLongOrNull()
                ?.takeIf { (spec.min == null || it >= spec.min) && (spec.max == null || it <= spec.max) }
                ?.toString()
            RuntimeSettingType.STRING, RuntimeSettingType.STRING_SET -> raw
        }
    }

    @Test
    fun `normalize canonicalizes booleans and rejects junk`() {
        RuntimeConfigService.invalidate()
        val key = RuntimeConfigService.KEY_MAINTENANCE_MODE
        val table = listOf(
            "true" to "true", "TRUE" to "true", " True " to "true",
            "yes" to "true", "on" to "true", "1" to "true",
            "false" to "false", "FALSE" to "false", " False " to "false",
            "no" to "false", "off" to "false", "0" to "false",
            "junk" to null, "" to null, "  " to null, "2" to null,
            "tru" to null, "yess" to null, "-1" to null,
        )
        for ((value, expected) in table) {
            assertEquals(expected, RuntimeConfigService.normalize(key, value), "normalize($key, ${value.debug248()})")
            assertEquals(expected, normalizeOracle248(key, value))
        }
        // Unknown keys never normalize.
        assertNull(RuntimeConfigService.normalize("no_such_key", "true"))
        assertNull(RuntimeConfigService.normalize("", "true"))
    }

    @Test
    fun `normalize enforces numeric ranges`() {
        RuntimeConfigService.invalidate()
        val group = RuntimeConfigService.KEY_MAX_GROUP_SIZE // 2..5000
        val groupTable = listOf(
            "1" to null, "2" to "2", "5000" to "5000", "5001" to null,
            "0" to null, "-1" to null, "abc" to null, " 200 " to "200",
            "200.5" to null, "99999999999999999999" to null, "+200" to "200",
            "0200" to "200", "" to null,
        )
        for ((value, expected) in groupTable) {
            assertEquals(expected, RuntimeConfigService.normalize(group, value), "normalize(max_group_size, $value)")
        }
        // Long-typed budget: 0..1_000_000_000.
        val budget = RuntimeConfigService.KEY_AI_DAILY_TOKEN_BUDGET_PER_USER
        assertEquals("0", RuntimeConfigService.normalize(budget, "0"))
        assertEquals("1000000000", RuntimeConfigService.normalize(budget, "1000000000"))
        assertNull(RuntimeConfigService.normalize(budget, "1000000001"))
        assertNull(RuntimeConfigService.normalize(budget, "-1"))
        assertEquals("200000", RuntimeConfigService.normalize(budget, "200000"))
        // Unbounded int: any in-range Int parses.
        val code = RuntimeConfigService.KEY_UPDATE_VERSION_CODE
        assertEquals("-5", RuntimeConfigService.normalize(code, "-5"))
        assertEquals("2147483647", RuntimeConfigService.normalize(code, "2147483647"))
        assertNull(RuntimeConfigService.normalize(code, "2147483648"))
        // Strings pass through trimmed (4000 cap is covered by the probe).
        val banner = RuntimeConfigService.KEY_GLOBAL_BANNER
        assertEquals("hello", RuntimeConfigService.normalize(banner, "  hello  "))
        assertEquals("", RuntimeConfigService.normalize(banner, "   "))
        assertEquals("a,b;c", RuntimeConfigService.normalize(RuntimeConfigService.KEY_IP_BLOCKLIST, "a,b;c"))
    }

    @Test
    fun `defaults match the registry specs`() {
        RuntimeConfigService.invalidate()
        val defaults = RuntimeConfigService.defaults()
        val specs = RuntimeSettingsRegistry.specs
        assertEquals(specs.size, defaults.size)
        for (spec in specs) {
            assertEquals(spec.default, defaults[spec.key], "default for ${spec.key}")
            assertEquals(spec, RuntimeSettingsRegistry.spec(spec.key))
        }
        assertNull(RuntimeSettingsRegistry.spec("no_such_key"))
        assertNull(RuntimeSettingsRegistry.spec(""))
        // Literal pins on a few stable defaults.
        assertEquals("200", defaults[RuntimeConfigService.KEY_MAX_GROUP_SIZE])
        assertEquals("180", defaults[RuntimeConfigService.KEY_MAX_MESSAGE_PER_MIN])
        assertEquals("20", defaults[RuntimeConfigService.KEY_MAX_BOTS_PER_USER])
        assertEquals("false", defaults[RuntimeConfigService.KEY_MAINTENANCE_MODE])
        assertEquals("", defaults[RuntimeConfigService.KEY_IP_BLOCKLIST])
        assertEquals("0", defaults[RuntimeConfigService.KEY_MIN_APP_VERSION])
        assertEquals("200000", defaults[RuntimeConfigService.KEY_AI_DAILY_TOKEN_BUDGET_PER_USER])
        // all() is defaults plus the (empty) cache.
        assertEquals(defaults, RuntimeConfigService.all())
        assertEquals("", RuntimeConfigService.get("no_such_key"))
    }

    @Test
    fun `getters read defaults`() {
        RuntimeConfigService.invalidate()
        val defaults = RuntimeConfigService.defaults()
        fun raw(key: String): String = defaults[key].orEmpty()
        assertEquals(
            parseBool248(raw(RuntimeConfigService.KEY_ALLOW_REGISTRATION), true),
            RuntimeConfigService.isRegistrationAllowed(),
        )
        assertFalse(RuntimeConfigService.isMaintenanceMode())
        assertTrue(RuntimeConfigService.isSealedSenderEnabled())
        assertTrue(RuntimeConfigService.isBotsAllowed())
        assertFalse(RuntimeConfigService.isPqxdhPreviewEnabled())
        assertTrue(RuntimeConfigService.isAppLockEnabled())
        assertTrue(RuntimeConfigService.isSafetyCodeEnabled())
        assertEquals(20, RuntimeConfigService.maxBotsPerUser())
        assertEquals(180, RuntimeConfigService.maxMessagePerMinute())
        assertEquals(200, RuntimeConfigService.maxGroupSize())
        assertEquals(200_000L, RuntimeConfigService.aiDailyTokenBudgetPerUser())
        assertEquals("0", RuntimeConfigService.minAppVersion())
        assertTrue(RuntimeConfigService.isAiEnabled())
        assertTrue(RuntimeConfigService.isSecretChatEnabled())
        assertFalse(RuntimeConfigService.isChatExportEnabled())
        assertFalse(RuntimeConfigService.isNearbyEnabled())
        // Fallbacks only matter for unknown keys (registry defaults always parse).
        assertTrue(RuntimeConfigService.getBoolean("no_such_key", true))
        assertFalse(RuntimeConfigService.getBoolean("no_such_key", false))
        assertEquals(7, RuntimeConfigService.getInt("no_such_key", 7))
        assertEquals(9L, RuntimeConfigService.getLong("no_such_key", 9L))
        // The getters agree with the raw parsers on every registry key.
        for ((key, value) in defaults) {
            assertEquals(parseBool248(value, true), RuntimeConfigService.getBoolean(key, true), "getBoolean($key)")
            assertEquals(parseBool248(value, false), RuntimeConfigService.getBoolean(key, false), "getBoolean($key)")
            assertEquals(parseInt248(value, 0), RuntimeConfigService.getInt(key, 0), "getInt($key)")
            assertEquals(parseLong248(value, 0L), RuntimeConfigService.getLong(key, 0L), "getLong($key)")
        }
    }

    @Test
    fun `ip blocklist parsing at defaults`() {
        RuntimeConfigService.invalidate()
        assertTrue(RuntimeConfigService.ipBlocklist().isEmpty())
        assertFalse(RuntimeConfigService.isIpBlocked("1.2.3.4"))
        assertFalse(RuntimeConfigService.isIpBlocked(null))
        assertFalse(RuntimeConfigService.isIpBlocked(""))
        assertFalse(RuntimeConfigService.isIpBlocked("   "))
        assertFalse(RuntimeConfigService.isIpBlocked("10.0.0.1"))
    }

    private fun String.debug248(): String = "\"$this\""
}
