package com.essensor.capture.onboarding

import com.essensor.capture.ui.components.NightBackground

import ai.asleep.compose.wheelpicker.WheelPicker
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.NightsStay
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.os.LocaleListCompat
import com.essensor.capture.R

@Composable
fun LanguageScreen(onNext: () -> Unit, totalSteps: Int = 3) {
    val systemTag = LocalConfiguration.current.locales[0].language
    // Falls back to English specifically (matching the old LanguagePicker's own
    // "?: en" fallback), not to list index 0 -- ONBOARDING_LANGUAGES happens to
    // start with Italian, so an unsupported system locale would otherwise
    // silently default the wheel to Italian instead of English.
    val defaultIndex = ONBOARDING_LANGUAGES.indexOfFirst { it.tag == systemTag }
        .let { if (it == -1) ONBOARDING_LANGUAGES.indexOfFirst { language -> language.tag == "en" } else it }

    NightBackground(blobs = true) {
        Column(
            modifier = Modifier.fillMaxSize().padding(16.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                StepIndicator(current = 1, total = totalSteps)
                Spacer(Modifier.height(28.dp))
                Icon(
                    Icons.Filled.NightsStay,
                    contentDescription = null,
                    tint = com.essensor.capture.ui.theme.NightPalette.AccentLight,
                    modifier = Modifier.size(44.dp),
                )
                Spacer(Modifier.height(8.dp))
                Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.height(16.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Translate, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.onboarding_language_title), style = MaterialTheme.typography.titleMedium)
                }
            }
            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                WheelPicker(
                    items = ONBOARDING_LANGUAGES.map { "${it.nativeName} ${it.flag}" },
                    initialIndex = defaultIndex,
                    // Switches the app's locale immediately as the wheel settles on a new
                    // entry, matching the previous RadioButton-based LanguagePicker's
                    // "select = apply now" behavior (see its own doc comment) rather than
                    // waiting for "Next".
                    onValueChange = { index, _ ->
                        AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(ONBOARDING_LANGUAGES[index].tag))
                    },
                    itemHeight = 62.dp,
                )
            }
            Button(onClick = onNext, modifier = Modifier.align(Alignment.End)) {
                Text(stringResource(R.string.onboarding_next))
            }
        }
    }
}
