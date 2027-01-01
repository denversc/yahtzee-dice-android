package com.yahtzeedice.app.ui

import com.yahtzeedice.app.bot.BotIntent
import com.yahtzeedice.app.bot.BotStrategies
import com.yahtzeedice.app.bot.BotStrategy
import com.yahtzeedice.app.bot.BotStrategyResolver
import com.yahtzeedice.app.data.AppSettings
import com.yahtzeedice.app.data.BotSettings
import com.yahtzeedice.app.data.GameStateCodec
import com.yahtzeedice.app.data.PersistedData
import com.yahtzeedice.app.data.VibrationSettings
import com.yahtzeedice.app.engine.BotIntelligence
import com.yahtzeedice.app.engine.GamePhase
import com.yahtzeedice.app.engine.PlayerType
import com.yahtzeedice.app.engine.SetupPlayer
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeRules
import com.yahtzeedice.app.ui.bot.CuratedBotIntentFormatter
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import kotlin.random.Random
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class YahtzeeViewModelExpertBotTest {

  @get:Rule val mainDispatcherRule = MainDispatcherRule()

  @Test
  fun animatedExpertTurnPublishesCommentaryAndSuspenseDelaysOnYahtzeeChaseAndScore() = runTest {
    val timing = BotTurnTiming()
    // Open board (Expert vs Human):
    // Roll 1: [6, 6, 6, 6, 2] -> publishes ChaseYahtzee, holds 6-6-6-6 sequentially, waits
    //   afterHoldsBeforeRollDelayMs + HIGH (+400 ms) suspense, and preserves commentary while Roll
    //   2 tumbles.
    // Roll 2 (rerolling index 4): rolls 6 -> [6, 6, 6, 6, 6] -> publishes ScoreYahtzee, waits
    //   PEAK (+600 ms) suspense, then commits Yahtzee = 50 and clears commentary on handoff.
    val rolls = ArrayDeque(listOf(6, 6, 6, 6, 2, 6))
    val initialGame =
      YahtzeeRules.startNewGame(
        listOf(
          SetupPlayer("Expert 1", PlayerType.Bot(BotIntelligence.EXPERT)),
          SetupPlayer("Alice", PlayerType.Human),
        ),
      )
    val viewModel =
      createBotViewModel(
        game = initialGame,
        settings =
          AppSettings(
            rollAnimationEnabled = true,
            bots = BotSettings(commentaryEnabled = true),
          ),
        botTurnTiming = timing,
        botRandom = Random(101),
        botDecisionRandom = Random(102),
        decisionDispatcher = mainDispatcherRule.dispatcher,
        nextDie = { rolls.removeFirst() },
      )
    advanceUntilIdle()

    viewModel.setBotExecutionActive(true)
    advanceTimeBy(timing.turnStartDelayMs)
    runCurrent()
    viewModel.uiState.value.game.rollCount shouldBe 1
    viewModel.uiState.value.game.dice shouldBe listOf(6, 6, 6, 6, 2)
    viewModel.uiState.value.botStatusText shouldBe null

    // Roll 1 settles -> publishes ChaseYahtzee and holds indices 0..3 sequentially.
    viewModel.onRollAnimationSettled(1)
    advanceTimeBy(timing.postSettleDelayMs)
    runCurrent()
    val chasePhrase = requireNotNull(viewModel.uiState.value.botStatusText)
    (chasePhrase in CuratedBotIntentFormatter.phrasesFor(BotIntent.ChaseYahtzee)) shouldBe true
    viewModel.uiState.value.game.held shouldBe listOf(true, false, false, false, false)

    advanceTimeBy(timing.betweenHoldTogglesDelayMs)
    runCurrent()
    viewModel.uiState.value.game.held shouldBe listOf(true, true, false, false, false)
    viewModel.uiState.value.botStatusText shouldBe chasePhrase

    advanceTimeBy(timing.betweenHoldTogglesDelayMs)
    runCurrent()
    viewModel.uiState.value.game.held shouldBe listOf(true, true, true, false, false)
    viewModel.uiState.value.botStatusText shouldBe chasePhrase

    advanceTimeBy(timing.betweenHoldTogglesDelayMs)
    runCurrent()
    viewModel.uiState.value.game.held shouldBe listOf(true, true, true, true, false)
    viewModel.uiState.value.botStatusText shouldBe chasePhrase

    // Waits afterHoldsBeforeRollDelayMs + HIGH (+400 ms) suspense before firing Roll 2.
    advanceTimeBy(timing.afterHoldsBeforeRollDelayMs + timing.highSuspenseDelayMs - 1)
    runCurrent()
    viewModel.uiState.value.game.rollCount shouldBe 1
    viewModel.uiState.value.botStatusText shouldBe chasePhrase

    advanceTimeBy(1)
    runCurrent()
    viewModel.uiState.value.game.rollCount shouldBe 2
    viewModel.uiState.value.game.dice shouldBe listOf(6, 6, 6, 6, 6)
    viewModel.uiState.value.botStatusText shouldBe chasePhrase

    // Roll 2 settles -> publishes ScoreYahtzee, waits PEAK (+600 ms) suspense, then commits 50.
    viewModel.onRollAnimationSettled(2)
    advanceTimeBy(timing.postSettleDelayMs)
    runCurrent()
    val scorePhrase = requireNotNull(viewModel.uiState.value.botStatusText)
    (scorePhrase in CuratedBotIntentFormatter.phrasesFor(BotIntent.ScoreYahtzee)) shouldBe true
    viewModel.uiState.value.game.currentPlayerIndex shouldBe 0

    advanceTimeBy(timing.peakSuspenseDelayMs - 1)
    runCurrent()
    viewModel.uiState.value.game.currentPlayerIndex shouldBe 0
    viewModel.uiState.value.botStatusText shouldBe scorePhrase

    advanceTimeBy(1)
    runCurrent()
    viewModel.uiState.value.game.currentPlayerIndex shouldBe 1
    viewModel.uiState.value.game.players[0].scores[YahtzeeCategory.YAHTZEE] shouldBe 50
    viewModel.uiState.value.botStatusText shouldBe null
  }

  @Test
  fun instantModeExpertVsAdvancedCompletesAtomicallyOffMainAndPersistsNoExpertProfile() = runTest {
    val recordingDispatcher =
      RecordingCoroutineDispatcher(StandardTestDispatcher(mainDispatcherRule.dispatcher.scheduler))
    var allDecisionsRanOffMain = true
    var decisionCount = 0
    val checkingResolver = BotStrategyResolver { intelligence, profile ->
      val delegate = BotStrategies.resolve(intelligence, profile)
      BotStrategy { state, random ->
        if (!recordingDispatcher.isCurrentThreadDispatchedHere) {
          allDecisionsRanOffMain = false
        }
        decisionCount++
        delegate.decide(state, random)
      }
    }
    val persistence =
      FakeGamePersistence(
        PersistedData(
          settings =
            AppSettings(
              bots = BotSettings(animateTurns = false, commentaryEnabled = true),
              vibration = VibrationSettings(afterBotTurn = true),
            ),
        ),
      )
    val dieRng = Random(2026)
    val viewModel =
      YahtzeeViewModel(
        persistence = persistence,
        botRandom = Random(81),
        botDecisionRandom = Random(82),
        strategyResolver = checkingResolver,
        decisionDispatcher = recordingDispatcher,
        nextDie = { dieRng.nextInt(1, 7) },
      )
    advanceUntilIdle()
    viewModel.setBotExecutionActive(true)

    viewModel.setOrderRandomized(false)
    viewModel.removeSetupPlayer(0)
    viewModel.addSetupBot(BotIntelligence.EXPERT)
    viewModel.addSetupBot(BotIntelligence.ADVANCED)
    viewModel.startGameFromSetup()

    val startBlank = viewModel.uiState.value
    startBlank.game.phase shouldBe GamePhase.PLAYING
    startBlank.game.players.map { it.type } shouldBe
      listOf(
        PlayerType.Bot(BotIntelligence.EXPERT),
        PlayerType.Bot(BotIntelligence.ADVANCED),
      )
    startBlank.game.players.all { it.scores.isEmpty() } shouldBe true
    startBlank.instantBotVisualState shouldBe InstantBotVisualState.BLANK_BOARD
    startBlank.botStatusText shouldBe null

    runCurrent()

    val game1 = viewModel.uiState.value
    game1.game.phase shouldBe GamePhase.GAME_OVER
    game1.game.players.size shouldBe 2
    game1.game.players.all { it.isComplete } shouldBe true
    game1.game.players.all { it.scores.size == YahtzeeCategory.entries.size } shouldBe true
    game1.instantBotVisualState shouldBe InstantBotVisualState.NONE
    game1.lastScoredCells shouldBe emptyList()
    game1.scoreEventSequence shouldBe 0
    game1.botHandoffFeedbackSequence shouldBe 0
    game1.botStatusText shouldBe null
    recordingDispatcher.dispatchCount shouldBe 1
    allDecisionsRanOffMain shouldBe true
    (decisionCount > 0) shouldBe true

    // Only Advanced (seat 1) has a persisted BotProfile; Expert (seat 0) persists none.
    val game1Profiles = persistence.savedSessions.last().botProfiles
    game1Profiles.keys shouldBe setOf(1)

    // Play Again completes a second fresh game atomically and still persists no profile for Expert.
    val decisionCountBeforePlayAgain = decisionCount
    viewModel.playAgain()
    viewModel.uiState.value.instantBotVisualState shouldBe InstantBotVisualState.HOLD_PREVIOUS
    runCurrent()

    val game2 = viewModel.uiState.value
    game2.game.phase shouldBe GamePhase.GAME_OVER
    game2.game.players.all { it.isComplete } shouldBe true
    game2.game.players shouldNotBe game1.game.players
    game2.instantBotVisualState shouldBe InstantBotVisualState.NONE
    game2.botStatusText shouldBe null
    recordingDispatcher.dispatchCount shouldBe 2
    allDecisionsRanOffMain shouldBe true
    (decisionCount > decisionCountBeforePlayAgain) shouldBe true
    persistence.savedSessions.last().botProfiles.keys shouldBe setOf(1)
  }

  @Test
  fun expertSeatsPersistNoBotProfileAcrossSetupCodecReloadAndPlayAgain() = runTest {
    val persistence = FakeGamePersistence()
    val viewModel =
      YahtzeeViewModel(
        persistence = persistence,
        botTurnTiming = FAST_BOT_TURN_TIMING,
        botRandom = Random(303),
        decisionDispatcher = mainDispatcherRule.dispatcher,
      )
    advanceUntilIdle()

    viewModel.setOrderRandomized(false)
    // Seat 0: Human (default), Seat 1: Expert, Seat 2: Advanced, Seat 3: Expert.
    viewModel.addSetupBot(BotIntelligence.EXPERT)
    viewModel.addSetupBot(BotIntelligence.ADVANCED)
    viewModel.addSetupBot(BotIntelligence.EXPERT)
    viewModel.startGameFromSetup()
    advanceUntilIdle()

    val savedSession = persistence.savedSessions.last()
    savedSession.state.players.map { it.type } shouldBe
      listOf(
        PlayerType.Human,
        PlayerType.Bot(BotIntelligence.EXPERT),
        PlayerType.Bot(BotIntelligence.ADVANCED),
        PlayerType.Bot(BotIntelligence.EXPERT),
      )
    savedSession.botProfiles.keys shouldBe setOf(2)

    // Survives JSON session codec round-trip and cold ViewModel reload with no Expert profiles.
    val decoded = GameStateCodec.decodeSession(GameStateCodec.encodeSession(savedSession))
    decoded.botProfiles shouldBe savedSession.botProfiles
    decoded.botProfiles.containsKey(1) shouldBe false
    decoded.botProfiles.containsKey(3) shouldBe false

    val reloadedPersistence = FakeGamePersistence(PersistedData(session = decoded))
    val reloadedVm =
      YahtzeeViewModel(
        persistence = reloadedPersistence,
        botTurnTiming = FAST_BOT_TURN_TIMING,
        botRandom = Random(404),
        decisionDispatcher = mainDispatcherRule.dispatcher,
      )
    advanceUntilIdle()

    reloadedVm.playAgain()
    advanceUntilIdle()
    reloadedPersistence.savedSessions.last().botProfiles.keys shouldBe setOf(2)
  }
}
