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

private const val TEST_DB = "hrv-columns-migration-test"

@RunWith(AndroidJUnit4::class)
class HrvColumnsMigrationTest {

    @get:Rule
    val helper: MigrationTestHelper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        SleepDatabase::class.java,
        emptyList(),
        FrameworkSQLiteOpenHelperFactory(),
    )

    @Test
    fun migrate4To5KeepsExistingEpochsAndAddsNullableHrvColumns() {
        helper.createDatabase(TEST_DB, 4).apply {
            execSQL(
                "INSERT INTO sleep_epoch_features (epochStartMs, heartRateBpmMean, heartRateVariabilityMsMean, " +
                    "heartRateReliableFraction, respRateBpmMean, respRateVariabilityMsMean, " +
                    "respRateReliableFraction, movementIntensityPeak, subSampleCount) " +
                    "VALUES (1000, 60.0, 40.0, 1.0, 14.0, 300.0, 0.5, 2.0, 6)",
            )
            close()
        }

        val migrated = helper.runMigrationsAndValidate(TEST_DB, 5, true, MIGRATION_4_5)

        val cursor = migrated.query(
            "SELECT heartRateBpmMean, hrvHrMean, hrvAvailable, hrvBeatCoverage FROM sleep_epoch_features",
        )
        assertTrue(cursor.moveToFirst())
        assertEquals(60.0, cursor.getDouble(0), 1e-9)
        assertTrue("an old row's HRV must be NULL", cursor.isNull(1))
        assertEquals(0, cursor.getInt(2))
        assertTrue(cursor.isNull(3))
        cursor.close()
    }
}
