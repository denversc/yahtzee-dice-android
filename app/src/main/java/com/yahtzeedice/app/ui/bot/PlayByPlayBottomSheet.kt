package com.yahtzeedice.app.ui.bot

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.History
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import com.yahtzeedice.app.R
import com.yahtzeedice.app.data.BotPlayByPlayEntry
import com.yahtzeedice.app.data.BotPlayByPlayRoll
import com.yahtzeedice.app.engine.PlayerScorecard
import com.yahtzeedice.app.ui.PlayerAccentPalette
import com.yahtzeedice.app.ui.applyHideStatusBar
import com.yahtzeedice.app.ui.harmonizedPlayerAccentPalette
import com.yahtzeedice.app.ui.theme.LocalIsDarkTheme

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlayByPlayBottomSheet(
  entries: List<BotPlayByPlayEntry>,
  players: List<PlayerScorecard>,
  hideStatusBar: Boolean,
  onDismiss: () -> Unit,
) {
  val sheetState =
    rememberBottomSheetState(
      initialValue = SheetValue.Hidden,
      enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
  val reversedEntries = remember(entries) { entries.asReversed() }

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    contentWindowInsets = { WindowInsets.navigationBars },
  ) {
    if (hideStatusBar) {
      val sheetView = LocalView.current
      SideEffect {
        val window = (sheetView.parent as? DialogWindowProvider)?.window ?: return@SideEffect
        window.applyHideStatusBar(enabled = true)
      }
    }

    Column(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
    ) {
      Text(
        text = stringResource(R.string.play_by_play_title),
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(bottom = 12.dp),
      )

      if (reversedEntries.isEmpty()) {
        Column(
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(8.dp),
          modifier = Modifier.fillMaxWidth().padding(vertical = 36.dp),
        ) {
          Icon(
            imageVector = Icons.Rounded.History,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(36.dp),
          )
          Text(
            text = stringResource(R.string.play_by_play_empty_title),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
          )
          Text(
            text = stringResource(R.string.play_by_play_empty_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
          )
        }
      } else {
        LazyColumn(
          modifier = Modifier.fillMaxWidth().heightIn(max = 460.dp),
          contentPadding = PaddingValues(bottom = 24.dp),
          verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          itemsIndexed(
            items = reversedEntries,
            key = { index, entry ->
              "$index-${entry.roundNumber}-${entry.playerIndex}-${entry.scoredCategory.name}"
            },
          ) { _, entry ->
            val colorIndex =
              players.getOrNull(entry.playerIndex)?.colorIndex ?: entry.playerIndex
            val colorScheme = MaterialTheme.colorScheme
            val isDark = LocalIsDarkTheme.current
            val palette =
              remember(
                colorScheme.primary,
                colorScheme.onPrimary,
                colorScheme.primaryContainer,
                colorScheme.onPrimaryContainer,
                colorIndex,
                isDark,
              ) {
                harmonizedPlayerAccentPalette(
                  primary = colorScheme.primary,
                  onPrimary = colorScheme.onPrimary,
                  primaryContainer = colorScheme.primaryContainer,
                  onPrimaryContainer = colorScheme.onPrimaryContainer,
                  colorSlot = colorIndex,
                  isDark = isDark,
                )
              }
            PlayByPlayTurnCard(entry = entry, palette = palette)
          }
        }
      }
    }
  }
}

@Composable
private fun PlayByPlayTurnCard(
  entry: BotPlayByPlayEntry,
  palette: PlayerAccentPalette,
) {
  Surface(
    shape = RoundedCornerShape(16.dp),
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(
      modifier = Modifier.fillMaxWidth().padding(14.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Box(
          modifier =
            Modifier.size(10.dp).clip(CircleShape).background(palette.accent),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
          text = entry.playerName,
          style = MaterialTheme.typography.titleSmall,
          fontWeight = FontWeight.Bold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f, fill = false),
        )
        Spacer(modifier = Modifier.width(8.dp))
        BotTierBadge(
          tier = entry.botIntelligence,
          containerColor = palette.container,
          contentColor = palette.onContainer,
          verticalPadding = 2.dp,
        )
        Spacer(modifier = Modifier.weight(1f))
        Text(
          text = stringResource(R.string.play_by_play_round, entry.roundNumber),
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
        )
      }

      if (entry.rolls.isNotEmpty()) {
        Column(
          verticalArrangement = Arrangement.spacedBy(8.dp),
          modifier = Modifier.fillMaxWidth(),
        ) {
          entry.rolls.forEach { roll ->
            PlayByPlayRollRow(roll = roll, palette = palette)
          }
        }
      }

      HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Text(
          text = stringResource(R.string.play_by_play_scored_label, entry.scoredCategory.displayName),
          style = MaterialTheme.typography.bodyMedium,
          fontWeight = FontWeight.SemiBold,
          modifier = Modifier.weight(1f),
        )
        Surface(
          shape = RoundedCornerShape(99.dp),
          color = palette.container,
        ) {
          Text(
            text = stringResource(R.string.play_by_play_points, entry.scoredPoints),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = palette.onContainer,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
          )
        }
      }
    }
  }
}

@Composable
private fun PlayByPlayRollRow(
  roll: BotPlayByPlayRoll,
  palette: PlayerAccentPalette,
) {
  Column(
    verticalArrangement = Arrangement.spacedBy(4.dp),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Text(
        text = stringResource(R.string.play_by_play_roll_short, roll.rollNumber),
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.width(22.dp),
      )
      Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        roll.dice.forEachIndexed { index, value ->
          val isHeld = roll.held.getOrElse(index) { false }
          MiniDieChip(value = value, isHeld = isHeld, palette = palette)
        }
      }
    }
    Text(
      text = roll.message,
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurface,
      modifier = Modifier.padding(start = 28.dp),
    )
  }
}

@Composable
private fun MiniDieChip(
  value: Int,
  isHeld: Boolean,
  palette: PlayerAccentPalette,
) {
  val bgColor = if (isHeld) palette.container else MaterialTheme.colorScheme.surfaceContainerHighest
  val fgColor = if (isHeld) palette.onContainer else MaterialTheme.colorScheme.onSurface
  val borderColor = if (isHeld) palette.accent else MaterialTheme.colorScheme.outlineVariant
  val description =
    if (isHeld) {
      stringResource(R.string.play_by_play_die_held_cd, value)
    } else {
      stringResource(R.string.play_by_play_die_cd, value)
    }

  Box(
    contentAlignment = Alignment.Center,
    modifier =
      Modifier.size(22.dp)
        .clip(RoundedCornerShape(6.dp))
        .background(bgColor)
        .border(width = if (isHeld) 1.5.dp else 0.75.dp, color = borderColor, shape = RoundedCornerShape(6.dp))
        .semantics { contentDescription = description },
  ) {
    Text(
      text = value.toString(),
      style = MaterialTheme.typography.labelSmall,
      fontWeight = if (isHeld) FontWeight.Bold else FontWeight.Medium,
      color = fgColor,
      maxLines = 1,
    )
  }
}
