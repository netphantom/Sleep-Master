package com.essensor.capture

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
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
class HomeFlowTest {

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
        // Also mark the welcome popup as already seen by default, so the tests
        // below (none of which are about the popup itself) aren't at the mercy
        // of whatever "welcome_shown" happened to be left over from a previous
        // test run -- welcomePopupShowsOnceThenNeverAgain explicitly clears
        // this back to unseen for its own purposes.
        OnboardingPrefs.setWelcomeShown(context)
        SleepDatabase.getInstance(context).clearAllTables()
    }

    @Test
    fun nightScreenShowsEmptyStateAndNavigationWhenNoNightsRecorded() {
        scenario = ActivityScenario.launch(MainActivity::class.java)

        composeRule.awaitTag("nightModeEmpty")
        composeRule.onNodeWithTag("nightScreen").assertExists()
        composeRule.onNodeWithTag("navTab-home").assertExists()
        composeRule.onNodeWithTag("endSessionButton").assertDoesNotExist()
    }

    @Test
    fun nightScreenShowsTheLastSleepAfterWakingUp() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val database = SleepDatabase.getInstance(context)
        // 8 h ending an hour ago: a main sleep (not a nap), well before "before sleep" opens.
        val endMs = System.currentTimeMillis() - 3_600_000L
        runBlocking {
            database.sleepSessionDao().insert(SleepSession(startMs = endMs - 8 * 3_600_000L, endMs = endMs))
        }

        scenario = ActivityScenario.launch(MainActivity::class.java)

        composeRule.awaitTag("nightModeAfter")
        composeRule.onNodeWithText(context.getString(R.string.night_last_sleep)).assertExists()
        // No stages were computed: an empty ring with the explanation, never a 0.
        composeRule.onNodeWithTag("scoreInsufficient").assertExists()
        composeRule.onNodeWithTag("endSessionButton").assertDoesNotExist()
    }

    @Test
    fun endingTheNightClosesTheOngoingSessionInTheDatabase() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val database = SleepDatabase.getInstance(context)
        val startMs = System.currentTimeMillis() - 30 * 60_000L
        runBlocking {
            database.sleepSessionDao().insert(SleepSession(startMs = startMs, endMs = null))
        }

        scenario = ActivityScenario.launch(MainActivity::class.java)
        composeRule.awaitTag("nightModeInBed")
        // The button is enabled once the service is bound, so endSession() reaches it.
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithTag("endSessionButton").assertIsEnabled() }.isSuccess
        }
        composeRule.onNodeWithTag("endSessionButton").performScrollTo().performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            runBlocking { database.sleepSessionDao().getOngoing() == null }
        }
    }

    @Test
    fun togglingATonightNoteItemPersistsItToTheDatabase() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val database = SleepDatabase.getInstance(context)
        // Without habits "before sleep" opens 12 h after the last main sleep ended.
        val endMs = System.currentTimeMillis() - 13 * 3_600_000L
        runBlocking {
            database.sleepSessionDao().insert(SleepSession(startMs = endMs - 8 * 3_600_000L, endMs = endMs))
        }
        scenario = ActivityScenario.launch(MainActivity::class.java)
        composeRule.awaitTag("nightModeBefore")

        composeRule.onNodeWithTag("notesToggle-CAFFEINE").performScrollTo().performClick()
        composeRule.onNodeWithTag("notesToggle-CAFFEINE").assertIsSelected()

        // Reading the DAO proves the toggle was written, not just displayed.
        val tonight = nightOf(System.currentTimeMillis(), java.time.ZoneId.systemDefault()).toEpochDay()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runBlocking { database.preSleepNoteDao().getByDay(tonight)?.caffeine == true }
        }
    }

    @Test
    fun welcomePopupShowsOnceThenNeverAgain() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        // Override the @Before default (already-seen) to test the actual
        // first-time behavior.
        context.getSharedPreferences("onboarding", android.content.Context.MODE_PRIVATE)
            .edit()
            .putBoolean("welcome_shown", false)
            .apply()

        scenario = ActivityScenario.launch(MainActivity::class.java)
        composeRule.awaitText(context.getString(R.string.onboarding_intro_title))
        composeRule.onNodeWithText(context.getString(R.string.onboarding_intro_body)).assertExists()

        composeRule.onNodeWithText(context.getString(R.string.onboarding_welcome_dismiss)).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(context.getString(R.string.onboarding_intro_title)).assertDoesNotExist()

        // Simulates the next app launch: recreating the Activity re-runs
        // MainActivity.onCreate(), which re-reads OnboardingPrefs fresh --
        // the dismissal above must have persisted, not just cleared in-memory
        // Compose state, or the popup would reappear here.
        scenario?.recreate()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("nightScreen").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText(context.getString(R.string.onboarding_intro_title)).assertDoesNotExist()
    }
}

private fun ComposeTestRule.awaitText(text: String, substring: Boolean = false) {
    waitUntil(timeoutMillis = 5_000) {
        onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()
    }
}

private fun ComposeTestRule.awaitTag(tag: String) {
    waitUntil(timeoutMillis = 10_000) {
        onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    }
}
