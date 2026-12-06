package com.essensor.capture.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class StorageLocationResolverTest {

    @Test
    fun `no external storage available when dirs list is empty`() {
        assertFalse(isExternalStorageAvailable(emptyList()))
    }

    @Test
    fun `no external storage available when only the primary volume is reported`() {
        assertFalse(isExternalStorageAvailable(listOf(File("/primary"))))
    }

    @Test
    fun `no external storage available when the second volume is null (unmounted)`() {
        assertFalse(isExternalStorageAvailable(listOf(File("/primary"), null)))
    }

    @Test
    fun `external storage available when a real second volume is present`() {
        assertTrue(isExternalStorageAvailable(listOf(File("/primary"), File("/sdcard1"))))
    }

    @Test
    fun `resolves to internal dir when internal is preferred regardless of external availability`() {
        val internal = File("/internal")
        val external = listOf(File("/primary"), File("/sdcard1"))
        assertEquals(internal, resolveDatabaseDir(StorageLocation.INTERNAL, internal, external))
    }

    @Test
    fun `resolves to the external dir when external is preferred and available`() {
        val internal = File("/internal")
        val sdCard = File("/sdcard1")
        val external = listOf(File("/primary"), sdCard)
        assertEquals(sdCard, resolveDatabaseDir(StorageLocation.EXTERNAL, internal, external))
    }

    @Test
    fun `falls back to internal when external is preferred but not available`() {
        val internal = File("/internal")
        assertEquals(internal, resolveDatabaseDir(StorageLocation.EXTERNAL, internal, emptyList()))
    }
}
