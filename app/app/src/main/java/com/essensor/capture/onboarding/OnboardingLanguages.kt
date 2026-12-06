package com.essensor.capture.onboarding

/** A language's own native name is locale-invariant, so this is not a string resource. */
data class OnboardingLanguage(val tag: String, val nativeName: String, val flag: String)

val ONBOARDING_LANGUAGES = listOf(
    OnboardingLanguage("it", "Italiano", "🇮🇹"),
    OnboardingLanguage("en", "English", "🇬🇧"),
    OnboardingLanguage("de", "Deutsch", "🇩🇪"),
    OnboardingLanguage("es", "Español", "🇪🇸"),
    OnboardingLanguage("fr", "Français", "🇫🇷"),
)
