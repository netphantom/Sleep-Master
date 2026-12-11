package com.essensor.capture

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val TEST_DB = "sleep-stage-migration-test"

@RunWith(AndroidJUnit4::class)
class SleepStageMigrationTest {

    @get:Rule
    val helper: MigrationTestHelper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        SleepDatabase::class.java,
        emptyList(),
        FrameworkSQLiteOpenHelperFactory(),
    )

    @Test
    fun migrate5To6KeepsEpochFeaturesAndCreatesEmptyStageTable() {
        helper.createDatabase(TEST_DB, 5).apply {
            execSQL(
                "INSERT INTO sleep_epoch_features (epochStartMs, heartRateBpmMean, heartRateVariabilityMsMean, " +
                    "heartRateReliableFraction, respRateBpmMean, respRateVariabilityMsMean, " +
                    "respRateReliableFraction, movementIntensityPeak, subSampleCount, hrvAvailable) " +
                    "VALUES (1000, 60.0, 40.0, 1.0, 14.0, 300.0, 0.5, 2.0, 6, 0)",
            )
            close()
        }

        val migrated = helper.runMigrationsAndValidate(TEST_DB, 6, true, MIGRATION_5_6)

        val features = migrated.query("SELECT heartRateBpmMean FROM sleep_epoch_features")
        assertTrue("the feature row must survive the migration", features.moveToFirst())
        assertEquals(60.0, features.getDouble(0), 1e-9)
        features.close()
        val stages = migrated.query("SELECT COUNT(*) FROM sleep_stage_epochs")
        assertTrue(stages.moveToFirst())
        assertEquals(0, stages.getInt(0))
        stages.close()
    }

    @Test
    fun migrate6To7KeepsNotesAndAddsMelatoninAndPetsUnset() {
        helper.createDatabase(TEST_DB, 6).apply {
            execSQL("INSERT INTO pre_sleep_notes (epochDay, caffeine, alcohol, exercise, screenTime, stress) VALUES (20000, 1, 0, 0, 0, 0)")
            close()
        }

        val migrated = helper.runMigrationsAndValidate(TEST_DB, 7, true, MIGRATION_6_7)

        val note = migrated.query("SELECT caffeine, melatonin, pets FROM pre_sleep_notes WHERE epochDay = 20000")
        assertTrue("the note must survive the migration", note.moveToFirst())
        assertEquals(1, note.getInt(0))
        assertEquals(0, note.getInt(1))
        assertEquals(0, note.getInt(2))
        note.close()
    }
}
