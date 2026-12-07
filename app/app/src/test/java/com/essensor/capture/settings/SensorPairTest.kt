package com.essensor.capture.settings

import com.essensor.capture.FakeDaos
import com.essensor.capture.FakeSleepDb
import com.essensor.capture.NoopSessionDao
import com.essensor.capture.SleepDaos
import com.essensor.capture.SleepDb
import com.essensor.capture.SleepSessionDao
import com.essensor.capture.StoreClosedException
import com.essensor.capture.sensor.LinkState
import com.essensor.capture.sensor.SensorLink
import com.essensor.capture.sensor.driver.Advertisement
import com.essensor.capture.sensor.driver.es.EsSensorDriver
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    @Test
    fun `a second request while the first reads the database does not send again`() = runBlocking {
        var sends = 0
        val request = PairRequest(alreadySent = false) {}
        val gate = CompletableDeferred<Boolean?>()
        val first = launch(start = CoroutineStart.UNDISPATCHED) {
            request.request(sessionOngoing = { gate.await() }) { sends++ }
        }
        assertEquals(PairDecision.WAIT, request.request(sessionOngoing = { false }) { sends++ })
        gate.complete(false)
        first.join()
        assertEquals(1, sends)
    }

    @Test
    fun `a request already sent before the process died is not sent again`() = runBlocking {
        var sends = 0
        val request = PairRequest(alreadySent = true) {}
        assertEquals(PairDecision.WAIT, request.request(sessionOngoing = { false }) { sends++ })
        assertEquals(0, sends)
    }

    @Test
    fun `the sent flag is handed over to be saved`() = runBlocking {
        var saved = false
        val request = PairRequest(alreadySent = false) { saved = true }
        request.request(sessionOngoing = { false }) {}
        assertTrue(saved)
    }

    @Test
    fun `an unknown night counts as a night`() = runBlocking {
        val request = PairRequest(alreadySent = false) {}
        assertEquals(PairDecision.REFUSED_NIGHT, request.request(sessionOngoing = { null }) {})
    }

    @Test
    fun `the card trusts a service that has no sensor once it is past idle`() {
        val saved = SensorLink(LinkState.IDLE, EsSensorDriver.recognise(Advertisement("ES-Sensor_34FB1B", "98:7B:F3:34:FB:1B"))!!, 1L)
        assertNull(cardLink(saved, SensorLink(LinkState.STOPPED, null, null)).sensor)
        assertNull(cardLink(saved, SensorLink(LinkState.SEARCHING, null, null)).sensor)
        assertEquals(saved.sensor, cardLink(saved, SensorLink(LinkState.IDLE, null, null)).sensor)
    }
}
