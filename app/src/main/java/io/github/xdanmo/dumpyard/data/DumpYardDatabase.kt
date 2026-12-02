package io.github.xdanmo.dumpyard.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [ClipEntity::class, ClipFtsEntity::class],
    version = DumpYardDatabase.DB_VERSION,
    exportSchema = true,
)
abstract class DumpYardDatabase : RoomDatabase() {
    abstract fun clipDao(): ClipDao

    companion object {
        const val DB_NAME = "dumpyard.db"
        const val DB_VERSION = 5

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP TABLE IF EXISTS `clips_fts`")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `clips_new` (`id` TEXT NOT NULL, `canonicalId` TEXT NOT NULL, `platform` TEXT NOT NULL, `kind` TEXT NOT NULL, `normalizedUrl` TEXT NOT NULL, `intakeStatus` TEXT NOT NULL, `createdAtMs` INTEGER NOT NULL, `updatedAtMs` INTEGER NOT NULL, `title` TEXT NOT NULL, `summary` TEXT, `tagsJson` TEXT NOT NULL, `mentionsJson` TEXT NOT NULL, `errorKind` TEXT, `errorMessage` TEXT, `retryActionLabel` TEXT, `sampleDateLabel` TEXT, `isSample` INTEGER NOT NULL, `embeddingText` TEXT, `searchDocument` TEXT NOT NULL, PRIMARY KEY(`id`))",
                )
                db.execSQL(
                    "INSERT INTO `clips_new` (`id`,`canonicalId`,`platform`,`kind`,`normalizedUrl`,`intakeStatus`,`createdAtMs`,`updatedAtMs`,`title`,`summary`,`tagsJson`,`mentionsJson`,`errorKind`,`errorMessage`,`retryActionLabel`,`sampleDateLabel`,`isSample`,`embeddingText`,`searchDocument`) SELECT `id`,`canonicalId`,`platform`,`kind`,`normalizedUrl`,`intakeStatus`,`createdAtMs`,`updatedAtMs`,`title`,`summary`,`tagsJson`,`mentionsJson`,`errorKind`,`errorMessage`,`retryActionLabel`,`sampleDateLabel`,`isSample`,`embeddingText`,(`title` || ' ' || COALESCE(`summary`, '')) FROM `clips`",
                )
                db.execSQL("DROP TABLE `clips`")
                db.execSQL("ALTER TABLE `clips_new` RENAME TO `clips`")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_clips_canonicalId` ON `clips` (`canonicalId`)")
                createFtsAndTriggers(db)
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DELETE FROM `clips` WHERE `isSample` = 1")
                db.execSQL("DROP TABLE IF EXISTS `clips_fts`")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `clips_new` (`id` TEXT NOT NULL, `canonicalId` TEXT NOT NULL, `platform` TEXT NOT NULL, `kind` TEXT NOT NULL, `normalizedUrl` TEXT NOT NULL, `intakeStatus` TEXT NOT NULL, `createdAtMs` INTEGER NOT NULL, `updatedAtMs` INTEGER NOT NULL, `title` TEXT NOT NULL, `summary` TEXT, `tagsJson` TEXT NOT NULL, `mentionsJson` TEXT NOT NULL, `errorKind` TEXT, `errorMessage` TEXT, `retryActionLabel` TEXT, `embedding` BLOB, `embeddingDim` INTEGER, `embeddingModel` TEXT, `searchDocument` TEXT NOT NULL, PRIMARY KEY(`id`))",
                )
                db.execSQL(
                    "INSERT INTO `clips_new` (`id`,`canonicalId`,`platform`,`kind`,`normalizedUrl`,`intakeStatus`,`createdAtMs`,`updatedAtMs`,`title`,`summary`,`tagsJson`,`mentionsJson`,`errorKind`,`errorMessage`,`retryActionLabel`,`embedding`,`embeddingDim`,`embeddingModel`,`searchDocument`) SELECT `id`,`canonicalId`,`platform`,`kind`,`normalizedUrl`,`intakeStatus`,`createdAtMs`,`updatedAtMs`,`title`,`summary`,`tagsJson`,`mentionsJson`,`errorKind`,`errorMessage`,`retryActionLabel`,NULL,NULL,NULL,`searchDocument` FROM `clips`",
                )
                db.execSQL("DROP TABLE `clips`")
                db.execSQL("ALTER TABLE `clips_new` RENAME TO `clips`")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_clips_canonicalId` ON `clips` (`canonicalId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_clips_createdAtMs` ON `clips` (`createdAtMs`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_clips_intakeStatus` ON `clips` (`intakeStatus`)")
                createFtsAndTriggers(db)
            }
        }

        private fun createFtsAndTriggers(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE VIRTUAL TABLE IF NOT EXISTS `clips_fts` USING FTS4(`title` TEXT NOT NULL, `summary` TEXT, `searchDocument` TEXT NOT NULL, tokenize=unicode61, content=`clips`)",
            )
            db.execSQL("CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_clips_fts_BEFORE_UPDATE BEFORE UPDATE ON `clips` BEGIN DELETE FROM `clips_fts` WHERE `docid`=OLD.`rowid`; END")
            db.execSQL("CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_clips_fts_BEFORE_DELETE BEFORE DELETE ON `clips` BEGIN DELETE FROM `clips_fts` WHERE `docid`=OLD.`rowid`; END")
            db.execSQL("CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_clips_fts_AFTER_UPDATE AFTER UPDATE ON `clips` BEGIN INSERT INTO `clips_fts`(`docid`, `title`, `summary`, `searchDocument`) VALUES (NEW.`rowid`, NEW.`title`, NEW.`summary`, NEW.`searchDocument`); END")
            db.execSQL("CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_clips_fts_AFTER_INSERT AFTER INSERT ON `clips` BEGIN INSERT INTO `clips_fts`(`docid`, `title`, `summary`, `searchDocument`) VALUES (NEW.`rowid`, NEW.`title`, NEW.`summary`, NEW.`searchDocument`); END")
            db.execSQL("INSERT INTO `clips_fts`(`clips_fts`) VALUES('rebuild')")
        }

        fun create(context: Context): DumpYardDatabase =
            Room.databaseBuilder(context.applicationContext, DumpYardDatabase::class.java, DB_NAME)
                .addMigrations(MIGRATION_3_4, MIGRATION_4_5)
                .fallbackToDestructiveMigrationFrom(dropAllTables = true, 1, 2)
                .build()
    }
}
