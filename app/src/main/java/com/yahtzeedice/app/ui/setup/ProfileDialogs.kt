package com.yahtzeedice.app.ui.setup

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yahtzeedice.app.R
import com.yahtzeedice.app.data.db.PlayerKind
import com.yahtzeedice.app.data.db.PlayerProfileRecord
import com.yahtzeedice.app.engine.SetupPlayer
import com.yahtzeedice.app.engine.SetupPlayers
import com.yahtzeedice.app.ui.harmonizedPlayerAccentPalette
import com.yahtzeedice.app.ui.theme.LocalIsDarkTheme

@Composable
internal fun ProfilePickerDialog(
  players: List<SetupPlayer>,
  activeProfiles: List<PlayerProfileRecord>,
  onSelectProfile: (PlayerProfileRecord) -> Unit,
  onCreateNewClick: () -> Unit,
  onDismiss: () -> Unit,
) {
  val addedProfileIds =
    remember(players) { players.filterNot { it.isBot }.mapNotNull { it.profileId }.toSet() }
  val activeHumanProfiles =
    remember(activeProfiles) {
      activeProfiles.filter { it.playerKind == PlayerKind.HUMAN && !it.isArchived }
    }
  val availableHumanProfiles =
    remember(activeHumanProfiles, addedProfileIds) {
      activeHumanProfiles.filter { it.id !in addedProfileIds }
    }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Text(
          text = stringResource(R.string.setup_profile_picker_title),
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onCreateNewClick) {
          Text(
            text = stringResource(R.string.setup_new_profile_short),
            fontWeight = FontWeight.SemiBold,
          )
        }
      }
    },
    text = {
      if (availableHumanProfiles.isEmpty()) {
        Text(
          text =
            stringResource(
              if (activeHumanProfiles.isEmpty()) {
                R.string.setup_no_saved_profiles
              } else {
                R.string.setup_no_remaining_profiles
              },
            ),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(vertical = 4.dp),
        )
      } else {
        Column(
          verticalArrangement = Arrangement.spacedBy(8.dp),
          modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        ) {
          availableHumanProfiles.forEach { profile ->
            ProfilePickerRow(
              profile = profile,
              onClick = { onSelectProfile(profile) },
            )
          }
        }
      }
    },
    confirmButton = {},
    dismissButton = {
      TextButton(onClick = onDismiss) { Text(stringResource(R.string.setup_cancel)) }
    },
  )
}

@Composable
private fun ProfilePickerRow(
  profile: PlayerProfileRecord,
  onClick: () -> Unit,
) {
  val colorScheme = MaterialTheme.colorScheme
  val isDark = LocalIsDarkTheme.current
  val slot = Math.floorMod(profile.colorIndex ?: 0, SetupPlayers.COLOR_SLOT_COUNT)
  val palette =
    remember(
      colorScheme.primary,
      colorScheme.onPrimary,
      colorScheme.primaryContainer,
      colorScheme.onPrimaryContainer,
      slot,
      isDark,
    ) {
      harmonizedPlayerAccentPalette(
        primary = colorScheme.primary,
        onPrimary = colorScheme.onPrimary,
        primaryContainer = colorScheme.primaryContainer,
        onPrimaryContainer = colorScheme.onPrimaryContainer,
        colorSlot = slot,
        isDark = isDark,
      )
    }

  Surface(
    onClick = onClick,
    shape = RoundedCornerShape(12.dp),
    color = MaterialTheme.colorScheme.surfaceContainerHighest,
    modifier = Modifier.fillMaxWidth(),
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
      modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
      Box(
        modifier = Modifier.size(12.dp).clip(CircleShape).background(palette.accent),
      )
      Text(
        text = profile.displayName,
        style = MaterialTheme.typography.bodyLarge,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f),
      )
    }
  }
}

@Composable
internal fun CreateProfileDialog(
  initialName: String = "",
  initialColorIndex: Int = 0,
  title: String = stringResource(R.string.setup_create_profile_title),
  confirmLabel: String = stringResource(R.string.setup_create),
  onCreate: (String, Int) -> Unit,
  onDismiss: () -> Unit,
) {
  var name by rememberSaveable { mutableStateOf(initialName) }
  var selectedColor by rememberSaveable {
    mutableIntStateOf(Math.floorMod(initialColorIndex, SetupPlayers.COLOR_SLOT_COUNT))
  }
  var submitted by remember { mutableStateOf(false) }
  val submitProfile = {
    val trimmed = name.trim()
    if (!submitted && trimmed.isNotEmpty()) {
      submitted = true
      onCreate(trimmed, selectedColor)
    }
  }
  val colorScheme = MaterialTheme.colorScheme
  val isDark = LocalIsDarkTheme.current
  val palettes =
    remember(
      colorScheme.primary,
      colorScheme.onPrimary,
      colorScheme.primaryContainer,
      colorScheme.onPrimaryContainer,
      isDark,
    ) {
      List(SetupPlayers.COLOR_SLOT_COUNT) { slot ->
        harmonizedPlayerAccentPalette(
          primary = colorScheme.primary,
          onPrimary = colorScheme.onPrimary,
          primaryContainer = colorScheme.primaryContainer,
          onPrimaryContainer = colorScheme.onPrimaryContainer,
          colorSlot = slot,
          isDark = isDark,
        )
      }
    }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(title) },
    text = {
      Column(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth(),
      ) {
        OutlinedTextField(
          value = name,
          onValueChange = { name = it.take(SetupPlayers.MAX_PLAYER_NAME_LENGTH) },
          label = { Text(stringResource(R.string.setup_profile_name_label)) },
          singleLine = true,
          keyboardOptions =
            KeyboardOptions(
              capitalization = KeyboardCapitalization.Words,
              imeAction = ImeAction.Done,
            ),
          keyboardActions =
            KeyboardActions(
              onDone = { submitProfile() },
            ),
          modifier = Modifier.fillMaxWidth(),
        )
        Text(
          text = stringResource(R.string.setup_profile_color_label),
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(
          horizontalArrangement = Arrangement.spacedBy(10.dp),
          modifier = Modifier.fillMaxWidth(),
        ) {
          palettes.forEachIndexed { slot, palette ->
            val optionDescription = stringResource(R.string.cd_setup_color_option, slot + 1)
            Box(
              contentAlignment = Alignment.Center,
              modifier =
                Modifier.size(34.dp)
                  .clip(CircleShape)
                  .background(palette.accent)
                  .semantics { contentDescription = optionDescription }
                  .clickable(role = Role.Button, onClick = { selectedColor = slot }),
            ) {
              if (slot == selectedColor) {
                Icon(
                  imageVector = Icons.Rounded.Check,
                  contentDescription = stringResource(R.string.cd_selected),
                  tint = palette.onAccent,
                  modifier = Modifier.size(18.dp),
                )
              }
            }
          }
        }
      }
    },
    confirmButton = {
      TextButton(
        onClick = submitProfile,
        enabled = !submitted && name.trim().isNotEmpty(),
      ) {
        Text(confirmLabel)
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text(stringResource(R.string.setup_cancel)) }
    },
  )
}
