package com.yahtzeedice.app.ui

import com.yahtzeedice.app.bot.BotIntent
import com.yahtzeedice.app.bot.BotProfile
import com.yahtzeedice.app.bot.BotStrategies
import com.yahtzeedice.app.bot.BotStrategy
import com.yahtzeedice.app.bot.BotStrategyResolver
import com.yahtzeedice.app.bot.BotTemperament
import com.yahtzeedice.app.data.AppSettings
import com.yahtzeedice.app.data.BotSettings
import com.yahtzeedice.app.data.GameSession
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
class YahtzeeViewModelAdvancedBotTest {

  @get:Rule val mainDispatcherRule = MainDispatcherRule()

  @Test
  fun breakFullHouseTelegraphsWaitsHighSuspenseKeepsCommentaryDuringRollAndSkipsSuspenseWhenSnappy() =
    runTest {
      val timing = BotTurnTiming()
      // Open board (Sixes, Full House, Four of a Kind, Yahtzee all open):
      // Roll 1: [6, 6, 6, 2, 2] -> refuses Full House, publishes BreakFullHouse(6), holds
      //   [true, true, true, false, false], waits HIGH (+400 ms) before Roll 2, preserves phrase
      //   while Roll 2 tumbles (KeepDuringRoll).
      // Roll 2 (rerolling indices 3, 4): rolls 4, 1 -> [6, 6, 6, 4, 1] -> Sticky keeps 6-6-6
      //   (0 hold toggles) with ChaseUpperBonus(6) and immediately fires Roll 3.
      // Roll 3 (rerolling indices 3, 4): rolls 6, 5 -> [6, 6, 6, 6, 5] -> commits Sixes = 24.
      val animatedRolls = ArrayDeque(listOf(6, 6, 6, 2, 2, 4, 1, 6, 5))
      val initialGame =
        YahtzeeRules.startNewGame(
          listOf(
            SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.ADVANCED)),
            SetupPlayer("Alice", PlayerType.Human),
          ),
        )
      val animatedVm =
        createBotViewModel(
          game = initialGame,
          botProfiles = mapOf(0 to BotProfile.Temperament(BotTemperament.BALANCED)),
          settings =
            AppSettings(
              rollAnimationEnabled = true,
              bots = BotSettings(commentaryEnabled = true),
            ),
          botTurnTiming = timing,
          botRandom = Random(31),
          decisionDispatcher = mainDispatcherRule.dispatcher,
          nextDie = { animatedRolls.removeFirst() },
        )
      advanceUntilIdle()

      animatedVm.setBotExecutionActive(true)
      advanceTimeBy(timing.turnStartDelayMs)
      runCurrent()
      animatedVm.uiState.value.game.rollCount shouldBe 1
      animatedVm.uiState.value.game.dice shouldBe listOf(6, 6, 6, 2, 2)
      animatedVm.uiState.value.botStatusText shouldBe null

      // Roll 1 settles -> BreakFullHouse(6) phrase published and 6-6-6 held sequentially.
      animatedVm.onRollAnimationSettled(1)
      advanceTimeBy(timing.postSettleDelayMs)
      runCurrent()
      val breakPhrase = requireNotNull(animatedVm.uiState.value.botStatusText)
      (breakPhrase in CuratedBotIntentFormatter.phrasesFor(BotIntent.BreakFullHouse(6))) shouldBe
        true
      animatedVm.uiState.value.game.currentPlayerIndex shouldBe 0
      animatedVm.uiState.value.game.players[0].scores.isEmpty() shouldBe true
      animatedVm.uiState.value.game.held shouldBe listOf(true, false, false, false, false)

      advanceTimeBy(timing.betweenHoldTogglesDelayMs)
      runCurrent()
      animatedVm.uiState.value.game.held shouldBe listOf(true, true, false, false, false)

      advanceTimeBy(timing.betweenHoldTogglesDelayMs)
      runCurrent()
      animatedVm.uiState.value.game.held shouldBe listOf(true, true, true, false, false)

      // After standard post-hold pause, must still wait full HIGH (+400 ms) suspense before Roll 2.
      advanceTimeBy(timing.afterHoldsBeforeRollDelayMs)
      runCurrent()
      animatedVm.uiState.value.game.rollCount shouldBe 1
      animatedVm.uiState.value.botStatusText shouldBe breakPhrase

      advanceTimeBy(timing.highSuspenseDelayMs - 1)
      runCurrent()
      animatedVm.uiState.value.game.rollCount shouldBe 1
      animatedVm.uiState.value.botStatusText shouldBe breakPhrase

      // At +400 ms, Roll 2 fires and KeepDuringRoll preserves breakPhrase while dice tumble.
      advanceTimeBy(1)
      runCurrent()
      animatedVm.uiState.value.game.rollCount shouldBe 2
      animatedVm.uiState.value.game.dice shouldBe listOf(6, 6, 6, 4, 1)
      animatedVm.uiState.value.game.held shouldBe listOf(true, true, true, false, false)
      animatedVm.uiState.value.botStatusText shouldBe breakPhrase

      // Roll 2 settles -> keeps 6-6-6 (0 hold toggles -> rolls Roll 3 immediately).
      animatedVm.onRollAnimationSettled(2)
      advanceTimeBy(timing.postSettleDelayMs)
      runCurrent()
      animatedVm.uiState.value.game.rollCount shouldBe 3
      animatedVm.uiState.value.game.dice shouldBe listOf(6, 6, 6, 6, 5)
      animatedVm.uiState.value.game.held shouldBe listOf(true, true, true, false, false)
      val chasePhrase = requireNotNull(animatedVm.uiState.value.botStatusText)
      (chasePhrase in CuratedBotIntentFormatter.phrasesFor(BotIntent.ChaseUpperBonus(6))) shouldBe
        true

      // Roll 3 settles -> commits Sixes = 24, leaving Full House open, and clears commentary.
      animatedVm.onRollAnimationSettled(3)
      advanceTimeBy(timing.postSettleDelayMs)
      runCurrent()
      animatedVm.uiState.value.game.currentPlayerIndex shouldBe 1
      animatedVm.uiState.value.game.players[0].scores[YahtzeeCategory.SIXES] shouldBe 24
      animatedVm.uiState.value.game.players[0]
        .scores
        .containsKey(YahtzeeCategory.FULL_HOUSE) shouldBe false
      animatedVm.uiState.value.botStatusText shouldBe null

      // KeepSnappy: with rollAnimationEnabled = false, commits the BreakFullHouse reroll with 0 ms
      // suspense delay immediately after afterHoldsBeforeRollDelayMs.
      val snappyRolls = ArrayDeque(listOf(6, 6, 6, 2, 2, 6, 6))
      val snappyVm =
        createBotViewModel(
          game = initialGame,
          botProfiles = mapOf(0 to BotProfile.Temperament(BotTemperament.BALANCED)),
          settings =
            AppSettings(
              rollAnimationEnabled = false,
              bots = BotSettings(commentaryEnabled = true),
            ),
          botTurnTiming = timing,
          botRandom = Random(31),
          decisionDispatcher = mainDispatcherRule.dispatcher,
          nextDie = { snappyRolls.removeFirst() },
        )
      advanceUntilIdle()

      snappyVm.setBotExecutionActive(true)
      advanceTimeBy(timing.turnStartDelayMs)
      runCurrent()
      snappyVm.uiState.value.game.rollCount shouldBe 1
      snappyVm.uiState.value.game.dice shouldBe listOf(6, 6, 6, 2, 2)

      advanceTimeBy(timing.postSnappedRollDelayMs)
      runCurrent()
      val snappyBreakPhrase = requireNotNull(snappyVm.uiState.value.botStatusText)
      (snappyBreakPhrase in
        CuratedBotIntentFormatter.phrasesFor(BotIntent.BreakFullHouse(6))) shouldBe true
      snappyVm.uiState.value.game.held shouldBe listOf(true, false, false, false, false)

      advanceTimeBy(timing.betweenHoldTogglesDelayMs * 2 + timing.afterHoldsBeforeRollDelayMs - 1)
      runCurrent()
      snappyVm.uiState.value.game.held shouldBe listOf(true, true, true, false, false)
      snappyVm.uiState.value.game.rollCount shouldBe 1

      // Zero HIGH suspense wait: +1 ms fires Roll 2 immediately!
      advanceTimeBy(1)
      runCurrent()
      snappyVm.uiState.value.game.rollCount shouldBe 2
      snappyVm.uiState.value.game.dice shouldBe listOf(6, 6, 6, 6, 6)
      snappyVm.uiState.value.botStatusText shouldBe snappyBreakPhrase

      // Roll 2 Yahtzee also commits with zero PEAK suspense delay.
      advanceTimeBy(timing.postSnappedRollDelayMs)
      runCurrent()
      snappyVm.uiState.value.game.currentPlayerIndex shouldBe 1
      snappyVm.uiState.value.game.players[0].scores[YahtzeeCategory.YAHTZEE] shouldBe 50
      snappyVm.uiState.value.botStatusText shouldBe null
    }

  @Test
  fun breakFullHouseOnRoll2UnholdsPairBeforeHoldingTripleAndWaitsHighSuspense() = runTest {
    val timing = BotTurnTiming()
    // Behind Upper Bonus par (Ones = 1, parDelta = -2) on Roll 2 with [6, 6, 6, 2, 2] and
    // Two Pair previously held at [T, T, F, T, T]: Advanced breaks Full House by unholding indices
    // 3 & 4 before holding index 2 -> [T, T, T, F, F], waits HIGH (+400 ms), preserves commentary
    // across Roll 3 tumble, and completes the turn.
    val rolls = ArrayDeque(listOf(6, 3))
    val roll2FullHouse =
      YahtzeeGameState(
        phase = GamePhase.PLAYING,
        players =
          listOf(
            PlayerScorecard(
              name = "Bot 1",
              scores = mapOf(YahtzeeCategory.ONES to 1),
              type = PlayerType.Bot(BotIntelligence.ADVANCED),
              colorIndex = 0,
            ),
            PlayerScorecard(name = "Alice", type = PlayerType.Human, colorIndex = 1),
          ),
        currentPlayerIndex = 0,
        dice = listOf(6, 6, 6, 2, 2),
        held = listOf(true, true, false, true, true),
        rollCount = 2,
        rollSequence = 2,
      )
    val viewModel =
      createBotViewModel(
        game = roll2FullHouse,
        botProfiles = mapOf(0 to BotProfile.Temperament(BotTemperament.BALANCED)),
        settings =
          AppSettings(
            rollAnimationEnabled = true,
            bots = BotSettings(commentaryEnabled = true),
          ),
        botTurnTiming = timing,
        botRandom = Random(37),
        decisionDispatcher = mainDispatcherRule.dispatcher,
        nextDie = { rolls.removeFirst() },
      )
    advanceUntilIdle()

    viewModel.setBotExecutionActive(true)
    runCurrent()
    viewModel.onRollAnimationSettled(2)

    // Unholds index 3 first (never holding all 5 dice) while publishing BreakFullHouse(6).
    advanceTimeBy(timing.postSettleDelayMs)
    runCurrent()
    val breakPhrase = requireNotNull(viewModel.uiState.value.botStatusText)
    (breakPhrase in CuratedBotIntentFormatter.phrasesFor(BotIntent.BreakFullHouse(6))) shouldBe true
    viewModel.uiState.value.game.held shouldBe listOf(true, true, false, false, true)

    // Unholds index 4, then holds index 2 -> [T, T, T, F, F].
    advanceTimeBy(timing.betweenHoldTogglesDelayMs)
    runCurrent()
    viewModel.uiState.value.game.held shouldBe listOf(true, true, false, false, false)

    advanceTimeBy(timing.betweenHoldTogglesDelayMs)
    runCurrent()
    viewModel.uiState.value.game.held shouldBe listOf(true, true, true, false, false)

    // Waits afterHoldsBeforeRollDelayMs + HIGH (+400 ms) suspense before Roll 3.
    advanceTimeBy(timing.afterHoldsBeforeRollDelayMs + timing.highSuspenseDelayMs - 1)
    runCurrent()
    viewModel.uiState.value.game.rollCount shouldBe 2
    viewModel.uiState.value.botStatusText shouldBe breakPhrase

    advanceTimeBy(1)
    runCurrent()
    viewModel.uiState.value.game.rollCount shouldBe 3
    viewModel.uiState.value.game.dice shouldBe listOf(6, 6, 6, 6, 3)
    viewModel.uiState.value.botStatusText shouldBe breakPhrase

    // Roll 3 settles -> commits Sixes = 24 and clears commentary on handoff.
    viewModel.onRollAnimationSettled(3)
    advanceTimeBy(timing.postSettleDelayMs)
    runCurrent()
    viewModel.uiState.value.game.currentPlayerIndex shouldBe 1
    viewModel.uiState.value.game.players[0].scores[YahtzeeCategory.SIXES] shouldBe 24
    viewModel.uiState.value.botStatusText shouldBe null
  }

  @Test
  fun advancedTemperamentsAreDealtUniquelyIndependentlyPersistedRestoredAndRedealtOnPlayAgain() =
    runTest {
      val timing = BotTurnTiming()
      val allTemperamentProfiles = BotTemperament.entries.map(BotProfile::Temperament).toSet()

      // 1. 4 Advanced seats receive all 4 unique BotTemperaments without replacement, and
      //    Play Again redeals a fresh unique deck.
      val fourSeatPersistence = FakeGamePersistence()
      val fourSeatVm =
        YahtzeeViewModel(
          persistence = fourSeatPersistence,
          botTurnTiming = timing,
          botRandom = Random(1234),
          decisionDispatcher = mainDispatcherRule.dispatcher,
        )
      advanceUntilIdle()

      fourSeatVm.removeSetupPlayer(0)
      repeat(BotTemperament.entries.size) { fourSeatVm.addSetupBot(BotIntelligence.ADVANCED) }
      fourSeatVm.startGameFromSetup()
      advanceUntilIdle()

      val dealtFour = fourSeatPersistence.savedSessions.last().botProfiles
      dealtFour.keys shouldBe (0 until BotTemperament.entries.size).toSet()
      dealtFour.values.toSet() shouldBe allTemperamentProfiles

      fourSeatVm.playAgain()
      advanceUntilIdle()
      val dealtFourAfterPlayAgain = fourSeatPersistence.savedSessions.last().botProfiles
      dealtFourAfterPlayAgain.keys shouldBe (0 until BotTemperament.entries.size).toSet()
      dealtFourAfterPlayAgain.values.toSet() shouldBe allTemperamentProfiles
      dealtFourAfterPlayAgain shouldNotBe dealtFour

      // 2. Mixed table (2 Intermediate + 4 Advanced) deals each tier's deck independently:
      //    Intermediate seats receive 2 distinct temperaments, while the 4 Advanced seats STILL
      //    receive all 4 unique temperaments without replacement; Play Again redeals both cleanly.
      val mixedPersistence = FakeGamePersistence()
      val mixedVm =
        YahtzeeViewModel(
          persistence = mixedPersistence,
          botTurnTiming = timing,
          botRandom = Random(5678),
          decisionDispatcher = mainDispatcherRule.dispatcher,
        )
      advanceUntilIdle()

      mixedVm.setOrderRandomized(false)
      mixedVm.removeSetupPlayer(0)
      repeat(2) { mixedVm.addSetupBot(BotIntelligence.INTERMEDIATE) }
      repeat(BotTemperament.entries.size) { mixedVm.addSetupBot(BotIntelligence.ADVANCED) }
      mixedVm.startGameFromSetup()
      advanceUntilIdle()

      val dealtMixed = mixedPersistence.savedSessions.last().botProfiles
      dealtMixed.keys shouldBe (0 until YahtzeeRules.MAX_PLAYERS).toSet()
      dealtMixed.getValue(0) shouldNotBe dealtMixed.getValue(1)
      (2 until YahtzeeRules.MAX_PLAYERS).map { dealtMixed.getValue(it) }.toSet() shouldBe
        allTemperamentProfiles

      mixedVm.playAgain()
      advanceUntilIdle()
      val dealtMixedAfterPlayAgain = mixedPersistence.savedSessions.last().botProfiles
      dealtMixedAfterPlayAgain.keys shouldBe (0 until YahtzeeRules.MAX_PLAYERS).toSet()
      dealtMixedAfterPlayAgain.getValue(0) shouldNotBe dealtMixedAfterPlayAgain.getValue(1)
      (2 until YahtzeeRules.MAX_PLAYERS)
        .map { dealtMixedAfterPlayAgain.getValue(it) }
        .toSet() shouldBe allTemperamentProfiles
      dealtMixedAfterPlayAgain shouldNotBe dealtMixed

      // 3. Cold ViewModel reload restores all persisted Advanced & Intermediate profiles
      //    identically across JSON codec round-trip despite a different botRandom seed.
      val persistedMixedSession =
        GameStateCodec.decodeSession(
          GameStateCodec.encodeSession(mixedPersistence.savedSessions.last()),
        )
      val reloadedPersistence =
        FakeGamePersistence(
          PersistedData(
            session = persistedMixedSession,
            settings = AppSettings(rollAnimationEnabled = false),
          ),
        )
      val reloadedVm =
        YahtzeeViewModel(
          persistence = reloadedPersistence,
          botTurnTiming = timing,
          botRandom = Random(99999),
          decisionDispatcher = mainDispatcherRule.dispatcher,
          nextDie = { 4 },
        )
      advanceUntilIdle()

      reloadedVm.setBotExecutionActive(true)
      advanceTimeBy(timing.turnStartDelayMs)
      runCurrent()
      reloadedPersistence.savedSessions.last().botProfiles shouldBe dealtMixedAfterPlayAgain

      // 4. Restored Advanced temperament is honored during gameplay:
      //    Round 13 exact-tie board (only CHANCE open, Bot 1 at 200, Alice complete at 222; Roll 1
      //    [5, 5, 4, 4, 4] = 22 ties 222-222). CONSERVATIVE locks the tie immediately on Roll 1,
      //    whereas AGGRESSIVE refuses the tie and holds dice to push for an outright win.
      val botScoresAt200 =
        mapOf(
          YahtzeeCategory.ONES to 3,
          YahtzeeCategory.TWOS to 4,
          YahtzeeCategory.THREES to 9,
          YahtzeeCategory.FOURS to 8,
          YahtzeeCategory.FIVES to 15,
          YahtzeeCategory.SIXES to 18,
          YahtzeeCategory.THREE_OF_A_KIND to 20,
          YahtzeeCategory.FOUR_OF_A_KIND to 28,
          YahtzeeCategory.FULL_HOUSE to 25,
          YahtzeeCategory.SMALL_STRAIGHT to 30,
          YahtzeeCategory.LARGE_STRAIGHT to 40,
          YahtzeeCategory.YAHTZEE to 0,
        )
      val aliceCompleteAt222 = botScoresAt200 + (YahtzeeCategory.CHANCE to 22)
      val restoredGame =
        YahtzeeGameState(
          phase = GamePhase.PLAYING,
          players =
            listOf(
              PlayerScorecard(
                name = "Bot 1",
                scores = botScoresAt200,
                type = PlayerType.Bot(BotIntelligence.ADVANCED),
                colorIndex = 0,
              ),
              PlayerScorecard(
                name = "Alice",
                scores = aliceCompleteAt222,
                type = PlayerType.Human,
                colorIndex = 1,
              ),
            ),
          currentPlayerIndex = 0,
          rollCount = 0,
        )
      val conservativeProfile = BotProfile.Temperament(BotTemperament.CONSERVATIVE)
      val conservativeRolls = ArrayDeque(listOf(5, 5, 4, 4, 4))
      val conservativePersistence =
        FakeGamePersistence(
          PersistedData(
            session =
              GameSession(
                state = restoredGame,
                botProfiles = mapOf(0 to conservativeProfile),
              ),
            settings = AppSettings(rollAnimationEnabled = false),
          ),
        )
      val conservativeVm =
        createBotViewModel(
          game = restoredGame,
          persistence = conservativePersistence,
          botTurnTiming = timing,
          decisionDispatcher = mainDispatcherRule.dispatcher,
          nextDie = { conservativeRolls.removeFirst() },
        )
      advanceUntilIdle()

      conservativeVm.setBotExecutionActive(true)
      advanceTimeBy(timing.turnStartDelayMs + timing.postSnappedRollDelayMs)
      runCurrent()

      conservativeVm.uiState.value.game.phase shouldBe GamePhase.GAME_OVER
      conservativeVm.uiState.value.game.players[0].scores[YahtzeeCategory.CHANCE] shouldBe 22
      conservativeVm.uiState.value.game.players[0].grandTotal shouldBe 222
      conservativePersistence.savedSessions.last().botProfiles shouldBe
        mapOf(0 to conservativeProfile)

      val aggressiveRolls = ArrayDeque(listOf(5, 5, 4, 4, 4, 6, 6, 6))
      val aggressiveVm =
        createBotViewModel(
          game = restoredGame,
          botProfiles = mapOf(0 to BotProfile.Temperament(BotTemperament.AGGRESSIVE)),
          settings = AppSettings(rollAnimationEnabled = false),
          botTurnTiming = timing,
          decisionDispatcher = mainDispatcherRule.dispatcher,
          nextDie = { aggressiveRolls.removeFirst() },
        )
      advanceUntilIdle()

      aggressiveVm.setBotExecutionActive(true)
      advanceTimeBy(timing.turnStartDelayMs + timing.postSnappedRollDelayMs)
      runCurrent()

      aggressiveVm.uiState.value.game.phase shouldBe GamePhase.PLAYING
      aggressiveVm.uiState.value.game.players[0].scores.containsKey(YahtzeeCategory.CHANCE) shouldBe
        false
      aggressiveVm.uiState.value.game.held.any { it } shouldBe true
    }

  @Test
  fun clinicalSmartDumpProtectsSixesAndChanceWithModerateAndHighSuspense() = runTest {
    val timing = BotTurnTiming()

    // Case 1: Ugly Roll 3 [1, 1, 2, 4, 6] where Advanced proactively dumps Ones = 2 instead of
    // ruining Sixes = 6 (which would kill Upper Bonus) or burning protected Chance = 14 ->
    // SmartDump(ONES) with MODERATE (+250 ms) suspense.
    val onesDumpState =
      YahtzeeGameState(
        phase = GamePhase.PLAYING,
        players =
          listOf(
            PlayerScorecard(
              name = "Bot 1",
              scores =
                mapOf(
                  YahtzeeCategory.TWOS to 6,
                  YahtzeeCategory.THREES to 9,
                  YahtzeeCategory.FOURS to 12,
                  YahtzeeCategory.FIVES to 15,
                  YahtzeeCategory.SMALL_STRAIGHT to 30,
                  YahtzeeCategory.LARGE_STRAIGHT to 40,
                ),
              type = PlayerType.Bot(BotIntelligence.ADVANCED),
              colorIndex = 0,
            ),
            PlayerScorecard(name = "Alice", type = PlayerType.Human, colorIndex = 1),
          ),
        currentPlayerIndex = 0,
        dice = listOf(1, 1, 2, 4, 6),
        rollCount = 3,
        rollSequence = 3,
      )
    val onesDumpVm =
      createBotViewModel(
        game = onesDumpState,
        botProfiles = mapOf(0 to BotProfile.Temperament(BotTemperament.BALANCED)),
        settings =
          AppSettings(
            rollAnimationEnabled = true,
            bots = BotSettings(commentaryEnabled = true),
          ),
        botTurnTiming = timing,
        botRandom = Random(41),
        decisionDispatcher = mainDispatcherRule.dispatcher,
      )
    advanceUntilIdle()

    onesDumpVm.setBotExecutionActive(true)
    runCurrent()
    onesDumpVm.onRollAnimationSettled(3)

    advanceTimeBy(timing.postSettleDelayMs)
    runCurrent()
    val onesDumpPhrase = requireNotNull(onesDumpVm.uiState.value.botStatusText)
    (onesDumpPhrase in
      CuratedBotIntentFormatter.phrasesFor(BotIntent.SmartDump(YahtzeeCategory.ONES))) shouldBe true
    onesDumpVm.uiState.value.game.currentPlayerIndex shouldBe 0

    advanceTimeBy(timing.moderateSuspenseDelayMs - 1)
    runCurrent()
    onesDumpVm.uiState.value.game.currentPlayerIndex shouldBe 0
    onesDumpVm.uiState.value.botStatusText shouldBe onesDumpPhrase

    advanceTimeBy(1)
    runCurrent()
    onesDumpVm.uiState.value.game.currentPlayerIndex shouldBe 1
    onesDumpVm.uiState.value.game.players[0].scores[YahtzeeCategory.ONES] shouldBe 2
    onesDumpVm.uiState.value.game.players[0].scores.containsKey(YahtzeeCategory.SIXES) shouldBe
      false
    onesDumpVm.uiState.value.game.players[0].scores.containsKey(YahtzeeCategory.CHANCE) shouldBe
      false
    onesDumpVm.uiState.value.botStatusText shouldBe null

    // Case 2: Ugly Roll 3 [6, 2, 2, 3, 1] in Round 9 where Ones..Fives are already filled and
    // Advanced strategically scratches Yahtzee = 0 instead of ruining Sixes = 6 or burning Chance
    // = 14 -> SmartDump(YAHTZEE) with HIGH (+400 ms) suspense.
    val yahtzeeScratchState =
      YahtzeeGameState(
        phase = GamePhase.PLAYING,
        players =
          listOf(
            PlayerScorecard(
              name = "Bot 1",
              scores =
                mapOf(
                  YahtzeeCategory.ONES to 3,
                  YahtzeeCategory.TWOS to 6,
                  YahtzeeCategory.THREES to 9,
                  YahtzeeCategory.FOURS to 12,
                  YahtzeeCategory.FIVES to 15,
                  YahtzeeCategory.THREE_OF_A_KIND to 20,
                  YahtzeeCategory.SMALL_STRAIGHT to 30,
                  YahtzeeCategory.LARGE_STRAIGHT to 40,
                ),
              type = PlayerType.Bot(BotIntelligence.ADVANCED),
              colorIndex = 0,
            ),
            PlayerScorecard(name = "Alice", type = PlayerType.Human, colorIndex = 1),
          ),
        currentPlayerIndex = 0,
        dice = listOf(6, 2, 2, 3, 1),
        rollCount = 3,
        rollSequence = 3,
      )
    val yahtzeeScratchVm =
      createBotViewModel(
        game = yahtzeeScratchState,
        botProfiles = mapOf(0 to BotProfile.Temperament(BotTemperament.BALANCED)),
        settings =
          AppSettings(
            rollAnimationEnabled = true,
            bots = BotSettings(commentaryEnabled = true),
          ),
        botTurnTiming = timing,
        botRandom = Random(43),
        decisionDispatcher = mainDispatcherRule.dispatcher,
      )
    advanceUntilIdle()

    yahtzeeScratchVm.setBotExecutionActive(true)
    runCurrent()
    yahtzeeScratchVm.onRollAnimationSettled(3)

    advanceTimeBy(timing.postSettleDelayMs)
    runCurrent()
    val yahtzeeDumpPhrase = requireNotNull(yahtzeeScratchVm.uiState.value.botStatusText)
    (yahtzeeDumpPhrase in
      CuratedBotIntentFormatter.phrasesFor(BotIntent.SmartDump(YahtzeeCategory.YAHTZEE))) shouldBe
      true
    yahtzeeScratchVm.uiState.value.game.currentPlayerIndex shouldBe 0

    advanceTimeBy(timing.highSuspenseDelayMs - 1)
    runCurrent()
    yahtzeeScratchVm.uiState.value.game.currentPlayerIndex shouldBe 0
    yahtzeeScratchVm.uiState.value.botStatusText shouldBe yahtzeeDumpPhrase

    advanceTimeBy(1)
    runCurrent()
    yahtzeeScratchVm.uiState.value.game.currentPlayerIndex shouldBe 1
    yahtzeeScratchVm.uiState.value.game.players[0].scores[YahtzeeCategory.YAHTZEE] shouldBe 0
    yahtzeeScratchVm.uiState.value.game.players[0]
      .scores
      .containsKey(YahtzeeCategory.SIXES) shouldBe false
    yahtzeeScratchVm.uiState.value.game.players[0]
      .scores
      .containsKey(YahtzeeCategory.CHANCE) shouldBe false
    yahtzeeScratchVm.uiState.value.botStatusText shouldBe null
  }

  @Test
  fun instantModeAllAdvancedGameCompletesStartGameAndPlayAgainOffMainWithNoCommentary() = runTest {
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
        botRandom = Random(71),
        botDecisionRandom = Random(72),
        strategyResolver = checkingResolver,
        decisionDispatcher = recordingDispatcher,
        nextDie = { dieRng.nextInt(1, 7) },
      )
    advanceUntilIdle()
    viewModel.setBotExecutionActive(true)

    val allTemperamentProfiles = BotTemperament.entries.map(BotProfile::Temperament).toSet()

    // 1. Start Game with 4 Advanced bots -> enters BLANK_BOARD, simulates off-Main, lands on
    //    GAME_OVER with all 13 boxes filled and botStatusText == null.
    viewModel.removeSetupPlayer(0)
    repeat(BotTemperament.entries.size) { viewModel.addSetupBot(BotIntelligence.ADVANCED) }
    viewModel.startGameFromSetup()

    val startBlank = viewModel.uiState.value
    startBlank.game.phase shouldBe GamePhase.PLAYING
    startBlank.game.players.all { it.type == PlayerType.Bot(BotIntelligence.ADVANCED) } shouldBe
      true
    startBlank.game.players.all { it.scores.isEmpty() } shouldBe true
    startBlank.instantBotVisualState shouldBe InstantBotVisualState.BLANK_BOARD
    startBlank.botStatusText shouldBe null

    runCurrent()

    val game1 = viewModel.uiState.value
    game1.game.phase shouldBe GamePhase.GAME_OVER
    game1.game.players.size shouldBe BotTemperament.entries.size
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

    val game1Profiles = persistence.savedSessions.last().botProfiles
    game1Profiles.keys shouldBe (0 until BotTemperament.entries.size).toSet()
    game1Profiles.values.toSet() shouldBe allTemperamentProfiles

    // 2. Play Again -> enters HOLD_PREVIOUS keeping game 1's Final Scores steady, blocks
    //    duplicate taps, simulates off-Main, and swaps atomically to a fresh GAME_OVER.
    val decisionCountBeforePlayAgain = decisionCount
    viewModel.playAgain()

    val holdPrevious = viewModel.uiState.value
    holdPrevious.game.phase shouldBe GamePhase.GAME_OVER
    holdPrevious.game.players shouldBe game1.game.players
    holdPrevious.instantBotVisualState shouldBe InstantBotVisualState.HOLD_PREVIOUS
    holdPrevious.botStatusText shouldBe null

    // Duplicate Play Again tap while in flight is ignored.
    viewModel.playAgain()
    runCurrent()

    val game2 = viewModel.uiState.value
    game2.game.phase shouldBe GamePhase.GAME_OVER
    game2.game.players.size shouldBe BotTemperament.entries.size
    game2.game.players.all { it.isComplete } shouldBe true
    game2.game.players.all { it.scores.size == YahtzeeCategory.entries.size } shouldBe true
    game2.game.players shouldNotBe game1.game.players
    game2.instantBotVisualState shouldBe InstantBotVisualState.NONE
    game2.lastScoredCells shouldBe emptyList()
    game2.scoreEventSequence shouldBe 0
    game2.botHandoffFeedbackSequence shouldBe 0
    game2.botStatusText shouldBe null
    recordingDispatcher.dispatchCount shouldBe 2
    allDecisionsRanOffMain shouldBe true
    (decisionCount > decisionCountBeforePlayAgain) shouldBe true

    val game2Profiles = persistence.savedSessions.last().botProfiles
    game2Profiles.keys shouldBe (0 until BotTemperament.entries.size).toSet()
    game2Profiles.values.toSet() shouldBe allTemperamentProfiles
    game2Profiles shouldNotBe game1Profiles
  }
}
