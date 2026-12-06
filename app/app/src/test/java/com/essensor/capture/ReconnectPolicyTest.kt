package com.essensor.capture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReconnectPolicyTest {

    @Test
    fun `no retry before any connection was ever requested`() {
        val policy = ReconnectPolicy()
        assertFalse(policy.shouldRetryNow())
    }

    @Test
    fun `unexpected disconnect after a connect request schedules a retry`() {
        val policy = ReconnectPolicy()
        policy.onExplicitConnectRequested()
        policy.onUnexpectedDisconnect()
        assertTrue(policy.shouldRetryNow())
    }

    @Test
    fun `explicit disconnect suppresses retry even after later unexpected disconnect`() {
        val policy = ReconnectPolicy()
        policy.onExplicitConnectRequested()
        policy.onExplicitDisconnectRequested()
        policy.onUnexpectedDisconnect() // e.g. a stray late GATT callback
        assertFalse(policy.shouldRetryNow())
    }

    @Test
    fun `retry is suppressed while bluetooth is off`() {
        val policy = ReconnectPolicy()
        policy.onExplicitConnectRequested()
        policy.onUnexpectedDisconnect()
        assertTrue(policy.shouldRetryNow())

        policy.onBluetoothOff()
        assertFalse(policy.shouldRetryNow())
    }

    @Test
    fun `retry resumes once bluetooth comes back on`() {
        val policy = ReconnectPolicy()
        policy.onExplicitConnectRequested()
        policy.onUnexpectedDisconnect()
        policy.onBluetoothOff()
        assertFalse(policy.shouldRetryNow())

        policy.onBluetoothOn()
        assertTrue(policy.shouldRetryNow())
    }

    @Test
    fun `retryConsumed clears the pending retry`() {
        val policy = ReconnectPolicy()
        policy.onExplicitConnectRequested()
        policy.onUnexpectedDisconnect()
        assertTrue(policy.shouldRetryNow())

        policy.retryConsumed()
        assertFalse(policy.shouldRetryNow())
    }

    @Test
    fun `a fresh explicit connect request clears a stale awaiting retry`() {
        val policy = ReconnectPolicy()
        policy.onExplicitConnectRequested()
        policy.onExplicitDisconnectRequested()
        policy.onExplicitConnectRequested()
        assertFalse(policy.shouldRetryNow())
    }

    @Test
    fun `default retry delay is 2500ms matching the original app`() {
        val policy = ReconnectPolicy()
        assertEquals(2500L, policy.nextRetryDelayMs())
    }

    @Test
    fun `custom retry delay is honored`() {
        val policy = ReconnectPolicy(retryDelayMs = 1000L)
        assertEquals(1000L, policy.nextRetryDelayMs())
    }
}
