package com.yahtzeedice.app.bot

import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeRules
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlin.random.Random
import org.junit.Test

class BeginnerBotStrategyTest {

  private fun keepRollingRandom(): Random =
    ScriptedRandom(floatSequence = listOf(0.99f, 0.99f, 0.99f).iterator())

  private fun impatientStopRandom(
    vararg intChoices: Int,
  ): Random =
    ScriptedRandom(
      intSequence = intChoices.toList().iterator(),
      floatSequence = listOf(0.0f).iterator(),
    )

  @Test
  fun earlyStopsAlwaysOnMadeJackpotsIncludingSmallStraightWithLargeOpen() {
    // Open Yahtzee stops immediately on Roll 1 with PEAK pacing.
    BeginnerBotStrategy.decide(
      playingState(dice = listOf(4, 4, 4, 4, 4), rollCount = 1),
      keepRollingRandom(),
    ) shouldBe
      BotDecision.Score(
        YahtzeeCategory.YAHTZEE,
        pacing = BotDecisionPacing.PEAK,
        intent = BotIntent.ScoreYahtzee,
      )

    // Open Large Straight stops immediately on Roll 1 with HIGH pacing (beats Small Straight).
    BeginnerBotStrategy.decide(
      playingState(dice = listOf(2, 3, 4, 5, 6), rollCount = 1),
      keepRollingRandom(),
    ) shouldBe
      BotDecision.Score(
        YahtzeeCategory.LARGE_STRAIGHT,
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.ScoreLargeStraight,
      )

    // Open Full House stops immediately (even when 6+6+6+5+5 = 28 in Three of a Kind).
    BeginnerBotStrategy.decide(
      playingState(dice = listOf(6, 6, 6, 5, 5), rollCount = 1),
      keepRollingRandom(),
    ) shouldBe
      BotDecision.Score(
        YahtzeeCategory.FULL_HOUSE,
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.ScoreFullHouse,
      )

    // Open Small Straight stops immediately EVEN when Large Straight is still open.
    BeginnerBotStrategy.decide(
      playingState(dice = listOf(2, 3, 4, 5, 5), rollCount = 1),
      keepRollingRandom(),
    ) shouldBe BotDecision.Score(YahtzeeCategory.SMALL_STRAIGHT)

    // When Small Straight is ALREADY CLOSED and Large Straight is OPEN, holds 4 straight dice and
    // rolls the 5th die (never impatient-stopping even with Chance >= 18).
    val smallClosed = YahtzeeCategory.entries.toSet() - YahtzeeCategory.SMALL_STRAIGHT
    BeginnerBotStrategy.decide(
      playingState(dice = listOf(3, 4, 5, 6, 3), rollCount = 1, open = smallClosed),
      impatientStopRandom(),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(true, true, true, true, false),
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.ChaseLargeStraight,
      )
    BeginnerBotStrategy.decide(
      playingState(dice = listOf(3, 4, 5, 6, 3), rollCount = 2, open = smallClosed),
      impatientStopRandom(),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(true, true, true, true, false),
        pacing = BotDecisionPacing.PEAK,
        intent = BotIntent.ChaseLargeStraight,
      )
  }

  @Test
  fun handlesFiveOfAKindWhenYahtzeeIsClosedWithoutKickerSplits() {
    // Five 4s with Yahtzee closed and 4 rewarding boxes open -> stops early and splits uniformly.
    val rewardingBoxes =
      setOf(
        YahtzeeCategory.FOURS,
        YahtzeeCategory.THREE_OF_A_KIND,
        YahtzeeCategory.FOUR_OF_A_KIND,
        YahtzeeCategory.CHANCE,
        YahtzeeCategory.FULL_HOUSE,
      )
    val chosen =
      (1..80)
        .map { seed ->
          (BeginnerBotStrategy.decide(
              playingState(dice = listOf(4, 4, 4, 4, 4), rollCount = 1, open = rewardingBoxes),
              Random(seed),
            ) as BotDecision.Score)
            .category
        }
        .toSet()
    chosen shouldBe
      setOf(
        YahtzeeCategory.FOURS,
        YahtzeeCategory.THREE_OF_A_KIND,
        YahtzeeCategory.FOUR_OF_A_KIND,
        YahtzeeCategory.CHANCE,
      )

    // Five 1s with YAHTZEE & ONES closed: stops early on any rewarding box (no clever kicker
    // splits).
    BeginnerBotStrategy.decide(
      playingState(
        dice = listOf(1, 1, 1, 1, 1),
        rollCount = 1,
        open = setOf(YahtzeeCategory.FOUR_OF_A_KIND),
      ),
    ) shouldBe BotDecision.Score(YahtzeeCategory.FOUR_OF_A_KIND)

    BeginnerBotStrategy.decide(
      playingState(
        dice = listOf(1, 1, 1, 1, 1),
        rollCount = 1,
        open = setOf(YahtzeeCategory.THREE_OF_A_KIND),
      ),
    ) shouldBe BotDecision.Score(YahtzeeCategory.THREE_OF_A_KIND)

    BeginnerBotStrategy.decide(
      playingState(
        dice = listOf(1, 1, 1, 1, 1),
        rollCount = 1,
        open = setOf(YahtzeeCategory.CHANCE),
      ),
    ) shouldBe BotDecision.Score(YahtzeeCategory.CHANCE)

    // Five 1s with NO rewarding box open (even if Full House is open) -> falls back cleanly to
    // rerolling all 5 dice (no 3-die Full House split).
    BeginnerBotStrategy.decide(
      playingState(
        dice = listOf(1, 1, 1, 1, 1),
        rollCount = 1,
        open = setOf(YahtzeeCategory.FULL_HOUSE, YahtzeeCategory.SIXES),
      ),
    ) shouldBe BotDecision.HoldAndRoll(YahtzeeRules.INITIAL_HELD, intent = BotIntent.RerollAll)
  }

  @Test
  fun impatientStopsProbabilisticallyOnGoodEnoughHandsWhileKeepingLiveJackpotChasesRolling() {
    val r1Threshold = BeginnerScoringPolicy.IMPATIENT_STOP_ROLL_1_PROBABILITY
    val r2Threshold = BeginnerScoringPolicy.IMPATIENT_STOP_ROLL_2_PROBABILITY
    (r2Threshold > r1Threshold) shouldBe true

    // 4-of-a-kind with Yahtzee OPEN ALWAYS rolls (never impatient-stops, preserving ChaseYahtzee).
    BeginnerBotStrategy.decide(
      playingState(dice = listOf(6, 6, 6, 6, 2), rollCount = 1),
      impatientStopRandom(),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(true, true, true, true, false),
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.ChaseYahtzee,
      )
    BeginnerBotStrategy.decide(
      playingState(dice = listOf(6, 6, 6, 6, 2), rollCount = 2),
      impatientStopRandom(),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(true, true, true, true, false),
        pacing = BotDecisionPacing.PEAK,
        intent = BotIntent.ChaseYahtzee,
      )

    // 4-of-a-kind with Yahtzee CLOSED stops on Roll 1 below threshold, rolls at/above threshold.
    val noYahtzee = YahtzeeCategory.entries.toSet() - YahtzeeCategory.YAHTZEE
    val quadNoYahtzee = playingState(dice = listOf(6, 6, 6, 6, 2), rollCount = 1, open = noYahtzee)
    BeginnerBotStrategy.decide(
        quadNoYahtzee,
        ScriptedRandom(
          intSequence = listOf(0).iterator(),
          floatSequence = listOf(r1Threshold - 0.01f).iterator(),
        ),
      )
      .shouldBeInstanceOf<BotDecision.Score>()
    BeginnerBotStrategy.decide(
      quadNoYahtzee,
      ScriptedRandom(floatSequence = listOf(r1Threshold).iterator()),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(true, true, true, true, false),
        intent = BotIntent.KeepFace(6),
      )

    // Three of a Kind stops probabilistically on Roll 1.
    val tripleRoll1 =
      playingState(
        dice = listOf(4, 4, 4, 1, 2),
        rollCount = 1,
        open = setOf(YahtzeeCategory.THREE_OF_A_KIND, YahtzeeCategory.YAHTZEE),
      )
    BeginnerBotStrategy.decide(tripleRoll1, impatientStopRandom()) shouldBe
      BotDecision.Score(YahtzeeCategory.THREE_OF_A_KIND)
    BeginnerBotStrategy.decide(tripleRoll1, keepRollingRandom()) shouldBe
      BotDecision.HoldAndRoll(
        listOf(true, true, true, false, false),
        intent = BotIntent.KeepFace(4),
      )

    // 2+ matching dice for an open upper box qualifies on Roll 1; closed upper pair does NOT.
    val openUpperPair =
      playingState(
        dice = listOf(5, 5, 1, 2, 3),
        rollCount = 1,
        open = setOf(YahtzeeCategory.FIVES, YahtzeeCategory.YAHTZEE),
      )
    BeginnerBotStrategy.decide(openUpperPair, impatientStopRandom()) shouldBe
      BotDecision.Score(YahtzeeCategory.FIVES)

    val closedUpperPair =
      playingState(
        dice = listOf(5, 5, 1, 2, 3),
        rollCount = 1,
        open = setOf(YahtzeeCategory.THREE_OF_A_KIND, YahtzeeCategory.YAHTZEE),
      )
    BeginnerBotStrategy.decide(closedUpperPair, impatientStopRandom()) shouldBe
      BotDecision.HoldAndRoll(
        listOf(true, true, false, false, false),
        intent = BotIntent.KeepFace(5),
      )

    // Solid Chance (>= 18) qualifies on Roll 1; Chance < 18 does NOT.
    val solidChance =
      playingState(
        dice = listOf(1, 2, 4, 5, 6),
        rollCount = 1,
        open = setOf(YahtzeeCategory.CHANCE),
      )
    BeginnerBotStrategy.decide(solidChance, impatientStopRandom()) shouldBe
      BotDecision.Score(YahtzeeCategory.CHANCE)
    BeginnerBotStrategy.decide(solidChance, keepRollingRandom()) shouldBe
      BotDecision.HoldAndRoll(
        listOf(false, false, false, true, true),
        intent = BotIntent.ChaseChance,
      )

    val weakChance =
      playingState(
        dice = listOf(1, 2, 3, 5, 6),
        rollCount = 1,
        open = setOf(YahtzeeCategory.CHANCE),
      )
    BeginnerBotStrategy.decide(weakChance, impatientStopRandom()) shouldBe
      BotDecision.HoldAndRoll(
        listOf(false, false, false, true, true),
        intent = BotIntent.ChaseChance,
      )

    // Roll 2 impatiently stops at the higher Roll 2 threshold on any positive open hand.
    val modestRoll2 =
      playingState(
        dice = listOf(1, 2, 3, 5, 6),
        rollCount = 2,
        open = setOf(YahtzeeCategory.SIXES),
      )
    BeginnerBotStrategy.decide(
      modestRoll2,
      ScriptedRandom(floatSequence = listOf(r2Threshold - 0.01f).iterator()),
    ) shouldBe BotDecision.Score(YahtzeeCategory.SIXES)
    BeginnerBotStrategy.decide(
      modestRoll2,
      ScriptedRandom(floatSequence = listOf(r2Threshold).iterator()),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(false, false, false, false, true),
        intent = BotIntent.KeepFace(6),
      )

    // Zero-only open boxes NEVER trigger impatient early stopping on Roll 1 or Roll 2.
    val allZeroOpen = setOf(YahtzeeCategory.FOURS, YahtzeeCategory.YAHTZEE)
    BeginnerBotStrategy.decide(
      playingState(dice = listOf(1, 2, 3, 5, 6), rollCount = 2, open = allZeroOpen),
      impatientStopRandom(),
    ) shouldBe BotDecision.HoldAndRoll(YahtzeeRules.INITIAL_HELD, intent = BotIntent.RerollAll)
  }

  @Test
  fun simplerPatternsHoldObviousMultiplesAndDropTwoPairAndThreeStraightDraws() {
    // 1. 4-of-a-kind when only FULL_HOUSE is open holds 3 of 4 to chase Full House.
    BeginnerBotStrategy.decide(
      playingState(
        dice = listOf(3, 6, 3, 3, 3),
        rollCount = 1,
        open = setOf(YahtzeeCategory.FULL_HOUSE),
      ),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(true, false, true, true, false),
        intent = BotIntent.ChaseFullHouse,
      )

    // 2. 4-in-a-row falls back to pair when straights are closed.
    val noStraights =
      YahtzeeCategory.entries.toSet() -
        YahtzeeCategory.SMALL_STRAIGHT -
        YahtzeeCategory.LARGE_STRAIGHT
    BeginnerBotStrategy.decide(
      playingState(dice = listOf(2, 3, 4, 5, 5), rollCount = 1, open = noStraights),
      keepRollingRandom(),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(false, false, false, true, true),
        intent = BotIntent.KeepFace(5),
      )

    // 3. 3-of-a-kind holds all 3 matching dice.
    BeginnerBotStrategy.decide(
      playingState(dice = listOf(3, 3, 3, 4, 5), rollCount = 1),
      keepRollingRandom(),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(true, true, true, false, false),
        intent = BotIntent.KeepFace(3),
      )

    // 4. Two Pair -> Full House is DROPPED: treats Two Pair as picking a single best pair.
    BeginnerBotStrategy.decide(
      playingState(dice = listOf(2, 4, 2, 1, 4), rollCount = 1),
      keepRollingRandom(),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(false, true, false, false, true),
        intent = BotIntent.KeepFace(4),
      )

    // Two Pair prefers the pair whose upper box is still open.
    val fivesClosed = YahtzeeCategory.entries.toSet() - YahtzeeCategory.FIVES
    BeginnerBotStrategy.decide(
      playingState(dice = listOf(2, 5, 2, 1, 5), rollCount = 1, open = fivesClosed),
      keepRollingRandom(),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(true, false, true, false, false),
        intent = BotIntent.KeepFace(2),
      )

    // 5. 3-in-a-row straight draws are DROPPED: with only straights open, rerolls all 5 dice.
    val onlyStraights = setOf(YahtzeeCategory.SMALL_STRAIGHT, YahtzeeCategory.LARGE_STRAIGHT)
    BeginnerBotStrategy.decide(
      playingState(dice = listOf(1, 2, 4, 5, 6), rollCount = 1, open = onlyStraights),
    ) shouldBe BotDecision.HoldAndRoll(YahtzeeRules.INITIAL_HELD, intent = BotIntent.RerollAll)

    BeginnerBotStrategy.decide(
      playingState(dice = listOf(2, 2, 3, 4, 6), rollCount = 1, open = onlyStraights),
    ) shouldBe BotDecision.HoldAndRoll(YahtzeeRules.INITIAL_HELD, intent = BotIntent.RerollAll)
  }

  @Test
  fun fallbackHoldFollowsHighestOpenUpperThenChanceFiveSixGuardThenRerollAll() {
    // No pairs -> holds highest open upper face present (FOURS over TWOS).
    BeginnerBotStrategy.decide(
      playingState(
        dice = listOf(1, 2, 4, 5, 6),
        rollCount = 1,
        open = setOf(YahtzeeCategory.TWOS, YahtzeeCategory.FOURS, YahtzeeCategory.CHANCE),
      ),
      keepRollingRandom(),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(false, false, true, false, false),
        intent = BotIntent.KeepFace(4),
      )

    // No open upper matches -> with CHANCE open, holds 5s and 6s with ChaseChance intent.
    BeginnerBotStrategy.decide(
      playingState(
        dice = listOf(1, 2, 4, 5, 6),
        rollCount = 1,
        open = setOf(YahtzeeCategory.CHANCE),
      ),
      keepRollingRandom(),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(false, false, false, true, true),
        intent = BotIntent.ChaseChance,
      )

    // All 5 dice >= 5 with only CHANCE open -> scores CHANCE even if impatient stop rolls false
    // (never emits an all-5-held HoldAndRoll).
    BeginnerBotStrategy.decide(
      playingState(
        dice = listOf(5, 5, 6, 6, 5),
        rollCount = 1,
        open = setOf(YahtzeeCategory.CHANCE),
      ),
      keepRollingRandom(),
    ) shouldBe BotDecision.Score(YahtzeeCategory.CHANCE)

    // Only CHANCE open with all dice <= 4 -> rerolls all 5 dice.
    BeginnerBotStrategy.decide(
      playingState(
        dice = listOf(1, 2, 3, 4, 2),
        rollCount = 1,
        open = setOf(YahtzeeCategory.CHANCE),
      ),
    ) shouldBe BotDecision.HoldAndRoll(YahtzeeRules.INITIAL_HELD, intent = BotIntent.RerollAll)

    // Only YAHTZEE open with 5 distinct dice -> rerolls all 5 dice.
    BeginnerBotStrategy.decide(
      playingState(
        dice = listOf(1, 2, 4, 5, 6),
        rollCount = 1,
        open = setOf(YahtzeeCategory.YAHTZEE),
      ),
    ) shouldBe BotDecision.HoldAndRoll(YahtzeeRules.INITIAL_HELD, intent = BotIntent.RerollAll)
  }

  @Test
  fun stickyHoldsPreserveAlreadyHeldDiceAcrossFourStraightsMultiplesAndTwoPair() {
    val smallClosed = YahtzeeCategory.entries.toSet() - YahtzeeCategory.SMALL_STRAIGHT

    // 4-in-a-row straight: duplicate 3 left of already-held 3 -> keeps existing holds (0 toggles).
    BeginnerBotStrategy.decide(
      playingState(
        dice = listOf(3, 5, 3, 4, 6),
        rollCount = 2,
        open = smallClosed,
        held = listOf(false, true, true, true, true),
      ),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(false, true, true, true, true),
        pacing = BotDecisionPacing.PEAK,
        intent = BotIntent.ChaseLargeStraight,
      )

    // Pivoting from held pair of 2s (indices 1, 4) to 2-3-4-5 keeps first held 2 (index 1).
    BeginnerBotStrategy.decide(
      playingState(
        dice = listOf(3, 2, 4, 5, 2),
        rollCount = 2,
        open = smallClosed,
        held = listOf(false, true, false, false, true),
      ),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(true, true, true, true, false),
        pacing = BotDecisionPacing.PEAK,
        intent = BotIntent.ChaseLargeStraight,
      )

    // Sticky Two Pair: already-held pair of 3s stays held over newly rolled pair of 4s.
    BeginnerBotStrategy.decide(
      playingState(
        dice = listOf(3, 3, 4, 4, 1),
        rollCount = 2,
        held = listOf(true, true, false, false, false),
      ),
      keepRollingRandom(),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(true, true, false, false, false),
        intent = BotIntent.KeepFace(3),
      )

    // Unheld Two Pair when only Yahtzee is open: breaks strict tie randomly across 3s & 4s.
    val yahtzeeTieState =
      playingState(
        dice = listOf(3, 3, 4, 4, 1),
        rollCount = 1,
        open = setOf(YahtzeeCategory.YAHTZEE),
      )
    val chosenFaces =
      (1..40)
        .map { seed ->
          (BeginnerBotStrategy.decide(yahtzeeTieState, Random(seed)).intent as BotIntent.KeepFace)
            .face
        }
        .toSet()
    chosenFaces shouldBe setOf(3, 4)

    // 4-of-a-kind when only Full House is open preserves already-held dice without reshuffling.
    val fullHouseOnly = setOf(YahtzeeCategory.FULL_HOUSE)
    BeginnerBotStrategy.decide(
      playingState(
        dice = listOf(5, 2, 5, 5, 5),
        rollCount = 2,
        open = fullHouseOnly,
        held = listOf(false, false, true, true, true),
      ),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(false, false, true, true, true),
        intent = BotIntent.ChaseFullHouse,
      )
  }

  @Test
  fun plausibleTopScoresJackpotsFirstAndSamplesPlausibleBandWithoutSpecificFirst() {
    // Made jackpots always win on Roll 3 (Large Straight beats Small Straight when both open).
    BeginnerBotStrategy.decide(
      playingState(dice = listOf(1, 2, 3, 4, 5), rollCount = 3),
    ) shouldBe
      BotDecision.Score(
        YahtzeeCategory.LARGE_STRAIGHT,
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.ScoreLargeStraight,
      )
    BeginnerBotStrategy.decide(
      playingState(dice = listOf(6, 6, 6, 5, 5), rollCount = 3),
    ) shouldBe
      BotDecision.Score(
        YahtzeeCategory.FULL_HOUSE,
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.ScoreFullHouse,
      )

    // Non-jackpot [5, 5, 5, 4, 2]: max=21 (3oK=21, Chance=21, Fives=15, Fours=4, Twos=2).
    // ceil(21 * 0.60) = 13 -> chooses plausibly among {3oK, Chance, Fives}, never Fours or Twos.
    val tripleFives = playingState(dice = listOf(5, 5, 5, 4, 2), rollCount = 3)
    val chosenFromTriple =
      (1..80)
        .map { seed ->
          (BeginnerBotStrategy.decide(tripleFives, Random(seed)) as BotDecision.Score).category
        }
        .toSet()
    chosenFromTriple shouldBe
      setOf(YahtzeeCategory.FIVES, YahtzeeCategory.THREE_OF_A_KIND, YahtzeeCategory.CHANCE)

    // Exact ties drop SpecificFirst: [4, 4, 4, 4, 2] splits across 4oK (18), 3oK (18), Chance (18),
    // and Fours (16 >= ceil(18 * 0.60) = 11), never picking Twos (2).
    val quadFours = playingState(dice = listOf(4, 4, 4, 4, 2), rollCount = 3)
    val chosenFromQuad =
      (1..100)
        .map { seed ->
          (BeginnerBotStrategy.decide(quadFours, Random(seed)) as BotDecision.Score).category
        }
        .toSet()
    chosenFromQuad shouldBe
      setOf(
        YahtzeeCategory.FOURS,
        YahtzeeCategory.THREE_OF_A_KIND,
        YahtzeeCategory.FOUR_OF_A_KIND,
        YahtzeeCategory.CHANCE,
      )

    // Single runaway best box (Chance = 18 vs Sixes = 6 < 11) picks Chance deterministically.
    BeginnerBotStrategy.decide(
      playingState(dice = listOf(1, 2, 4, 5, 6), rollCount = 3),
    ) shouldBe BotDecision.Score(YahtzeeCategory.CHANCE)
  }

  @Test
  fun naiveScratchesPickUniformlyAcrossAllOpenZeroCategories() {
    val openZeroBoxes =
      setOf(
        YahtzeeCategory.FOURS,
        YahtzeeCategory.FULL_HOUSE,
        YahtzeeCategory.LARGE_STRAIGHT,
        YahtzeeCategory.YAHTZEE,
      )
    val scratchState =
      playingState(dice = listOf(1, 2, 3, 5, 6), rollCount = 3, open = openZeroBoxes)
    val scratched = mutableSetOf<YahtzeeCategory>()
    for (seed in 1..100) {
      val decision = BeginnerBotStrategy.decide(scratchState, Random(seed)) as BotDecision.Score
      openZeroBoxes shouldContain decision.category
      val expectedPacing =
        if (
          decision.category == YahtzeeCategory.YAHTZEE ||
            decision.category == YahtzeeCategory.LARGE_STRAIGHT
        ) {
          BotDecisionPacing.HIGH
        } else {
          BotDecisionPacing.MODERATE
        }
      decision shouldBe
        BotDecision.Score(
          decision.category,
          pacing = expectedPacing,
          intent = BotIntent.ScratchZero(decision.category),
        )
      scratched += decision.category
    }
    scratched shouldBe openZeroBoxes
  }

  @Test
  fun decideIsReproducibleForSameSeed() {
    val roll1State = playingState(dice = listOf(5, 5, 5, 4, 2), rollCount = 1)
    val roll3State = playingState(dice = listOf(5, 5, 5, 4, 2), rollCount = 3)
    for (seed in 1..30) {
      BeginnerBotStrategy.decide(roll1State, Random(seed)) shouldBe
        BeginnerBotStrategy.decide(roll1State, Random(seed))
      BeginnerBotStrategy.decide(roll3State, Random(seed)) shouldBe
        BeginnerBotStrategy.decide(roll3State, Random(seed))
    }
  }
}
