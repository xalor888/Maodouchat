package com.maodouchat.data.local

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** v42→v43：会话列表需要的 `updatedAt` 与用户重命名列。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AgentSessionMigrationTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val dbName = "agent-session-migration.db"

    @After
    fun tearDown() {
        File(context.getDatabasePath(dbName).absolutePath).delete()
    }

    private fun openV42(): SupportSQLiteDatabase {
        val callback = object : SupportSQLiteOpenHelper.Callback(42) {
            override fun onCreate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS agent_sessions (
                        ownerUserId TEXT NOT NULL,
                        id TEXT NOT NULL,
                        title TEXT NOT NULL,
                        createdAt INTEGER NOT NULL,
                        messagesJson TEXT NOT NULL,
                        sortOrder INTEGER NOT NULL,
                        PRIMARY KEY(ownerUserId, id)
                    )
                    """.trimIndent()
                )
            }

            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        }
        return FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(callback)
                .build()
        ).writableDatabase
    }

    private fun columns(db: SupportSQLiteDatabase): Set<String> =
        db.query("PRAGMA table_info(agent_sessions)").use { cursor ->
            buildSet {
                while (cursor.moveToNext()) add(cursor.getString(cursor.getColumnIndexOrThrow("name")))
            }
        }

    @Test
    fun `migration adds updatedAt and titleOverride and backfills updatedAt`() {
        val db = openV42()
        try {
            db.execSQL(
                "INSERT INTO agent_sessions (ownerUserId, id, title, createdAt, messagesJson, sortOrder) " +
                    "VALUES ('u1', 's1', 't', 1234, '[]', 0)"
            )

            DatabaseMigrationsRecent.MIGRATION_42_43.migrate(db)

            assertEquals(
                setOf("ownerUserId", "id", "title", "createdAt", "messagesJson", "sortOrder", "updatedAt", "titleOverride"),
                columns(db)
            )
            db.query("SELECT updatedAt, titleOverride FROM agent_sessions WHERE id = 's1'").use { cursor ->
                cursor.moveToFirst()
                assertEquals(1234L, cursor.getLong(0))
                assertEquals("", cursor.getString(1))
            }
        } finally {
            db.close()
        }
    }
}
