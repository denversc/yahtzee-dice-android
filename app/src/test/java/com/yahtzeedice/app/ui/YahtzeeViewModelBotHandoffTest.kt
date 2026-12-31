package com.yahtzeedice.app.ui

import com.yahtzeedice.app.bot.BeginnerPersonality
import com.yahtzeedice.app.bot.BotIntent
import com.yahtzeedice.app.bot.BotProfile
import com.yahtzeedice.app.data.AppSettings
import com.yahtzeedice.app.data.BotSettings
import com.yahtzeedice.app.data.GameSession
import com.yahtzeedice.app.data.LastScoredCell
import com.yahtzeedice.app.data.PersistedData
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
import kotlin.random.Random
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class YahtzeeViewModelBotHandoffTest {

  @get:Rule val mainDispatcherRule = MainDispatcherRule()

  @Test
  fun lastScoredCellsAccumulateAcrossBotTurnsAndClearOnlyOnHumanRoll() = runTest {
    val timing = BotTurnTiming()
    val game =
      YahtzeeRules.startNewGame(
        listOf(
          SetupPlayer("Alice", PlayerType.Human),
          SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.MONKEY)),
          SetupPlayer("Bot 2", PlayerType.Bot(BotIntelligence.BEGINNER)),
        ),
      )
    val viewModel =
      createBotViewModel(
        game = game,
        settings = AppSettings(rollAnimationEnabled = false),
        botTurnTiming = timing,
        decisionDispatcher = mainDispatcherRule.dispatcher,
        strategyResolver = scriptedResolver(scoreFirstOpenStrategy()),
        nextDie = { 6 },
      )
    advanceUntilIdle()
    viewModel.setBotExecutionActive(true)

    // Alice rolls and scores SIXES -> no bot handoff vibration.
    viewModel.roll()
    viewModel.scoreCategory(YahtzeeCategory.SIXES)
    runCurrent()
    val aliceCell = LastScoredCell(playerIndex = 0, category = YahtzeeCategory.SIXES)
    viewModel.uiState.value.lastScoredCells shouldBe listOf(aliceCell)
    viewModel.uiState.value.botHandoffFeedbackSequence shouldBe 0

    // Bot 1 rolls -> Alice's pill stays visible.
    advanceTimeBy(timing.turnStartDelayMs)
    runCurrent()
    viewModel.uiState.value.game.currentPlayerIndex shouldBe 1
    viewModel.uiState.value.game.rollCount shouldBe 1
    viewModel.uiState.value.lastScoredCells shouldBe listOf(aliceCell)

    // Bot 1 scores -> hands off to Bot 2 (no vibration), accumulates pills, preserves dice.
    advanceTimeBy(timing.postSnappedRollDelayMs)
    runCurrent()
    viewModel.uiState.value.game.currentPlayerIndex shouldBe 2
    viewModel.uiState.value.game.showDiceBeforeRoll shouldBe true
    viewModel.uiState.value.lastScoredCells.map { it.playerIndex } shouldBe listOf(0, 1)
    viewModel.uiState.value.botHandoffFeedbackSequence shouldBe 0

    // Bot 2 waits the longer bot-to-bot TurnBeat (850 ms) before rolling Roll 1.
    advanceTimeBy(timing.turnStartDelayMs)
    runCurrent()
    viewModel.uiState.value.game.currentPlayerIndex shouldBe 2
    viewModel.uiState.value.game.rollCount shouldBe 0

    // Bot 2 rolls -> Alice + Bot 1 pills STILL visible.
    advanceTimeBy(timing.botToBotTurnStartDelayMs - timing.turnStartDelayMs)
    runCurrent()
    viewModel.uiState.value.game.currentPlayerIndex shouldBe 2
    viewModel.uiState.value.game.rollCount shouldBe 1
    viewModel.uiState.value.lastScoredCells.map { it.playerIndex } shouldBe listOf(0, 1)

    // Bot 2 scores -> hands off to Alice (triggers botHandoffFeedbackSequence), clears Alice's
    // stale pill from the previous round while keeping both bots' pills visible.
    advanceTimeBy(timing.postSnappedRollDelayMs)
    runCurrent()
    viewModel.uiState.value.game.currentPlayerIndex shouldBe 0
    viewModel.uiState.value.game.showDiceBeforeRoll shouldBe true
    viewModel.uiState.value.game.dice shouldBe listOf(6, 6, 6, 6, 6)
    viewModel.uiState.value.lastScoredCells.map { it.playerIndex } shouldBe listOf(1, 2)
    viewModel.uiState.value.botHandoffFeedbackSequence shouldBe 1

    // Alice rolls -> clears ALL accumulated bot pills and clears showDiceBeforeRoll.
    viewModel.roll()
    runCurrent()
    viewModel.uiState.value.lastScoredCells shouldBe emptyList()
    viewModel.uiState.value.game.showDiceBeforeRoll shouldBe false
  }

  @Test
  fun humanVsBotClearsHumansOldPillWhenHumansTurnBegins() = runTest {
    val timing = BotTurnTiming()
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
        settings = AppSettings(rollAnimationEnabled = false),
        botTurnTiming = timing,
        decisionDispatcher = mainDispatcherRule.dispatcher,
        strategyResolver = scriptedResolver(scoreFirstOpenStrategy()),
        nextDie = { 6 },
      )
    advanceUntilIdle()
    viewModel.setBotExecutionActive(true)

    // Alice rolls and scores SIXES -> Alice's pill stays visible during Bot 1's turn.
    viewModel.roll()
    viewModel.scoreCategory(YahtzeeCategory.SIXES)
    runCurrent()
    val aliceCell = LastScoredCell(playerIndex = 0, category = YahtzeeCategory.SIXES)
    viewModel.uiState.value.lastScoredCells shouldBe listOf(aliceCell)

    advanceTimeBy(timing.turnStartDelayMs)
    runCurrent()
    viewModel.uiState.value.game.currentPlayerIndex shouldBe 1
    viewModel.uiState.value.lastScoredCells shouldBe listOf(aliceCell)

    // Bot 1 scores -> hands off to Alice; Alice's stale pill clears so only Bot 1's pill remains.
    advanceTimeBy(timing.postSnappedRollDelayMs)
    runCurrent()
    viewModel.uiState.value.game.currentPlayerIndex shouldBe 0
    viewModel.uiState.value.lastScoredCells.map { it.playerIndex } shouldBe listOf(1)

    // Alice rolls -> clears Bot 1's pill.
    viewModel.roll()
    runCurrent()
    viewModel.uiState.value.lastScoredCells shouldBe emptyList()
  }

  @Test
  fun mixedHumansAndBotKeepsOtherHumansPillWhenHandingOffToNextHuman() = runTest {
    val timing = BotTurnTiming()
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
        settings = AppSettings(rollAnimationEnabled = false),
        botTurnTiming = timing,
        decisionDispatcher = mainDispatcherRule.dispatcher,
        strategyResolver = scriptedResolver(scoreFirstOpenStrategy()),
        nextDie = { 6 },
      )
    advanceUntilIdle()
    viewModel.setBotExecutionActive(true)

    // Alice scores SIXES -> hands off to Bot 1.
    viewModel.roll()
    viewModel.scoreCategory(YahtzeeCategory.SIXES)
    runCurrent()

    // Bot 1 rolls and scores -> hands off to Bob; both Alice's and Bot 1's pills stay visible
    // for Bob because neither belongs to Bob.
    advanceTimeBy(timing.turnStartDelayMs + timing.postSnappedRollDelayMs)
    runCurrent()
    viewModel.uiState.value.game.currentPlayerIndex shouldBe 2
    viewModel.uiState.value.lastScoredCells.map { it.playerIndex } shouldBe listOf(0, 1)

    // Bob rolls -> clears both pills.
    viewModel.roll()
    runCurrent()
    viewModel.uiState.value.lastScoredCells shouldBe emptyList()
  }

  @Test
  fun soloHumanKeepsOwnJustScoredPillUntilNextRoll() = runTest {
    val game = YahtzeeRules.startNewGame(listOf(SetupPlayer("Solo", PlayerType.Human)))
    val viewModel =
      YahtzeeViewModel(FakeGamePersistence(PersistedData(session = GameSession(state = game))))
    advanceUntilIdle()

    viewModel.roll()
    viewModel.scoreCategory(YahtzeeCategory.CHANCE)
    advanceUntilIdle()

    viewModel.uiState.value.game.currentPlayerIndex shouldBe 0
    viewModel.uiState.value.lastScoredCells shouldBe
      listOf(LastScoredCell(playerIndex = 0, category = YahtzeeCategory.CHANCE))

    viewModel.roll()
    advanceUntilIdle()
    viewModel.uiState.value.lastScoredCells shouldBe emptyList()
  }

  @Test
  fun allBotGameReplacesEachBotsPreviousPillPerRound() = runTest {
    val timing = BotTurnTiming()
    val game =
      YahtzeeRules.startNewGame(
        listOf(
          SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.MONKEY)),
          SetupPlayer("Bot 2", PlayerType.Bot(BotIntelligence.EXPERT)),
        ),
      )
    val viewModel =
      createBotViewModel(
        game = game,
        settings = AppSettings(rollAnimationEnabled = false),
        botTurnTiming = timing,
        decisionDispatcher = mainDispatcherRule.dispatcher,
        strategyResolver = scriptedResolver(scoreFirstOpenStrategy()),
        nextDie = { 3 },
      )
    advanceUntilIdle()
    viewModel.setBotExecutionActive(true)

    val firstBotTurnMs = timing.turnStartDelayMs + timing.postSnappedRollDelayMs
    val consecutiveBotTurnMs = timing.botToBotTurnStartDelayMs + timing.postSnappedRollDelayMs

    // Round 1, Bot 1 scores -> [Bot 1].
    advanceTimeBy(firstBotTurnMs)
    runCurrent()
    val bot1Round1 = viewModel.uiState.value.lastScoredCells.single()
    bot1Round1.playerIndex shouldBe 0

    // Round 1, Bot 2 scores -> [Bot 1, Bot 2].
    advanceTimeBy(consecutiveBotTurnMs)
    runCurrent()
    val afterRound1 = viewModel.uiState.value.lastScoredCells
    afterRound1.map { it.playerIndex } shouldBe listOf(0, 1)
    val bot2Round1 = afterRound1[1]

    // Round 2, Bot 1 scores -> replaces Bot 1's old pill -> [Bot 2 (R1), Bot 1 (R2)].
    advanceTimeBy(consecutiveBotTurnMs)
    runCurrent()
    val afterBot1Round2 = viewModel.uiState.value.lastScoredCells
    afterBot1Round2.size shouldBe 2
    afterBot1Round2[0] shouldBe bot2Round1
    afterBot1Round2[1].playerIndex shouldBe 0
    (afterBot1Round2[1].category != bot1Round1.category) shouldBe true
    viewModel.uiState.value.botHandoffFeedbackSequence shouldBe 0
  }

  @Test
  fun botFinalTurnEndingGameWithHumanTriggersHandoffVibration() = runTest {
    val timing = BotTurnTiming()
    val allScores = YahtzeeCategory.entries.associateWith { 10 }
    val almostComplete = allScores - YahtzeeCategory.CHANCE
    val state =
      YahtzeeGameState(
        phase = GamePhase.PLAYING,
        players =
          listOf(
            PlayerScorecard(name = "Alice", scores = allScores, type = PlayerType.Human),
            PlayerScorecard(
              name = "Bot 1",
              scores = almostComplete,
              type = PlayerType.Bot(BotIntelligence.MONKEY),
            ),
          ),
        currentPlayerIndex = 1,
        rollCount = 0,
      )
    val viewModel =
      createBotViewModel(
        game = state,
        settings = AppSettings(rollAnimationEnabled = false),
        botTurnTiming = timing,
        decisionDispatcher = mainDispatcherRule.dispatcher,
        strategyResolver = scriptedResolver(scoreFirstOpenStrategy()),
        nextDie = { 5 },
      )
    advanceUntilIdle()
    viewModel.uiState.value.botHandoffFeedbackSequence shouldBe 0

    viewModel.setBotExecutionActive(true)
    advanceTimeBy(timing.turnStartDelayMs + timing.postSnappedRollDelayMs)
    runCurrent()

    viewModel.uiState.value.game.phase shouldBe GamePhase.GAME_OVER
    viewModel.uiState.value.botHandoffFeedbackSequence shouldBe 1
  }

  @Test
  fun beginnerTelegraphReusesSamePhraseWhenIntentPersistsAcrossRollsAndUpdatesOnChange() = runTest {
    val timing = BotTurnTiming()
    // Roll 1: [6, 6, 6, 6, 2] -> ChaseYahtzee phrase #1, persists during Roll 2 tumble.
    // Roll 2: [6, 6, 6, 6, 1] -> still ChaseYahtzee -> reuses exact same phrase #1.
    // Roll 3: [6, 6, 6, 6, 6] -> intent changes to ScoreYahtzee during PEAK pause, then clears.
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
        settings =
          AppSettings(
            rollAnimationEnabled = true,
            bots = BotSettings(commentaryEnabled = true),
          ),
        botTurnTiming = timing,
        botRandom = Random(42),
        decisionDispatcher = mainDispatcherRule.dispatcher,
        nextDie = { rolls.removeFirst() },
      )
    advanceUntilIdle()

    viewModel.setBotExecutionActive(true)
    advanceTimeBy(timing.turnStartDelayMs)
    runCurrent()
    viewModel.uiState.value.botStatusText shouldBe null

    // Roll 1 settles -> ChaseYahtzee phrase published before holds begin.
    viewModel.onRollAnimationSettled(1)
    advanceTimeBy(timing.postSettleDelayMs)
    runCurrent()
    val roll1Phrase = requireNotNull(viewModel.uiState.value.botStatusText)
    (roll1Phrase in CuratedBotIntentFormatter.phrasesFor(BotIntent.ChaseYahtzee)) shouldBe true

    // Roll 2 fires and is tumbling -> KeepDuringRoll preserves roll1Phrase.
    advanceTimeBy(
      timing.betweenHoldTogglesDelayMs * 3 +
        timing.afterHoldsBeforeRollDelayMs +
        timing.highSuspenseDelayMs,
    )
    runCurrent()
    viewModel.uiState.value.game.rollCount shouldBe 2
    viewModel.uiState.value.botStatusText shouldBe roll1Phrase

    // Roll 2 settles -> still ChaseYahtzee, so it reuses the exact same phrase.
    viewModel.onRollAnimationSettled(2)
    advanceTimeBy(timing.postSettleDelayMs)
    runCurrent()
    viewModel.uiState.value.botStatusText shouldBe roll1Phrase

    // Roll 3 fires and is tumbling -> still roll1Phrase.
    advanceTimeBy(timing.peakSuspenseDelayMs)
    runCurrent()
    viewModel.uiState.value.game.rollCount shouldBe 3
    viewModel.uiState.value.botStatusText shouldBe roll1Phrase

    // Roll 3 settles -> intent changes to ScoreYahtzee, updates phrase during PEAK pause.
    viewModel.onRollAnimationSettled(3)
    advanceTimeBy(timing.postSettleDelayMs)
    runCurrent()
    val jackpotPhrase = requireNotNull(viewModel.uiState.value.botStatusText)
    (jackpotPhrase in CuratedBotIntentFormatter.phrasesFor(BotIntent.ScoreYahtzee)) shouldBe true

    // After PEAK pause, score commits and botStatusText clears.
    advanceTimeBy(timing.peakSuspenseDelayMs)
    runCurrent()
    viewModel.uiState.value.game.currentPlayerIndex shouldBe 1
    viewModel.uiState.value.botStatusText shouldBe null
  }

  @Test
  fun telegraphRespectsBotCommentarySettingAndClearsWhenDisabled() = runTest {
    val timing = BotTurnTiming()
    val rolls = ArrayDeque(listOf(6, 6, 6, 6, 2, 1, 3))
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
            bots = BotSettings(commentaryEnabled = false),
          ),
        botTurnTiming = timing,
        decisionDispatcher = mainDispatcherRule.dispatcher,
        nextDie = { rolls.removeFirst() },
      )
    advanceUntilIdle()

    viewModel.setBotExecutionActive(true)
    advanceTimeBy(timing.turnStartDelayMs)
    runCurrent()
    viewModel.onRollAnimationSettled(1)
    advanceTimeBy(timing.postSettleDelayMs)
    runCurrent()
    // Commentary disabled -> stays null throughout Beginner's decision.
    viewModel.uiState.value.botStatusText shouldBe null

    // Enabling commentary mid-turn populates on next decision; disabling clears immediately.
    viewModel.updateSettings { it.copy(bots = it.bots.copy(commentaryEnabled = true)) }
    advanceTimeBy(
      timing.betweenHoldTogglesDelayMs * 3 +
        timing.afterHoldsBeforeRollDelayMs +
        timing.highSuspenseDelayMs,
    )
    runCurrent()
    viewModel.onRollAnimationSettled(2)
    advanceTimeBy(timing.postSettleDelayMs)
    runCurrent()
    (viewModel.uiState.value.botStatusText != null) shouldBe true

    viewModel.updateSettings { it.copy(bots = it.bots.copy(commentaryEnabled = false)) }
    viewModel.uiState.value.botStatusText shouldBe null
  }

  @Test
  fun beginnerPersonalitiesAreDealtUniquelyPersistedAndHonoredAcrossRestartAndPlayAgain() =
    runTest {
      val timing = BotTurnTiming()
      val persistence = FakeGamePersistence()
      val viewModel =
        YahtzeeViewModel(
          persistence = persistence,
          botTurnTiming = timing,
          botRandom = Random(1234),
          decisionDispatcher = mainDispatcherRule.dispatcher,
        )
      advanceUntilIdle()

      // Configure 6 Beginner bots in Setup and start a game.
      viewModel.updateSetupPlayerType(0, PlayerType.Bot(BotIntelligence.BEGINNER))
      repeat(YahtzeeRules.MAX_PLAYERS - 1) {
        viewModel.addSetupBot(BotIntelligence.BEGINNER)
      }
      viewModel.startGameFromSetup()
      advanceUntilIdle()

      val dealtAtStart = persistence.savedSessions.last().botProfiles
      dealtAtStart.keys shouldBe (0 until YahtzeeRules.MAX_PLAYERS).toSet()
      dealtAtStart.values.toSet() shouldBe
        BeginnerPersonality.entries.map(BotProfile::Beginner).toSet()

      // Play Again deals a fresh unique set of personalities and persists them.
      viewModel.playAgain()
      advanceUntilIdle()
      val dealtAfterPlayAgain = persistence.savedSessions.last().botProfiles
      dealtAfterPlayAgain.keys shouldBe (0 until YahtzeeRules.MAX_PLAYERS).toSet()
      dealtAfterPlayAgain.values.toSet() shouldBe
        BeginnerPersonality.entries.map(BotProfile::Beginner).toSet()

      // Restoring a persisted SAFE_SCORER bot honors its quirk (early-stops on Small Straight even
      // while Large Straight is open) and preserves the persisted personality on subsequent saves.
      val restoredGame =
        YahtzeeRules.startNewGame(
          listOf(
            SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.BEGINNER)),
            SetupPlayer("Alice", PlayerType.Human),
          ),
        )
      val rolls = ArrayDeque(listOf(2, 3, 4, 5, 5))
      val safeScorerProfile = BotProfile.Beginner(BeginnerPersonality.SAFE_SCORER)
      val restoredPersistence =
        FakeGamePersistence(
          PersistedData(
            session =
              GameSession(
                state = restoredGame,
                botProfiles = mapOf(0 to safeScorerProfile),
              ),
            settings = AppSettings(rollAnimationEnabled = false),
          ),
        )
      val restoredVm =
        createBotViewModel(
          game = restoredGame,
          persistence = restoredPersistence,
          botTurnTiming = timing,
          decisionDispatcher = mainDispatcherRule.dispatcher,
          nextDie = { rolls.removeFirst() },
        )
      advanceUntilIdle()

      restoredVm.setBotExecutionActive(true)
      advanceTimeBy(timing.turnStartDelayMs + timing.postSnappedRollDelayMs)
      runCurrent()

      // SAFE_SCORER banks Small Straight (30) immediately on Roll 1 instead of chasing Large
      // Straight.
      restoredVm.uiState.value.game.currentPlayerIndex shouldBe 1
      restoredVm.uiState.value.game.players[0].scores[YahtzeeCategory.SMALL_STRAIGHT] shouldBe 30
      restoredPersistence.savedSessions.last().botProfiles shouldBe mapOf(0 to safeScorerProfile)
    }
}
