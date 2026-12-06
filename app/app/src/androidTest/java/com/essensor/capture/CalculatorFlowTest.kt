package com.essensor.capture

import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.core.os.LocaleListCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import com.essensor.capture.onboarding.OnboardingPrefs
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CalculatorFlowTest {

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
        context.getSharedPreferences("calculator", android.content.Context.MODE_PRIVATE)
            .edit()
            .clear()
            .apply()
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.getEmptyLocaleList())
    }

    @Test
    fun tappingCalculatorTabShowsBothModes() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        composeRule.awaitText(context.getString(R.string.nav_calculator))

        composeRule.onNodeWithText(context.getString(R.string.nav_calculator)).performClick()

        composeRule.awaitText(context.getString(R.string.calculator_mode_bedtime))
        composeRule.onNodeWithText(context.getString(R.string.calculator_mode_wake)).assertExists()
        composeRule.onNodeWithText(context.getString(R.string.calculator_calculate_bedtime)).assertExists()
    }

    @Test
    fun calculatingBedtimeWithDefaultTimeShowsResultsGrid() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        composeRule.awaitText(context.getString(R.string.nav_calculator))
        composeRule.onNodeWithText(context.getString(R.string.nav_calculator)).performClick()
        composeRule.awaitText(context.getString(R.string.calculator_calculate_bedtime))

        // Bedtime is the default mode and the wheel picker seeds itself with a
        // default value on composition -- this deliberately never scrolls/swipes
        // the picker (its exact scroll/semantics API wasn't verified with the
        // same certainty as the rest of the library), only confirms the default
        // value actually flows from the picker into suggestedBedtimes().
        composeRule.onNodeWithText(context.getString(R.string.calculator_calculate_bedtime)).performClick()

        // Same reasoning as calculatingWakeTimeShowsResultsGrid: default
        // CalculatorPrefs.cycleCount of 6 (reset by @Before), so exactly 6
        // result cards must render.
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("calculatorResultCard").fetchSemanticsNodes().size == 6
        }
        composeRule.onAllNodesWithTag("calculatorResultCard").assertCountEquals(6)
        // 5 cycles is starred; with no nights the time to fall asleep is the default.
        composeRule.onAllNodesWithTag("calculatorResultBest").assertCountEquals(1)
        composeRule.onNodeWithTag("calculatorLatency").assertExists()
    }

    @Test
    fun calculatingWakeTimeShowsResultsGrid() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        composeRule.awaitText(context.getString(R.string.nav_calculator))
        composeRule.onNodeWithText(context.getString(R.string.nav_calculator)).performClick()
        composeRule.awaitText(context.getString(R.string.calculator_mode_wake))

        composeRule.onNodeWithText(context.getString(R.string.calculator_mode_wake)).performClick()
        composeRule.awaitText(context.getString(R.string.calculator_calculate_wake))
        composeRule.onNodeWithText(context.getString(R.string.calculator_calculate_wake)).performClick()

        // The exact suggested times depend on the device's current wall-clock
        // time, so this asserts the deterministic part instead: with the
        // default CalculatorPrefs.cycleCount of 6 (reset by @Before, since no
        // Settings edit happened in this test), exactly 6 result cards must
        // render, tagged "calculatorResultCard" in CalculatorScreen.kt.
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("calculatorResultCard").fetchSemanticsNodes().size == 6
        }
        composeRule.onAllNodesWithTag("calculatorResultCard").assertCountEquals(6)
    }

    @Test
    fun editingCycleCountInSettingsChangesResultsGridSize() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        composeRule.awaitText(context.getString(R.string.nav_settings))
        composeRule.onNodeWithText(context.getString(R.string.nav_settings)).performClick()
        // "Calculator" is ambiguous by text alone as soon as the Settings menu
        // is on screen: settings_calculator_title (the menu row) and
        // nav_calculator (the bottom-nav tab) are the same string in English,
        // and both are clickable -- the row is found by its testTag instead.
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("settingsCategory-calculator").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("settingsCategory-calculator").performClick()
        composeRule.awaitText(context.getString(R.string.settings_calculator_cycle_count_label))

        composeRule.onNodeWithText(context.getString(R.string.settings_calculator_cycle_count_label))
            .performTextClearance()
        composeRule.onNodeWithText(context.getString(R.string.settings_calculator_cycle_count_label))
            .performTextInput("3")
        composeRule.waitForIdle()

        // Same debounce as SettingsFlowTest.editingHrMinThresholdPersistsToSettingsPrefs:
        // the write to CalculatorPrefs is debounced by 500ms in SettingsCalculatorScreen.kt.
        Thread.sleep(600)

        // The cycle-count field above is still focused with the IME showing,
        // so a bare pressBack() would only dismiss the keyboard instead of
        // popping the nav back stack -- close it explicitly first.
        Espresso.closeSoftKeyboard()
        composeRule.waitForIdle()

        // Back to the category menu (system back, no TopAppBar anywhere in this
        // app) so the bottom nav bar reappears -- it's hidden on pushed
        // sub-screens. Once back on the menu, "Calculator" is ambiguous by text
        // alone (the menu row and the bottom-nav tab share the same string in
        // English, and both are clickable now), so the tab is found by its
        // testTag instead.
        Espresso.pressBack()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("navTab-calculator").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("navTab-calculator").performClick()
        composeRule.awaitText(context.getString(R.string.calculator_mode_wake))
        composeRule.onNodeWithText(context.getString(R.string.calculator_mode_wake)).performClick()
        composeRule.awaitText(context.getString(R.string.calculator_calculate_wake))
        composeRule.onNodeWithText(context.getString(R.string.calculator_calculate_wake)).performClick()

        // Proves the Settings write and the Calculator read are genuinely
        // wired to the same persisted CalculatorPrefs value: if this test
        // still saw the default cycleCount of 6, the grid would render 6
        // cards instead of the 3 written above.
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("calculatorResultCard").fetchSemanticsNodes().size == 3
        }
        composeRule.onAllNodesWithTag("calculatorResultCard").assertCountEquals(3)
    }

    @Test
    fun settingsScreenShowsCalculatorSection() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        composeRule.awaitText(context.getString(R.string.nav_settings))

        composeRule.onNodeWithText(context.getString(R.string.nav_settings)).performClick()

        // See editingCycleCountInSettingsChangesResultsGridSize for why this
        // is found by testTag rather than text.
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("settingsCategory-calculator").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("settingsCategory-calculator").performClick()

        composeRule.awaitText(context.getString(R.string.settings_calculator_cycle_minutes_label))
        // The time to fall asleep is measured now: no longer a setting.
        composeRule.onNodeWithText(context.getString(R.string.settings_calculator_cycle_minutes_label)).assertExists()
        composeRule.onAllNodesWithText("fall asleep", substring = true, ignoreCase = true).assertCountEquals(0)
    }
}

private fun ComposeTestRule.awaitText(text: String, substring: Boolean = false) {
    waitUntil(timeoutMillis = 5_000) {
        onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()
    }
}
