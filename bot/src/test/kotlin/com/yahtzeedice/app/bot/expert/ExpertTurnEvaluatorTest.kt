package com.yahtzeedice.app.bot.expert

import com.yahtzeedice.app.bot.BotDecision
import com.yahtzeedice.app.bot.BotDecisionPacing
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeRules
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlin.math.abs
import kotlin.random.Random
import org.junit.Test

class ExpertTurnEvaluatorTest {

  private val eps = 1e-5f

  @Test
  fun chanceRound13MatchesExactAnalyticalRoll0Roll1AndRoll2Expectations() {
    val chanceMask = 1 shl YahtzeeCategory.CHANCE.ordinal
    val scratch = ExpertTurnScratch()
    val outcomeValues =
      ExpertTurnEvaluator.soloOutcomeTable(
        openMask = chanceMask,
        cappedUpper = 0,
        outcomeValues = scratch.outcomeValues,
      ) { _, _ ->
        error("Terminal Round 13 state must not query afterstateValue")
      }

    // Exact 3-roll Chance expectation from Roll 0:
    // Roll 2 single die EV = (3*3.5 + 4 + 5 + 6)/6 = 4.25
    // Roll 1 single die EV = (4*4.25 + 5 + 6)/6 = 14/3
    // 5 independent dice -> 5 * 14/3 = 70/3 = 23.333334.
    val expectedRoll0Ev =
      ExpertTurnEvaluator.expectedTurnValueFromRoll0(chanceMask, outcomeValues, scratch)
    (abs(expectedRoll0Ev - (70.0 / 3.0).toFloat()) <= eps).shouldBeTrue()

    // Roll 2 with [6, 6, 5, 3, 2]: optimal hold is [6, 6, 5] with exact EV = 6+6+5+3.5+3.5 = 24.0.
    val roll2Decision =
      ExpertTurnEvaluator.decideFromOutcomeTable(
        dice = listOf(6, 3, 5, 2, 6),
        held = YahtzeeRules.INITIAL_HELD,
        rollCount = 2,
        openMask = chanceMask,
        outcomeValues = outcomeValues,
        scratch = scratch,
        random = Random(1),
      )
    val roll2Hold = roll2Decision.shouldBeInstanceOf<BotDecision.HoldAndRoll>()
    roll2Hold.targetHeld shouldBe listOf(true, false, true, false, true)
    roll2Hold.pacing shouldBe BotDecisionPacing.ROUTINE
    roll2Hold.intent shouldBe null
    val hold665 =
      YahtzeeDiceMath.holdMultisets.indexOfFirst { it.contentEquals(intArrayOf(5, 6, 6)) }
    (abs(scratch.holdEv2[hold665] - 24.0f) <= eps).shouldBeTrue()

    // Roll 1 vs Roll 2 boundary on a 4: [6, 6, 4, 3, 2]
    // On Roll 2 (1 reroll left, E[die]=3.5 < 4): KEEP the 4 -> hold [6, 6, 4], EV = 23.0.
    val keepFourOnRoll2 =
      ExpertTurnEvaluator.decideFromOutcomeTable(
        dice = listOf(6, 6, 4, 3, 2),
        held = YahtzeeRules.INITIAL_HELD,
        rollCount = 2,
        openMask = chanceMask,
        outcomeValues = outcomeValues,
        scratch = scratch,
        random = Random(1),
      )
    keepFourOnRoll2.shouldBeInstanceOf<BotDecision.HoldAndRoll>().targetHeld shouldBe
      listOf(true, true, true, false, false)

    // On Roll 1 (2 rerolls left, E[die with 1 reroll]=4.25 > 4): REROLL the 4 -> hold [6, 6], EV =
    // 24.75.
    val rerollFourOnRoll1 =
      ExpertTurnEvaluator.decideFromOutcomeTable(
        dice = listOf(6, 6, 4, 3, 2),
        held = YahtzeeRules.INITIAL_HELD,
        rollCount = 1,
        openMask = chanceMask,
        outcomeValues = outcomeValues,
        scratch = scratch,
        random = Random(1),
      )
    rerollFourOnRoll1.shouldBeInstanceOf<BotDecision.HoldAndRoll>().targetHeld shouldBe
      listOf(true, true, false, false, false)
    val hold66 = YahtzeeDiceMath.holdMultisets.indexOfFirst { it.contentEquals(intArrayOf(6, 6)) }
    (abs(scratch.holdEv1[hold66] - 24.75f) <= eps).shouldBeTrue()

    // Roll 3 always scores the best open category.
    val roll3Decision =
      ExpertTurnEvaluator.decideFromOutcomeTable(
        dice = listOf(1, 2, 3, 4, 5),
        held = YahtzeeRules.INITIAL_HELD,
        rollCount = 3,
        openMask = chanceMask,
        outcomeValues = outcomeValues,
        scratch = scratch,
        random = Random(1),
      )
    roll3Decision shouldBe
      BotDecision.Score(YahtzeeCategory.CHANCE, BotDecisionPacing.ROUTINE, null)
  }

  @Test
  fun fourToLargeStraightChasesFreeRollWhenLargeOpenAndStopsEarlyWhenOnlySmallOpen() {
    val scratch = ExpertTurnScratch()
    val bothStraightsMask =
      (1 shl YahtzeeCategory.SMALL_STRAIGHT.ordinal) or
        (1 shl YahtzeeCategory.LARGE_STRAIGHT.ordinal)

    // Both Small (30) and Large (40) open with 0 future value -> holding [2,3,4,5] has zero
    // downside (still guarantees Small Straight 30) and 2/6 chance of Large Straight 40 (EV =
    // 33.33).
    val bothValues =
      ExpertTurnEvaluator.soloOutcomeTable(
        openMask = bothStraightsMask,
        cappedUpper = 0,
        outcomeValues = scratch.outcomeValues,
      ) { _, _ ->
        0f
      }

    // Test sticky hold preservation too: dice = [5, 2, 3, 4, 5], index 4 is already held!
    val chaseDecision =
      ExpertTurnEvaluator.decideFromOutcomeTable(
        dice = listOf(5, 2, 3, 4, 5),
        held = listOf(false, false, false, false, true),
        rollCount = 2,
        openMask = bothStraightsMask,
        outcomeValues = bothValues,
        scratch = scratch,
        random = Random(7),
      )
    chaseDecision.shouldBeInstanceOf<BotDecision.HoldAndRoll>().targetHeld shouldBe
      listOf(false, true, true, true, true)
    val hold2345 =
      YahtzeeDiceMath.holdMultisets.indexOfFirst { it.contentEquals(intArrayOf(2, 3, 4, 5)) }
    (abs(scratch.holdEv2[hold2345] - (100.0 / 3.0).toFloat()) <= eps).shouldBeTrue()

    // Already have Large Straight [1, 2, 3, 4, 5] on Roll 1 -> stop early and score LARGE_STRAIGHT!
    val stopLarge =
      ExpertTurnEvaluator.decideFromOutcomeTable(
        dice = listOf(1, 2, 3, 4, 5),
        held = YahtzeeRules.INITIAL_HELD,
        rollCount = 1,
        openMask = bothStraightsMask,
        outcomeValues = bothValues,
        scratch = scratch,
        random = Random(7),
      )
    stopLarge shouldBe
      BotDecision.Score(YahtzeeCategory.LARGE_STRAIGHT, BotDecisionPacing.ROUTINE, null)

    // Only SMALL_STRAIGHT open with [2, 3, 4, 5, 5] on Roll 1 -> max achievable is 30, stop early!
    val smallOnlyMask = 1 shl YahtzeeCategory.SMALL_STRAIGHT.ordinal
    val smallOnlyValues =
      ExpertTurnEvaluator.soloOutcomeTable(
        openMask = smallOnlyMask,
        cappedUpper = 0,
        outcomeValues = scratch.outcomeValues,
      ) { _, _ ->
        0f
      }
    val stopSmall =
      ExpertTurnEvaluator.decideFromOutcomeTable(
        dice = listOf(2, 3, 4, 5, 5),
        held = YahtzeeRules.INITIAL_HELD,
        rollCount = 1,
        openMask = smallOnlyMask,
        outcomeValues = smallOnlyValues,
        scratch = scratch,
        random = Random(7),
      )
    stopSmall shouldBe
      BotDecision.Score(YahtzeeCategory.SMALL_STRAIGHT, BotDecisionPacing.ROUTINE, null)
  }

  @Test
  fun soloOutcomeTableAppliesImmediateUpperBonusClinchExactlyOnce() {
    val openMask = (1 shl YahtzeeCategory.SIXES.ordinal) or (1 shl YahtzeeCategory.CHANCE.ordinal)
    val chanceOnlyMask = 1 shl YahtzeeCategory.CHANCE.ordinal
    val sixesOnlyMask = 1 shl YahtzeeCategory.SIXES.ordinal
    val scratch = ExpertTurnScratch()

    val afterstate: (Int, Int) -> Float = { nextMask, _ ->
      when (nextMask) {
        chanceOnlyMask -> 23f
        sixesOnlyMask -> 15f
        else -> 0f
      }
    }

    // cappedUpper = 51: scoring 12 in SIXES crosses 63 -> earns +35 bonus immediately!
    // SIXES value = 12 + 35 + 23 = 70 vs CHANCE value = 27 + 15 = 42.
    val clinchTable =
      ExpertTurnEvaluator.soloOutcomeTable(
        openMask = openMask,
        cappedUpper = 51,
        outcomeValues = scratch.outcomeValues,
        afterstateValue = afterstate,
      )
    val decisionClinch =
      ExpertTurnEvaluator.decideFromOutcomeTable(
        dice = listOf(6, 6, 5, 5, 5),
        held = YahtzeeRules.INITIAL_HELD,
        rollCount = 3,
        openMask = openMask,
        outcomeValues = clinchTable,
        scratch = scratch,
        random = Random(3),
      )
    decisionClinch shouldBe
      BotDecision.Score(YahtzeeCategory.SIXES, BotDecisionPacing.ROUTINE, null)

    // cappedUpper = 63 (bonus ALREADY clinched): no +35 again!
    // SIXES value = 12 + 0 + 23 = 35 vs CHANCE value = 27 + 15 = 42 -> must choose CHANCE!
    val alreadyClinchedTable =
      ExpertTurnEvaluator.soloOutcomeTable(
        openMask = openMask,
        cappedUpper = 63,
        outcomeValues = scratch.outcomeValues,
        afterstateValue = afterstate,
      )
    val decisionNoDoubleCount =
      ExpertTurnEvaluator.decideFromOutcomeTable(
        dice = listOf(6, 6, 5, 5, 5),
        held = YahtzeeRules.INITIAL_HELD,
        rollCount = 3,
        openMask = openMask,
        outcomeValues = alreadyClinchedTable,
        scratch = scratch,
        random = Random(3),
      )
    decisionNoDoubleCount shouldBe
      BotDecision.Score(YahtzeeCategory.CHANCE, BotDecisionPacing.ROUTINE, null)
  }

  @Test
  fun multiplayerRound13LocksGuaranteedWinAndBreaksFullHouseWhenBehindBy28() {
    val scratch = ExpertTurnScratch()
    val completeOpp = { score: Int ->
      arrayOf(
        OpponentSnapshot(
          openMask = 0,
          cappedUpper = 63,
          grandTotal = score,
          soloExpectedRemaining = 0f,
        ),
      )
    }

    // 1. Lock guaranteed win on Roll 1:
    // Opponent finished with 210. I have 195, only CHANCE open, Roll 1 is [4, 4, 4, 3, 2] (sum 17).
    // 195 + 17 = 212 > 210 -> guaranteed 1.0 win! Solo would reroll [3, 2] for ~22 EV, but
    // Multiplayer MUST stop immediately to lock the guaranteed win.
    val chanceMask = 1 shl YahtzeeCategory.CHANCE.ordinal
    val lockWinValues =
      ExpertTurnEvaluator.multiplayerOutcomeTable(
        openMask = chanceMask,
        cappedUpper = 63,
        grandTotal = 195,
        opponents = completeOpp(210),
        oppCount = 1,
        outcomeValues = scratch.outcomeValues,
        soloAfterstateValue = { _, _ -> error("Should not call solo model on terminal turn") },
        multiAfterstateUtility = { _, _, _, _ ->
          error("Should not call multi model on terminal turn")
        },
      )
    val lockWinDecision =
      ExpertTurnEvaluator.decideFromOutcomeTable(
        dice = listOf(4, 4, 4, 3, 2),
        held = YahtzeeRules.INITIAL_HELD,
        rollCount = 1,
        openMask = chanceMask,
        outcomeValues = lockWinValues,
        scratch = scratch,
        random = Random(9),
      )
    lockWinDecision shouldBe
      BotDecision.Score(YahtzeeCategory.CHANCE, BotDecisionPacing.ROUTINE, null)

    // 2. Break Full House when behind by 28 on Round 13 (THREE_OF_A_KIND open):
    // Opponent finished at 228. I have 200 (behind by 28). Roll 1 is Full House [6, 6, 6, 2, 2]
    // (sum 22 -> loss 0.0). Must break the Full House and keep [6, 6, 6] to chase 28+ (tie/win).
    val threeKindMask = 1 shl YahtzeeCategory.THREE_OF_A_KIND.ordinal
    val behind28Values =
      ExpertTurnEvaluator.multiplayerOutcomeTable(
        openMask = threeKindMask,
        cappedUpper = 63,
        grandTotal = 200,
        opponents = completeOpp(228),
        oppCount = 1,
        outcomeValues = scratch.outcomeValues,
        soloAfterstateValue = { _, _ -> error("Should not call solo model on terminal turn") },
        multiAfterstateUtility = { _, _, _, _ ->
          error("Should not call multi model on terminal turn")
        },
      )
    val breakFhThreeKind =
      ExpertTurnEvaluator.decideFromOutcomeTable(
        dice = listOf(6, 2, 6, 2, 6),
        held = YahtzeeRules.INITIAL_HELD,
        rollCount = 1,
        openMask = threeKindMask,
        outcomeValues = behind28Values,
        scratch = scratch,
        random = Random(9),
      )
    breakFhThreeKind.shouldBeInstanceOf<BotDecision.HoldAndRoll>().targetHeld shouldBe
      listOf(true, false, true, false, true)

    // 3. Break Full House [6, 6, 6, 5, 5] when behind by 28 with FULL_HOUSE | YAHTZEE open:
    // Full House (25 < 28) yields 0.0 loss, Yahtzee (50 > 28) yields 1.0 win -> must break Full
    // House and hold [6, 6, 6] (or [5, 5, 5], wait: [6, 6, 6] has 3 dice vs [5, 5] has 2 dice ->
    // strictly prefers [6, 6, 6]!).
    val fhOrYahtzeeMask =
      (1 shl YahtzeeCategory.FULL_HOUSE.ordinal) or (1 shl YahtzeeCategory.YAHTZEE.ordinal)
    val fhVsYahtzeeOutcomes =
      FloatArray(YahtzeeDiceMath.CATEGORY_COUNT * YahtzeeDiceMath.MAX_SCORE_SLOTS)
    val yahtzee50Slot =
      YahtzeeDiceMath.categoryAchievableScores(YahtzeeCategory.YAHTZEE.ordinal).indexOf(50)
    fhVsYahtzeeOutcomes[
      YahtzeeCategory.YAHTZEE.ordinal * YahtzeeDiceMath.MAX_SCORE_SLOTS + yahtzee50Slot] = 1.0f
    val breakFhForYahtzee =
      ExpertTurnEvaluator.decideFromOutcomeTable(
        dice = listOf(6, 5, 6, 5, 6),
        held = YahtzeeRules.INITIAL_HELD,
        rollCount = 1,
        openMask = fhOrYahtzeeMask,
        outcomeValues = fhVsYahtzeeOutcomes,
        scratch = scratch,
        random = Random(9),
      )
    breakFhForYahtzee.shouldBeInstanceOf<BotDecision.HoldAndRoll>().targetHeld shouldBe
      listOf(true, false, true, false, true)

    // 4. Multiplayer Round 13 upper bonus clinch (+35 added to nextTotal):
    // Opponent finished at 240. I have 200, cappedUpper = 51, only SIXES open.
    // Two sixes = 12 + 35 = 47 -> total 247 > 240 (guaranteed win 1.0!).
    // One six = 6 + 0 -> total 206 < 240 (loss 0.0!).
    val sixesMask = 1 shl YahtzeeCategory.SIXES.ordinal
    val multiUpperClinchValues =
      ExpertTurnEvaluator.multiplayerOutcomeTable(
        openMask = sixesMask,
        cappedUpper = 51,
        grandTotal = 200,
        opponents = completeOpp(240),
        oppCount = 1,
        outcomeValues = scratch.outcomeValues,
        soloAfterstateValue = { _, _ -> error("Should not call solo model on terminal turn") },
        multiAfterstateUtility = { _, _, _, _ ->
          error("Should not call multi model on terminal turn")
        },
      )
    // With two sixes on Roll 1, immediately lock the guaranteed win via upper bonus clinch!
    ExpertTurnEvaluator.decideFromOutcomeTable(
      dice = listOf(6, 6, 2, 2, 1),
      held = YahtzeeRules.INITIAL_HELD,
      rollCount = 1,
      openMask = sixesMask,
      outcomeValues = multiUpperClinchValues,
      scratch = scratch,
      random = Random(9),
    ) shouldBe BotDecision.Score(YahtzeeCategory.SIXES, BotDecisionPacing.ROUTINE, null)

    // With only one six on Roll 2, must hold the six and reroll the other 4 dice to chase clinch!
    ExpertTurnEvaluator.decideFromOutcomeTable(
        dice = listOf(2, 6, 2, 3, 1),
        held = YahtzeeRules.INITIAL_HELD,
        rollCount = 2,
        openMask = sixesMask,
        outcomeValues = multiUpperClinchValues,
        scratch = scratch,
        random = Random(9),
      )
      .shouldBeInstanceOf<BotDecision.HoldAndRoll>()
      .targetHeld shouldBe listOf(false, true, false, false, false)

    // 5. Round 13 when opponent is NOT yet complete: must query multiAfterstateUtility with
    // nextMask == 0, nextSoloRemaining == 0f, and +35 upper bonus included in nextTotal.
    val incompleteOpp =
      arrayOf(
        OpponentSnapshot(
          openMask = 1 shl YahtzeeCategory.CHANCE.ordinal,
          cappedUpper = 63,
          grandTotal = 205,
          soloExpectedRemaining = 23f,
        ),
      )
    val observedTotals = mutableListOf<Int>()
    ExpertTurnEvaluator.multiplayerOutcomeTable(
      openMask = sixesMask,
      cappedUpper = 51,
      grandTotal = 200,
      opponents = incompleteOpp,
      oppCount = 1,
      outcomeValues = scratch.outcomeValues,
      soloAfterstateValue = { _, _ -> error("nextMask == 0 must not call soloAfterstateValue") },
      multiAfterstateUtility = { nextMask, _, nextTotal, nextSoloRemaining ->
        nextMask shouldBe 0
        nextSoloRemaining shouldBe 0f
        observedTotals.add(nextTotal)
        nextTotal / 300f
      },
    )
    // Achievable SIXES scores: 0, 6, 12 (+35), 18 (+35), 24 (+35), 30 (+35)
    observedTotals shouldBe listOf(200, 206, 247, 253, 259, 265)
  }

  @Test
  fun tieBreakingRandomizesAcrossEquallyValuedOpenCategories() {
    val openMask = (1 shl YahtzeeCategory.ONES.ordinal) or (1 shl YahtzeeCategory.TWOS.ordinal)
    val scratch = ExpertTurnScratch()
    val outcomeValues =
      FloatArray(YahtzeeDiceMath.CATEGORY_COUNT * YahtzeeDiceMath.MAX_SCORE_SLOTS) { 10.0f }

    val chosen = HashSet<YahtzeeCategory>()
    val rng = Random(2027)
    for (trial in 0 until 50) {
      val decision =
        ExpertTurnEvaluator.decideFromOutcomeTable(
          dice = listOf(3, 3, 4, 5, 6),
          held = YahtzeeRules.INITIAL_HELD,
          rollCount = 3,
          openMask = openMask,
          outcomeValues = outcomeValues,
          scratch = scratch,
          random = rng,
        )
      chosen.add(decision.shouldBeInstanceOf<BotDecision.Score>().category)
    }
    chosen shouldBe setOf(YahtzeeCategory.ONES, YahtzeeCategory.TWOS)
  }

  @Test
  fun soloScaleEarlyStopIgnoresSingleUlpHoldEvRounding() {
    val yahtzeeOrd = YahtzeeCategory.YAHTZEE.ordinal
    val chanceOrd = YahtzeeCategory.CHANCE.ordinal
    val openMask = (1 shl yahtzeeOrd) or (1 shl chanceOrd)
    val scratch = ExpertTurnScratch()
    val hold6666 =
      YahtzeeDiceMath.holdMultisets.indexOfFirst { it.contentEquals(intArrayOf(6, 6, 6, 6)) }
    val yahtzee50Slot = YahtzeeDiceMath.categoryAchievableScores(yahtzeeOrd).indexOf(50)
    val chance29Slot = YahtzeeDiceMath.categoryAchievableScores(chanceOrd).indexOf(29)

    // Roll 2: dice = [6, 6, 6, 6, 5] (unique multiset with Chance sum 29).
    // Yahtzee = 201f, Chance(29) = 200.2f, all other outcomes = 200f.
    // Exact hold EV for [6, 6, 6, 6] is (1/6)*201 + (1/6)*200.2 + (4/6)*200 = 200.2 == stopVal,
    // but Float32 rounding of 1/6 in holdTransProbs pushes holdEv2 up by 1 ULP (+1.526e-5f >
    // 1e-6f).
    val stopValRoll2 = 200.2f
    val roll2Outcomes =
      FloatArray(YahtzeeDiceMath.CATEGORY_COUNT * YahtzeeDiceMath.MAX_SCORE_SLOTS) { 200f }
    roll2Outcomes[yahtzeeOrd * YahtzeeDiceMath.MAX_SCORE_SLOTS + yahtzee50Slot] = 201f
    roll2Outcomes[chanceOrd * YahtzeeDiceMath.MAX_SCORE_SLOTS + chance29Slot] = stopValRoll2

    val roll2Decision =
      ExpertTurnEvaluator.decideFromOutcomeTable(
        dice = listOf(6, 6, 6, 6, 5),
        held = YahtzeeRules.INITIAL_HELD,
        rollCount = 2,
        openMask = openMask,
        outcomeValues = roll2Outcomes,
        scratch = scratch,
        random = Random(42),
      )
    scratch.holdEv2[hold6666] shouldBe Math.nextUp(stopValRoll2)
    (scratch.holdEv2[hold6666] - stopValRoll2 > ExpertTurnEvaluator.TIE_EPSILON).shouldBeTrue()
    roll2Decision shouldBe
      BotDecision.Score(YahtzeeCategory.CHANCE, BotDecisionPacing.ROUTINE, null)

    // Roll 1: same setup with Chance(29) = 200 + 5/13 (exact 2-roll equilibrium for holding
    // [6, 6, 6, 6]). Float32 rounding again pushes holdEv1 up by 1 ULP above stopVal.
    val stopValRoll1 = (200.0 + 5.0 / 13.0).toFloat()
    val roll1Outcomes = roll2Outcomes.copyOf()
    roll1Outcomes[chanceOrd * YahtzeeDiceMath.MAX_SCORE_SLOTS + chance29Slot] = stopValRoll1

    val roll1Decision =
      ExpertTurnEvaluator.decideFromOutcomeTable(
        dice = listOf(6, 6, 6, 6, 5),
        held = YahtzeeRules.INITIAL_HELD,
        rollCount = 1,
        openMask = openMask,
        outcomeValues = roll1Outcomes,
        scratch = scratch,
        random = Random(42),
      )
    scratch.holdEv1[hold6666] shouldBe Math.nextUp(stopValRoll1)
    (scratch.holdEv1[hold6666] - stopValRoll1 > ExpertTurnEvaluator.TIE_EPSILON).shouldBeTrue()
    roll1Decision shouldBe
      BotDecision.Score(YahtzeeCategory.CHANCE, BotDecisionPacing.ROUTINE, null)

    // Sanity check: a genuine gap beyond scale-aware tolerance (0.001 pts > ~2e-4f) still rerolls.
    val strictlyWorseStopOutcomes = roll2Outcomes.copyOf()
    strictlyWorseStopOutcomes[chanceOrd * YahtzeeDiceMath.MAX_SCORE_SLOTS + chance29Slot] = 200.199f
    val rerollDecision =
      ExpertTurnEvaluator.decideFromOutcomeTable(
        dice = listOf(6, 6, 6, 6, 5),
        held = YahtzeeRules.INITIAL_HELD,
        rollCount = 2,
        openMask = openMask,
        outcomeValues = strictlyWorseStopOutcomes,
        scratch = scratch,
        random = Random(42),
      )
    rerollDecision.shouldBeInstanceOf<BotDecision.HoldAndRoll>().targetHeld shouldBe
      listOf(true, true, true, true, false)
  }

  @Test
  fun soloScaleUniformTieBreakingHandlesSingleUlpDifferenceForCategoriesAndHolds() {
    val scratch = ExpertTurnScratch()
    val onesOrd = YahtzeeCategory.ONES.ordinal
    val twosOrd = YahtzeeCategory.TWOS.ordinal
    val sixesOrd = YahtzeeCategory.SIXES.ordinal

    // 1. Categories at ~250f differing by 1 ULP (Math.nextDown(250f) vs 250f).
    val catOpenMask = (1 shl onesOrd) or (1 shl twosOrd)
    val catOutcomes =
      FloatArray(YahtzeeDiceMath.CATEGORY_COUNT * YahtzeeDiceMath.MAX_SCORE_SLOTS) { 0f }
    val onesZeroSlot = YahtzeeDiceMath.categoryAchievableScores(onesOrd).indexOf(0)
    val twosZeroSlot = YahtzeeDiceMath.categoryAchievableScores(twosOrd).indexOf(0)
    catOutcomes[onesOrd * YahtzeeDiceMath.MAX_SCORE_SLOTS + onesZeroSlot] = 250f
    catOutcomes[twosOrd * YahtzeeDiceMath.MAX_SCORE_SLOTS + twosZeroSlot] = Math.nextDown(250f)
    (250f - Math.nextDown(250f) > ExpertTurnEvaluator.TIE_EPSILON).shouldBeTrue()

    val chosenCats = HashSet<YahtzeeCategory>()
    val catRng = Random(2027)
    for (trial in 0 until 100) {
      val decision =
        ExpertTurnEvaluator.decideFromOutcomeTable(
          dice = listOf(3, 3, 4, 5, 6),
          held = YahtzeeRules.INITIAL_HELD,
          rollCount = 3,
          openMask = catOpenMask,
          outcomeValues = catOutcomes,
          scratch = scratch,
          random = catRng,
        )
      chosenCats.add(decision.shouldBeInstanceOf<BotDecision.Score>().category)
    }
    chosenCats shouldBe setOf(YahtzeeCategory.ONES, YahtzeeCategory.TWOS)

    // 2. Holds at ~250f differing by 1 ULP: symmetric dice [1, 1, 6, 6, 3] with ONES >= 3 valued at
    // 250f and SIXES >= 3 valued at Math.nextDown(250f) produce holdEv2([6, 6]) ==
    // Math.nextDown(holdEv2([1, 1])).
    val holdOpenMask = (1 shl onesOrd) or (1 shl sixesOrd)
    val holdOutcomes =
      FloatArray(YahtzeeDiceMath.CATEGORY_COUNT * YahtzeeDiceMath.MAX_SCORE_SLOTS) { 245f }
    val onesScores = YahtzeeDiceMath.categoryAchievableScores(onesOrd)
    for (slot in onesScores.indices) {
      if (onesScores[slot] >= 3) {
        holdOutcomes[onesOrd * YahtzeeDiceMath.MAX_SCORE_SLOTS + slot] = 250f
      }
    }
    val sixesScores = YahtzeeDiceMath.categoryAchievableScores(sixesOrd)
    for (slot in sixesScores.indices) {
      if (sixesScores[slot] >= 18) {
        holdOutcomes[sixesOrd * YahtzeeDiceMath.MAX_SCORE_SLOTS + slot] = Math.nextDown(250f)
      }
    }

    val hold11 = YahtzeeDiceMath.holdMultisets.indexOfFirst { it.contentEquals(intArrayOf(1, 1)) }
    val hold66 = YahtzeeDiceMath.holdMultisets.indexOfFirst { it.contentEquals(intArrayOf(6, 6)) }
    val chosenHolds = HashSet<List<Boolean>>()
    val holdRng = Random(2027)
    for (trial in 0 until 100) {
      val decision =
        ExpertTurnEvaluator.decideFromOutcomeTable(
          dice = listOf(1, 1, 6, 6, 3),
          held = YahtzeeRules.INITIAL_HELD,
          rollCount = 2,
          openMask = holdOpenMask,
          outcomeValues = holdOutcomes,
          scratch = scratch,
          random = holdRng,
        )
      chosenHolds.add(decision.shouldBeInstanceOf<BotDecision.HoldAndRoll>().targetHeld)
    }
    scratch.holdEv2[hold66] shouldBe Math.nextDown(scratch.holdEv2[hold11])
    (scratch.holdEv2[hold11] - scratch.holdEv2[hold66] > ExpertTurnEvaluator.TIE_EPSILON)
      .shouldBeTrue()
    chosenHolds shouldBe
      setOf(
        listOf(true, true, false, false, false),
        listOf(false, false, true, true, false),
      )

    // 3. Multiplayer [0, 1] utility scale keeps strict 1e-6f absolute tolerance.
    val multiScaleOutcomes =
      FloatArray(YahtzeeDiceMath.CATEGORY_COUNT * YahtzeeDiceMath.MAX_SCORE_SLOTS) { 0f }
    multiScaleOutcomes[onesOrd * YahtzeeDiceMath.MAX_SCORE_SLOTS + onesZeroSlot] = 0.5f
    multiScaleOutcomes[twosOrd * YahtzeeDiceMath.MAX_SCORE_SLOTS + twosZeroSlot] = 0.5f - 5e-6f
    val multiRng = Random(2027)
    for (trial in 0 until 50) {
      val decision =
        ExpertTurnEvaluator.decideFromOutcomeTable(
          dice = listOf(3, 3, 4, 5, 6),
          held = YahtzeeRules.INITIAL_HELD,
          rollCount = 3,
          openMask = catOpenMask,
          outcomeValues = multiScaleOutcomes,
          scratch = scratch,
          random = multiRng,
        )
      decision.shouldBeInstanceOf<BotDecision.Score>().category shouldBe YahtzeeCategory.ONES
    }
  }

  @Test
  fun endToEndModelBackedSoloAndMultiplayerDecisionsRunCleanly() {
    val rng = Random(1234)
    val soloModel =
      MlpModel(
        listOf(
          DenseLayer(
            inDim = SoloFeatures.DIM,
            outDim = 16,
            weights = FloatArray(16 * SoloFeatures.DIM) { (rng.nextFloat() - 0.5f) * 0.2f },
            biases = FloatArray(16),
            activation = Activation.SILU,
          ),
          DenseLayer(
            inDim = 16,
            outDim = 1,
            weights = FloatArray(16) { (rng.nextFloat() - 0.5f) * 0.2f },
            biases = floatArrayOf(0.3f),
            activation = Activation.LINEAR,
          ),
        ),
      )

    val embDim = 8
    val multiModel =
      DeepSetsValueModel(
        oppEncoder =
          MlpModel(
            listOf(
              DenseLayer(
                inDim = MultiplayerFeatures.OPP_DIM,
                outDim = embDim,
                weights =
                  FloatArray(embDim * MultiplayerFeatures.OPP_DIM) {
                    (rng.nextFloat() - 0.5f) * 0.2f
                  },
                biases = FloatArray(embDim),
                activation = Activation.SILU,
              ),
            ),
          ),
        valueHead =
          MlpModel(
            listOf(
              DenseLayer(
                inDim = MultiplayerFeatures.SELF_DIM + 2 * embDim + MultiplayerFeatures.GLOBAL_DIM,
                outDim = 1,
                weights =
                  FloatArray(
                    MultiplayerFeatures.SELF_DIM + 2 * embDim + MultiplayerFeatures.GLOBAL_DIM,
                  ) {
                    (rng.nextFloat() - 0.5f) * 0.2f
                  },
                biases = floatArrayOf(0.0f),
                activation = Activation.SIGMOID,
              ),
            ),
          ),
        selfDim = MultiplayerFeatures.SELF_DIM,
        oppDim = MultiplayerFeatures.OPP_DIM,
        globalDim = MultiplayerFeatures.GLOBAL_DIM,
      )

    val soloScratch = SoloEvalScratch(soloModel)
    val multiScratch = MultiplayerEvalScratch(soloModel, multiModel)
    val openMask = YahtzeeDiceMath.ALL_OPEN_MASK
    val opps =
      arrayOf(
        OpponentSnapshot(
          openMask = openMask,
          cappedUpper = 0,
          grandTotal = 0,
          soloExpectedRemaining = 210f,
        ),
        OpponentSnapshot(
          openMask = openMask,
          cappedUpper = 0,
          grandTotal = 0,
          soloExpectedRemaining = 210f,
        ),
      )

    for (rollCount in 1..3) {
      val soloDec =
        ExpertTurnEvaluator.decideSolo(
          dice = listOf(1, 3, 5, 5, 6),
          held = YahtzeeRules.INITIAL_HELD,
          rollCount = rollCount,
          openMask = openMask,
          cappedUpper = 0,
          soloModel = soloModel,
          scratch = soloScratch,
          random = Random(rollCount),
        )
      if (rollCount == 3) {
        soloDec.shouldBeInstanceOf<BotDecision.Score>()
      }

      val multiDec =
        ExpertTurnEvaluator.decideMultiplayer(
          dice = listOf(1, 3, 5, 5, 6),
          held = YahtzeeRules.INITIAL_HELD,
          rollCount = rollCount,
          openMask = openMask,
          cappedUpper = 0,
          grandTotal = 0,
          opponents = opps,
          oppCount = 2,
          soloModel = soloModel,
          multiModel = multiModel,
          scratch = multiScratch,
          random = Random(rollCount),
        )
      if (rollCount == 3) {
        multiDec.shouldBeInstanceOf<BotDecision.Score>()
      }
    }
  }

  @Test
  fun mismatchedModelSchemasFailFastAcrossAllEvaluatorEntryPoints() {
    fun linearMlp(inDim: Int, outDim: Int): MlpModel =
      MlpModel(
        listOf(
          DenseLayer(
            inDim = inDim,
            outDim = outDim,
            weights = FloatArray(outDim * inDim),
            biases = FloatArray(outDim),
            activation = Activation.LINEAR,
          ),
        ),
      )

    fun simpleDeepSets(selfDim: Int, oppDim: Int, globalDim: Int): DeepSetsValueModel {
      val embDim = 4
      return DeepSetsValueModel(
        oppEncoder = linearMlp(oppDim, embDim),
        valueHead = linearMlp(selfDim + 2 * embDim + globalDim, 1),
        selfDim = selfDim,
        oppDim = oppDim,
        globalDim = globalDim,
      )
    }

    val validSolo = linearMlp(SoloFeatures.DIM, 1)
    val soloTooFewInputs = linearMlp(SoloFeatures.DIM - 1, 1)
    val soloTooManyInputs = linearMlp(SoloFeatures.DIM + 1, 1)
    val soloWrongOutputs = linearMlp(SoloFeatures.DIM, 2)
    val badSoloModels = listOf(soloTooFewInputs, soloTooManyInputs, soloWrongOutputs)

    val validMulti =
      simpleDeepSets(
        selfDim = MultiplayerFeatures.SELF_DIM,
        oppDim = MultiplayerFeatures.OPP_DIM,
        globalDim = MultiplayerFeatures.GLOBAL_DIM,
      )
    val multiBadSelf =
      simpleDeepSets(
        selfDim = MultiplayerFeatures.SELF_DIM - 1,
        oppDim = MultiplayerFeatures.OPP_DIM,
        globalDim = MultiplayerFeatures.GLOBAL_DIM,
      )
    val multiBadOpp =
      simpleDeepSets(
        selfDim = MultiplayerFeatures.SELF_DIM,
        oppDim = MultiplayerFeatures.OPP_DIM - 1,
        globalDim = MultiplayerFeatures.GLOBAL_DIM,
      )
    val multiBadGlobal =
      simpleDeepSets(
        selfDim = MultiplayerFeatures.SELF_DIM,
        oppDim = MultiplayerFeatures.OPP_DIM,
        globalDim = MultiplayerFeatures.GLOBAL_DIM - 1,
      )
    val badMultiModels = listOf(multiBadSelf, multiBadOpp, multiBadGlobal)

    val validSoloScratch = SoloEvalScratch(validSolo)
    val validMultiScratch = MultiplayerEvalScratch(validSolo, validMulti)
    val dice = listOf(1, 2, 3, 4, 5)
    val chanceMask = 1 shl YahtzeeCategory.CHANCE.ordinal
    val completeOpp =
      arrayOf(
        OpponentSnapshot(
          openMask = 0,
          cappedUpper = 63,
          grandTotal = 200,
          soloExpectedRemaining = 0f,
        ),
      )

    for (badSolo in badSoloModels) {
      shouldThrow<IllegalArgumentException> { SoloEvalScratch(badSolo) }
      shouldThrow<IllegalArgumentException> { MultiplayerEvalScratch(badSolo, validMulti) }

      // Must fail fast even on terminal openMask == 0 and Round 13!
      val featBuf = FloatArray(SoloFeatures.DIM)
      val bufA = FloatArray(maxOf(badSolo.maxLayerWidth, SoloFeatures.DIM))
      val bufB = FloatArray(maxOf(badSolo.maxLayerWidth, SoloFeatures.DIM))
      shouldThrow<IllegalArgumentException> {
        ExpertTurnEvaluator.predictSoloRemaining(badSolo, 0, 0, featBuf, bufA, bufB)
      }
      shouldThrow<IllegalArgumentException> {
        ExpertTurnEvaluator.predictSoloRemaining(badSolo, chanceMask, 0, featBuf, bufA, bufB)
      }
      shouldThrow<IllegalArgumentException> {
        ExpertTurnEvaluator.soloOutcomeTable(chanceMask, 0, badSolo, validSoloScratch)
      }
      shouldThrow<IllegalArgumentException> {
        ExpertTurnEvaluator.decideSolo(
          dice = dice,
          held = YahtzeeRules.INITIAL_HELD,
          rollCount = 3,
          openMask = chanceMask,
          cappedUpper = 0,
          soloModel = badSolo,
          scratch = validSoloScratch,
        )
      }
      shouldThrow<IllegalArgumentException> {
        ExpertTurnEvaluator.multiplayerOutcomeTable(
          openMask = chanceMask,
          cappedUpper = 63,
          grandTotal = 200,
          opponents = completeOpp,
          oppCount = 1,
          soloModel = badSolo,
          multiModel = validMulti,
          scratch = validMultiScratch,
        )
      }
      shouldThrow<IllegalArgumentException> {
        ExpertTurnEvaluator.decideMultiplayer(
          dice = dice,
          held = YahtzeeRules.INITIAL_HELD,
          rollCount = 3,
          openMask = chanceMask,
          cappedUpper = 63,
          grandTotal = 200,
          opponents = completeOpp,
          oppCount = 1,
          soloModel = badSolo,
          multiModel = validMulti,
          scratch = validMultiScratch,
        )
      }
    }

    for (badMulti in badMultiModels) {
      shouldThrow<IllegalArgumentException> { MultiplayerEvalScratch(validSolo, badMulti) }
      shouldThrow<IllegalArgumentException> {
        ExpertTurnEvaluator.multiplayerOutcomeTable(
          openMask = chanceMask,
          cappedUpper = 63,
          grandTotal = 200,
          opponents = completeOpp,
          oppCount = 1,
          soloModel = validSolo,
          multiModel = badMulti,
          scratch = validMultiScratch,
        )
      }
      shouldThrow<IllegalArgumentException> {
        ExpertTurnEvaluator.decideMultiplayer(
          dice = dice,
          held = YahtzeeRules.INITIAL_HELD,
          rollCount = 3,
          openMask = chanceMask,
          cappedUpper = 63,
          grandTotal = 200,
          opponents = completeOpp,
          oppCount = 1,
          soloModel = validSolo,
          multiModel = badMulti,
          scratch = validMultiScratch,
        )
      }
    }
  }

  @Test
  fun soloPredTableOverloadsMatchModelOverloadsBitForBitAndRejectInvalidLength() {
    val rng = Random(4321)
    val soloModel =
      MlpModel(
        listOf(
          DenseLayer(
            inDim = SoloFeatures.DIM,
            outDim = 12,
            weights = FloatArray(12 * SoloFeatures.DIM) { (rng.nextFloat() - 0.5f) * 0.3f },
            biases = FloatArray(12) { (rng.nextFloat() - 0.5f) * 0.1f },
            activation = Activation.SILU,
          ),
          DenseLayer(
            inDim = 12,
            outDim = 1,
            weights = FloatArray(12) { (rng.nextFloat() - 0.5f) * 0.3f },
            biases = floatArrayOf(0.4f),
            activation = Activation.LINEAR,
          ),
        ),
      )

    val embDim = 6
    val multiModel =
      DeepSetsValueModel(
        oppEncoder =
          MlpModel(
            listOf(
              DenseLayer(
                inDim = MultiplayerFeatures.OPP_DIM,
                outDim = embDim,
                weights =
                  FloatArray(embDim * MultiplayerFeatures.OPP_DIM) {
                    (rng.nextFloat() - 0.5f) * 0.25f
                  },
                biases = FloatArray(embDim),
                activation = Activation.SILU,
              ),
            ),
          ),
        valueHead =
          MlpModel(
            listOf(
              DenseLayer(
                inDim = MultiplayerFeatures.SELF_DIM + 2 * embDim + MultiplayerFeatures.GLOBAL_DIM,
                outDim = 1,
                weights =
                  FloatArray(
                    MultiplayerFeatures.SELF_DIM + 2 * embDim + MultiplayerFeatures.GLOBAL_DIM,
                  ) {
                    (rng.nextFloat() - 0.5f) * 0.25f
                  },
                biases = floatArrayOf(-0.1f),
                activation = Activation.SIGMOID,
              ),
            ),
          ),
        selfDim = MultiplayerFeatures.SELF_DIM,
        oppDim = MultiplayerFeatures.OPP_DIM,
        globalDim = MultiplayerFeatures.GLOBAL_DIM,
      )

    val soloScratch = SoloEvalScratch(soloModel)
    val multiScratchModel = MultiplayerEvalScratch(soloModel, multiModel)
    val multiScratchTable = MultiplayerEvalScratch(soloModel, multiModel)

    // Populate soloPredTable entries needed for test states, plus deliberately poison terminal
    // entries 0..63 to prove terminal nextMask == 0 is always forced to exact 0f.
    val soloPredTable = FloatArray(ExpertTurnEvaluator.SOLO_PRED_TABLE_SIZE)
    for (u in 0..YahtzeeDiceMath.UPPER_BONUS_CAP) {
      soloPredTable[u] = 999.75f
    }

    val testCases =
      listOf(
        Triple(YahtzeeDiceMath.ALL_OPEN_MASK, 0, 0),
        Triple(
          (1 shl YahtzeeCategory.SIXES.ordinal) or (1 shl YahtzeeCategory.CHANCE.ordinal),
          51,
          180,
        ),
        Triple(
          (1 shl YahtzeeCategory.FIVES.ordinal) or (1 shl YahtzeeCategory.YAHTZEE.ordinal),
          63,
          210,
        ),
        Triple(1 shl YahtzeeCategory.SIXES.ordinal, 51, 200),
        Triple(1 shl YahtzeeCategory.CHANCE.ordinal, 63, 195),
      )

    for ((mask, _, _) in testCases) {
      for (cat in 0 until YahtzeeDiceMath.CATEGORY_COUNT) {
        if ((mask and (1 shl cat)) == 0) continue
        val nextMask = mask xor (1 shl cat)
        if (nextMask == 0) continue
        for (u in 0..YahtzeeDiceMath.UPPER_BONUS_CAP) {
          soloPredTable[(nextMask shl 6) or u] =
            ExpertTurnEvaluator.predictSoloRemaining(
              soloModel = soloModel,
              openMask = nextMask,
              cappedUpper = u,
              featureBuf = soloScratch.featureBuf,
              scratchA = soloScratch.mlpScratchA,
              scratchB = soloScratch.mlpScratchB,
            )
        }
      }
    }

    val incompleteOpps =
      arrayOf(
        OpponentSnapshot(
          openMask = 1 shl YahtzeeCategory.CHANCE.ordinal,
          cappedUpper = 50,
          grandTotal = 190,
          soloExpectedRemaining = 22.5f,
        ),
        OpponentSnapshot(
          openMask = 0,
          cappedUpper = 63,
          grandTotal = 220,
          soloExpectedRemaining = 0f,
        ),
      )
    val completeOpps =
      arrayOf(
        OpponentSnapshot(
          openMask = 0,
          cappedUpper = 63,
          grandTotal = 215,
          soloExpectedRemaining = 0f,
        ),
      )

    val tableSoloOut = FloatArray(YahtzeeDiceMath.CATEGORY_COUNT * YahtzeeDiceMath.MAX_SCORE_SLOTS)

    for ((openMask, cappedUpper, grandTotal) in testCases) {
      val modelSoloOut =
        ExpertTurnEvaluator.soloOutcomeTable(openMask, cappedUpper, soloModel, soloScratch)
      tableSoloOut.fill(Float.NaN)
      ExpertTurnEvaluator.soloOutcomeTable(openMask, cappedUpper, soloPredTable, tableSoloOut)

      for (cat in 0 until YahtzeeDiceMath.CATEGORY_COUNT) {
        if ((openMask and (1 shl cat)) == 0) continue
        val base = cat * YahtzeeDiceMath.MAX_SCORE_SLOTS
        val slotCount = YahtzeeDiceMath.categoryAchievableScores(cat).size
        for (slot in 0 until slotCount) {
          tableSoloOut[base + slot].toRawBits() shouldBe modelSoloOut[base + slot].toRawBits()
        }
      }

      for (opps in listOf(incompleteOpps, completeOpps)) {
        val modelMultiOut =
          ExpertTurnEvaluator.multiplayerOutcomeTable(
            openMask = openMask,
            cappedUpper = cappedUpper,
            grandTotal = grandTotal,
            opponents = opps,
            oppCount = opps.size,
            soloModel = soloModel,
            multiModel = multiModel,
            scratch = multiScratchModel,
          )
        multiScratchTable.turnScratch.outcomeValues.fill(Float.NaN)
        val tableMultiOut =
          ExpertTurnEvaluator.multiplayerOutcomeTable(
            openMask = openMask,
            cappedUpper = cappedUpper,
            grandTotal = grandTotal,
            opponents = opps,
            oppCount = opps.size,
            soloPredTable = soloPredTable,
            multiModel = multiModel,
            scratch = multiScratchTable,
          )
        for (cat in 0 until YahtzeeDiceMath.CATEGORY_COUNT) {
          if ((openMask and (1 shl cat)) == 0) continue
          val base = cat * YahtzeeDiceMath.MAX_SCORE_SLOTS
          val slotCount = YahtzeeDiceMath.categoryAchievableScores(cat).size
          for (slot in 0 until slotCount) {
            tableMultiOut[base + slot].toRawBits() shouldBe modelMultiOut[base + slot].toRawBits()
          }
        }
      }
    }

    // Invalid soloPredTable sizes fail fast.
    shouldThrow<IllegalArgumentException> {
      ExpertTurnEvaluator.soloOutcomeTable(
        openMask = YahtzeeDiceMath.ALL_OPEN_MASK,
        cappedUpper = 0,
        soloPredTable = FloatArray(100),
        outcomeValues = tableSoloOut,
      )
    }
    shouldThrow<IllegalArgumentException> {
      ExpertTurnEvaluator.multiplayerOutcomeTable(
        openMask = YahtzeeDiceMath.ALL_OPEN_MASK,
        cappedUpper = 0,
        grandTotal = 0,
        opponents = incompleteOpps,
        oppCount = incompleteOpps.size,
        soloPredTable = FloatArray(ExpertTurnEvaluator.SOLO_PRED_TABLE_SIZE - 1),
        multiModel = multiModel,
        scratch = multiScratchTable,
      )
    }
  }

  @Test
  fun counterfactualHelpersReturnExactDeterministicEvsAcrossRollsAndValidateInputs() {
    val chanceMask = 1 shl YahtzeeCategory.CHANCE.ordinal
    val scratch = ExpertTurnScratch()
    val chanceOutcomes =
      ExpertTurnEvaluator.soloOutcomeTable(
        openMask = chanceMask,
        cappedUpper = 0,
        outcomeValues =
          FloatArray(YahtzeeDiceMath.CATEGORY_COUNT * YahtzeeDiceMath.MAX_SCORE_SLOTS),
      ) { _, _ ->
        error("Terminal Round 13 must not query afterstateValue")
      }

    // Dice = [6, 6, 4, 3, 2] (Chance = 21):
    // Roll 2: best hold [6, 6, 4] has EV = 6+6+4+3.5+3.5 = 23.0; hold [6, 6] has EV = 6+6+3*3.5 =
    // 22.5.
    // Roll 1: best hold [6, 6] has EV = 6+6+3*4.25 = 24.75; hold [6, 6, 4] has EV = 6+6+4+2*4.25 =
    // 24.5.
    val diceIdx = YahtzeeDiceMath.diceToIndex(6, 6, 4, 3, 2)
    val hold66 = YahtzeeDiceMath.holdToIndex(listOf(6, 6))
    val hold664 = YahtzeeDiceMath.holdToIndex(listOf(6, 6, 4))

    val roll2HoldCf =
      ExpertTurnEvaluator.evaluateHoldCounterfactual(
        diceIndex = diceIdx,
        rollCount = 2,
        openMask = chanceMask,
        chosenHoldIndex = hold66,
        outcomeValues = chanceOutcomes,
        scratch = scratch,
      )
    roll2HoldCf.stopVal shouldBe 21.0f
    (abs(roll2HoldCf.bestHoldEv - 23.0f) <= eps).shouldBeTrue()
    (abs(roll2HoldCf.chosenHoldEv - 22.5f) <= eps).shouldBeTrue()

    val roll1HoldCf =
      ExpertTurnEvaluator.evaluateHoldCounterfactual(
        diceIndex = diceIdx,
        rollCount = 1,
        openMask = chanceMask,
        chosenHoldIndex = hold664,
        outcomeValues = chanceOutcomes,
        scratch = scratch,
      )
    roll1HoldCf.stopVal shouldBe 21.0f
    (abs(roll1HoldCf.bestHoldEv - 24.75f) <= eps).shouldBeTrue()
    (abs(roll1HoldCf.chosenHoldEv - 24.5f) <= eps).shouldBeTrue()

    val roll1ScoreCf =
      ExpertTurnEvaluator.evaluateScoreCounterfactual(
        diceIndex = diceIdx,
        rollCount = 1,
        openMask = chanceMask,
        chosenCategoryOrdinal = YahtzeeCategory.CHANCE.ordinal,
        outcomeValues = chanceOutcomes,
        scratch = scratch,
      )
    roll1ScoreCf.chosenCatEv shouldBe 21.0f
    roll1ScoreCf.bestCatOrdinal shouldBe YahtzeeCategory.CHANCE.ordinal
    roll1ScoreCf.bestCatEv shouldBe 21.0f
    roll1ScoreCf.stopVal shouldBe 21.0f
    (abs(roll1ScoreCf.bestHoldEv - 24.75f) <= eps).shouldBeTrue()

    val roll2ScoreCf =
      ExpertTurnEvaluator.evaluateScoreCounterfactual(
        diceIndex = diceIdx,
        rollCount = 2,
        openMask = chanceMask,
        chosenCategoryOrdinal = YahtzeeCategory.CHANCE.ordinal,
        outcomeValues = chanceOutcomes,
        scratch = scratch,
      )
    roll2ScoreCf.stopVal shouldBe 21.0f
    (abs(roll2ScoreCf.bestHoldEv - 23.0f) <= eps).shouldBeTrue()

    // Multi-category Roll 3 counterfactual: SIXES (12 + future 23 = 35) vs CHANCE (21 + future 10 =
    // 31).
    val twoOpenMask =
      (1 shl YahtzeeCategory.SIXES.ordinal) or (1 shl YahtzeeCategory.CHANCE.ordinal)
    val multiCatOutcomes =
      ExpertTurnEvaluator.soloOutcomeTable(
        openMask = twoOpenMask,
        cappedUpper = 63,
        outcomeValues =
          FloatArray(YahtzeeDiceMath.CATEGORY_COUNT * YahtzeeDiceMath.MAX_SCORE_SLOTS),
      ) { nextMask, _ ->
        if (nextMask == chanceMask) 23f else 10f
      }
    val roll3ScoreCf =
      ExpertTurnEvaluator.evaluateScoreCounterfactual(
        diceIndex = diceIdx,
        rollCount = 3,
        openMask = twoOpenMask,
        chosenCategoryOrdinal = YahtzeeCategory.CHANCE.ordinal,
        outcomeValues = multiCatOutcomes,
        scratch = scratch,
      )
    roll3ScoreCf.chosenCatEv shouldBe 31.0f
    roll3ScoreCf.bestCatOrdinal shouldBe YahtzeeCategory.SIXES.ordinal
    roll3ScoreCf.bestCatEv shouldBe 35.0f
    roll3ScoreCf.stopVal shouldBe 35.0f
    roll3ScoreCf.bestHoldEv shouldBe Float.NEGATIVE_INFINITY

    // Validation failures.
    shouldThrow<IllegalArgumentException> {
      ExpertTurnEvaluator.evaluateScoreCounterfactual(
        diceIndex = diceIdx,
        rollCount = 3,
        openMask = chanceMask,
        chosenCategoryOrdinal = YahtzeeCategory.SIXES.ordinal,
        outcomeValues = chanceOutcomes,
        scratch = scratch,
      )
    }
    shouldThrow<IllegalArgumentException> {
      ExpertTurnEvaluator.evaluateHoldCounterfactual(
        diceIndex = diceIdx,
        rollCount = 3,
        openMask = chanceMask,
        chosenHoldIndex = hold66,
        outcomeValues = chanceOutcomes,
        scratch = scratch,
      )
    }
    val invalidHoldForDice = YahtzeeDiceMath.holdToIndex(listOf(5, 5))
    shouldThrow<IllegalArgumentException> {
      ExpertTurnEvaluator.evaluateHoldCounterfactual(
        diceIndex = diceIdx,
        rollCount = 2,
        openMask = chanceMask,
        chosenHoldIndex = invalidHoldForDice,
        outcomeValues = chanceOutcomes,
        scratch = scratch,
      )
    }
  }
}
