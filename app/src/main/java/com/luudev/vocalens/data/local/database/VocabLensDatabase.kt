package com.luudev.vocalens.data.local.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.luudev.vocalens.data.local.dao.*
import com.luudev.vocalens.data.local.entity.*

@Database(entities = [UserEntity::class, UserSettingsEntity::class, VocabularyEntity::class,
    UserVocabularyEntity::class, CollectionEntity::class, CollectionItemEntity::class,
    LessonEntity::class, UserLessonProgressEntity::class, StudySessionEntity::class,
    VocabularyReviewEntity::class, XpSyncEntity::class, LibrarySyncEntity::class, LibrarySyncCursor::class], version = 6, exportSchema = true)
abstract class VocabLensDatabase : RoomDatabase() {
    abstract fun vocabularyDao(): VocabularyDao
    abstract fun userDao(): UserDao
    abstract fun collectionDao(): CollectionDao
    abstract fun lessonDao(): LessonDao
    abstract fun studyDao(): StudyDao
    abstract fun statisticsDao(): StatisticsDao
    abstract fun xpSyncDao(): XpSyncDao
    abstract fun librarySyncDao(): LibrarySyncDao

    companion object {
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE lessons ADD COLUMN published INTEGER NOT NULL DEFAULT 1")
            }
        }
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE user_vocabulary ADD COLUMN scheduleReviewedAt INTEGER")
                db.execSQL("""UPDATE user_vocabulary SET scheduleReviewedAt = lastReviewedAt
                    WHERE nextReviewAt IS NOT NULL AND reviewIntervalDays IS NOT NULL""")
            }
        }
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE user_vocabulary ADD COLUMN reviewIntervalDays INTEGER")
            }
        }
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) = LibrarySyncSchema.createTables(db)
        }
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""CREATE TABLE IF NOT EXISTS `xp_sync` (
                    `userId` TEXT NOT NULL, `sessionId` TEXT NOT NULL, `status` TEXT NOT NULL,
                    `errorCode` TEXT, PRIMARY KEY(`userId`, `sessionId`),
                    FOREIGN KEY(`userId`, `sessionId`) REFERENCES `study_sessions`(`userId`, `sessionId`)
                    ON UPDATE NO ACTION ON DELETE CASCADE)""")
            }
        }
        @Volatile private var instance: VocabLensDatabase? = null

        fun getInstance(context: Context): VocabLensDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(
                context.applicationContext, VocabLensDatabase::class.java, "vocab_lens_app.db"
            ).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6)
                .addCallback(LibrarySyncSchema).build().also { instance = it }
        }
    }
}
