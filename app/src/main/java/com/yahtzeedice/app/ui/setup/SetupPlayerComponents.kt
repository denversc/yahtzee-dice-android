package com.yahtzeedice.app.ui.setup

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yahtzeedice.app.R
import com.yahtzeedice.app.engine.BotIntelligence
import com.yahtzeedice.app.engine.PlayerType
import com.yahtzeedice.app.engine.SetupPlayer
import com.yahtzeedice.app.engine.SetupPlayers
import com.yahtzeedice.app.ui.bot.BotTierBadge
import com.yahtzeedice.app.ui.bot.harmonizedBotAccentPalette
import com.yahtzeedice.app.ui.bot.presentation
import com.yahtzeedice.app.ui.theme.LocalIsDarkTheme

@Composable
internal fun PlayerSetupRow(
  index: Int,
  isLast: Boolean,
  player: SetupPlayer,
  stackTierChipBelow: Boolean,
  focusRequester: FocusRequester,
  autoFocusAndSelectAll: Boolean,
  onAutoFocusHandled: () -> Unit,
  onNextFocus: () -> Unit,
  onDoneFocus: () -> Unit,
  onNameChange: (String) -> Unit,
  onTypeChange: (PlayerType) -> Unit,
  onColorChange: (Int) -> Unit,
  onRemove: () -> Unit,
) {
  var menuExpanded by remember { mutableStateOf(false) }
  var colorMenuExpanded by remember { mutableStateOf(false) }
  val tier = player.botIntelligence
  val colorDescription = stringResource(R.string.cd_setup_player_color, index + 1)

  Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier = Modifier.fillMaxWidth(),
  ) {
    Text(
      text = stringResource(R.string.setup_player_index, index + 1),
      style = MaterialTheme.typography.titleSmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      textAlign = TextAlign.End,
      maxLines = 1,
      softWrap = false,
      modifier = Modifier.width(20.dp),
    )

    Spacer(modifier = Modifier.width(8.dp))

    if (tier != null) {
      BotSetupCard(
        tier = tier,
        colorIndex = player.colorIndex,
        colorContentDescription = colorDescription,
        colorMenuExpanded = colorMenuExpanded,
        onColorMenuExpandChange = { colorMenuExpanded = it },
        onColorSelect = onColorChange,
        stackTierChipBelow = stackTierChipBelow,
        expanded = menuExpanded,
        onExpandChange = { menuExpanded = it },
        onSelect = onTypeChange,
        modifier = Modifier.weight(1f),
      )
    } else {
      HumanSetupField(
        name = player.name,
        colorIndex = player.colorIndex,
        colorContentDescription = colorDescription,
        colorMenuExpanded = colorMenuExpanded,
        onColorMenuExpandChange = { colorMenuExpanded = it },
        onColorSelect = onColorChange,
        isLast = isLast,
        focusRequester = focusRequester,
        autoFocusAndSelectAll = autoFocusAndSelectAll,
        onAutoFocusHandled = onAutoFocusHandled,
        onNextFocus = onNextFocus,
        onDoneFocus = onDoneFocus,
        onNameChange = onNameChange,
        modifier = Modifier.weight(1f),
      )
    }

    Spacer(modifier = Modifier.width(4.dp))
    IconButton(onClick = onRemove) {
      Icon(
        imageVector = Icons.Filled.Close,
        contentDescription =
          if (player.isBot) {
            stringResource(R.string.cd_setup_remove_bot, index + 1)
          } else {
            stringResource(R.string.cd_setup_remove_player, index + 1)
          },
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

@Composable
private fun HumanSetupField(
  name: String,
  colorIndex: Int,
  colorContentDescription: String,
  colorMenuExpanded: Boolean,
  onColorMenuExpandChange: (Boolean) -> Unit,
  onColorSelect: (Int) -> Unit,
  isLast: Boolean,
  focusRequester: FocusRequester,
  autoFocusAndSelectAll: Boolean,
  onAutoFocusHandled: () -> Unit,
  onNextFocus: () -> Unit,
  onDoneFocus: () -> Unit,
  onNameChange: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  var textFieldValue by remember { mutableStateOf(TextFieldValue(text = name)) }
  val activePalette = rememberPlayerPalette(colorIndex)

  LaunchedEffect(name) {
    if (name != textFieldValue.text) {
      textFieldValue =
        textFieldValue.copy(
          text = name,
          selection = TextRange(name.length),
        )
    }
  }

  LaunchedEffect(autoFocusAndSelectAll) {
    if (autoFocusAndSelectAll) {
      textFieldValue = TextFieldValue(text = name, selection = TextRange(0, name.length))
      focusRequester.requestFocus()
      onAutoFocusHandled()
    }
  }

  OutlinedTextField(
    value = textFieldValue,
    onValueChange = { updated ->
      textFieldValue = updated
      if (updated.text != name) {
        onNameChange(updated.text)
      }
    },
    singleLine = true,
    label = { Text(stringResource(R.string.setup_player_field_label)) },
    colors =
      OutlinedTextFieldDefaults.colors(
        focusedBorderColor = activePalette.accent,
        unfocusedBorderColor = activePalette.accent.copy(alpha = 0.85f),
        focusedContainerColor = activePalette.accent.copy(alpha = 0.08f),
        unfocusedContainerColor = activePalette.accent.copy(alpha = 0.06f),
        focusedLabelColor = activePalette.accent,
        unfocusedLabelColor = activePalette.accent.copy(alpha = 0.85f),
        cursorColor = activePalette.accent,
      ),
    trailingIcon = {
      PlayerColorSwatchButton(
        selectedColorIndex = colorIndex,
        contentDescription = colorContentDescription,
        expanded = colorMenuExpanded,
        onExpandChange = onColorMenuExpandChange,
        onSelectColor = onColorSelect,
        modifier = Modifier.padding(end = 6.dp),
      )
    },
    keyboardOptions =
      KeyboardOptions(
        capitalization = KeyboardCapitalization.Words,
        imeAction = if (isLast) ImeAction.Done else ImeAction.Next,
      ),
    keyboardActions =
      KeyboardActions(
        onNext = { onNextFocus() },
        onDone = { onDoneFocus() },
      ),
    modifier = modifier.focusRequester(focusRequester),
  )
}

@Composable
private fun BotSetupCard(
  tier: BotIntelligence,
  colorIndex: Int,
  colorContentDescription: String,
  colorMenuExpanded: Boolean,
  onColorMenuExpandChange: (Boolean) -> Unit,
  onColorSelect: (Int) -> Unit,
  stackTierChipBelow: Boolean,
  expanded: Boolean,
  onExpandChange: (Boolean) -> Unit,
  onSelect: (PlayerType) -> Unit,
  modifier: Modifier = Modifier,
) {
  val tierLabel = stringResource(tier.presentation().labelRes)
  val clickDescription = stringResource(R.string.bot_tier_change_description, tierLabel)
  val activePalette = rememberPlayerPalette(colorIndex)
  Surface(
    onClick = { onExpandChange(true) },
    shape = RoundedCornerShape(4.dp),
    color = activePalette.accent.copy(alpha = 0.06f),
    border = BorderStroke(width = 1.5.dp, color = activePalette.accent.copy(alpha = 0.85f)),
    modifier =
      modifier.heightIn(min = 56.dp).semantics(mergeDescendants = true) {
        contentDescription = clickDescription
      },
  ) {
    if (stackTierChipBelow) {
      Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
          modifier = Modifier.fillMaxWidth(),
        ) {
          BotCardLabel()
          PlayerColorSwatchButton(
            selectedColorIndex = colorIndex,
            contentDescription = colorContentDescription,
            expanded = colorMenuExpanded,
            onExpandChange = onColorMenuExpandChange,
            onSelectColor = onColorSelect,
          )
        }
        BotTierSelector(
          tier = tier,
          expanded = expanded,
          onExpandChange = onExpandChange,
          onSelect = onSelect,
        )
      }
    } else {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier =
          Modifier.fillMaxWidth().padding(start = 16.dp, end = 11.dp, top = 8.dp, bottom = 8.dp),
      ) {
        BotCardLabel()
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          BotTierSelector(
            tier = tier,
            expanded = expanded,
            onExpandChange = onExpandChange,
            onSelect = onSelect,
          )
          PlayerColorSwatchButton(
            selectedColorIndex = colorIndex,
            contentDescription = colorContentDescription,
            expanded = colorMenuExpanded,
            onExpandChange = onColorMenuExpandChange,
            onSelectColor = onColorSelect,
          )
        }
      }
    }
  }
}

@Composable
private fun rememberPlayerPalette(colorIndex: Int) =
  rememberPlayerPalettes()[Math.floorMod(colorIndex, SetupPlayers.COLOR_SLOT_COUNT)]

@Composable
private fun rememberPlayerPalettes() =
  with(MaterialTheme.colorScheme) {
    val isDark = LocalIsDarkTheme.current
    remember(primary, onPrimary, primaryContainer, onPrimaryContainer, isDark) {
      List(SetupPlayers.COLOR_SLOT_COUNT) { slot ->
        harmonizedBotAccentPalette(
          primary = primary,
          onPrimary = onPrimary,
          primaryContainer = primaryContainer,
          onPrimaryContainer = onPrimaryContainer,
          botOrdinal = slot,
          isDark = isDark,
        )
      }
    }
  }

@Composable
private fun PlayerColorSwatchButton(
  selectedColorIndex: Int,
  contentDescription: String,
  expanded: Boolean,
  onExpandChange: (Boolean) -> Unit,
  onSelectColor: (Int) -> Unit,
  modifier: Modifier = Modifier,
) {
  val normalizedSelected = Math.floorMod(selectedColorIndex, SetupPlayers.COLOR_SLOT_COUNT)
  val palettes = rememberPlayerPalettes()
  val activePalette = palettes[normalizedSelected]

  Box(modifier = modifier) {
    Box(
      modifier =
        Modifier.size(32.dp)
          .clip(CircleShape)
          .semantics { this.contentDescription = contentDescription }
          .clickable(role = Role.DropdownList, onClick = { onExpandChange(true) }),
      contentAlignment = Alignment.Center,
    ) {
      Box(
        modifier = Modifier.size(22.dp).clip(CircleShape).background(activePalette.accent),
      )
    }

    DropdownMenu(
      expanded = expanded,
      onDismissRequest = { onExpandChange(false) },
    ) {
      Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
      ) {
        palettes.chunked(3).forEachIndexed { rowIndex, rowPalettes ->
          Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            rowPalettes.forEachIndexed { colIndex, palette ->
              val slot = rowIndex * 3 + colIndex
              val isSelected = slot == normalizedSelected
              val optionDescription = stringResource(R.string.cd_setup_color_option, slot + 1)
              Box(
                contentAlignment = Alignment.Center,
                modifier =
                  Modifier.size(36.dp)
                    .clip(CircleShape)
                    .background(palette.accent)
                    .semantics { this.contentDescription = optionDescription }
                    .clickable(
                      role = Role.Button,
                      onClick = {
                        onExpandChange(false)
                        onSelectColor(slot)
                      },
                    ),
              ) {
                if (isSelected) {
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
      }
    }
  }
}

@Composable
private fun BotCardLabel() {
  Row(
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Icon(
      imageVector = Icons.Rounded.SmartToy,
      contentDescription = null,
      tint = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.size(20.dp),
    )
    Text(
      text = stringResource(R.string.setup_bot_field_label),
      style = MaterialTheme.typography.bodyLarge,
      color = MaterialTheme.colorScheme.onSurface,
    )
  }
}

@Composable
private fun BotTierSelector(
  tier: BotIntelligence,
  expanded: Boolean,
  onExpandChange: (Boolean) -> Unit,
  onSelect: (PlayerType) -> Unit,
  modifier: Modifier = Modifier,
) {
  Box(modifier = modifier) {
    BotTierBadge(
      tier = tier,
      verticalPadding = 5.dp,
      showDropdownIcon = true,
    )

    BotTierDropdownMenu(
      expanded = expanded,
      currentTier = tier,
      onSelect = { selectedTier ->
        onExpandChange(false)
        onSelect(PlayerType.Bot(selectedTier))
      },
      onDismiss = { onExpandChange(false) },
    )
  }
}

@Composable
private fun BotTierDropdownMenu(
  expanded: Boolean,
  currentTier: BotIntelligence,
  onSelect: (BotIntelligence) -> Unit,
  onDismiss: () -> Unit,
) {
  DropdownMenu(
    expanded = expanded,
    onDismissRequest = onDismiss,
  ) {
    BotIntelligence.entries.forEach { tier ->
      val presentation = tier.presentation()
      BotTierMenuItem(
        label = stringResource(presentation.labelRes),
        subtitle = stringResource(presentation.subtitleRes),
        selected = currentTier == tier,
        onClick = { onSelect(tier) },
      )
    }
  }
}

@Composable
private fun BotTierMenuItem(
  label: String,
  subtitle: String,
  selected: Boolean,
  onClick: () -> Unit,
) {
  DropdownMenuItem(
    text = {
      Column(
        verticalArrangement = Arrangement.spacedBy(2.dp),
        modifier = Modifier.padding(vertical = 2.dp),
      ) {
        Text(
          text = label,
          fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        )
        Text(
          text = subtitle,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    },
    leadingIcon = {
      Icon(
        imageVector = Icons.Rounded.SmartToy,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
      )
    },
    trailingIcon =
      if (selected) {
        {
          Icon(
            imageVector = Icons.Rounded.Check,
            contentDescription = stringResource(R.string.cd_selected),
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp),
          )
        }
      } else {
        null
      },
    onClick = onClick,
  )
}

@Composable
internal fun AddPlayerButton(
  label: String,
  icon: ImageVector,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  OutlinedButton(
    onClick = onClick,
    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
    modifier = modifier,
  ) {
    Icon(
      imageVector = icon,
      contentDescription = null,
      modifier = Modifier.size(18.dp),
    )
    Spacer(modifier = Modifier.width(6.dp))
    Text(
      text = label,
      maxLines = 1,
      softWrap = false,
      overflow = TextOverflow.Ellipsis,
    )
  }
}
