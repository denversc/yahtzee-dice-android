package com.yahtzeedice.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Casino
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yahtzeedice.app.BuildConfig
import com.yahtzeedice.app.engine.GamePhase
import com.yahtzeedice.app.engine.PlayerScorecard
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeGameState
import com.yahtzeedice.app.engine.YahtzeeRules

private val CategoryColumnWidth = 112.dp
private val MinPlayerColumnWidth = 78.dp

@Composable
fun GameScreen(
  game: YahtzeeGameState,
  showNewGameConfirm: Boolean,
  onRoll: () -> Unit,
  onToggleHold: (Int) -> Unit,
  onScoreCategory: (YahtzeeCategory) -> Unit,
  onUndo: () -> Unit,
  onNewGameClick: () -> Unit,
  onDismissNewGameConfirm: () -> Unit,
  onConfirmNewGame: () -> Unit,
  onPlayAgain: () -> Unit,
) {
  val haptics = LocalHapticFeedback.current
  var showGameOverDialog by
    remember(game.phase) { mutableStateOf(game.phase == GamePhase.GAME_OVER) }
  var showAboutDialog by remember { mutableStateOf(false) }

  Column(
    modifier =
      Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding(),
  ) {
    GameTopBar(
      game = game,
      onUndo = {
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        onUndo()
      },
      onNewGameClick = onNewGameClick,
      onAboutClick = { showAboutDialog = true },
    )

    if (game.phase == GamePhase.GAME_OVER) {
      GameOverBanner(
        game = game,
        onShowStandings = { showGameOverDialog = true },
        onPlayAgain = onPlayAgain,
      )
    } else {
      DiceTrayCard(
        game = game,
        onRoll = {
          haptics.performHapticFeedback(HapticFeedbackType.LongPress)
          onRoll()
        },
        onToggleHold = { index ->
          haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
          onToggleHold(index)
        },
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
      )
    }

    Spacer(modifier = Modifier.height(6.dp))

    ScorecardSection(
      game = game,
      onScoreCategory = { category ->
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        onScoreCategory(category)
      },
      modifier =
        Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 8.dp),
    )
  }

  if (showNewGameConfirm) {
    AlertDialog(
      onDismissRequest = onDismissNewGameConfirm,
      title = { Text("Start a new game?") },
      text = { Text("Your current game scores will be replaced.") },
      confirmButton = {
        Button(onClick = onConfirmNewGame) {
          Text("New Game")
        }
      },
      dismissButton = {
        TextButton(onClick = onDismissNewGameConfirm) {
          Text("Cancel")
        }
      },
    )
  }

  if (showAboutDialog) {
    AlertDialog(
      onDismissRequest = { showAboutDialog = false },
      icon = {
        Icon(
          imageVector = Icons.Filled.Casino,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.primary,
        )
      },
      title = { Text("Yahtzee Dice") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Text("Version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
          Text(
            text = "Built ${BuildConfig.BUILD_TIME_UTC}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      },
      confirmButton = {
        TextButton(onClick = { showAboutDialog = false }) {
          Text("Close")
        }
      },
    )
  }

  if (game.phase == GamePhase.GAME_OVER && showGameOverDialog) {
    GameOverDialog(
      game = game,
      onDismiss = { showGameOverDialog = false },
      onPlayAgain = onPlayAgain,
      onNewGame = onNewGameClick,
    )
  }
}

@Composable
private fun GameTopBar(
  game: YahtzeeGameState,
  onUndo: () -> Unit,
  onNewGameClick: () -> Unit,
  onAboutClick: () -> Unit,
) {
  val activeName = game.currentPlayer?.name ?: "Yahtzee"
  Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier =
      Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 2.dp),
  ) {
    Column(modifier = Modifier.weight(1f)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
          text = if (game.phase == GamePhase.GAME_OVER) "Final Scores" else activeName,
          style = MaterialTheme.typography.titleLarge,
          fontWeight = FontWeight.Bold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f, fill = false),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Surface(
          shape = RoundedCornerShape(99.dp),
          color = MaterialTheme.colorScheme.secondaryContainer,
        ) {
          Text(
            text =
              if (game.phase == GamePhase.GAME_OVER) "Done"
              else "R${game.currentRound}/${YahtzeeCategory.entries.size}",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
          )
        }
      }
    }
    IconButton(onClick = onUndo, enabled = game.canUndo) {
      Icon(
        imageVector = Icons.AutoMirrored.Filled.Undo,
        contentDescription = "Undo last score",
      )
    }
    IconButton(onClick = onNewGameClick) {
      Icon(
        imageVector = Icons.Filled.Refresh,
        contentDescription = "New game",
      )
    }
    IconButton(onClick = onAboutClick) {
      Icon(
        imageVector = Icons.Filled.Info,
        contentDescription = "About",
      )
    }
  }
}

@Composable
private fun DiceTrayCard(
  game: YahtzeeGameState,
  onRoll: () -> Unit,
  onToggleHold: (Int) -> Unit,
  modifier: Modifier = Modifier,
) {
  ElevatedCard(
    shape = RoundedCornerShape(18.dp),
    modifier = modifier.fillMaxWidth(),
  ) {
    Column(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp),
    ) {
      AnimatedVisibility(
        visible = game.lastEventMessage != null,
        enter = fadeIn(),
        exit = fadeOut(),
      ) {
        Surface(
          shape = RoundedCornerShape(99.dp),
          color = MaterialTheme.colorScheme.tertiaryContainer,
          modifier = Modifier.padding(bottom = 8.dp).align(Alignment.CenterHorizontally),
        ) {
          Text(
            text = game.lastEventMessage.orEmpty(),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onTertiaryContainer,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
          )
        }
      }

      Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth(),
      ) {
        game.dice.forEachIndexed { index, value ->
          DieView(
            value = value,
            isRolled = game.rollCount > 0,
            isHeld = game.held[index],
            canToggleHold = game.canHold,
            rollSequence = game.rollSequence,
            index = index,
            onToggleHold = { onToggleHold(index) },
            modifier = Modifier.weight(1f),
          )
        }
      }

      Spacer(modifier = Modifier.height(6.dp))

      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
          ) {
            repeat(YahtzeeRules.MAX_ROLLS_PER_TURN) { idx ->
              val used = idx < game.rollCount
              Box(
                modifier =
                  Modifier.size(9.dp)
                    .clip(CircleShape)
                    .background(
                      if (used) MaterialTheme.colorScheme.primary
                      else MaterialTheme.colorScheme.outlineVariant,
                    ),
              )
            }
            Spacer(modifier = Modifier.width(4.dp))
            Text(
              text =
                when (game.rollCount) {
                  0 -> "Roll to start turn"
                  1 -> "Roll 1 of 3"
                  2 -> "Roll 2 of 3"
                  else -> "Pick a box to score"
                },
              style = MaterialTheme.typography.labelLarge,
              fontWeight = FontWeight.SemiBold,
              color = MaterialTheme.colorScheme.onSurface,
            )
          }
          Text(
            text =
              when (game.rollCount) {
                0 -> "Tap Roll Dice below"
                1,
                2 -> "Tap dice to hold · Sum ${game.diceSum}"
                else -> "Final roll · Sum ${game.diceSum}"
              },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }

        Button(
          onClick = onRoll,
          enabled = game.canRoll,
          shape = RoundedCornerShape(12.dp),
          modifier = Modifier.height(44.dp),
        ) {
          Icon(
            imageVector = Icons.Filled.Casino,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
          )
          Spacer(modifier = Modifier.width(6.dp))
          Text(
            text =
              when (game.rollCount) {
                0 -> "Roll Dice"
                1,
                2 -> "Roll Again"
                else -> "Score"
              },
            fontWeight = FontWeight.SemiBold,
          )
        }
      }
    }
  }
}

@Composable
private fun GameOverBanner(
  game: YahtzeeGameState,
  onShowStandings: () -> Unit,
  onPlayAgain: () -> Unit,
) {
  val winner = game.rankings().firstOrNull()
  ElevatedCard(
    shape = RoundedCornerShape(18.dp),
    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
      Icon(
        imageVector = Icons.Filled.EmojiEvents,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.size(32.dp),
      )
      Spacer(modifier = Modifier.width(12.dp))
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text =
            if (game.players.size == 1) "Game Complete!"
            else "${winner?.scorecard?.name.orEmpty()} wins!",
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.Bold,
        )
        Text(
          text = "Top score: ${winner?.scorecard?.grandTotal ?: 0}",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      TextButton(onClick = onShowStandings) {
        Text("Results")
      }
      Button(onClick = onPlayAgain, shape = RoundedCornerShape(10.dp)) {
        Text("Again")
      }
    }
  }
}

@Composable
private fun ScorecardSection(
  game: YahtzeeGameState,
  onScoreCategory: (YahtzeeCategory) -> Unit,
  modifier: Modifier = Modifier,
) {
  val eligibleScores = game.eligibleScores
  val horizontalScroll = rememberScrollState()
  val verticalScroll = rememberScrollState()
  val density = LocalDensity.current

  Surface(
    shape = RoundedCornerShape(16.dp),
    tonalElevation = 1.dp,
    modifier = modifier,
  ) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
      val playerCount = game.players.size.coerceAtLeast(1)
      val availableForPlayers = (maxWidth - CategoryColumnWidth).coerceAtLeast(MinPlayerColumnWidth)
      val columnWidth: Dp = maxOf(MinPlayerColumnWidth, availableForPlayers / playerCount)

      LaunchedEffect(game.currentPlayerIndex, columnWidth) {
        if (game.phase == GamePhase.PLAYING && game.players.size > 1) {
          val colPx = with(density) { columnWidth.toPx() }
          val viewportPx = with(density) { availableForPlayers.toPx() }
          val targetStart = game.currentPlayerIndex * colPx
          val targetEnd = targetStart + colPx
          val scrollPos = horizontalScroll.value.toFloat()
          if (targetStart < scrollPos) {
            horizontalScroll.animateScrollTo(targetStart.toInt())
          } else if (targetEnd > scrollPos + viewportPx) {
            horizontalScroll.animateScrollTo((targetEnd - viewportPx).toInt().coerceAtLeast(0))
          }
        }
      }

      Column(modifier = Modifier.fillMaxSize()) {
        // Sticky player header row
        Row(
          modifier =
            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHigh),
        ) {
          Box(
            contentAlignment = Alignment.CenterStart,
            modifier = Modifier.width(CategoryColumnWidth).height(46.dp).padding(start = 12.dp),
          ) {
            Text(
              text = "CATEGORY",
              style = MaterialTheme.typography.labelSmall,
              fontWeight = FontWeight.Bold,
              letterSpacing = 0.8.sp,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          Row(modifier = Modifier.horizontalScroll(horizontalScroll)) {
            game.players.forEachIndexed { index, card ->
              val isActive = game.phase == GamePhase.PLAYING && index == game.currentPlayerIndex
              PlayerHeaderCell(
                card = card,
                isActive = isActive,
                width = columnWidth,
              )
            }
          }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        // Scrollable body
        Row(
          modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(verticalScroll),
        ) {
          // Fixed category label column
          Column(modifier = Modifier.width(CategoryColumnWidth)) {
            YahtzeeCategory.upperCategories.forEach { category ->
              CategoryLabelCell(
                label = category.displayName,
                height = 38.dp,
              )
              ThinRowDivider()
            }
            SummaryLabelCell(label = "Upper Sum", height = 31.dp)
            ThinRowDivider()
            SummaryLabelCell(label = "Bonus (63+)", height = 31.dp)
            ThinRowDivider()
            SummaryLabelCell(label = "Upper Total", height = 34.dp, emphasize = true)
            HorizontalDivider(thickness = 1.5.dp, color = MaterialTheme.colorScheme.outlineVariant)

            YahtzeeCategory.lowerCategories.forEach { category ->
              CategoryLabelCell(
                label = category.displayName,
                height = 38.dp,
              )
              ThinRowDivider()
            }
            SummaryLabelCell(label = "YZ Bonus", height = 31.dp)
            ThinRowDivider()
            SummaryLabelCell(label = "Lower Total", height = 34.dp, emphasize = true)
            HorizontalDivider(thickness = 1.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
            SummaryLabelCell(
              label = "GRAND TOTAL",
              height = 42.dp,
              emphasize = true,
              isGrand = true,
            )
          }

          // Horizontally scrollable player columns (shared scroll state with header)
          Row(modifier = Modifier.horizontalScroll(horizontalScroll)) {
            game.players.forEachIndexed { playerIndex, card ->
              val isActive =
                game.phase == GamePhase.PLAYING && playerIndex == game.currentPlayerIndex
              Column(
                modifier =
                  Modifier.width(columnWidth)
                    .background(
                      if (isActive) {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.22f)
                      } else {
                        Color.Transparent
                      },
                    ),
              ) {
                YahtzeeCategory.upperCategories.forEach { category ->
                  ScoreCell(
                    recorded = card.scores[category],
                    preview = if (isActive) eligibleScores[category] else null,
                    isActiveColumn = isActive,
                    isSelectable = isActive && category in eligibleScores,
                    height = 38.dp,
                    onClick = { onScoreCategory(category) },
                  )
                  ThinRowDivider()
                }
                SummaryValueCell(
                  text = "${card.upperSubtotal}",
                  height = 31.dp,
                  muted = card.upperSubtotal == 0,
                )
                ThinRowDivider()
                SummaryValueCell(
                  text =
                    when {
                      card.upperBonus > 0 -> "+${card.upperBonus}"
                      card.upperComplete -> "0"
                      else -> "-${card.pointsToUpperBonus}"
                    },
                  height = 31.dp,
                  accent = card.upperBonus > 0,
                  muted = card.upperBonus == 0,
                )
                ThinRowDivider()
                SummaryValueCell(
                  text = "${card.upperTotal}",
                  height = 34.dp,
                  emphasize = true,
                )
                HorizontalDivider(
                  thickness = 1.5.dp,
                  color = MaterialTheme.colorScheme.outlineVariant,
                )

                YahtzeeCategory.lowerCategories.forEach { category ->
                  ScoreCell(
                    recorded = card.scores[category],
                    preview = if (isActive) eligibleScores[category] else null,
                    isActiveColumn = isActive,
                    isSelectable = isActive && category in eligibleScores,
                    height = 38.dp,
                    onClick = { onScoreCategory(category) },
                  )
                  ThinRowDivider()
                }
                SummaryValueCell(
                  text = if (card.yahtzeeBonusCount > 0) "+${card.yahtzeeBonusPoints}" else "—",
                  height = 31.dp,
                  accent = card.yahtzeeBonusCount > 0,
                  muted = card.yahtzeeBonusCount == 0,
                )
                ThinRowDivider()
                SummaryValueCell(
                  text = "${card.lowerTotal}",
                  height = 34.dp,
                  emphasize = true,
                )
                HorizontalDivider(
                  thickness = 1.5.dp,
                  color = MaterialTheme.colorScheme.outlineVariant,
                )
                SummaryValueCell(
                  text = "${card.grandTotal}",
                  height = 42.dp,
                  emphasize = true,
                  isGrand = true,
                )
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun PlayerHeaderCell(
  card: PlayerScorecard,
  isActive: Boolean,
  width: Dp,
) {
  Column(
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Center,
    modifier =
      Modifier.width(width)
        .height(46.dp)
        .background(
          if (isActive) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
          else Color.Transparent,
        )
        .padding(horizontal = 4.dp),
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.Center,
    ) {
      if (isActive) {
        Box(
          modifier =
            Modifier.size(6.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary),
        )
        Spacer(modifier = Modifier.width(4.dp))
      }
      Text(
        text = card.name,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        color =
          if (isActive) MaterialTheme.colorScheme.onPrimaryContainer
          else MaterialTheme.colorScheme.onSurface,
      )
    }
    Text(
      text = "${card.grandTotal}",
      style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
      fontWeight = FontWeight.SemiBold,
      color =
        if (isActive) MaterialTheme.colorScheme.primary
        else MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}

@Composable
private fun CategoryLabelCell(label: String, height: Dp) {
  Box(
    contentAlignment = Alignment.CenterStart,
    modifier = Modifier.fillMaxWidth().height(height).padding(start = 12.dp, end = 4.dp),
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.bodyMedium,
      fontWeight = FontWeight.Medium,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      color = MaterialTheme.colorScheme.onSurface,
    )
  }
}

@Composable
private fun SummaryLabelCell(
  label: String,
  height: Dp,
  emphasize: Boolean = false,
  isGrand: Boolean = false,
) {
  Box(
    contentAlignment = Alignment.CenterStart,
    modifier =
      Modifier.fillMaxWidth()
        .height(height)
        .background(
          when {
            isGrand -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)
            emphasize -> MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.55f)
            else -> MaterialTheme.colorScheme.surfaceContainerLow
          },
        )
        .padding(start = 12.dp, end = 4.dp),
  ) {
    Text(
      text = label,
      style =
        if (isGrand) MaterialTheme.typography.labelMedium else MaterialTheme.typography.bodySmall,
      fontWeight = if (emphasize || isGrand) FontWeight.Bold else FontWeight.Medium,
      maxLines = 1,
      color =
        if (isGrand) MaterialTheme.colorScheme.onSecondaryContainer
        else MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}

@Composable
private fun ScoreCell(
  recorded: Int?,
  preview: Int?,
  isActiveColumn: Boolean,
  isSelectable: Boolean,
  height: Dp,
  onClick: () -> Unit,
) {
  val bgColor =
    when {
      isSelectable && preview != null && preview > 0 ->
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.42f)
      isSelectable -> MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.3f)
      else -> Color.Transparent
    }

  Box(
    contentAlignment = Alignment.Center,
    modifier =
      Modifier.fillMaxWidth()
        .height(height)
        .background(bgColor)
        .clickable(enabled = isSelectable, onClick = onClick),
  ) {
    when {
      recorded != null -> {
        Text(
          text = "$recorded",
          style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
          fontWeight = FontWeight.Bold,
          color =
            if (recorded == 0) MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
            else MaterialTheme.colorScheme.onSurface,
          textAlign = TextAlign.Center,
        )
      }
      preview != null -> {
        Text(
          text = "$preview",
          style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
          fontWeight = if (preview > 0) FontWeight.SemiBold else FontWeight.Normal,
          fontStyle = FontStyle.Italic,
          color =
            if (preview > 0) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
          textAlign = TextAlign.Center,
        )
      }
      isActiveColumn -> {
        Text(
          text = "·",
          color = MaterialTheme.colorScheme.outlineVariant,
          style = MaterialTheme.typography.bodySmall,
        )
      }
    }
  }
}

@Composable
private fun SummaryValueCell(
  text: String,
  height: Dp,
  emphasize: Boolean = false,
  accent: Boolean = false,
  muted: Boolean = false,
  isGrand: Boolean = false,
) {
  Box(
    contentAlignment = Alignment.Center,
    modifier =
      Modifier.fillMaxWidth()
        .height(height)
        .background(
          when {
            isGrand -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)
            emphasize -> MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.55f)
            else -> MaterialTheme.colorScheme.surfaceContainerLow
          },
        ),
  ) {
    Text(
      text = text,
      style =
        (if (isGrand) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodySmall)
          .copy(fontFeatureSettings = "tnum"),
      fontWeight = if (emphasize || isGrand || accent) FontWeight.Bold else FontWeight.Medium,
      color =
        when {
          isGrand -> MaterialTheme.colorScheme.onSecondaryContainer
          accent -> MaterialTheme.colorScheme.primary
          muted -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
          else -> MaterialTheme.colorScheme.onSurface
        },
      textAlign = TextAlign.Center,
    )
  }
}

@Composable
private fun ThinRowDivider() {
  HorizontalDivider(
    thickness = 0.5.dp,
    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
  )
}

@Composable
private fun GameOverDialog(
  game: YahtzeeGameState,
  onDismiss: () -> Unit,
  onPlayAgain: () -> Unit,
  onNewGame: () -> Unit,
) {
  val rankings = game.rankings()
  AlertDialog(
    onDismissRequest = onDismiss,
    icon = {
      Icon(
        imageVector = Icons.Filled.EmojiEvents,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.size(32.dp),
      )
    },
    title = {
      Text(
        text =
          if (rankings.size == 1) "Final Score" else "${rankings.first().scorecard.name} Wins!",
        textAlign = TextAlign.Center,
      )
    },
    text = {
      Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth(),
      ) {
        rankings.forEach { entry ->
          Surface(
            shape = RoundedCornerShape(12.dp),
            color =
              if (entry.rank == 1) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
              else MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth(),
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
              Text(
                text = "#${entry.rank}",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.width(30.dp),
              )
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = entry.scorecard.name,
                  style = MaterialTheme.typography.bodyLarge,
                  fontWeight = FontWeight.SemiBold,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                Text(
                  text =
                    "Upper ${entry.scorecard.upperTotal} · Lower ${entry.scorecard.lowerTotal}",
                  style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
              Text(
                text = "${entry.scorecard.grandTotal}",
                style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.Bold,
              )
            }
          }
        }
        Spacer(modifier = Modifier.height(4.dp))
        OutlinedButton(onClick = onNewGame, modifier = Modifier.fillMaxWidth()) {
          Text("Change Players / New Game")
        }
      }
    },
    confirmButton = {
      Button(onClick = onPlayAgain) {
        Text("Play Again")
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) {
        Text("View Card")
      }
    },
  )
}
