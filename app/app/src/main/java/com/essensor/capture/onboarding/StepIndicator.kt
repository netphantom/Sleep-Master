package com.essensor.capture.onboarding

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.essensor.capture.R
import com.essensor.capture.ui.theme.NightPalette

/** One bar per onboarding step; [current] counts from 1. [total] is 3 with an SD card, 2 without. */
@Composable
fun StepIndicator(current: Int, total: Int, modifier: Modifier = Modifier) {
    val description = stringResource(R.string.onboarding_step, current, total)
    Row(
        modifier.fillMaxWidth().testTag("stepIndicator").semantics { contentDescription = description },
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        for (step in 1..total) {
            Box(
                Modifier
                    .weight(1f)
                    .height(4.dp)
                    .background(
                        if (step <= current) NightPalette.Accent else NightPalette.CardBorder,
                        RoundedCornerShape(2.dp),
                    ),
            )
        }
    }
}

/** Onboarding steps: language, sensor, and data only when there is an SD card. */
fun onboardingSteps(storageChoiceAvailable: Boolean): Int = if (storageChoiceAvailable) 3 else 2

