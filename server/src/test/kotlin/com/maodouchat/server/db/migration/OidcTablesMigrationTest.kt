package com.maodouchat.server.db.migration

import com.maodouchat.server.db.OauthIdentities
import com.maodouchat.server.db.OidcExchangeCodes
import com.maodouchat.server.db.OidcLoginStates
import org.jetbrains.exposed.exceptions.ExposedSQLException
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** v15/v16：既有库补 oidc_login_states、oauth_identities 与 oidc_exchange_codes 表、索引与约束；H2/PG SQL 兼容且幂等。 */
class OidcTablesMigrationTest {

    @Test
    fun `an existing v14 database gains oidc tables indexes and constraints from v15 and v16`() {
        connectDatabase(postgresMode = false)
        val upToV14 = DatabaseMigrations.all.takeWhile { it.version <= 14 }
        assertEquals((1..14).toList(), MigrationRunner(upToV14).run())
        transaction {
            TransactionManager.current().exec("DROP TABLE IF EXISTS oidc_login_states")
            TransactionManager.current().exec("DROP TABLE IF EXISTS oauth_identities")
            TransactionManager.current().exec("DROP TABLE IF EXISTS oidc_exchange_codes")
        }
        assertEquals(listOf(15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30), runDatabaseMigrations(), "既有 v14 库应补跑 v15/v16/v17/v18/v19/v20/v21/v22/v23/v24/v25/v26/v27/v28/v29/v30")
        assertEquals(emptyList(), runDatabaseMigrations(), "v15/v16/v17/v18/v19/v20/v21 迁移必须幂等")
        verifyTablesAndConstraints()
    }

    @Test
    fun `v15 and v16 migration SQL is idempotent in PostgreSQL compatibility mode`() {
        connectDatabase(postgresMode = true)
        val upToV14 = DatabaseMigrations.all.takeWhile { it.version <= 14 }
        assertEquals((1..14).toList(), MigrationRunner(upToV14).run())
        transaction {
            TransactionManager.current().exec("DROP TABLE IF EXISTS oidc_login_states")
            TransactionManager.current().exec("DROP TABLE IF EXISTS oauth_identities")
            TransactionManager.current().exec("DROP TABLE IF EXISTS oidc_exchange_codes")
        }
        assertEquals(listOf(15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30), runDatabaseMigrations())
        transaction {
            DatabaseMigrations.all.first { it.version == 15 }.apply()
            DatabaseMigrations.all.first { it.version == 16 }.apply()
        }
        verifyTablesAndConstraints()
    }

    @Test
    fun `an existing v15 database gains oidc_exchange_codes from v16`() {
        connectDatabase(postgresMode = false)
        val upToV15 = DatabaseMigrations.all.takeWhile { it.version <= 15 }
        assertEquals((1..15).toList(), MigrationRunner(upToV15).run())
        transaction {
            TransactionManager.current().exec("DROP TABLE IF EXISTS oidc_exchange_codes")
        }
        assertEquals(listOf(16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30), runDatabaseMigrations(), "既有 v15 库应补跑 v16/v17/v18/v19/v20/v21/v22/v23/v24/v25/v26/v27/v28/v29/v30")
        assertEquals(emptyList(), runDatabaseMigrations(), "v16/v17/v18/v19/v20/v21 迁移必须幂等")
        verifyTablesAndConstraints()
    }

    @Test
    fun `a fresh database reaches v16 with oidc tables present`() {
        connectDatabase(postgresMode = false)
        assertEquals((1..30).toList(), runDatabaseMigrations())
        assertEquals(30, expectedMigrationVersion())
        assertEquals(30, appliedMigrationVersion())
        transaction {
            assertTrue(tableExists("oidc_login_states"))
            assertTrue(tableExists("oauth_identities"))
            assertTrue(tableExists("oidc_exchange_codes"))
            assertTrue(indexExists("oidc_login_states", "idx_oidc_login_states_expires_at"))
            assertTrue(indexExists("oauth_identities", "idx_oauth_identities_user_id"))
            assertTrue(indexExists("oidc_exchange_codes", "idx_oidc_exchange_codes_expires_at"))
        }
    }

    private fun verifyTablesAndConstraints() {
        transaction {
            assertTrue(tableExists("oidc_login_states"))
            assertTrue(tableExists("oauth_identities"))
            assertTrue(tableExists("oidc_exchange_codes"))
            assertTrue(indexExists("oidc_login_states", "idx_oidc_login_states_expires_at"))
            assertTrue(indexExists("oauth_identities", "idx_oauth_identities_user_id"))
            assertTrue(indexExists("oidc_exchange_codes", "idx_oidc_exchange_codes_expires_at"))

            val hash1 = "a".repeat(64)
            OidcLoginStates.insert {
                it[stateHash] = hash1
                it[codeVerifierEnc] = "enc-verifier"
                it[nonceHash] = "b".repeat(64)
                it[mode] = "login"
                it[linkUserId] = null
                it[redirectTo] = "/chats"
                it[createdAt] = 100L
                it[expiresAt] = 200L
            }
            assertEquals(1L, OidcLoginStates.selectAll().count())

            OauthIdentities.insert {
                it[provider] = "authentik"
                it[subject] = "sub-1"
                it[userId] = "u1"
                it[email] = "u1@example.com"
                it[createdAt] = 100L
            }
            assertEquals(1L, OauthIdentities.selectAll().count())

            OidcExchangeCodes.insert {
                it[codeHash] = "e".repeat(64)
                it[userId] = "u1"
                it[createdAt] = 100L
                it[expiresAt] = 160_000L
            }
            assertEquals(1L, OidcExchangeCodes.selectAll().count())
        }

        // oidc_login_states PK (state_hash)
        assertFailsWith<ExposedSQLException> {
            transaction {
                OidcLoginStates.insert {
                    it[stateHash] = "a".repeat(64)
                    it[codeVerifierEnc] = "enc-2"
                    it[nonceHash] = "c".repeat(64)
                    it[mode] = "login"
                    it[linkUserId] = null
                    it[redirectTo] = null
                    it[createdAt] = 101L
                    it[expiresAt] = 201L
                }
            }
        }

        // oauth_identities PK (provider, subject)
        assertFailsWith<ExposedSQLException> {
            transaction {
                OauthIdentities.insert {
                    it[provider] = "authentik"
                    it[subject] = "sub-1"
                    it[userId] = "u2"
                    it[email] = "u2@example.com"
                    it[createdAt] = 101L
                }
            }
        }

        // oauth_identities UNIQUE (provider, user_id)
        assertFailsWith<ExposedSQLException> {
            transaction {
                OauthIdentities.insert {
                    it[provider] = "authentik"
                    it[subject] = "sub-2"
                    it[userId] = "u1"
                    it[email] = "u1@example.com"
                    it[createdAt] = 102L
                }
            }
        }

        // oidc_exchange_codes PK (code_hash)
        assertFailsWith<ExposedSQLException> {
            transaction {
                OidcExchangeCodes.insert {
                    it[codeHash] = "e".repeat(64)
                    it[userId] = "u2"
                    it[createdAt] = 101L
                    it[expiresAt] = 160_001L
                }
            }
        }
    }

    private fun connectDatabase(postgresMode: Boolean) {
        val mode = if (postgresMode) ";MODE=PostgreSQL" else ""
        Database.connect(
            "jdbc:h2:mem:oidc_tables_migration_${counter.incrementAndGet()}$mode;DB_CLOSE_DELAY=-1",
            driver = "org.h2.Driver",
            user = "sa",
            password = "",
        )
    }

    private fun tableExists(tableName: String): Boolean =
        TransactionManager.current().exec(
            "SELECT 1 FROM information_schema.tables WHERE LOWER(table_name) = '$tableName'",
        ) { result -> result.next() } == true

    private fun indexExists(tableName: String, indexName: String): Boolean =
        TransactionManager.current().exec(
            "SELECT 1 FROM information_schema.indexes " +
                "WHERE LOWER(table_name) = '$tableName' AND LOWER(index_name) = '$indexName'",
        ) { result -> result.next() } == true

    companion object {
        private val counter = AtomicInteger()
    }
}
