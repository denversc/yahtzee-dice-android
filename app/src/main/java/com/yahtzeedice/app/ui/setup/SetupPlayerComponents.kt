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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DragIndicator
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yahtzeedice.app.R
import com.yahtzeedice.app.engine.BotIntelligence
import com.yahtzeedice.app.engine.SetupPlayer
import com.yahtzeedice.app.engine.SetupPlayers
import com.yahtzeedice.app.ui.bot.BotTierBadge
import com.yahtzeedice.app.ui.bot.presentation
import com.yahtzeedice.app.ui.harmonizedPlayerAccentPalette
import com.yahtzeedice.app.ui.theme.LocalIsDarkTheme

@Composable
internal fun PlayerSetupRow(
  index: Int,
  isLast: Boolean,
  player: SetupPlayer,
  canReorder: Boolean,
  isDragging: Boolean,
  stackControlsBelow: Boolean,
  focusRequester: FocusRequester,
  onNextFocus: () -> Unit,
  onDoneFocus: () -> Unit,
  onNameChange: (String) -> Unit,
  onBotClick: () -> Unit,
  onSwitchToProfile: () -> Unit,
  onColorChange: (Int) -> Unit,
  onRemove: () -> Unit,
  modifier: Modifier = Modifier,
  dragHandleModifier: Modifier = Modifier,
) {
  var colorMenuExpanded by remember { mutableStateOf(false) }
  val tier = player.botIntelligence
  val colorDescription = stringResource(R.string.cd_setup_player_color, index + 1)

  Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier = modifier.fillMaxWidth(),
  ) {
    if (canReorder) {
      Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.size(width = 24.dp, height = 44.dp).then(dragHandleModifier),
      ) {
        Icon(
          imageVector = Icons.Rounded.DragIndicator,
          contentDescription = stringResource(R.string.cd_setup_reorder_player, index + 1),
          tint = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.size(20.dp),
        )
      }

      Spacer(modifier = Modifier.width(4.dp))
    }

    when {
      tier != null ->
        BotSetupCard(
          tier = tier,
          colorIndex = player.colorIndex,
          colorContentDescription = colorDescription,
          colorMenuExpanded = colorMenuExpanded,
          onColorMenuExpandChange = { colorMenuExpanded = it },
          onColorSelect = onColorChange,
          stackTierChipBelow = stackControlsBelow,
          onClick = onBotClick,
          modifier = Modifier.weight(1f),
        )
      player.profileId != null ->
        ProfileSetupCard(
          name = player.name,
          colorIndex = player.colorIndex,
          colorContentDescription = colorDescription,
          colorMenuExpanded = colorMenuExpanded,
          onColorMenuExpandChange = { colorMenuExpanded = it },
          onColorSelect = onColorChange,
          modifier = Modifier.weight(1f),
        )
      else ->
        HumanSetupField(
          index = index,
          name = player.name,
          colorIndex = player.colorIndex,
          colorContentDescription = colorDescription,
          colorMenuExpanded = colorMenuExpanded,
          onColorMenuExpandChange = { colorMenuExpanded = it },
          onColorSelect = onColorChange,
          stackProfilePillBelow = stackControlsBelow,
          isLast = isLast,
          focusRequester = focusRequester,
          onNextFocus = onNextFocus,
          onDoneFocus = onDoneFocus,
          onNameChange = onNameChange,
          onSwitchToProfile = onSwitchToProfile,
          modifier = Modifier.weight(1f),
        )
    }

    IconButton(
      onClick = onRemove,
      enabled = !isDragging,
      modifier = Modifier.size(36.dp).alpha(if (isDragging) 0f else 1f),
    ) {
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
  index: Int,
  name: String,
  colorIndex: Int,
  colorContentDescription: String,
  colorMenuExpanded: Boolean,
  onColorMenuExpandChange: (Boolean) -> Unit,
  onColorSelect: (Int) -> Unit,
  stackProfilePillBelow: Boolean,
  isLast: Boolean,
  focusRequester: FocusRequester,
  onNextFocus: () -> Unit,
  onDoneFocus: () -> Unit,
  onNameChange: (String) -> Unit,
  onSwitchToProfile: () -> Unit,
  modifier: Modifier = Modifier,
) {
  var textFieldValue by remember { mutableStateOf(TextFieldValue(text = name)) }
  val switchDescription = stringResource(R.string.cd_setup_switch_to_profile, index + 1)

  LaunchedEffect(name) {
    if (name != textFieldValue.text) {
      textFieldValue =
        textFieldValue.copy(
          text = name,
          selection = TextRange(name.length),
        )
    }
  }

  Column(
    verticalArrangement = Arrangement.spacedBy(if (stackProfilePillBelow) 0.dp else 6.dp),
    modifier = modifier,
  ) {
    OutlinedTextField(
      value = textFieldValue,
      onValueChange = { updated ->
        textFieldValue = updated
        if (updated.text != name) {
          onNameChange(updated.text)
        }
      },
      singleLine = true,
      trailingIcon = {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(4.dp),
          modifier = Modifier.padding(end = 6.dp),
        ) {
          if (!stackProfilePillBelow) {
            ProfileSwitchPill(
              contentDescription = switchDescription,
              onClick = onSwitchToProfile,
            )
          }
          PlayerColorSwatchButton(
            selectedColorIndex = colorIndex,
            contentDescription = colorContentDescription,
            expanded = colorMenuExpanded,
            onExpandChange = onColorMenuExpandChange,
            onSelectColor = onColorSelect,
          )
        }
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
      modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
    )

    if (stackProfilePillBelow) {
      ProfileSwitchPill(
        contentDescription = switchDescription,
        onClick = onSwitchToProfile,
        modifier = Modifier.padding(start = 4.dp),
      )
    }
  }
}

@Composable
private fun ProfileSwitchPill(
  contentDescription: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Surface(
    onClick = onClick,
    shape = RoundedCornerShape(99.dp),
    color = MaterialTheme.colorScheme.surfaceContainerHighest,
    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = modifier.semantics { this.contentDescription = contentDescription },
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(3.dp),
      modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
    ) {
      Icon(
        imageVector = Icons.Rounded.Person,
        contentDescription = null,
        modifier = Modifier.size(14.dp),
      )
      Text(
        text = stringResource(R.string.setup_profile_chip_label),
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        softWrap = false,
      )
    }
  }
}

@Composable
private fun ProfileSetupCard(
  name: String,
  colorIndex: Int,
  colorContentDescription: String,
  colorMenuExpanded: Boolean,
  onColorMenuExpandChange: (Boolean) -> Unit,
  onColorSelect: (Int) -> Unit,
  modifier: Modifier = Modifier,
) {
  val iconSize = 20.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.3f)
  Surface(
    shape = RoundedCornerShape(4.dp),
    color = Color.Transparent,
    border = BorderStroke(width = 1.dp, color = MaterialTheme.colorScheme.outline),
    modifier = modifier.heightIn(min = 56.dp),
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      modifier =
        Modifier.fillMaxWidth().padding(start = 12.dp, end = 11.dp, top = 8.dp, bottom = 8.dp),
    ) {
      Icon(
        imageVector = Icons.Rounded.Person,
        contentDescription = stringResource(R.string.cd_saved_profile),
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.size(iconSize),
      )
      Text(
        text = name,
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f),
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

@Composable
private fun BotSetupCard(
  tier: BotIntelligence,
  colorIndex: Int,
  colorContentDescription: String,
  colorMenuExpanded: Boolean,
  onColorMenuExpandChange: (Boolean) -> Unit,
  onColorSelect: (Int) -> Unit,
  stackTierChipBelow: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val tierLabel = stringResource(tier.presentation().labelRes)
  val clickDescription = stringResource(R.string.bot_tier_change_description, tierLabel)
  Surface(
    onClick = onClick,
    shape = RoundedCornerShape(4.dp),
    color = Color.Transparent,
    border = BorderStroke(width = 1.dp, color = MaterialTheme.colorScheme.outline),
    modifier =
      modifier.heightIn(min = 56.dp).semantics(mergeDescendants = true) {
        contentDescription = clickDescription
      },
  ) {
    if (stackTierChipBelow) {
      Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier =
          Modifier.fillMaxWidth().padding(start = 16.dp, end = 11.dp, top = 8.dp, bottom = 10.dp),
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
        BotTierBadge(
          tier = tier,
          containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
          contentColor = MaterialTheme.colorScheme.onSurface,
          verticalPadding = 5.dp,
          showDropdownIcon = true,
        )
      }
    } else {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier =
          Modifier.fillMaxWidth().padding(start = 12.dp, end = 11.dp, top = 8.dp, bottom = 8.dp),
      ) {
        BotCardLabel(modifier = Modifier.weight(1f))
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          BotTierBadge(
            tier = tier,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            contentColor = MaterialTheme.colorScheme.onSurface,
            verticalPadding = 5.dp,
            showDropdownIcon = true,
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
internal fun rememberPlayerPalettes() =
  with(MaterialTheme.colorScheme) {
    val isDark = LocalIsDarkTheme.current
    remember(primary, onPrimary, primaryContainer, onPrimaryContainer, isDark) {
      List(SetupPlayers.COLOR_SLOT_COUNT) { slot ->
        harmonizedPlayerAccentPalette(
          primary = primary,
          onPrimary = onPrimary,
          primaryContainer = primaryContainer,
          onPrimaryContainer = onPrimaryContainer,
          colorSlot = slot,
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
private fun BotCardLabel(
  modifier: Modifier = Modifier,
) {
  val iconSize = 20.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.3f)
  Row(
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(6.dp),
    modifier = modifier,
  ) {
    Icon(
      imageVector = Icons.Rounded.SmartToy,
      contentDescription = null,
      tint = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.size(iconSize),
    )
    Text(
      text = stringResource(R.string.setup_bot_field_label),
      style = MaterialTheme.typography.bodyLarge,
      color = MaterialTheme.colorScheme.onSurface,
      maxLines = 1,
      softWrap = false,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

@Composable
internal fun AddPlayerButton(
  label: String,
  icon: ImageVector,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val iconSize = 18.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.3f)
  OutlinedButton(
    onClick = onClick,
    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
    modifier = modifier,
  ) {
    Icon(
      imageVector = icon,
      contentDescription = null,
      modifier = Modifier.size(iconSize),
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

@Composable
internal fun BotDifficultyDialog(
  onSelect: (BotIntelligence) -> Unit,
  onDismiss: () -> Unit,
  selectedTier: BotIntelligence? = null,
  selectedColorIndex: Int? = null,
) {
  val palettes = rememberPlayerPalettes()
  val previewPalette = selectedColorIndex?.let {
    palettes[Math.floorMod(it, SetupPlayers.COLOR_SLOT_COUNT)]
  }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(text = stringResource(R.string.setup_choose_bot_difficulty_title)) },
    text = {
      Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
      ) {
        if (selectedTier != null && previewPalette != null) {
          Surface(
            shape = RoundedCornerShape(6.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(width = 1.dp, color = MaterialTheme.colorScheme.outline),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
              BotCardLabel(modifier = Modifier.weight(1f))
              BotTierBadge(
                tier = selectedTier,
                containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                contentColor = MaterialTheme.colorScheme.onSurface,
                verticalPadding = 4.dp,
                showDropdownIcon = false,
              )
              Box(
                modifier = Modifier.size(18.dp).clip(CircleShape).background(previewPalette.accent),
              )
            }
          }
          HorizontalDivider()
        }

        Column(
          verticalArrangement = Arrangement.spacedBy(4.dp),
          modifier = Modifier.fillMaxWidth(),
        ) {
          BotIntelligence.entries.forEach { tier ->
            val presentation = tier.presentation()
            val isSelected = selectedTier == tier
            val rowContainer =
              if (isSelected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent
            val primaryContent =
              if (isSelected) {
                MaterialTheme.colorScheme.onPrimaryContainer
              } else {
                MaterialTheme.colorScheme.onSurface
              }
            val secondaryContent =
              if (isSelected) {
                MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
              } else {
                MaterialTheme.colorScheme.onSurfaceVariant
              }
            val iconTint =
              if (isSelected) {
                MaterialTheme.colorScheme.onPrimaryContainer
              } else {
                MaterialTheme.colorScheme.primary
              }

            Surface(
              onClick = { onSelect(tier) },
              shape = RoundedCornerShape(12.dp),
              color = rowContainer,
              modifier = Modifier.fillMaxWidth(),
            ) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 10.dp),
              ) {
                Icon(
                  imageVector = Icons.Rounded.SmartToy,
                  contentDescription = null,
                  tint = iconTint,
                  modifier = Modifier.size(22.dp),
                )
                Column(
                  verticalArrangement = Arrangement.spacedBy(2.dp),
                  modifier = Modifier.weight(1f),
                ) {
                  Text(
                    text = stringResource(presentation.labelRes),
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                    color = primaryContent,
                  )
                  Text(
                    text = stringResource(presentation.subtitleRes),
                    style = MaterialTheme.typography.bodySmall,
                    color = secondaryContent,
                  )
                }
                if (isSelected) {
                  Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = stringResource(R.string.cd_selected),
                    tint = iconTint,
                    modifier = Modifier.size(18.dp),
                  )
                }
              }
            }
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
