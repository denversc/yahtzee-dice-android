package com.yahtzeedice.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.yahtzeedice.app.BuildConfig
import com.yahtzeedice.app.R
import com.yahtzeedice.app.engine.SetupPlayers
import com.yahtzeedice.app.engine.YahtzeeRules
import com.yahtzeedice.app.ui.dice.StaticDicePreviewRow

@Composable
fun SetupScreen(
  playerNames: List<String>,
  canCancel: Boolean,
  onNameChange: (Int, String) -> Unit,
  onAddPlayer: () -> Unit,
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
      playerNames = playerNames,
      onNameChange = onNameChange,
      onAddPlayer = onAddPlayer,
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
  playerNames: List<String>,
  onNameChange: (Int, String) -> Unit,
  onAddPlayer: () -> Unit,
  onRemovePlayer: (Int) -> Unit,
) {
  val focusManager = LocalFocusManager.current
  val focusRequesters = remember(playerNames.size) { List(playerNames.size) { FocusRequester() } }
  val canRemove = SetupPlayers.canRemove(playerNames)

  ElevatedCard(
    shape = RoundedCornerShape(20.dp),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(
      verticalArrangement = Arrangement.spacedBy(12.dp),
      modifier = Modifier.padding(20.dp),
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
          text = "${playerNames.size} / ${YahtzeeRules.MAX_PLAYERS}",
          style = MaterialTheme.typography.labelLarge,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }

      playerNames.forEachIndexed { index, name ->
        Row(
          verticalAlignment = Alignment.CenterVertically,
          modifier = Modifier.fillMaxWidth(),
        ) {
          OutlinedTextField(
            value = name,
            onValueChange = { onNameChange(index, it) },
            singleLine = true,
            label = { Text("Player ${index + 1}") },
            keyboardOptions =
              KeyboardOptions(
                capitalization = KeyboardCapitalization.Words,
                imeAction = if (index == playerNames.lastIndex) ImeAction.Done else ImeAction.Next,
              ),
            keyboardActions =
              KeyboardActions(
                onNext = { focusRequesters.getOrNull(index + 1)?.requestFocus() },
                onDone = { focusManager.clearFocus() },
              ),
            modifier = Modifier.weight(1f).focusRequester(focusRequesters[index]),
          )
          if (canRemove) {
            Spacer(modifier = Modifier.width(4.dp))
            IconButton(onClick = { onRemovePlayer(index) }) {
              Icon(
                imageVector = Icons.Filled.Close,
                contentDescription = "Remove player ${index + 1}",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }
      }

      if (SetupPlayers.canAdd(playerNames)) {
        OutlinedButton(
          onClick = onAddPlayer,
          modifier = Modifier.fillMaxWidth(),
        ) {
          Icon(
            imageVector = Icons.Filled.Add,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
          )
          Spacer(modifier = Modifier.width(6.dp))
          Text("Add Player")
        }
      }
    }
  }
}
