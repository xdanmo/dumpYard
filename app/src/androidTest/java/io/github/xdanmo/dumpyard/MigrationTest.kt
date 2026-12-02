package io.github.xdanmo.dumpyard

import androidx.room.Database
import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.xdanmo.dumpyard.data.DumpYardDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MigrationTest {

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        DumpYardDatabase::class.java,
    )

    @Test
    fun migrate4To5DropsSamplesAddsIndexesAndClearsIncompatibleEmbeddings() {
        val dbName = "migration-test-4-5"
        helper.createDatabase(dbName, 4).use { db ->
            db.execSQL(
                "INSERT INTO `clips` VALUES ('sample:1','sample:1','INSTAGRAM','Reel','https://www.instagram.com/reel/Sample1/','SAMPLE',10,10,'Sample','Demo','[]','[]',NULL,NULL,NULL,'today',1,'abc','Sample Demo')",
            )
            db.execSQL(
                "INSERT INTO `clips` VALUES ('youtube:Real1','youtube:Real1','YOUTUBE','Short','https://www.youtube.com/shorts/Real1','READY',200,200,'Real Short','Useful clip','[\"ai\"]','[\"Tool\"]',NULL,NULL,NULL,NULL,0,'oldB64Vector','Real Short Useful clip Tool ai')",
            )
            db.execSQL(
                "INSERT INTO `clips` VALUES ('instagram:Fail1','instagram:Fail1','INSTAGRAM','Reel','https://www.instagram.com/reel/Fail1/','FAILED',150,150,'Saved Reel',NULL,'[]','[]','NETWORK','Offline','Retry now',NULL,0,NULL,'Saved Reel')",
            )
        }

        val migrated = helper.runMigrationsAndValidate(dbName, 5, true, DumpYardDatabase.MIGRATION_4_5)
        migrated.use { db ->
            db.query("SELECT id, embedding, searchDocument FROM clips ORDER BY createdAtMs DESC").use { cursor ->
                assertEquals(2, cursor.count)
                assertTrue(cursor.moveToFirst())
                assertEquals("youtube:Real1", cursor.getString(0))
                assertTrue(cursor.isNull(1))
                assertEquals("Real Short Useful clip Tool ai", cursor.getString(2))
                assertTrue(cursor.moveToNext())
                assertEquals("instagram:Fail1", cursor.getString(0))
            }
            db.query("SELECT clips.id FROM clips JOIN clips_fts ON clips.rowid = clips_fts.docid WHERE clips_fts MATCH 'Useful*'").use { fts ->
                assertTrue(fts.moveToFirst())
                assertEquals("youtube:Real1", fts.getString(0))
            }
        }
    }

    @Test
    fun databaseVersionHasExportedSchemaJson() {
        val version = DumpYardDatabase::class.java.getAnnotation(Database::class.java)!!.version
        val schemaPath = "${DumpYardDatabase::class.java.name}/$version.json"
        InstrumentationRegistry.getInstrumentation().context.assets.open(schemaPath).use { stream ->
            assertNotNull(stream.readBytes())
        }
    }
}
