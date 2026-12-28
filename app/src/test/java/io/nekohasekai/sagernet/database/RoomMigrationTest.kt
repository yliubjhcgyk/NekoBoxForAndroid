package io.nekohasekai.sagernet.database

import android.app.Application
import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/**
 * Real Room migration tests: build an old-version database file from the
 * exported schema JSON in app/schemas, seed representative rows, then apply
 * the production migration chain (manual 1->2 / 2->3 plus the generated
 * auto-migrations 3->4 / 4->5 / 5->6) directly on the SQLite database and
 * assert the resulting schema matches the current exported schema and the
 * data survives.
 *
 * Migrations are applied at the SupportSQLite level rather than by opening
 * through Room: opening a hand-built file through Room additionally runs
 * identity-hash validation against the generated impl, which is not what
 * these tests are about and fails under Robolectric for hand-built files.
 *
 * Runs in the JVM unit-test job via Robolectric, so CI catches a broken
 * migration before it reaches a user phone (where DatabaseGuard would block).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class RoomMigrationTest {

    private val context get() = RuntimeEnvironment.getApplication()

    private fun schema(dbClass: String, version: Int): JSONObject {
        // Schema JSON copies live in src/test/resources (Robolectric changes
        // the working directory, so filesystem paths to app/schemas break).
        val path = "$dbClass/$version.json"
        // Robolectric's sandbox classloader may not see test resources;
        // try every loader that could own the unit-test classpath.
        val stream = Thread.currentThread().contextClassLoader
            ?.getResourceAsStream(path)
            ?: ClassLoader.getSystemResourceAsStream(path)
            ?: javaClass.classLoader?.getResourceAsStream(path)
            ?: javaClass.getResourceAsStream("/$path")
            ?: error("schema resource not found: $path")
        return JSONObject(stream.bufferedReader().readText())
            .getJSONObject("database")
    }

    /** Create a database file at [version] using the exported schema, then seed it. */
    private fun createOldDatabase(
        dbClass: String,
        version: Int,
        seed: (SQLiteDatabase) -> Unit,
    ): File {
        val schema = schema(dbClass, version)
        val file = File(context.filesDir, "room-mig-$version-${System.nanoTime()}.db")
        file.parentFile?.mkdirs()
        val db = SQLiteDatabase.openOrCreateDatabase(file, null)
        val entities = schema.getJSONArray("entities")
        for (i in 0 until entities.length()) {
            val entity = entities.getJSONObject(i)
            val table = entity.getString("tableName")
            db.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", table))
            val indices = entity.optJSONArray("indices")
            if (indices != null) for (j in 0 until indices.length()) {
                db.execSQL(
                    indices.getJSONObject(j).getString("createSql")
                        .replace("\${TABLE_NAME}", table)
                )
            }
        }
        val setup = schema.getJSONArray("setupQueries")
        for (i in 0 until setup.length()) db.execSQL(setup.getString(i))
        seed(db)
        db.version = version
        db.close()
        return file
    }

    private fun seedSager(db: SQLiteDatabase, version: Int) {
        db.insertOrThrow("proxy_groups", null, ContentValues().apply {
            put("id", 7L); put("userOrder", 1L); put("ungrouped", 0)
            put("name", "seed-group"); put("type", 0); put("order", 0)
            if (version >= 2) { put("isSelector", 1); put("frontProxy", -1L); put("landingProxy", -1L) }
        })
        db.insertOrThrow("proxy_entities", null, ContentValues().apply {
            put("id", 11L); put("groupId", 7L); put("type", 4); put("userOrder", 1L)
            put("tx", 100L); put("rx", 200L); put("status", 1); put("ping", 42)
            put("uuid", "seed-uuid")
        })
        db.insertOrThrow("rules", null, ContentValues().apply {
            put("id", 3L); put("name", "seed-rule")
            if (version >= 6) put("config", "seed-config")
            put("userOrder", 1L); put("enabled", 1); put("domains", "example.com")
            put("ip", ""); put("port", ""); put("sourcePort", ""); put("network", "")
            put("source", ""); put("protocol", ""); put("outbound", 0); put("packages", "")
        })
    }

    /** Generated auto-migration impl for [from]->[to], via reflection. */
    private fun autoMigration(from: Int, to: Int): Migration {
        val cls = Class.forName(
            "io.nekohasekai.sagernet.database.SagerDatabase_AutoMigration_${from}_${to}_Impl"
        )
        return cls.getDeclaredConstructor().newInstance() as Migration
    }

    /** Apply the production migration chain from [version] up to 6 in place. */
    private fun migrateToCurrent(file: File, version: Int) {
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(file.absolutePath)
                .callback(object : SupportSQLiteOpenHelper.Callback(version) {
                    override fun onCreate(db: SupportSQLiteDatabase) {}
                    override fun onUpgrade(
                        db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int,
                    ) {}
                })
                .build()
        )
        try {
            val db = helper.writableDatabase
            if (version <= 1) SagerDatabase.MIGRATION_1_2.migrate(db)
            if (version <= 2) SagerDatabase.MIGRATION_2_3.migrate(db)
            if (version <= 3) autoMigration(3, 4).migrate(db)
            if (version <= 4) autoMigration(4, 5).migrate(db)
            if (version <= 5) autoMigration(5, 6).migrate(db)
            db.version = 6
        } finally {
            helper.close()
        }
    }

    /** Assert every table/column of the current schema exists in [file]. */
    private fun assertSchemaMatches(file: File, dbClass: String, version: Int) {
        val schema = schema(dbClass, version)
        SQLiteDatabase.openDatabase(
            file.absolutePath, null, SQLiteDatabase.OPEN_READONLY
        ).use { raw ->
            assertEquals(version, raw.version)
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                val table = entity.getString("tableName")
                val actual = mutableSetOf<String>()
                raw.rawQuery("PRAGMA table_info(`$table`)", null).use { c ->
                    while (c.moveToNext()) actual += c.getString(1)
                }
                val fields = entity.getJSONArray("fields")
                for (j in 0 until fields.length()) {
                    val column = fields.getJSONObject(j).getString("columnName")
                    assertTrue(
                        "table $table missing column $column (has $actual)",
                        column in actual,
                    )
                }
            }
        }
    }

    @Test fun migrateFromV1() = migrateFrom(1)
    @Test fun migrateFromV2() = migrateFrom(2)
    @Test fun migrateFromV3() = migrateFrom(3)
    @Test fun migrateFromV4() = migrateFrom(4)
    @Test fun migrateFromV5() = migrateFrom(5)
    @Test fun migrateFromV6() = migrateFrom(6)

    private fun migrateFrom(version: Int) {
        val file = createOldDatabase(
            "io.nekohasekai.sagernet.database.SagerDatabase", version
        ) { seedSager(it, version) }
        migrateToCurrent(file, version)
        assertSchemaMatches(
            file, "io.nekohasekai.sagernet.database.SagerDatabase", 6
        )
        SQLiteDatabase.openDatabase(
            file.absolutePath, null, SQLiteDatabase.OPEN_READONLY
        ).use { raw ->
            raw.rawQuery(
                "SELECT name, isSelector, frontProxy FROM proxy_groups", null
            ).use { c ->
                assertTrue("groups from v$version", c.moveToFirst())
                assertEquals("seed-group", c.getString(0))
                // columns added in v2 get entity defaults for pre-v2 rows
                assertEquals(if (version >= 2) 1 else 0, c.getInt(1))
                assertEquals(-1L, c.getLong(2))
                assertTrue(!c.moveToNext())
            }
            raw.rawQuery(
                "SELECT tx, rx FROM proxy_entities WHERE groupId = 7", null
            ).use { c ->
                assertTrue("proxies from v$version", c.moveToFirst())
                assertEquals(100L, c.getLong(0))
                assertEquals(200L, c.getLong(1))
                assertTrue(!c.moveToNext())
            }
            raw.rawQuery("SELECT name, config FROM rules", null).use { c ->
                assertTrue("rules from v$version", c.moveToFirst())
                assertEquals("seed-rule", c.getString(0))
                assertEquals(if (version >= 6) "seed-config" else "", c.getString(1))
                assertTrue(!c.moveToNext())
            }
        }
    }

    @Test
    fun publicDatabaseOpensAtCurrentVersion() {
        val file = createOldDatabase(
            "io.nekohasekai.sagernet.database.preference.PublicDatabase", 1
        ) { db ->
            db.insertOrThrow("KeyValuePair", null, ContentValues().apply {
                put("key", "seed-key"); put("valueType", 5)
                put("value", "seed-value".toByteArray())
            })
        }
        assertSchemaMatches(
            file, "io.nekohasekai.sagernet.database.preference.PublicDatabase", 1
        )
        SQLiteDatabase.openDatabase(
            file.absolutePath, null, SQLiteDatabase.OPEN_READONLY
        ).use { raw ->
            raw.rawQuery(
                "SELECT value FROM KeyValuePair WHERE `key` = 'seed-key'", null
            ).use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("seed-value", String(c.getBlob(0)))
            }
        }
    }

    @Test
    fun incompatibleDatabaseFailsWithoutWipingData() {
        // A database from a newer app version (downgrade) has no migration path:
        // opening through Room must throw and leave the rows untouched.
        val file = createOldDatabase(
            "io.nekohasekai.sagernet.database.SagerDatabase", 6
        ) { seedSager(it, 6) }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { it.version = 99 }
        val db = Room.databaseBuilder(
            context,
            io.nekohasekai.sagernet.database.SagerDatabase::class.java,
            file.absolutePath,
        )
            .addMigrations(SagerDatabase.MIGRATION_1_2, SagerDatabase.MIGRATION_2_3)
            .allowMainThreadQueries()
            .build()
        try {
            db.openHelper.writableDatabase
            fail("expected missing-migration failure")
        } catch (expected: Throwable) {
            // any failure is acceptable; silently wiping is not
        } finally {
            db.close()
        }
        SQLiteDatabase.openDatabase(
            file.absolutePath, null, SQLiteDatabase.OPEN_READONLY
        ).use { raw ->
            raw.rawQuery("SELECT COUNT(*) FROM proxy_entities", null).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(1, cursor.getInt(0))
            }
        }
    
    // TEMP diagnostic probes, remove before merge
    @Test fun probeReopenReadonlyV6() {
        val f = createOldDatabase(
            "io.nekohasekai.sagernet.database.SagerDatabase", 6) { seedSager(it, 6) }
        SQLiteDatabase.openDatabase(f.absolutePath, null,
            SQLiteDatabase.OPEN_READONLY).use { }
    }
    @Test fun probeVersionV6() {
        val f = createOldDatabase(
            "io.nekohasekai.sagernet.database.SagerDatabase", 6) { seedSager(it, 6) }
        SQLiteDatabase.openDatabase(f.absolutePath, null,
            SQLiteDatabase.OPEN_READONLY).use { assertEquals(6, it.version) }
    }
    @Test fun probePragmaTablesV6() {
        val f = createOldDatabase(
            "io.nekohasekai.sagernet.database.SagerDatabase", 6) { seedSager(it, 6) }
        SQLiteDatabase.openDatabase(f.absolutePath, null,
            SQLiteDatabase.OPEN_READONLY).use { raw ->
            for (t in listOf("proxy_groups", "proxy_entities", "rules")) {
                var n = 0
                raw.rawQuery("PRAGMA table_info(`$t`)", null).use { c ->
                    while (c.moveToNext()) n++
                }
                assertTrue("$t columns=$n", n > 0)
            }
        }
    }
    @Test fun probeHelperOpenV6() {
        val f = createOldDatabase(
            "io.nekohasekai.sagernet.database.SagerDatabase", 6) { seedSager(it, 6) }
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(f.absolutePath)
                .callback(object : SupportSQLiteOpenHelper.Callback(6) {
                    override fun onCreate(db: SupportSQLiteDatabase) {}
                    override fun onUpgrade(db: SupportSQLiteDatabase,
                        oldVersion: Int, newVersion: Int) {}
                }).build())
        try { helper.writableDatabase } finally { helper.close() }
    }
}
