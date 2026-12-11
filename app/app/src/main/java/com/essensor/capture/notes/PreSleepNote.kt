package com.essensor.capture.notes

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * One night's optional pre-sleep checklist, keyed by calendar day rather than
 * a session id: sessions are only confirmed retroactively (see
 * SessionDetector's debounce), so there is no session.id yet when the user
 * fills this in the evening. A day with no row here means "never filled" --
 * distinct from a row that exists with every field false ("filled, nothing
 * applied") -- and is excluded from correlations either way (see
 * history/NoteCorrelation.kt), so in practice the app never persists an
 * all-false row: PreSleepNoteCard only upserts once the user touches a toggle.
 */
@Entity(tableName = "pre_sleep_notes")
data class PreSleepNote(
    @PrimaryKey val epochDay: Long,
    val caffeine: Boolean = false,
    val alcohol: Boolean = false,
    val exercise: Boolean = false,
    val screenTime: Boolean = false,
    val stress: Boolean = false,
    val melatonin: Boolean = false,
    // Pets slept on the bed: also changes how that night's stages are read
    // (staging/PetsWakeFilter), so toggling it restages the night.
    val pets: Boolean = false,
)

enum class ChecklistItem { CAFFEINE, ALCOHOL, EXERCISE, SCREEN_TIME, STRESS, MELATONIN, PETS }

fun PreSleepNote.isSet(item: ChecklistItem): Boolean = when (item) {
    ChecklistItem.CAFFEINE -> caffeine
    ChecklistItem.ALCOHOL -> alcohol
    ChecklistItem.EXERCISE -> exercise
    ChecklistItem.SCREEN_TIME -> screenTime
    ChecklistItem.STRESS -> stress
    ChecklistItem.MELATONIN -> melatonin
    ChecklistItem.PETS -> pets
}

/** Flips exactly the field for [item], leaving the others untouched. */
fun PreSleepNote.toggled(item: ChecklistItem): PreSleepNote = when (item) {
    ChecklistItem.CAFFEINE -> copy(caffeine = !caffeine)
    ChecklistItem.ALCOHOL -> copy(alcohol = !alcohol)
    ChecklistItem.EXERCISE -> copy(exercise = !exercise)
    ChecklistItem.SCREEN_TIME -> copy(screenTime = !screenTime)
    ChecklistItem.STRESS -> copy(stress = !stress)
    ChecklistItem.MELATONIN -> copy(melatonin = !melatonin)
    ChecklistItem.PETS -> copy(pets = !pets)
}
