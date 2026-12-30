package com.yahtzeedice.app.bot

import com.yahtzeedice.app.engine.BotIntelligence
import com.yahtzeedice.app.engine.GamePhase
import com.yahtzeedice.app.engine.PlayerScorecard
import com.yahtzeedice.app.engine.PlayerType
import com.yahtzeedice.app.engine.SetupPlayer
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeGameState
import com.yahtzeedice.app.engine.YahtzeeRules
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.ints.shouldBeInRange
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlin.math.abs
import kotlin.random.Random
import org.junit.Test

class MonkeyBotStrategyTest {

  @Test
  fun holdAndRollRejectsInvalidSizesAndAllFiveHeld() {
    shouldThrow<IllegalArgumentException> { BotDecision.HoldAndRoll(emptyList()) }
    shouldThrow<IllegalArgumentException> {
      BotDecision.HoldAndRoll(listOf(false, false, false, false))
    }
    shouldThrow<IllegalArgumentException> {
      BotDecision.HoldAndRoll(listOf(false, false, false, false, false, false))
    }
    shouldThrow<IllegalArgumentException> {
      BotDecision.HoldAndRoll(listOf(true, true, true, true, true))
    }

    val noneHeld = BotDecision.HoldAndRoll(listOf(false, false, false, false, false))
    noneHeld.targetHeld shouldBe listOf(false, false, false, false, false)

    val fourHeld = BotDecision.HoldAndRoll(listOf(true, true, true, true, false))
    fourHeld.targetHeld shouldBe listOf(true, true, true, true, false)
  }

  @Test
  fun decideValidatesGamePhaseRollCountPlayerAndOpenCategories() {
    val botPlayer = PlayerScorecard(name = "Bot 1", type = PlayerType.Bot(BotIntelligence.MONKEY))
    val basePlaying =
      YahtzeeGameState(
        phase = GamePhase.PLAYING,
        players = listOf(botPlayer),
        currentPlayerIndex = 0,
        dice = listOf(1, 2, 3, 4, 5),
        rollCount = 1,
      )

    shouldThrow<IllegalArgumentException> {
      MonkeyBotStrategy.decide(basePlaying.copy(phase = GamePhase.SETUP), Random(1))
    }
    shouldThrow<IllegalArgumentException> {
      MonkeyBotStrategy.decide(basePlaying.copy(phase = GamePhase.GAME_OVER), Random(1))
    }
    shouldThrow<IllegalArgumentException> {
      MonkeyBotStrategy.decide(basePlaying.copy(rollCount = 0), Random(1))
    }
    shouldThrow<IllegalArgumentException> {
      MonkeyBotStrategy.decide(
        basePlaying.copy(rollCount = YahtzeeRules.MAX_ROLLS_PER_TURN + 1),
        Random(1),
      )
    }
    shouldThrow<IllegalArgumentException> {
      MonkeyBotStrategy.decide(basePlaying.copy(currentPlayerIndex = 1), Random(1))
    }

    val completedPlayer = botPlayer.copy(scores = YahtzeeCategory.entries.associateWith { 0 })
    shouldThrow<IllegalArgumentException> {
      MonkeyBotStrategy.decide(basePlaying.copy(players = listOf(completedPlayer)), Random(1))
    }
  }

  @Test
  fun rollCountThreeAlwaysReturnsScoreWithoutDrawingHoldBooleans() {
    val state =
      YahtzeeGameState(
        phase = GamePhase.PLAYING,
        players =
          listOf(PlayerScorecard(name = "Bot 1", type = PlayerType.Bot(BotIntelligence.MONKEY))),
        currentPlayerIndex = 0,
        dice = listOf(2, 2, 4, 5, 6),
        rollCount = YahtzeeRules.MAX_ROLLS_PER_TURN,
      )

    val random = Random(123)
    repeat(500) {
      val decision = MonkeyBotStrategy.decide(state, random)
      val score = decision.shouldBeInstanceOf<BotDecision.Score>()
      state.eligibleScores.keys shouldContain score.category
    }

    // With a scripted Random that fails on any nextBoolean() call, roll 3 still scores cleanly.
    val scripted =
      ScriptedRandom(
        intSequence = listOf(0).iterator(),
        booleanSequence = emptyList<Boolean>().iterator(),
      )
    val decision = MonkeyBotStrategy.decide(state, scripted)
    decision.shouldBeInstanceOf<BotDecision.Score>()
    scripted.booleanCalls shouldBe 0
    scripted.intCalls shouldBe 1
  }

  @Test
  fun rollCountDistributionIsOneThirdEachAcross30000Turns() {
    val totalTurns = 30_000
    val rollCountHistogram = IntArray(YahtzeeRules.MAX_ROLLS_PER_TURN + 1)
    val random = Random(42)

    val initialPlaying =
      YahtzeeRules.startNewGame(
        listOf(SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.MONKEY))),
      )

    repeat(totalTurns) {
      var state = YahtzeeRules.roll(initialPlaying) { random.nextInt(1, 7) }
      while (true) {
        when (val decision = MonkeyBotStrategy.decide(state, random)) {
          is BotDecision.Score -> {
            rollCountHistogram[state.rollCount] += 1
            break
          }
          is BotDecision.HoldAndRoll -> {
            state = applyTargetHeld(state, decision.targetHeld)
            state = YahtzeeRules.roll(state) { random.nextInt(1, 7) }
          }
        }
      }
    }

    rollCountHistogram[0] shouldBe 0
    val totalRecorded = rollCountHistogram[1] + rollCountHistogram[2] + rollCountHistogram[3]
    totalRecorded shouldBe totalTurns

    val expectedProportion = 1.0 / 3.0
    val tolerance = 0.015
    for (rolls in 1..YahtzeeRules.MAX_ROLLS_PER_TURN) {
      val observedProportion = rollCountHistogram[rolls].toDouble() / totalTurns
      (abs(observedProportion - expectedProportion) < tolerance) shouldBe true
    }
  }

  @Test
  fun nonZeroCategorySelectionNeverPicksZeroWhenPositiveCategoryExistsAndIsUniform() {
    // Dice [1, 1, 2, 4, 6]:
    // Positive open: ONES (2), TWOS (2), FOURS (4)
    // Zero open: THREES (0), FIVES (0), FULL_HOUSE (0), YAHTZEE (0)
    val positiveOpen = setOf(YahtzeeCategory.ONES, YahtzeeCategory.TWOS, YahtzeeCategory.FOURS)
    val zeroOpen =
      setOf(
        YahtzeeCategory.THREES,
        YahtzeeCategory.FIVES,
        YahtzeeCategory.FULL_HOUSE,
        YahtzeeCategory.YAHTZEE,
      )
    val alreadyScored =
      (YahtzeeCategory.entries.toSet() - positiveOpen - zeroOpen).associateWith { 10 }

    val state =
      YahtzeeGameState(
        phase = GamePhase.PLAYING,
        players =
          listOf(
            PlayerScorecard(
              name = "Bot 1",
              scores = alreadyScored,
              type = PlayerType.Bot(BotIntelligence.MONKEY),
            ),
          ),
        currentPlayerIndex = 0,
        dice = listOf(1, 1, 2, 4, 6),
        rollCount = YahtzeeRules.MAX_ROLLS_PER_TURN,
      )

    positiveOpen.forEach { (state.eligibleScores[it]!! > 0) shouldBe true }
    zeroOpen.forEach { state.eligibleScores[it] shouldBe 0 }

    val counts = mutableMapOf<YahtzeeCategory, Int>()
    val trials = 9_000
    val random = Random(99)
    repeat(trials) {
      val decision = MonkeyBotStrategy.decide(state, random).shouldBeInstanceOf<BotDecision.Score>()
      positiveOpen shouldContain decision.category
      counts[decision.category] = (counts[decision.category] ?: 0) + 1
    }

    counts.keys shouldBe positiveOpen
    positiveOpen.forEach { category -> counts.getValue(category) shouldBeInRange 2_750..3_250 }
  }

  @Test
  fun nonZeroCategorySelectionFallsBackUniformlyToAllOpenWhenEveryOpenCategoryScoresZero() {
    // Dice [1, 2, 3, 5, 6] scores 0 on all six open lower categories below.
    val zeroOnlyOpen =
      setOf(
        YahtzeeCategory.THREE_OF_A_KIND,
        YahtzeeCategory.FOUR_OF_A_KIND,
        YahtzeeCategory.FULL_HOUSE,
        YahtzeeCategory.SMALL_STRAIGHT,
        YahtzeeCategory.LARGE_STRAIGHT,
        YahtzeeCategory.YAHTZEE,
      )
    val alreadyScored = (YahtzeeCategory.entries.toSet() - zeroOnlyOpen).associateWith { 5 }

    val state =
      YahtzeeGameState(
        phase = GamePhase.PLAYING,
        players =
          listOf(
            PlayerScorecard(
              name = "Bot 1",
              scores = alreadyScored,
              type = PlayerType.Bot(BotIntelligence.MONKEY),
            ),
          ),
        currentPlayerIndex = 0,
        dice = listOf(1, 2, 3, 5, 6),
        rollCount = YahtzeeRules.MAX_ROLLS_PER_TURN,
      )

    state.eligibleScores.keys shouldBe zeroOnlyOpen
    state.eligibleScores.values.all { it == 0 } shouldBe true

    val counts = mutableMapOf<YahtzeeCategory, Int>()
    val trials = 6_000
    val random = Random(77)
    repeat(trials) {
      val decision = MonkeyBotStrategy.decide(state, random).shouldBeInstanceOf<BotDecision.Score>()
      zeroOnlyOpen shouldContain decision.category
      counts[decision.category] = (counts[decision.category] ?: 0) + 1
    }

    counts.keys shouldBe zeroOnlyOpen
    zeroOnlyOpen.forEach { category -> counts.getValue(category) shouldBeInRange 850..1_150 }
  }

  @Test
  fun mustRerollInsteadOfScoringZeroWhenRollsRemain() {
    // Dice [1, 2, 3, 5, 6] scores 0 on all remaining open categories.
    val zeroOnlyOpen =
      setOf(
        YahtzeeCategory.THREE_OF_A_KIND,
        YahtzeeCategory.FOUR_OF_A_KIND,
        YahtzeeCategory.FULL_HOUSE,
        YahtzeeCategory.SMALL_STRAIGHT,
        YahtzeeCategory.LARGE_STRAIGHT,
        YahtzeeCategory.YAHTZEE,
      )
    val alreadyScored = (YahtzeeCategory.entries.toSet() - zeroOnlyOpen).associateWith { 5 }
    val baseState =
      YahtzeeGameState(
        phase = GamePhase.PLAYING,
        players =
          listOf(
            PlayerScorecard(
              name = "Bot 1",
              scores = alreadyScored,
              type = PlayerType.Bot(BotIntelligence.MONKEY),
            ),
          ),
        currentPlayerIndex = 0,
        dice = listOf(1, 2, 3, 5, 6),
        rollCount = 1,
      )

    // Across 500 draws at rollCount = 1 and rollCount = 2, Monkey never accepts 0 while rolls
    // remain, and uses the normal random hold sampling (covering 0..4 held dice).
    val random = Random(555)
    for (rollCount in 1 until YahtzeeRules.MAX_ROLLS_PER_TURN) {
      val state = baseState.copy(rollCount = rollCount)
      val observedHoldCounts = mutableSetOf<Int>()
      repeat(500) {
        val decision = MonkeyBotStrategy.decide(state, random)
        val holdAndRoll = decision.shouldBeInstanceOf<BotDecision.HoldAndRoll>()
        observedHoldCounts += holdAndRoll.targetHeld.count { it }
      }
      observedHoldCounts shouldContainAll listOf(0, 1, 2, 3, 4)
    }

    // Scripted Random that never permits nextInt() confirms shouldStopRolling isn't consulted when
    // only 0s are open and rolls remain; it goes straight to the 50/50 hold draw.
    val scriptedHold =
      ScriptedRandom(
        intSequence = emptyList<Int>().iterator(),
        booleanSequence = listOf(true, false, false, true, false).iterator(),
      )
    MonkeyBotStrategy.decide(baseState.copy(rollCount = 2), scriptedHold) shouldBe
      BotDecision.HoldAndRoll(listOf(true, false, false, true, false))
    scriptedHold.intCalls shouldBe 0
    scriptedHold.booleanCalls shouldBe YahtzeeRules.DICE_COUNT

    // If all MAX_HOLD_ATTEMPTS yield all 5 held, safely falls back to scoring a 0 category.
    val allTenHeld = List(MonkeyBotStrategy.MAX_HOLD_ATTEMPTS * YahtzeeRules.DICE_COUNT) { true }
    val scriptedFallback =
      ScriptedRandom(
        intSequence = listOf(0).iterator(),
        booleanSequence = allTenHeld.iterator(),
      )
    val fallbackDecision = MonkeyBotStrategy.decide(baseState.copy(rollCount = 1), scriptedFallback)
    val fallbackScore = fallbackDecision.shouldBeInstanceOf<BotDecision.Score>()
    zeroOnlyOpen shouldContain fallbackScore.category
    scriptedFallback.booleanCalls shouldBe
      MonkeyBotStrategy.MAX_HOLD_ATTEMPTS * YahtzeeRules.DICE_COUNT
  }

  @Test
  fun holdSamplingNeverHoldsAllFiveAndCoversZeroThroughFourHeldAndUnholdingOnRoll2() {
    val roll1State =
      YahtzeeGameState(
        phase = GamePhase.PLAYING,
        players =
          listOf(PlayerScorecard(name = "Bot 1", type = PlayerType.Bot(BotIntelligence.MONKEY))),
        currentPlayerIndex = 0,
        dice = listOf(1, 2, 3, 4, 5),
        held = YahtzeeRules.INITIAL_HELD,
        rollCount = 1,
      )

    val observedHoldCounts = mutableSetOf<Int>()
    val random = Random(100)
    repeat(1_000) {
      val decision = MonkeyBotStrategy.decide(roll1State, random)
      if (decision is BotDecision.HoldAndRoll) {
        val heldCount = decision.targetHeld.count { it }
        heldCount shouldBeInRange 0..(YahtzeeRules.DICE_COUNT - 1)
        observedHoldCounts += heldCount
      }
    }
    observedHoldCounts shouldContainAll listOf(0, 1, 2, 3, 4)

    // Roll 2 with dice 0, 1, 2 currently held: verify unholding previously held dice happens.
    val roll2State =
      roll1State.copy(
        rollCount = 2,
        held = listOf(true, true, true, false, false),
      )
    var sawUnholdOfPreviouslyHeldDie = false
    var sawNewHoldOfPreviouslyUnheldDie = false
    repeat(500) {
      val decision = MonkeyBotStrategy.decide(roll2State, random)
      if (decision is BotDecision.HoldAndRoll) {
        decision.targetHeld.any { !it } shouldBe true
        if ((0..2).any { !decision.targetHeld[it] }) {
          sawUnholdOfPreviouslyHeldDie = true
        }
        if ((3..4).any { decision.targetHeld[it] }) {
          sawNewHoldOfPreviouslyUnheldDie = true
        }
      }
    }
    sawUnholdOfPreviouslyHeldDie shouldBe true
    sawNewHoldOfPreviouslyUnheldDie shouldBe true
  }

  @Test
  fun holdRejectionSamplingSucceedsOnTenthAttemptAfterNineAllHeldAttempts() {
    val state =
      YahtzeeGameState(
        phase = GamePhase.PLAYING,
        players =
          listOf(PlayerScorecard(name = "Bot 1", type = PlayerType.Bot(BotIntelligence.MONKEY))),
        currentPlayerIndex = 0,
        dice = listOf(3, 3, 4, 5, 6),
        rollCount = 1,
      )

    val nineAllHeldAttempts =
      List((MonkeyBotStrategy.MAX_HOLD_ATTEMPTS - 1) * YahtzeeRules.DICE_COUNT) { true }
    val tenthAttempt = listOf(true, true, true, true, false)
    val scripted =
      ScriptedRandom(
        // nextInt(3) -> 1 (do not stop on roll 1)
        intSequence = listOf(1).iterator(),
        booleanSequence = (nineAllHeldAttempts + tenthAttempt).iterator(),
      )

    val decision = MonkeyBotStrategy.decide(state, scripted)
    decision shouldBe BotDecision.HoldAndRoll(tenthAttempt)
    scripted.booleanCalls shouldBe MonkeyBotStrategy.MAX_HOLD_ATTEMPTS * YahtzeeRules.DICE_COUNT
    scripted.intCalls shouldBe 1
  }

  @Test
  fun holdRejectionSamplingFallsBackToScoreAfterTenAllHeldAttempts() {
    val state =
      YahtzeeGameState(
        phase = GamePhase.PLAYING,
        players =
          listOf(PlayerScorecard(name = "Bot 1", type = PlayerType.Bot(BotIntelligence.MONKEY))),
        currentPlayerIndex = 0,
        dice = listOf(5, 5, 5, 2, 3),
        rollCount = 1,
      )

    val tenAllHeldAttempts =
      List(MonkeyBotStrategy.MAX_HOLD_ATTEMPTS * YahtzeeRules.DICE_COUNT) { true }
    // Append an 11th attempt with false to verify the strategy stops strictly at MAX_HOLD_ATTEMPTS.
    val unusedEleventhAttempt = listOf(false, false, false, false, false)
    val scripted =
      ScriptedRandom(
        // 1st nextInt(3) -> 1 (continue rolling)
        // 2nd nextInt(positiveCategories.size) -> 0 (pick first positive eligible category)
        intSequence = listOf(1, 0).iterator(),
        booleanSequence = (tenAllHeldAttempts + unusedEleventhAttempt).iterator(),
      )

    val expectedCategory = state.eligibleScores.entries.first { it.value > 0 }.key

    val decision = MonkeyBotStrategy.decide(state, scripted)
    decision shouldBe BotDecision.Score(expectedCategory)
    scripted.booleanCalls shouldBe MonkeyBotStrategy.MAX_HOLD_ATTEMPTS * YahtzeeRules.DICE_COUNT
    scripted.intCalls shouldBe 2
  }

  @Test
  fun decideOneArgOverloadDelegatesToDefaultRandomAndSupportsSamConversion() {
    val state =
      YahtzeeGameState(
        phase = GamePhase.PLAYING,
        players =
          listOf(PlayerScorecard(name = "Bot 1", type = PlayerType.Bot(BotIntelligence.MONKEY))),
        currentPlayerIndex = 0,
        dice = listOf(1, 2, 3, 4, 5),
        rollCount = YahtzeeRules.MAX_ROLLS_PER_TURN,
      )

    val decision = MonkeyBotStrategy.decide(state)
    val score = decision.shouldBeInstanceOf<BotDecision.Score>()
    state.eligibleScores.keys shouldContain score.category

    var capturedRandom: Random? = null
    val customStrategy = BotStrategy { _, random ->
      capturedRandom = random
      BotDecision.Score(YahtzeeCategory.CHANCE)
    }
    customStrategy.decide(state) shouldBe BotDecision.Score(YahtzeeCategory.CHANCE)
    capturedRandom shouldBe Random.Default
  }

  @Test
  fun full13RoundSingleBotGameCompletesCleanly() {
    val players = listOf(SetupPlayer("Solo Bot", PlayerType.Bot(BotIntelligence.MONKEY)))
    val result = runFullBotGame(players, Random(2026))

    result.finalState.phase shouldBe GamePhase.GAME_OVER
    result.turnsScored shouldBe YahtzeeCategory.entries.size
    result.finalState.canUndo shouldBe false

    val scorecard = result.finalState.players.single()
    scorecard.isComplete shouldBe true
    scorecard.scores.keys shouldBe YahtzeeCategory.entries.toSet()
    scorecard.scores.values.all { it >= 0 } shouldBe true
    scorecard.grandTotal shouldBe scorecard.upperTotal + scorecard.lowerSubtotal
  }

  @Test
  fun full13RoundSixBotGameCompletesCleanlyAcrossAllIntelligenceTiers() {
    val players =
      List(YahtzeeRules.MAX_PLAYERS) { idx ->
        SetupPlayer(
          name = "Bot ${idx + 1}",
          type = PlayerType.Bot(BotIntelligence.entries[idx % BotIntelligence.entries.size]),
        )
      }
    val result = runFullBotGame(players, Random(9001))

    result.finalState.phase shouldBe GamePhase.GAME_OVER
    result.turnsScored shouldBe YahtzeeRules.MAX_PLAYERS * YahtzeeCategory.entries.size
    result.finalState.canUndo shouldBe false
    result.finalState.players.size shouldBe YahtzeeRules.MAX_PLAYERS
    result.finalState.players.forEach { scorecard ->
      scorecard.isComplete shouldBe true
      scorecard.scores.keys shouldBe YahtzeeCategory.entries.toSet()
      scorecard.scores.values.all { it >= 0 } shouldBe true
      scorecard.grandTotal shouldBe scorecard.upperTotal + scorecard.lowerSubtotal
    }
  }

  private data class SimulatedGameResult(
    val finalState: YahtzeeGameState,
    val turnsScored: Int,
  )

  private fun runFullBotGame(
    players: List<SetupPlayer>,
    random: Random,
  ): SimulatedGameResult {
    var state = YahtzeeRules.startNewGame(players)
    var turnsScored = 0

    while (state.phase == GamePhase.PLAYING) {
      state = YahtzeeRules.roll(state) { random.nextInt(1, 7) }
      state.rollCount shouldBe 1

      var turnComplete = false
      while (!turnComplete) {
        val intelligence = requireNotNull(state.currentPlayer?.botIntelligence)
        val strategy = BotStrategies.forIntelligence(intelligence)
        when (val decision = strategy.decide(state, random)) {
          is BotDecision.HoldAndRoll -> {
            val previousRollCount = state.rollCount
            state = applyTargetHeld(state, decision.targetHeld)
            state.held shouldBe decision.targetHeld
            state = YahtzeeRules.roll(state) { random.nextInt(1, 7) }
            state.rollCount shouldBe previousRollCount + 1
          }
          is BotDecision.Score -> {
            state.eligibleScores.keys shouldContain decision.category
            state = YahtzeeRules.scoreCategory(state, decision.category)
            turnsScored += 1
            turnComplete = true
          }
        }
      }
    }

    return SimulatedGameResult(finalState = state, turnsScored = turnsScored)
  }

  private fun applyTargetHeld(
    state: YahtzeeGameState,
    targetHeld: List<Boolean>,
  ): YahtzeeGameState {
    var updated = state
    for (index in 0 until YahtzeeRules.DICE_COUNT) {
      if (updated.held[index] != targetHeld[index]) {
        updated = YahtzeeRules.toggleHold(updated, index)
      }
    }
    return updated
  }

  private class ScriptedRandom(
    private val intSequence: Iterator<Int>,
    private val booleanSequence: Iterator<Boolean>,
  ) : Random() {
    var booleanCalls: Int = 0
      private set

    var intCalls: Int = 0
      private set

    override fun nextBits(bitCount: Int): Int {
      error("Unexpected nextBits($bitCount) call")
    }

    override fun nextInt(until: Int): Int {
      intCalls += 1
      val next = intSequence.next()
      require(next in 0 until until) { "Scripted int $next out of 0..<$until" }
      return next
    }

    override fun nextBoolean(): Boolean {
      booleanCalls += 1
      return booleanSequence.next()
    }
  }
}
