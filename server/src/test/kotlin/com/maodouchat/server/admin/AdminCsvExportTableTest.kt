package com.maodouchat.server.admin

import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import com.maodouchat.server.config.AdminAccess
import com.maodouchat.server.plugins.ADMIN_CSV_EXPORT_ROUTES
import com.maodouchat.server.plugins.AdminCsvExportLimit
import com.maodouchat.server.plugins.AdminCsvExportSpec
import com.maodouchat.server.plugins.buildAdminCsvExportFilename
import com.maodouchat.server.plugins.configureAdminCsvExportTableRoutes
import com.maodouchat.server.plugins.validateAdminCsvExportSpecs
import com.maodouchat.server.repository.AuthTokenRepository
import com.maodouchat.server.service.AdminExportService
import com.maodouchat.server.service.CsvExport
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.install
import io.ktor.server.auth.Authentication
import io.ktor.server.auth.authenticate
import io.ktor.server.auth.jwt.JWTPrincipal
import io.ktor.server.auth.jwt.jwt
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class AdminCsvExportTableTest {

    private data class ExpectedSpec(
        val path: String,
        val filenamePrefix: String,
        val forbiddenMessage: String = "forbidden",
        val limit: AdminCsvExportLimit? = AdminCsvExportLimit(5000, 20000),
        val auditAction: String? = null,
        val timestampedFilename: Boolean = false,
    )

    private val expectedSpecs = listOf(
        ExpectedSpec(
            path = "/message-stats-export",
            filenamePrefix = "maodouchat-message-stats",
            limit = null,
            timestampedFilename = true,
        ),
        ExpectedSpec(
            path = "/chats-export",
            filenamePrefix = "maodouchat-chats",
            limit = AdminCsvExportLimit(2000, 10000),
            timestampedFilename = true,
        ),
        ExpectedSpec(
            path = "/polls-export",
            filenamePrefix = "maodouchat-polls",
            limit = AdminCsvExportLimit(2000, 10000),
            timestampedFilename = true,
        ),
        ExpectedSpec(
            path = "/poll-votes-export",
            filenamePrefix = "maodouchat-poll-votes",
            auditAction = "poll_votes_export",
        ),
        ExpectedSpec(
            path = "/pinned-messages-export",
            filenamePrefix = "maodouchat-pinned-messages",
            auditAction = "pinned_messages_export",
        ),
        ExpectedSpec(
            path = "/reports-export",
            filenamePrefix = "maodouchat-reports",
            forbiddenMessage = "需要管理员权限",
            limit = AdminCsvExportLimit(2000, 10000),
            auditAction = "reports_export",
        ),
        ExpectedSpec(
            path = "/reports-meta-export",
            filenamePrefix = "maodouchat-reports-meta",
            auditAction = "reports_meta_export",
        ),
        ExpectedSpec(
            path = "/risk-events-export",
            filenamePrefix = "maodouchat-risk-events",
            forbiddenMessage = "需要管理员权限",
            limit = AdminCsvExportLimit(2000, 10000),
            auditAction = "risk_events_export",
        ),
        ExpectedSpec(
            path = "/moderation-audit-export",
            filenamePrefix = "maodouchat-moderation-audit",
            forbiddenMessage = "需要管理员权限",
            limit = AdminCsvExportLimit(2000, 10000),
            auditAction = "moderation_audit_export",
        ),
        ExpectedSpec(
            path = "/restricted-users-export",
            filenamePrefix = "maodouchat-restricted-users",
            auditAction = "restricted_users_export",
        ),
        ExpectedSpec(
            path = "/bot-command-stats-export",
            filenamePrefix = "maodouchat-bot-command-stats",
            auditAction = "bot_command_stats_export",
        ),
        ExpectedSpec(
            path = "/chat-settings-export",
            filenamePrefix = "maodouchat-chat-settings",
            auditAction = "chat_settings_export",
        ),
        ExpectedSpec(
            path = "/disappearing-chats-export",
            filenamePrefix = "maodouchat-disappearing-chats",
            auditAction = "disappearing_chats_export",
        ),
        ExpectedSpec(
            path = "/muted-chats-export",
            filenamePrefix = "maodouchat-muted-chats",
            auditAction = "muted_chats_export",
        ),
        ExpectedSpec(
            path = "/group-invites-export",
            filenamePrefix = "maodouchat-group-invites",
            auditAction = "group_invites_export",
        ),
        ExpectedSpec(
            path = "/push-tokens-export",
            filenamePrefix = "maodouchat-push-tokens",
            forbiddenMessage = "需要管理员权限",
            auditAction = "push_tokens_export",
        ),
        ExpectedSpec(
            path = "/users-export",
            filenamePrefix = "maodouchat-users",
            timestampedFilename = true,
        ),
        ExpectedSpec(
            path = "/bots-export",
            filenamePrefix = "maodouchat-bots",
            limit = AdminCsvExportLimit(2000, 20000),
            timestampedFilename = true,
        ),
        ExpectedSpec(
            path = "/identity-users-export",
            filenamePrefix = "maodouchat-identity-users",
            auditAction = "identity_users_export",
        ),
        ExpectedSpec(
            path = "/totp-users-export",
            filenamePrefix = "maodouchat-totp-users",
            auditAction = "totp_users_export",
        ),
        ExpectedSpec(
            path = "/friends-export",
            filenamePrefix = "maodouchat-friends",
            auditAction = "friends_export",
        ),
        ExpectedSpec(
            path = "/blocks-export",
            filenamePrefix = "maodouchat-blocks",
            auditAction = "blocks_export",
        ),
        ExpectedSpec(
            path = "/privacy-flags-export",
            filenamePrefix = "maodouchat-privacy-flags",
            auditAction = "privacy_flags_export",
        ),
        ExpectedSpec(
            path = "/online-export",
            filenamePrefix = "maodouchat-online",
            forbiddenMessage = "需要管理员权限",
            limit = null,
            auditAction = "online_export",
        ),
        ExpectedSpec(
            path = "/sessions-summary-export",
            filenamePrefix = "maodouchat-sessions-summary",
            forbiddenMessage = "需要管理员权限",
            auditAction = "sessions_summary_export",
        ),
        ExpectedSpec(
            path = "/online-presence-export",
            filenamePrefix = "maodouchat-online-presence",
            auditAction = "online_presence_export",
        ),
    )

    @Test
    fun `table matches all 26 csv export route contracts verbatim`() {
        validateAdminCsvExportSpecs(ADMIN_CSV_EXPORT_ROUTES)
        assertEquals(26, ADMIN_CSV_EXPORT_ROUTES.size)
        val actual = ADMIN_CSV_EXPORT_ROUTES.map { spec ->
            ExpectedSpec(
                path = spec.path,
                filenamePrefix = spec.filenamePrefix,
                forbiddenMessage = spec.forbiddenMessage,
                limit = spec.limit,
                auditAction = spec.auditAction,
                timestampedFilename = spec.timestampedFilename,
            )
        }
        assertEquals(expectedSpecs, actual)
    }

    @Test
    fun `spec validation rejects invalid definitions and duplicates`() {
        assertFailsWith<IllegalArgumentException> { AdminCsvExportLimit(0, 10) }
        assertFailsWith<IllegalArgumentException> { AdminCsvExportLimit(10, 5) }
        assertFailsWith<IllegalArgumentException> { dummySpec(path = "no-leading-slash-export") }
        assertFailsWith<IllegalArgumentException> { dummySpec(path = "/missing-suffix") }
        assertFailsWith<IllegalArgumentException> { dummySpec(filenamePrefix = "bad\"name") }
        assertFailsWith<IllegalArgumentException> { dummySpec(filenamePrefix = "dir/name") }
        assertFailsWith<IllegalArgumentException> { dummySpec(forbiddenMessage = " ") }
        assertFailsWith<IllegalArgumentException> { dummySpec(auditAction = " ") }

        assertFailsWith<IllegalArgumentException> {
            validateAdminCsvExportSpecs(
                listOf(
                    dummySpec(path = "/a-export", filenamePrefix = "p1"),
                    dummySpec(path = "/a-export", filenamePrefix = "p2"),
                ),
            )
        }
        assertFailsWith<IllegalArgumentException> {
            validateAdminCsvExportSpecs(
                listOf(
                    dummySpec(path = "/a-export", filenamePrefix = "p1"),
                    dummySpec(path = "/b-export", filenamePrefix = "p1"),
                ),
            )
        }
        assertFailsWith<IllegalArgumentException> {
            validateAdminCsvExportSpecs(
                listOf(
                    dummySpec(path = "/a-export", filenamePrefix = "p1", auditAction = "dup_audit"),
                    dummySpec(path = "/b-export", filenamePrefix = "p2", auditAction = "dup_audit"),
                ),
            )
        }
    }

    @Test
    fun `filename builder respects timestamped flag`() {
        val staticSpec = dummySpec(path = "/a-export", filenamePrefix = "maodouchat-a", timestampedFilename = false)
        val timedSpec = dummySpec(path = "/b-export", filenamePrefix = "maodouchat-b", timestampedFilename = true)
        assertEquals("maodouchat-a.csv", buildAdminCsvExportFilename(staticSpec, nowMs = 1700000000123L))
        assertEquals("maodouchat-b-1700000000123.csv", buildAdminCsvExportFilename(timedSpec, nowMs = 1700000000123L))
    }

    @Test
    fun `routes enforce exact forbidden message limit clamping audit and filenames`() = testApplication {
        val adminId = "csv-table-admin"
        val userId = "csv-table-user"
        val secret = "csv-table-test-secret-0123456789"
        val algorithm = Algorithm.HMAC256(secret)
        val verifier = JWT.require(algorithm).build()
        val observedLimits = mutableListOf<Int?>()
        val auditEvents = mutableListOf<Triple<String, String, String>>()
        val specs = listOf(
            dummySpec(
                path = "/timed-no-audit-export",
                filenamePrefix = "maodouchat-timed",
                forbiddenMessage = "forbidden",
                limit = AdminCsvExportLimit(2000, 10000),
                auditAction = null,
                timestampedFilename = true,
                load = { _, limit ->
                    observedLimits += limit
                    CsvExport(body = "id\n1\n", rowCount = 1)
                },
            ),
            dummySpec(
                path = "/audited-zh-export",
                filenamePrefix = "maodouchat-audited",
                forbiddenMessage = "需要管理员权限",
                limit = AdminCsvExportLimit(2000, 10000),
                auditAction = "audited_zh_export",
                timestampedFilename = false,
                load = { _, limit ->
                    observedLimits += limit
                    CsvExport(body = "id\n1\n2\n", rowCount = 2)
                },
            ),
        )
        AdminAccess.grantAdmin(adminId)
        try {
            application {
                install(ContentNegotiation) { json() }
                install(Authentication) {
                    jwt("test-jwt") {
                        verifier(verifier)
                        validate { credential -> JWTPrincipal(credential.payload) }
                    }
                }
                routing {
                    authenticate("test-jwt") {
                        route("/api/admin") {
                            configureAdminCsvExportTableRoutes(
                                authTokenRepo = AuthTokenRepository(),
                                exportService = AdminExportService(),
                                specs = specs,
                                recordAudit = { actor, action, detail ->
                                    auditEvents += Triple(actor, action, detail)
                                },
                                clock = { 1700000000000L },
                            )
                        }
                    }
                }
            }

            val userToken = JWT.create().withSubject(userId).sign(algorithm)
            val adminToken = JWT.create().withSubject(adminId).sign(algorithm)

            val forbiddenEn = client.get("/api/admin/timed-no-audit-export") {
                header(HttpHeaders.Authorization, "Bearer $userToken")
            }
            assertEquals(HttpStatusCode.Forbidden, forbiddenEn.status)
            assertTrue(forbiddenEn.bodyAsText().contains("\"forbidden\""), forbiddenEn.bodyAsText())

            val forbiddenZh = client.get("/api/admin/audited-zh-export") {
                header(HttpHeaders.Authorization, "Bearer $userToken")
            }
            assertEquals(HttpStatusCode.Forbidden, forbiddenZh.status)
            assertTrue(forbiddenZh.bodyAsText().contains("需要管理员权限"), forbiddenZh.bodyAsText())

            val timedDefault = client.get("/api/admin/timed-no-audit-export?limit=abc") {
                header(HttpHeaders.Authorization, "Bearer $adminToken")
            }
            assertEquals(HttpStatusCode.OK, timedDefault.status)
            assertTrue(timedDefault.headers[HttpHeaders.ContentType].orEmpty().startsWith(ContentType.Text.CSV.toString()))
            assertEquals(
                "attachment; filename=\"maodouchat-timed-1700000000000.csv\"",
                timedDefault.headers[HttpHeaders.ContentDisposition],
            )

            val timedHigh = client.get("/api/admin/timed-no-audit-export?limit=999999") {
                header(HttpHeaders.Authorization, "Bearer $adminToken")
            }
            assertEquals(HttpStatusCode.OK, timedHigh.status)

            val auditedLow = client.get("/api/admin/audited-zh-export?limit=0") {
                header(HttpHeaders.Authorization, "Bearer $adminToken")
            }
            assertEquals(HttpStatusCode.OK, auditedLow.status)
            assertEquals(
                "attachment; filename=\"maodouchat-audited.csv\"",
                auditedLow.headers[HttpHeaders.ContentDisposition],
            )
            assertEquals("id\n1\n2\n", auditedLow.bodyAsText())

            assertEquals(listOf<Int?>(2000, 10000, 1), observedLimits)
            assertEquals(listOf(Triple(adminId, "audited_zh_export", "count=2")), auditEvents)
        } finally {
            AdminAccess.revokeAdmin(adminId)
        }
    }

    @Test
    fun `online export handles formula escaping and provider exceptions`() = testApplication {
        val adminId = "csv-online-admin"
        val secret = "csv-online-test-secret-0123456789"
        val algorithm = Algorithm.HMAC256(secret)
        val verifier = JWT.require(algorithm).build()
        val onlineSpec = listOf(ADMIN_CSV_EXPORT_ROUTES.first { it.path == "/online-export" })
        val auditEvents = mutableListOf<Triple<String, String, String>>()
        var shouldThrow = false

        AdminAccess.grantAdmin(adminId)
        try {
            application {
                install(ContentNegotiation) { json() }
                install(Authentication) {
                    jwt("test-jwt") {
                        verifier(verifier)
                        validate { credential -> JWTPrincipal(credential.payload) }
                    }
                }
                routing {
                    authenticate("test-jwt") {
                        route("/api/admin") {
                            configureAdminCsvExportTableRoutes(
                                authTokenRepo = AuthTokenRepository(),
                                exportService = AdminExportService(),
                                specs = onlineSpec,
                                onlineUserIds = {
                                    if (shouldThrow) error("registry unavailable")
                                    listOf("u1", "=cmd()")
                                },
                                recordAudit = { actor, action, detail ->
                                    auditEvents += Triple(actor, action, detail)
                                },
                            )
                        }
                    }
                }
            }

            val adminToken = JWT.create().withSubject(adminId).sign(algorithm)
            val normal = client.get("/api/admin/online-export") {
                header(HttpHeaders.Authorization, "Bearer $adminToken")
            }
            assertEquals(HttpStatusCode.OK, normal.status)
            assertEquals("userId,online\n\"u1\",\"1\"\n\"'=cmd()\",\"1\"\n", normal.bodyAsText())
            assertEquals(
                "attachment; filename=\"maodouchat-online.csv\"",
                normal.headers[HttpHeaders.ContentDisposition],
            )

            shouldThrow = true
            val fallback = client.get("/api/admin/online-export") {
                header(HttpHeaders.Authorization, "Bearer $adminToken")
            }
            assertEquals(HttpStatusCode.OK, fallback.status)
            assertEquals("userId,online\n", fallback.bodyAsText())
            assertEquals(
                listOf(
                    Triple(adminId, "online_export", "count=2"),
                    Triple(adminId, "online_export", "count=0"),
                ),
                auditEvents,
            )
        } finally {
            AdminAccess.revokeAdmin(adminId)
        }
    }

    private fun dummySpec(
        path: String = "/dummy-export",
        filenamePrefix: String = "maodouchat-dummy",
        forbiddenMessage: String = "forbidden",
        limit: AdminCsvExportLimit? = AdminCsvExportLimit(5000, 20000),
        auditAction: String? = null,
        timestampedFilename: Boolean = false,
        load: suspend (com.maodouchat.server.plugins.AdminCsvExportContext, Int?) -> CsvExport = { _, _ ->
            CsvExport(body = "h\n", rowCount = 0)
        },
    ): AdminCsvExportSpec = AdminCsvExportSpec(
        path = path,
        filenamePrefix = filenamePrefix,
        forbiddenMessage = forbiddenMessage,
        limit = limit,
        auditAction = auditAction,
        timestampedFilename = timestampedFilename,
        load = load,
    )
}
