package io.nekohasekai.sagernet.database

import android.app.Application
import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import io.nekohasekai.sagernet.database.preference.PublicDatabase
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
import java.nio.file.Files

/**
 * Real Room migration tests: build an old-version database file from the
 * exported schema JSON in app/schemas, seed representative rows, then open it
 * through Room exactly like production (same auto-migrations plus the manual
 * 1->2 / 2->3 migrations) and assert the data survives at the current version.
 *
 * Runs in the JVM unit-test job via Robolectric, so CI catches a broken
 * migration before it reaches a user phone (where DatabaseGuard would block).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class RoomMigrationTest {

    private val context get() = RuntimeEnvironment.getApplication()

    private fun schemaFile(dbClass: String, version: Int): File {
        val rel = "schemas/$dbClass/$version.json"
        var dir: File? = File(".").absoluteFile
        while (dir != null) {
            for (candidate in listOf(File(dir, rel), File(dir, "app/$rel"))) {
                if (candidate.isFile) return candidate
            }
            dir = dir.parentFile
        }
        error("schema file not found: $rel (cwd=${File(".").absolutePath})")
    }

    /** Create a database file at [version] using the exported schema, then seed it. */
    private fun createOldDatabase(dbClass: String, version: Int, seed: (SQLiteDatabase) -> Unit): File {
        val schema = JSONObject(schemaFile(dbClass, version).readText()).getJSONObject("database")
        val file = File(Files.createTempDirectory("room-mig").toFile(), "test.db")
        val db = SQLiteDatabase.openOrCreateDatabase(file, null)
        val entities = schema.getJSONArray("entities")
        for (i in 0 until entities.length()) {
            val entity = entities.getJSONObject(i)
            val table = entity.getString("tableName")
            db.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", table))
            val indices = entity.optJSONArray("indices")
            if (indices != null) for (j in 0 until indices.length()) {
                db.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table))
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
        val group = ContentValues().apply {
            put("id", 7L); put("userOrder", 1L); put("ungrouped", 0)
            put("name", "seed-group"); put("type", 0); put("order", 0)
            if (version >= 2) { put("isSelector", 1); put("frontProxy", -1L); put("landingProxy", -1L) }
        }
        db.insertOrThrow("proxy_groups", null, group)
        val entity = ContentValues().apply {
            put("id", 11L); put("groupId", 7L); put("type", 4); put("userOrder", 1L)
            put("tx", 100L); put("rx", 200L); put("status", 1); put("ping", 42)
            put("uuid", "seed-uuid")
        }
        db.insertOrThrow("proxy_entities", null, entity)
        val rule = ContentValues().apply {
            put("id", 3L); put("name", "seed-rule")
            if (version >= 6) put("config", "seed-config")
            put("userOrder", 1L); put("enabled", 1); put("domains", "example.com")
            put("ip", ""); put("port", ""); put("sourcePort", ""); put("network", "")
            put("source", ""); put("protocol", ""); put("outbound", 0); put("packages", "")
        }
        db.insertOrThrow("rules", null, rule)
    }

    private fun openSager(file: File): SagerDatabase =
        Room.databaseBuilder(context, SagerDatabase::class.java, file.absolutePath)
            .addMigrations(SagerDatabase.MIGRATION_1_2, SagerDatabase.MIGRATION_2_3)
            .allowMainThreadQueries()
            .build()

    @Test fun stageContext() { assertTrue(context.packageName.isNotEmpty()) }
    @Test fun stageSchemaFile() {
        assertTrue(schemaFile("io.nekohasekai.sagernet.database.SagerDatabase", 6).isFile)
    }
    @Test fun stageCreateOld() {
        val f = createOldDatabase("io.nekohasekai.sagernet.database.SagerDatabase", 6) { seedSager(it, 6) }
        assertTrue(f.length() > 0)
    }
    @Test fun stageOpenInMemory() {
        val db = Room.inMemoryDatabaseBuilder(context, SagerDatabase::class.java)
            .allowMainThreadQueries().build()
        try { assertEquals(6, db.openHelper.writableDatabase.version) } finally { db.close() }
    }

    @Test fun migrateFromV1() = migrateFrom(1)
    @Test fun migrateFromV2() = migrateFrom(2)
    @Test fun migrateFromV3() = migrateFrom(3)
    @Test fun migrateFromV4() = migrateFrom(4)
    @Test fun migrateFromV5() = migrateFrom(5)
    @Test fun migrateFromV6() = migrateFrom(6)

    private fun migrateFrom(version: Int) {
        run {
            val file = createOldDatabase(
                "io.nekohasekai.sagernet.database.SagerDatabase", version
            ) { seedSager(it, version) }
            val db = openSager(file)
            try {
                val sqlite = db.openHelper.writableDatabase
                assertEquals("db version from v$version", 6, sqlite.version)
                val groups = db.groupDao().allGroups()
                assertEquals("groups from v$version", 1, groups.size)
                assertEquals("seed-group", groups[0].name)
                // columns added in v2 get entity defaults for pre-v2 rows
                assertEquals(version >= 2, groups[0].isSelector)
                assertEquals(-1L, groups[0].frontProxy)
                val proxies = db.proxyDao().getByGroup(7L)
                assertEquals("proxies from v$version", 1, proxies.size)
                assertEquals(100L, proxies[0].tx)
                assertEquals(200L, proxies[0].rx)
                val rules = db.rulesDao().allRules()
                assertEquals("rules from v$version", 1, rules.size)
                assertEquals("seed-rule", rules[0].name)
                assertEquals(if (version >= 6) "seed-config" else "", rules[0].config)
            } finally {
                db.close()
            }
        }
    }

    @Test
    fun publicDatabaseOpensAtCurrentVersion() {
        val file = createOldDatabase(
            "io.nekohasekai.sagernet.database.preference.PublicDatabase", 1
        ) { db ->
            db.insertOrThrow("KeyValuePair", null, ContentValues().apply {
                put("key", "seed-key"); put("valueType", 5); put("value", "seed-value".toByteArray())
            })
        }
        val db = Room.databaseBuilder(context, PublicDatabase::class.java, file.absolutePath)
            .allowMainThreadQueries().build()
        try {
            assertEquals(1, db.openHelper.writableDatabase.version)
            assertEquals("seed-value", db.keyValuePairDao()["seed-key"]?.string)
        } finally {
            db.close()
        }
    }

    @Test
    fun incompatibleDatabaseFailsWithoutWipingData() {
        // A database from a newer app version (downgrade) has no migration path:
        // opening must throw and leave the rows untouched, never silently wipe.
        val file = createOldDatabase(
            "io.nekohasekai.sagernet.database.SagerDatabase", 6
        ) { seedSager(it, 6) }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { it.version = 99 }
        val db = openSager(file)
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
