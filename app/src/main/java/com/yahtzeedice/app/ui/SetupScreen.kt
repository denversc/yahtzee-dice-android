package com.yahtzeedice.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yahtzeedice.app.BuildConfig
import com.yahtzeedice.app.R
import com.yahtzeedice.app.engine.BotIntelligence
import com.yahtzeedice.app.engine.PlayerType
import com.yahtzeedice.app.engine.SetupPlayer
import com.yahtzeedice.app.engine.SetupPlayers
import com.yahtzeedice.app.engine.YahtzeeRules
import com.yahtzeedice.app.ui.dice.StaticDicePreviewRow

@Composable
fun SetupScreen(
  players: List<SetupPlayer>,
  canCancel: Boolean,
  onNameChange: (Int, String) -> Unit,
  onTypeChange: (Int, PlayerType) -> Unit,
  onAddHuman: () -> Unit,
  onAddBot: () -> Unit,
  onRemovePlayer: (Int) -> Unit,
  onStartGame: () -> Unit,
  onCancel: () -> Unit,
  versionName: String = BuildConfig.VERSION_NAME,
) {
  BackHandler(enabled = canCancel, onBack = onCancel)

  Column(
    horizontalAlignment = Alignment.CenterHorizontally,
    modifier =
      Modifier.fillMaxSize()
        .safeDrawingPadding()
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 24.dp, vertical = 28.dp),
  ) {
    Spacer(modifier = Modifier.height(12.dp))

    StaticDicePreviewRow(
      faces = listOf(1, 2, 3, 4, 5),
      tiltsDeg = listOf(-8f, 5f, -3f, 6f, -5f),
      modifier = Modifier.fillMaxWidth(0.92f),
    )

    Spacer(modifier = Modifier.height(24.dp))

    Text(
      text = stringResource(R.string.app_name),
      style = MaterialTheme.typography.headlineLarge,
      fontWeight = FontWeight.Bold,
      color = MaterialTheme.colorScheme.onBackground,
    )

    Spacer(modifier = Modifier.height(28.dp))

    PlayerSetupCard(
      players = players,
      onNameChange = onNameChange,
      onTypeChange = onTypeChange,
      onAddHuman = onAddHuman,
      onAddBot = onAddBot,
      onRemovePlayer = onRemovePlayer,
    )

    Spacer(modifier = Modifier.height(24.dp))

    Button(
      onClick = onStartGame,
      shape = RoundedCornerShape(14.dp),
      modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
    ) {
      Text(
        text = "Start Game",
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(vertical = 4.dp),
      )
    }

    if (canCancel) {
      Spacer(modifier = Modifier.height(8.dp))
      TextButton(onClick = onCancel) { Text("Back to Current Game") }
    }

    Spacer(modifier = Modifier.height(20.dp))
    Text(
      text = "v$versionName",
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
    )
  }
}

@Composable
private fun PlayerSetupCard(
  players: List<SetupPlayer>,
  onNameChange: (Int, String) -> Unit,
  onTypeChange: (Int, PlayerType) -> Unit,
  onAddHuman: () -> Unit,
  onAddBot: () -> Unit,
  onRemovePlayer: (Int) -> Unit,
) {
  val focusManager = LocalFocusManager.current
  val fontScale = LocalDensity.current.fontScale
  val focusRequesters = remember(players.size) { List(players.size) { FocusRequester() } }
  val canRemove = SetupPlayers.canRemove(players)

  ElevatedCard(
    shape = RoundedCornerShape(20.dp),
    modifier = Modifier.fillMaxWidth(),
  ) {
    BoxWithConstraints(modifier = Modifier.fillMaxWidth().padding(20.dp)) {
      val stackCompact =
        shouldStackSetupControls(maxWidthDp = maxWidth.value, fontScale = fontScale)

      Column(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
          modifier = Modifier.fillMaxWidth(),
        ) {
          Text(
            text = "Players",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
          )
          Text(
            text = "${players.size} / ${YahtzeeRules.MAX_PLAYERS}",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }

        players.forEachIndexed { index, player ->
          PlayerSetupRow(
            index = index,
            isLast = index == players.lastIndex,
            player = player,
            canRemove = canRemove,
            stackTierChipBelow = stackCompact,
            focusRequester = focusRequesters[index],
            onNextFocus = { focusRequesters.getOrNull(index + 1)?.requestFocus() },
            onDoneFocus = { focusManager.clearFocus() },
            onNameChange = { onNameChange(index, it) },
            onTypeChange = { onTypeChange(index, it) },
            onRemove = { onRemovePlayer(index) },
          )
        }

        if (SetupPlayers.canAdd(players)) {
          if (stackCompact) {
            Column(
              verticalArrangement = Arrangement.spacedBy(8.dp),
              modifier = Modifier.fillMaxWidth(),
            ) {
              AddHumanButton(onClick = onAddHuman, modifier = Modifier.fillMaxWidth())
              AddBotButton(onClick = onAddBot, modifier = Modifier.fillMaxWidth())
            }
          } else {
            Row(
              horizontalArrangement = Arrangement.spacedBy(10.dp),
              modifier = Modifier.fillMaxWidth(),
            ) {
              AddHumanButton(onClick = onAddHuman, modifier = Modifier.weight(1f))
              AddBotButton(onClick = onAddBot, modifier = Modifier.weight(1f))
            }
          }
        }
      }
    }
  }
}

@Composable
private fun PlayerSetupRow(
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
      "Player ${index + 1} type: Bot, ${tier.displayName}. Tap to change"
    } else {
      "Player ${index + 1} type: Human. Tap to change"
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
        val iconShape = RoundedCornerShape(12.dp)
        Surface(
          shape = iconShape,
          color =
            if (player.isBot) {
              MaterialTheme.colorScheme.primaryContainer
            } else {
              MaterialTheme.colorScheme.surfaceContainerHighest
            },
          border =
            BorderStroke(
              width = if (player.isBot) 1.2.dp else 1.dp,
              color =
                if (player.isBot) {
                  MaterialTheme.colorScheme.primary
                } else {
                  MaterialTheme.colorScheme.outlineVariant
                },
            ),
          modifier =
            Modifier.size(44.dp)
              .clip(iconShape)
              .semantics { contentDescription = typeDescription }
              .clickable(role = Role.DropdownList) { menuExpanded = true },
        ) {
          Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
            Icon(
              imageVector = if (player.isBot) Icons.Rounded.SmartToy else Icons.Rounded.Person,
              contentDescription = null,
              tint =
                if (player.isBot) {
                  MaterialTheme.colorScheme.primary
                } else {
                  MaterialTheme.colorScheme.onSurfaceVariant
                },
              modifier = Modifier.size(21.dp),
            )
          }
        }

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

      Spacer(modifier = Modifier.width(8.dp))

      OutlinedTextField(
        value = player.name,
        onValueChange = onNameChange,
        singleLine = true,
        label = { Text(if (player.isBot) "Bot" else "Player ${index + 1}") },
        trailingIcon =
          if (tier != null && !stackTierChipBelow) {
            {
              BotTierChip(
                tier = tier,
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
            contentDescription = "Remove ${if (player.isBot) "bot" else "player"} ${index + 1}",
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }

    if (tier != null && stackTierChipBelow) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(start = 52.dp),
      ) {
        BotTierChip(
          tier = tier,
          onClick = { menuExpanded = true },
        )
      }
    }
  }
}

@Composable
private fun BotTierChip(
  tier: BotIntelligence,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val chipShape = RoundedCornerShape(99.dp)
  Surface(
    shape = chipShape,
    color = MaterialTheme.colorScheme.primaryContainer,
    modifier =
      modifier
        .clip(chipShape)
        .semantics {
          contentDescription = "Bot intelligence: ${tier.displayName}. Tap to change"
        }
        .clickable(role = Role.DropdownList, onClick = onClick),
  ) {
    Text(
      text = tier.displayName,
      style = MaterialTheme.typography.labelMedium,
      fontWeight = FontWeight.SemiBold,
      color = MaterialTheme.colorScheme.onPrimaryContainer,
      maxLines = 1,
      softWrap = false,
      modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
    )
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
    DropdownMenuItem(
      text = {
        Text(
          text = "Human",
          fontWeight =
            if (currentType == PlayerType.Human) FontWeight.SemiBold else FontWeight.Normal,
        )
      },
      leadingIcon = {
        Icon(
          imageVector = Icons.Rounded.Person,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      },
      trailingIcon =
        if (currentType == PlayerType.Human) {
          {
            Icon(
              imageVector = Icons.Rounded.Check,
              contentDescription = "Selected",
              tint = MaterialTheme.colorScheme.primary,
              modifier = Modifier.size(18.dp),
            )
          }
        } else {
          null
        },
      onClick = { onSelect(PlayerType.Human) },
    )

    HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))

    BotIntelligence.entries.forEach { tier ->
      val optionType = PlayerType.Bot(tier)
      val isSelected = currentType == optionType
      DropdownMenuItem(
        text = {
          Text(
            text = tier.displayName,
            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
          )
        },
        leadingIcon = {
          Icon(
            imageVector = Icons.Rounded.SmartToy,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
          )
        },
        trailingIcon =
          if (isSelected) {
            {
              Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = "Selected",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
              )
            }
          } else {
            null
          },
        onClick = { onSelect(optionType) },
      )
    }
  }
}

@Composable
private fun AddHumanButton(
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  OutlinedButton(
    onClick = onClick,
    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
    modifier = modifier,
  ) {
    Icon(
      imageVector = Icons.Filled.Add,
      contentDescription = null,
      modifier = Modifier.size(18.dp),
    )
    Spacer(modifier = Modifier.width(6.dp))
    Text(
      text = "Add Human",
      maxLines = 1,
      softWrap = false,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

@Composable
private fun AddBotButton(
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  OutlinedButton(
    onClick = onClick,
    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
    modifier = modifier,
  ) {
    Icon(
      imageVector = Icons.Rounded.SmartToy,
      contentDescription = null,
      modifier = Modifier.size(18.dp),
    )
    Spacer(modifier = Modifier.width(6.dp))
    Text(
      text = "Add Bot",
      maxLines = 1,
      softWrap = false,
      overflow = TextOverflow.Ellipsis,
    )
  }
}
