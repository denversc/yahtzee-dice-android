package com.yahtzeedice.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.filled.Casino
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.yahtzeedice.app.R
import com.yahtzeedice.app.engine.YahtzeeGameState
import com.yahtzeedice.app.engine.YahtzeeRules
import com.yahtzeedice.app.ui.bot.BotTierBadge
import com.yahtzeedice.app.ui.bot.TURN_SHEEN_SWEEP_DURATION_MS
import com.yahtzeedice.app.ui.bot.TurnSheenEasing
import com.yahtzeedice.app.ui.bot.surfaceSweepColorStops
import com.yahtzeedice.app.ui.bot.surfaceSweepGradientEndpoints
import com.yahtzeedice.app.ui.dice.DiceTrayLayoutDefaults
import kotlin.math.abs
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val ROLL_SHEEN_PAUSE_DURATION_MS = 3_000L
private const val ROLL_SHEEN_FADE_OUT_MS = 180
private const val ROLL_SHEEN_PEAK_ALPHA = 0.26f

@Composable
internal fun GameTopBar(
  game: YahtzeeGameState,
  onUndo: () -> Unit,
  onNewGameClick: () -> Unit,
  onStatsClick: () -> Unit,
  onPlayByPlayClick: () -> Unit = {},
  onHelpClick: () -> Unit,
  onSettingsClick: () -> Unit,
  playerAccentPalette: PlayerAccentPalette? = null,
  isBlankInstantStart: Boolean = false,
) {
  val model = gameTopBarModel(game, isBlankInstantStart = isBlankInstantStart)
  val titleText = resolveGameTopBarTitle(model.title)
  var menuExpanded by remember { mutableStateOf(false) }

  Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier =
      Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 2.dp),
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      modifier = Modifier.weight(1f),
    ) {
      if (model.showBotChrome) {
        Icon(
          imageVector = Icons.Rounded.SmartToy,
          contentDescription = stringResource(R.string.cd_bot_player),
          tint = playerAccentPalette?.accent ?: MaterialTheme.colorScheme.primary,
          modifier = Modifier.size(22.dp),
        )
        Spacer(modifier = Modifier.width(8.dp))
      }
      Text(
        text = titleText,
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f, fill = false),
      )
      if (model.showBotChrome) {
        model.botTier?.let { tier ->
          Spacer(modifier = Modifier.width(8.dp))
          BotTierBadge(
            tier = tier,
            containerColor =
              playerAccentPalette?.container ?: MaterialTheme.colorScheme.primaryContainer,
            contentColor =
              playerAccentPalette?.onContainer ?: MaterialTheme.colorScheme.onPrimaryContainer,
          )
        }
      }
    }
    Box {
      IconButton(onClick = { menuExpanded = true }) {
        Icon(
          imageVector = Icons.Rounded.Menu,
          contentDescription = stringResource(R.string.cd_menu),
        )
      }
      DropdownMenu(
        expanded = menuExpanded,
        onDismissRequest = { menuExpanded = false },
      ) {
        UndoMenuItem(
          enabled = game.canUndo,
          onClick = {
            menuExpanded = false
            onUndo()
          },
        )
        DropdownMenuItem(
          text = { Text(stringResource(R.string.menu_new_game)) },
          leadingIcon = {
            Icon(
              imageVector = Icons.Filled.Refresh,
              contentDescription = null,
            )
          },
          onClick = {
            menuExpanded = false
            onNewGameClick()
          },
        )
        DropdownMenuItem(
          text = { Text(stringResource(R.string.menu_stats)) },
          leadingIcon = {
            Icon(
              imageVector = Icons.Rounded.BarChart,
              contentDescription = null,
            )
          },
          onClick = {
            menuExpanded = false
            onStatsClick()
          },
        )
        DropdownMenuItem(
          text = { Text(stringResource(R.string.menu_play_by_play)) },
          leadingIcon = {
            Icon(
              imageVector = Icons.Rounded.History,
              contentDescription = null,
            )
          },
          onClick = {
            menuExpanded = false
            onPlayByPlayClick()
          },
        )
        DropdownMenuItem(
          text = { Text(stringResource(R.string.menu_how_to_score)) },
          leadingIcon = {
            Icon(
              imageVector = Icons.AutoMirrored.Rounded.HelpOutline,
              contentDescription = null,
            )
          },
          onClick = {
            menuExpanded = false
            onHelpClick()
          },
        )
        DropdownMenuItem(
          text = { Text(stringResource(R.string.settings_title)) },
          leadingIcon = {
            Icon(
              imageVector = Icons.Rounded.Settings,
              contentDescription = null,
            )
          },
          onClick = {
            menuExpanded = false
            onSettingsClick()
          },
        )
      }
    }
  }
}

@Composable
private fun resolveGameTopBarTitle(title: GameTopBarTitle): String =
  when (title) {
    GameTopBarTitle.Yahtzee -> stringResource(R.string.game_title_default)
    GameTopBarTitle.FinalScores -> stringResource(R.string.game_title_final_scores)
    is GameTopBarTitle.Player -> title.name
  }

@Composable
private fun UndoMenuItem(
  enabled: Boolean,
  onClick: () -> Unit,
) {
  val contentColor =
    if (enabled) {
      MaterialTheme.colorScheme.onSurface
    } else {
      MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
    }

  // Avoid DropdownMenuItem's unconditional click sound so soundSettings.undoScore can silence it.
  Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier =
      Modifier.fillMaxWidth()
        .heightIn(min = 48.dp)
        .soundGatedClickable(
          enabled = enabled,
          role = Role.Button,
          mergeDescendants = true,
          onClick = onClick,
        )
        .padding(horizontal = 12.dp),
  ) {
    Icon(
      imageVector = Icons.AutoMirrored.Filled.Undo,
      contentDescription = null,
      tint = contentColor,
      modifier = Modifier.size(24.dp),
    )
    Spacer(modifier = Modifier.width(12.dp))
    Text(
      text = stringResource(R.string.menu_undo_last_score),
      style = MaterialTheme.typography.labelLarge,
      color = contentColor,
    )
  }
}

@Composable
internal fun RollButton(
  label: RollButtonLabel,
  enabled: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  turnTransitionAnimationEnabled: Boolean = true,
  turnStartSequence: Int = 0,
  accentColor: Color = MaterialTheme.colorScheme.primary,
  onAccentColor: Color = MaterialTheme.colorScheme.onPrimary,
) {
  val containerColor =
    if (enabled) {
      accentColor
    } else {
      MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
    }
  val contentColor =
    if (enabled) {
      onAccentColor
    } else {
      MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
    }
  val shape = RoundedCornerShape(GameLayoutDefaults.RollButtonCornerRadius)
  val showFirstRollSheen =
    turnTransitionAnimationEnabled && enabled && label == RollButtonLabel.RollDice
  val sheenProgress = remember { Animatable(0f) }
  val sheenAlpha = remember { Animatable(0f) }
  var sheenDirection by remember { mutableIntStateOf(1) }

  LaunchedEffect(showFirstRollSheen, turnStartSequence) {
    if (showFirstRollSheen) {
      sheenAlpha.snapTo(1f)
      while (true) {
        sheenDirection = 1
        sheenProgress.snapTo(0f)
        delay(ROLL_SHEEN_PAUSE_DURATION_MS)
        sheenProgress.animateTo(
          targetValue = 1f,
          animationSpec =
            tween(durationMillis = TURN_SHEEN_SWEEP_DURATION_MS, easing = TurnSheenEasing),
        )
        sheenDirection = -1
        sheenProgress.animateTo(
          targetValue = 0f,
          animationSpec =
            tween(durationMillis = TURN_SHEEN_SWEEP_DURATION_MS, easing = TurnSheenEasing),
        )
      }
    } else if (sheenProgress.value > 0f && sheenProgress.value < 1f && sheenAlpha.value > 0f) {
      val remainingTarget = if (sheenDirection >= 0) 1f else 0f
      val remainingDistance = abs(remainingTarget - sheenProgress.value)
      val remainingMs = (TURN_SHEEN_SWEEP_DURATION_MS * remainingDistance).toInt().coerceAtLeast(1)
      coroutineScope {
        val motionJob = launch {
          sheenProgress.animateTo(
            targetValue = remainingTarget,
            animationSpec = tween(durationMillis = remainingMs, easing = LinearEasing),
          )
        }
        sheenAlpha.animateTo(
          targetValue = 0f,
          animationSpec = tween(durationMillis = ROLL_SHEEN_FADE_OUT_MS, easing = LinearEasing),
        )
        motionJob.cancel()
      }
      sheenProgress.snapTo(0f)
    } else {
      sheenAlpha.snapTo(0f)
      sheenProgress.snapTo(0f)
    }
  }
  val sheenStops =
    remember(contentColor) {
      surfaceSweepColorStops(color = contentColor, peakAlpha = ROLL_SHEEN_PEAK_ALPHA)
    }

  // Use soundGatedClickable so click sound is gated strictly by soundSettings.rollDice.
  Surface(
    shape = shape,
    color = containerColor,
    contentColor = contentColor,
    modifier =
      modifier
        .heightIn(min = GameLayoutDefaults.RollButtonMinHeight)
        .clip(shape)
        .soundGatedClickable(
          enabled = enabled,
          role = Role.Button,
          mergeDescendants = true,
          onClick = onClick,
        ),
  ) {
    Row(
      horizontalArrangement = Arrangement.Center,
      verticalAlignment = Alignment.CenterVertically,
      modifier =
        Modifier.fillMaxWidth()
          .drawBehind {
            val progress = sheenProgress.value
            val alpha = sheenAlpha.value
            if (
              alpha > 0f && progress > 0f && progress < 1f && size.width > 0f && size.height > 0f
            ) {
              val (start, end) =
                surfaceSweepGradientEndpoints(
                  width = size.width,
                  height = size.height,
                  progress = progress,
                )
              drawRect(
                brush = Brush.linearGradient(*sheenStops, start = start, end = end),
                alpha = alpha,
              )
            }
          }
          .padding(
            horizontal = 16.dp,
            vertical = GameLayoutDefaults.RollButtonVerticalPadding,
          ),
    ) {
      if (enabled) {
        Icon(
          imageVector = Icons.Filled.Casino,
          contentDescription = null,
          modifier = Modifier.size(20.dp),
        )
        Spacer(modifier = Modifier.width(8.dp))
      }
      Text(
        text = resolveRollButtonLabel(label),
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

@Composable
private fun resolveRollButtonLabel(label: RollButtonLabel): String =
  when (label) {
    RollButtonLabel.RollDice -> stringResource(R.string.action_roll_dice)
    RollButtonLabel.RollAgain -> stringResource(R.string.action_roll_again)
    RollButtonLabel.ChooseCategory -> stringResource(R.string.action_choose_category)
  }

@Composable
internal fun GameOverBanner(
  onPlayAgain: () -> Unit,
  onStatsClick: () -> Unit,
  modifier: Modifier = Modifier,
  playAgainEnabled: Boolean = true,
) {
  val fontScale = LocalDensity.current.fontScale
  ElevatedCard(
    shape = RoundedCornerShape(18.dp),
    modifier = modifier.fillMaxWidth(),
  ) {
    BoxWithConstraints(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
      if (shouldStackGameOverBanner(maxWidthDp = maxWidth.value, fontScale = fontScale)) {
        Column(
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(12.dp),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.fillMaxWidth(),
          ) {
            GameOverTrophyIcon(size = 28.dp)
            Spacer(modifier = Modifier.width(10.dp))
            GameOverTitleText()
          }
          Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth(),
          ) {
            OutlinedButton(
              onClick = onStatsClick,
              shape = RoundedCornerShape(10.dp),
              modifier = Modifier.weight(1f),
            ) {
              Text(stringResource(R.string.action_stats), maxLines = 1, softWrap = false)
            }
            PlayAgainButton(
              onPlayAgain = onPlayAgain,
              enabled = playAgainEnabled,
              modifier = Modifier.weight(1f),
            )
          }
        }
      } else {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          modifier = Modifier.fillMaxWidth(),
        ) {
          GameOverTrophyIcon(size = 32.dp)
          Spacer(modifier = Modifier.width(12.dp))
          GameOverTitleText(modifier = Modifier.weight(1f))
          Spacer(modifier = Modifier.width(8.dp))
          OutlinedButton(
            onClick = onStatsClick,
            shape = RoundedCornerShape(10.dp),
          ) {
            Text(stringResource(R.string.action_stats), maxLines = 1, softWrap = false)
          }
          Spacer(modifier = Modifier.width(8.dp))
          PlayAgainButton(onPlayAgain = onPlayAgain, enabled = playAgainEnabled)
        }
      }
    }
  }
}

@Composable
private fun GameOverTrophyIcon(size: Dp) {
  Icon(
    imageVector = Icons.Filled.EmojiEvents,
    contentDescription = null,
    tint = MaterialTheme.colorScheme.primary,
    modifier = Modifier.size(size),
  )
}

@Composable
private fun GameOverTitleText(modifier: Modifier = Modifier) {
  Text(
    text = stringResource(R.string.game_over_title),
    style = MaterialTheme.typography.titleMedium,
    fontWeight = FontWeight.Bold,
    maxLines = 1,
    softWrap = false,
    overflow = TextOverflow.Ellipsis,
    modifier = modifier,
  )
}

@Composable
private fun PlayAgainButton(
  onPlayAgain: () -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
) {
  Button(
    onClick = onPlayAgain,
    enabled = enabled,
    shape = RoundedCornerShape(10.dp),
    modifier = modifier,
  ) {
    Text(stringResource(R.string.action_play_again), maxLines = 1, softWrap = false)
  }
}

@Composable
internal fun BottomActionSlotSpacer(modifier: Modifier = Modifier) {
  Column(
    modifier =
      modifier
        .fillMaxWidth()
        .clearAndSetSemantics {}
        .padding(horizontal = GameLayoutDefaults.ScreenHorizontalPadding),
  ) {
    // Matches DiceTrayCard vertical geometry without spinning up the AGSL shader.
    Column(
      horizontalAlignment = Alignment.CenterHorizontally,
      modifier =
        Modifier.fillMaxWidth()
          .padding(
            start = DiceTrayLayoutDefaults.TrayHorizontalPadding,
            end = DiceTrayLayoutDefaults.TrayHorizontalPadding,
            top = DiceTrayLayoutDefaults.TrayTopPadding,
            bottom = DiceTrayLayoutDefaults.TrayBottomPadding,
          ),
    ) {
      Text(
        text = stringResource(R.string.dice_tray_roll_progress, 1, YahtzeeRules.MAX_ROLLS_PER_TURN),
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        modifier = Modifier.alpha(0f),
      )
      Spacer(modifier = Modifier.height(DiceTrayLayoutDefaults.HeaderDiceGap))
      Row(
        horizontalArrangement = Arrangement.spacedBy(DiceTrayLayoutDefaults.DiceSpacing),
        modifier = Modifier.fillMaxWidth(),
      ) {
        repeat(YahtzeeRules.DICE_COUNT) {
          Spacer(modifier = Modifier.weight(1f).aspectRatio(1f))
        }
      }
    }
    Spacer(modifier = Modifier.height(GameLayoutDefaults.TrayBottomGap))
    // Mirrors RollButton's text-measured height so scorecard rows never resize at large fontScale.
    Box(
      contentAlignment = Alignment.Center,
      modifier =
        Modifier.fillMaxWidth()
          .heightIn(min = GameLayoutDefaults.RollButtonMinHeight)
          .padding(vertical = GameLayoutDefaults.RollButtonVerticalPadding),
    ) {
      Text(
        text = stringResource(R.string.action_roll_again),
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        modifier = Modifier.alpha(0f),
      )
    }
    Spacer(modifier = Modifier.height(GameLayoutDefaults.RollButtonBottomPadding))
  }
}
