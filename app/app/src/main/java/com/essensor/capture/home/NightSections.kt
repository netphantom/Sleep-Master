package com.essensor.capture.home

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BluetoothDisabled
import androidx.compose.material.icons.filled.PrivacyTip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.essensor.capture.R
import com.essensor.capture.notes.ChecklistItem
import com.essensor.capture.notes.PreSleepNote
import com.essensor.capture.notes.isSet
import com.essensor.capture.notes.labelRes
import com.essensor.capture.sensor.LinkState
import com.essensor.capture.sensor.SensorLink
import com.essensor.capture.staging.ScoreBreakdown
import com.essensor.capture.staging.SleepScore
import com.essensor.capture.ui.components.GlassCard
import com.essensor.capture.ui.components.LiveDot
import com.essensor.capture.ui.components.ScoreBars
import com.essensor.capture.ui.components.StatTile
import com.essensor.capture.ui.components.StatTone
import com.essensor.capture.ui.theme.NightPalette
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt

internal val clockFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

internal fun clock(ms: Long, zone: ZoneId): String = Instant.ofEpochMilli(ms).atZone(zone).format(clockFormat)

internal fun clock(time: LocalTime): String = time.format(clockFormat)

/** Permission missing or Bluetooth off, in every state, with the way to system settings. */
@Composable
fun NightBanner(state: ConnectionCardState) {
    if (state == ConnectionCardState.Active) return
    val context = LocalContext.current
    val permission = state == ConnectionCardState.PermissionMissing
    GlassCard(Modifier.testTag("nightBanner")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                if (permission) Icons.Filled.PrivacyTip else Icons.Filled.BluetoothDisabled,
                contentDescription = null,
                tint = NightPalette.Fair,
            )
            Spacer(Modifier.width(12.dp))
            Text(
                stringResource(if (permission) R.string.live_permission_missing else R.string.live_bluetooth_off),
                modifier = Modifier.weight(1f),
                fontSize = 14.sp,
            )
        }
        TextButton(
            onClick = {
                val intent = if (permission) {
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                } else {
                    Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
                }
                context.startActivity(intent)
            },
            modifier = Modifier.align(Alignment.End),
        ) { Text(stringResource(R.string.live_open_settings), color = NightPalette.AccentLight) }
    }
}

/** The sensor's state as a live dot and a line. */
@Composable
fun SensorStatusLine(link: SensorLink, modifier: Modifier = Modifier) {
    val text = when (link.state) {
        LinkState.IDLE -> R.string.link_idle
        LinkState.SEARCHING -> R.string.link_searching
        LinkState.FOUND -> R.string.link_found
        LinkState.CONNECTED -> R.string.link_connected
        LinkState.STOPPED -> R.string.link_stopped
    }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        LiveDot(active = link.state == LinkState.CONNECTED)
        Spacer(Modifier.width(8.dp))
        Text(stringResource(text), fontSize = 13.sp, color = NightPalette.Text.copy(alpha = 0.75f))
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier = modifier, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = NightPalette.TextMuted)
}

@Composable
fun durationText(minutes: Double): String {
    val total = minutes.roundToInt().coerceAtLeast(0)
    // Under an hour "50′", not "0 h 50".
    return if (total < 60) stringResource(R.string.minutes_short, total) else stringResource(R.string.duration_hm, total / 60, total % 60)
}

/** Sleep, efficiency, time to fall asleep and awakenings; "—" without a score. */
@Composable
fun BreakdownRow(breakdown: ScoreBreakdown?, live: Boolean, modifier: Modifier = Modifier) {
    val dash = "—"
    fun tone(value: Double) = if (value >= 1.0) StatTone.GOOD else StatTone.FAIR
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        StatTile(
            breakdown?.let { durationText(it.sleepMinutes) } ?: dash,
            stringResource(if (live) R.string.stat_sleep_so_far else R.string.stat_sleep),
            // Duration is only judged on a finished night.
            tone = if (breakdown == null || live) StatTone.NEUTRAL else tone(SleepScore.durationValue(breakdown.sleepMinutes / 60.0)),
        )
        StatTile(
            breakdown?.let { stringResource(R.string.percent_value, (it.efficiency * 100).roundToInt()) } ?: dash,
            stringResource(R.string.stat_efficiency),
            tone = breakdown?.let { tone(SleepScore.efficiencyValue(it.efficiency)) } ?: StatTone.NEUTRAL,
        )
        if (!live) {
            StatTile(
                breakdown?.let { stringResource(R.string.minutes_short, it.latencyMinutes.roundToInt()) } ?: dash,
                stringResource(R.string.stat_latency),
                tone = breakdown?.let { tone(SleepScore.latencyValue(it.latencyMinutes)) } ?: StatTone.NEUTRAL,
            )
        }
        StatTile(
            breakdown?.awakenings?.toString() ?: dash,
            // "—" (no score) keeps the plural label.
            pluralStringResource(R.plurals.stat_awakenings, breakdown?.awakenings ?: 2),
            tone = breakdown?.let { tone(SleepScore.awakeningsValue(it.awakenings)) } ?: StatTone.NEUTRAL,
        )
    }
}

/** "Last 7 nights": one bar per recorded night and the average of the scored ones. */
@Composable
fun LastNightsCard(nights: List<Pair<LocalDate, Int?>>) {
    if (nights.isEmpty()) return
    val locale = Locale.getDefault()
    val scores = nights.mapNotNull { it.second }
    GlassCard(Modifier.testTag("lastNightsBars")) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            SectionTitle(stringResource(R.string.night_last7), Modifier.weight(1f))
            if (scores.isNotEmpty()) {
                Text(stringResource(R.string.night_last7_avg, scores.average().roundToInt()), fontSize = 13.sp, color = NightPalette.AccentLight)
            }
        }
        Spacer(Modifier.height(10.dp))
        ScoreBars(
            current = nights.map { it.second },
            labels = nights.map { it.first.dayOfWeek.getDisplayName(TextStyle.NARROW, locale) },
        )
    }
}

/** An evening's five pre-sleep notes as pills; each tap is saved at once. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NotePills(title: String, note: PreSleepNote?, onToggle: (ChecklistItem) -> Unit) {
    GlassCard {
        SectionTitle(title)
        Spacer(Modifier.height(10.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (item in ChecklistItem.entries) {
                val on = note?.isSet(item) == true
                Surface(
                    onClick = { onToggle(item) },
                    shape = RoundedCornerShape(50),
                    color = if (on) NightPalette.Accent.copy(alpha = 0.28f) else NightPalette.CardFill,
                    contentColor = if (on) NightPalette.AccentLight else NightPalette.Text.copy(alpha = 0.75f),
                    border = BorderStroke(1.dp, if (on) NightPalette.Accent else NightPalette.CardBorder),
                    modifier = Modifier
                        .testTag("notesToggle-${item.name}")
                        .semantics {
                            selected = on
                            role = Role.Checkbox
                        },
                ) {
                    Text(stringResource(labelRes(item)), fontSize = 13.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
                }
            }
        }
    }
}

@Composable
fun EndSessionButton(enabled: Boolean, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().height(52.dp).testTag("endSessionButton"),
        shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(containerColor = NightPalette.Accent, contentColor = NightPalette.Text),
    ) { Text(stringResource(R.string.night_end_session), fontWeight = FontWeight.SemiBold) }
}

@Composable
fun BigLabel(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier = modifier, fontSize = 26.sp, fontWeight = FontWeight.Bold, color = NightPalette.Text)
}

@Composable
fun Gap(height: Int = 14) = Spacer(Modifier.height(height.dp))

@Composable
fun MutedText(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier = modifier, fontSize = 13.sp, color = NightPalette.TextMuted)
}

@Composable
fun Centered(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) { content() }
}
