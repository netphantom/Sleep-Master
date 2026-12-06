package com.essensor.capture.home

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.essensor.capture.R
import com.essensor.capture.ui.theme.NightPalette

/**
 * Content that used to be its own onboarding step (IntroScreen) -- now a
 * once-ever popup shown on first Home visit instead (see
 * OnboardingPrefs.isWelcomeShown/setWelcomeShown), since it's purely
 * informational and doesn't need to block getting to the app. Night-styled.
 */
@Composable
fun WelcomeDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("welcomeDialog"),
        containerColor = NightPalette.Background1,
        iconContentColor = NightPalette.Accent,
        titleContentColor = NightPalette.Text,
        textContentColor = NightPalette.Text.copy(alpha = 0.75f),
        shape = RoundedCornerShape(20.dp),
        icon = { Icon(Icons.Filled.Bedtime, contentDescription = null) },
        title = { Text(stringResource(R.string.onboarding_intro_title)) },
        text = { Text(stringResource(R.string.onboarding_intro_body)) },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.onboarding_welcome_dismiss), color = NightPalette.AccentLight)
            }
        },
    )
}
