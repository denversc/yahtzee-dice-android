package com.yahtzeedice.app.ui

import com.yahtzeedice.app.bot.BotIntent
import com.yahtzeedice.app.bot.BotProfile
import com.yahtzeedice.app.bot.IntermediateTemperament
import com.yahtzeedice.app.data.AppSettings
import com.yahtzeedice.app.data.BotSettings
import com.yahtzeedice.app.data.GameSession
import com.yahtzeedice.app.data.PersistedData
import com.yahtzeedice.app.engine.BotIntelligence
import com.yahtzeedice.app.engine.GamePhase
import com.yahtzeedice.app.engine.PlayerScorecard
import com.yahtzeedice.app.engine.PlayerType
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeGameState
import com.yahtzeedice.app.engine.YahtzeeRules
import com.yahtzeedice.app.ui.bot.CuratedBotIntentFormatter
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import kotlin.random.Random
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class YahtzeeViewModelIntermediateBotTest {

  @get:Rule val mainDispatcherRule = MainDispatcherRule()

  @Test
  fun intermediateTemperamentsAreDealtUniquelyPersistedAndHonoredAcrossRestartAndPlayAgain() =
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

      // Configure 6 Intermediate bots (4+ seats) in Setup and start a game.
      viewModel.removeSetupPlayer(0)
      repeat(YahtzeeRules.MAX_PLAYERS) {
        viewModel.addSetupBot(BotIntelligence.INTERMEDIATE)
      }
      viewModel.startGameFromSetup()
      advanceUntilIdle()

      val allTemperamentProfiles =
        IntermediateTemperament.entries.map(BotProfile::Intermediate).toSet()
      val dealtAtStart = persistence.savedSessions.last().botProfiles
      dealtAtStart.keys shouldBe (0 until YahtzeeRules.MAX_PLAYERS).toSet()
      (0 until IntermediateTemperament.entries.size)
        .map { dealtAtStart.getValue(it) }
        .toSet() shouldBe allTemperamentProfiles
      dealtAtStart.values.toSet() shouldBe allTemperamentProfiles
      dealtAtStart.getValue(4) shouldNotBe dealtAtStart.getValue(5)

      // Play Again deals a fresh unique deck without replacement and persists it.
      viewModel.playAgain()
      advanceUntilIdle()
      val dealtAfterPlayAgain = persistence.savedSessions.last().botProfiles
      dealtAfterPlayAgain.keys shouldBe (0 until YahtzeeRules.MAX_PLAYERS).toSet()
      (0 until IntermediateTemperament.entries.size)
        .map { dealtAfterPlayAgain.getValue(it) }
        .toSet() shouldBe allTemperamentProfiles
      dealtAfterPlayAgain.values.toSet() shouldBe allTemperamentProfiles
      dealtAfterPlayAgain.getValue(4) shouldNotBe dealtAfterPlayAgain.getValue(5)
      dealtAfterPlayAgain shouldNotBe dealtAtStart

      // Round 13 exact-tie board (only SIXES open, Bot 1 at 180, Alice complete at 204; Roll 1
      // rolls [6, 6, 6, 6, 2] -> 24 ties 204-204 while rerolling the 2 has zero downside).
      // CONSERVATIVE honors LOCK_TIE and commits immediately on Roll 1, whereas default BALANCED
      // rerolls the 5th die to push for 210.
      val botScoresBeforeFinalSixes =
        mapOf(
          YahtzeeCategory.ONES to 1,
          YahtzeeCategory.TWOS to 2,
          YahtzeeCategory.THREES to 3,
          YahtzeeCategory.FOURS to 4,
          YahtzeeCategory.FIVES to 5,
          YahtzeeCategory.THREE_OF_A_KIND to 20,
          YahtzeeCategory.FOUR_OF_A_KIND to 20,
          YahtzeeCategory.FULL_HOUSE to 25,
          YahtzeeCategory.SMALL_STRAIGHT to 30,
          YahtzeeCategory.LARGE_STRAIGHT to 40,
          YahtzeeCategory.YAHTZEE to 0,
          YahtzeeCategory.CHANCE to 30,
        )
      val aliceCompleteAt204 =
        mapOf(
          YahtzeeCategory.ONES to 2,
          YahtzeeCategory.TWOS to 4,
          YahtzeeCategory.THREES to 6,
          YahtzeeCategory.FOURS to 8,
          YahtzeeCategory.FIVES to 10,
          YahtzeeCategory.SIXES to 12,
          YahtzeeCategory.THREE_OF_A_KIND to 22,
          YahtzeeCategory.FOUR_OF_A_KIND to 25,
          YahtzeeCategory.FULL_HOUSE to 25,
          YahtzeeCategory.SMALL_STRAIGHT to 30,
          YahtzeeCategory.LARGE_STRAIGHT to 40,
          YahtzeeCategory.YAHTZEE to 0,
          YahtzeeCategory.CHANCE to 20,
        )
      val restoredGame =
        YahtzeeGameState(
          phase = GamePhase.PLAYING,
          players =
            listOf(
              PlayerScorecard(
                name = "Bot 1",
                scores = botScoresBeforeFinalSixes,
                type = PlayerType.Bot(BotIntelligence.INTERMEDIATE),
                colorIndex = 0,
              ),
              PlayerScorecard(
                name = "Alice",
                scores = aliceCompleteAt204,
                type = PlayerType.Human,
                colorIndex = 1,
              ),
            ),
          currentPlayerIndex = 0,
          rollCount = 0,
        )
      val conservativeProfile = BotProfile.Intermediate(IntermediateTemperament.CONSERVATIVE)
      val conservativeRolls = ArrayDeque(listOf(6, 6, 6, 6, 2))
      val restoredPersistence =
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
          persistence = restoredPersistence,
          botTurnTiming = timing,
          decisionDispatcher = mainDispatcherRule.dispatcher,
          nextDie = { conservativeRolls.removeFirst() },
        )
      advanceUntilIdle()

      conservativeVm.setBotExecutionActive(true)
      advanceTimeBy(timing.turnStartDelayMs + timing.postSnappedRollDelayMs)
      runCurrent()

      conservativeVm.uiState.value.game.phase shouldBe GamePhase.GAME_OVER
      conservativeVm.uiState.value.game.players[0].scores[YahtzeeCategory.SIXES] shouldBe 24
      conservativeVm.uiState.value.game.players[0].grandTotal shouldBe 204
      restoredPersistence.savedSessions.last().botProfiles shouldBe mapOf(0 to conservativeProfile)

      // Contrast with BALANCED on the exact same board & dice: instead of locking the tie, it
      // begins holding the four 6s to reroll the 2 for an outright win.
      val balancedRolls = ArrayDeque(listOf(6, 6, 6, 6, 2, 6))
      val balancedVm =
        createBotViewModel(
          game = restoredGame,
          botProfiles = mapOf(0 to BotProfile.Intermediate(IntermediateTemperament.BALANCED)),
          settings = AppSettings(rollAnimationEnabled = false),
          botTurnTiming = timing,
          decisionDispatcher = mainDispatcherRule.dispatcher,
          nextDie = { balancedRolls.removeFirst() },
        )
      advanceUntilIdle()

      balancedVm.setBotExecutionActive(true)
      advanceTimeBy(timing.turnStartDelayMs + timing.postSnappedRollDelayMs)
      runCurrent()

      balancedVm.uiState.value.game.phase shouldBe GamePhase.PLAYING
      balancedVm.uiState.value.game.players[0].scores.containsKey(YahtzeeCategory.SIXES) shouldBe
        false
      balancedVm.uiState.value.game.held shouldBe listOf(true, false, false, false, false)
    }

  @Test
  fun clinchUpperBonusTelegraphsAndWaitsHighSuspenseWhenAnimatedAndSkipsSuspenseWhenSnappy() =
    runTest {
      val timing = BotTurnTiming()
      // Upper subtotal = 45 (Ones=3, Twos=6, Threes=9, Fours=12, Fives=15); Roll 3 [6, 6, 6, 2, 1]
      // commits Sixes = 18 to reach 63 (+35 Upper Bonus!).
      val nearClinchScores =
        mapOf(
          YahtzeeCategory.ONES to 3,
          YahtzeeCategory.TWOS to 6,
          YahtzeeCategory.THREES to 9,
          YahtzeeCategory.FOURS to 12,
          YahtzeeCategory.FIVES to 15,
        )
      val state =
        YahtzeeGameState(
          phase = GamePhase.PLAYING,
          players =
            listOf(
              PlayerScorecard(
                name = "Bot 1",
                scores = nearClinchScores,
                type = PlayerType.Bot(BotIntelligence.INTERMEDIATE),
                colorIndex = 0,
              ),
              PlayerScorecard(name = "Alice", type = PlayerType.Human, colorIndex = 1),
            ),
          currentPlayerIndex = 0,
          dice = listOf(6, 6, 6, 2, 1),
          rollCount = 3,
          rollSequence = 3,
        )
      val animatedVm =
        createBotViewModel(
          game = state,
          botProfiles = mapOf(0 to BotProfile.Intermediate(IntermediateTemperament.BALANCED)),
          settings =
            AppSettings(
              rollAnimationEnabled = true,
              bots = BotSettings(commentaryEnabled = true),
            ),
          botTurnTiming = timing,
          botRandom = Random(7),
          decisionDispatcher = mainDispatcherRule.dispatcher,
        )
      advanceUntilIdle()

      animatedVm.setBotExecutionActive(true)
      runCurrent()
      animatedVm.onRollAnimationSettled(3)

      // After postSettleDelayMs, ClinchUpperBonus phrase appears and waits HIGH (+400 ms).
      advanceTimeBy(timing.postSettleDelayMs)
      runCurrent()
      val clinchPhrase = requireNotNull(animatedVm.uiState.value.botStatusText)
      (clinchPhrase in CuratedBotIntentFormatter.phrasesFor(BotIntent.ClinchUpperBonus)) shouldBe
        true
      animatedVm.uiState.value.game.currentPlayerIndex shouldBe 0
      animatedVm.uiState.value.game.players[0].upperSubtotal shouldBe 45

      advanceTimeBy(timing.highSuspenseDelayMs - 1)
      runCurrent()
      animatedVm.uiState.value.game.currentPlayerIndex shouldBe 0
      animatedVm.uiState.value.botStatusText shouldBe clinchPhrase

      advanceTimeBy(1)
      runCurrent()
      animatedVm.uiState.value.game.currentPlayerIndex shouldBe 1
      animatedVm.uiState.value.game.players[0].scores[YahtzeeCategory.SIXES] shouldBe 18
      animatedVm.uiState.value.game.players[0].upperSubtotal shouldBe 63
      animatedVm.uiState.value.game.players[0].upperBonus shouldBe YahtzeeRules.UPPER_BONUS_POINTS
      animatedVm.uiState.value.botStatusText shouldBe null

      // KeepSnappy: with rollAnimationEnabled = false, commits immediately after
      // postSnappedRollDelayMs with zero HIGH suspense delay.
      val snappyVm =
        createBotViewModel(
          game = state,
          botProfiles = mapOf(0 to BotProfile.Intermediate(IntermediateTemperament.BALANCED)),
          settings =
            AppSettings(
              rollAnimationEnabled = false,
              bots = BotSettings(commentaryEnabled = true),
            ),
          botTurnTiming = timing,
          botRandom = Random(7),
          decisionDispatcher = mainDispatcherRule.dispatcher,
        )
      advanceUntilIdle()

      snappyVm.setBotExecutionActive(true)
      advanceTimeBy(timing.postSnappedRollDelayMs - 1)
      runCurrent()
      snappyVm.uiState.value.game.currentPlayerIndex shouldBe 0

      advanceTimeBy(1)
      runCurrent()
      snappyVm.uiState.value.game.currentPlayerIndex shouldBe 1
      snappyVm.uiState.value.game.players[0].scores[YahtzeeCategory.SIXES] shouldBe 18
      snappyVm.uiState.value.game.players[0].upperBonus shouldBe YahtzeeRules.UPPER_BONUS_POINTS
      snappyVm.uiState.value.botStatusText shouldBe null
    }

  @Test
  fun smartDumpTelegraphsAndWaitsModerateOrHighSuspenseBeforeCommitting() = runTest {
    val timing = BotTurnTiming()

    // Case 1: Cheap Ones = 2 dump to protect Chance = 13 in early game -> SmartDump(ONES) with
    // MODERATE (+250 ms) suspense.
    val cheapDumpState =
      YahtzeeGameState(
        phase = GamePhase.PLAYING,
        players =
          listOf(
            PlayerScorecard(
              name = "Bot 1",
              scores =
                mapOf(
                  YahtzeeCategory.TWOS to 6,
                  YahtzeeCategory.FOURS to 12,
                  YahtzeeCategory.FIVES to 15,
                  YahtzeeCategory.SMALL_STRAIGHT to 30,
                  YahtzeeCategory.LARGE_STRAIGHT to 40,
                ),
              type = PlayerType.Bot(BotIntelligence.INTERMEDIATE),
              colorIndex = 0,
            ),
            PlayerScorecard(name = "Alice", type = PlayerType.Human, colorIndex = 1),
          ),
        currentPlayerIndex = 0,
        dice = listOf(1, 1, 2, 4, 5),
        rollCount = 3,
        rollSequence = 3,
      )
    val cheapDumpVm =
      createBotViewModel(
        game = cheapDumpState,
        botProfiles = mapOf(0 to BotProfile.Intermediate(IntermediateTemperament.BALANCED)),
        settings =
          AppSettings(
            rollAnimationEnabled = true,
            bots = BotSettings(commentaryEnabled = true),
          ),
        botTurnTiming = timing,
        botRandom = Random(11),
        decisionDispatcher = mainDispatcherRule.dispatcher,
      )
    advanceUntilIdle()

    cheapDumpVm.setBotExecutionActive(true)
    runCurrent()
    cheapDumpVm.onRollAnimationSettled(3)

    advanceTimeBy(timing.postSettleDelayMs)
    runCurrent()
    val onesDumpPhrase = requireNotNull(cheapDumpVm.uiState.value.botStatusText)
    (onesDumpPhrase in
      CuratedBotIntentFormatter.phrasesFor(BotIntent.SmartDump(YahtzeeCategory.ONES))) shouldBe true
    cheapDumpVm.uiState.value.game.currentPlayerIndex shouldBe 0

    advanceTimeBy(timing.moderateSuspenseDelayMs - 1)
    runCurrent()
    cheapDumpVm.uiState.value.game.currentPlayerIndex shouldBe 0
    cheapDumpVm.uiState.value.botStatusText shouldBe onesDumpPhrase

    advanceTimeBy(1)
    runCurrent()
    cheapDumpVm.uiState.value.game.currentPlayerIndex shouldBe 1
    cheapDumpVm.uiState.value.game.players[0].scores[YahtzeeCategory.ONES] shouldBe 2
    cheapDumpVm.uiState.value.game.players[0].scores.containsKey(YahtzeeCategory.SIXES) shouldBe
      false
    cheapDumpVm.uiState.value.game.players[0].scores.containsKey(YahtzeeCategory.CHANCE) shouldBe
      false
    cheapDumpVm.uiState.value.botStatusText shouldBe null

    // Case 2: Strategic zero scratch on Yahtzee instead of burning protected Chance = 12 in Round
    // 7 -> SmartDump(YAHTZEE) with HIGH (+400 ms) suspense.
    val strategicScratchState =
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
                  YahtzeeCategory.FOUR_OF_A_KIND to 20,
                ),
              type = PlayerType.Bot(BotIntelligence.INTERMEDIATE),
              colorIndex = 0,
            ),
            PlayerScorecard(name = "Alice", type = PlayerType.Human, colorIndex = 1),
          ),
        currentPlayerIndex = 0,
        dice = listOf(3, 3, 4, 1, 1),
        rollCount = 3,
        rollSequence = 3,
      )
    val strategicScratchVm =
      createBotViewModel(
        game = strategicScratchState,
        botProfiles = mapOf(0 to BotProfile.Intermediate(IntermediateTemperament.BALANCED)),
        settings =
          AppSettings(
            rollAnimationEnabled = true,
            bots = BotSettings(commentaryEnabled = true),
          ),
        botTurnTiming = timing,
        botRandom = Random(13),
        decisionDispatcher = mainDispatcherRule.dispatcher,
      )
    advanceUntilIdle()

    strategicScratchVm.setBotExecutionActive(true)
    runCurrent()
    strategicScratchVm.onRollAnimationSettled(3)

    advanceTimeBy(timing.postSettleDelayMs)
    runCurrent()
    val yahtzeeDumpPhrase = requireNotNull(strategicScratchVm.uiState.value.botStatusText)
    (yahtzeeDumpPhrase in
      CuratedBotIntentFormatter.phrasesFor(BotIntent.SmartDump(YahtzeeCategory.YAHTZEE))) shouldBe
      true
    strategicScratchVm.uiState.value.game.currentPlayerIndex shouldBe 0

    advanceTimeBy(timing.highSuspenseDelayMs - 1)
    runCurrent()
    strategicScratchVm.uiState.value.game.currentPlayerIndex shouldBe 0
    strategicScratchVm.uiState.value.botStatusText shouldBe yahtzeeDumpPhrase

    advanceTimeBy(1)
    runCurrent()
    strategicScratchVm.uiState.value.game.currentPlayerIndex shouldBe 1
    strategicScratchVm.uiState.value.game.players[0].scores[YahtzeeCategory.YAHTZEE] shouldBe 0
    strategicScratchVm.uiState.value.game.players[0]
      .scores
      .containsKey(YahtzeeCategory.SIXES) shouldBe false
    strategicScratchVm.uiState.value.botStatusText shouldBe null
  }

  @Test
  fun chaseUpperBonusTelegraphsOnHighPairAndPersistsWhileRollTumbles() = runTest {
    val timing = BotTurnTiming()
    // Roll 1: [6, 6, 1, 3, 4] -> holds pair of 6s with ChaseUpperBonus(6).
    // Roll 2 (rerolling indices 2..4): rolls 1, 2, 5 -> [6, 6, 1, 2, 5] -> keeps 6-6 (0 hold
    //   changes) and reuses the exact same ChaseUpperBonus(6) phrase while Roll 3 tumbles.
    // Roll 3 (rerolling indices 2..4): rolls 6, 6, 5 -> [6, 6, 6, 6, 5] -> commits Sixes = 24.
    val rolls = ArrayDeque(listOf(6, 6, 1, 3, 4, 1, 2, 5, 6, 6, 5))
    val botGame =
      YahtzeeGameState(
        phase = GamePhase.PLAYING,
        players =
          listOf(
            PlayerScorecard(
              name = "Bot 1",
              scores =
                mapOf(
                  YahtzeeCategory.THREE_OF_A_KIND to 20,
                  YahtzeeCategory.FOUR_OF_A_KIND to 22,
                  YahtzeeCategory.CHANCE to 20,
                ),
              type = PlayerType.Bot(BotIntelligence.INTERMEDIATE),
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
        botProfiles = mapOf(0 to BotProfile.Intermediate(IntermediateTemperament.BALANCED)),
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
    viewModel.uiState.value.game.rollCount shouldBe 1
    viewModel.uiState.value.game.dice shouldBe listOf(6, 6, 1, 3, 4)
    viewModel.uiState.value.botStatusText shouldBe null

    // Roll 1 settles -> ChaseUpperBonus(6) published before holding 6-6.
    viewModel.onRollAnimationSettled(1)
    advanceTimeBy(timing.postSettleDelayMs)
    runCurrent()
    val chasePhrase = requireNotNull(viewModel.uiState.value.botStatusText)
    (chasePhrase in CuratedBotIntentFormatter.phrasesFor(BotIntent.ChaseUpperBonus(6))) shouldBe
      true
    viewModel.uiState.value.game.held shouldBe listOf(true, false, false, false, false)

    advanceTimeBy(timing.betweenHoldTogglesDelayMs)
    runCurrent()
    viewModel.uiState.value.game.held shouldBe listOf(true, true, false, false, false)

    // Roll 2 fires with zero extra suspense (ROUTINE) and KeepDuringRoll preserves chasePhrase.
    advanceTimeBy(timing.afterHoldsBeforeRollDelayMs)
    runCurrent()
    viewModel.uiState.value.game.rollCount shouldBe 2
    viewModel.uiState.value.game.dice shouldBe listOf(6, 6, 1, 2, 5)
    viewModel.uiState.value.botStatusText shouldBe chasePhrase

    // Roll 2 settles -> keeps 6-6 (0 changed indices -> rolls immediately) and reuses phrase.
    viewModel.onRollAnimationSettled(2)
    advanceTimeBy(timing.postSettleDelayMs)
    runCurrent()
    viewModel.uiState.value.game.rollCount shouldBe 3
    viewModel.uiState.value.game.dice shouldBe listOf(6, 6, 6, 6, 5)
    viewModel.uiState.value.game.held shouldBe listOf(true, true, false, false, false)
    viewModel.uiState.value.botStatusText shouldBe chasePhrase

    // Roll 3 settles -> commits Sixes = 24 and clears commentary on handoff to Alice.
    viewModel.onRollAnimationSettled(3)
    advanceTimeBy(timing.postSettleDelayMs)
    runCurrent()
    viewModel.uiState.value.game.currentPlayerIndex shouldBe 1
    viewModel.uiState.value.game.players[0].scores[YahtzeeCategory.SIXES] shouldBe 24
    viewModel.uiState.value.botStatusText shouldBe null
  }

  @Test
  fun lateGameProtectLeadTelegraphsAndWaitsModerateSuspenseBeforeEarlyStopping() = runTest {
    val timing = BotTurnTiming()
    // Round 12 (2 turns remaining): Bot 1 has Small Straight & Large Straight open at 170
    // (projected 205); Alice has Ones & Twos open at 189 (projected 196, ceiling 201 >= 170) ->
    // PROTECT_LEAD! On Roll 1 [2, 3, 4, 5, 5], Bot 1 publishes ProtectLead and waits MODERATE
    // (+250 ms) before locking in Small Straight (30) early despite Large Straight being open.
    val botScores =
      mapOf(
        YahtzeeCategory.ONES to 2,
        YahtzeeCategory.TWOS to 4,
        YahtzeeCategory.THREES to 9,
        YahtzeeCategory.FOURS to 12,
        YahtzeeCategory.FIVES to 15,
        YahtzeeCategory.SIXES to 18,
        YahtzeeCategory.THREE_OF_A_KIND to 27,
        YahtzeeCategory.FOUR_OF_A_KIND to 28,
        YahtzeeCategory.FULL_HOUSE to 25,
        YahtzeeCategory.YAHTZEE to 0,
        YahtzeeCategory.CHANCE to 30,
      )
    val aliceScores =
      mapOf(
        YahtzeeCategory.THREES to 6,
        YahtzeeCategory.FOURS to 8,
        YahtzeeCategory.FIVES to 10,
        YahtzeeCategory.SIXES to 12,
        YahtzeeCategory.THREE_OF_A_KIND to 20,
        YahtzeeCategory.FOUR_OF_A_KIND to 20,
        YahtzeeCategory.FULL_HOUSE to 25,
        YahtzeeCategory.SMALL_STRAIGHT to 30,
        YahtzeeCategory.LARGE_STRAIGHT to 40,
        YahtzeeCategory.YAHTZEE to 0,
        YahtzeeCategory.CHANCE to 18,
      )
    val state =
      YahtzeeGameState(
        phase = GamePhase.PLAYING,
        players =
          listOf(
            PlayerScorecard(
              name = "Bot 1",
              scores = botScores,
              type = PlayerType.Bot(BotIntelligence.INTERMEDIATE),
              colorIndex = 0,
            ),
            PlayerScorecard(
              name = "Alice",
              scores = aliceScores,
              type = PlayerType.Human,
              colorIndex = 1,
            ),
          ),
        currentPlayerIndex = 0,
        rollCount = 0,
      )
    val rolls = ArrayDeque(listOf(2, 3, 4, 5, 5))
    val viewModel =
      createBotViewModel(
        game = state,
        botProfiles = mapOf(0 to BotProfile.Intermediate(IntermediateTemperament.BALANCED)),
        settings =
          AppSettings(
            rollAnimationEnabled = true,
            bots = BotSettings(commentaryEnabled = true),
          ),
        botTurnTiming = timing,
        botRandom = Random(19),
        decisionDispatcher = mainDispatcherRule.dispatcher,
        nextDie = { rolls.removeFirst() },
      )
    advanceUntilIdle()

    viewModel.setBotExecutionActive(true)
    advanceTimeBy(timing.turnStartDelayMs)
    runCurrent()
    viewModel.uiState.value.game.rollCount shouldBe 1
    viewModel.uiState.value.game.dice shouldBe listOf(2, 3, 4, 5, 5)
    viewModel.uiState.value.botStatusText shouldBe null

    viewModel.onRollAnimationSettled(1)
    advanceTimeBy(timing.postSettleDelayMs)
    runCurrent()
    val protectPhrase = requireNotNull(viewModel.uiState.value.botStatusText)
    (protectPhrase in CuratedBotIntentFormatter.phrasesFor(BotIntent.ProtectLead)) shouldBe true
    viewModel.uiState.value.game.currentPlayerIndex shouldBe 0

    advanceTimeBy(timing.moderateSuspenseDelayMs - 1)
    runCurrent()
    viewModel.uiState.value.game.currentPlayerIndex shouldBe 0
    viewModel.uiState.value.botStatusText shouldBe protectPhrase

    advanceTimeBy(1)
    runCurrent()
    viewModel.uiState.value.game.currentPlayerIndex shouldBe 1
    viewModel.uiState.value.game.players[0].scores[YahtzeeCategory.SMALL_STRAIGHT] shouldBe 30
    viewModel.uiState.value.game.players[0]
      .scores
      .containsKey(YahtzeeCategory.LARGE_STRAIGHT) shouldBe false
    viewModel.uiState.value.botStatusText shouldBe null
  }

  @Test
  fun lateGameComebackSwingTelegraphsAndEscalatesSuspenseAcrossRerolls() = runTest {
    val timing = BotTurnTiming()
    // Round 12 (2 turns remaining): Bot 1 has Full House & Sixes open at 160 (projected 193,
    // ceiling 209); Alice has Ones & Twos open at 198 (projected 205 -> deficit = 12 >= 10) ->
    // COMEBACK_SWING! Splits Two Pair [6, 6, 2, 2, 4] to chase high Sixes with ComebackSwing:
    // Roll 1 waits MODERATE (+250 ms), Roll 2 reuses the exact phrase & escalates to HIGH (+400 ms)
    // with zero hold-toggle churn (Sticky), then Roll 3 commits Sixes = 12.
    val botScores =
      mapOf(
        YahtzeeCategory.ONES to 1,
        YahtzeeCategory.TWOS to 2,
        YahtzeeCategory.THREES to 3,
        YahtzeeCategory.FOURS to 8,
        YahtzeeCategory.FIVES to 10,
        YahtzeeCategory.THREE_OF_A_KIND to 22,
        YahtzeeCategory.FOUR_OF_A_KIND to 24,
        YahtzeeCategory.SMALL_STRAIGHT to 30,
        YahtzeeCategory.LARGE_STRAIGHT to 40,
        YahtzeeCategory.YAHTZEE to 0,
        YahtzeeCategory.CHANCE to 20,
      )
    val aliceScores =
      mapOf(
        YahtzeeCategory.THREES to 6,
        YahtzeeCategory.FOURS to 8,
        YahtzeeCategory.FIVES to 10,
        YahtzeeCategory.SIXES to 12,
        YahtzeeCategory.THREE_OF_A_KIND to 22,
        YahtzeeCategory.FOUR_OF_A_KIND to 25,
        YahtzeeCategory.FULL_HOUSE to 25,
        YahtzeeCategory.SMALL_STRAIGHT to 30,
        YahtzeeCategory.LARGE_STRAIGHT to 40,
        YahtzeeCategory.YAHTZEE to 0,
        YahtzeeCategory.CHANCE to 20,
      )
    val state =
      YahtzeeGameState(
        phase = GamePhase.PLAYING,
        players =
          listOf(
            PlayerScorecard(
              name = "Bot 1",
              scores = botScores,
              type = PlayerType.Bot(BotIntelligence.INTERMEDIATE),
              colorIndex = 0,
            ),
            PlayerScorecard(
              name = "Alice",
              scores = aliceScores,
              type = PlayerType.Human,
              colorIndex = 1,
            ),
          ),
        currentPlayerIndex = 0,
        rollCount = 0,
      )
    val rolls = ArrayDeque(listOf(6, 6, 2, 2, 4, 2, 2, 4, 1, 3, 5))
    val viewModel =
      createBotViewModel(
        game = state,
        botProfiles = mapOf(0 to BotProfile.Intermediate(IntermediateTemperament.BALANCED)),
        settings =
          AppSettings(
            rollAnimationEnabled = true,
            bots = BotSettings(commentaryEnabled = true),
          ),
        botTurnTiming = timing,
        botRandom = Random(23),
        decisionDispatcher = mainDispatcherRule.dispatcher,
        nextDie = { rolls.removeFirst() },
      )
    advanceUntilIdle()

    viewModel.setBotExecutionActive(true)
    advanceTimeBy(timing.turnStartDelayMs)
    runCurrent()
    viewModel.uiState.value.game.rollCount shouldBe 1
    viewModel.uiState.value.game.dice shouldBe listOf(6, 6, 2, 2, 4)

    // Roll 1 settles -> publishes ComebackSwing phrase, holds 6-6, and waits MODERATE (+250 ms).
    viewModel.onRollAnimationSettled(1)
    advanceTimeBy(timing.postSettleDelayMs)
    runCurrent()
    val comebackPhrase = requireNotNull(viewModel.uiState.value.botStatusText)
    (comebackPhrase in CuratedBotIntentFormatter.phrasesFor(BotIntent.ComebackSwing)) shouldBe true
    viewModel.uiState.value.game.held shouldBe listOf(true, false, false, false, false)

    advanceTimeBy(timing.betweenHoldTogglesDelayMs + timing.afterHoldsBeforeRollDelayMs)
    runCurrent()
    viewModel.uiState.value.game.held shouldBe listOf(true, true, false, false, false)
    viewModel.uiState.value.game.rollCount shouldBe 1

    advanceTimeBy(timing.moderateSuspenseDelayMs - 1)
    runCurrent()
    viewModel.uiState.value.game.rollCount shouldBe 1
    viewModel.uiState.value.botStatusText shouldBe comebackPhrase

    advanceTimeBy(1)
    runCurrent()
    viewModel.uiState.value.game.rollCount shouldBe 2
    viewModel.uiState.value.game.dice shouldBe listOf(6, 6, 2, 2, 4)
    viewModel.uiState.value.botStatusText shouldBe comebackPhrase

    // Roll 2 settles -> Sticky 0-toggle hold reuses comebackPhrase and waits HIGH (+400 ms).
    viewModel.onRollAnimationSettled(2)
    advanceTimeBy(timing.postSettleDelayMs + timing.highSuspenseDelayMs - 1)
    runCurrent()
    viewModel.uiState.value.game.rollCount shouldBe 2
    viewModel.uiState.value.botStatusText shouldBe comebackPhrase

    advanceTimeBy(1)
    runCurrent()
    viewModel.uiState.value.game.rollCount shouldBe 3
    viewModel.uiState.value.game.dice shouldBe listOf(6, 6, 1, 3, 5)
    viewModel.uiState.value.botStatusText shouldBe comebackPhrase

    // Roll 3 settles -> commits Sixes = 12 and clears commentary on handoff.
    viewModel.onRollAnimationSettled(3)
    advanceTimeBy(timing.postSettleDelayMs)
    runCurrent()
    viewModel.uiState.value.game.currentPlayerIndex shouldBe 1
    viewModel.uiState.value.game.players[0].scores[YahtzeeCategory.SIXES] shouldBe 12
    viewModel.uiState.value.botStatusText shouldBe null
  }

  @Test
  fun intermediateAndAdvancedAllBotGamePlaysToCompletionWithoutAssigningAdvancedProfile() =
    runTest {
      val dieRng = Random(2026)
      val persistence = FakeGamePersistence()
      val viewModel =
        YahtzeeViewModel(
          persistence = persistence,
          botTurnTiming = FAST_BOT_TURN_TIMING,
          botRandom = Random(2026),
          botDecisionRandom = Random(6202),
          decisionDispatcher = mainDispatcherRule.dispatcher,
          nextDie = { dieRng.nextInt(1, 7) },
        )
      advanceUntilIdle()

      viewModel.setOrderRandomized(false)
      viewModel.removeSetupPlayer(0)
      viewModel.addSetupBot(BotIntelligence.INTERMEDIATE)
      viewModel.addSetupBot(BotIntelligence.ADVANCED)
      viewModel.updateSettings { it.copy(rollAnimationEnabled = false) }
      viewModel.setBotExecutionActive(true)
      viewModel.startGameFromSetup()
      advanceUntilIdle()

      val finished = viewModel.uiState.value
      finished.game.phase shouldBe GamePhase.GAME_OVER
      finished.game.players.map { it.type } shouldBe
        listOf(
          PlayerType.Bot(BotIntelligence.INTERMEDIATE),
          PlayerType.Bot(BotIntelligence.ADVANCED),
        )
      finished.game.players.all { it.isComplete } shouldBe true

      val persistedProfiles = persistence.savedSessions.last().botProfiles
      persistedProfiles.keys shouldBe setOf(0)
      (persistedProfiles[0] is BotProfile.Intermediate) shouldBe true
      persistedProfiles[1] shouldBe null
    }
}
