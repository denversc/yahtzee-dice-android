package com.yahtzeedice.app.ui.setup

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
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
import com.yahtzeedice.app.engine.BotIntelligence
import com.yahtzeedice.app.engine.SetupPlayer
import com.yahtzeedice.app.engine.SetupPlayers
import com.yahtzeedice.app.engine.YahtzeeRules
import com.yahtzeedice.app.ui.harmonizedPlayerAccentPalette
import com.yahtzeedice.app.ui.theme.LocalIsDarkTheme

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AddPlayerBottomSheet(
  players: List<SetupPlayer>,
  activeProfiles: List<PlayerProfileRecord>,
  defaultBotIntelligence: BotIntelligence?,
  onAddGuest: (String) -> Boolean,
  onAddBot: (BotIntelligence) -> Unit,
  onAddProfile: (PlayerProfileRecord) -> Boolean,
  onCreateAndAddProfile: (String, Int?) -> Unit,
  onDismiss: () -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  var guestName by rememberSaveable { mutableStateOf("") }
  var showAddBotDialog by rememberSaveable { mutableStateOf(false) }
  var showCreateProfileDialog by rememberSaveable { mutableStateOf(false) }

  val canAddMore = SetupPlayers.canAdd(players)
  val addedProfileIds = remember(players) { players.mapNotNull { it.profileId }.toSet() }
  val activeHumanProfiles =
    remember(activeProfiles) {
      activeProfiles.filter { it.playerKind == PlayerKind.HUMAN && !it.isArchived }
    }
  val availableHumanProfiles =
    remember(activeHumanProfiles, addedProfileIds) {
      activeHumanProfiles.filter { it.id !in addedProfileIds }
    }
  val firstUnusedColorSlot =
    remember(players, activeHumanProfiles) {
      val usedColors = buildSet {
        players.forEach { add(Math.floorMod(it.colorIndex, SetupPlayers.COLOR_SLOT_COUNT)) }
        activeHumanProfiles.forEach { profile ->
          profile.colorIndex?.let { add(Math.floorMod(it, SetupPlayers.COLOR_SLOT_COUNT)) }
        }
      }
      (0 until SetupPlayers.COLOR_SLOT_COUNT).firstOrNull { it !in usedColors }
        ?: (players.size % SetupPlayers.COLOR_SLOT_COUNT)
    }

  val submitGuest = {
    if (canAddMore && onAddGuest(guestName)) {
      guestName = ""
    }
  }

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
  ) {
    Column(
      verticalArrangement = Arrangement.spacedBy(12.dp),
      modifier =
        Modifier.fillMaxWidth()
          .verticalScroll(rememberScrollState())
          .padding(horizontal = 20.dp)
          .padding(bottom = 24.dp),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Text(
          text =
            stringResource(
              R.string.setup_add_player_count,
              players.size,
              YahtzeeRules.MAX_PLAYERS,
            ),
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.Bold,
        )
        IconButton(onClick = onDismiss) {
          Icon(
            imageVector = Icons.Filled.Close,
            contentDescription = stringResource(R.string.cd_close),
          )
        }
      }

      // 1. Guest name input + Add button
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth(),
      ) {
        OutlinedTextField(
          value = guestName,
          onValueChange = { guestName = it.take(SetupPlayers.MAX_PLAYER_NAME_LENGTH) },
          placeholder = { Text(stringResource(R.string.setup_guest_name_placeholder)) },
          singleLine = true,
          enabled = canAddMore,
          keyboardOptions =
            KeyboardOptions(
              capitalization = KeyboardCapitalization.Words,
              imeAction = ImeAction.Done,
            ),
          keyboardActions = KeyboardActions(onDone = { submitGuest() }),
          modifier = Modifier.weight(1f),
        )
        Button(
          onClick = submitGuest,
          enabled = canAddMore && guestName.trim().isNotEmpty(),
          shape = RoundedCornerShape(12.dp),
          modifier = Modifier.heightIn(min = 52.dp),
        ) {
          Text(stringResource(R.string.setup_add))
        }
      }

      // 2. Add Bot button (uses existing intelligence tier heuristic)
      OutlinedButton(
        onClick = {
          if (defaultBotIntelligence != null) {
            onAddBot(defaultBotIntelligence)
          } else {
            showAddBotDialog = true
          }
        },
        enabled = canAddMore,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
      ) {
        Icon(
          imageVector = Icons.Rounded.SmartToy,
          contentDescription = null,
          modifier = Modifier.size(18.dp),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
          text = stringResource(R.string.setup_add_bot),
          fontWeight = FontWeight.SemiBold,
        )
      }

      HorizontalDivider()

      // 3. Vertical list of active human profiles not already in the game
      Text(
        text = stringResource(R.string.setup_profiles_label).uppercase(),
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )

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
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(vertical = 4.dp),
        )
      } else {
        Column(
          verticalArrangement = Arrangement.spacedBy(6.dp),
          modifier = Modifier.fillMaxWidth(),
        ) {
          availableHumanProfiles.forEach { profile ->
            ProfilePickerRow(
              profile = profile,
              enabled = canAddMore,
              onClick = {
                onAddProfile(profile)
              },
            )
          }
        }
      }

      // 4. + Add Profile button
      OutlinedButton(
        onClick = { showCreateProfileDialog = true },
        enabled = canAddMore,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth().heightIn(min = 46.dp),
      ) {
        Text(
          text = stringResource(R.string.setup_add_profile),
          fontWeight = FontWeight.SemiBold,
        )
      }
    }
  }

  if (showAddBotDialog) {
    AddBotDifficultyDialog(
      onSelect = { tier ->
        showAddBotDialog = false
        onAddBot(tier)
      },
      onDismiss = { showAddBotDialog = false },
    )
  }

  if (showCreateProfileDialog) {
    CreateProfileDialog(
      initialColorIndex = firstUnusedColorSlot,
      onCreate = { name, colorIndex ->
        showCreateProfileDialog = false
        onCreateAndAddProfile(name, colorIndex)
      },
      onDismiss = { showCreateProfileDialog = false },
    )
  }
}

@Composable
private fun ProfilePickerRow(
  profile: PlayerProfileRecord,
  enabled: Boolean,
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
    enabled = enabled,
    shape = RoundedCornerShape(12.dp),
    color = MaterialTheme.colorScheme.surfaceContainerHigh,
    modifier = Modifier.fillMaxWidth(),
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
      modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
      Box(
        modifier = Modifier.size(11.dp).clip(CircleShape).background(palette.accent),
      )
      Icon(
        imageVector = Icons.Rounded.Person,
        contentDescription = stringResource(R.string.cd_saved_profile),
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.size(18.dp),
      )
      Text(
        text = profile.displayName,
        style = MaterialTheme.typography.bodyLarge,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f),
      )
      Icon(
        imageVector = Icons.Filled.Add,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.size(18.dp),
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
  var selectedColor by remember {
    mutableIntStateOf(Math.floorMod(initialColorIndex, SetupPlayers.COLOR_SLOT_COUNT))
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
              onDone = {
                val trimmed = name.trim()
                if (trimmed.isNotEmpty()) onCreate(trimmed, selectedColor)
              },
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
        onClick = {
          val trimmed = name.trim()
          if (trimmed.isNotEmpty()) onCreate(trimmed, selectedColor)
        },
        enabled = name.trim().isNotEmpty(),
      ) {
        Text(confirmLabel)
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text(stringResource(R.string.setup_cancel)) }
    },
  )
}
