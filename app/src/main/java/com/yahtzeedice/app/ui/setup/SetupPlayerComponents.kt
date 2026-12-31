package com.yahtzeedice.app.ui.setup

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.yahtzeedice.app.R
import com.yahtzeedice.app.engine.BotIntelligence
import com.yahtzeedice.app.engine.PlayerType
import com.yahtzeedice.app.engine.SetupPlayer
import com.yahtzeedice.app.ui.bot.BotTierBadge
import com.yahtzeedice.app.ui.bot.presentation

private val AVATAR_BUTTON_SIZE = 44.dp
private val AVATAR_ROW_GAP = 8.dp
private val STACKED_CHIP_START_PADDING = AVATAR_BUTTON_SIZE + AVATAR_ROW_GAP
private val AVATAR_BUTTON_SHAPE = RoundedCornerShape(12.dp)

private data class AvatarButtonStyle(
  val containerColor: Color,
  val borderColor: Color,
  val borderWidth: Dp,
  val icon: ImageVector,
  val iconTint: Color,
)

@Composable
internal fun PlayerSetupRow(
  index: Int,
  isLast: Boolean,
  player: SetupPlayer,
  canRemove: Boolean,
  stackTierChipBelow: Boolean,
  focusRequester: FocusRequester,
  onNextFocus: () -> Unit,
  onDoneFocus: () -> Unit,
  onNameChange: (String) -> Unit,
  onTypeChange: (PlayerType) -> Unit,
  onRemove: () -> Unit,
) {
  var menuExpanded by remember { mutableStateOf(false) }
  val tier = player.botIntelligence
  val typeDescription =
    if (tier != null) {
      val tierLabel = stringResource(tier.presentation().labelRes)
      stringResource(R.string.cd_setup_player_type_bot, index + 1, tierLabel)
    } else {
      stringResource(R.string.cd_setup_player_type_human, index + 1)
    }

  Column(
    verticalArrangement = Arrangement.spacedBy(6.dp),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      modifier = Modifier.fillMaxWidth(),
    ) {
      Box {
        PlayerTypeAvatarButton(
          isBot = player.isBot,
          contentDescription = typeDescription,
          onClick = { menuExpanded = true },
        )

        PlayerTypeDropdownMenu(
          expanded = menuExpanded,
          currentType = player.type,
          onSelect = { selectedType ->
            menuExpanded = false
            onTypeChange(selectedType)
          },
          onDismiss = { menuExpanded = false },
        )
      }

      Spacer(modifier = Modifier.width(AVATAR_ROW_GAP))

      OutlinedTextField(
        value = player.name,
        onValueChange = onNameChange,
        singleLine = true,
        label = {
          Text(
            if (player.isBot) {
              stringResource(R.string.setup_bot_field_label)
            } else {
              stringResource(R.string.setup_player_field_label, index + 1)
            },
          )
        },
        trailingIcon =
          if (tier != null && !stackTierChipBelow) {
            {
              BotTierBadge(
                tier = tier,
                verticalPadding = 5.dp,
                onClick = { menuExpanded = true },
                modifier = Modifier.padding(end = 8.dp),
              )
            }
          } else {
            null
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
        modifier = Modifier.weight(1f).focusRequester(focusRequester),
      )

      if (canRemove) {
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

    if (tier != null && stackTierChipBelow) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(start = STACKED_CHIP_START_PADDING),
      ) {
        BotTierBadge(
          tier = tier,
          verticalPadding = 5.dp,
          onClick = { menuExpanded = true },
        )
      }
    }
  }
}

@Composable
private fun PlayerTypeAvatarButton(
  isBot: Boolean,
  contentDescription: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colorScheme = MaterialTheme.colorScheme
  val style =
    if (isBot) {
      AvatarButtonStyle(
        containerColor = colorScheme.primaryContainer,
        borderColor = colorScheme.primary,
        borderWidth = 1.2.dp,
        icon = Icons.Rounded.SmartToy,
        iconTint = colorScheme.primary,
      )
    } else {
      AvatarButtonStyle(
        containerColor = colorScheme.surfaceContainerHighest,
        borderColor = colorScheme.outlineVariant,
        borderWidth = 1.dp,
        icon = Icons.Rounded.Person,
        iconTint = colorScheme.onSurfaceVariant,
      )
    }

  Surface(
    shape = AVATAR_BUTTON_SHAPE,
    color = style.containerColor,
    border = BorderStroke(width = style.borderWidth, color = style.borderColor),
    modifier =
      modifier
        .size(AVATAR_BUTTON_SIZE)
        .clip(AVATAR_BUTTON_SHAPE)
        .semantics { this.contentDescription = contentDescription }
        .clickable(role = Role.DropdownList, onClick = onClick),
  ) {
    Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
      Icon(
        imageVector = style.icon,
        contentDescription = null,
        tint = style.iconTint,
        modifier = Modifier.size(21.dp),
      )
    }
  }
}

@Composable
private fun PlayerTypeDropdownMenu(
  expanded: Boolean,
  currentType: PlayerType,
  onSelect: (PlayerType) -> Unit,
  onDismiss: () -> Unit,
) {
  DropdownMenu(
    expanded = expanded,
    onDismissRequest = onDismiss,
  ) {
    PlayerTypeMenuItem(
      label = stringResource(R.string.setup_player_type_human),
      subtitle = null,
      icon = Icons.Rounded.Person,
      iconTint = MaterialTheme.colorScheme.onSurfaceVariant,
      selected = currentType == PlayerType.Human,
      onClick = { onSelect(PlayerType.Human) },
    )

    HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))

    BotIntelligence.entries.forEach { tier ->
      val optionType = PlayerType.Bot(tier)
      val presentation = tier.presentation()
      PlayerTypeMenuItem(
        label = stringResource(presentation.labelRes),
        subtitle = stringResource(presentation.subtitleRes),
        icon = Icons.Rounded.SmartToy,
        iconTint = MaterialTheme.colorScheme.primary,
        selected = currentType == optionType,
        onClick = { onSelect(optionType) },
      )
    }
  }
}

@Composable
private fun PlayerTypeMenuItem(
  label: String,
  subtitle: String?,
  icon: ImageVector,
  iconTint: Color,
  selected: Boolean,
  onClick: () -> Unit,
) {
  DropdownMenuItem(
    text = {
      if (subtitle != null) {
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
      } else {
        Text(
          text = label,
          fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        )
      }
    },
    leadingIcon = {
      Icon(
        imageVector = icon,
        contentDescription = null,
        tint = iconTint,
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
