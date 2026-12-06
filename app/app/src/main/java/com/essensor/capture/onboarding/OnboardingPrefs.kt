package com.essensor.capture.onboarding

import android.content.Context

private const val PREFS_NAME = "onboarding"
private const val KEY_COMPLETED = "completed"
private const val KEY_WELCOME_SHOWN = "welcome_shown"

object OnboardingPrefs {
    fun isCompleted(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_COMPLETED, false)

    fun setCompleted(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_COMPLETED, true)
            .apply()
    }

    /** The "Welcome to SleepMaster" popup on Home shows once ever, not once per launch. */
    fun isWelcomeShown(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_WELCOME_SHOWN, false)

    fun setWelcomeShown(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_WELCOME_SHOWN, true)
            .apply()
    }
}
