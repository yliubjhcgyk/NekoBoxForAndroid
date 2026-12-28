package io.nekohasekai.sagernet.database

import android.app.Application
import androidx.room.Room
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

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
