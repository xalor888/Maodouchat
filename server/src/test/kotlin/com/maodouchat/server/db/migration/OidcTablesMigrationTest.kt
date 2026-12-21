package com.maodouchat.server.db.migration

import com.maodouchat.server.db.OauthIdentities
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

/** v15：既有库补 oidc_login_states 与 oauth_identities 表、索引与约束；H2/PG SQL 兼容且幂等。 */
class OidcTablesMigrationTest {

    @Test
    fun `an existing v14 database gains oidc tables indexes and constraints from v15`() {
        connectDatabase(postgresMode = false)
        val upToV14 = DatabaseMigrations.all.takeWhile { it.version <= 14 }
        assertEquals((1..14).toList(), MigrationRunner(upToV14).run())
        transaction {
            TransactionManager.current().exec("DROP TABLE IF EXISTS oidc_login_states")
            TransactionManager.current().exec("DROP TABLE IF EXISTS oauth_identities")
        }
        assertEquals(listOf(15), runDatabaseMigrations(), "既有 v14 库应补跑 v15")
        assertEquals(emptyList(), runDatabaseMigrations(), "v15 迁移必须幂等")
        verifyTablesAndConstraints()
    }

    @Test
    fun `v15 migration SQL is idempotent in PostgreSQL compatibility mode`() {
        connectDatabase(postgresMode = true)
        val upToV14 = DatabaseMigrations.all.takeWhile { it.version <= 14 }
        assertEquals((1..14).toList(), MigrationRunner(upToV14).run())
        transaction {
            TransactionManager.current().exec("DROP TABLE IF EXISTS oidc_login_states")
            TransactionManager.current().exec("DROP TABLE IF EXISTS oauth_identities")
        }
        assertEquals(listOf(15), runDatabaseMigrations())
        transaction {
            DatabaseMigrations.all.first { it.version == 15 }.apply()
        }
        verifyTablesAndConstraints()
    }

    @Test
    fun `a fresh database reaches v15 with oidc tables present`() {
        connectDatabase(postgresMode = false)
        assertEquals((1..15).toList(), runDatabaseMigrations())
        assertEquals(15, expectedMigrationVersion())
        assertEquals(15, appliedMigrationVersion())
        transaction {
            assertTrue(tableExists("oidc_login_states"))
            assertTrue(tableExists("oauth_identities"))
            assertTrue(indexExists("oidc_login_states", "idx_oidc_login_states_expires_at"))
            assertTrue(indexExists("oauth_identities", "idx_oauth_identities_user_id"))
        }
    }

    private fun verifyTablesAndConstraints() {
        transaction {
            assertTrue(tableExists("oidc_login_states"))
            assertTrue(tableExists("oauth_identities"))
            assertTrue(indexExists("oidc_login_states", "idx_oidc_login_states_expires_at"))
            assertTrue(indexExists("oauth_identities", "idx_oauth_identities_user_id"))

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
