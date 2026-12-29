package com.yahtzeedice.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.yahtzeedice.app.BuildConfig
import com.yahtzeedice.app.engine.YahtzeeRules

@Composable
fun SetupScreen(
  playerNames: List<String>,
  canCancel: Boolean,
  fullScreenEnabled: Boolean,
  onNameChange: (Int, String) -> Unit,
  onAddPlayer: () -> Unit,
  onRemovePlayer: (Int) -> Unit,
  onStartGame: () -> Unit,
  onCancel: () -> Unit,
) {
  Column(
    horizontalAlignment = Alignment.CenterHorizontally,
    modifier =
      Modifier.fillMaxSize()
        .then(if (fullScreenEnabled) Modifier else Modifier.systemBarsPadding())
        .imePadding()
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 24.dp, vertical = 28.dp),
  ) {
    Spacer(modifier = Modifier.height(12.dp))

    Row(
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically,
      modifier = Modifier.fillMaxWidth(0.86f),
    ) {
      val tilts = listOf(-8f, 5f, -3f, 6f, -5f)
      listOf(1, 2, 3, 4, 5).forEachIndexed { idx, face ->
        StaticDiePreview(
          face = face,
          modifier = Modifier.weight(1f).graphicsLayer { rotationZ = tilts[idx] },
        )
      }
    }

    Spacer(modifier = Modifier.height(24.dp))

    Text(
      text = "Yahtzee Dice",
      style = MaterialTheme.typography.headlineLarge,
      fontWeight = FontWeight.Bold,
      color = MaterialTheme.colorScheme.onBackground,
    )
    Spacer(modifier = Modifier.height(4.dp))
    Text(
      text = "Official rules · 1 to 6 players",
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    Spacer(modifier = Modifier.height(28.dp))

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
                  imeAction =
                    if (index == playerNames.lastIndex) ImeAction.Done else ImeAction.Next,
                ),
              modifier = Modifier.weight(1f),
            )
            if (playerNames.size > YahtzeeRules.MIN_PLAYERS) {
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

        if (playerNames.size < YahtzeeRules.MAX_PLAYERS) {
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

    Spacer(modifier = Modifier.height(24.dp))

    Button(
      onClick = onStartGame,
      shape = RoundedCornerShape(14.dp),
      modifier = Modifier.fillMaxWidth().height(52.dp),
    ) {
      Text(
        text = "Start Game",
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
      )
    }

    if (canCancel) {
      Spacer(modifier = Modifier.height(8.dp))
      TextButton(onClick = onCancel) {
        Text("Back to Current Game")
      }
    }

    Spacer(modifier = Modifier.height(20.dp))
    Text(
      text = "v${BuildConfig.VERSION_NAME} · ${BuildConfig.BUILD_TIME_UTC}",
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
    )
  }
}
