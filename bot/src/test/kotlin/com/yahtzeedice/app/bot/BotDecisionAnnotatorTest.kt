package com.yahtzeedice.app.bot

import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeRules
import io.kotest.matchers.shouldBe
import kotlin.random.Random
import org.junit.Test

class BotDecisionAnnotatorTest {

  @Test
  fun annotateScoreClassifiesJackpotsZeroScratchesAndRoutineScores() {
    BotDecisionAnnotator.annotateScore(
      YahtzeeCategory.YAHTZEE,
      YahtzeeRules.YAHTZEE_POINTS,
    ) shouldBe
      BotDecision.Score(
        YahtzeeCategory.YAHTZEE,
        pacing = BotDecisionPacing.PEAK,
        intent = BotIntent.ScoreYahtzee,
      )
    BotDecisionAnnotator.annotateScore(
      YahtzeeCategory.LARGE_STRAIGHT,
      YahtzeeRules.LARGE_STRAIGHT_POINTS,
    ) shouldBe
      BotDecision.Score(
        YahtzeeCategory.LARGE_STRAIGHT,
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.ScoreLargeStraight,
      )
    BotDecisionAnnotator.annotateScore(
      YahtzeeCategory.FULL_HOUSE,
      YahtzeeRules.FULL_HOUSE_POINTS,
    ) shouldBe
      BotDecision.Score(
        YahtzeeCategory.FULL_HOUSE,
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.ScoreFullHouse,
      )
    BotDecisionAnnotator.annotateScore(
      YahtzeeCategory.SMALL_STRAIGHT,
      YahtzeeRules.SMALL_STRAIGHT_POINTS,
    ) shouldBe
      BotDecision.Score(
        YahtzeeCategory.SMALL_STRAIGHT,
        pacing = BotDecisionPacing.ROUTINE,
        intent = null,
      )

    // Forced zero scratches: HIGH for Yahtzee & Large Straight, MODERATE for ordinary categories.
    BotDecisionAnnotator.annotateScore(YahtzeeCategory.YAHTZEE, 0) shouldBe
      BotDecision.Score(
        YahtzeeCategory.YAHTZEE,
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.ScratchZero(YahtzeeCategory.YAHTZEE),
      )
    BotDecisionAnnotator.annotateScore(YahtzeeCategory.LARGE_STRAIGHT, 0) shouldBe
      BotDecision.Score(
        YahtzeeCategory.LARGE_STRAIGHT,
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.ScratchZero(YahtzeeCategory.LARGE_STRAIGHT),
      )
    BotDecisionAnnotator.annotateScore(YahtzeeCategory.ONES, 0) shouldBe
      BotDecision.Score(
        YahtzeeCategory.ONES,
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.ScratchZero(YahtzeeCategory.ONES),
      )
  }

  @Test
  fun suspensePacingEscalatesOnNearBigHandsAndJackpotScoresInBeginnerStrategy() {
    // Near-Yahtzee reroll: HIGH on Roll 1 -> 2, PEAK on Roll 2 -> 3, ROUTINE if Yahtzee is closed.
    BeginnerBotStrategy.decide(playingState(dice = listOf(6, 6, 6, 6, 2), rollCount = 1))
      .pacing shouldBe BotDecisionPacing.HIGH
    BeginnerBotStrategy.decide(playingState(dice = listOf(6, 6, 6, 6, 2), rollCount = 2))
      .pacing shouldBe BotDecisionPacing.PEAK
    val noYahtzee = YahtzeeCategory.entries.toSet() - YahtzeeCategory.YAHTZEE
    BeginnerBotStrategy.decide(
        playingState(dice = listOf(6, 6, 6, 6, 2), rollCount = 2, open = noYahtzee),
      )
      .pacing shouldBe BotDecisionPacing.ROUTINE

    // Near-Large-Straight reroll (with Small Straight closed so Beginner rolls for 40):
    // HIGH on Roll 1 -> 2, PEAK on Roll 2 -> 3.
    val noSmallStraight = YahtzeeCategory.entries.toSet() - YahtzeeCategory.SMALL_STRAIGHT
    BeginnerBotStrategy.decide(
        playingState(dice = listOf(1, 2, 3, 4, 4), rollCount = 1, open = noSmallStraight),
      )
      .pacing shouldBe BotDecisionPacing.HIGH
    BeginnerBotStrategy.decide(
        playingState(dice = listOf(1, 2, 3, 4, 4), rollCount = 2, open = noSmallStraight),
      )
      .pacing shouldBe BotDecisionPacing.PEAK

    // Near-Full-House reroll (Two Pair): MODERATE on Roll 1 -> 2, HIGH on Roll 2 -> 3.
    BotDecisionAnnotator.annotateHold(
        validateTurnContext(playingState(dice = listOf(2, 2, 4, 4, 1), rollCount = 1)),
        listOf(true, true, true, true, false),
      )
      .pacing shouldBe BotDecisionPacing.MODERATE
    BotDecisionAnnotator.annotateHold(
        validateTurnContext(playingState(dice = listOf(2, 2, 5, 5, 1), rollCount = 2)),
        listOf(true, true, true, true, false),
      )
      .pacing shouldBe BotDecisionPacing.HIGH

    // Jackpot scores on Roll 3 (not only Roll 1/2 early stops).
    BeginnerBotStrategy.decide(
      playingState(dice = listOf(5, 5, 5, 5, 5), rollCount = 3),
    ) shouldBe
      BotDecision.Score(
        YahtzeeCategory.YAHTZEE,
        pacing = BotDecisionPacing.PEAK,
        intent = BotIntent.ScoreYahtzee,
      )
    BeginnerBotStrategy.decide(
      playingState(dice = listOf(1, 2, 3, 4, 5), rollCount = 3),
    ) shouldBe
      BotDecision.Score(
        YahtzeeCategory.LARGE_STRAIGHT,
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.ScoreLargeStraight,
      )
    BeginnerBotStrategy.decide(
      playingState(dice = listOf(3, 3, 3, 2, 2), rollCount = 3),
    ) shouldBe
      BotDecision.Score(
        YahtzeeCategory.FULL_HOUSE,
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.ScoreFullHouse,
      )

    // Forced zero scratches on Roll 3.
    BeginnerBotStrategy.decide(
      playingState(
        dice = listOf(1, 2, 3, 5, 6),
        rollCount = 3,
        open = setOf(YahtzeeCategory.YAHTZEE),
      ),
    ) shouldBe
      BotDecision.Score(
        YahtzeeCategory.YAHTZEE,
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.ScratchZero(YahtzeeCategory.YAHTZEE),
      )
    BeginnerBotStrategy.decide(
      playingState(
        dice = listOf(1, 2, 3, 5, 6),
        rollCount = 3,
        open = setOf(YahtzeeCategory.LARGE_STRAIGHT),
      ),
    ) shouldBe
      BotDecision.Score(
        YahtzeeCategory.LARGE_STRAIGHT,
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.ScratchZero(YahtzeeCategory.LARGE_STRAIGHT),
      )
    BeginnerBotStrategy.decide(
      playingState(
        dice = listOf(2, 2, 3, 5, 6),
        rollCount = 3,
        open = setOf(YahtzeeCategory.ONES),
      ),
    ) shouldBe
      BotDecision.Score(
        YahtzeeCategory.ONES,
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.ScratchZero(YahtzeeCategory.ONES),
      )

    // Routine non-jackpot positive score stays ROUTINE with null intent; routine pair keeps face.
    BeginnerBotStrategy.decide(
      playingState(dice = listOf(1, 2, 3, 4, 6), rollCount = 3),
    ) shouldBe
      BotDecision.Score(
        YahtzeeCategory.SMALL_STRAIGHT,
        pacing = BotDecisionPacing.ROUTINE,
        intent = null,
      )
    val pairDecision =
      BeginnerBotStrategy.decide(
        playingState(
          dice = listOf(4, 4, 1, 2, 6),
          rollCount = 1,
          open = setOf(YahtzeeCategory.THREE_OF_A_KIND, YahtzeeCategory.YAHTZEE),
        ),
      )
    pairDecision.pacing shouldBe BotDecisionPacing.ROUTINE
    pairDecision.intent shouldBe BotIntent.KeepFace(4)
  }

  @Test
  fun annotateHoldSplitsChaseChanceAndKeepHighDiceBasedOnOpenChanceCategory() {
    // Unmatched high dice [5, 6] with CHANCE open -> ChaseChance.
    val chanceOpenContext =
      validateTurnContext(
        playingState(
          dice = listOf(1, 2, 4, 5, 6),
          rollCount = 1,
          open = setOf(YahtzeeCategory.CHANCE),
        ),
      )
    BotDecisionAnnotator.annotateHold(
      chanceOpenContext,
      listOf(false, false, false, true, true),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(false, false, false, true, true),
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.ChaseChance,
      )

    // Same unmatched high dice [5, 6] with CHANCE closed -> KeepHighDice.
    val chanceClosedContext =
      validateTurnContext(
        playingState(
          dice = listOf(1, 2, 4, 5, 6),
          rollCount = 1,
          open = setOf(YahtzeeCategory.THREE_OF_A_KIND),
        ),
      )
    BotDecisionAnnotator.annotateHold(
      chanceClosedContext,
      listOf(false, false, false, true, true),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(false, false, false, true, true),
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.KeepHighDice,
      )

    // Single high die [6] when upper/kind/Yahtzee/FH are closed: ChaseChance vs KeepHighDice.
    BotDecisionAnnotator.annotateHold(
        chanceOpenContext,
        listOf(false, false, false, false, true),
      )
      .intent shouldBe BotIntent.ChaseChance

    val smallStraightOnlyContext =
      validateTurnContext(
        playingState(
          dice = listOf(1, 2, 4, 5, 6),
          rollCount = 1,
          open = setOf(YahtzeeCategory.SMALL_STRAIGHT),
        ),
      )
    BotDecisionAnnotator.annotateHold(
        smallStraightOnlyContext,
        listOf(false, false, false, false, true),
      )
      .intent shouldBe BotIntent.KeepHighDice

    // Two pair of 5s and 6s when Full House is closed: ChaseChance if Chance open, else
    // KeepHighDice.
    val highTwoPairChance =
      validateTurnContext(
        playingState(
          dice = listOf(5, 5, 6, 6, 2),
          rollCount = 1,
          open = setOf(YahtzeeCategory.CHANCE),
        ),
      )
    BotDecisionAnnotator.annotateHold(
        highTwoPairChance,
        listOf(true, true, true, true, false),
      )
      .intent shouldBe BotIntent.ChaseChance

    val highTwoPairNoChance =
      validateTurnContext(
        playingState(
          dice = listOf(5, 5, 6, 6, 2),
          rollCount = 1,
          open = setOf(YahtzeeCategory.THREE_OF_A_KIND),
        ),
      )
    BotDecisionAnnotator.annotateHold(
        highTwoPairNoChance,
        listOf(true, true, true, true, false),
      )
      .intent shouldBe BotIntent.KeepHighDice
  }

  @Test
  fun annotateHoldClassifiesFullHouseDrawsBoostKickersGappedStraightsAndMonkeyStaysUnannotated() {
    val fullHouseOnly = setOf(YahtzeeCategory.FULL_HOUSE)
    BeginnerBotStrategy.decide(
        playingState(dice = listOf(4, 4, 4, 1, 2), rollCount = 1, open = fullHouseOnly),
      )
      .intent shouldBe BotIntent.ChaseFullHouse
    BeginnerBotStrategy.decide(
        playingState(dice = listOf(4, 4, 1, 2, 6), rollCount = 1, open = fullHouseOnly),
      )
      .intent shouldBe BotIntent.ChaseFullHouse

    // 4-of-a-kind with Yahtzee closed emits KeepFace (not ChaseYahtzee).
    val noYahtzeeContext =
      validateTurnContext(
        playingState(
          dice = listOf(6, 6, 6, 6, 2),
          rollCount = 1,
          open = YahtzeeCategory.entries.toSet() - YahtzeeCategory.YAHTZEE,
        ),
      )
    BotDecisionAnnotator.annotateHold(
        noYahtzeeContext,
        listOf(true, true, true, true, false),
      )
      .intent shouldBe BotIntent.KeepFace(6)

    // Gapped 4-card straight draw (1-2-3-5) with Large Straight open escalates like a 4-straight.
    val gappedStraightContext =
      validateTurnContext(
        playingState(
          dice = listOf(1, 2, 3, 5, 5),
          rollCount = 2,
          open = setOf(YahtzeeCategory.LARGE_STRAIGHT),
        ),
      )
    BotDecisionAnnotator.annotateHold(
      gappedStraightContext,
      listOf(true, true, true, true, false),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(true, true, true, true, false),
        pacing = BotDecisionPacing.PEAK,
        intent = BotIntent.ChaseLargeStraight,
      )

    // Three-of-a-kind + high kicker (3+1) when only Three of a Kind is open -> BoostKickers.
    val kickerContext =
      validateTurnContext(
        playingState(
          dice = listOf(3, 3, 3, 6, 1),
          rollCount = 1,
          open = setOf(YahtzeeCategory.THREE_OF_A_KIND),
        ),
      )
    BotDecisionAnnotator.annotateHold(
      kickerContext,
      listOf(true, true, true, true, false),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(true, true, true, true, false),
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.BoostKickers,
      )

    // Monkey never emits Telegraph intents or suspense pacing.
    val monkeyDecision =
      MonkeyBotStrategy.decide(
        playingState(dice = listOf(6, 6, 6, 6, 2), rollCount = 1),
        Random(42),
      )
    monkeyDecision.pacing shouldBe BotDecisionPacing.ROUTINE
    monkeyDecision.intent shouldBe null
  }

  @Test
  fun annotateHoldClassifiesStraightOnlyFiveSixSeedAsChaseStraightWithoutAffectingOtherOpenBoxes() {
    // Straight-only [5, 6] seed (Chance, 3oK, 4oK, Fives, Sixes all closed) -> ChaseStraight!
    for (straightOpen in
      listOf(
        setOf(YahtzeeCategory.SMALL_STRAIGHT),
        setOf(YahtzeeCategory.LARGE_STRAIGHT),
        setOf(YahtzeeCategory.SMALL_STRAIGHT, YahtzeeCategory.LARGE_STRAIGHT),
        setOf(YahtzeeCategory.SMALL_STRAIGHT, YahtzeeCategory.YAHTZEE, YahtzeeCategory.ONES),
      )) {
      val ctx =
        validateTurnContext(
          playingState(dice = listOf(1, 1, 2, 5, 6), rollCount = 1, open = straightOpen),
        )
      BotDecisionAnnotator.annotateHold(ctx, listOf(false, false, false, true, true)) shouldBe
        BotDecision.HoldAndRoll(
          targetHeld = listOf(false, false, false, true, true),
          pacing = BotDecisionPacing.ROUTINE,
          intent = BotIntent.ChaseStraight,
        )
    }

    // When Chance is open alongside a straight, holding [5, 6] stays ChaseChance.
    val withChance =
      validateTurnContext(
        playingState(
          dice = listOf(1, 1, 2, 5, 6),
          rollCount = 1,
          open = setOf(YahtzeeCategory.SMALL_STRAIGHT, YahtzeeCategory.CHANCE),
        ),
      )
    BotDecisionAnnotator.annotateHold(withChance, listOf(false, false, false, true, true))
      .intent shouldBe BotIntent.ChaseChance

    // When 3oK, 4oK, Fives, or Sixes is open alongside a straight, [5, 6] stays KeepHighDice.
    for (highBox in
      listOf(
        YahtzeeCategory.THREE_OF_A_KIND,
        YahtzeeCategory.FOUR_OF_A_KIND,
        YahtzeeCategory.FIVES,
        YahtzeeCategory.SIXES,
      )) {
      val ctx =
        validateTurnContext(
          playingState(
            dice = listOf(1, 1, 2, 5, 6),
            rollCount = 1,
            open = setOf(YahtzeeCategory.SMALL_STRAIGHT, highBox),
          ),
        )
      BotDecisionAnnotator.annotateHold(ctx, listOf(false, false, false, true, true))
        .intent shouldBe BotIntent.KeepHighDice
    }
  }

  @Test
  fun enrichedAnnotatorEnforcesHandPriorityAcrossScoresAndHolds() {
    // ClinchUpperBonus outranks PROTECT_LEAD and SMART_DUMP on scores.
    val nearClinchState =
      playingState(
        dice = listOf(6, 6, 6, 2, 1),
        rollCount = 3,
        open = setOf(YahtzeeCategory.SIXES, YahtzeeCategory.CHANCE),
      )
    val nearClinchCard =
      nearClinchState.currentPlayer!!.copy(
        scores =
          nearClinchState.currentPlayer!!.scores +
            mapOf(
              YahtzeeCategory.ONES to 3,
              YahtzeeCategory.TWOS to 6,
              YahtzeeCategory.THREES to 9,
              YahtzeeCategory.FOURS to 12,
              YahtzeeCategory.FIVES to 15,
            ),
      )
    val clinchContext = validateTurnContext(nearClinchState.copy(players = listOf(nearClinchCard)))
    val clinchPace = UpperBonusPace.analyze(nearClinchCard)
    BotEnrichedAnnotator.annotateScore(
      clinchContext,
      clinchPace,
      BotScoreChoice(YahtzeeCategory.SIXES, BotScoreReason.PROTECT_LEAD),
    ) shouldBe
      BotDecision.Score(
        category = YahtzeeCategory.SIXES,
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.ClinchUpperBonus,
      )

    // BreakFullHouse emits HIGH pacing and preserves the triple face.
    val fhContext = validateTurnContext(playingState(dice = listOf(6, 6, 6, 2, 2), rollCount = 1))
    val neutralScoreboard =
      BotScoreboardAnalyzer.analyze(playingState(dice = listOf(6, 6, 6, 2, 2), rollCount = 1))
    BotEnrichedAnnotator.annotateHold(
      fhContext,
      neutralScoreboard,
      BotHoldChoice(
        targetHeld = listOf(true, true, true, false, false),
        reason = BotHoldReason.BREAK_FULL_HOUSE,
        breakFullHouseFace = 6,
      ),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, true, false, false),
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.BreakFullHouse(6),
      )

    // High-drama ChaseYahtzee stays on top of COMEBACK_SWING on holds.
    val yahtzeeChaseCtx =
      validateTurnContext(playingState(dice = listOf(6, 6, 6, 6, 2), rollCount = 2))
    BotEnrichedAnnotator.annotateHold(
      yahtzeeChaseCtx,
      neutralScoreboard,
      BotHoldChoice(
        targetHeld = listOf(true, true, true, true, false),
        reason = BotHoldReason.COMEBACK_SWING,
      ),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, true, true, false),
        pacing = BotDecisionPacing.PEAK,
        intent = BotIntent.ChaseYahtzee,
      )

    // ProtectLead never masks a 5-die RerollAll hold.
    val rerollCtx = validateTurnContext(playingState(dice = listOf(1, 2, 3, 5, 6), rollCount = 1))
    val protectScoreboard = neutralScoreboard.copy(mode = ScoreboardMode.PROTECT_LEAD)
    BotEnrichedAnnotator.annotateHold(
      rerollCtx,
      protectScoreboard,
      BotHoldChoice(
        targetHeld = YahtzeeRules.INITIAL_HELD,
        reason = BotHoldReason.PROTECT_LEAD,
      ),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = YahtzeeRules.INITIAL_HELD,
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.RerollAll,
      )
  }
}
