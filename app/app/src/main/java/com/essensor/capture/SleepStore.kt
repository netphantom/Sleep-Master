package com.essensor.capture

import android.content.Context
import com.essensor.capture.notes.PreSleepNoteDao
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow

/** The app's tables; [SleepDatabase] is the real one, tests fake it. */
interface SleepDaos {
    fun sleepReadingDao(): SleepReadingDao
    fun sleepSessionDao(): SleepSessionDao
    fun preSleepNoteDao(): PreSleepNoteDao
    fun sleepEpochFeatureDao(): SleepEpochFeatureDao
    fun sleepStageEpochDao(): SleepStageEpochDao
}

/**
 * Access to the database for the length of a block, so a storage move can
 * wait for every operation in flight and refuse new ones
 * ([SleepStore.closeForMove]). Not [observe]: the Flow it returns keeps
 * querying after its block, outside that wait; the process restart that
 * follows a move ends it.
 */
interface SleepDb {
    suspend fun <T> use(block: suspend SleepDaos.() -> T): T

    /** A query to observe; the block only builds the [Flow]. */
    fun <T> observe(block: SleepDaos.() -> Flow<T>): Flow<T>
}

/** The database is being moved: the process restarts right after. */
class StoreClosedException : IllegalStateException("the database is closed for a storage move")

/**
 * The only owner of the Room instance. Opened on first use; closed only by a
 * storage move, which ends with a process restart; a failed move reopens it.
 */
class SleepStore(private val open: () -> SleepDaos, private val closeDb: () -> Unit) : SleepDb {
    private val lock = Any()
    private var daos: SleepDaos? = null
    private var closing = false
    private val active = MutableStateFlow(0)

    override suspend fun <T> use(block: suspend SleepDaos.() -> T): T {
        val current = synchronized(lock) {
            if (closing) throw StoreClosedException()
            active.value += 1
            daos ?: open().also { daos = it }
        }
        try {
            return current.block()
        } finally {
            synchronized(lock) { active.value -= 1 }
        }
    }

    override fun <T> observe(block: SleepDaos.() -> Flow<T>): Flow<T> = flow { emitAll(use { block() }) }

    /** Refuses new operations, waits for the ones in flight, then closes the database. */
    suspend fun closeForMove() {
        synchronized(lock) { closing = true }
        active.first { it == 0 }
        synchronized(lock) {
            closeDb()
            daos = null
        }
    }

    /** The move failed and the file stayed where it was: operations open it again there. */
    fun reopenAfterFailedMove() = synchronized(lock) { closing = false }

    companion object {
        @Volatile
        private var instance: SleepStore? = null

        fun get(context: Context): SleepStore = instance ?: synchronized(this) {
            instance ?: context.applicationContext.let { app ->
                SleepStore(open = { SleepDatabase.getInstance(app) }, closeDb = { SleepDatabase.closeInstance() })
            }.also { instance = it }
        }
    }
}

/**
 * The end of a storage move's wait: [finalWork] (the stopped service's last
 * session close and stage recompute) first, then the store refuses new
 * operations, waits for those in flight and closes the database.
 */
suspend fun closeAfter(finalWork: suspend () -> Unit, store: SleepStore) {
    finalWork()
    store.closeForMove()
}
