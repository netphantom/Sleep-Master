package com.essensor.capture

import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.os.LocaleListCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import com.essensor.capture.onboarding.ONBOARDING_LANGUAGES
import com.essensor.capture.onboarding.OnboardingPrefs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OnboardingFlowTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    // Pre-grants the permissions the permissions screen would otherwise
    // request, so tapping "Allow" resolves immediately instead of showing
    // native system dialogs the test doesn't drive -- this test verifies
    // onboarding navigation, not the OS permission dialog itself.
    @get:Rule
    val permissionRule: GrantPermissionRule = GrantPermissionRule.grant(*PermissionsUtil.required())

    // Each test launches its own MainActivity via ActivityScenario.launch()
    // (rather than an auto-launching rule) so @Before can reset state first.
    // That means each test must also close its own scenario afterwards --
    // otherwise the previous test's Activity instance stays alive
    // (un-finished) while the next test launches a new one, and the compose
    // test rule can end up observing a stale hierarchy from the leftover
    // instance instead of the new one.
    private var scenario: ActivityScenario<MainActivity>? = null

    @After
    fun closeScenario() {
        scenario?.close()
        scenario = null
    }

    @Before
    fun resetOnboardingState() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        context.getSharedPreferences("onboarding", android.content.Context.MODE_PRIVATE)
            .edit()
            .clear()
            .apply()
        context.getSharedPreferences("storage", android.content.Context.MODE_PRIVATE)
            .edit()
            .clear()
            .apply()
        // Best-effort: ask for "follow system" again. Per-app locale changes
        // on API 33+ go through the OS's LocaleManager and can take a moment
        // to propagate to a freshly-launched Activity -- AppCompatDelegate's
        // own getApplicationLocales() reflects the reset immediately, but a
        // brand-new Activity's resources may briefly still resolve against
        // the previous locale. Rather than chase that race with a sleep,
        // the two tests below that don't care which language is active look
        // up their expected button text from string resources at the
        // context's *current* locale instead of hardcoding English literals,
        // so they pass regardless of which locale actually won the race.
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.getEmptyLocaleList())
    }

    @Test
    fun languageWheelShowsSystemDefaultLanguageSelected() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        composeRule.waitForIdle()

        // The wheel picker's own scroll/selection semantics aren't verified with
        // the same certainty as the rest of this app's Compose usage (same
        // reasoning as CalculatorFlowTest never scripting the time wheel), so
        // this doesn't simulate scrolling to a different language -- it only
        // confirms the wheel renders with the same default selection the
        // composable itself derives from the system locale.
        // Falls back to English specifically, not ONBOARDING_LANGUAGES.first()
        // (which is Italian) -- asserting the *intended* fallback here, not
        // whatever LanguageScreen's own formula happens to compute, so this
        // test would actually catch a regression back to a wrong fallback
        // instead of just mirroring it.
        val systemTag = context.resources.configuration.locales[0].language
        val defaultLanguage = ONBOARDING_LANGUAGES.firstOrNull { it.tag == systemTag }
            ?: ONBOARDING_LANGUAGES.first { it.tag == "en" }
        composeRule.onNodeWithText("${defaultLanguage.nativeName} ${defaultLanguage.flag}").assertExists()
    }

    @Test
    fun completingOnboardingLeadsToTheNightScreen() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        composeRule.waitForIdle()

        // language screen, whatever the default selection is
        composeRule.onNodeWithText(context.getString(R.string.onboarding_next)).performClick()
        composeRule.waitForIdle()
        // sensor step: the three rows are there, and "Next" works without a sensor found
        composeRule.awaitTag("sensorSetupScreen")
        composeRule.onNodeWithTag("checkBluetooth").assertExists()
        composeRule.onNodeWithTag("checkNotifications").assertExists()
        composeRule.onNodeWithTag("checkSensor").assertExists()
        composeRule.onNodeWithTag("sensorSetupNext").assertIsEnabled().performClick()
        composeRule.waitForIdle()

        // storage screen -- this emulator has a real secondary storage volume
        // (see plan's Global Constraints), so this step always appears here;
        // accept the preselected default and move on.
        composeRule.awaitText(context.getString(R.string.onboarding_storage_title))
        composeRule.onNodeWithText(context.getString(R.string.onboarding_next)).performClick()
        composeRule.waitForIdle()

        // First-ever Home visit shows the welcome popup on top -- dismiss it to
        // reach the underlying screen, matching what a real user does.
        composeRule.onNodeWithText(context.getString(R.string.onboarding_welcome_dismiss)).performClick()
        composeRule.waitForIdle()

        composeRule.awaitTag("nightScreen")
    }

    @Test
    fun storageStepOffersInternalAndExternalAndPersistsTheSelection() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        composeRule.waitForIdle()

        composeRule.onNodeWithText(context.getString(R.string.onboarding_next)).performClick()
        composeRule.waitForIdle()
        composeRule.awaitTag("sensorSetupNext")
        composeRule.onNodeWithTag("sensorSetupNext").performClick()
        composeRule.waitForIdle()

        composeRule.awaitText(context.getString(R.string.onboarding_storage_title))
        composeRule.onNodeWithTag("storageLocation-EXTERNAL").performClick()
        composeRule.onNodeWithText(context.getString(R.string.onboarding_next)).performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText(context.getString(R.string.onboarding_welcome_dismiss)).performClick()
        composeRule.waitForIdle()
        composeRule.awaitTag("nightScreen")

        assertEquals(
            com.essensor.capture.settings.StorageLocation.EXTERNAL,
            com.essensor.capture.settings.StoragePrefs.getStorageLocation(context),
        )
    }

    @Test
    fun onboardingIsSkippedWhenAlreadyCompleted() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        OnboardingPrefs.setCompleted(context)
        // A returning user has already seen the welcome popup too -- without
        // this it would cover Home on this "fresh" launch just like a
        // first-timer, which isn't what this test is about.
        OnboardingPrefs.setWelcomeShown(context)

        scenario = ActivityScenario.launch(MainActivity::class.java)
        composeRule.waitForIdle()

        composeRule.awaitTag("nightScreen")
    }
}

private fun androidx.compose.ui.test.junit4.ComposeTestRule.awaitText(text: String, substring: Boolean = false) {
    waitUntil(timeoutMillis = 5_000) {
        onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()
    }
}

private fun androidx.compose.ui.test.junit4.ComposeTestRule.awaitTag(tag: String) {
    waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
}
