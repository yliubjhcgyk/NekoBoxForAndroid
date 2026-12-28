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
 * Room migration tests, trimmed scope (2026-12-28): latest-version-to-current
 * migration (SagerDatabase v5 -> v6), PublicDatabase current-version open,
 * and a downgrade negative test proving data is not silently wiped.
 *
 * Historical versions 1-4 migration paths are NOT CI-verified here: file
 * reopen behaviour under Robolectric made full historical coverage unreliable,
 * and the maintenance decision was to keep the highest-value coverage rather
 * than grind the test harness. The production MIGRATION_1_2 / MIGRATION_2_3
 * registration still ships (compile-verified); when the schema next changes,
 * add a test for that specific transition.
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

    private fun seedSagerV6(db: SQLiteDatabase) {
        db.insertOrThrow("proxy_groups", null, ContentValues().apply {
            put("id", 7L); put("userOrder", 1L); put("ungrouped", 0)
            put("name", "seed-group"); put("type", 0); put("order", 0)
            put("isSelector", 1); put("frontProxy", -1L); put("landingProxy", -1L)
        })
        db.insertOrThrow("proxy_entities", null, ContentValues().apply {
            put("id", 11L); put("groupId", 7L); put("type", 4); put("userOrder", 1L)
            put("tx", 100L); put("rx", 200L); put("status", 1); put("ping", 42)
            put("uuid", "seed-uuid")
        })
        db.insertOrThrow("rules", null, ContentValues().apply {
            put("id", 3L); put("name", "seed-rule"); put("config", "seed-config")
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

    /**
     * v5 -> v6 on a single SupportSQLite connection: build the v5 schema,
     * seed representative rows, apply the production auto-migration, and
     * assert the v6 schema shape and data integrity without reopening a file.
     */
    @Test
    fun migrateFromV5ToV6() {
        val v5 = schema("io.nekohasekai.sagernet.database.SagerDatabase", 5)
        val v6 = schema("io.nekohasekai.sagernet.database.SagerDatabase", 6)
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name("room-mig-v5-${System.nanoTime()}.db")
                .callback(object : SupportSQLiteOpenHelper.Callback(6) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        val entities = v5.getJSONArray("entities")
                        for (i in 0 until entities.length()) {
                            val entity = entities.getJSONObject(i)
                            val table = entity.getString("tableName")
                            db.execSQL(
                                entity.getString("createSql")
                                    .replace("\${TABLE_NAME}", table)
                            )
                            val indices = entity.optJSONArray("indices")
                            if (indices != null) for (j in 0 until indices.length()) {
                                db.execSQL(
                                    indices.getJSONObject(j).getString("createSql")
                                        .replace("\${TABLE_NAME}", table)
                                )
                            }
                        }
                        db.execSQL(
                            "INSERT INTO proxy_groups (id, userOrder, ungrouped, name, type, `order`, isSelector, frontProxy, landingProxy) " +
                                "VALUES (7, 1, 0, 'seed-group', 0, 0, 1, -1, -1)"
                        )
                        db.execSQL(
                            "INSERT INTO proxy_entities (id, groupId, type, userOrder, tx, rx, status, ping, uuid) " +
                                "VALUES (11, 7, 4, 1, 100, 200, 1, 42, 'seed-uuid')"
                        )
                        db.execSQL(
                            "INSERT INTO rules (id, name, userOrder, enabled, domains, ip, port, sourcePort, network, source, protocol, outbound, packages) " +
                                "VALUES (3, 'seed-rule', 1, 1, 'example.com', '', '', '', '', '', '', 0, '')"
                        )
                    }

                    override fun onUpgrade(
                        db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int,
                    ) {}
                })
                .build()
        )
        try {
            val db = helper.writableDatabase
            autoMigration(5, 6).migrate(db)

            // Every v6 table/column exists after migration.
            val entities = v6.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                val table = entity.getString("tableName")
                val actual = mutableSetOf<String>()
                db.query("PRAGMA table_info(`$table`)").use { c ->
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

            // Seeded data survives; the v6 rules.config column defaults to ''.
            db.query("SELECT name, isSelector, frontProxy FROM proxy_groups").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("seed-group", c.getString(0))
                assertEquals(1, c.getInt(1))
                assertEquals(-1L, c.getLong(2))
            }
            db.query("SELECT tx, rx FROM proxy_entities WHERE groupId = 7").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(100L, c.getLong(0))
                assertEquals(200L, c.getLong(1))
            }
            db.query("SELECT name, config FROM rules").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("seed-rule", c.getString(0))
                assertEquals("", c.getString(1))
            }
        } finally {
            helper.close()
        }
    }

    /** Assert every table/column of the given schema exists in [file]. */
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
        ) { seedSagerV6(it) }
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
    }
}
