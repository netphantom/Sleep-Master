package com.essensor.capture.settings

import android.content.Context

private const val PREFS_NAME = "settings"
private const val KEY_HR_MIN = "hr_min"
private const val KEY_HR_MAX = "hr_max"
private const val KEY_RR_MIN = "rr_min"
private const val KEY_RR_MAX = "rr_max"

private const val DEFAULT_HR_MIN = 40
private const val DEFAULT_HR_MAX = 100
private const val DEFAULT_RR_MIN = 8
private const val DEFAULT_RR_MAX = 20

object SettingsPrefs {
    fun getHrMin(context: Context): Int = prefs(context).getInt(KEY_HR_MIN, DEFAULT_HR_MIN)
    fun getHrMax(context: Context): Int = prefs(context).getInt(KEY_HR_MAX, DEFAULT_HR_MAX)
    fun getRrMin(context: Context): Int = prefs(context).getInt(KEY_RR_MIN, DEFAULT_RR_MIN)
    fun getRrMax(context: Context): Int = prefs(context).getInt(KEY_RR_MAX, DEFAULT_RR_MAX)

    fun setHrRange(context: Context, min: Int, max: Int) {
        prefs(context).edit().putInt(KEY_HR_MIN, min).putInt(KEY_HR_MAX, max).apply()
    }

    fun setRrRange(context: Context, min: Int, max: Int) {
        prefs(context).edit().putInt(KEY_RR_MIN, min).putInt(KEY_RR_MAX, max).apply()
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
