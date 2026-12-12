package com.essensor.capture

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import com.essensor.capture.onboarding.OnboardingPrefs
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HistoryFlowTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    @get:Rule
    val permissionRule: GrantPermissionRule = GrantPermissionRule.grant(*PermissionsUtil.required())

    private var scenario: ActivityScenario<MainActivity>? = null

    @After
    fun closeScenario() {
        scenario?.close()
        scenario = null
    }

    @Before
    fun resetState() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        OnboardingPrefs.setCompleted(context)
        val database = SleepDatabase.getInstance(context)
        database.clearAllTables()
    }

    @Test
    fun tappingHistoryTabShowsEmptyStateWhenNoSessionsRecorded() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        composeRule.awaitText(context.getString(R.string.nav_history))

        composeRule.onNodeWithText(context.getString(R.string.nav_history)).performClick()

        // The history screen renders blank while the Room query is in flight,
        // so poll for the empty-state copy rather than assuming a single idle
        // pass is enough -- waitForIdle() does not wait on suspend DAO calls.
        composeRule.awaitText(context.getString(R.string.history_empty))
        composeRule.onNodeWithText(context.getString(R.string.history_empty)).assertExists()
    }

    @Test
    fun tappingASessionRowOpensItsNightDetail() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val database = SleepDatabase.getInstance(context)
        // A main sleep (longer than a nap), so the detail shows the score breakdown too.
        val endMs = System.currentTimeMillis() - 3_600_000L
        val startMs = endMs - 8 * 3_600_000L
        runBlocking {
            database.sleepSessionDao().insert(SleepSession(startMs = startMs, endMs = endMs))
        }

        scenario = ActivityScenario.launch(MainActivity::class.java)
        composeRule.awaitText(context.getString(R.string.nav_history))

        composeRule.onNodeWithText(context.getString(R.string.nav_history)).performClick()

        composeRule.openDay(nightOf(startMs, java.time.ZoneId.systemDefault()))
        composeRule.awaitTag("historyNightRow")
        composeRule.onNodeWithTag("historyNightRow").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("nightDetail").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("sleepWakeBand").assertExists()
        composeRule.onNodeWithTag("stageEstimate").assertExists()
        composeRule.onNodeWithTag("scoreBreakdown").performScrollTo().assertExists()
    }

    @Test
    fun tappingADayShowsItsNightAndNapsAndTappingAgainHidesThem() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val database = SleepDatabase.getInstance(context)
        val zone = java.time.ZoneId.systemDefault()
        val day = nightOf(System.currentTimeMillis(), zone).minusDays(1)
        val nightStart = day.atTime(23, 0).atZone(zone).toInstant().toEpochMilli()
        val napStart = day.atTime(15, 0).atZone(zone).toInstant().toEpochMilli()
        runBlocking {
            database.sleepSessionDao().insert(SleepSession(startMs = nightStart, endMs = nightStart + 8 * 3_600_000L))
            database.sleepSessionDao().insert(SleepSession(startMs = napStart, endMs = napStart + 30 * 60_000L))
        }

        scenario = ActivityScenario.launch(MainActivity::class.java)
        composeRule.awaitText(context.getString(R.string.nav_history))
        composeRule.onNodeWithText(context.getString(R.string.nav_history)).performClick()
        composeRule.awaitText(context.getString(R.string.history_pick_day))

        composeRule.openDay(day)
        composeRule.awaitTag("historyNightRow")
        composeRule.onNodeWithTag("historyNapRow").assertExists()

        composeRule.onNodeWithTag("calendarDay-${java.time.YearMonth.from(day)}-$day").performClick()
        composeRule.awaitText(context.getString(R.string.history_pick_day))
        composeRule.onNodeWithTag("historyNightRow").assertDoesNotExist()
    }

    @Test
    fun togglingAnEveningNoteInHistoryPersistsIt() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val database = SleepDatabase.getInstance(context)
        val tonight = nightOf(System.currentTimeMillis(), java.time.ZoneId.systemDefault())

        scenario = ActivityScenario.launch(MainActivity::class.java)
        composeRule.awaitText(context.getString(R.string.nav_history))
        composeRule.onNodeWithText(context.getString(R.string.nav_history)).performClick()

        composeRule.openDay(tonight)
        composeRule.awaitText(context.getString(R.string.notes_card_title_day))
        composeRule.onNodeWithTag("notesToggle-STRESS").performScrollTo().performClick()
        composeRule.onNodeWithTag("notesToggle-STRESS").assertIsSelected()

        // Reading the DAO proves the toggle was written for that evening, not just displayed.
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runBlocking { database.preSleepNoteDao().getByDay(tonight.toEpochDay())?.stress == true }
        }
    }

    @Test
    fun compareTabShowsBothPeriodsAndNoDifferenceWithoutNights() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        composeRule.awaitText(context.getString(R.string.nav_history))
        composeRule.onNodeWithText(context.getString(R.string.nav_history)).performClick()

        composeRule.awaitTag("historyTab-compare")
        composeRule.onNodeWithTag("historyTab-compare").performClick()

        composeRule.awaitTag("compareTable")
        composeRule.onNodeWithTag("compareToggle").assertExists()
        composeRule.onNodeWithTag("compareCurrent").assertExists()
        composeRule.onNodeWithTag("comparePrevious").assertExists()
        // Nothing on either side: no difference is computed against an empty period.
        composeRule.onAllNodesWithTag("compareDelta").assertCountEquals(0)
    }

    @Test
    fun notesAndTrendsTabShowsInsufficientDataBeforeThreeNightsAreLogged() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        composeRule.awaitText(context.getString(R.string.nav_history))
        composeRule.onNodeWithText(context.getString(R.string.nav_history)).performClick()

        composeRule.awaitTag("historyTab-notes")
        composeRule.onNodeWithTag("historyTab-notes").performClick()

        composeRule.awaitText(context.getString(R.string.trend_insufficient_data))
        // Every item is below the 3-night threshold with an empty database.
        composeRule.onAllNodesWithText(context.getString(R.string.trend_insufficient_data))
            .assertCountEquals(com.essensor.capture.notes.ChecklistItem.entries.size)
    }
}

/**
 * Polls until at least one node with [text] exists. Used instead of
 * `waitForIdle()` before any data-dependent assertion: `waitForIdle()`
 * synchronizes recomposition and Espresso idling resources, but not Room's
 * suspend DAO calls, so assertions placed right after it can race the query.
 */
private fun ComposeTestRule.awaitText(text: String, substring: Boolean = false) {
    waitUntil(timeoutMillis = 5_000) {
        onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()
    }
}

private fun ComposeTestRule.awaitTag(tag: String) {
    waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
}

/** Pages the calendar back to [date]'s month (it opens on the current one) and taps the day. */
private fun ComposeTestRule.openDay(date: java.time.LocalDate) {
    val month = java.time.YearMonth.from(date)
    var shown = java.time.YearMonth.now()
    while (shown.isAfter(month)) {
        onNodeWithTag("calendarPrev").performClick()
        shown = shown.minusMonths(1)
    }
    awaitTag("calendarDay-$month-$date")
    onNodeWithTag("calendarDay-$month-$date").performClick()
}
