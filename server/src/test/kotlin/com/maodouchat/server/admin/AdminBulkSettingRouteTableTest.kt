package com.maodouchat.server.admin

import com.maodouchat.server.plugins.ADMIN_BULK_SETTING_ROUTES
import com.maodouchat.server.plugins.AdminBulkSettingMode
import com.maodouchat.server.plugins.AdminBulkSettingSpec
import com.maodouchat.server.repository.UserSettingsField
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AdminBulkSettingRouteTableTest {

    @Test
    fun `table has no duplicate paths and contains all five expected routes`() {
        val paths = ADMIN_BULK_SETTING_ROUTES.map(AdminBulkSettingSpec::path)
        assertEquals(paths.size, paths.toSet().size, "ADMIN_BULK_SETTING_ROUTES contains duplicate paths")
        assertEquals(5, ADMIN_BULK_SETTING_ROUTES.size)

        val expectedPaths = setOf(
            "/users/bulk-set-searchable-false",
            "/users/bulk-set-searchable-true",
            "/users/bulk-set-searchable",
            "/users/bulk-set-show-status",
            "/users/bulk-set-show-online",
        )
        assertEquals(expectedPaths, paths.toSet())
    }

    @Test
    fun `each spec matches exact field mode paramName and auditAction contract`() {
        val byPath = ADMIN_BULK_SETTING_ROUTES.associateBy(AdminBulkSettingSpec::path)

        val expected = listOf(
            AdminBulkSettingSpec(
                path = "/users/bulk-set-searchable-false",
                field = UserSettingsField.SEARCHABLE,
                mode = AdminBulkSettingMode.FIXED_FALSE,
                paramName = null,
                auditAction = "bulk_set_searchable_false",
            ),
            AdminBulkSettingSpec(
                path = "/users/bulk-set-searchable-true",
                field = UserSettingsField.SEARCHABLE,
                mode = AdminBulkSettingMode.FIXED_TRUE,
                paramName = null,
                auditAction = "bulk_set_searchable_true",
            ),
            AdminBulkSettingSpec(
                path = "/users/bulk-set-searchable",
                field = UserSettingsField.SEARCHABLE,
                mode = AdminBulkSettingMode.PARAMETERIZED,
                paramName = "searchable",
                auditAction = "bulk_set_searchable",
            ),
            AdminBulkSettingSpec(
                path = "/users/bulk-set-show-status",
                field = UserSettingsField.SHOW_STATUS,
                mode = AdminBulkSettingMode.PARAMETERIZED,
                paramName = "showStatus",
                auditAction = "bulk_set_show_status",
            ),
            AdminBulkSettingSpec(
                path = "/users/bulk-set-show-online",
                field = UserSettingsField.SHOW_ONLINE,
                mode = AdminBulkSettingMode.PARAMETERIZED,
                paramName = "showOnline",
                auditAction = "bulk_set_show_online",
            ),
        )

        expected.forEach { expectedSpec ->
            val actual = byPath[expectedSpec.path] ?: error("Missing route spec: ${expectedSpec.path}")
            assertEquals(expectedSpec.field, actual.field, "field mismatch for ${expectedSpec.path}")
            assertEquals(expectedSpec.mode, actual.mode, "mode mismatch for ${expectedSpec.path}")
            assertEquals(expectedSpec.paramName, actual.paramName, "paramName mismatch for ${expectedSpec.path}")
            assertEquals(expectedSpec.auditAction, actual.auditAction, "auditAction mismatch for ${expectedSpec.path}")
        }

        val auditActions = ADMIN_BULK_SETTING_ROUTES.map(AdminBulkSettingSpec::auditAction)
        assertEquals(auditActions.size, auditActions.toSet().size, "auditAction must be unique across specs")
    }

    @Test
    fun `paramName presence matches route mode`() {
        ADMIN_BULK_SETTING_ROUTES.forEach { spec ->
            when (spec.mode) {
                AdminBulkSettingMode.PARAMETERIZED -> {
                    val param = assertNotNull(spec.paramName, "PARAMETERIZED route must declare paramName: ${spec.path}")
                    assertFalse(param.isBlank(), "paramName must not be blank: ${spec.path}")
                }
                AdminBulkSettingMode.FIXED_TRUE, AdminBulkSettingMode.FIXED_FALSE -> {
                    assertNull(spec.paramName, "${spec.mode} route must not declare paramName: ${spec.path}")
                }
            }
        }
    }

    @Test
    fun `table covers every UserSettingsField enum value and every mode`() {
        val coveredFields = ADMIN_BULK_SETTING_ROUTES.map(AdminBulkSettingSpec::field).toSet()
        assertEquals(UserSettingsField.entries.toSet(), coveredFields)

        val coveredModes = ADMIN_BULK_SETTING_ROUTES.map(AdminBulkSettingSpec::mode).toSet()
        assertEquals(AdminBulkSettingMode.entries.toSet(), coveredModes)
        assertTrue(coveredFields.size == 3)
    }
}
