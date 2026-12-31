package com.yahtzeedice.app.ui.setup

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.yahtzeedice.app.BuildConfig
import com.yahtzeedice.app.R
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
        text = stringResource(R.string.setup_start_game),
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(vertical = 4.dp),
      )
    }

    if (canCancel) {
      Spacer(modifier = Modifier.height(8.dp))
      TextButton(onClick = onCancel) { Text(stringResource(R.string.setup_back_to_current_game)) }
    }

    Spacer(modifier = Modifier.height(20.dp))
    Text(
      text = stringResource(R.string.setup_version_short, BuildConfig.VERSION_NAME),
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
            text = stringResource(R.string.setup_players_heading),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
          )
          Text(
            text =
              stringResource(
                R.string.setup_players_count,
                players.size,
                YahtzeeRules.MAX_PLAYERS,
              ),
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
          val addHumanLabel = stringResource(R.string.setup_add_human)
          val addBotLabel = stringResource(R.string.setup_add_bot)
          if (stackCompact) {
            Column(
              verticalArrangement = Arrangement.spacedBy(8.dp),
              modifier = Modifier.fillMaxWidth(),
            ) {
              AddPlayerButton(
                label = addHumanLabel,
                icon = Icons.Filled.Add,
                onClick = onAddHuman,
                modifier = Modifier.fillMaxWidth(),
              )
              AddPlayerButton(
                label = addBotLabel,
                icon = Icons.Rounded.SmartToy,
                onClick = onAddBot,
                modifier = Modifier.fillMaxWidth(),
              )
            }
          } else {
            Row(
              horizontalArrangement = Arrangement.spacedBy(10.dp),
              modifier = Modifier.fillMaxWidth(),
            ) {
              AddPlayerButton(
                label = addHumanLabel,
                icon = Icons.Filled.Add,
                onClick = onAddHuman,
                modifier = Modifier.weight(1f),
              )
              AddPlayerButton(
                label = addBotLabel,
                icon = Icons.Rounded.SmartToy,
                onClick = onAddBot,
                modifier = Modifier.weight(1f),
              )
            }
          }
        }
      }
    }
  }
}
