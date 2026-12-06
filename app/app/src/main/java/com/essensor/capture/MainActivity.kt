package com.essensor.capture

import android.graphics.Color
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.NightsStay
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.essensor.capture.calculator.CalculatorScreen
import com.essensor.capture.history.HistoryScreen
import com.essensor.capture.history.NightDetailScreen
import com.essensor.capture.home.NightScreen
import com.essensor.capture.onboarding.LanguageScreen
import com.essensor.capture.onboarding.OnboardingPrefs
import com.essensor.capture.onboarding.SensorSetupScreen
import com.essensor.capture.onboarding.onboardingSteps
import com.essensor.capture.onboarding.StorageScreen
import com.essensor.capture.settings.SettingsCalculatorScreen
import com.essensor.capture.settings.SettingsLanguageScreen
import com.essensor.capture.settings.SettingsScreen
import com.essensor.capture.settings.SettingsStorageScreen
import com.essensor.capture.settings.SettingsThresholdsScreen
import com.essensor.capture.ui.components.NightBackground
import com.essensor.capture.ui.theme.NightPalette
import com.essensor.capture.ui.theme.SleepMasterTheme

/**
 * The app's single Activity. Hosts a Compose NavHost: on first launch it
 * starts at the onboarding flow (language -> permissions), on every later
 * launch it starts directly at the home screen. The old "Welcome to
 * SleepMaster" onboarding step is now a once-ever popup on Home instead
 * (see WelcomeDialog/OnboardingPrefs.isWelcomeShown). Post-onboarding
 * routes (home/history/settings/calculator) are wrapped in a Scaffold with
 * a four-tab bottom NavigationBar; onboarding and the session-detail screen
 * have no bottom bar.
 */
class MainActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Always dark: light status/navigation icons over the night background.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        val startDestination = if (OnboardingPrefs.isCompleted(this)) "home" else "language"
        setContent {
            SleepMasterTheme {
                SleepMasterNavHost(startDestination = startDestination)
            }
        }
    }
}

private val BOTTOM_BAR_ROUTES = setOf("home", "history", "settings", "calculator")

@Composable
private fun SleepMasterNavHost(
    startDestination: String,
    navController: NavHostController = rememberNavController(),
) {
    val context = LocalContext.current
    val backStackEntry by navController.currentBackStackEntryAsState()
    // `route` is the registered pattern ("history?date={date}"), not the resolved
    // URL -- stripping the query part is required so the bottom-bar `currentRoute
    // == "history"` checks below still match once History gained an optional arg.
    val currentRoute = backStackEntry?.destination?.route?.substringBefore("?")

    val itemColors = NavigationBarItemDefaults.colors(
        selectedIconColor = NightPalette.Text,
        selectedTextColor = NightPalette.AccentLight,
        indicatorColor = NightPalette.Accent,
        unselectedIconColor = NightPalette.TextMuted,
        unselectedTextColor = NightPalette.TextMuted,
    )
    NightBackground {
    Scaffold(
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        contentColor = NightPalette.Text,
        bottomBar = {
            if (currentRoute in BOTTOM_BAR_ROUTES) {
                NavigationBar(containerColor = NightPalette.NavBar) {
                    // Each tab pops back to a canonical stack before pushing, so
                    // the back stack is always exactly [home] or [home, X] (X
                    // being whichever of history/settings/calculator was tapped
                    // last) and never accumulates. launchSingleTop alone would
                    // not do this: the `if` guard means the target is never
                    // already on top, so every switch used to push a new entry
                    // -- growing the stack and, worse, giving each new "home"
                    // entry a fresh ViewModelStore whose NightViewModel (bound
                    // service + polling loop) was never torn down. Deliberately
                    // no saveState/restoreState: that would retain stale
                    // History/NightDetail/Settings/Calculator ViewModels
                    // across visits.
                    NavigationBarItem(
                        selected = currentRoute == "home",
                        onClick = {
                            if (currentRoute != "home") {
                                navController.navigate("home") {
                                    popUpTo("home") { inclusive = true }
                                    launchSingleTop = true
                                }
                            }
                        },
                        icon = { Icon(Icons.Filled.NightsStay, contentDescription = null) },
                        label = { Text(stringResource(R.string.nav_home)) },
                        colors = itemColors,
                        modifier = Modifier.testTag("navTab-home"),
                    )
                    NavigationBarItem(
                        selected = currentRoute == "history",
                        onClick = {
                            if (currentRoute != "history") {
                                navController.navigate("history") {
                                    popUpTo("home") { inclusive = false }
                                    launchSingleTop = true
                                }
                            }
                        },
                        icon = { Icon(Icons.Filled.CalendarMonth, contentDescription = null) },
                        label = { Text(stringResource(R.string.nav_history)) },
                        colors = itemColors,
                        modifier = Modifier.testTag("navTab-history"),
                    )
                    NavigationBarItem(
                        selected = currentRoute == "calculator",
                        onClick = {
                            if (currentRoute != "calculator") {
                                navController.navigate("calculator") {
                                    popUpTo("home") { inclusive = false }
                                    launchSingleTop = true
                                }
                            }
                        },
                        icon = { Icon(Icons.Filled.Bedtime, contentDescription = null) },
                        label = { Text(stringResource(R.string.nav_calculator)) },
                        colors = itemColors,
                        modifier = Modifier.testTag("navTab-calculator"),
                    )
                    NavigationBarItem(
                        selected = currentRoute == "settings",
                        onClick = {
                            if (currentRoute != "settings") {
                                navController.navigate("settings") {
                                    popUpTo("home") { inclusive = false }
                                    launchSingleTop = true
                                }
                            }
                        },
                        icon = { Icon(Icons.Filled.Settings, contentDescription = null) },
                        label = { Text(stringResource(R.string.nav_settings)) },
                        colors = itemColors,
                        modifier = Modifier.testTag("navTab-settings"),
                    )
                }
            }
        },
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = startDestination,
            modifier = Modifier.padding(innerPadding),
        ) {
            composable("language") {
                LanguageScreen(onNext = { navController.navigate("sensorSetup") }, totalSteps = onboardingSteps(isExternalStorageAvailable(context)))
            }
            composable("sensorSetup") {
                SensorSetupScreen(totalSteps = onboardingSteps(isExternalStorageAvailable(context)), onDone = {
                    if (isExternalStorageAvailable(context)) {
                        navController.navigate("storage")
                    } else {
                        OnboardingPrefs.setCompleted(context)
                        navController.navigate("home") {
                            popUpTo("language") { inclusive = true }
                        }
                    }
                })
            }
            composable("storage") {
                StorageScreen(onNext = {
                    OnboardingPrefs.setCompleted(context)
                    navController.navigate("home") {
                        popUpTo("language") { inclusive = true }
                    }
                })
            }
            composable("home") {
                NightScreen(onOpenNight = { ids -> navController.navigate("nightDetail/$ids") })
            }
            composable(
                "history?date={date}",
                arguments = listOf(navArgument("date") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                }),
            ) {
                // The "date" arg is read directly out of HistoryViewModel's
                // SavedStateHandle (see HistoryViewModel), not passed down here --
                // that avoids a startup race between seeding it and the calendar's
                // own effects.
                HistoryScreen(onOpenNight = { ids -> navController.navigate("nightDetail/$ids") })
            }
            composable(
                "nightDetail/{sessionIds}",
                arguments = listOf(navArgument("sessionIds") { type = NavType.StringType }),
            ) { entry ->
                // Comma-joined ids of every session of the night (one for a nap).
                val ids = entry.arguments?.getString("sessionIds").orEmpty()
                    .split(',').mapNotNull { it.trim().toLongOrNull() }
                NightDetailScreen(sessionIds = ids, onBack = { navController.popBackStack() })
            }
            composable("settings") {
                SettingsScreen(
                    onLanguageClick = { navController.navigate("settingsLanguage") },
                    onThresholdsClick = { navController.navigate("settingsThresholds") },
                    onCalculatorClick = { navController.navigate("settingsCalculator") },
                    onStorageClick = { navController.navigate("settingsStorage") },
                    storageChoiceAvailable = isExternalStorageAvailable(context),
                )
            }
            composable("settingsLanguage") {
                SettingsLanguageScreen()
            }
            composable("settingsThresholds") {
                SettingsThresholdsScreen()
            }
            composable("settingsCalculator") {
                SettingsCalculatorScreen()
            }
            composable("settingsStorage") {
                SettingsStorageScreen()
            }
            composable("calculator") {
                CalculatorScreen()
            }
        }
    }
    }
}
