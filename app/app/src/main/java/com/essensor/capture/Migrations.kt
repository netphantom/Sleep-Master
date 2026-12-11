package com.essensor.capture

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

// Hand-written Room migrations, one per schema version. Never edit a
// published one: a phone that already ran it would not run it again.

val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS `pre_sleep_notes` (
                `epochDay` INTEGER NOT NULL PRIMARY KEY,
                `caffeine` INTEGER NOT NULL DEFAULT 0,
                `alcohol` INTEGER NOT NULL DEFAULT 0,
                `exercise` INTEGER NOT NULL DEFAULT 0,
                `screenTime` INTEGER NOT NULL DEFAULT 0,
                `stress` INTEGER NOT NULL DEFAULT 0)""",
        )
    }
}

val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS `sleep_epoch_features` (
                `epochStartMs` INTEGER NOT NULL PRIMARY KEY,
                `heartRateBpmMean` REAL NOT NULL,
                `heartRateVariabilityMsMean` REAL NOT NULL,
                `heartRateReliableFraction` REAL NOT NULL,
                `respRateBpmMean` REAL NOT NULL,
                `respRateVariabilityMsMean` REAL NOT NULL,
                `respRateReliableFraction` REAL NOT NULL,
                `movementIntensityPeak` REAL NOT NULL,
                `subSampleCount` INTEGER NOT NULL)""",
        )
    }
}

val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // Additive: sessions already recorded stay, with HRV at NULL. For them
        // the 4-class hypnogram is not available; the 2-state one stands on
        // the 8 columns they already have.
        db.execSQL("ALTER TABLE `sleep_epoch_features` ADD COLUMN `hrvAvailable` INTEGER NOT NULL DEFAULT 0")
        for (column in listOf(
            "hrvHrMean", "hrvHrStd", "hrvSdnnMs", "hrvRmssdMs", "hrvPnn50",
            "hrvIbiP10Ms", "hrvIbiP90Ms", "hrvIbiRangeMs",
            "hrvWvVlfEnergy", "hrvWvVlfCv", "hrvWvLfEnergy", "hrvWvLfCv",
            "hrvWvHfEnergy", "hrvWvHfCv",
            "hrvWvLfhfLogMedian", "hrvWvLfhfLogStd", "hrvWvLfhfLogDrift",
            "hrvRespRateMean", "hrvRespRateStdMs", "hrvBeatCoverage",
        )) {
            db.execSQL("ALTER TABLE `sleep_epoch_features` ADD COLUMN `$column` REAL")
        }
    }
}

val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // Additive: a new table, empty until the stage engine first runs.
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS `sleep_stage_epochs` (
                `epochStartMs` INTEGER NOT NULL,
                `stage` INTEGER NOT NULL,
                `pWake` REAL NOT NULL,
                `pLight` REAL NOT NULL,
                `pDeep` REAL NOT NULL,
                `pRem` REAL NOT NULL,
                `modelVersion` TEXT NOT NULL,
                PRIMARY KEY(`epochStartMs`))""",
        )
    }
}

val MIGRATION_6_7 = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // Additive: two new notes, unset on every night already noted.
        db.execSQL("ALTER TABLE `pre_sleep_notes` ADD COLUMN `melatonin` INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE `pre_sleep_notes` ADD COLUMN `pets` INTEGER NOT NULL DEFAULT 0")
    }
}

/** Every migration, in order, for the database builder. */
val ALL_MIGRATIONS: List<Migration> = listOf(MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7)
