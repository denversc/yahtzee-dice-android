package com.yahtzeedice.app.ui

import android.view.HapticFeedbackConstants
import android.view.SoundEffectConstants
import android.view.View
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import com.yahtzeedice.app.data.AppSettings
import com.yahtzeedice.app.data.LastScoredCell
import com.yahtzeedice.app.engine.GamePhase
import com.yahtzeedice.app.engine.ScoringHelpTarget
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeGameState
import com.yahtzeedice.app.ui.bot.activeBotOrdinal
import com.yahtzeedice.app.ui.bot.harmonizedBotAccentColor
import com.yahtzeedice.app.ui.dice.DiceTrayCard
import com.yahtzeedice.app.ui.dice.DiceTrayLayoutDefaults
import com.yahtzeedice.app.ui.help.ScoringHelpBottomSheet
import com.yahtzeedice.app.ui.theme.LocalIsDarkTheme

private val ScoringHelpTargetSaver =
  Saver<ScoringHelpTarget?, String>(
    save = { encodeScoringHelpTarget(it) },
    restore = { decodeScoringHelpTarget(it) },
  )

private class OffsetRef(var value: Offset = Offset.Zero)

private class GameFeedback(
  private val view: View,
  private val haptics: HapticFeedback,
) {
  fun trigger(
    playSound: Boolean,
    vibrate: Boolean,
    hapticType: HapticFeedbackType = HapticFeedbackType.TextHandleMove,
  ) {
    if (playSound) {
      view.playSoundEffect(SoundEffectConstants.CLICK)
    }
    if (vibrate) {
      haptics.performHapticFeedback(hapticType)
    }
  }

  fun triggerConfirmVibration(enabled: Boolean) {
    if (enabled) {
      view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
    }
  }
}

@Composable
fun GameScreen(
  game: YahtzeeGameState,
  settings: AppSettings,
  lastScoredCells: List<LastScoredCell>,
  scoreEventSequence: Int,
  botHandoffFeedbackSequence: Int,
  onRoll: () -> Unit,
  onToggleHold: (Int) -> Unit,
  onScoreCategory: (YahtzeeCategory) -> Unit,
  onUndo: () -> Unit,
  onNewGameClick: () -> Unit,
  onPlayAgain: () -> Unit,
  onHelpClick: () -> Unit,
  onSettingsClick: () -> Unit,
  botStatusText: String? = null,
  onRollAnimationSettled: (Int) -> Unit = {},
  onHelpSheetVisibleChanged: (Boolean) -> Unit = {},
) {
  val fullScreenEnabled = settings.fullScreenEnabled
  val rollAnimationEnabled = settings.rollAnimationEnabled
  val vibrationSettings = settings.vibration
  val soundSettings = settings.sound
  val haptics = LocalHapticFeedback.current
  val view = LocalView.current
  val feedback = remember(view, haptics) { GameFeedback(view, haptics) }

  var helpSheetTarget by
    rememberSaveable(stateSaver = ScoringHelpTargetSaver) {
      mutableStateOf<ScoringHelpTarget?>(null)
    }
  var savedBorderTraceProgress by rememberSaveable { mutableFloatStateOf(0f) }
  val latestOnHelpSheetVisibleChanged by rememberUpdatedState(onHelpSheetVisibleChanged)
  LaunchedEffect(helpSheetTarget != null) {
    latestOnHelpSheetVisibleChanged(helpSheetTarget != null)
  }
  DisposableEffect(Unit) { onDispose { latestOnHelpSheetVisibleChanged(false) } }

  // Manage preview pill reveal timing across Roll 1 (AfterSettle) and Rolls 2-3 (KeepUntilSettled).
  var rollPreview by remember { mutableStateOf(RollPreviewState.initial(game)) }
  val latestGame by rememberUpdatedState(game)

  LaunchedEffect(game, rollAnimationEnabled) {
    rollPreview = rollPreview.onGameChanged(game, rollAnimationEnabled)
  }

  // Spring lock-in pop on the just-recorded pill (live non-final human or bot score; never on
  // load or when returning from overlays/configuration changes).
  var lastPoppedScoreSeq by remember { mutableIntStateOf(scoreEventSequence) }
  val scorePopScale = remember { Animatable(1f) }
  LaunchedEffect(scoreEventSequence) {
    if (scoreEventSequence <= lastPoppedScoreSeq) {
      lastPoppedScoreSeq = scoreEventSequence
      return@LaunchedEffect
    }
    lastPoppedScoreSeq = scoreEventSequence
    scorePopScale.snapTo(1.14f)
    scorePopScale.animateTo(
      targetValue = 1f,
      animationSpec = spring(dampingRatio = 0.48f, stiffness = Spring.StiffnessMediumLow),
    )
  }

  // Subtle Confirm haptic when a bot finishes and hands play to a human (or ends a game with
  // humans); never fires on initial load or when returning from overlays/configuration changes.
  val latestVibrateAfterBotTurn by rememberUpdatedState(settings.vibrateAfterBotTurn)
  var lastBotHandoffSeq by remember { mutableIntStateOf(botHandoffFeedbackSequence) }
  LaunchedEffect(botHandoffFeedbackSequence) {
    if (botHandoffFeedbackSequence <= lastBotHandoffSeq) {
      lastBotHandoffSeq = botHandoffFeedbackSequence
      return@LaunchedEffect
    }
    lastBotHandoffSeq = botHandoffFeedbackSequence
    feedback.triggerConfirmVibration(latestVibrateAfterBotTurn)
  }

  // Track live upper-bonus transitions (0 -> 35) without firing on load, undo, or restart.
  val previousBonuses = remember { game.players.map { it.upperBonus }.toMutableList() }
  var celebratingPlayerIndex by remember { mutableIntStateOf(-1) }
  var celebrationSeq by remember { mutableIntStateOf(0) }
  var isCelebrating by remember { mutableStateOf(false) }
  val bonusPopScale = remember { Animatable(1f) }

  val rootOffsetInRoot = remember { OffsetRef() }
  val bonusCellCentersInRoot = remember { mutableListOf<Offset>() }

  LaunchedEffect(game.players, game.rollSequence) {
    val isFreshGame = game.rollSequence == 0 && game.players.all { it.scores.isEmpty() }
    val newlyAchieved = detectNewUpperBonusPlayer(previousBonuses, game.players)
    previousBonuses.clear()
    previousBonuses.addAll(game.players.map { it.upperBonus })

    val celebratingLostBonus =
      celebratingPlayerIndex !in game.players.indices ||
        game.players[celebratingPlayerIndex].upperBonus == 0

    when {
      newlyAchieved != null -> {
        celebratingPlayerIndex = newlyAchieved
        celebrationSeq++
        isCelebrating = true
      }
      isFreshGame || celebratingLostBonus -> {
        celebratingPlayerIndex = -1
        isCelebrating = false
      }
    }
  }

  LaunchedEffect(celebrationSeq, isCelebrating) {
    if (!isCelebrating || celebrationSeq <= 0) {
      bonusPopScale.snapTo(1f)
      return@LaunchedEffect
    }
    bonusPopScale.snapTo(1.45f)
    bonusPopScale.animateTo(
      targetValue = 1f,
      animationSpec = spring(dampingRatio = 0.42f, stiffness = Spring.StiffnessMediumLow),
    )
  }

  // Always preserve bottom navigation bar padding; only skip status bar padding in full-screen.
  val rootModifier =
    Modifier.fillMaxSize()
      .background(MaterialTheme.colorScheme.background)
      .navigationBarsPadding()
      .then(if (fullScreenEnabled) Modifier else Modifier.statusBarsPadding())
      .onGloballyPositioned { coords -> rootOffsetInRoot.value = coords.positionInRoot() }

  Box(modifier = rootModifier) {
    Column(modifier = Modifier.fillMaxSize()) {
      GameTopBar(
        game = game,
        onUndo = {
          feedback.trigger(
            playSound = soundSettings.undoScore,
            vibrate = vibrationSettings.undoScore,
          )
          onUndo()
        },
        onNewGameClick = onNewGameClick,
        onHelpClick = onHelpClick,
        onSettingsClick = onSettingsClick,
      )

      ScorecardSection(
        game = game,
        eligibleScores =
          if (game.isCurrentPlayerBot) emptyMap() else rollPreview.displayedEligibleScores,
        scoringEnabled = !rollPreview.isRolling && !game.isCurrentPlayerBot,
        lastScoredCells = lastScoredCells,
        scorePopScaleProvider = { scorePopScale.value },
        celebratingPlayerIndex = celebratingPlayerIndex,
        bonusPopScaleProvider = { bonusPopScale.value },
        onBonusCellPositioned = { playerIndex, centerInRoot ->
          while (bonusCellCentersInRoot.size <= playerIndex) {
            bonusCellCentersInRoot.add(Offset.Zero)
          }
          bonusCellCentersInRoot[playerIndex] = centerInRoot
        },
        onScoreCategory = { category ->
          if (game.isCurrentPlayerBot) return@ScorecardSection
          feedback.trigger(
            playSound = soundSettings.scoreCategory,
            vibrate = vibrationSettings.scoreCategory,
          )
          onScoreCategory(category)
        },
        onRowLongPress = { target ->
          haptics.performHapticFeedback(HapticFeedbackType.LongPress)
          helpSheetTarget = target
        },
        modifier =
          Modifier.weight(1f)
            .fillMaxWidth()
            .padding(horizontal = DiceTrayLayoutDefaults.ScreenHorizontalPadding)
            .padding(bottom = 8.dp),
      )

      if (game.phase == GamePhase.GAME_OVER) {
        // Reserve the exact height of DiceTrayCard + RollButton so scorecard rows never resize.
        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxWidth()) {
          BottomActionSlotSpacer()
          GameOverBanner(
            onPlayAgain = onPlayAgain,
            modifier =
              Modifier.padding(horizontal = DiceTrayLayoutDefaults.ScreenHorizontalPadding),
          )
        }
      } else {
        DiceTrayCard(
          game = game,
          rollAnimationEnabled = rollAnimationEnabled,
          onRollAnimationSettled = { settledSequence ->
            rollPreview = rollPreview.onRollSettled(latestGame)
            onRollAnimationSettled(settledSequence)
          },
          onToggleHold = { index ->
            if (game.isCurrentPlayerBot) return@DiceTrayCard
            feedback.trigger(
              playSound = soundSettings.holdDie,
              vibrate = vibrationSettings.holdDie,
            )
            onToggleHold(index)
          },
          modifier =
            Modifier.padding(horizontal = DiceTrayLayoutDefaults.ScreenHorizontalPadding)
              .padding(bottom = DiceTrayLayoutDefaults.TrayBottomGap),
        )

        val bottomSlotModifier =
          Modifier.fillMaxWidth()
            .padding(horizontal = DiceTrayLayoutDefaults.ScreenHorizontalPadding)
            .padding(bottom = DiceTrayLayoutDefaults.RollButtonBottomPadding)

        if (game.isCurrentPlayerBot) {
          val primaryColor = MaterialTheme.colorScheme.primary
          val isDark = LocalIsDarkTheme.current
          val botOrdinal = activeBotOrdinal(game)
          val botAccentColor =
            remember(primaryColor, botOrdinal, isDark) {
              harmonizedBotAccentColor(
                primary = primaryColor,
                botOrdinal = botOrdinal,
                isDark = isDark,
              )
            }
          BotStatusCard(
            label =
              rollButtonLabel(
                game = game,
                botStatusText = if (settings.botCommentaryEnabled) botStatusText else null,
              ),
            borderTraceEnabled = settings.botTurnAnimationEnabled,
            accentColor = botAccentColor,
            scoreEventSequence = scoreEventSequence,
            initialBorderTraceProgress = savedBorderTraceProgress,
            onSaveBorderTraceProgress = { savedBorderTraceProgress = it },
            modifier = bottomSlotModifier,
          )
        } else {
          RollButton(
            label = rollButtonLabel(game),
            enabled = game.canRoll,
            onClick = {
              feedback.trigger(
                playSound = soundSettings.rollDice,
                vibrate = vibrationSettings.rollDice,
                hapticType = HapticFeedbackType.LongPress,
              )
              onRoll()
            },
            modifier = bottomSlotModifier,
          )
        }
      }
    }

    BonusConfettiOverlay(
      isCelebrating = isCelebrating,
      celebrationSeq = celebrationSeq,
      originProvider = {
        val targetCenter = bonusCellCentersInRoot.getOrNull(celebratingPlayerIndex) ?: Offset.Zero
        if (targetCenter != Offset.Zero) {
          targetCenter - rootOffsetInRoot.value
        } else {
          null
        }
      },
      onCelebrationFinished = { isCelebrating = false },
    )
  }

  helpSheetTarget?.let { target ->
    ScoringHelpBottomSheet(
      target = target,
      fullScreenEnabled = fullScreenEnabled,
      onDismiss = { helpSheetTarget = null },
    )
  }
}
