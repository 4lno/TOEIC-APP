package com.luudev.vocalens.data.local

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.luudev.vocalens.data.local.database.VocabLensDatabase
import com.luudev.vocalens.domain.model.FlashcardSchedule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.json.JSONArray
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class XpMigrationTest {
    @Test fun migrationPreservesLegacyXpWithoutEnrollingOldSessions() = runBlocking {
        val name = "xp-migration-test"
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.deleteDatabase(name)
        try {
            createLegacyDatabase(context, name, version = 1) { old ->
                old.execSQL("""INSERT INTO users (userId,email,displayName,createdAt,updatedAt)
                    VALUES ('A','a@example.com','An',1,1)""")
                old.execSQL("""INSERT INTO study_sessions
                    (userId,sessionId,sessionType,status,startedAt,endedAt,activeDurationMs,earnedXp)
                    VALUES ('A','legacy','VOCAB_REVIEW','COMPLETED',1000,2000,1000,50)""")
                old.execSQL("""INSERT INTO vocabulary(vocabularyId, english, phonetic, meaningVi, createdAt)
                    VALUES ('fish', 'fish', '', 'cá', 1)""")
                old.execSQL("""INSERT INTO user_vocabulary(userId, vocabularyId, learningStatus, savedAt, reviewCount, correctCount, updatedAt)
                    VALUES ('A', 'fish', 'NEW', 1, 0, 0, 1)""")
            }
            val migrated = Room.databaseBuilder(context, VocabLensDatabase::class.java, name)
                .addMigrations(VocabLensDatabase.MIGRATION_1_2, VocabLensDatabase.MIGRATION_2_3,
                    VocabLensDatabase.MIGRATION_3_4, VocabLensDatabase.MIGRATION_4_5,
                    VocabLensDatabase.MIGRATION_5_6).build()
            try {
                assertEquals(50, migrated.studyDao().session("A", "legacy")!!.earnedXp)
                assertEquals(0, migrated.xpSyncDao().pending("A").size)
                assertEquals("cá", migrated.vocabularyDao().content("fish")!!.meaningVi)
                assertEquals(0, migrated.librarySyncDao().pending("A").size)
                assertNull(checkNotNull(migrated.vocabularyDao().reviewProgress("A", "fish")).reviewIntervalDays)
            } finally {
                migrated.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test fun migrationPreservesV4ScheduleAndSeedsItsReviewTimestamp() = runBlocking {
        val name = "review-schedule-migration-test"
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.deleteDatabase(name)
        try {
            createLegacyDatabase(context, name, version = 4) { old ->
                old.execSQL("""INSERT INTO users (userId,email,displayName,createdAt,updatedAt)
                    VALUES ('A','a@example.com','An',1,1)""")
                old.execSQL("""INSERT INTO vocabulary(vocabularyId, english, phonetic, meaningVi, createdAt)
                    VALUES ('fish', 'fish', '', 'fish', 1)""")
                old.execSQL("""INSERT INTO user_vocabulary(userId, vocabularyId, learningStatus, savedAt,
                    lastReviewedAt, nextReviewAt, reviewCount, correctCount, updatedAt, reviewIntervalDays)
                    VALUES ('A', 'fish', 'LEARNING', 1, 2000, 3000, 1, 0, 2000, 7)""")
            }
            val db = Room.databaseBuilder(context, VocabLensDatabase::class.java, name)
                .addMigrations(VocabLensDatabase.MIGRATION_4_5, VocabLensDatabase.MIGRATION_5_6).build()
            try {
                val progress = checkNotNull(db.vocabularyDao().reviewProgress("A", "fish"))
                assertEquals(FlashcardSchedule(7, 3000, 2000), progress.schedule)
            } finally {
                db.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    private fun createLegacyDatabase(context: Context, name: String, version: Int, seed: (SQLiteDatabase) -> Unit) {
        val schema = InstrumentationRegistry.getInstrumentation().context.assets
            .open("com.luudev.vocalens.data.local.database.VocabLensDatabase/$version.json")
            .bufferedReader().use { JSONObject(it.readText()).getJSONObject("database") }
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { old ->
            val entities = schema.getJSONArray("entities")
            for (index in 0 until entities.length()) {
                val entity = entities.getJSONObject(index)
                val table = entity.getString("tableName")
                old.execSQL(entity.getString("createSql").replace("${'$'}{TABLE_NAME}", table))
                val indices = entity.optJSONArray("indices") ?: JSONArray()
                for (i in 0 until indices.length()) {
                    old.execSQL(indices.getJSONObject(i).getString("createSql").replace("${'$'}{TABLE_NAME}", table))
                }
            }
            val queries = schema.getJSONArray("setupQueries")
            for (index in 0 until queries.length()) old.execSQL(queries.getString(index))
            seed(old)
            old.version = version
        }
    }
}
