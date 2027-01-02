package com.yahtzeedice.app.ui

import com.yahtzeedice.app.bot.BotDecision
import com.yahtzeedice.app.bot.BotIntent
import com.yahtzeedice.app.data.AppSettings
import com.yahtzeedice.app.data.BotPlayByPlayEntry
import com.yahtzeedice.app.data.BotPlayByPlayRoll
import com.yahtzeedice.app.data.BotSettings
import com.yahtzeedice.app.data.GameSession
import com.yahtzeedice.app.data.PersistedData
import com.yahtzeedice.app.engine.BotIntelligence
import com.yahtzeedice.app.engine.PlayerType
import com.yahtzeedice.app.engine.SetupPlayer
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeRules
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
class YahtzeeViewModelPlayByPlayTest {

  @get:Rule val mainDispatcherRule = MainDispatcherRule()

  @Test
  fun animatedTurnRecordsHeldFlagsScoreAndLogsEvenWhenCommentaryDisabled() = runTest {
    val rolls = ArrayDeque(listOf(6, 6, 2, 3, 4, 6, 5, 1))
    val game =
      YahtzeeRules.startNewGame(
        listOf(
          SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.BEGINNER)),
          SetupPlayer("Alice", PlayerType.Human),
        ),
      )
    val persistence =
      FakeGamePersistence(
        PersistedData(
          session = GameSession(state = game),
          settings =
            AppSettings(
              rollAnimationEnabled = false,
              bots = BotSettings(animateTurns = true, commentaryEnabled = false),
            ),
        ),
      )
    val strategy =
      ScriptedBotStrategy(
        BotDecision.HoldAndRoll(
          targetHeld = listOf(true, true, false, false, false),
          intent = BotIntent.ChaseYahtzee,
        ),
        BotDecision.Score(
          category = YahtzeeCategory.SIXES,
          intent = BotIntent.ScoreYahtzee,
        ),
      )
    val viewModel =
      createBotViewModel(
        game = game,
        settings =
          AppSettings(
            rollAnimationEnabled = false,
            bots = BotSettings(animateTurns = true, commentaryEnabled = false),
          ),
        botTurnTiming = FAST_BOT_TURN_TIMING,
        botRandom = Random(7),
        botDecisionRandom = Random(11),
        decisionDispatcher = mainDispatcherRule.dispatcher,
        nextDie = { rolls.removeFirst() },
        strategyResolver = scriptedResolver(strategy),
        persistence = persistence,
      )
    advanceUntilIdle()

    viewModel.setBotExecutionActive(true)
    advanceUntilIdle()

    val entries = viewModel.uiState.value.botPlayByPlay
    entries.size shouldBe 1
    val entry = entries.single()
    entry.playerIndex shouldBe 0
    entry.playerName shouldBe "Beginner 1"
    entry.botIntelligence shouldBe BotIntelligence.BEGINNER
    entry.roundNumber shouldBe 1
    entry.scoredCategory shouldBe YahtzeeCategory.SIXES
    entry.scoredPoints shouldBe 18
    entry.rolls.size shouldBe 2
    entry.rolls[0].rollNumber shouldBe 1
    entry.rolls[0].dice shouldBe listOf(6, 6, 2, 3, 4)
    entry.rolls[0].held shouldBe listOf(true, true, false, false, false)
    entry.rolls[0].message.isNotBlank() shouldBe true
    entry.rolls[1].rollNumber shouldBe 2
    entry.rolls[1].dice shouldBe listOf(6, 6, 6, 5, 1)
    entry.rolls[1].held shouldBe listOf(false, false, false, false, false)
    entry.rolls[1].message.isNotBlank() shouldBe true
    viewModel.uiState.value.botStatusText shouldBe null
    persistence.savedSessions.last().botPlayByPlay shouldBe entries
  }

  @Test
  fun instantBotTurnRecordsPlayByPlayAndPersistsAndClearsOnPlayAgain() = runTest {
    val rolls = ArrayDeque(listOf(5, 5, 5, 2, 3, 4, 4, 4, 1, 2))
    val game =
      YahtzeeRules.startNewGame(
        listOf(
          SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.INTERMEDIATE)),
          SetupPlayer("Alice", PlayerType.Human),
        ),
      )
    val persistence =
      FakeGamePersistence(
        PersistedData(
          session = GameSession(state = game),
          settings =
            AppSettings(
              rollAnimationEnabled = false,
              bots = BotSettings(animateTurns = false, commentaryEnabled = true),
            ),
        ),
      )
    val strategy =
      ScriptedBotStrategy(
        BotDecision.Score(category = YahtzeeCategory.FIVES, intent = BotIntent.ScoreYahtzee),
        BotDecision.Score(category = YahtzeeCategory.FOURS, intent = BotIntent.ScoreYahtzee),
      )
    val viewModel =
      createBotViewModel(
        game = game,
        settings =
          AppSettings(
            rollAnimationEnabled = false,
            bots = BotSettings(animateTurns = false, commentaryEnabled = true),
          ),
        botTurnTiming = FAST_BOT_TURN_TIMING,
        botRandom = Random(13),
        botDecisionRandom = Random(17),
        decisionDispatcher = mainDispatcherRule.dispatcher,
        nextDie = { rolls.removeFirst() },
        strategyResolver = scriptedResolver(strategy),
        persistence = persistence,
      )
    advanceUntilIdle()

    viewModel.setBotExecutionActive(true)
    advanceUntilIdle()

    val firstGameEntries = viewModel.uiState.value.botPlayByPlay
    firstGameEntries.size shouldBe 1
    firstGameEntries[0].scoredCategory shouldBe YahtzeeCategory.FIVES
    firstGameEntries[0].scoredPoints shouldBe 15
    firstGameEntries[0].rolls.size shouldBe 1
    firstGameEntries[0].rolls[0].dice shouldBe listOf(5, 5, 5, 2, 3)
    persistence.savedSessions.last().botPlayByPlay shouldBe firstGameEntries

    // Starting a fresh game replaces prior play-by-play entries (here, with the new instant turn).
    viewModel.playAgain()
    advanceUntilIdle()
    val replayEntries = viewModel.uiState.value.botPlayByPlay
    replayEntries.size shouldBe 1
    replayEntries[0].scoredCategory shouldBe YahtzeeCategory.FOURS
    replayEntries[0].scoredPoints shouldBe 12
    persistence.savedSessions.last().botPlayByPlay shouldBe replayEntries
  }

  @Test
  fun disablingAnimateTurnsMidTurnClearsPendingRollsBeforeNextAnimatedTurn() = runTest {
    val rolls =
      ArrayDeque(
        listOf(
          // Bot 1 Turn 1 Roll 1 (5)
          6, 6, 2, 3, 4,
          // Human Turn 1 Roll 1 (5)
          1, 1, 1, 2, 2,
          // Bot 1 Turn 2 Roll 1 (5)
          3, 3, 3, 1, 2,
        ),
      )
    val game =
      YahtzeeRules.startNewGame(
        listOf(
          SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.BEGINNER)),
          SetupPlayer("Alice", PlayerType.Human),
        ),
      )
    val timing = BotTurnTiming(turnStartDelayMs = 10L, postSnappedRollDelayMs = 10L, betweenHoldTogglesDelayMs = 100L, afterHoldsBeforeRollDelayMs = 100L)
    val strategy =
      ScriptedBotStrategy(
        // Animated Roll 1 -> HoldAndRoll (buffers Roll 1 into pendingBotRolls), then we toggle OFF.
        BotDecision.HoldAndRoll(
          targetHeld = listOf(true, true, false, false, false),
          intent = BotIntent.ChaseYahtzee,
        ),
        // Instant mode finishes Turn 1.
        BotDecision.Score(
          category = YahtzeeCategory.SIXES,
          intent = BotIntent.ScoreYahtzee,
        ),
        // Next animated turn (Turn 2) scores immediately on Roll 1 without any stale Roll 1 from Turn 1.
        BotDecision.Score(
          category = YahtzeeCategory.THREES,
          intent = BotIntent.ScoreYahtzee,
        ),
      )
    val viewModel =
      createBotViewModel(
        game = game,
        settings =
          AppSettings(
            rollAnimationEnabled = false,
            bots = BotSettings(animateTurns = true, commentaryEnabled = true),
          ),
        botTurnTiming = timing,
        botRandom = Random(19),
        botDecisionRandom = Random(23),
        decisionDispatcher = mainDispatcherRule.dispatcher,
        nextDie = { rolls.removeFirst() },
        strategyResolver = scriptedResolver(strategy),
      )
    advanceUntilIdle()

    viewModel.setBotExecutionActive(true)
    advanceTimeBy(timing.turnStartDelayMs + timing.postSnappedRollDelayMs)
    runCurrent()

    // Toggle animateTurns OFF mid-turn -> instant batch finishes Turn 1 and clears pendingBotRolls.
    viewModel.updateSettings { it.copy(bots = it.bots.copy(animateTurns = false)) }
    advanceUntilIdle()
    viewModel.uiState.value.game.currentPlayerIndex shouldBe 1
    viewModel.uiState.value.botPlayByPlay.size shouldBe 1

    // Toggle animateTurns back ON and let human finish their turn so Bot 1 plays Round 2 animated.
    viewModel.updateSettings { it.copy(bots = it.bots.copy(animateTurns = true)) }
    viewModel.roll()
    viewModel.scoreCategory(YahtzeeCategory.ONES)
    advanceUntilIdle()

    val entries = viewModel.uiState.value.botPlayByPlay
    entries.size shouldBe 2
    entries[1].roundNumber shouldBe 2
    entries[1].scoredCategory shouldBe YahtzeeCategory.THREES
    entries[1].rolls.size shouldBe 1
    entries[1].rolls[0].dice shouldBe listOf(3, 3, 3, 1, 2)
  }
}
