package com.essensor.capture

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val TEST_DB = "epoch-migration-test"

@RunWith(AndroidJUnit4::class)
class SleepEpochFeatureMigrationTest {

    @get:Rule
    val helper: MigrationTestHelper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        SleepDatabase::class.java,
        emptyList(),
        FrameworkSQLiteOpenHelperFactory(),
    )

    @Test
    fun migrate3To4PreservesExistingDataAndAddsEpochFeaturesTable() {
        helper.createDatabase(TEST_DB, 3).apply {
            execSQL("INSERT INTO sleep_sessions (id, startMs, endMs) VALUES (1, 1000, 2000)")
            execSQL(
                "INSERT INTO sleep_readings (timestampMs, heartRateBpm, heartRateReliable, respRateBpm, respRateReliable, movementActive) " +
                    "VALUES (1000, 60.0, 1, 14.0, 1, 0)",
            )
            close()
        }

        val migrated = helper.runMigrationsAndValidate(TEST_DB, 4, true, MIGRATION_3_4)

        val sessionCursor = migrated.query("SELECT COUNT(*) FROM sleep_sessions")
        sessionCursor.moveToFirst()
        assertEquals(1, sessionCursor.getInt(0))
        sessionCursor.close()

        migrated.execSQL(
            "INSERT INTO sleep_epoch_features (epochStartMs, heartRateBpmMean, heartRateVariabilityMsMean, " +
                "heartRateReliableFraction, respRateBpmMean, respRateVariabilityMsMean, respRateReliableFraction, movementIntensityPeak, subSampleCount) " +
                "VALUES (1000, 60.0, 45.0, 1.0, 14.0, 30.0, 1.0, 5.0, 6)",
        )
        val featureCursor = migrated.query("SELECT COUNT(*) FROM sleep_epoch_features")
        featureCursor.moveToFirst()
        assertEquals(1, featureCursor.getInt(0))
        featureCursor.close()
    }
}
