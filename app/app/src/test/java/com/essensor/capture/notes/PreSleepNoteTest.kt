package com.essensor.capture.notes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PreSleepNoteTest {

    @Test
    fun `a fresh note has every item unset`() {
        val note = PreSleepNote(epochDay = 100L)
        for (item in ChecklistItem.entries) {
            assertFalse(note.isSet(item))
        }
    }

    @Test
    fun `toggled flips only the targeted item`() {
        val note = PreSleepNote(epochDay = 100L)
        val toggled = note.toggled(ChecklistItem.ALCOHOL)
        assertTrue(toggled.isSet(ChecklistItem.ALCOHOL))
        for (item in ChecklistItem.entries.filter { it != ChecklistItem.ALCOHOL }) {
            assertFalse(toggled.isSet(item))
        }
    }

    @Test
    fun `toggled twice returns to the original value`() {
        val note = PreSleepNote(epochDay = 100L, stress = true)
        val backAndForth = note.toggled(ChecklistItem.STRESS).toggled(ChecklistItem.STRESS)
        assertEquals(note, backAndForth)
    }

    @Test
    fun `isSet reads the matching field for every item`() {
        val note = PreSleepNote(
            epochDay = 100L,
            caffeine = true,
            alcohol = false,
            exercise = true,
            screenTime = false,
            stress = true,
        )
        assertTrue(note.isSet(ChecklistItem.CAFFEINE))
        assertFalse(note.isSet(ChecklistItem.ALCOHOL))
        assertTrue(note.isSet(ChecklistItem.EXERCISE))
        assertFalse(note.isSet(ChecklistItem.SCREEN_TIME))
        assertTrue(note.isSet(ChecklistItem.STRESS))
    }
}
