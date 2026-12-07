package com.essensor.capture

import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class StorageMoverTest {
    private var reopened = 0

    @Test
    fun aSuccessfulCopyDoesNotReopen() {
        assertTrue(StorageMover.copyOrReopen(copy = {}, reopen = { reopened++ }))
        assertEquals(0, reopened)
    }

    @Test
    fun anIoFailureReopensTheDatabase() {
        assertFalse(StorageMover.copyOrReopen(copy = { throw IOException("disk full") }, reopen = { reopened++ }))
        assertEquals(1, reopened)
    }

    @Test
    fun aFailureOtherThanIoAlsoReopensTheDatabase() {
        assertFalse(StorageMover.copyOrReopen(copy = { throw SecurityException("volume refused") }, reopen = { reopened++ }))
        assertEquals(1, reopened)
    }

    @Test
    fun aCancellationReopensThenPropagates() {
        val thrown = runCatching {
            StorageMover.copyOrReopen(copy = { throw CancellationException("stopped") }, reopen = { reopened++ })
        }.exceptionOrNull()
        assertTrue(thrown is CancellationException)
        assertEquals(1, reopened)
    }
}
