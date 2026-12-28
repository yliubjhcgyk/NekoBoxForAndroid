package io.nekohasekai.sagernet.database

import android.app.Application
import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class StageContextTest {
    @Test fun contextAvailable() {
        assertTrue(RuntimeEnvironment.getApplication().packageName.isNotEmpty())
    }
}

class StageSchemaFileTest {
    @Test fun schemaFileExists() {
        val rel = "schemas/io.nekohasekai.sagernet.database.SagerDatabase/6.json"
        var dir: File? = File(".").absoluteFile
        var found = false
        while (dir != null && !found) {
            found = File(dir, rel).isFile || File(dir, "app/$rel").isFile
            dir = dir.parentFile
        }
        assertTrue("cwd=" + File(".").absolutePath, found)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class StageInMemoryTest {
    @Test fun openInMemory() {
        val db = Room.inMemoryDatabaseBuilder(
            RuntimeEnvironment.getApplication(), SagerDatabase::class.java
        ).allowMainThreadQueries().build()
        try { assertEquals(6, db.openHelper.writableDatabase.version) } finally { db.close() }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class StageFileProbesTest {
    private val context get() = RuntimeEnvironment.getApplication()

    @Test fun probeFreshFileTempDir() {
        val file = File(Files.createTempDirectory("probe").toFile(), "fresh.db")
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL("CREATE TABLE t (id INTEGER)")
            db.insertOrThrow("t", null, ContentValues().apply { put("id", 1) })
            db.version = 6
        }
        SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            assertEquals(6, db.version)
        }
    }

    @Test fun probeFreshFileFilesDir() {
        val file = File(context.filesDir, "probe-fresh.db")
        file.delete()
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL("CREATE TABLE t (id INTEGER)")
            db.version = 6
        }
        assertTrue(file.isFile)
    }

    @Test fun probeRoomFreshFileAbsolutePath() {
        val file = File(context.filesDir, "probe-room.db")
        file.delete()
        val db = Room.databaseBuilder(context, SagerDatabase::class.java, file.absolutePath)
            .allowMainThreadQueries().build()
        try { assertEquals(6, db.openHelper.writableDatabase.version) } finally { db.close() }
    }

    @Test fun probeRoomFreshFileNameOnly() {
        context.deleteDatabase("probe-room-name.db")
        val db = Room.databaseBuilder(context, SagerDatabase::class.java, "probe-room-name.db")
            .allowMainThreadQueries().build()
        try { assertEquals(6, db.openHelper.writableDatabase.version) } finally { db.close() }
    }

    @Test fun probeCreateOldV6Only() {
        val rel = "schemas/io.nekohasekai.sagernet.database.SagerDatabase/6.json"
        var dir: File? = File(".").absoluteFile
        var schemaFile: File? = null
        while (dir != null && schemaFile == null) {
            for (c in listOf(File(dir, rel), File(dir, "app/$rel"))) if (c.isFile) schemaFile = c
            dir = dir.parentFile
        }
        val schema = JSONObject(schemaFile!!.readText()).getJSONObject("database")
        val file = File(context.filesDir, "probe-old6.db")
        file.delete()
        val db = SQLiteDatabase.openOrCreateDatabase(file, null)
        val entities = schema.getJSONArray("entities")
        for (i in 0 until entities.length()) {
            val e = entities.getJSONObject(i)
            val table = e.getString("tableName")
            db.execSQL(e.getString("createSql").replace("\${TABLE_NAME}", table))
            val indices = e.optJSONArray("indices")
            if (indices != null) for (j in 0 until indices.length()) {
                db.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table))
            }
        }
        val setup = schema.getJSONArray("setupQueries")
        for (i in 0 until setup.length()) db.execSQL(setup.getString(i))
        db.version = 6
        db.close()
        assertTrue(file.isFile)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class StageOpenOldProbesTest {
    private val context get() = RuntimeEnvironment.getApplication()

    private fun createOld(version: Int, seed: Boolean, name: String): File {
        val rel = "schemas/io.nekohasekai.sagernet.database.SagerDatabase/$version.json"
        var dir: File? = File(".").absoluteFile
        var schemaFile: File? = null
        while (dir != null && schemaFile == null) {
            for (c in listOf(File(dir, rel), File(dir, "app/$rel"))) if (c.isFile) schemaFile = c
            dir = dir.parentFile
        }
        val schema = JSONObject(schemaFile!!.readText()).getJSONObject("database")
        val file = File(context.filesDir, name)
        file.delete()
        val db = SQLiteDatabase.openOrCreateDatabase(file, null)
        val entities = schema.getJSONArray("entities")
        for (i in 0 until entities.length()) {
            val e = entities.getJSONObject(i)
            val table = e.getString("tableName")
            db.execSQL(e.getString("createSql").replace("\${TABLE_NAME}", table))
            val indices = e.optJSONArray("indices")
            if (indices != null) for (j in 0 until indices.length()) {
                db.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table))
            }
        }
        val setup = schema.getJSONArray("setupQueries")
        for (i in 0 until setup.length()) db.execSQL(setup.getString(i))
        if (seed) {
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
        db.version = version
        db.close()
        return file
    }

    private fun openRoom(file: File): SagerDatabase =
        Room.databaseBuilder(context, SagerDatabase::class.java, file.absolutePath)
            .addMigrations(SagerDatabase.MIGRATION_1_2, SagerDatabase.MIGRATION_2_3)
            .allowMainThreadQueries().build()

    @Test fun probeOpenOldV6UnseededRoom() {
        val db = openRoom(createOld(6, false, "probe-open6.db"))
        try { assertEquals(6, db.openHelper.writableDatabase.version) } finally { db.close() }
    }

    @Test fun probeOpenOldV6SeededRoomOpenOnly() {
        val db = openRoom(createOld(6, true, "probe-open6s.db"))
        try { assertEquals(6, db.openHelper.writableDatabase.version) } finally { db.close() }
    }

    @Test fun probeSeededV6DaoGroups() {
        val db = openRoom(createOld(6, true, "probe-dao-g.db"))
        try { assertEquals(1, db.groupDao().allGroups().size) } finally { db.close() }
    }

    @Test fun probeSeededV6DaoProxies() {
        val db = openRoom(createOld(6, true, "probe-dao-p.db"))
        try { assertEquals(1, db.proxyDao().getByGroup(7L).size) } finally { db.close() }
    }

    @Test fun probeSeededV6DaoRules() {
        val db = openRoom(createOld(6, true, "probe-dao-r.db"))
        try { assertEquals(1, db.rulesDao().allRules().size) } finally { db.close() }
    }

    @Test fun probeOpenOldV5SeededRoomOpenOnly() {
        val db = openRoom(createOld(5, true, "probe-open5s.db"))
        try { assertEquals(6, db.openHelper.writableDatabase.version) } finally { db.close() }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class StageIdentityProbesTest {
    private val context get() = RuntimeEnvironment.getApplication()

    private fun createVariant(name: String, setupMode: Int): File {
        val rel = "schemas/io.nekohasekai.sagernet.database.SagerDatabase/6.json"
        var dir: File? = File(".").absoluteFile
        var schemaFile: File? = null
        while (dir != null && schemaFile == null) {
            for (c in listOf(File(dir, rel), File(dir, "app/$rel"))) if (c.isFile) schemaFile = c
            dir = dir.parentFile
        }
        val schema = JSONObject(schemaFile!!.readText()).getJSONObject("database")
        val file = File(context.filesDir, name)
        file.delete()
        val db = SQLiteDatabase.openOrCreateDatabase(file, null)
        val entities = schema.getJSONArray("entities")
        for (i in 0 until entities.length()) {
            val e = entities.getJSONObject(i)
            val table = e.getString("tableName")
            db.execSQL(e.getString("createSql").replace("\${TABLE_NAME}", table))
            val indices = e.optJSONArray("indices")
            if (indices != null) for (j in 0 until indices.length()) {
                db.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table))
            }
        }
        if (setupMode != 0) {
            val setup = schema.getJSONArray("setupQueries")
            for (i in 0 until setup.length()) db.execSQL(setup.getString(i))
        }
        if (setupMode == 2) db.execSQL("DELETE FROM room_master_table")
        if (setupMode == 3) db.execSQL("DROP TABLE IF EXISTS room_master_table")
        db.version = 6
        db.close()
        return file
    }

    private fun openRoom(file: File): SagerDatabase =
        Room.databaseBuilder(context, SagerDatabase::class.java, file.absolutePath)
            .addMigrations(SagerDatabase.MIGRATION_1_2, SagerDatabase.MIGRATION_2_3)
            .allowMainThreadQueries().build()

    @Test fun probeOpenV6NoSetupQueries() {
        val db = openRoom(createVariant("probe-id0.db", 0))
        try { assertEquals(6, db.openHelper.writableDatabase.version) } finally { db.close() }
    }

    @Test fun probeOpenV6DeleteMasterRow() {
        val db = openRoom(createVariant("probe-id2.db", 2))
        try { assertEquals(6, db.openHelper.writableDatabase.version) } finally { db.close() }
    }

    @Test fun probeOpenV6DropMasterTable() {
        val db = openRoom(createVariant("probe-id3.db", 3))
        try { assertEquals(6, db.openHelper.writableDatabase.version) } finally { db.close() }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class StageExceptionKeywordProbesTest {
    private val context get() = RuntimeEnvironment.getApplication()

    private fun openOldV6Error(): String {
        val rel = "schemas/io.nekohasekai.sagernet.database.SagerDatabase/6.json"
        var dir: File? = File(".").absoluteFile
        var schemaFile: File? = null
        while (dir != null && schemaFile == null) {
            for (c in listOf(File(dir, rel), File(dir, "app/$rel"))) if (c.isFile) schemaFile = c
            dir = dir.parentFile
        }
        val schema = JSONObject(schemaFile!!.readText()).getJSONObject("database")
        val file = File(context.filesDir, "probe-kw-${System.nanoTime()}.db")
        val raw = SQLiteDatabase.openOrCreateDatabase(file, null)
        val entities = schema.getJSONArray("entities")
        for (i in 0 until entities.length()) {
            val e = entities.getJSONObject(i)
            val table = e.getString("tableName")
            raw.execSQL(e.getString("createSql").replace("\${TABLE_NAME}", table))
            val indices = e.optJSONArray("indices")
            if (indices != null) for (j in 0 until indices.length()) {
                raw.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table))
            }
        }
        val setup = schema.getJSONArray("setupQueries")
        for (i in 0 until setup.length()) raw.execSQL(setup.getString(i))
        raw.version = 6
        raw.close()
        val db = Room.databaseBuilder(context, SagerDatabase::class.java, file.absolutePath)
            .addMigrations(SagerDatabase.MIGRATION_1_2, SagerDatabase.MIGRATION_2_3)
            .allowMainThreadQueries().build()
        return try {
            db.openHelper.writableDatabase
            "NO-ERROR"
        } catch (t: Throwable) {
            var msg = ""
            var cur: Throwable? = t
            while (cur != null) { msg += cur.javaClass.simpleName + ": " + (cur.message ?: "") + " | "; cur = cur.cause }
            msg
        } finally { db.close() }
    }

    @Test fun probeExIdentityHash() { assertTrue(openOldV6Error().contains("identity", true)) }
    @Test fun probeExDataIntegrity() { assertTrue(openOldV6Error().contains("data integrity", true)) }
    @Test fun probeExTableInfo() { assertTrue(openOldV6Error().contains("TableInfo", true)) }
    @Test fun probeExMigrationHandle() { assertTrue(openOldV6Error().contains("Migration didn't", true)) }
    @Test fun probeExNoSuchTable() { assertTrue(openOldV6Error().contains("no such table", true)) }
    @Test fun probeExUnableOpen() { assertTrue(openOldV6Error().contains("unable to open", true)) }
    @Test fun probeExReadonly() { assertTrue(openOldV6Error().contains("readonly", true)) }
    @Test fun probeExExpectedFound() { assertTrue(openOldV6Error().contains("Expected", true)) }
    @Test fun probeExIllegalState() { assertTrue(openOldV6Error().contains("IllegalStateException")) }
    @Test fun probeExSqliteException() { assertTrue(openOldV6Error().contains("SQLiteException")) }

    @Test fun probeExNoError() { assertTrue(openOldV6Error().contains("NO-ERROR")) }
    @Test fun probeExAssertion() { assertTrue(openOldV6Error().contains("AssertionError")) }
    @Test fun probeExNpe() { assertTrue(openOldV6Error().contains("NullPointerException")) }
    @Test fun probeExUnsatisfiedLink() { assertTrue(openOldV6Error().contains("UnsatisfiedLinkError")) }
    @Test fun probeExNoClassDef() { assertTrue(openOldV6Error().contains("NoClassDefFoundError")) }
    @Test fun probeExClassNotFound() { assertTrue(openOldV6Error().contains("ClassNotFoundException")) }
    @Test fun probeExRuntime() { assertTrue(openOldV6Error().contains("RuntimeException")) }
    @Test fun probeExAnyException() { assertTrue(openOldV6Error().contains("Exception")) }
    @Test fun probeExAnyError() { assertTrue(openOldV6Error().contains("Error")) }
    @Test fun probeExCannot() { assertTrue(openOldV6Error().contains("cannot", true)) }
    @Test fun probeExFailed() { assertTrue(openOldV6Error().contains("failed", true)) }
    @Test fun probeExVersion() { assertTrue(openOldV6Error().contains("version", true)) }
}
