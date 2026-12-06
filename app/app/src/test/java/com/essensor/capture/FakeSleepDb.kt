package com.essensor.capture

import com.essensor.capture.notes.PreSleepNoteDao
import kotlinx.coroutines.flow.Flow

/** DAOs for tests: any DAO not given fails when used. */
class FakeDaos(
    private val readings: SleepReadingDao? = null,
    private val sessions: SleepSessionDao? = null,
    private val notes: PreSleepNoteDao? = null,
    private val features: SleepEpochFeatureDao? = null,
    private val stages: SleepStageEpochDao? = null,
) : SleepDaos {
    override fun sleepReadingDao() = readings ?: error("readings DAO not faked")
    override fun sleepSessionDao() = sessions ?: error("sessions DAO not faked")
    override fun preSleepNoteDao() = notes ?: error("notes DAO not faked")
    override fun sleepEpochFeatureDao() = features ?: error("features DAO not faked")
    override fun sleepStageEpochDao() = stages ?: error("stages DAO not faked")
}

/** A [SleepDb] with no gate: runs every block on [daos]. */
class FakeSleepDb(private val daos: SleepDaos) : SleepDb {
    override suspend fun <T> use(block: suspend SleepDaos.() -> T): T = daos.block()
    override fun <T> observe(block: SleepDaos.() -> Flow<T>): Flow<T> = daos.block()
}
