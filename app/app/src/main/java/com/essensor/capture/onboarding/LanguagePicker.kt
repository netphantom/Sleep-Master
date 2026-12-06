package com.essensor.capture.onboarding

import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.os.LocaleListCompat

/**
 * Radio-button list of [ONBOARDING_LANGUAGES]. Selecting an entry switches
 * the app's locale immediately via AppCompatDelegate, and also reports the
 * new tag through [onSelect] so the caller can track the selection itself.
 */
@Composable
fun LanguagePicker(selectedTag: String, onSelect: (String) -> Unit) {
    ONBOARDING_LANGUAGES.forEach { language ->
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .selectable(
                    selected = language.tag == selectedTag,
                    onClick = {
                        onSelect(language.tag)
                        AppCompatDelegate.setApplicationLocales(
                            LocaleListCompat.forLanguageTags(language.tag)
                        )
                    },
                )
                .padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected = language.tag == selectedTag, onClick = null)
            Spacer(Modifier.width(12.dp))
            Text("${language.nativeName} ${language.flag}")
        }
    }
}
