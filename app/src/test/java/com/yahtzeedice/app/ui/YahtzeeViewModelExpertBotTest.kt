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
import com.yahtzeedice.app.engine.PlayerScorecard
import com.yahtzeedice.app.engine.PlayerType
import com.yahtzeedice.app.engine.SetupPlayer
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeGameState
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

  @Test
  fun animatedExpertSealWinPublishesPhraseWaitsPeakSuspenseAndRespectsCommentaryAndSnappySettings() =
    runTest {
      val timing = BotTurnTiming()
      // Round 13: Expert at 200 (only CHANCE open), Alice complete at 215.
      // Roll 1 [4, 4, 3, 3, 2] (Chance = 16 -> 216 > 215) -> Expert immediately locks SealWin
      // with PEAK (+600 ms) suspense.
      val chanceOnlyAt200 =
        mapOf(
          YahtzeeCategory.ONES to 3,
          YahtzeeCategory.TWOS to 6,
          YahtzeeCategory.THREES to 9,
          YahtzeeCategory.FOURS to 12,
          YahtzeeCategory.FIVES to 15,
          YahtzeeCategory.SIXES to 18,
          YahtzeeCategory.THREE_OF_A_KIND to 18,
          YahtzeeCategory.FOUR_OF_A_KIND to 19,
          YahtzeeCategory.FULL_HOUSE to 25,
          YahtzeeCategory.SMALL_STRAIGHT to 0,
          YahtzeeCategory.LARGE_STRAIGHT to 40,
          YahtzeeCategory.YAHTZEE to 0,
        )
      val aliceCompleteAt215 = chanceOnlyAt200 + (YahtzeeCategory.CHANCE to 15)
      val sealWinGame =
        YahtzeeGameState(
          phase = GamePhase.PLAYING,
          players =
            listOf(
              PlayerScorecard(
                name = "Expert 1",
                scores = chanceOnlyAt200,
                type = PlayerType.Bot(BotIntelligence.EXPERT),
                colorIndex = 0,
              ),
              PlayerScorecard(
                name = "Alice",
                scores = aliceCompleteAt215,
                type = PlayerType.Human,
                colorIndex = 1,
              ),
            ),
          currentPlayerIndex = 0,
          rollCount = 0,
        )

      // 1. rollAnimationEnabled = true, commentaryEnabled = true: publishes SealWin phrase and
      //    waits full PEAK (+600 ms) suspense before committing.
      val animRolls = ArrayDeque(listOf(4, 4, 3, 3, 2))
      val animVm =
        createBotViewModel(
          game = sealWinGame,
          settings =
            AppSettings(
              rollAnimationEnabled = true,
              bots = BotSettings(commentaryEnabled = true),
            ),
          botTurnTiming = timing,
          botRandom = Random(501),
          botDecisionRandom = Random(502),
          decisionDispatcher = mainDispatcherRule.dispatcher,
          nextDie = { animRolls.removeFirst() },
        )
      advanceUntilIdle()

      animVm.setBotExecutionActive(true)
      advanceTimeBy(timing.turnStartDelayMs)
      runCurrent()
      animVm.uiState.value.game.rollCount shouldBe 1
      animVm.uiState.value.game.dice shouldBe listOf(4, 4, 3, 3, 2)
      animVm.uiState.value.botStatusText shouldBe null

      animVm.onRollAnimationSettled(1)
      advanceTimeBy(timing.postSettleDelayMs)
      runCurrent()
      val sealPhrase = requireNotNull(animVm.uiState.value.botStatusText)
      (sealPhrase in CuratedBotIntentFormatter.phrasesFor(BotIntent.SealWin)) shouldBe true
      animVm.uiState.value.game.phase shouldBe GamePhase.PLAYING

      advanceTimeBy(timing.peakSuspenseDelayMs - 1)
      runCurrent()
      animVm.uiState.value.game.phase shouldBe GamePhase.PLAYING
      animVm.uiState.value.botStatusText shouldBe sealPhrase

      advanceTimeBy(1)
      runCurrent()
      animVm.uiState.value.game.phase shouldBe GamePhase.GAME_OVER
      animVm.uiState.value.game.players[0].scores[YahtzeeCategory.CHANCE] shouldBe 16
      animVm.uiState.value.game.players[0].grandTotal shouldBe 216
      animVm.uiState.value.botStatusText shouldBe null

      // 2. commentaryEnabled = false, rollAnimationEnabled = true: hides status text while
      //    preserving the full PEAK (+600 ms) suspense delay.
      val silentRolls = ArrayDeque(listOf(4, 4, 3, 3, 2))
      val silentVm =
        createBotViewModel(
          game = sealWinGame,
          settings =
            AppSettings(
              rollAnimationEnabled = true,
              bots = BotSettings(commentaryEnabled = false),
            ),
          botTurnTiming = timing,
          botRandom = Random(503),
          botDecisionRandom = Random(504),
          decisionDispatcher = mainDispatcherRule.dispatcher,
          nextDie = { silentRolls.removeFirst() },
        )
      advanceUntilIdle()

      silentVm.setBotExecutionActive(true)
      advanceTimeBy(timing.turnStartDelayMs)
      runCurrent()
      silentVm.onRollAnimationSettled(1)
      advanceTimeBy(timing.postSettleDelayMs)
      runCurrent()
      silentVm.uiState.value.botStatusText shouldBe null
      silentVm.uiState.value.game.phase shouldBe GamePhase.PLAYING

      advanceTimeBy(timing.peakSuspenseDelayMs - 1)
      runCurrent()
      silentVm.uiState.value.botStatusText shouldBe null
      silentVm.uiState.value.game.phase shouldBe GamePhase.PLAYING

      advanceTimeBy(1)
      runCurrent()
      silentVm.uiState.value.game.phase shouldBe GamePhase.GAME_OVER
      silentVm.uiState.value.game.players[0].scores[YahtzeeCategory.CHANCE] shouldBe 16
      silentVm.uiState.value.botStatusText shouldBe null

      // 3. rollAnimationEnabled = false, commentaryEnabled = true: drops PEAK suspense to 0 ms.
      val snappyRolls = ArrayDeque(listOf(4, 4, 3, 3, 2))
      val snappyVm =
        createBotViewModel(
          game = sealWinGame,
          settings =
            AppSettings(
              rollAnimationEnabled = false,
              bots = BotSettings(commentaryEnabled = true),
            ),
          botTurnTiming = timing,
          botRandom = Random(505),
          botDecisionRandom = Random(506),
          decisionDispatcher = mainDispatcherRule.dispatcher,
          nextDie = { snappyRolls.removeFirst() },
        )
      advanceUntilIdle()

      snappyVm.setBotExecutionActive(true)
      advanceTimeBy(timing.turnStartDelayMs + timing.postSnappedRollDelayMs - 1)
      runCurrent()
      snappyVm.uiState.value.game.phase shouldBe GamePhase.PLAYING

      // +1 ms hits postSnappedRollDelayMs and commits immediately with 0 ms PEAK suspense!
      advanceTimeBy(1)
      runCurrent()
      snappyVm.uiState.value.game.phase shouldBe GamePhase.GAME_OVER
      snappyVm.uiState.value.game.players[0].scores[YahtzeeCategory.CHANCE] shouldBe 16
      snappyVm.uiState.value.botStatusText shouldBe null
    }

  @Test
  fun animatedExpertBreakFullHousePublishesPhraseWaitsHighSuspenseAndRespectsSettings() = runTest {
    val timing = BotTurnTiming()

    // Expert at 172 (upperSubtotal = 42, only FULL_HOUSE and SIXES open) vs Alice at 200 (only
    // CHANCE open). Roll 1 [6, 6, 6, 2, 2] -> real ExpertBotStrategy breaks Full House (25) and
    // holds [6, 6, 6] with BreakFullHouse(6) + HIGH (+400 ms) suspense to chase Sixes + +35 bonus.
    val fhAndSixesOpenAt172 =
      mapOf(
        YahtzeeCategory.ONES to 2,
        YahtzeeCategory.TWOS to 6,
        YahtzeeCategory.THREES to 9,
        YahtzeeCategory.FOURS to 10,
        YahtzeeCategory.FIVES to 15,
        YahtzeeCategory.THREE_OF_A_KIND to 20,
        YahtzeeCategory.FOUR_OF_A_KIND to 20,
        YahtzeeCategory.SMALL_STRAIGHT to 30,
        YahtzeeCategory.LARGE_STRAIGHT to 40,
        YahtzeeCategory.YAHTZEE to 0,
        YahtzeeCategory.CHANCE to 20,
      )
    val aliceChanceOnlyAt200 =
      mapOf(
        YahtzeeCategory.ONES to 3,
        YahtzeeCategory.TWOS to 6,
        YahtzeeCategory.THREES to 9,
        YahtzeeCategory.FOURS to 12,
        YahtzeeCategory.FIVES to 15,
        YahtzeeCategory.SIXES to 18,
        YahtzeeCategory.THREE_OF_A_KIND to 18,
        YahtzeeCategory.FOUR_OF_A_KIND to 19,
        YahtzeeCategory.FULL_HOUSE to 25,
        YahtzeeCategory.SMALL_STRAIGHT to 0,
        YahtzeeCategory.LARGE_STRAIGHT to 40,
        YahtzeeCategory.YAHTZEE to 0,
      )
    val breakFhGame =
      YahtzeeGameState(
        phase = GamePhase.PLAYING,
        players =
          listOf(
            PlayerScorecard(
              name = "Expert 1",
              scores = fhAndSixesOpenAt172,
              type = PlayerType.Bot(BotIntelligence.EXPERT),
              colorIndex = 0,
            ),
            PlayerScorecard(
              name = "Alice",
              scores = aliceChanceOnlyAt200,
              type = PlayerType.Human,
              colorIndex = 1,
            ),
          ),
        currentPlayerIndex = 0,
        rollCount = 0,
      )

    // 1. Animated + commentaryEnabled = true: BreakFullHouse(6) phrase + HIGH (+400 ms).
    val fhAnimRolls = ArrayDeque(listOf(6, 6, 6, 2, 2, 6, 5))
    val fhAnimVm =
      createBotViewModel(
        game = breakFhGame,
        settings =
          AppSettings(
            rollAnimationEnabled = true,
            bots = BotSettings(commentaryEnabled = true),
          ),
        botTurnTiming = timing,
        botRandom = Random(601),
        botDecisionRandom = Random(602),
        decisionDispatcher = mainDispatcherRule.dispatcher,
        nextDie = { fhAnimRolls.removeFirst() },
      )
    advanceUntilIdle()

    fhAnimVm.setBotExecutionActive(true)
    advanceTimeBy(timing.turnStartDelayMs)
    runCurrent()
    fhAnimVm.uiState.value.game.rollCount shouldBe 1
    fhAnimVm.uiState.value.game.dice shouldBe listOf(6, 6, 6, 2, 2)

    fhAnimVm.onRollAnimationSettled(1)
    advanceTimeBy(timing.postSettleDelayMs)
    runCurrent()
    val breakFhPhrase = requireNotNull(fhAnimVm.uiState.value.botStatusText)
    (breakFhPhrase in CuratedBotIntentFormatter.phrasesFor(BotIntent.BreakFullHouse(6))) shouldBe
      true
    fhAnimVm.uiState.value.game.held shouldBe listOf(true, false, false, false, false)

    advanceTimeBy(timing.betweenHoldTogglesDelayMs * 2)
    runCurrent()
    fhAnimVm.uiState.value.game.held shouldBe listOf(true, true, true, false, false)

    advanceTimeBy(timing.afterHoldsBeforeRollDelayMs + timing.highSuspenseDelayMs - 1)
    runCurrent()
    fhAnimVm.uiState.value.game.rollCount shouldBe 1
    fhAnimVm.uiState.value.botStatusText shouldBe breakFhPhrase

    advanceTimeBy(1)
    runCurrent()
    fhAnimVm.uiState.value.game.rollCount shouldBe 2
    fhAnimVm.uiState.value.game.dice shouldBe listOf(6, 6, 6, 6, 5)
    fhAnimVm.uiState.value.botStatusText shouldBe breakFhPhrase
    fhAnimVm.setBotExecutionActive(false)

    // 2. Animated + commentaryEnabled = false: status hidden while HIGH (+400 ms) still waited.
    val fhSilentRolls = ArrayDeque(listOf(6, 6, 6, 2, 2, 6, 5))
    val fhSilentVm =
      createBotViewModel(
        game = breakFhGame,
        settings =
          AppSettings(
            rollAnimationEnabled = true,
            bots = BotSettings(commentaryEnabled = false),
          ),
        botTurnTiming = timing,
        botRandom = Random(603),
        botDecisionRandom = Random(604),
        decisionDispatcher = mainDispatcherRule.dispatcher,
        nextDie = { fhSilentRolls.removeFirst() },
      )
    advanceUntilIdle()

    fhSilentVm.setBotExecutionActive(true)
    advanceTimeBy(timing.turnStartDelayMs)
    runCurrent()
    fhSilentVm.onRollAnimationSettled(1)
    advanceTimeBy(
      timing.postSettleDelayMs +
        timing.betweenHoldTogglesDelayMs * 2 +
        timing.afterHoldsBeforeRollDelayMs +
        timing.highSuspenseDelayMs - 1,
    )
    runCurrent()
    fhSilentVm.uiState.value.game.rollCount shouldBe 1
    fhSilentVm.uiState.value.game.held shouldBe listOf(true, true, true, false, false)
    fhSilentVm.uiState.value.botStatusText shouldBe null

    advanceTimeBy(1)
    runCurrent()
    fhSilentVm.uiState.value.game.rollCount shouldBe 2
    fhSilentVm.uiState.value.botStatusText shouldBe null
    fhSilentVm.setBotExecutionActive(false)

    // 3. rollAnimationEnabled = false: publishes BreakFullHouse(6) but waits 0 ms HIGH suspense.
    val fhSnappyRolls = ArrayDeque(listOf(6, 6, 6, 2, 2, 6, 5))
    val fhSnappyVm =
      createBotViewModel(
        game = breakFhGame,
        settings =
          AppSettings(
            rollAnimationEnabled = false,
            bots = BotSettings(commentaryEnabled = true),
          ),
        botTurnTiming = timing,
        botRandom = Random(605),
        botDecisionRandom = Random(606),
        decisionDispatcher = mainDispatcherRule.dispatcher,
        nextDie = { fhSnappyRolls.removeFirst() },
      )
    advanceUntilIdle()

    fhSnappyVm.setBotExecutionActive(true)
    advanceTimeBy(
      timing.turnStartDelayMs +
        timing.postSnappedRollDelayMs +
        timing.betweenHoldTogglesDelayMs * 2 +
        timing.afterHoldsBeforeRollDelayMs - 1,
    )
    runCurrent()
    val snappyFhPhrase = requireNotNull(fhSnappyVm.uiState.value.botStatusText)
    (snappyFhPhrase in CuratedBotIntentFormatter.phrasesFor(BotIntent.BreakFullHouse(6))) shouldBe
      true
    fhSnappyVm.uiState.value.game.rollCount shouldBe 1

    advanceTimeBy(1)
    runCurrent()
    fhSnappyVm.uiState.value.game.rollCount shouldBe 2
    fhSnappyVm.uiState.value.botStatusText shouldBe snappyFhPhrase
    fhSnappyVm.setBotExecutionActive(false)
  }

  @Test
  fun animatedExpertBreakSmallStraightPublishesPhraseWaitsHighSuspenseAndSkipsWhenSnappy() =
    runTest {
      val timing = BotTurnTiming()
      // Only SMALL_STRAIGHT and SIXES open, upperSubtotal = 45 (needs 3 sixes = 18 for +35 bonus,
      // worth 53 pts vs Small Straight 30). Roll 1 [3, 4, 5, 6, 6] -> real ExpertBotStrategy breaks
      // the made Small Straight and holds [6, 6] with BreakSmallStraight + HIGH (+400 ms) suspense!
      val smallStraightAndSixesAt45 =
        mapOf(
          YahtzeeCategory.ONES to 3,
          YahtzeeCategory.TWOS to 6,
          YahtzeeCategory.THREES to 9,
          YahtzeeCategory.FOURS to 12,
          YahtzeeCategory.FIVES to 15,
          YahtzeeCategory.THREE_OF_A_KIND to 20,
          YahtzeeCategory.FOUR_OF_A_KIND to 20,
          YahtzeeCategory.FULL_HOUSE to 25,
          YahtzeeCategory.LARGE_STRAIGHT to 40,
          YahtzeeCategory.YAHTZEE to 0,
          YahtzeeCategory.CHANCE to 20,
        )
      val breakSmallStraightGame =
        YahtzeeGameState(
          phase = GamePhase.PLAYING,
          players =
            listOf(
              PlayerScorecard(
                name = "Expert 1",
                scores = smallStraightAndSixesAt45,
                type = PlayerType.Bot(BotIntelligence.EXPERT),
                colorIndex = 0,
              ),
            ),
          currentPlayerIndex = 0,
          rollCount = 0,
        )

      // 1. Animated + commentaryEnabled = true: BreakSmallStraight phrase + HIGH (+400 ms).
      val ssRolls = ArrayDeque(listOf(3, 4, 5, 6, 6, 6, 2, 1))
      val ssVm =
        createBotViewModel(
          game = breakSmallStraightGame,
          settings =
            AppSettings(
              rollAnimationEnabled = true,
              bots = BotSettings(commentaryEnabled = true),
            ),
          botTurnTiming = timing,
          botRandom = Random(607),
          botDecisionRandom = Random(608),
          decisionDispatcher = mainDispatcherRule.dispatcher,
          nextDie = { ssRolls.removeFirst() },
        )
      advanceUntilIdle()

      ssVm.setBotExecutionActive(true)
      advanceTimeBy(timing.turnStartDelayMs)
      runCurrent()
      ssVm.uiState.value.game.rollCount shouldBe 1
      ssVm.uiState.value.game.dice shouldBe listOf(3, 4, 5, 6, 6)

      ssVm.onRollAnimationSettled(1)
      advanceTimeBy(timing.postSettleDelayMs)
      runCurrent()
      val breakSsPhrase = requireNotNull(ssVm.uiState.value.botStatusText)
      (breakSsPhrase in CuratedBotIntentFormatter.phrasesFor(BotIntent.BreakSmallStraight)) shouldBe
        true
      ssVm.uiState.value.game.held shouldBe listOf(false, false, false, true, false)

      advanceTimeBy(timing.betweenHoldTogglesDelayMs)
      runCurrent()
      ssVm.uiState.value.game.held shouldBe listOf(false, false, false, true, true)

      advanceTimeBy(timing.afterHoldsBeforeRollDelayMs + timing.highSuspenseDelayMs - 1)
      runCurrent()
      ssVm.uiState.value.game.rollCount shouldBe 1
      ssVm.uiState.value.botStatusText shouldBe breakSsPhrase

      advanceTimeBy(1)
      runCurrent()
      ssVm.uiState.value.game.rollCount shouldBe 2
      ssVm.uiState.value.game.dice shouldBe listOf(6, 2, 1, 6, 6)
      ssVm.uiState.value.botStatusText shouldBe breakSsPhrase
      ssVm.setBotExecutionActive(false)

      // 2. rollAnimationEnabled = false: drops HIGH suspense delay to 0 ms.
      val ssSnappyRolls = ArrayDeque(listOf(3, 4, 5, 6, 6, 6, 2, 1))
      val ssSnappyVm =
        createBotViewModel(
          game = breakSmallStraightGame,
          settings =
            AppSettings(
              rollAnimationEnabled = false,
              bots = BotSettings(commentaryEnabled = true),
            ),
          botTurnTiming = timing,
          botRandom = Random(609),
          botDecisionRandom = Random(610),
          decisionDispatcher = mainDispatcherRule.dispatcher,
          nextDie = { ssSnappyRolls.removeFirst() },
        )
      advanceUntilIdle()

      ssSnappyVm.setBotExecutionActive(true)
      advanceTimeBy(
        timing.turnStartDelayMs +
          timing.postSnappedRollDelayMs +
          timing.betweenHoldTogglesDelayMs +
          timing.afterHoldsBeforeRollDelayMs - 1,
      )
      runCurrent()
      val snappySsPhrase = requireNotNull(ssSnappyVm.uiState.value.botStatusText)
      (snappySsPhrase in
        CuratedBotIntentFormatter.phrasesFor(BotIntent.BreakSmallStraight)) shouldBe true
      ssSnappyVm.uiState.value.game.rollCount shouldBe 1

      advanceTimeBy(1)
      runCurrent()
      ssSnappyVm.uiState.value.game.rollCount shouldBe 2
      ssSnappyVm.uiState.value.botStatusText shouldBe snappySsPhrase
      ssSnappyVm.setBotExecutionActive(false)
    }

  @Test
  fun animatedExpertQuietFinishOnSettledRound13LossEmitsNoCommentaryAndZeroSuspenseDelay() =
    runTest {
      val timing = BotTurnTiming()
      // Round 13 mathematically settled loss: Expert at 200 with only YAHTZEE open (max 250),
      // Alice complete at 290. Scoring 0 in YAHTZEE emits QuietFinish (ROUTINE, intent = null):
      // no commentary and 0 ms suspense delay (unlike active ScratchZero(YAHTZEE) HIGH +400 ms).
      val yahtzeeOnlyAt200 =
        mapOf(
          YahtzeeCategory.ONES to 3,
          YahtzeeCategory.TWOS to 6,
          YahtzeeCategory.THREES to 9,
          YahtzeeCategory.FOURS to 12,
          YahtzeeCategory.FIVES to 15,
          YahtzeeCategory.SIXES to 18,
          YahtzeeCategory.THREE_OF_A_KIND to 18,
          YahtzeeCategory.FOUR_OF_A_KIND to 19,
          YahtzeeCategory.FULL_HOUSE to 25,
          YahtzeeCategory.SMALL_STRAIGHT to 0,
          YahtzeeCategory.LARGE_STRAIGHT to 40,
          YahtzeeCategory.CHANCE to 0,
        )
      val aliceCompleteAt290 =
        mapOf(
          YahtzeeCategory.ONES to 4,
          YahtzeeCategory.TWOS to 8,
          YahtzeeCategory.THREES to 12,
          YahtzeeCategory.FOURS to 16,
          YahtzeeCategory.FIVES to 20,
          YahtzeeCategory.SIXES to 24,
          YahtzeeCategory.THREE_OF_A_KIND to 25,
          YahtzeeCategory.FOUR_OF_A_KIND to 26,
          YahtzeeCategory.FULL_HOUSE to 25,
          YahtzeeCategory.SMALL_STRAIGHT to 30,
          YahtzeeCategory.LARGE_STRAIGHT to 40,
          YahtzeeCategory.YAHTZEE to 0,
          YahtzeeCategory.CHANCE to 25,
        )
      val settledLossGame =
        YahtzeeGameState(
          phase = GamePhase.PLAYING,
          players =
            listOf(
              PlayerScorecard(
                name = "Expert 1",
                scores = yahtzeeOnlyAt200,
                type = PlayerType.Bot(BotIntelligence.EXPERT),
                colorIndex = 0,
              ),
              PlayerScorecard(
                name = "Alice",
                scores = aliceCompleteAt290,
                type = PlayerType.Human,
                colorIndex = 1,
              ),
            ),
          currentPlayerIndex = 0,
          rollCount = 0,
        )
      settledLossGame.players[0].grandTotal shouldBe 200
      settledLossGame.players[1].grandTotal shouldBe 290

      val rolls = ArrayDeque(listOf(1, 2, 3, 4, 6))
      val viewModel =
        createBotViewModel(
          game = settledLossGame,
          settings =
            AppSettings(
              rollAnimationEnabled = true,
              bots = BotSettings(commentaryEnabled = true),
            ),
          botTurnTiming = timing,
          botRandom = Random(701),
          botDecisionRandom = Random(702),
          decisionDispatcher = mainDispatcherRule.dispatcher,
          nextDie = { rolls.removeFirst() },
        )
      advanceUntilIdle()

      viewModel.setBotExecutionActive(true)
      advanceTimeBy(timing.turnStartDelayMs)
      runCurrent()
      viewModel.uiState.value.game.rollCount shouldBe 1
      viewModel.uiState.value.game.dice shouldBe listOf(1, 2, 3, 4, 6)
      viewModel.uiState.value.botStatusText shouldBe null

      viewModel.onRollAnimationSettled(1)
      advanceTimeBy(timing.postSettleDelayMs - 1)
      runCurrent()
      viewModel.uiState.value.game.phase shouldBe GamePhase.PLAYING
      viewModel.uiState.value.botStatusText shouldBe null

      // +1 ms reaches postSettleDelayMs and commits immediately with 0 ms suspense delay and no
      // commentary (botStatusText stays null throughout).
      advanceTimeBy(1)
      runCurrent()
      viewModel.uiState.value.game.phase shouldBe GamePhase.GAME_OVER
      viewModel.uiState.value.game.players[0].scores[YahtzeeCategory.YAHTZEE] shouldBe 0
      viewModel.uiState.value.botStatusText shouldBe null

      // Also verify Roll 3 settled loss on LARGE_STRAIGHT = 0 emits no commentary and 0 ms delay.
      val largeStraightOnlyAt200 =
        (yahtzeeOnlyAt200 - YahtzeeCategory.LARGE_STRAIGHT) +
          (YahtzeeCategory.YAHTZEE to 0) +
          (YahtzeeCategory.SMALL_STRAIGHT to 30) +
          (YahtzeeCategory.CHANCE to 10)
      val roll3SettledLoss =
        YahtzeeGameState(
          phase = GamePhase.PLAYING,
          players =
            listOf(
              PlayerScorecard(
                name = "Expert 1",
                scores = largeStraightOnlyAt200,
                type = PlayerType.Bot(BotIntelligence.EXPERT),
                colorIndex = 0,
              ),
              PlayerScorecard(
                name = "Alice",
                scores = aliceCompleteAt290,
                type = PlayerType.Human,
                colorIndex = 1,
              ),
            ),
          currentPlayerIndex = 0,
          dice = listOf(1, 1, 3, 4, 6),
          rollCount = 3,
          rollSequence = 3,
        )
      roll3SettledLoss.players[0].grandTotal shouldBe 200

      val roll3Vm =
        createBotViewModel(
          game = roll3SettledLoss,
          settings =
            AppSettings(
              rollAnimationEnabled = true,
              bots = BotSettings(commentaryEnabled = true),
            ),
          botTurnTiming = timing,
          botRandom = Random(703),
          botDecisionRandom = Random(704),
          decisionDispatcher = mainDispatcherRule.dispatcher,
        )
      advanceUntilIdle()

      roll3Vm.setBotExecutionActive(true)
      runCurrent()
      roll3Vm.onRollAnimationSettled(3)
      advanceTimeBy(timing.postSettleDelayMs - 1)
      runCurrent()
      roll3Vm.uiState.value.game.phase shouldBe GamePhase.PLAYING
      roll3Vm.uiState.value.botStatusText shouldBe null

      advanceTimeBy(1)
      runCurrent()
      roll3Vm.uiState.value.game.phase shouldBe GamePhase.GAME_OVER
      roll3Vm.uiState.value.game.players[0].scores[YahtzeeCategory.LARGE_STRAIGHT] shouldBe 0
      roll3Vm.uiState.value.botStatusText shouldBe null
    }
}
