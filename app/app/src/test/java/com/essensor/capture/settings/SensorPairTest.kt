package com.essensor.capture.settings

import com.essensor.capture.FakeDaos
import com.essensor.capture.FakeSleepDb
import com.essensor.capture.NoopSessionDao
import com.essensor.capture.SleepDaos
import com.essensor.capture.SleepDb
import com.essensor.capture.SleepSessionDao
import com.essensor.capture.StoreClosedException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Only getOngoing() answers: no session is open. */
private object NoOngoingSessionDao : SleepSessionDao by NoopSessionDao {
    override suspend fun getOngoing() = null
}

class SensorPairTest {
    @Test
    fun `sends once permission is granted and no night is running`() =
        assertEquals(PairDecision.SEND, pairDecision(alreadySent = false, bluetoothGranted = true, sessionOngoing = false))

    @Test
    fun `never twice`() =
        assertEquals(PairDecision.WAIT, pairDecision(alreadySent = true, bluetoothGranted = true, sessionOngoing = false))

    @Test
    fun `not without the Bluetooth permission`() =
        assertEquals(PairDecision.WAIT, pairDecision(alreadySent = false, bluetoothGranted = false, sessionOngoing = false))

    @Test
    fun `refused, and said so, during a night being recorded`() =
        assertEquals(PairDecision.REFUSED_NIGHT, pairDecision(alreadySent = false, bluetoothGranted = true, sessionOngoing = true))

    @Test
    fun `a store closed for a storage move is unknown, not a crash`() = runBlocking {
        val closed = object : SleepDb {
            override suspend fun <T> use(block: suspend SleepDaos.() -> T): T = throw StoreClosedException()
            override fun <T> observe(block: SleepDaos.() -> Flow<T>): Flow<T> = throw StoreClosedException()
        }
        assertNull(sessionOngoing(closed))
    }

    @Test
    fun `no open session is no night`() = runBlocking {
        assertEquals(false, sessionOngoing(FakeSleepDb(FakeDaos(sessions = NoOngoingSessionDao))))
    }

    @Test
    fun `pair without a sensor, change with one`() {
        assertEquals(PairButton.PAIR, pairButton(sessionOngoing = false, sensorSaved = false))
        assertEquals(PairButton.CHANGE, pairButton(sessionOngoing = false, sensorSaved = true))
    }

    @Test
    fun `disabled during a night either way`() {
        assertEquals(PairButton.DISABLED_DURING_NIGHT, pairButton(sessionOngoing = true, sensorSaved = true))
        assertEquals(PairButton.DISABLED_DURING_NIGHT, pairButton(sessionOngoing = true, sensorSaved = false))
    }
}
