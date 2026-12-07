package com.essensor.capture

import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.core.os.LocaleListCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import com.essensor.capture.onboarding.OnboardingPrefs
import com.essensor.capture.settings.SettingsPrefs
import com.essensor.capture.settings.StorageLocation
import com.essensor.capture.settings.StoragePrefs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SettingsFlowTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    @get:Rule
    val permissionRule: GrantPermissionRule = GrantPermissionRule.grant(*PermissionsUtil.required())

    private var scenario: ActivityScenario<MainActivity>? = null

    @After
    fun closeScenario() {
        scenario?.close()
        scenario = null
        // A confirmed storage move leaves the process-wide store closed for
        // the restart the app asks for; the next tests run in this process.
        SleepStore.get(ApplicationProvider.getApplicationContext()).reopenAfterFailedMove()
    }

    @Before
    fun resetState() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        OnboardingPrefs.setCompleted(context)
        context.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE)
            .edit()
            .clear()
            .apply()
        context.getSharedPreferences("storage", android.content.Context.MODE_PRIVATE)
            .edit()
            .clear()
            .apply()
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.getEmptyLocaleList())
    }

    @Test
    fun sensorPairButtonOpensThePairScreen() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        composeRule.awaitText(context.getString(R.string.nav_settings))

        composeRule.onNodeWithText(context.getString(R.string.nav_settings)).performClick()
        composeRule.awaitText(context.getString(R.string.settings_language_title))
        composeRule.onNodeWithTag("sensorPairButton").performScrollTo().performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("sensorPairScreen").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun tappingSettingsTabShowsAllSections() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        composeRule.awaitText(context.getString(R.string.nav_settings))

        composeRule.onNodeWithText(context.getString(R.string.nav_settings)).performClick()

        composeRule.awaitText(context.getString(R.string.settings_language_title))
        composeRule.onNodeWithText(context.getString(R.string.settings_thresholds_title)).assertExists()
        composeRule.onNodeWithTag("sensorCard").assertExists()
        composeRule.onNodeWithText(context.getString(R.string.settings_group_night)).assertExists()
        composeRule.onNodeWithText(context.getString(R.string.settings_group_app)).assertExists()
        composeRule.onNodeWithText(context.getString(R.string.settings_local_data)).performScrollTo().assertExists()
    }

    @Test
    fun editingHrMinThresholdPersistsToSettingsPrefs() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        composeRule.awaitText(context.getString(R.string.nav_settings))
        composeRule.onNodeWithText(context.getString(R.string.nav_settings)).performClick()
        composeRule.awaitText(context.getString(R.string.settings_thresholds_title))
        composeRule.onNodeWithText(context.getString(R.string.settings_thresholds_title)).performClick()
        composeRule.awaitText(context.getString(R.string.settings_hr_min_label))

        composeRule.onNodeWithText(context.getString(R.string.settings_hr_min_label))
            .performTextClearance()
        composeRule.onNodeWithText(context.getString(R.string.settings_hr_min_label))
            .performTextInput("45")
        composeRule.waitForIdle()

        // The write is now debounced by 500ms (SettingsThresholdsScreen.kt) so a
        // half-typed value doesn't get persisted as a live threshold.
        // waitForIdle() only synchronizes recomposition/Espresso idling
        // resources, not a suspended delay() inside a LaunchedEffect, so it
        // returns immediately without the write having happened yet. A
        // real, documented sleep is the simplest way to wait out that delay
        // in an instrumented test.
        Thread.sleep(600)

        assertEquals(45, SettingsPrefs.getHrMin(context))
    }

    @Test
    fun selectingItalianFromSettingsSwitchesOnScreenTextToItalian() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        composeRule.awaitText(context.getString(R.string.nav_settings))
        composeRule.onNodeWithText(context.getString(R.string.nav_settings)).performClick()
        composeRule.awaitText(context.getString(R.string.settings_language_title))
        composeRule.onNodeWithText(context.getString(R.string.settings_language_title)).performClick()
        composeRule.awaitText("Italiano 🇮🇹")

        composeRule.onNodeWithText("Italiano 🇮🇹").performClick()
        composeRule.waitForIdle()

        // AppCompatDelegate.setApplicationLocales() inside LanguagePicker's
        // click handler triggers an immediate recompose of this same
        // Activity, so the sub-screen's own title should already read
        // "Lingua" instead of "Language" by the time waitForIdle() returns.
        // Still poll defensively, matching the codebase's established
        // pattern of never asserting right after waitForIdle() alone.
        composeRule.awaitText("Lingua")
        composeRule.onNodeWithText("Lingua").assertExists()

        // Go back to the category menu (system back, since this app has no
        // TopAppBar/back button anywhere) and confirm the *whole app*
        // switched language, not just this one screen's own title -- this
        // is what the original single-screen version of this test verified
        // by checking sibling section titles that lived on the same screen.
        Espresso.pressBack()
        composeRule.awaitText("Battito e respiro")
        composeRule.onNodeWithText("Battito e respiro").assertExists()
        composeRule.onNodeWithText("La notte").assertExists()
    }

    @Test
    fun hrMinThresholdSurvivesActivityRecreation() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        composeRule.awaitText(context.getString(R.string.nav_settings))
        composeRule.onNodeWithText(context.getString(R.string.nav_settings)).performClick()
        composeRule.awaitText(context.getString(R.string.settings_thresholds_title))
        composeRule.onNodeWithText(context.getString(R.string.settings_thresholds_title)).performClick()
        composeRule.awaitText(context.getString(R.string.settings_hr_min_label))

        composeRule.onNodeWithText(context.getString(R.string.settings_hr_min_label))
            .performTextClearance()
        composeRule.onNodeWithText(context.getString(R.string.settings_hr_min_label))
            .performTextInput("52")
        composeRule.waitForIdle()
        // Wait out the same debounce as above so the write actually lands
        // in SharedPreferences before we recreate (and destroy) the
        // Activity holding the pending LaunchedEffect.
        Thread.sleep(600)
        assertEquals(52, SettingsPrefs.getHrMin(context))

        scenario!!.recreate()

        // NavHostController saves and restores its own back stack across
        // recreation (it's inherently Saveable, independent of the
        // `startDestination` passed to SleepMasterNavHost) -- confirmed by
        // dumping the semantics tree here during development: recreation
        // lands directly back on this same Thresholds sub-screen, not on
        // Home. That's a real behavior difference from the old flat
        // SettingsScreen: back then this same restoration always landed on
        // one of the four bottom-tab routes, so the bottom bar (and its
        // "Home" label) was always visible regardless -- with a pushed,
        // non-bottom-tab sub-screen the bar disappears instead, so the
        // distinction is observable for the first time here.
        composeRule.awaitText(context.getString(R.string.settings_hr_min_label))

        // The persisted value survived the recreation both in the
        // underlying SharedPreferences and in what the recreated
        // SettingsThresholdsScreen reads back into its initial text field state.
        assertEquals(52, SettingsPrefs.getHrMin(context))
        composeRule.onNodeWithText("52").assertExists()
    }

    @Test
    fun tappingDataStorageRowShowsPickerAndConfirmingMigrationShowsRestartPrompt() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        composeRule.awaitText(context.getString(R.string.nav_settings))

        composeRule.onNodeWithText(context.getString(R.string.nav_settings)).performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("settingsCategory-storage").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("settingsCategory-storage").performClick()
        composeRule.awaitText(context.getString(R.string.settings_storage_title))

        // Default is Internal; tapping External prompts for confirmation
        // before touching anything (a real file copy, not a cheap flip).
        composeRule.onNodeWithTag("storageLocation-EXTERNAL").performClick()
        composeRule.awaitText(context.getString(R.string.settings_storage_migrate_confirm_title))
        composeRule.onNodeWithTag("storageMigrateConfirm").performClick()

        // Migration runs on Dispatchers.IO; wait for the restart dialog
        // rather than assuming it's instantaneous.
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("storageRestartNow").fetchSemanticsNodes().isNotEmpty()
        }

        // Deliberately does NOT tap "storageRestartNow": that triggers
        // Runtime.getRuntime().exit(0), which would kill this instrumented
        // test's own process (same process as the app under test).
        assertEquals(StorageLocation.EXTERNAL, StoragePrefs.getStorageLocation(context))
    }
}

/**
 * Polls until at least one node with [text] exists. Used instead of
 * `waitForIdle()` before any data-dependent assertion, matching the helper
 * already used in HistoryFlowTest.
 */
private fun ComposeTestRule.awaitText(text: String, substring: Boolean = false) {
    waitUntil(timeoutMillis = 5_000) {
        onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()
    }
}
