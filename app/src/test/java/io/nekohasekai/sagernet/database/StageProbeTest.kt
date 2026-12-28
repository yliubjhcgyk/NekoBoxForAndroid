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
