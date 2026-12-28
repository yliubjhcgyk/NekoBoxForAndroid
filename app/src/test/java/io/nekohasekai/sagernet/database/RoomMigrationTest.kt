package io.nekohasekai.sagernet.database

import android.app.Application
import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.platform.app.InstrumentationRegistry
import io.nekohasekai.sagernet.database.preference.PublicDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory

/**
 * Real Room migration tests via MigrationTestHelper: create a database at
 * each historical SagerDatabase version from the exported schema JSON in
 * app/schemas (wired as test assets), seed representative rows, migrate to
 * the current version with the production migration set (auto-migrations
 * from the @Database annotation plus manual 1->2 / 2->3), validate the
 * resulting schema against the exported JSON, and assert data survives.
 *
 * Runs in the JVM unit-test job via Robolectric, so CI catches a broken
 * migration before it reaches a user phone (where DatabaseGuard would block).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class RoomMigrationTest {

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        SagerDatabase::class.java,
        emptyList(),
        FrameworkSQLiteOpenHelperFactory(),
    )

    @get:Rule
    val publicHelper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        PublicDatabase::class.java,
        emptyList(),
        FrameworkSQLiteOpenHelperFactory(),
    )

    private fun seedSager(db: SupportSQLiteDatabase, version: Int) {
        db.insert("proxy_groups", SQLiteDatabase.CONFLICT_FAIL, ContentValues().apply {
            put("id", 7L); put("userOrder", 1L); put("ungrouped", 0)
            put("name", "seed-group"); put("type", 0); put("order", 0)
            if (version >= 2) { put("isSelector", 1); put("frontProxy", -1L); put("landingProxy", -1L) }
        })
        db.insert("proxy_entities", SQLiteDatabase.CONFLICT_FAIL, ContentValues().apply {
            put("id", 11L); put("groupId", 7L); put("type", 4); put("userOrder", 1L)
            put("tx", 100L); put("rx", 200L); put("status", 1); put("ping", 42)
            put("uuid", "seed-uuid")
        })
        db.insert("rules", SQLiteDatabase.CONFLICT_FAIL, ContentValues().apply {
            put("id", 3L); put("name", "seed-rule")
            if (version >= 6) put("config", "seed-config")
            put("userOrder", 1L); put("enabled", 1); put("domains", "example.com")
            put("ip", ""); put("port", ""); put("sourcePort", ""); put("network", "")
            put("source", ""); put("protocol", ""); put("outbound", 0); put("packages", "")
        })
    }

    @Test fun migrateFromV1() = migrateFrom(1)
    @Test fun migrateFromV2() = migrateFrom(2)
    @Test fun migrateFromV3() = migrateFrom(3)
    @Test fun migrateFromV4() = migrateFrom(4)
    @Test fun migrateFromV5() = migrateFrom(5)
    @Test fun migrateFromV6() = migrateFrom(6)

    private fun migrateFrom(version: Int) {
        val name = "migration-test-v$version"
        helper.createDatabase(name, version).apply {
            seedSager(this, version)
            close()
        }
        val db = helper.runMigrationsAndValidate(
            name, 6, true,
            SagerDatabase.MIGRATION_1_2, SagerDatabase.MIGRATION_2_3,
        )
        assertEquals("db version from v$version", 6, db.version)
        db.query("SELECT name, isSelector, frontProxy FROM proxy_groups").use { c ->
            assertTrue("groups from v$version", c.moveToFirst())
            assertEquals("seed-group", c.getString(0))
            // columns added in v2 get entity defaults for pre-v2 rows
            assertEquals(if (version >= 2) 1 else 0, c.getInt(1))
            assertEquals(-1L, c.getLong(2))
            assertTrue(!c.moveToNext())
        }
        db.query("SELECT tx, rx FROM proxy_entities WHERE groupId = 7").use { c ->
            assertTrue("proxies from v$version", c.moveToFirst())
            assertEquals(100L, c.getLong(0))
            assertEquals(200L, c.getLong(1))
            assertTrue(!c.moveToNext())
        }
        db.query("SELECT name, config FROM rules").use { c ->
            assertTrue("rules from v$version", c.moveToFirst())
            assertEquals("seed-rule", c.getString(0))
            assertEquals(if (version >= 6) "seed-config" else "", c.getString(1))
            assertTrue(!c.moveToNext())
        }
        db.close()
    }

    @Test
    fun publicDatabaseOpensAtCurrentVersion() {
        val name = "migration-test-public"
        publicHelper.createDatabase(name, 1).apply {
            insert("KeyValuePair", SQLiteDatabase.CONFLICT_FAIL, ContentValues().apply {
                put("key", "seed-key"); put("valueType", 5); put("value", "seed-value".toByteArray())
            })
            close()
        }
        val db = publicHelper.runMigrationsAndValidate(name, 1, true)
        assertEquals(1, db.version)
        db.query("SELECT value FROM KeyValuePair WHERE `key` = 'seed-key'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("seed-value", String(c.getBlob(0)))
        }
        db.close()
    }

    @Test
    fun incompatibleDatabaseFailsWithoutWipingData() {
        // A database from a newer app version (downgrade) has no migration path:
        // opening through Room must throw and leave the rows untouched.
        val name = "migration-test-downgrade"
        helper.createDatabase(name, 6).apply {
            seedSager(this, 6)
            execSQL("PRAGMA user_version = 99")
            close()
        }
        val context = RuntimeEnvironment.getApplication()
        val file = context.getDatabasePath(name)
        val db = Room.databaseBuilder(context, SagerDatabase::class.java, name)
            .addMigrations(SagerDatabase.MIGRATION_1_2, SagerDatabase.MIGRATION_2_3)
            .allowMainThreadQueries()
            .build()
        try {
            db.openHelper.writableDatabase
            fail("expected missing-migration failure")
        } catch (expected: IllegalStateException) {
            // expected
        } finally {
            db.close()
        }
        SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READONLY).use { raw ->
            raw.rawQuery("SELECT COUNT(*) FROM proxy_entities", null).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(1, cursor.getInt(0))
            }
        }
    }
}
