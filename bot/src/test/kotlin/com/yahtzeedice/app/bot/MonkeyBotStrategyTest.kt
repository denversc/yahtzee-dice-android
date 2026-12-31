package com.yahtzeedice.app.bot

import com.yahtzeedice.app.engine.BotIntelligence
import com.yahtzeedice.app.engine.PlayerType
import com.yahtzeedice.app.engine.SetupPlayer
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeRules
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
  fun rollCountThreeAlwaysReturnsScoreWithoutDrawingHoldMask() {
    val state =
      playingState(
        dice = listOf(2, 2, 4, 5, 6),
        rollCount = YahtzeeRules.MAX_ROLLS_PER_TURN,
        intelligence = BotIntelligence.MONKEY,
      )

    val random = Random(123)
    repeat(500) {
      val decision = MonkeyBotStrategy.decide(state, random)
      val score = decision.shouldBeInstanceOf<BotDecision.Score>()
      state.eligibleScores.keys shouldContain score.category
    }

    // With a scripted Random, roll 3 only draws once for category choice.
    val scripted = ScriptedRandom(intSequence = listOf(0).iterator())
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
            state = YahtzeeRules.setHeld(state, decision.targetHeld)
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
    val state =
      playingState(
        dice = listOf(1, 1, 2, 4, 6),
        rollCount = YahtzeeRules.MAX_ROLLS_PER_TURN,
        open = positiveOpen + zeroOpen,
        intelligence = BotIntelligence.MONKEY,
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
    val state =
      playingState(
        dice = listOf(1, 2, 3, 5, 6),
        rollCount = YahtzeeRules.MAX_ROLLS_PER_TURN,
        open = zeroOnlyOpen,
        intelligence = BotIntelligence.MONKEY,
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
    val zeroOnlyOpen =
      setOf(
        YahtzeeCategory.THREE_OF_A_KIND,
        YahtzeeCategory.FOUR_OF_A_KIND,
        YahtzeeCategory.FULL_HOUSE,
        YahtzeeCategory.SMALL_STRAIGHT,
        YahtzeeCategory.LARGE_STRAIGHT,
        YahtzeeCategory.YAHTZEE,
      )
    val baseState =
      playingState(
        dice = listOf(1, 2, 3, 5, 6),
        rollCount = 1,
        open = zeroOnlyOpen,
        intelligence = BotIntelligence.MONKEY,
      )

    val random = Random(555)
    for (rollCount in 1 until YahtzeeRules.MAX_ROLLS_PER_TURN) {
      val state = baseState.copy(rollCount = rollCount)
      val observedHoldCounts = mutableSetOf<Int>()
      repeat(500) {
        val holdAndRoll =
          MonkeyBotStrategy.decide(state, random).shouldBeInstanceOf<BotDecision.HoldAndRoll>()
        observedHoldCounts += holdAndRoll.targetHeld.count { it }
      }
      observedHoldCounts shouldContainAll listOf(0, 1, 2, 3, 4)
    }

    // Scripted Random confirms shouldStopRolling isn't consulted when only 0s are open and rolls
    // remain; it draws a single bitmask via nextInt(31).
    val scriptedHold = ScriptedRandom(intSequence = listOf(0b01001).iterator())
    MonkeyBotStrategy.decide(baseState.copy(rollCount = 2), scriptedHold) shouldBe
      BotDecision.HoldAndRoll(listOf(true, false, false, true, false))
    scriptedHold.intCalls shouldBe 1
    scriptedHold.intBounds shouldBe listOf(31)
    scriptedHold.booleanCalls shouldBe 0
  }

  @Test
  fun directBitmaskSamplesAll31NonFullMasksUniformlyAndSupportsUnholdingOnRoll2() {
    val zeroOnlyState =
      playingState(
        dice = listOf(1, 2, 3, 5, 6),
        rollCount = 1,
        open = setOf(YahtzeeCategory.YAHTZEE),
        intelligence = BotIntelligence.MONKEY,
      )

    val maskHistogram = IntArray(1 shl YahtzeeRules.DICE_COUNT)
    val trials = 31_000
    val random = Random(100)
    repeat(trials) {
      val decision =
        MonkeyBotStrategy.decide(zeroOnlyState, random)
          .shouldBeInstanceOf<BotDecision.HoldAndRoll>()
      val mask =
        decision.targetHeld.foldIndexed(0) { index, acc, isHeld ->
          if (isHeld) acc or (1 shl index) else acc
        }
      maskHistogram[mask] += 1
    }

    // Mask 31 (all 5 held) must never be emitted; each of the 31 valid masks averages 1,000 draws.
    maskHistogram[31] shouldBe 0
    for (mask in 0 until 31) {
      maskHistogram[mask] shouldBeInRange 850..1_150
    }

    // Roll 2 with dice 0, 1, 2 currently held: verify unholding previously held dice happens.
    val roll2State =
      playingState(
        dice = listOf(1, 2, 3, 4, 5),
        rollCount = 2,
        held = listOf(true, true, true, false, false),
        intelligence = BotIntelligence.MONKEY,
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
  fun directBitmaskDecodesBitsLeftToRightInSingleRngDraw() {
    val state =
      playingState(
        dice = listOf(3, 3, 4, 5, 6),
        rollCount = 1,
        intelligence = BotIntelligence.MONKEY,
      )

    val cases =
      listOf(
        0b00000 to listOf(false, false, false, false, false),
        0b10101 to listOf(true, false, true, false, true),
        0b01111 to listOf(true, true, true, true, false),
        0b11110 to listOf(false, true, true, true, true),
      )

    for ((mask, expectedHeld) in cases) {
      val scripted = ScriptedRandom(intSequence = listOf(1, mask).iterator())
      MonkeyBotStrategy.decide(state, scripted) shouldBe BotDecision.HoldAndRoll(expectedHeld)
      scripted.intCalls shouldBe 2
      scripted.intBounds shouldBe listOf(3, 31)
      scripted.booleanCalls shouldBe 0
    }
  }
}
