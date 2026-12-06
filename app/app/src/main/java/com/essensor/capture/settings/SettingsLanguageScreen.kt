package com.essensor.capture.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.essensor.capture.R
import com.essensor.capture.onboarding.LanguagePicker
import com.essensor.capture.onboarding.ONBOARDING_LANGUAGES

@Composable
fun SettingsLanguageScreen() {
    val systemTag = LocalConfiguration.current.locales[0].language
    var selectedLanguageTag by remember {
        mutableStateOf(ONBOARDING_LANGUAGES.firstOrNull { it.tag == systemTag }?.tag ?: "en")
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Text(stringResource(R.string.settings_language_title), style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        LanguagePicker(selectedTag = selectedLanguageTag, onSelect = { selectedLanguageTag = it })
    }
}
