package io.nekohasekai.sagernet.database

import android.app.Application
import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class StageUniqueNameProbesTest {
    private val context get() = RuntimeEnvironment.getApplication()

    private fun createOld(version: Int, seed: Boolean): File {
        val rel = "schemas/io.nekohasekai.sagernet.database.SagerDatabase/$version.json"
        var dir: File? = File(".").absoluteFile
        var schemaFile: File? = null
        while (dir != null && schemaFile == null) {
            for (c in listOf(File(dir, rel), File(dir, "app/$rel"))) if (c.isFile) schemaFile = c
            dir = dir.parentFile
        }
        val schema = JSONObject(schemaFile!!.readText()).getJSONObject("database")
        val file = File(context.filesDir, "probe-uniq-$version-${System.nanoTime()}.db")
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

    @Test fun probeUniqV6Unseeded() {
        val db = openRoom(createOld(6, false))
        try { assertEquals(6, db.openHelper.writableDatabase.version) } finally { db.close() }
    }

    @Test fun probeUniqV6Seeded() {
        val db = openRoom(createOld(6, true))
        try {
            assertEquals(6, db.openHelper.writableDatabase.version)
            assertEquals(1, db.groupDao().allGroups().size)
        } finally { db.close() }
    }

    @Test fun probeUniqV5Seeded() {
        val db = openRoom(createOld(5, true))
        try { assertEquals(6, db.openHelper.writableDatabase.version) } finally { db.close() }
    }
}
