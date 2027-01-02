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
import androidx.compose.runtime.Stable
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
import com.yahtzeedice.app.data.BotPlayByPlayEntry
import com.yahtzeedice.app.data.LastScoredCell
import com.yahtzeedice.app.engine.GamePhase
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeGameState
import com.yahtzeedice.app.ui.bot.BotStatusCard
import com.yahtzeedice.app.ui.bot.PlayByPlayBottomSheet
import com.yahtzeedice.app.ui.dice.DiceTrayCard
import com.yahtzeedice.app.ui.help.ScoringHelpBottomSheet
import com.yahtzeedice.app.ui.help.ScoringHelpTarget
import com.yahtzeedice.app.ui.help.decodeScoringHelpTarget
import com.yahtzeedice.app.ui.help.encodeScoringHelpTarget
import com.yahtzeedice.app.ui.theme.LocalIsDarkTheme

private val ScoringHelpTargetSaver =
  Saver<ScoringHelpTarget?, String>(
    save = { encodeScoringHelpTarget(it) },
    restore = { decodeScoringHelpTarget(it) },
  )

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

@Stable
private class UpperBonusCelebrationState(initialBonuses: List<Int>) {
  val previousBonuses: MutableList<Int> = initialBonuses.toMutableList()
  var celebratingPlayerIndex: Int by mutableIntStateOf(-1)
  var celebrationSeq: Int by mutableIntStateOf(0)
  var isCelebrating: Boolean by mutableStateOf(false)
  val bonusPopScale = Animatable(1f)

  private var rootOffsetInRoot: Offset = Offset.Zero
  private val bonusCellCentersInRoot: MutableList<Offset> = mutableListOf()

  fun popScale(): Float = bonusPopScale.value

  fun updateRootOffset(offset: Offset) {
    rootOffsetInRoot = offset
  }

  fun updateBonusCellCenter(playerIndex: Int, centerInRoot: Offset) {
    while (bonusCellCentersInRoot.size <= playerIndex) {
      bonusCellCentersInRoot.add(Offset.Zero)
    }
    bonusCellCentersInRoot[playerIndex] = centerInRoot
  }

  fun confettiOrigin(): Offset? {
    val targetCenter = bonusCellCentersInRoot.getOrNull(celebratingPlayerIndex) ?: Offset.Zero
    return if (targetCenter != Offset.Zero) {
      targetCenter - rootOffsetInRoot
    } else {
      null
    }
  }

  fun finishCelebration() {
    isCelebrating = false
  }
}

@Composable
private fun rememberUpperBonusCelebration(
  game: YahtzeeGameState,
  includeBotBonuses: Boolean,
): UpperBonusCelebrationState {
  // Track live upper-bonus transitions (0 -> 35) without firing on load, undo, or restart.
  val state = remember { UpperBonusCelebrationState(game.players.map { it.upperBonus }) }
  val latestIncludeBotBonuses by rememberUpdatedState(includeBotBonuses)

  LaunchedEffect(game.players, game.rollSequence) {
    val isFreshGame = game.rollSequence == 0 && game.players.all { it.scores.isEmpty() }
    val newlyAchieved =
      detectNewUpperBonusPlayer(
        previousBonuses = state.previousBonuses,
        players = game.players,
        includeBots = latestIncludeBotBonuses,
      )
    state.previousBonuses.clear()
    state.previousBonuses.addAll(game.players.map { it.upperBonus })

    val celebratingLostBonus =
      state.celebratingPlayerIndex !in game.players.indices ||
        game.players[state.celebratingPlayerIndex].upperBonus == 0

    when {
      newlyAchieved != null -> {
        state.celebratingPlayerIndex = newlyAchieved
        state.celebrationSeq++
        state.isCelebrating = true
      }
      isFreshGame || celebratingLostBonus -> {
        state.celebratingPlayerIndex = -1
        state.isCelebrating = false
      }
    }
  }

  LaunchedEffect(state.celebrationSeq, state.isCelebrating) {
    if (!state.isCelebrating || state.celebrationSeq <= 0) {
      state.bonusPopScale.snapTo(1f)
      return@LaunchedEffect
    }
    state.bonusPopScale.snapTo(1.45f)
    state.bonusPopScale.animateTo(
      targetValue = 1f,
      animationSpec = spring(dampingRatio = 0.42f, stiffness = Spring.StiffnessMediumLow),
    )
  }

  return state
}

@Composable
fun GameScreen(
  game: YahtzeeGameState,
  settings: AppSettings,
  lastScoredCells: List<LastScoredCell>,
  scoreEventSequence: Int,
  turnStartSequence: Int = 0,
  onConsumeBotTurnSheen: (Int) -> Boolean = { false },
  botHandoffFeedbackSequence: Int,
  onRoll: () -> Unit,
  onToggleHold: (Int) -> Unit,
  onScoreCategory: (YahtzeeCategory) -> Unit,
  onUndo: () -> Unit,
  onNewGameClick: () -> Unit,
  onPlayAgain: () -> Unit,
  onStatsClick: () -> Unit = {},
  onHelpClick: () -> Unit,
  onSettingsClick: () -> Unit,
  botStatusText: String? = null,
  botPlayByPlay: List<BotPlayByPlayEntry> = emptyList(),
  instantBotVisualState: InstantBotVisualState = InstantBotVisualState.NONE,
  onRollAnimationSettled: (Int) -> Unit = {},
  onHelpSheetVisibleChanged: (Boolean) -> Unit = {},
) {
  val isBlankInstantStart = instantBotVisualState == InstantBotVisualState.BLANK_BOARD
  val isSimulatingInstantBots = instantBotVisualState != InstantBotVisualState.NONE
  val hideStatusBar = settings.hideStatusBar
  val rollAnimationEnabled = settings.rollAnimationEnabled
  val vibrationActions = settings.vibration.actions
  val soundSettings = settings.sound
  val haptics = LocalHapticFeedback.current
  val view = LocalView.current
  val feedback = remember(view, haptics) { GameFeedback(view, haptics) }

  var helpSheetTarget by
    rememberSaveable(stateSaver = ScoringHelpTargetSaver) {
      mutableStateOf<ScoringHelpTarget?>(null)
    }
  var isPlayByPlaySheetOpen by rememberSaveable { mutableStateOf(false) }
  var savedBorderTraceProgress by rememberSaveable { mutableFloatStateOf(0f) }
  val latestOnHelpSheetVisibleChanged by rememberUpdatedState(onHelpSheetVisibleChanged)
  val isAnySheetOpen = helpSheetTarget != null || isPlayByPlaySheetOpen
  LaunchedEffect(isAnySheetOpen) {
    latestOnHelpSheetVisibleChanged(isAnySheetOpen)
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
  val scorePopScale = remember { Animatable(1f) }
  LaunchedSequenceEffect(scoreEventSequence) {
    scorePopScale.snapTo(1.14f)
    scorePopScale.animateTo(
      targetValue = 1f,
      animationSpec = spring(dampingRatio = 0.48f, stiffness = Spring.StiffnessMediumLow),
    )
  }

  // Subtle Confirm haptic when a bot finishes and hands play to a human (or ends a game with
  // humans); never fires on initial load, when returning from overlays/configuration changes, or
  // when bot turns complete instantly.
  val latestVibrateAfterBotTurn by
    rememberUpdatedState(settings.vibration.afterBotTurn && settings.bots.animateTurns)
  LaunchedSequenceEffect(botHandoffFeedbackSequence) {
    feedback.triggerConfirmVibration(latestVibrateAfterBotTurn)
  }

  val celebration =
    rememberUpperBonusCelebration(
      game = game,
      includeBotBonuses = settings.bots.animateTurns,
    )

  val colorScheme = MaterialTheme.colorScheme
  val isDark = LocalIsDarkTheme.current
  val activePlayerPalette =
    if (game.phase == GamePhase.PLAYING && !isBlankInstantStart && game.currentPlayer != null) {
      val colorIndex = game.currentPlayer!!.colorIndex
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
    } else {
      null
    }

  // Always preserve bottom navigation bar padding; only skip status bar padding when hiding it.
  val rootModifier =
    Modifier.fillMaxSize()
      .background(colorScheme.background)
      .navigationBarsPadding()
      .then(if (hideStatusBar) Modifier else Modifier.statusBarsPadding())
      .onGloballyPositioned { coords -> celebration.updateRootOffset(coords.positionInRoot()) }

  Box(modifier = rootModifier) {
    Column(modifier = Modifier.fillMaxSize()) {
      GameTopBar(
        game = game,
        playerAccentPalette = activePlayerPalette,
        isBlankInstantStart = isBlankInstantStart,
        onUndo = {
          feedback.trigger(
            playSound = soundSettings.undoScore,
            vibrate = vibrationActions.undoScore,
          )
          onUndo()
        },
        onNewGameClick = onNewGameClick,
        onStatsClick = onStatsClick,
        onPlayByPlayClick = { isPlayByPlaySheetOpen = true },
        onHelpClick = onHelpClick,
        onSettingsClick = onSettingsClick,
      )

      // Synchronously clear stale preview pills on turn transitions/game-over/bot turns so they
      // never flash on the next player's column before LaunchedEffect updates rollPreview.
      val displayedEligibleScores =
        if (
          isBlankInstantStart ||
            game.isCurrentPlayerBot ||
            game.phase != GamePhase.PLAYING ||
            game.rollCount == 0
        ) {
          emptyMap()
        } else {
          rollPreview.displayedEligibleScores
        }

      ScorecardSection(
        game = game,
        eligibleScores = displayedEligibleScores,
        scoringEnabled =
          !rollPreview.isRolling && !game.isCurrentPlayerBot && !isSimulatingInstantBots,
        lastScoredCells = lastScoredCells,
        scorePopScaleProvider = { scorePopScale.value },
        celebratingPlayerIndex = celebration.celebratingPlayerIndex,
        bonusPopScaleProvider = celebration::popScale,
        onBonusCellPositioned = celebration::updateBonusCellCenter,
        onScoreCategory = { category ->
          if (game.isCurrentPlayerBot || isSimulatingInstantBots) return@ScorecardSection
          feedback.trigger(
            playSound = soundSettings.scoreCategory,
            vibrate = vibrationActions.scoreCategory,
          )
          onScoreCategory(category)
        },
        onRowLongPress = { target ->
          haptics.performHapticFeedback(HapticFeedbackType.LongPress)
          helpSheetTarget = target
        },
        activePlayerPalette = activePlayerPalette,
        turnTransitionAnimationEnabled = settings.turnTransitionAnimationEnabled,
        isBlankInstantStart = isBlankInstantStart,
        modifier =
          Modifier.weight(1f)
            .fillMaxWidth()
            .padding(horizontal = GameLayoutDefaults.ScreenHorizontalPadding)
            .padding(bottom = 8.dp),
      )

      GameBottomSlot(
        game = game,
        instantBotVisualState = instantBotVisualState,
        rollAnimationEnabled = rollAnimationEnabled,
        botThinkingAnimationEnabled =
          settings.botThinkingAnimationEnabled && settings.bots.animateTurns,
        turnTransitionAnimationEnabled = settings.turnTransitionAnimationEnabled,
        botStatusText = botStatusText,
        turnStartSequence = turnStartSequence,
        onConsumeBotTurnSheen = { seq ->
          if (settings.bots.animateTurns) onConsumeBotTurnSheen(seq) else false
        },
        savedBorderTraceProgress = savedBorderTraceProgress,
        activePlayerPalette = activePlayerPalette,
        lastScoredCells = lastScoredCells,
        onSaveBorderTraceProgress = { savedBorderTraceProgress = it },
        onRollAnimationSettled = { settledSequence ->
          rollPreview = rollPreview.onRollSettled(latestGame)
          onRollAnimationSettled(settledSequence)
        },
        onToggleHold = { index ->
          if (game.isCurrentPlayerBot || isSimulatingInstantBots) return@GameBottomSlot
          feedback.trigger(
            playSound = soundSettings.holdDie,
            vibrate = vibrationActions.holdDie,
          )
          onToggleHold(index)
        },
        onRoll = {
          if (isSimulatingInstantBots) return@GameBottomSlot
          feedback.trigger(
            playSound = soundSettings.rollDice,
            vibrate = vibrationActions.rollDice,
            hapticType = HapticFeedbackType.LongPress,
          )
          onRoll()
        },
        onPlayAgain = onPlayAgain,
        onStatsClick = onStatsClick,
      )
    }

    BonusConfettiOverlay(
      isCelebrating = celebration.isCelebrating,
      celebrationSeq = celebration.celebrationSeq,
      originProvider = celebration::confettiOrigin,
      onCelebrationFinished = celebration::finishCelebration,
    )
  }

  helpSheetTarget?.let { target ->
    ScoringHelpBottomSheet(
      target = target,
      hideStatusBar = hideStatusBar,
      onDismiss = { helpSheetTarget = null },
    )
  }

  if (isPlayByPlaySheetOpen) {
    PlayByPlayBottomSheet(
      entries = botPlayByPlay,
      players = game.players,
      hideStatusBar = hideStatusBar,
      onDismiss = { isPlayByPlaySheetOpen = false },
    )
  }
}

@Composable
private fun GameBottomSlot(
  game: YahtzeeGameState,
  instantBotVisualState: InstantBotVisualState,
  rollAnimationEnabled: Boolean,
  botThinkingAnimationEnabled: Boolean,
  turnTransitionAnimationEnabled: Boolean,
  botStatusText: String?,
  turnStartSequence: Int,
  onConsumeBotTurnSheen: (Int) -> Boolean,
  savedBorderTraceProgress: Float,
  activePlayerPalette: PlayerAccentPalette?,
  lastScoredCells: List<LastScoredCell>,
  onSaveBorderTraceProgress: (Float) -> Unit,
  onRollAnimationSettled: (Int) -> Unit,
  onToggleHold: (Int) -> Unit,
  onRoll: () -> Unit,
  onPlayAgain: () -> Unit,
  onStatsClick: () -> Unit,
) {
  if (instantBotVisualState == InstantBotVisualState.BLANK_BOARD) {
    // Keep exact bottom-slot height while opening instant bots finish so scorecard rows never jump.
    BottomActionSlotSpacer()
    return
  }

  if (game.phase == GamePhase.GAME_OVER) {
    // Reserve the exact height of DiceTrayCard + RollButton so scorecard rows never resize.
    Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxWidth()) {
      BottomActionSlotSpacer()
      GameOverBanner(
        onPlayAgain = onPlayAgain,
        onStatsClick = onStatsClick,
        playAgainEnabled = instantBotVisualState == InstantBotVisualState.NONE,
        modifier = Modifier.padding(horizontal = GameLayoutDefaults.ScreenHorizontalPadding),
      )
    }
    return
  }

  val colorScheme = MaterialTheme.colorScheme
  val isDark = LocalIsDarkTheme.current
  val accentColor = activePlayerPalette?.accent ?: colorScheme.primary
  val onAccentColor = activePlayerPalette?.onAccent ?: colorScheme.onPrimary
  val dicePalette =
    if (game.showDiceBeforeRoll && game.players.isNotEmpty()) {
      val prevPlayerIndex =
        lastScoredCells.lastOrNull()?.playerIndex?.takeIf { it in game.players.indices }
          ?: Math.floorMod(game.currentPlayerIndex - 1, game.players.size)
      val prevColorIndex = game.players[prevPlayerIndex].colorIndex
      remember(
        colorScheme.primary,
        colorScheme.onPrimary,
        colorScheme.primaryContainer,
        colorScheme.onPrimaryContainer,
        prevColorIndex,
        isDark,
      ) {
        harmonizedPlayerAccentPalette(
          primary = colorScheme.primary,
          onPrimary = colorScheme.onPrimary,
          primaryContainer = colorScheme.primaryContainer,
          onPrimaryContainer = colorScheme.onPrimaryContainer,
          colorSlot = prevColorIndex,
          isDark = isDark,
        )
      }
    } else {
      activePlayerPalette
    }
  val diceAccentColor = dicePalette?.accent ?: accentColor
  val diceOnAccentColor = dicePalette?.onAccent ?: onAccentColor

  DiceTrayCard(
    game = game,
    rollAnimationEnabled = rollAnimationEnabled,
    onRollAnimationSettled = onRollAnimationSettled,
    onToggleHold = onToggleHold,
    canToggleHold = game.canHold && !game.isCurrentPlayerBot,
    accentColor = diceAccentColor,
    onAccentColor = diceOnAccentColor,
    modifier =
      Modifier.padding(horizontal = GameLayoutDefaults.ScreenHorizontalPadding)
        .padding(bottom = GameLayoutDefaults.TrayBottomGap),
  )

  val bottomSlotModifier =
    Modifier.fillMaxWidth()
      .padding(horizontal = GameLayoutDefaults.ScreenHorizontalPadding)
      .padding(bottom = GameLayoutDefaults.RollButtonBottomPadding)

  if (game.isCurrentPlayerBot) {
    BotStatusCard(
      label = botStatusLabel(game = game, botStatusText = botStatusText),
      thinkingAnimationEnabled = botThinkingAnimationEnabled,
      turnTransitionAnimationEnabled = turnTransitionAnimationEnabled,
      accentColor = accentColor,
      turnStartSequence = turnStartSequence,
      onConsumeTurnSheen = onConsumeBotTurnSheen,
      initialBorderTraceProgress = savedBorderTraceProgress,
      onSaveBorderTraceProgress = onSaveBorderTraceProgress,
      modifier = bottomSlotModifier,
    )
  } else {
    RollButton(
      label = rollButtonLabel(game),
      enabled = game.canRoll,
      turnTransitionAnimationEnabled = turnTransitionAnimationEnabled,
      turnStartSequence = turnStartSequence,
      accentColor = accentColor,
      onAccentColor = onAccentColor,
      onClick = onRoll,
      modifier = bottomSlotModifier,
    )
  }
}
