package com.essensor.capture.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.essensor.capture.home.MutedText
import com.essensor.capture.home.SectionTitle
import com.essensor.capture.ui.components.GlassCard
import com.essensor.capture.ui.theme.NightPalette
import android.content.pm.PackageManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.MonitorHeart
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.essensor.capture.R

@Composable
fun SettingsScreen(
    onLanguageClick: () -> Unit,
    onThresholdsClick: () -> Unit,
    onCalculatorClick: () -> Unit,
    onStorageClick: () -> Unit,
    onSensorPairClick: () -> Unit,
    storageChoiceAvailable: Boolean,
) {
    val context = LocalContext.current
    val versionName = remember {
        try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: ""
        } catch (e: PackageManager.NameNotFoundException) {
            ""
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SensorCard(onPairClick = onSensorPairClick)

        SectionTitle(stringResource(R.string.settings_group_night))
        GlassCard(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 2.dp)) {
            SettingsCategoryRow(Icons.Filled.Schedule, stringResource(R.string.settings_calculator_title), onCalculatorClick, "settingsCategory-calculator")
            HorizontalDivider(color = NightPalette.CardBorder)
            SettingsCategoryRow(Icons.Filled.MonitorHeart, stringResource(R.string.settings_thresholds_title), onThresholdsClick, "settingsCategory-thresholds")
        }

        SectionTitle(stringResource(R.string.settings_group_app))
        GlassCard(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 2.dp)) {
            SettingsCategoryRow(Icons.Filled.Translate, stringResource(R.string.settings_language_title), onLanguageClick, "settingsCategory-language")
            if (storageChoiceAvailable) {
                HorizontalDivider(color = NightPalette.CardBorder)
                SettingsCategoryRow(Icons.Filled.Storage, stringResource(R.string.settings_storage_title), onStorageClick, "settingsCategory-storage")
            }
        }

        SectionTitle(stringResource(R.string.settings_group_advanced))
        RawSignalCard()

        Spacer(Modifier.height(12.dp))
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(stringResource(R.string.app_name), fontWeight = FontWeight.SemiBold)
            MutedText(stringResource(R.string.settings_app_version, versionName))
            MutedText(stringResource(R.string.settings_local_data))
        }
    }
}

@Composable
private fun SettingsCategoryRow(icon: ImageVector, title: String, onClick: () -> Unit, testTag: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag(testTag)
            .padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = NightPalette.AccentLight)
        Spacer(Modifier.width(16.dp))
        Text(title, fontSize = 15.sp, modifier = Modifier.weight(1f))
        Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = NightPalette.TextMuted)
    }
}
