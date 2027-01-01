package com.yahtzeedice.app.ui

import com.yahtzeedice.app.bot.BotDecision
import com.yahtzeedice.app.bot.BotDecisionPacing
import com.yahtzeedice.app.bot.BotIntent
import com.yahtzeedice.app.bot.BotStrategy
import com.yahtzeedice.app.bot.BotStrategyResolver
import com.yahtzeedice.app.data.AppSettings
import com.yahtzeedice.app.data.BotSettings
import com.yahtzeedice.app.data.GameSession
import com.yahtzeedice.app.data.PersistedData
import com.yahtzeedice.app.engine.BotIntelligence
import com.yahtzeedice.app.engine.GamePhase
import com.yahtzeedice.app.engine.PlayerScorecard
import com.yahtzeedice.app.engine.PlayerType
import com.yahtzeedice.app.engine.SetupPlayer
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeGameState
import com.yahtzeedice.app.engine.YahtzeeRules
import com.yahtzeedice.app.ui.bot.BotIntentFormatter
import io.kotest.matchers.shouldBe
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class YahtzeeViewModelBotTurnTest {

  @get:Rule val mainDispatcherRule = MainDispatcherRule()

  @Test
  fun humanInputIsLockedOutDuringBotTurn() = runTest {
    val botGame =
      YahtzeeRules.startNewGame(
        listOf(
          SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.MONKEY)),
          SetupPlayer("Alice", PlayerType.Human),
        ),
      )
    val persistence = FakeGamePersistence(PersistedData(session = GameSession(state = botGame)))
    val viewModel =
      createBotViewModel(
        game = botGame,
        decisionDispatcher = mainDispatcherRule.dispatcher,
        persistence = persistence,
      )
    advanceUntilIdle()

    // Bot execution is paused (inactive), and human calls must all no-op.
    val before = viewModel.uiState.value.game
    viewModel.roll()
    viewModel.toggleHold(0)
    viewModel.scoreCategory(YahtzeeCategory.CHANCE)
    advanceUntilIdle()

    viewModel.uiState.value.game shouldBe before
    persistence.savedSessions.size shouldBe 0
  }

  @Test
  fun botTurnFollowsSnappyTimingAnimationSettlementAndSequentialHolds() = runTest {
    val timing = BotTurnTiming()
    val botGame =
      YahtzeeRules.startNewGame(
        listOf(
          SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.MONKEY)),
          SetupPlayer("Alice", PlayerType.Human),
        ),
      )
    val viewModel =
      createBotViewModel(
        game = botGame,
        settings = AppSettings(rollAnimationEnabled = true),
        botTurnTiming = timing,
        decisionDispatcher = mainDispatcherRule.dispatcher,
        strategyResolver =
          scriptedResolver(
            BotDecision.HoldAndRoll(targetHeld = listOf(true, false, true, false, true)),
            BotDecision.Score(YahtzeeCategory.CHANCE),
          ),
        nextDie = { 4 },
      )
    advanceUntilIdle()

    viewModel.setBotExecutionActive(true)
    runCurrent()

    // Before 450 ms turn-start delay, Roll 1 has not occurred.
    advanceTimeBy(timing.turnStartDelayMs - 1)
    runCurrent()
    viewModel.uiState.value.game.rollCount shouldBe 0

    // At 450 ms, Bot 1 rolls Roll 1 (rollSequence = 1).
    advanceTimeBy(1)
    runCurrent()
    viewModel.uiState.value.game.rollCount shouldBe 1
    viewModel.uiState.value.game.rollSequence shouldBe 1

    // Bot waits indefinitely until DiceTrayCard reports rollSequence 1 settled.
    advanceTimeBy(2_000)
    runCurrent()
    viewModel.uiState.value.game.held shouldBe YahtzeeRules.INITIAL_HELD

    // Roll 1 settles -> waits 350 ms post-settle delay before first hold toggle.
    viewModel.onRollAnimationSettled(1)
    advanceTimeBy(timing.postSettleDelayMs - 1)
    runCurrent()
    viewModel.uiState.value.game.held shouldBe YahtzeeRules.INITIAL_HELD

    // At +350 ms: die 0 toggled immediately.
    advanceTimeBy(1)
    runCurrent()
    viewModel.uiState.value.game.held shouldBe listOf(true, false, false, false, false)

    // At +100 ms: die 2 toggled.
    advanceTimeBy(timing.betweenHoldTogglesDelayMs)
    runCurrent()
    viewModel.uiState.value.game.held shouldBe listOf(true, false, true, false, false)

    // At +100 ms: die 4 toggled.
    advanceTimeBy(timing.betweenHoldTogglesDelayMs)
    runCurrent()
    viewModel.uiState.value.game.held shouldBe listOf(true, false, true, false, true)

    // Pause 250 ms before Roll 2.
    advanceTimeBy(timing.afterHoldsBeforeRollDelayMs - 1)
    runCurrent()
    viewModel.uiState.value.game.rollCount shouldBe 1

    advanceTimeBy(1)
    runCurrent()
    viewModel.uiState.value.game.rollCount shouldBe 2
    viewModel.uiState.value.game.rollSequence shouldBe 2

    // Roll 2 settles -> after 350 ms, Bot 1 scores and hands turn to Alice.
    viewModel.onRollAnimationSettled(2)
    advanceTimeBy(timing.postSettleDelayMs)
    runCurrent()

    viewModel.uiState.value.game.currentPlayerIndex shouldBe 1
    viewModel.uiState.value.game.rollCount shouldBe 0
    viewModel.uiState.value.game.showDiceBeforeRoll shouldBe true
    viewModel.uiState.value.game.dice shouldBe listOf(4, 4, 4, 4, 4)
    viewModel.uiState.value.game.held shouldBe listOf(true, false, true, false, true)
    viewModel.uiState.value.game.players[0].scores[YahtzeeCategory.CHANCE] shouldBe 20
    viewModel.uiState.value.lastScoredCells.size shouldBe 1
    viewModel.uiState.value.lastScoredCells.single().playerIndex shouldBe 0
    viewModel.uiState.value.scoreEventSequence shouldBe 1
    viewModel.uiState.value.game.canUndo shouldBe false
  }

  @Test
  fun botTurnUsesPacedDelayWithoutWaitingForAnimationWhenDiceAnimationIsOff() = runTest {
    val timing = BotTurnTiming()
    val botGame =
      YahtzeeRules.startNewGame(
        listOf(
          SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.MONKEY)),
          SetupPlayer("Alice", PlayerType.Human),
        ),
      )
    val viewModel =
      createBotViewModel(
        game = botGame,
        settings = AppSettings(rollAnimationEnabled = false),
        botTurnTiming = timing,
        decisionDispatcher = mainDispatcherRule.dispatcher,
        strategyResolver = scriptedResolver(scoreFirstOpenStrategy()),
        nextDie = { 5 },
      )
    advanceUntilIdle()

    viewModel.setBotExecutionActive(true)
    advanceTimeBy(timing.turnStartDelayMs)
    runCurrent()
    viewModel.uiState.value.game.rollCount shouldBe 1

    // Without calling onRollAnimationSettled, bot waits 500 ms (postSnappedRollDelayMs) and scores.
    advanceTimeBy(timing.postSnappedRollDelayMs - 1)
    runCurrent()
    viewModel.uiState.value.game.currentPlayerIndex shouldBe 0

    advanceTimeBy(1)
    runCurrent()
    viewModel.uiState.value.game.currentPlayerIndex shouldBe 1
    viewModel.uiState.value.game.players[0].scores.size shouldBe 1
  }

  @Test
  fun pauseAndResumeHaltsMidTurnAndResumesCleanly() = runTest {
    val timing = BotTurnTiming()
    val botGame =
      YahtzeeRules.startNewGame(
        listOf(
          SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.MONKEY)),
          SetupPlayer("Alice", PlayerType.Human),
        ),
      )
    val viewModel =
      createBotViewModel(
        game = botGame,
        settings = AppSettings(rollAnimationEnabled = false),
        botTurnTiming = timing,
        decisionDispatcher = mainDispatcherRule.dispatcher,
        strategyResolver = scriptedResolver(scoreFirstOpenStrategy()),
        nextDie = { 6 },
      )
    advanceUntilIdle()

    viewModel.setBotExecutionActive(true)
    advanceTimeBy(timing.turnStartDelayMs)
    runCurrent()
    viewModel.uiState.value.game.rollCount shouldBe 1

    // Pause mid-turn (e.g., Settings opened or app backgrounded).
    viewModel.setBotExecutionActive(false)
    advanceTimeBy(10_000)
    runCurrent()
    viewModel.uiState.value.game.currentPlayerIndex shouldBe 0
    viewModel.uiState.value.game.rollCount shouldBe 1
    viewModel.uiState.value.game.players[0].scores.isEmpty() shouldBe true

    // Resume -> waits post-snapped-roll delay and completes the turn cleanly.
    viewModel.setBotExecutionActive(true)
    advanceTimeBy(timing.postSnappedRollDelayMs)
    runCurrent()
    viewModel.uiState.value.game.currentPlayerIndex shouldBe 1
    viewModel.uiState.value.game.players[0].scores.size shouldBe 1
  }

  @Test
  fun botTurnUnholdsBeforeHoldingWhenPivotingAndSkipsRedundantDuplicateToggles() = runTest {
    val timing = BotTurnTiming()
    val botGame =
      YahtzeeRules.startNewGame(
        listOf(
          SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.BEGINNER)),
          SetupPlayer("Alice", PlayerType.Human),
        ),
      )
    val viewModel =
      createBotViewModel(
        game = botGame,
        settings = AppSettings(rollAnimationEnabled = false),
        botTurnTiming = timing,
        decisionDispatcher = mainDispatcherRule.dispatcher,
        strategyResolver =
          scriptedResolver(
            BotDecision.HoldAndRoll(targetHeld = listOf(false, true, false, false, true)),
            BotDecision.HoldAndRoll(targetHeld = listOf(true, true, true, true, false)),
            BotDecision.Score(YahtzeeCategory.SMALL_STRAIGHT),
          ),
        nextDie = { 3 },
      )
    advanceUntilIdle()

    viewModel.setBotExecutionActive(true)
    advanceTimeBy(timing.turnStartDelayMs)
    runCurrent()

    // Roll 1 holds indices 1 then 4 -> [F, T, F, F, T].
    advanceTimeBy(timing.postSnappedRollDelayMs)
    runCurrent()
    viewModel.uiState.value.game.held shouldBe listOf(false, true, false, false, false)

    advanceTimeBy(timing.betweenHoldTogglesDelayMs)
    runCurrent()
    viewModel.uiState.value.game.held shouldBe listOf(false, true, false, false, true)

    advanceTimeBy(timing.afterHoldsBeforeRollDelayMs)
    runCurrent()
    viewModel.uiState.value.game.rollCount shouldBe 2

    // Pivot to [T, T, T, T, F] must UNHOLD index 4 first before holding 0, 2, 3 (never all 5 held).
    advanceTimeBy(timing.postSnappedRollDelayMs)
    runCurrent()
    viewModel.uiState.value.game.held shouldBe listOf(false, true, false, false, false)

    advanceTimeBy(timing.betweenHoldTogglesDelayMs)
    runCurrent()
    viewModel.uiState.value.game.held shouldBe listOf(true, true, false, false, false)

    advanceTimeBy(timing.betweenHoldTogglesDelayMs)
    runCurrent()
    viewModel.uiState.value.game.held shouldBe listOf(true, true, true, false, false)

    advanceTimeBy(timing.betweenHoldTogglesDelayMs)
    runCurrent()
    viewModel.uiState.value.game.held shouldBe listOf(true, true, true, true, false)

    advanceTimeBy(timing.afterHoldsBeforeRollDelayMs + timing.postSnappedRollDelayMs)
    runCurrent()
    viewModel.uiState.value.game.currentPlayerIndex shouldBe 1
    viewModel.uiState.value.game.players[0]
      .scores
      .containsKey(YahtzeeCategory.SMALL_STRAIGHT) shouldBe true
  }

  @Test
  fun botSuspenseIsSkippedWhenRollAnimationsAreDisabled() = runTest {
    val timing = BotTurnTiming()
    val botGame =
      YahtzeeRules.startNewGame(
        listOf(
          SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.BEGINNER)),
          SetupPlayer("Alice", PlayerType.Human),
        ),
      )
    val viewModel =
      createBotViewModel(
        game = botGame,
        settings = AppSettings(rollAnimationEnabled = false),
        botTurnTiming = timing,
        decisionDispatcher = mainDispatcherRule.dispatcher,
        strategyResolver =
          scriptedResolver(
            BotDecision.Score(
              category = YahtzeeCategory.YAHTZEE,
              pacing = BotDecisionPacing.PEAK,
            ),
          ),
        nextDie = { 5 },
      )
    advanceUntilIdle()

    viewModel.setBotExecutionActive(true)
    advanceTimeBy(timing.turnStartDelayMs + timing.postSnappedRollDelayMs)
    runCurrent()

    viewModel.uiState.value.game.currentPlayerIndex shouldBe 1
    viewModel.uiState.value.game.players[0].scores[YahtzeeCategory.YAHTZEE] shouldBe 50
  }

  @Test
  fun playAgainAndStartGameFromSetupMidBotSuspenseDelayRestartBotRunnerCleanly() = runTest {
    val timing = BotTurnTiming()
    val rolls = ArrayDeque(listOf(6, 6, 6, 6, 6, 5, 5, 5, 5, 5, 4, 4, 4, 4, 4))
    val botGame =
      YahtzeeRules.startNewGame(
        listOf(
          SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.BEGINNER)),
          SetupPlayer("Alice", PlayerType.Human),
        ),
      )
    val viewModel =
      createBotViewModel(
        game = botGame,
        settings = AppSettings(rollAnimationEnabled = true),
        botTurnTiming = timing,
        decisionDispatcher = mainDispatcherRule.dispatcher,
        strategyResolver =
          scriptedResolver(
            BotStrategy { _, _ ->
              BotDecision.Score(
                category = YahtzeeCategory.YAHTZEE,
                pacing = BotDecisionPacing.PEAK,
                intent = BotIntent.ScoreYahtzee,
              )
            },
          ),
        nextDie = { rolls.removeFirst() },
      )
    advanceUntilIdle()

    viewModel.setBotExecutionActive(true)
    advanceTimeBy(timing.turnStartDelayMs)
    runCurrent()
    viewModel.uiState.value.game.rollCount shouldBe 1
    // Settle Roll 1 and advance 100 ms into game 1's PEAK suspense delay (before scoring).
    viewModel.onRollAnimationSettled(1)
    advanceTimeBy(timing.postSettleDelayMs + 100L)
    runCurrent()
    viewModel.uiState.value.game.rollCount shouldBe 1
    viewModel.uiState.value.game.players[0].scores.isEmpty() shouldBe true

    // Resetting mid-suspense via playAgain() cancels the stale coroutine and starts game 2 cleanly.
    viewModel.playAgain()
    advanceTimeBy(timing.turnStartDelayMs)
    runCurrent()
    viewModel.uiState.value.game.rollCount shouldBe 1
    viewModel.uiState.value.game.dice shouldBe listOf(5, 5, 5, 5, 5)
    viewModel.onRollAnimationSettled(1)
    advanceTimeBy(timing.postSettleDelayMs + 100L)
    runCurrent()
    viewModel.uiState.value.game.players[0].scores.isEmpty() shouldBe true

    // Resetting mid-suspense via startGameFromSetup() also restarts cleanly and completes the turn.
    viewModel.setOrderRandomized(false)
    viewModel.startGameFromSetup()
    advanceTimeBy(timing.turnStartDelayMs)
    runCurrent()
    viewModel.uiState.value.game.rollCount shouldBe 1
    viewModel.uiState.value.game.dice shouldBe listOf(4, 4, 4, 4, 4)
    viewModel.onRollAnimationSettled(1)
    advanceTimeBy(timing.postSettleDelayMs + timing.peakSuspenseDelayMs)
    runCurrent()
    viewModel.uiState.value.game.currentPlayerIndex shouldBe 1
    viewModel.uiState.value.game.players[0].scores[YahtzeeCategory.YAHTZEE] shouldBe 50
  }

  @Test
  fun scoreDecisionWithSuspenseAndNullIntentClearsStaleCommentary() = runTest {
    val timing = BotTurnTiming()
    val botGame =
      YahtzeeRules.startNewGame(
        listOf(
          SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.BEGINNER)),
          SetupPlayer("Alice", PlayerType.Human),
        ),
      )
    val viewModel =
      createBotViewModel(
        game = botGame,
        settings =
          AppSettings(
            rollAnimationEnabled = true,
            bots = BotSettings(commentaryEnabled = true),
          ),
        botTurnTiming = timing,
        decisionDispatcher = mainDispatcherRule.dispatcher,
        strategyResolver =
          scriptedResolver(
            BotDecision.HoldAndRoll(
              targetHeld = listOf(true, true, true, true, false),
              intent = BotIntent.ChaseYahtzee,
            ),
            BotDecision.Score(
              category = YahtzeeCategory.CHANCE,
              pacing = BotDecisionPacing.HIGH,
              intent = null,
            ),
          ),
        nextDie = { 6 },
      )
    advanceUntilIdle()

    viewModel.setBotExecutionActive(true)
    advanceTimeBy(timing.turnStartDelayMs)
    runCurrent()

    // Roll 1 publishes ChaseYahtzee commentary and rolls Roll 2.
    viewModel.onRollAnimationSettled(1)
    advanceTimeBy(
      timing.postSettleDelayMs +
        timing.betweenHoldTogglesDelayMs * 3 +
        timing.afterHoldsBeforeRollDelayMs,
    )
    runCurrent()
    viewModel.uiState.value.game.rollCount shouldBe 2
    (viewModel.uiState.value.botStatusText != null) shouldBe true

    // Roll 2 settles -> Score with HIGH suspense and null intent clears stale commentary
    // immediately before waiting out the suspense delay.
    viewModel.onRollAnimationSettled(2)
    advanceTimeBy(timing.postSettleDelayMs)
    runCurrent()
    viewModel.uiState.value.game.currentPlayerIndex shouldBe 0
    viewModel.uiState.value.botStatusText shouldBe null

    advanceTimeBy(timing.highSuspenseDelayMs)
    runCurrent()
    viewModel.uiState.value.game.currentPlayerIndex shouldBe 1
  }

  @Test
  fun strategyDecideRunsOnInjectedDecisionDispatcherWithDedicatedRandom() = runTest {
    val timing = BotTurnTiming()
    val recordingDispatcher =
      RecordingCoroutineDispatcher(StandardTestDispatcher(mainDispatcherRule.dispatcher.scheduler))
    val mainBotRandom = Random(11)
    val decisionRandom = Random(99)

    var resolveRanOnDecisionDispatcher = false
    var decideRanOnDecisionDispatcher = false
    var decideRandomSeen: Random? = null
    var formatterRanOnDecisionDispatcher = true
    var formatterRandomSeen: Random? = null

    val trackingFormatter =
      object : BotIntentFormatter {
        override fun format(intent: BotIntent, previousText: String?, random: Random): String {
          formatterRanOnDecisionDispatcher = recordingDispatcher.isCurrentThreadDispatchedHere
          formatterRandomSeen = random
          return "formatted-$intent"
        }
      }
    val trackingResolver = BotStrategyResolver { _, _ ->
      resolveRanOnDecisionDispatcher = recordingDispatcher.isCurrentThreadDispatchedHere
      BotStrategy { _, random ->
        decideRanOnDecisionDispatcher = recordingDispatcher.isCurrentThreadDispatchedHere
        decideRandomSeen = random
        BotDecision.Score(
          category = YahtzeeCategory.CHANCE,
          pacing = BotDecisionPacing.MODERATE,
          intent = BotIntent.ScoreYahtzee,
        )
      }
    }
    val botGame =
      YahtzeeRules.startNewGame(
        listOf(
          SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.EXPERT)),
          SetupPlayer("Alice", PlayerType.Human),
        ),
      )
    val viewModel =
      createBotViewModel(
        game = botGame,
        settings = AppSettings(rollAnimationEnabled = true),
        botTurnTiming = timing,
        botRandom = mainBotRandom,
        botDecisionRandom = decisionRandom,
        botIntentFormatter = trackingFormatter,
        strategyResolver = trackingResolver,
        decisionDispatcher = recordingDispatcher,
      )
    advanceUntilIdle()

    viewModel.setBotExecutionActive(true)
    advanceTimeBy(timing.turnStartDelayMs)
    runCurrent()

    viewModel.onRollAnimationSettled(1)
    advanceTimeBy(timing.postSettleDelayMs)
    runCurrent()

    recordingDispatcher.dispatchCount shouldBe 1
    resolveRanOnDecisionDispatcher shouldBe true
    decideRanOnDecisionDispatcher shouldBe true
    assertSame(decisionRandom, decideRandomSeen)
    formatterRanOnDecisionDispatcher shouldBe false
    assertSame(mainBotRandom, formatterRandomSeen)
    viewModel.uiState.value.botStatusText shouldBe "formatted-ScoreYahtzee"

    advanceTimeBy(timing.moderateSuspenseDelayMs)
    runCurrent()
    viewModel.uiState.value.game.currentPlayerIndex shouldBe 1
  }

  @Test
  fun botHoldTogglesSkipIntermediatePersistenceWhileRollAndScorePersist() = runTest {
    val timing = BotTurnTiming()
    val botGame =
      YahtzeeRules.startNewGame(
        listOf(
          SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.BEGINNER)),
          SetupPlayer("Alice", PlayerType.Human),
        ),
      )
    val persistence =
      FakeGamePersistence(
        PersistedData(
          session = GameSession(state = botGame),
          settings = AppSettings(rollAnimationEnabled = false),
        ),
      )
    val viewModel =
      createBotViewModel(
        game = botGame,
        persistence = persistence,
        botTurnTiming = timing,
        decisionDispatcher = mainDispatcherRule.dispatcher,
        strategyResolver =
          scriptedResolver(
            BotDecision.HoldAndRoll(targetHeld = listOf(true, false, true, false, true)),
            BotDecision.Score(YahtzeeCategory.CHANCE),
          ),
        nextDie = { 4 },
      )
    advanceUntilIdle()

    viewModel.setBotExecutionActive(true)

    // Roll 1 persists.
    advanceTimeBy(timing.turnStartDelayMs)
    runCurrent()
    viewModel.uiState.value.game.rollCount shouldBe 1
    persistence.savedSessions.size shouldBe 1
    persistence.savedSessions.last().state.rollCount shouldBe 1

    // Step through all 3 animated bot hold toggles -> NONE of them invoke saveSession().
    advanceTimeBy(timing.postSnappedRollDelayMs)
    runCurrent()
    viewModel.uiState.value.game.held shouldBe listOf(true, false, false, false, false)
    persistence.savedSessions.size shouldBe 1

    advanceTimeBy(timing.betweenHoldTogglesDelayMs)
    runCurrent()
    viewModel.uiState.value.game.held shouldBe listOf(true, false, true, false, false)
    persistence.savedSessions.size shouldBe 1

    advanceTimeBy(timing.betweenHoldTogglesDelayMs)
    runCurrent()
    viewModel.uiState.value.game.held shouldBe listOf(true, false, true, false, true)
    persistence.savedSessions.size shouldBe 1

    // Roll 2 persists (carrying the held dice).
    advanceTimeBy(timing.afterHoldsBeforeRollDelayMs)
    runCurrent()
    viewModel.uiState.value.game.rollCount shouldBe 2
    persistence.savedSessions.size shouldBe 2
    persistence.savedSessions.last().state.rollCount shouldBe 2
    persistence.savedSessions.last().state.held shouldBe listOf(true, false, true, false, true)

    // Score persists and hands turn to Alice.
    advanceTimeBy(timing.postSnappedRollDelayMs)
    runCurrent()
    viewModel.uiState.value.game.currentPlayerIndex shouldBe 1
    persistence.savedSessions.size shouldBe 3
    persistence.savedSessions.last().state.players[0].scores[YahtzeeCategory.CHANCE] shouldBe 20

    // Human roll and human toggleHold both continue to persist immediately.
    viewModel.roll()
    runCurrent()
    persistence.savedSessions.size shouldBe 4

    viewModel.toggleHold(0)
    runCurrent()
    persistence.savedSessions.size shouldBe 5
    persistence.savedSessions.last().state.held shouldBe listOf(true, false, false, false, false)
  }

  @Test
  fun beginnerStickyHoldSkipsToggleDelaysWhenRerollProducesDuplicateFace() = runTest {
    val timing = BotTurnTiming()
    // Small Straight is already filled while Large Straight is open:
    // Roll 1: [1, 5, 3, 4, 6] -> holds 3-4-5-6 at [F, T, T, T, T].
    // Roll 2 (rerolling index 0): rolls 3 -> [3, 5, 3, 4, 6].
    //   Sticky keeps [F, T, T, T, T] (0 changed indices) and immediately rolls Roll 3 with no
    //   hold-toggle or afterHoldsBeforeRollDelayMs wait.
    // Roll 3 (rerolling index 0): rolls 1 -> [1, 5, 3, 4, 6] -> scores a Roll 3 category.
    val rolls = ArrayDeque(listOf(1, 5, 3, 4, 6, 3, 1))
    val botGame =
      YahtzeeGameState(
        phase = GamePhase.PLAYING,
        players =
          listOf(
            PlayerScorecard(
              name = "Bot 1",
              scores = mapOf(YahtzeeCategory.SMALL_STRAIGHT to 30),
              type = PlayerType.Bot(BotIntelligence.BEGINNER),
              colorIndex = 0,
            ),
            PlayerScorecard(name = "Alice", type = PlayerType.Human, colorIndex = 1),
          ),
        currentPlayerIndex = 0,
        rollCount = 0,
      )
    val viewModel =
      createBotViewModel(
        game = botGame,
        settings = AppSettings(rollAnimationEnabled = false),
        botTurnTiming = timing,
        decisionDispatcher = mainDispatcherRule.dispatcher,
        nextDie = { rolls.removeFirst() },
      )
    advanceUntilIdle()

    viewModel.setBotExecutionActive(true)

    // Roll 1 + 4 hold toggles (indices 1, 2, 3, 4 -> 3 inter-toggle gaps) + afterHolds -> Roll 2.
    advanceTimeBy(
      timing.turnStartDelayMs +
        timing.postSnappedRollDelayMs +
        timing.betweenHoldTogglesDelayMs * 3 +
        timing.afterHoldsBeforeRollDelayMs,
    )
    runCurrent()
    viewModel.uiState.value.game.rollCount shouldBe 2
    viewModel.uiState.value.game.dice shouldBe listOf(3, 5, 3, 4, 6)
    viewModel.uiState.value.game.held shouldBe listOf(false, true, true, true, true)

    // After postSnappedRollDelayMs ONLY, Sticky produces 0 changes so Roll 3 fires immediately.
    advanceTimeBy(timing.postSnappedRollDelayMs)
    runCurrent()
    viewModel.uiState.value.game.rollCount shouldBe 3
    viewModel.uiState.value.game.held shouldBe listOf(false, true, true, true, true)
  }

  @Test
  fun beginnerSuspenseDelaysAnimatedNearYahtzeeStickyRollAndJackpotScore() = runTest {
    val timing = BotTurnTiming()
    // Roll 1: [6, 6, 6, 6, 2] -> holds 4 sixes + HIGH suspense (+400 ms) before Roll 2.
    // Roll 2 (rerolling index 4): rolls 1 -> [6, 6, 6, 6, 1] -> Sticky 0 toggles + PEAK (+600 ms)
    //   before Roll 3.
    // Roll 3 (rerolling index 4): rolls 6 -> [6, 6, 6, 6, 6] -> PEAK (+600 ms) before scoring 50.
    val rolls = ArrayDeque(listOf(6, 6, 6, 6, 2, 1, 6))
    val botGame =
      YahtzeeRules.startNewGame(
        listOf(
          SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.BEGINNER)),
          SetupPlayer("Alice", PlayerType.Human),
        ),
      )
    val viewModel =
      createBotViewModel(
        game = botGame,
        settings = AppSettings(rollAnimationEnabled = true),
        botTurnTiming = timing,
        decisionDispatcher = mainDispatcherRule.dispatcher,
        nextDie = { rolls.removeFirst() },
      )
    advanceUntilIdle()

    viewModel.setBotExecutionActive(true)
    advanceTimeBy(timing.turnStartDelayMs)
    runCurrent()
    viewModel.uiState.value.game.rollCount shouldBe 1
    viewModel.uiState.value.game.dice shouldBe listOf(6, 6, 6, 6, 2)

    // Roll 1 settles -> 350 ms + 4 hold toggles (3 gaps * 100 ms) + 250 ms post-hold wait.
    viewModel.onRollAnimationSettled(1)
    advanceTimeBy(
      timing.postSettleDelayMs +
        timing.betweenHoldTogglesDelayMs * 3 +
        timing.afterHoldsBeforeRollDelayMs,
    )
    runCurrent()
    viewModel.uiState.value.game.held shouldBe listOf(true, true, true, true, false)
    viewModel.uiState.value.game.rollCount shouldBe 1

    // Must wait full HIGH suspense delay (+400 ms) before Roll 2 fires.
    advanceTimeBy(timing.highSuspenseDelayMs - 1)
    runCurrent()
    viewModel.uiState.value.game.rollCount shouldBe 1

    advanceTimeBy(1)
    runCurrent()
    viewModel.uiState.value.game.rollCount shouldBe 2
    viewModel.uiState.value.game.dice shouldBe listOf(6, 6, 6, 6, 1)

    // Roll 2 settles -> 0 hold toggles, but must wait postSettle + PEAK (+600 ms) before Roll 3.
    viewModel.onRollAnimationSettled(2)
    advanceTimeBy(timing.postSettleDelayMs + timing.peakSuspenseDelayMs - 1)
    runCurrent()
    viewModel.uiState.value.game.rollCount shouldBe 2

    advanceTimeBy(1)
    runCurrent()
    viewModel.uiState.value.game.rollCount shouldBe 3
    viewModel.uiState.value.game.dice shouldBe listOf(6, 6, 6, 6, 6)

    // Roll 3 settles -> must wait postSettle + PEAK (+600 ms) before committing Yahtzee (50).
    viewModel.onRollAnimationSettled(3)
    advanceTimeBy(timing.postSettleDelayMs + timing.peakSuspenseDelayMs - 1)
    runCurrent()
    viewModel.uiState.value.game.currentPlayerIndex shouldBe 0

    advanceTimeBy(1)
    runCurrent()
    viewModel.uiState.value.game.currentPlayerIndex shouldBe 1
    viewModel.uiState.value.game.players[0].scores[YahtzeeCategory.YAHTZEE] shouldBe 50
  }

  @Test
  fun beginnerSuspenseDelaysAnimatedForcedZeroScratchBeforeScoring() = runTest {
    val timing = BotTurnTiming()
    val allExceptYahtzee =
      (YahtzeeCategory.entries.toSet() - YahtzeeCategory.YAHTZEE).associateWith { 5 }
    val state =
      YahtzeeGameState(
        phase = GamePhase.PLAYING,
        players =
          listOf(
            PlayerScorecard(
              name = "Bot 1",
              scores = allExceptYahtzee,
              type = PlayerType.Bot(BotIntelligence.BEGINNER),
            ),
            PlayerScorecard(name = "Alice", type = PlayerType.Human),
          ),
        currentPlayerIndex = 0,
        dice = listOf(1, 2, 3, 5, 6),
        rollCount = 3,
        rollSequence = 3,
      )
    val viewModel =
      createBotViewModel(
        game = state,
        settings = AppSettings(rollAnimationEnabled = true),
        botTurnTiming = timing,
        decisionDispatcher = mainDispatcherRule.dispatcher,
      )
    advanceUntilIdle()

    viewModel.setBotExecutionActive(true)
    runCurrent()
    viewModel.onRollAnimationSettled(3)

    // Forced zero scratch on YAHTZEE has HIGH pacing (+400 ms on top of 350 ms postSettleDelayMs).
    advanceTimeBy(timing.postSettleDelayMs + timing.highSuspenseDelayMs - 1)
    runCurrent()
    viewModel.uiState.value.game.currentPlayerIndex shouldBe 0

    advanceTimeBy(1)
    runCurrent()
    viewModel.uiState.value.game.currentPlayerIndex shouldBe 1
    viewModel.uiState.value.game.players[0].scores[YahtzeeCategory.YAHTZEE] shouldBe 0
  }

  @Test
  fun allBotGamePlaysToCompletionAndPlayAgainStartsFreshBotGame() = runTest {
    val dieRng = Random(12345)
    val botGame =
      YahtzeeRules.startNewGame(
        listOf(
          SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.MONKEY)),
          SetupPlayer("Bot 2", PlayerType.Bot(BotIntelligence.EXPERT)),
        ),
      )
    val viewModel =
      createBotViewModel(
        game = botGame,
        settings = AppSettings(rollAnimationEnabled = false),
        botTurnTiming = FAST_BOT_TURN_TIMING,
        botRandom = Random(12345),
        botDecisionRandom = Random(54321),
        decisionDispatcher = mainDispatcherRule.dispatcher,
        nextDie = { dieRng.nextInt(1, 7) },
      )
    advanceUntilIdle()

    viewModel.setBotExecutionActive(true)
    advanceUntilIdle()

    val finished = viewModel.uiState.value
    finished.game.phase shouldBe GamePhase.GAME_OVER
    finished.game.players.all { it.isComplete } shouldBe true
    finished.lastScoredCells shouldBe emptyList()
    finished.game.canUndo shouldBe false
    // All-bot game never triggers human post-bot handoff vibration.
    finished.botHandoffFeedbackSequence shouldBe 0

    // Play Again preserves bots and automatically plays a fresh game to GAME_OVER.
    viewModel.playAgain()
    advanceUntilIdle()

    val replayed = viewModel.uiState.value
    replayed.game.phase shouldBe GamePhase.GAME_OVER
    replayed.game.players.map { it.type } shouldBe
      listOf(
        PlayerType.Bot(BotIntelligence.MONKEY),
        PlayerType.Bot(BotIntelligence.EXPERT),
      )
    replayed.game.players.all { it.isComplete } shouldBe true
  }

  @Test
  fun soloBotGameStartsAutomaticallyUnderEagerMainDispatcher() = runTest {
    val eagerDispatcher = UnconfinedTestDispatcher(testScheduler)
    Dispatchers.setMain(eagerDispatcher)
    try {
      val dieRng = Random(42)
      val persistence =
        FakeGamePersistence(
          PersistedData(
            session =
              GameSession(
                state = YahtzeeGameState(phase = GamePhase.SETUP),
                lastPlayers =
                  listOf(SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.BEGINNER))),
              ),
            settings = AppSettings(rollAnimationEnabled = false),
          ),
        )
      val viewModel =
        YahtzeeViewModel(
          persistence = persistence,
          botTurnTiming = FAST_BOT_TURN_TIMING,
          botRandom = Random(42),
          botDecisionRandom = Random(99),
          decisionDispatcher = eagerDispatcher,
          nextDie = { dieRng.nextInt(1, 7) },
        )
      viewModel.setBotExecutionActive(true)
      viewModel.startGameFromSetup()

      // Advance past the initial turn-start delay so the solo bot must roll on its own.
      advanceTimeBy(FAST_BOT_TURN_TIMING.turnStartDelayMs)
      runCurrent()
      viewModel.uiState.value.game.rollCount shouldBe 1

      advanceUntilIdle()
      viewModel.uiState.value.game.phase shouldBe GamePhase.GAME_OVER
      viewModel.uiState.value.game.players.single().isComplete shouldBe true
    } finally {
      Dispatchers.setMain(mainDispatcherRule.dispatcher)
    }
  }
}
