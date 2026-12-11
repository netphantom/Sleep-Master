package com.essensor.capture.notes

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.essensor.capture.R

@StringRes
fun labelRes(item: ChecklistItem): Int = when (item) {
    ChecklistItem.CAFFEINE -> R.string.notes_item_caffeine
    ChecklistItem.ALCOHOL -> R.string.notes_item_alcohol
    ChecklistItem.EXERCISE -> R.string.notes_item_exercise
    ChecklistItem.SCREEN_TIME -> R.string.notes_item_screen_time
    ChecklistItem.STRESS -> R.string.notes_item_stress
    ChecklistItem.MELATONIN -> R.string.notes_item_melatonin
    ChecklistItem.PETS -> R.string.notes_item_pets
}

/**
 * 5 toggle rows for the pre-sleep checklist, shared by Home ("tonight") and
 * History's calendar day-detail (any past/present day). [note] null means
 * "not filled" -- rendered the same as a note with every field false, since
 * no visual distinction is required (see design spec's "Gestione errori").
 * Every toggle upserts immediately via [onToggle]; there is no Save button.
 *
 * [collapsible] defaults to false (History's day-detail keeps the checklist
 * always visible); Home opts in so the card can be tucked away without
 * losing the toggles underneath.
 */
@Composable
fun PreSleepNoteCard(
    title: String,
    note: PreSleepNote?,
    onToggle: (ChecklistItem) -> Unit,
    modifier: Modifier = Modifier,
    collapsible: Boolean = false,
) {
    // Non-collapsible callers (History) always show the checklist regardless of
    // this value; collapsible callers (Home) start collapsed.
    var expanded by rememberSaveable { mutableStateOf(!collapsible) }
    Card(modifier = modifier.fillMaxWidth().testTag("preSleepNoteCard")) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = if (collapsible) {
                    Modifier.fillMaxWidth().clickable(onClickLabel = title) { expanded = !expanded }
                        .testTag("preSleepNoteCollapseToggle")
                } else {
                    Modifier
                },
            ) {
                Icon(Icons.Filled.Checklist, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                if (collapsible) {
                    Icon(
                        if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                        contentDescription = null,
                    )
                }
            }
            AnimatedVisibility(visible = !collapsible || expanded) {
                Column {
                    for (item in ChecklistItem.entries) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(stringResource(labelRes(item)), modifier = Modifier.weight(1f))
                            Switch(
                                checked = note?.isSet(item) ?: false,
                                onCheckedChange = { onToggle(item) },
                                modifier = Modifier.testTag("notesToggle-${item.name}"),
                            )
                        }
                    }
                }
            }
        }
    }
}
