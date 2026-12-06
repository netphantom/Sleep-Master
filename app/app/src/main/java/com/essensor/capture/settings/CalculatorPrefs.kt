package com.essensor.capture.settings

import android.content.Context
import com.essensor.capture.calculator.TimeFormat

private const val PREFS_NAME = "calculator"
private const val KEY_TIME_FORMAT = "time_format"
private const val KEY_FALL_ASLEEP_MINUTES = "fall_asleep_minutes"
private const val KEY_CYCLE_MINUTES = "cycle_minutes"
private const val KEY_CYCLE_COUNT = "cycle_count"
private const val KEY_SHOW_ESTIMATED_SLEEP_LENGTH = "show_estimated_sleep_length"
private const val KEY_SHOW_NUMBER_OF_CYCLES = "show_number_of_cycles"

private const val DEFAULT_FALL_ASLEEP_MINUTES = 15
private const val DEFAULT_CYCLE_MINUTES = 90
private const val DEFAULT_CYCLE_COUNT = 6

object CalculatorPrefs {
    fun getTimeFormat(context: Context): TimeFormat =
        TimeFormat.valueOf(prefs(context).getString(KEY_TIME_FORMAT, TimeFormat.AUTO.name)!!)

    fun setTimeFormat(context: Context, format: TimeFormat) {
        prefs(context).edit().putString(KEY_TIME_FORMAT, format.name).apply()
    }

    fun getFallAsleepMinutes(context: Context): Int =
        prefs(context).getInt(KEY_FALL_ASLEEP_MINUTES, DEFAULT_FALL_ASLEEP_MINUTES)

    fun setFallAsleepMinutes(context: Context, minutes: Int) {
        prefs(context).edit().putInt(KEY_FALL_ASLEEP_MINUTES, minutes).apply()
    }

    fun getCycleMinutes(context: Context): Int =
        prefs(context).getInt(KEY_CYCLE_MINUTES, DEFAULT_CYCLE_MINUTES)

    fun setCycleMinutes(context: Context, minutes: Int) {
        prefs(context).edit().putInt(KEY_CYCLE_MINUTES, minutes).apply()
    }

    fun getCycleCount(context: Context): Int =
        prefs(context).getInt(KEY_CYCLE_COUNT, DEFAULT_CYCLE_COUNT)

    fun setCycleCount(context: Context, count: Int) {
        prefs(context).edit().putInt(KEY_CYCLE_COUNT, count).apply()
    }

    fun getShowEstimatedSleepLength(context: Context): Boolean =
        prefs(context).getBoolean(KEY_SHOW_ESTIMATED_SLEEP_LENGTH, false)

    fun setShowEstimatedSleepLength(context: Context, show: Boolean) {
        prefs(context).edit().putBoolean(KEY_SHOW_ESTIMATED_SLEEP_LENGTH, show).apply()
    }

    fun getShowNumberOfCycles(context: Context): Boolean =
        prefs(context).getBoolean(KEY_SHOW_NUMBER_OF_CYCLES, false)

    fun setShowNumberOfCycles(context: Context, show: Boolean) {
        prefs(context).edit().putBoolean(KEY_SHOW_NUMBER_OF_CYCLES, show).apply()
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
