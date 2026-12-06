package com.essensor.capture.notes

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.essensor.capture.MIGRATION_2_3
import com.essensor.capture.SleepDatabase
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val TEST_DB = "migration-test"

@RunWith(AndroidJUnit4::class)
class PreSleepNoteMigrationTest {

    @get:Rule
    val helper: MigrationTestHelper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        SleepDatabase::class.java,
        emptyList(),
        FrameworkSQLiteOpenHelperFactory(),
    )

    @Test
    fun migrate2To3PreservesExistingSessionsAndAddsNotesTable() {
        helper.createDatabase(TEST_DB, 2).apply {
            execSQL("INSERT INTO sleep_sessions (id, startMs, endMs) VALUES (1, 1000, 2000)")
            execSQL(
                "INSERT INTO sleep_readings (timestampMs, heartRateBpm, heartRateReliable, respRateBpm, respRateReliable, movementActive) " +
                    "VALUES (1000, 60.0, 1, 14.0, 1, 0)",
            )
            close()
        }

        val migrated = helper.runMigrationsAndValidate(TEST_DB, 3, true, MIGRATION_2_3)

        val sessionCursor = migrated.query("SELECT COUNT(*) FROM sleep_sessions")
        sessionCursor.moveToFirst()
        assertEquals(1, sessionCursor.getInt(0))
        sessionCursor.close()

        val readingCursor = migrated.query("SELECT COUNT(*) FROM sleep_readings")
        readingCursor.moveToFirst()
        assertEquals(1, readingCursor.getInt(0))
        readingCursor.close()

        migrated.execSQL("INSERT INTO pre_sleep_notes (epochDay, caffeine) VALUES (19000, 1)")
        val notesCursor = migrated.query("SELECT COUNT(*) FROM pre_sleep_notes")
        notesCursor.moveToFirst()
        assertEquals(1, notesCursor.getInt(0))
        notesCursor.close()
    }
}
