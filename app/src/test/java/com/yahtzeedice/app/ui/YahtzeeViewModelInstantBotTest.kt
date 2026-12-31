package com.yahtzeedice.app.ui

import com.yahtzeedice.app.bot.BotDecision
import com.yahtzeedice.app.bot.BotIntent
import com.yahtzeedice.app.bot.BotStrategy
import com.yahtzeedice.app.bot.BotStrategyResolver
import com.yahtzeedice.app.data.AppSettings
import com.yahtzeedice.app.data.BotSettings
import com.yahtzeedice.app.data.GameSession
import com.yahtzeedice.app.data.LastScoredCell
import com.yahtzeedice.app.data.PersistedData
import com.yahtzeedice.app.data.VibrationSettings
import com.yahtzeedice.app.engine.BotIntelligence
import com.yahtzeedice.app.engine.GamePhase
import com.yahtzeedice.app.engine.PlayerScorecard
import com.yahtzeedice.app.engine.PlayerType
import com.yahtzeedice.app.engine.SetupPlayer
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeGameState
import com.yahtzeedice.app.engine.YahtzeeRules
import io.kotest.matchers.shouldBe
import kotlin.random.Random
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class YahtzeeViewModelInstantBotTest {

  @get:Rule val mainDispatcherRule = MainDispatcherRule()

  @Test
  fun instantModeCompletesConsecutiveBotsAtomicallyOffMainWithLastBotDiceScorePopAndNoHandoffVibrate() =
    runTest {
      val recordingDispatcher =
        RecordingCoroutineDispatcher(
          StandardTestDispatcher(mainDispatcherRule.dispatcher.scheduler),
        )
      val decisionRandom = Random(77)
      var allDecisionsRanOffMain = true
      var seenRandom: Random? = null

      val rolls = ArrayDeque(listOf(6, 6, 6, 6, 6, 2, 2, 2, 2, 2, 1, 2, 3, 4, 5))
      val game =
        YahtzeeRules.startNewGame(
          listOf(
            SetupPlayer("Alice", PlayerType.Human),
            SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.BEGINNER)),
            SetupPlayer("Bot 2", PlayerType.Bot(BotIntelligence.INTERMEDIATE)),
          ),
        )
      val persistence =
        FakeGamePersistence(
          PersistedData(
            session = GameSession(state = game),
            settings =
              AppSettings(
                rollAnimationEnabled = true,
                bots = BotSettings(animateTurns = false, commentaryEnabled = true),
                vibration = VibrationSettings(afterBotTurn = true),
              ),
          ),
        )
      val resolver = BotStrategyResolver { _, _ ->
        BotStrategy { state, random ->
          if (!recordingDispatcher.isCurrentThreadDispatchedHere) {
            allDecisionsRanOffMain = false
          }
          seenRandom = random
          val category = checkNotNull(state.currentPlayer).openCategories.first()
          BotDecision.Score(category = category, intent = BotIntent.ScoreYahtzee)
        }
      }
      val viewModel =
        createBotViewModel(
          game = game,
          persistence = persistence,
          botDecisionRandom = decisionRandom,
          decisionDispatcher = recordingDispatcher,
          strategyResolver = resolver,
          nextDie = { rolls.removeFirst() },
        )
      advanceUntilIdle()
      viewModel.setBotExecutionActive(true)

      // Alice rolls [6,6,6,6,6] and scores SIXES -> holds Alice's screen steady until off-Main
      // bots finish, blocking duplicate taps while in flight.
      viewModel.roll()
      viewModel.scoreCategory(YahtzeeCategory.SIXES)

      val inFlight = viewModel.uiState.value
      inFlight.game.currentPlayerIndex shouldBe 0
      inFlight.instantBotVisualState shouldBe InstantBotVisualState.HOLD_PREVIOUS
      // Duplicate taps while in flight are ignored.
      viewModel.scoreCategory(YahtzeeCategory.CHANCE)
      viewModel.roll()

      runCurrent()

      val state = viewModel.uiState.value
      state.game.phase shouldBe GamePhase.PLAYING
      state.game.currentPlayerIndex shouldBe 0
      state.game.rollCount shouldBe 0
      state.game.showDiceBeforeRoll shouldBe true
      state.game.dice shouldBe listOf(1, 2, 3, 4, 5)
      state.game.players[0].scores[YahtzeeCategory.SIXES] shouldBe 30
      state.game.players[0].scores.size shouldBe 1
      state.game.players[1].scores.size shouldBe 1
      state.game.players[2].scores.size shouldBe 1
      state.lastScoredCells.map { it.playerIndex } shouldBe listOf(1, 2)
      state.instantBotVisualState shouldBe InstantBotVisualState.NONE
      // ScorePop fires once atomically for the combined Human + Instant Bots commit.
      state.scoreEventSequence shouldBe 1
      // After Bot Turn vibration is skipped during instant mode.
      state.botHandoffFeedbackSequence shouldBe 0
      // Commentary never appears in instant mode.
      state.botStatusText shouldBe null
      recordingDispatcher.dispatchCount shouldBe 1
      allDecisionsRanOffMain shouldBe true
      assertSame(decisionRandom, seenRandom)
    }

  @Test
  fun instantModeKeepsPriorHumansPillWhenHandingOffAcrossBotToNextHuman() = runTest {
    val game =
      YahtzeeRules.startNewGame(
        listOf(
          SetupPlayer("Alice", PlayerType.Human),
          SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.MONKEY)),
          SetupPlayer("Bob", PlayerType.Human),
        ),
      )
    val viewModel =
      createBotViewModel(
        game = game,
        settings = AppSettings(bots = BotSettings(animateTurns = false)),
        decisionDispatcher = mainDispatcherRule.dispatcher,
        strategyResolver = scriptedResolver(scoreFirstOpenStrategy()),
        nextDie = { 5 },
      )
    advanceUntilIdle()
    viewModel.setBotExecutionActive(true)

    viewModel.roll()
    viewModel.scoreCategory(YahtzeeCategory.FIVES)
    runCurrent()

    val state = viewModel.uiState.value
    state.game.currentPlayerIndex shouldBe 2
    state.game.showDiceBeforeRoll shouldBe true
    state.lastScoredCells.map { it.playerIndex } shouldBe listOf(0, 1)
    state.botHandoffFeedbackSequence shouldBe 0

    // Bob rolling clears both Alice's and Bot 1's pills.
    viewModel.roll()
    runCurrent()
    viewModel.uiState.value.lastScoredCells shouldBe emptyList()
  }

  @Test
  fun instantModeSimulatesAllBotGameDirectlyToGameOver() = runTest {
    val game =
      YahtzeeRules.startNewGame(
        listOf(
          SetupPlayer("Monkey 1", PlayerType.Bot(BotIntelligence.MONKEY)),
          SetupPlayer("Beginner 1", PlayerType.Bot(BotIntelligence.BEGINNER)),
          SetupPlayer("Intermediate 1", PlayerType.Bot(BotIntelligence.INTERMEDIATE)),
        ),
      )
    val rng = Random(2026)
    val viewModel =
      createBotViewModel(
        game = game,
        settings = AppSettings(bots = BotSettings(animateTurns = false)),
        botRandom = Random(11),
        botDecisionRandom = Random(22),
        decisionDispatcher = mainDispatcherRule.dispatcher,
        nextDie = { rng.nextInt(1, 7) },
      )
    advanceUntilIdle()

    // Activating bot execution completes all 13 rounds for all 3 bots with zero virtual time wait.
    viewModel.setBotExecutionActive(true)
    runCurrent()

    val state = viewModel.uiState.value
    state.game.phase shouldBe GamePhase.GAME_OVER
    state.game.players.all { it.isComplete } shouldBe true
    state.game.showDiceBeforeRoll shouldBe false
    state.lastScoredCells shouldBe emptyList()
    state.scoreEventSequence shouldBe 0
    state.botHandoffFeedbackSequence shouldBe 0
    state.botStatusText shouldBe null
  }

  @Test
  fun instantModeCompletesOpeningBotTurnOnStartBeforeHumanTurn() = runTest {
    val game =
      YahtzeeRules.startNewGame(
        listOf(
          SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.BEGINNER)),
          SetupPlayer("Alice", PlayerType.Human),
        ),
      )
    val viewModel =
      createBotViewModel(
        game = game,
        settings = AppSettings(bots = BotSettings(animateTurns = false)),
        decisionDispatcher = mainDispatcherRule.dispatcher,
        strategyResolver = scriptedResolver(scoreFirstOpenStrategy()),
        nextDie = { 4 },
      )
    advanceUntilIdle()

    viewModel.setBotExecutionActive(true)
    runCurrent()

    val state = viewModel.uiState.value
    state.game.phase shouldBe GamePhase.PLAYING
    state.game.currentPlayerIndex shouldBe 1
    state.game.rollCount shouldBe 0
    state.game.showDiceBeforeRoll shouldBe true
    state.game.dice shouldBe listOf(4, 4, 4, 4, 4)
    state.lastScoredCells shouldBe
      listOf(LastScoredCell(playerIndex = 0, category = YahtzeeCategory.ONES))
    state.scoreEventSequence shouldBe 1
    state.botHandoffFeedbackSequence shouldBe 0
  }

  @Test
  fun instantModeFinishesFinalRoundBotsIntoGameOverWithoutHandoffVibrate() = runTest {
    val allScores = YahtzeeCategory.entries.associateWith { 10 }
    val almostComplete = allScores - YahtzeeCategory.CHANCE
    val game =
      YahtzeeGameState(
        phase = GamePhase.PLAYING,
        players =
          listOf(
            PlayerScorecard(name = "Alice", scores = almostComplete, type = PlayerType.Human),
            PlayerScorecard(
              name = "Bot 1",
              scores = almostComplete,
              type = PlayerType.Bot(BotIntelligence.MONKEY),
            ),
          ),
        currentPlayerIndex = 0,
        rollCount = 0,
      )
    val viewModel =
      createBotViewModel(
        game = game,
        settings = AppSettings(bots = BotSettings(animateTurns = false)),
        decisionDispatcher = mainDispatcherRule.dispatcher,
        strategyResolver = scriptedResolver(scoreFirstOpenStrategy()),
        nextDie = { 5 },
      )
    advanceUntilIdle()
    viewModel.setBotExecutionActive(true)

    viewModel.roll()
    viewModel.scoreCategory(YahtzeeCategory.CHANCE)
    runCurrent()

    val state = viewModel.uiState.value
    state.game.phase shouldBe GamePhase.GAME_OVER
    state.game.players.all { it.isComplete } shouldBe true
    state.lastScoredCells shouldBe emptyList()
    state.botHandoffFeedbackSequence shouldBe 0
  }

  @Test
  fun instantModeHonorsMultiRollHoldAndRollDecisionsAndPreservesFinalHeldMask() = runTest {
    val rolls = ArrayDeque(listOf(6, 2, 6, 3, 1, 6, 4, 5, 6, 6))
    val game =
      YahtzeeRules.startNewGame(
        listOf(
          SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.INTERMEDIATE)),
          SetupPlayer("Alice", PlayerType.Human),
        ),
      )
    val viewModel =
      createBotViewModel(
        game = game,
        settings = AppSettings(bots = BotSettings(animateTurns = false)),
        decisionDispatcher = mainDispatcherRule.dispatcher,
        strategyResolver =
          scriptedResolver(
            // Roll 1: [6, 2, 6, 3, 1] -> hold indices 0 & 2.
            BotDecision.HoldAndRoll(targetHeld = listOf(true, false, true, false, false)),
            // Roll 2: [6, 6, 6, 4, 5] -> hold indices 0, 1, 2.
            BotDecision.HoldAndRoll(targetHeld = listOf(true, true, true, false, false)),
            // Roll 3: [6, 6, 6, 6, 6] -> score YAHTZEE (50).
            BotDecision.Score(YahtzeeCategory.YAHTZEE),
          ),
        nextDie = { rolls.removeFirst() },
      )
    advanceUntilIdle()

    viewModel.setBotExecutionActive(true)
    runCurrent()

    val state = viewModel.uiState.value
    state.game.currentPlayerIndex shouldBe 1
    state.game.players[0].scores[YahtzeeCategory.YAHTZEE] shouldBe 50
    state.game.showDiceBeforeRoll shouldBe true
    state.game.dice shouldBe listOf(6, 6, 6, 6, 6)
    state.game.held shouldBe listOf(true, true, true, false, false)
  }

  @Test
  fun disablingAnimateTurnsWhilePausedMidBotTurnCompletesRemainingTurnsOnResumeAndPreservesDependents() =
    runTest {
      val timing = BotTurnTiming()
      val game =
        YahtzeeRules.startNewGame(
          listOf(
            SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.BEGINNER)),
            SetupPlayer("Bot 2", PlayerType.Bot(BotIntelligence.MONKEY)),
            SetupPlayer("Alice", PlayerType.Human),
          ),
        )
      val viewModel =
        createBotViewModel(
          game = game,
          settings =
            AppSettings(
              rollAnimationEnabled = false,
              botThinkingAnimationEnabled = true,
              bots = BotSettings(animateTurns = true, commentaryEnabled = true),
              vibration = VibrationSettings(afterBotTurn = true),
            ),
          botTurnTiming = timing,
          decisionDispatcher = mainDispatcherRule.dispatcher,
          strategyResolver = scriptedResolver(scoreFirstOpenStrategy()),
          nextDie = { 3 },
        )
      advanceUntilIdle()

      // Bot 1 starts animated turn and completes Roll 1.
      viewModel.setBotExecutionActive(true)
      advanceTimeBy(timing.turnStartDelayMs)
      runCurrent()
      viewModel.uiState.value.game.currentPlayerIndex shouldBe 0
      viewModel.uiState.value.game.rollCount shouldBe 1

      // User opens Settings overlay (pauses bots) and toggles Animate Bot Turns OFF.
      viewModel.setBotExecutionActive(false)
      viewModel.updateSettings { it.copy(bots = it.bots.copy(animateTurns = false)) }
      runCurrent()

      // Dependent toggles retain their saved values while paused on Settings.
      val paused = viewModel.uiState.value
      paused.settings.bots.animateTurns shouldBe false
      paused.settings.bots.commentaryEnabled shouldBe true
      paused.settings.botThinkingAnimationEnabled shouldBe true
      paused.settings.vibration.afterBotTurn shouldBe true
      paused.game.currentPlayerIndex shouldBe 0
      paused.game.rollCount shouldBe 1

      // Returning from Settings immediately finishes Bot 1 and Bot 2 in one atomic batch.
      viewModel.setBotExecutionActive(true)
      runCurrent()

      val resumed = viewModel.uiState.value
      resumed.game.currentPlayerIndex shouldBe 2
      resumed.game.players[0].scores.size shouldBe 1
      resumed.game.players[1].scores.size shouldBe 1
      resumed.lastScoredCells.map { it.playerIndex } shouldBe listOf(0, 1)
      resumed.botHandoffFeedbackSequence shouldBe 0
    }

  @Test
  fun togglingAnimateTurnsOffClearsCommentaryAndReEnablingRestoresAnimatedHandoff() = runTest {
    val timing = BotTurnTiming()
    val rolls = ArrayDeque(listOf(6, 6, 6, 6, 2, 1, 5, 5, 5, 5, 5, 4, 4, 4, 4, 4))
    val game =
      YahtzeeRules.startNewGame(
        listOf(
          SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.BEGINNER)),
          SetupPlayer("Alice", PlayerType.Human),
        ),
      )
    val viewModel =
      createBotViewModel(
        game = game,
        settings =
          AppSettings(
            rollAnimationEnabled = true,
            bots = BotSettings(animateTurns = true, commentaryEnabled = true),
            vibration = VibrationSettings(afterBotTurn = true),
          ),
        botTurnTiming = timing,
        decisionDispatcher = mainDispatcherRule.dispatcher,
        nextDie = { rolls.removeFirstOrNull() ?: 4 },
      )
    advanceUntilIdle()

    // Bot 1 starts Roll 1 and publishes ChaseYahtzee commentary.
    viewModel.setBotExecutionActive(true)
    advanceTimeBy(timing.turnStartDelayMs)
    runCurrent()
    viewModel.onRollAnimationSettled(1)
    advanceTimeBy(timing.postSettleDelayMs)
    runCurrent()
    (viewModel.uiState.value.botStatusText != null) shouldBe true

    // Toggling Animate Bot Turns OFF live clears commentary and immediately finishes Bot 1's turn.
    viewModel.updateSettings { it.copy(bots = it.bots.copy(animateTurns = false)) }
    runCurrent()
    viewModel.uiState.value.botStatusText shouldBe null
    viewModel.uiState.value.game.currentPlayerIndex shouldBe 1
    viewModel.uiState.value.botHandoffFeedbackSequence shouldBe 0

    // Re-enabling Animate Bot Turns restores normal animated pacing and handoff vibration.
    viewModel.updateSettings {
      it.copy(
        rollAnimationEnabled = false,
        bots = it.bots.copy(animateTurns = true),
      )
    }
    viewModel.roll()
    viewModel.scoreCategory(YahtzeeCategory.CHANCE)
    runCurrent()

    // Bot 1 waits for animated turnStartDelayMs instead of completing immediately.
    viewModel.uiState.value.game.currentPlayerIndex shouldBe 0
    viewModel.uiState.value.game.rollCount shouldBe 0

    advanceUntilIdle()
    viewModel.uiState.value.game.currentPlayerIndex shouldBe 1
    viewModel.uiState.value.botHandoffFeedbackSequence shouldBe 1
  }

  @Test
  fun playAgainInAllBotInstantGameHoldsFinalScoresSteadyAndSwapsAtomically() = runTest {
    val recordingDispatcher =
      RecordingCoroutineDispatcher(StandardTestDispatcher(mainDispatcherRule.dispatcher.scheduler))
    val game1Players =
      listOf(
        PlayerScorecard(
          name = "Monkey 1",
          scores = YahtzeeCategory.entries.associateWith { 5 },
          type = PlayerType.Bot(BotIntelligence.MONKEY),
          colorIndex = 0,
        ),
        PlayerScorecard(
          name = "Beginner 1",
          scores = YahtzeeCategory.entries.associateWith { 10 },
          type = PlayerType.Bot(BotIntelligence.BEGINNER),
          colorIndex = 1,
        ),
      )
    val completedGame =
      YahtzeeGameState(
        phase = GamePhase.GAME_OVER,
        players = game1Players,
        currentPlayerIndex = 1,
        rollSequence = 30,
      )
    val rng = Random(2027)
    val viewModel =
      createBotViewModel(
        game = completedGame,
        settings = AppSettings(bots = BotSettings(animateTurns = false)),
        botRandom = Random(5),
        botDecisionRandom = Random(6),
        decisionDispatcher = recordingDispatcher,
        nextDie = { rng.nextInt(1, 7) },
      )
    advanceUntilIdle()
    viewModel.setBotExecutionActive(true)
    runCurrent()

    // Tapping Play Again keeps the previous Final Scores steady (never flashing PLAYING) and
    // marks HOLD_PREVIOUS so the Play Again button is disabled while simulating.
    viewModel.playAgain()
    val inFlight = viewModel.uiState.value
    inFlight.game.phase shouldBe GamePhase.GAME_OVER
    inFlight.game.players shouldBe game1Players
    inFlight.instantBotVisualState shouldBe InstantBotVisualState.HOLD_PREVIOUS

    // Duplicate Play Again tap while in flight is ignored.
    viewModel.playAgain()
    runCurrent()

    val afterSwap = viewModel.uiState.value
    afterSwap.game.phase shouldBe GamePhase.GAME_OVER
    afterSwap.instantBotVisualState shouldBe InstantBotVisualState.NONE
    afterSwap.game.players.all { it.isComplete } shouldBe true
    (afterSwap.game.players != game1Players) shouldBe true
    afterSwap.lastScoredCells shouldBe emptyList()
    afterSwap.scoreEventSequence shouldBe 0
    afterSwap.botHandoffFeedbackSequence shouldBe 0
    recordingDispatcher.dispatchCount shouldBe 1
  }

  @Test
  fun playAgainInBotFirstHumanGameHoldsGameOverSteadyThenLandsOnHumanTurn() = runTest {
    val allScores = YahtzeeCategory.entries.associateWith { 8 }
    val completedGame =
      YahtzeeGameState(
        phase = GamePhase.GAME_OVER,
        players =
          listOf(
            PlayerScorecard(
              name = "Bot 1",
              scores = allScores,
              type = PlayerType.Bot(BotIntelligence.MONKEY),
              colorIndex = 0,
            ),
            PlayerScorecard(
              name = "Alice",
              scores = allScores,
              type = PlayerType.Human,
              colorIndex = 1,
            ),
          ),
        currentPlayerIndex = 1,
        rollSequence = 25,
      )
    val viewModel =
      createBotViewModel(
        game = completedGame,
        settings = AppSettings(bots = BotSettings(animateTurns = false)),
        decisionDispatcher = mainDispatcherRule.dispatcher,
        strategyResolver = scriptedResolver(scoreFirstOpenStrategy()),
        nextDie = { 4 },
      )
    advanceUntilIdle()
    viewModel.setBotExecutionActive(true)
    runCurrent()

    viewModel.playAgain()
    viewModel.uiState.value.game.phase shouldBe GamePhase.GAME_OVER
    viewModel.uiState.value.instantBotVisualState shouldBe InstantBotVisualState.HOLD_PREVIOUS

    runCurrent()
    val state = viewModel.uiState.value
    state.game.phase shouldBe GamePhase.PLAYING
    state.game.currentPlayerIndex shouldBe 1
    state.game.showDiceBeforeRoll shouldBe true
    state.game.dice shouldBe listOf(4, 4, 4, 4, 4)
    state.game.players[0].scores.size shouldBe 1
    state.game.players[1].scores.isEmpty() shouldBe true
    state.lastScoredCells shouldBe
      listOf(LastScoredCell(playerIndex = 0, category = YahtzeeCategory.ONES))
    state.instantBotVisualState shouldBe InstantBotVisualState.NONE
    state.scoreEventSequence shouldBe 1
    state.botHandoffFeedbackSequence shouldBe 0
  }

  @Test
  fun startGameFromSetupWithBotFirstEntersBlankBoardThenCommitsAtomically() = runTest {
    val persistence =
      FakeGamePersistence(
        PersistedData(
          settings = AppSettings(bots = BotSettings(animateTurns = false)),
        ),
      )
    val rng = Random(404)
    val viewModel =
      YahtzeeViewModel(
        persistence = persistence,
        botRandom = Random(7),
        botDecisionRandom = Random(8),
        decisionDispatcher = mainDispatcherRule.dispatcher,
        nextDie = { rng.nextInt(1, 7) },
      )
    advanceUntilIdle()
    viewModel.setBotExecutionActive(true)

    // Case 1: All-bot setup -> enters BLANK_BOARD immediately, then lands on GAME_OVER.
    viewModel.removeSetupPlayer(0)
    viewModel.addSetupBot(BotIntelligence.MONKEY)
    viewModel.addSetupBot(BotIntelligence.BEGINNER)
    viewModel.startGameFromSetup()

    val allBotBlank = viewModel.uiState.value
    allBotBlank.game.phase shouldBe GamePhase.PLAYING
    allBotBlank.game.players.all { it.scores.isEmpty() } shouldBe true
    allBotBlank.instantBotVisualState shouldBe InstantBotVisualState.BLANK_BOARD

    runCurrent()
    val allBotDone = viewModel.uiState.value
    allBotDone.game.phase shouldBe GamePhase.GAME_OVER
    allBotDone.game.players.all { it.isComplete } shouldBe true
    allBotDone.instantBotVisualState shouldBe InstantBotVisualState.NONE

    // Case 2: Bot-first + Human setup -> enters BLANK_BOARD, then lands on Human's Turn 1.
    viewModel.setOrderRandomized(false)
    viewModel.openNewGameSetup()
    viewModel.removeSetupPlayer(1)
    viewModel.addSetupHuman()
    viewModel.startGameFromSetup()

    val mixedBlank = viewModel.uiState.value
    mixedBlank.game.phase shouldBe GamePhase.PLAYING
    mixedBlank.game.players.all { it.scores.isEmpty() } shouldBe true
    mixedBlank.instantBotVisualState shouldBe InstantBotVisualState.BLANK_BOARD

    runCurrent()
    val mixedReady = viewModel.uiState.value
    mixedReady.game.phase shouldBe GamePhase.PLAYING
    mixedReady.game.currentPlayerIndex shouldBe 1
    mixedReady.game.players[0].scores.size shouldBe 1
    mixedReady.game.players[1].scores.isEmpty() shouldBe true
    mixedReady.game.showDiceBeforeRoll shouldBe true
    mixedReady.instantBotVisualState shouldBe InstantBotVisualState.NONE
  }

  @Test
  fun pausingMidAtomicHumanScoreFlushesHumanScoreAndCompletesBotsOnResume() = runTest {
    val game =
      YahtzeeRules.startNewGame(
        listOf(
          SetupPlayer("Alice", PlayerType.Human),
          SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.MONKEY)),
        ),
      )
    val viewModel =
      createBotViewModel(
        game = game,
        settings = AppSettings(bots = BotSettings(animateTurns = false)),
        decisionDispatcher = mainDispatcherRule.dispatcher,
        strategyResolver = scriptedResolver(scoreFirstOpenStrategy()),
        nextDie = { 6 },
      )
    advanceUntilIdle()
    viewModel.setBotExecutionActive(true)

    viewModel.roll()
    viewModel.scoreCategory(YahtzeeCategory.SIXES)
    viewModel.uiState.value.instantBotVisualState shouldBe InstantBotVisualState.HOLD_PREVIOUS

    // App pauses before off-Main bot simulation finishes -> Alice's score is flushed, never lost.
    viewModel.setBotExecutionActive(false)
    runCurrent()
    val paused = viewModel.uiState.value
    paused.game.currentPlayerIndex shouldBe 1
    paused.game.players[0].scores[YahtzeeCategory.SIXES] shouldBe 30
    paused.game.players[1].scores.isEmpty() shouldBe true
    paused.instantBotVisualState shouldBe InstantBotVisualState.NONE

    // Returning to the game finishes Bot 1 immediately.
    viewModel.setBotExecutionActive(true)
    runCurrent()
    val resumed = viewModel.uiState.value
    resumed.game.currentPlayerIndex shouldBe 0
    resumed.game.players[1].scores.size shouldBe 1
  }

  @Test
  fun pausingMidPlayAgainHoldRestoresPriorGameOverWithPlayAgainEnabled() = runTest {
    val game1Players =
      listOf(
        PlayerScorecard(
          name = "Monkey 1",
          scores = YahtzeeCategory.entries.associateWith { 5 },
          type = PlayerType.Bot(BotIntelligence.MONKEY),
        ),
        PlayerScorecard(
          name = "Beginner 1",
          scores = YahtzeeCategory.entries.associateWith { 10 },
          type = PlayerType.Bot(BotIntelligence.BEGINNER),
        ),
      )
    val completedGame =
      YahtzeeGameState(
        phase = GamePhase.GAME_OVER,
        players = game1Players,
        currentPlayerIndex = 1,
      )
    val viewModel =
      createBotViewModel(
        game = completedGame,
        settings = AppSettings(bots = BotSettings(animateTurns = false)),
        decisionDispatcher = mainDispatcherRule.dispatcher,
        nextDie = { 3 },
      )
    advanceUntilIdle()
    viewModel.setBotExecutionActive(true)
    runCurrent()

    viewModel.playAgain()
    viewModel.uiState.value.instantBotVisualState shouldBe InstantBotVisualState.HOLD_PREVIOUS

    // Pausing before simulation completes cancels Play Again cleanly and keeps prior Final Scores.
    viewModel.setBotExecutionActive(false)
    runCurrent()
    val paused = viewModel.uiState.value
    paused.game.phase shouldBe GamePhase.GAME_OVER
    paused.game.players shouldBe game1Players
    paused.instantBotVisualState shouldBe InstantBotVisualState.NONE
  }
}
