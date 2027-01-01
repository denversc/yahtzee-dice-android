package com.yahtzeedice.app.bot

import com.yahtzeedice.app.engine.BotIntelligence
import com.yahtzeedice.app.engine.GamePhase
import com.yahtzeedice.app.engine.PlayerScorecard
import com.yahtzeedice.app.engine.PlayerType
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeGameState
import com.yahtzeedice.app.engine.YahtzeeRules
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlin.random.Random
import org.junit.Test

class AdvancedBotStrategyTest {

  private fun scorecard(
    name: String,
    scores: Map<YahtzeeCategory, Int>,
    intelligence: BotIntelligence = BotIntelligence.ADVANCED,
  ): PlayerScorecard =
    PlayerScorecard(
      name = name,
      scores = scores,
      type = PlayerType.Bot(intelligence),
    )

  private fun multiplayerState(
    players: List<PlayerScorecard>,
    currentPlayerIndex: Int = 0,
    dice: List<Int>,
    rollCount: Int,
    held: List<Boolean> = YahtzeeRules.INITIAL_HELD,
  ): YahtzeeGameState =
    YahtzeeGameState(
      phase = GamePhase.PLAYING,
      players = players,
      currentPlayerIndex = currentPlayerIndex,
      dice = dice,
      held = held,
      rollCount = rollCount,
    )

  private fun soloStateWithScores(
    scores: Map<YahtzeeCategory, Int>,
    dice: List<Int>,
    rollCount: Int,
    held: List<Boolean> = YahtzeeRules.INITIAL_HELD,
  ): YahtzeeGameState =
    multiplayerState(
      players = listOf(scorecard("Advanced 1", scores)),
      currentPlayerIndex = 0,
      dice = dice,
      rollCount = rollCount,
      held = held,
    )

  private fun partialCardWithTotal(
    name: String,
    open: Set<YahtzeeCategory>,
    targetTotal: Int,
    intelligence: BotIntelligence = BotIntelligence.ADVANCED,
  ): PlayerScorecard {
    val closed = YahtzeeCategory.entries.filter { it !in open }
    val scores = closed.associateWithTo(LinkedHashMap()) { 0 }
    var remaining = targetTotal
    val caps =
      mapOf(
        YahtzeeCategory.YAHTZEE to 50,
        YahtzeeCategory.LARGE_STRAIGHT to 40,
        YahtzeeCategory.SMALL_STRAIGHT to 30,
        YahtzeeCategory.FULL_HOUSE to 25,
        YahtzeeCategory.THREE_OF_A_KIND to 30,
        YahtzeeCategory.FOUR_OF_A_KIND to 30,
        YahtzeeCategory.CHANCE to 30,
        YahtzeeCategory.SIXES to 18,
        YahtzeeCategory.FIVES to 15,
        YahtzeeCategory.FOURS to 12,
        YahtzeeCategory.THREES to 9,
        YahtzeeCategory.TWOS to 6,
        YahtzeeCategory.ONES to 2,
      )
    var upperUsed = 0
    for (cat in closed.sortedByDescending { !it.isUpper }) {
      val cap =
        if (cat.isUpper) {
          minOf(caps.getValue(cat), (YahtzeeRules.UPPER_BONUS_THRESHOLD - 1) - upperUsed)
        } else {
          caps.getValue(cat)
        }
      val take = remaining.coerceIn(0, cap.coerceAtLeast(0))
      scores[cat] = take
      remaining -= take
      if (cat.isUpper) upperUsed += take
    }
    require(remaining == 0) {
      "Could not construct card for open=$open targetTotal=$targetTotal (remaining=$remaining)"
    }
    val card = scorecard(name, scores, intelligence)
    card.grandTotal shouldBe targetTotal
    return card
  }

  private fun fullCardWithTotal(
    name: String,
    targetTotal: Int,
    intelligence: BotIntelligence = BotIntelligence.INTERMEDIATE,
  ): PlayerScorecard =
    partialCardWithTotal(
      name = name,
      open = emptySet(),
      targetTotal = targetTotal,
      intelligence = intelligence,
    )

  // ---------------------------------------------------------------------------
  // 1. BreakFullHouse (CalculatedBreak: Roll 1, Roll 2, PROTECT_LEAD, COMEBACK_SWING)
  // ---------------------------------------------------------------------------

  @Test
  fun breakFullHouseBreaksHighFullHousesOnRoll1InNeutralAndNeverBreaksLowOnes() {
    // Roll 1 6-6-6-2-2 with Sixes open & bonus alive -> BreakFullHouse(6) with HIGH pacing.
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = emptyMap(), dice = listOf(6, 2, 6, 2, 6), rollCount = 1),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, false, true, false, true),
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.BreakFullHouse(6),
      )

    // Roll 1 5-5-5-2-2 with Fives open & bonus alive -> BreakFullHouse(5) with HIGH pacing.
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = emptyMap(), dice = listOf(5, 5, 2, 5, 2), rollCount = 1),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, false, true, false),
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.BreakFullHouse(5),
      )

    // Roll 1 4-4-4-6-6 (triple <= 4) in NEUTRAL -> never broken, locks Full House (25).
    for (tripleFace in 1..4) {
      val pairFace = if (tripleFace == 6) 5 else 6
      AdvancedBotStrategy.DEFAULT.decide(
        soloStateWithScores(
          scores = emptyMap(),
          dice = listOf(tripleFace, tripleFace, tripleFace, pairFace, pairFace),
          rollCount = 1,
        ),
        Random(1),
      ) shouldBe
        BotDecision.Score(
          category = YahtzeeCategory.FULL_HOUSE,
          pacing = BotDecisionPacing.MODERATE,
          intent = BotIntent.ScoreFullHouse,
        )
    }

    // Bonus dead, Sixes open + Four of a Kind open -> Roll 1 6-6-6-2-2 still breaks!
    val deadBonus =
      mapOf(
        YahtzeeCategory.THREES to 0,
        YahtzeeCategory.FOURS to 0,
        YahtzeeCategory.FIVES to 0,
        YahtzeeCategory.YAHTZEE to 0,
      )
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = deadBonus, dice = listOf(6, 6, 6, 2, 2), rollCount = 1),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, true, false, false),
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.BreakFullHouse(6),
      )

    // Sixes closed, Four of a Kind + Yahtzee both open -> Roll 1 6-6-6-2-2 still breaks!
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(
        scores = mapOf(YahtzeeCategory.SIXES to 18),
        dice = listOf(6, 6, 6, 2, 2),
        rollCount = 1,
      ),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, true, false, false),
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.BreakFullHouse(6),
      )

    // Late NEUTRAL (turnsRemaining < 4): never breaks 6-6-6-2-2; banks Full House (25).
    val threeTurnsLeft =
      YahtzeeCategory.entries
        .filter {
          it !in setOf(YahtzeeCategory.FULL_HOUSE, YahtzeeCategory.SIXES, YahtzeeCategory.YAHTZEE)
        }
        .associateWith { 5 }
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = threeTurnsLeft, dice = listOf(6, 6, 6, 2, 2), rollCount = 1),
      Random(1),
    ) shouldBe
      BotDecision.Score(
        category = YahtzeeCategory.FULL_HOUSE,
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.ScoreFullHouse,
      )
  }

  @Test
  fun breakFullHouseRoll2RespectsPaceAndTemperamentTuning() {
    // At par (parDelta == 0) with Sixes, 4oK, and Yahtzee open on Roll 2:
    val atParState =
      soloStateWithScores(
        scores = mapOf(YahtzeeCategory.FOURS to 12),
        dice = listOf(6, 6, 6, 3, 3),
        rollCount = 2,
      )
    // BALANCED & CONSERVATIVE lock Full House (25) on Roll 2 when on pace.
    AdvancedBotStrategy(BotTemperament.BALANCED).decide(atParState, Random(1)) shouldBe
      BotDecision.Score(
        category = YahtzeeCategory.FULL_HOUSE,
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.ScoreFullHouse,
      )
    AdvancedBotStrategy(BotTemperament.CONSERVATIVE).decide(atParState, Random(1)) shouldBe
      BotDecision.Score(
        category = YahtzeeCategory.FULL_HOUSE,
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.ScoreFullHouse,
      )
    // BONUS_MINDED and AGGRESSIVE (with Yahtzee + 4oK open) break 6-6-6-3-3 on Roll 2.
    AdvancedBotStrategy(BotTemperament.BONUS_MINDED).decide(atParState, Random(1)) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, true, false, false),
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.BreakFullHouse(6),
      )
    AdvancedBotStrategy(BotTemperament.AGGRESSIVE).decide(atParState, Random(1)) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, true, false, false),
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.BreakFullHouse(6),
      )

    // Behind par (parDelta = -2 from Ones = 1) with Sixes open & bonus alive -> all temperaments
    // break 6-6-6-3-3 on Roll 2!
    val behindParState =
      soloStateWithScores(
        scores = mapOf(YahtzeeCategory.ONES to 1),
        dice = listOf(6, 6, 6, 3, 3),
        rollCount = 2,
      )
    for (temperament in BotTemperament.entries) {
      AdvancedBotStrategy(temperament).decide(behindParState, Random(1)) shouldBe
        BotDecision.HoldAndRoll(
          targetHeld = listOf(true, true, true, false, false),
          pacing = BotDecisionPacing.HIGH,
          intent = BotIntent.BreakFullHouse(6),
        )
    }

    // Roll 2 5-5-5-2-2 is never broken in NEUTRAL even when behind par.
    val roll2FivesBehindPar =
      soloStateWithScores(
        scores = mapOf(YahtzeeCategory.ONES to 1),
        dice = listOf(5, 5, 5, 2, 2),
        rollCount = 2,
      )
    for (temperament in BotTemperament.entries) {
      AdvancedBotStrategy(temperament).decide(roll2FivesBehindPar, Random(1)) shouldBe
        BotDecision.Score(
          category = YahtzeeCategory.FULL_HOUSE,
          pacing = BotDecisionPacing.MODERATE,
          intent = BotIntent.ScoreFullHouse,
        )
    }
  }

  @Test
  fun breakFullHouseNeverFiresInProtectLeadOrWhenFullHouseIsAlreadyClosed() {
    // PROTECT_LEAD with 4 turns left, ahead of challenger by 6 projected points: NEVER breaks
    // even Roll 1 6-6-6-2-2 with Sixes open and bonus alive!
    val open =
      setOf(
        YahtzeeCategory.SIXES,
        YahtzeeCategory.FULL_HOUSE,
        YahtzeeCategory.FOUR_OF_A_KIND,
        YahtzeeCategory.YAHTZEE,
      )
    val myCard =
      scorecard(
        "Advanced 1",
        mapOf(
          YahtzeeCategory.ONES to 3,
          YahtzeeCategory.TWOS to 6,
          YahtzeeCategory.THREES to 9,
          YahtzeeCategory.FOURS to 12,
          YahtzeeCategory.FIVES to 15,
          YahtzeeCategory.THREE_OF_A_KIND to 22,
          YahtzeeCategory.SMALL_STRAIGHT to 30,
          YahtzeeCategory.LARGE_STRAIGHT to 40,
          YahtzeeCategory.CHANCE to 23,
        ),
      ) // grandTotal = 160, upper = 45 (needs 18 from Sixes for +35 bonus), projected ~234
    val challenger = fullCardWithTotal("Intermediate 1", targetTotal = 228)
    val protectState =
      multiplayerState(
        players = listOf(myCard, challenger),
        dice = listOf(6, 6, 6, 2, 2),
        rollCount = 1,
      )
    BotScoreboardAnalyzer.analyze(
        protectState,
        AdvancedTemperamentProfile.forAdvanced(BotTemperament.BALANCED),
      )
      .mode shouldBe ScoreboardMode.PROTECT_LEAD

    AdvancedBotStrategy.DEFAULT.decide(protectState, Random(1)) shouldBe
      BotDecision.Score(
        category = YahtzeeCategory.FULL_HOUSE,
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.ScoreFullHouse,
      )

    // When FULL_HOUSE is already closed, holding 6-6-6 from 6-6-6-2-2 emits ChaseUpperBonus(6),
    // NEVER BreakFullHouse(6).
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(
        scores = mapOf(YahtzeeCategory.FULL_HOUSE to 25),
        dice = listOf(6, 6, 6, 2, 2),
        rollCount = 1,
      ),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, true, false, false),
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.ChaseUpperBonus(6),
      )
    open.size shouldBe 4
  }

  @Test
  fun breakFullHouseInComebackSwingRespectsPostBankProjectionAndNonMandatoryLegTheorem() {
    // 1. Trailing by 40 with {FULL_HOUSE, YAHTZEE} open: banking 25 still leaves typical finish
    //    (210) below 220, and Yahtzee (50 >= 40) reaches target WITHOUT Full House -> breaks
    //    2-2-2-5-5!
    val meVsYahtzee =
      partialCardWithTotal(
        "Advanced 1",
        open = setOf(YahtzeeCategory.FULL_HOUSE, YahtzeeCategory.YAHTZEE),
        targetTotal = 180,
      )
    val leader220 = fullCardWithTotal("Intermediate 1", targetTotal = 220)
    AdvancedBotStrategy.DEFAULT.decide(
      multiplayerState(
        players = listOf(meVsYahtzee, leader220),
        dice = listOf(2, 5, 2, 5, 2),
        rollCount = 1,
      ),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, false, true, false, true),
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.BreakFullHouse(2),
      )

    // 2. Mandatory-leg {FULL_HOUSE, YAHTZEE}, needed = 70: BOTH 25 and 50 are required (50 < 70),
    //    so breaking 1-1-1-2-2 risks losing the mandatory 25 -> banks Full House (25)!
    val leader250 = fullCardWithTotal("Intermediate 1", targetTotal = 250)
    val meMandatoryYahtzeeState =
      multiplayerState(
        players = listOf(meVsYahtzee, leader250),
        dice = listOf(1, 1, 1, 2, 2),
        rollCount = 1,
      )
    BotScoreboardAnalyzer.analyze(
        meMandatoryYahtzeeState,
        AdvancedTemperamentProfile.forAdvanced(BotTemperament.BALANCED),
      )
      .mode shouldBe ScoreboardMode.COMEBACK_SWING
    AdvancedBotStrategy.DEFAULT.decide(meMandatoryYahtzeeState, Random(1)) shouldBe
      BotDecision.Score(
        category = YahtzeeCategory.FULL_HOUSE,
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.ScoreFullHouse,
      )

    // 3. Mandatory-leg {FULL_HOUSE, FOUR_OF_A_KIND}, needed = 40: banking 25 leaves needing only
    //    15 in 4oK, whereas 4oK alone maxes at 30 < 40 -> NEVER breaks even 6-6-6-2-2!
    val meVs4oK =
      partialCardWithTotal(
        "Advanced 1",
        open = setOf(YahtzeeCategory.FULL_HOUSE, YahtzeeCategory.FOUR_OF_A_KIND),
        targetTotal = 180,
      )
    AdvancedBotStrategy.DEFAULT.decide(
      multiplayerState(
        players = listOf(meVs4oK, leader220),
        dice = listOf(6, 6, 6, 2, 2),
        rollCount = 1,
      ),
      Random(1),
    ) shouldBe
      BotDecision.Score(
        category = YahtzeeCategory.FULL_HOUSE,
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.ScoreFullHouse,
      )

    // 4. Non-mandatory Upper Bonus clinch {FULL_HOUSE, SIXES}, upperSubtotal = 40, needed = 55:
    //    4x Sixes (24 + 35 = 59 >= 55) wins without Full House -> breaks 6-6-6-2-2, NOT 2-2-2-5-5!
    val meVsSixesClinch =
      scorecard(
        "Advanced 1",
        mapOf(
          YahtzeeCategory.ONES to 1,
          YahtzeeCategory.TWOS to 4,
          YahtzeeCategory.THREES to 9,
          YahtzeeCategory.FOURS to 12,
          YahtzeeCategory.FIVES to 14, // upperSubtotal = 40
          YahtzeeCategory.THREE_OF_A_KIND to 25,
          YahtzeeCategory.FOUR_OF_A_KIND to 25,
          YahtzeeCategory.SMALL_STRAIGHT to 30,
          YahtzeeCategory.LARGE_STRAIGHT to 40,
          YahtzeeCategory.YAHTZEE to 0,
          YahtzeeCategory.CHANCE to 20,
        ),
      ) // grandTotal = 180, upper = 40
    val leader235 = fullCardWithTotal("Intermediate 1", targetTotal = 235)
    AdvancedBotStrategy.DEFAULT.decide(
      multiplayerState(
        players = listOf(meVsSixesClinch, leader235),
        dice = listOf(6, 6, 6, 2, 2),
        rollCount = 1,
      ),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, true, false, false),
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.BreakFullHouse(6),
      )
    AdvancedBotStrategy.DEFAULT.decide(
      multiplayerState(
        players = listOf(meVsSixesClinch, leader235),
        dice = listOf(2, 2, 2, 5, 5),
        rollCount = 1,
      ),
      Random(1),
    ) shouldBe
      BotDecision.Score(
        category = YahtzeeCategory.FULL_HOUSE,
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.ScoreFullHouse,
      )

    // 5. Post-bank projection lead-taker {FULL_HOUSE, FOUR_OF_A_KIND, SMALL_STRAIGHT},
    //    myCurrent = 160, opp = 215 (needed = 55), Roll 2 5-5-5-2-2: banking 25 pushes projected
    //    finish to 185 + 12 + 21 = 218 >= 215 -> banks Full House (25)!
    val meLeadTakingFh =
      partialCardWithTotal(
        "Advanced 1",
        open =
          setOf(
            YahtzeeCategory.FULL_HOUSE,
            YahtzeeCategory.FOUR_OF_A_KIND,
            YahtzeeCategory.SMALL_STRAIGHT,
          ),
        targetTotal = 160,
      )
    val leader215 = fullCardWithTotal("Intermediate 1", targetTotal = 215)
    val leadTakingState =
      multiplayerState(
        players = listOf(meLeadTakingFh, leader215),
        dice = listOf(5, 5, 5, 2, 2),
        rollCount = 2,
      )
    BotScoreboardAnalyzer.analyze(
        leadTakingState,
        AdvancedTemperamentProfile.forAdvanced(BotTemperament.BALANCED),
      )
      .mode shouldBe ScoreboardMode.COMEBACK_SWING
    AdvancedBotStrategy.DEFAULT.decide(leadTakingState, Random(1)) shouldBe
      BotDecision.Score(
        category = YahtzeeCategory.FULL_HOUSE,
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.ScoreFullHouse,
      )

    // 6. Unrealistic 5-of-a-kind 1s clinch {FULL_HOUSE, ONES, SMALL_STRAIGHT}, upper = 58,
    //    needed = 50, Roll 2 1-1-1-2-2: banking 25 + Small Straight (30) = 55 >= 50 without
    //    needing 5x Ones -> banks Full House (25)!
    val meNearOnesBonus =
      scorecard(
        "Advanced 1",
        mapOf(
          YahtzeeCategory.TWOS to 4,
          YahtzeeCategory.THREES to 9,
          YahtzeeCategory.FOURS to 12,
          YahtzeeCategory.FIVES to 15,
          YahtzeeCategory.SIXES to 18, // upperSubtotal = 58
          YahtzeeCategory.THREE_OF_A_KIND to 22,
          YahtzeeCategory.FOUR_OF_A_KIND to 20,
          YahtzeeCategory.LARGE_STRAIGHT to 40,
          YahtzeeCategory.YAHTZEE to 0,
          YahtzeeCategory.CHANCE to 20,
        ),
      ) // grandTotal = 160, upper = 58
    val leader210 = fullCardWithTotal("Intermediate 1", targetTotal = 210)
    AdvancedBotStrategy.DEFAULT.decide(
      multiplayerState(
        players = listOf(meNearOnesBonus, leader210),
        dice = listOf(1, 1, 1, 2, 2),
        rollCount = 2,
      ),
      Random(1),
    ) shouldBe
      BotDecision.Score(
        category = YahtzeeCategory.FULL_HOUSE,
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.ScoreFullHouse,
      )

    // When 5-of-a-kind Ones IS mathematically required (needed = 65: 25 + 4 + 30 = 59 < 65,
    // whereas 5 + 35 + 30 = 70 >= 65), breaking 1-1-1-2-2 is justified!
    val leader225 = fullCardWithTotal("Intermediate 1", targetTotal = 225)
    AdvancedBotStrategy.DEFAULT.decide(
      multiplayerState(
        players = listOf(meNearOnesBonus, leader225),
        dice = listOf(1, 1, 1, 2, 2),
        rollCount = 2,
      ),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, true, false, false),
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.BreakFullHouse(1),
      )

    // 7. When needed <= 25 (banking 25 ties or passes target!), NEVER breaks Full House.
    val leader205 = fullCardWithTotal("Intermediate 1", targetTotal = 205)
    AdvancedBotStrategy.DEFAULT.decide(
      multiplayerState(
        players = listOf(meVsYahtzee, leader205),
        dice = listOf(2, 2, 2, 5, 5),
        rollCount = 1,
      ),
      Random(1),
    ) shouldBe
      BotDecision.Score(
        category = YahtzeeCategory.FULL_HOUSE,
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.ScoreFullHouse,
      )
  }

  // ---------------------------------------------------------------------------
  // 2. ReclaimSharpHolds: GappedStraights, PreferHighSingles, UpperOverTwoPair,
  //    Low-Quad Full House Split, 3oK Kicker Holds, 2-Die Straight Seeds
  // ---------------------------------------------------------------------------

  @Test
  fun gappedStraightsHoldInsideDrawsYieldToThreeStraightsAndRespectStickyAndHighPairs() {
    // True double-gap 1-2-4-5-1 and 2-3-5-6-2 hold the 4-die gapped straight for Large Straight!
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = emptyMap(), dice = listOf(1, 2, 4, 5, 1), rollCount = 1),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, true, true, false),
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.ChaseLargeStraight,
      )
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = emptyMap(), dice = listOf(2, 3, 5, 6, 2), rollCount = 2),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, true, true, false),
        pacing = BotDecisionPacing.PEAK,
        intent = BotIntent.ChaseLargeStraight,
      )

    // 1-3-4-5-1 & 2-4-5-6-2 hold the 4-die gapped straight when Small Straight is closed and Large
    // Straight is open, but yield to the higher-EV 3-straight (3-4-5) when Small Straight is open.
    val smallStraightClosed = mapOf(YahtzeeCategory.SMALL_STRAIGHT to 30)
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(
        scores = smallStraightClosed,
        dice = listOf(1, 3, 4, 5, 1),
        rollCount = 1,
      ),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, true, true, false),
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.ChaseLargeStraight,
      )
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(
        scores = smallStraightClosed,
        dice = listOf(2, 4, 5, 6, 2),
        rollCount = 1,
      ),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, true, true, false),
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.ChaseLargeStraight,
      )
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = emptyMap(), dice = listOf(1, 3, 4, 5, 1), rollCount = 1),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(false, true, true, true, false),
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.ChaseStraight,
      )

    // Sticky respect: on Roll 2 with 4-4 already held in 1-2-4-5-4, keeps held 4-4!
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(
        scores = emptyMap(),
        dice = listOf(1, 2, 4, 5, 4),
        rollCount = 2,
        held = listOf(false, false, true, false, true),
      ),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(false, false, true, false, true),
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.KeepFace(4),
      )

    // High pair respect while Upper Bonus is alive: 2-3-5-6-6 keeps open 6-6 instead of 1-out
    // gapped straight.
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = emptyMap(), dice = listOf(2, 3, 5, 6, 6), rollCount = 1),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(false, false, false, true, true),
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.ChaseUpperBonus(6),
      )
  }

  @Test
  fun preferHighSinglesDropsWeakUnheldPairsForOpenEndedStraightsOrHighUpperSingles() {
    // Drops unheld 2-2 for open-ended 2-3-4 (when Small/Large Straight open).
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = emptyMap(), dice = listOf(2, 2, 3, 4, 6), rollCount = 1),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, false, true, true, false),
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.ChaseStraight,
      )

    // Drops unheld 1-1 on Roll 1 for open 6 (ChaseUpperBonus(6)).
    val straightsClosed =
      mapOf(YahtzeeCategory.SMALL_STRAIGHT to 30, YahtzeeCategory.LARGE_STRAIGHT to 40)
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = straightsClosed, dice = listOf(1, 1, 3, 4, 6), rollCount = 1),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(false, false, false, false, true),
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.ChaseUpperBonus(6),
      )

    // Drops unheld 2-2 on Roll 2 for open 6 when bonus alive and Full House closed.
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(
        scores = straightsClosed + (YahtzeeCategory.FULL_HOUSE to 25),
        dice = listOf(2, 2, 3, 4, 6),
        rollCount = 2,
      ),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(false, false, false, false, true),
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.ChaseUpperBonus(6),
      )

    // Drops unheld 1-1 on Roll 1 for open 5 when 6 is not present and bonus is alive.
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(
        scores = straightsClosed + (YahtzeeCategory.ONES to 1),
        dice = listOf(1, 1, 3, 4, 5),
        rollCount = 1,
      ),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(false, false, false, false, true),
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.ChaseUpperBonus(5),
      )

    // Sticky respect: already-held 2-2 on Roll 2 is NOT dropped for an open-ended 3-straight.
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(
        scores = emptyMap(),
        dice = listOf(2, 2, 3, 4, 6),
        rollCount = 2,
        held = listOf(true, true, false, false, false),
      ),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, false, false, false),
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.KeepFace(2),
      )
  }

  @Test
  fun upperOverTwoPairSplitsHighOpenUpperPairsOnRoll1WhenBonusAlive() {
    // Roll 1 6-6-2-2-1 with bonus alive -> BALANCED holds 6-6 (ChaseUpperBonus(6)) over Two Pair.
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = emptyMap(), dice = listOf(6, 6, 2, 2, 1), rollCount = 1),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, false, false, false),
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.ChaseUpperBonus(6),
      )

    // Roll 1 4-4-2-2-1: BALANCED keeps Two Pair for Full House, while BONUS_MINDED splits for 4-4!
    val foursTwoPair =
      soloStateWithScores(scores = emptyMap(), dice = listOf(4, 4, 2, 2, 1), rollCount = 1)
    AdvancedBotStrategy(BotTemperament.BALANCED).decide(foursTwoPair, Random(1)) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, true, true, false),
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.ChaseFullHouse,
      )
    AdvancedBotStrategy(BotTemperament.BONUS_MINDED).decide(foursTwoPair, Random(1)) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, false, false, false),
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.ChaseUpperBonus(4),
      )

    // Roll 2 6-6-2-2-1 keeps both pairs (1 roll left for Full House).
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = emptyMap(), dice = listOf(6, 6, 2, 2, 1), rollCount = 2),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, true, true, false),
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.ChaseFullHouse,
      )
  }

  @Test
  fun rerollAllWeakPairsTossesDeadLowRoll1PairsWhenFullHouseClosedAndHighBoxesOpen() {
    val closedLowAndHighSingle =
      mapOf(
        YahtzeeCategory.FULL_HOUSE to 25,
        YahtzeeCategory.SIXES to 18,
        YahtzeeCategory.SMALL_STRAIGHT to 30,
        YahtzeeCategory.LARGE_STRAIGHT to 40,
      )

    // Roll 1 1-1-3-4-6 with Full House & Sixes closed and Fours/Fives/4oK open -> toss all 5 dice!
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(
        scores = closedLowAndHighSingle,
        dice = listOf(1, 1, 3, 4, 6),
        rollCount = 1,
      ),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = YahtzeeRules.INITIAL_HELD,
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.RerollAll,
      )

    // Roll 1 3-3-1-4-6 when THREES is closed -> toss all 5 dice; when THREES is open -> keep 3-3!
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(
        scores = closedLowAndHighSingle + (YahtzeeCategory.THREES to 9),
        dice = listOf(3, 3, 1, 4, 6),
        rollCount = 1,
      ),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = YahtzeeRules.INITIAL_HELD,
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.RerollAll,
      )
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(
        scores = closedLowAndHighSingle,
        dice = listOf(3, 3, 1, 4, 6),
        rollCount = 1,
      ),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, false, false, false),
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.KeepFace(3),
      )

    // When FULL_HOUSE is still open, 1-1-3-4-6 (Sixes & straights closed) keeps 1-1 for FH!
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(
        scores = closedLowAndHighSingle - YahtzeeCategory.FULL_HOUSE,
        dice = listOf(1, 1, 3, 4, 6),
        rollCount = 1,
      ),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, false, false, false),
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.KeepFace(1),
      )

    // Roll 2 does NOT toss all 5 dice (keeps 1-1).
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(
        scores = closedLowAndHighSingle,
        dice = listOf(1, 1, 3, 4, 6),
        rollCount = 2,
      ),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, false, false, false),
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.KeepFace(1),
      )

    // If an open 5 is present on Roll 1 (1-1-3-5-6, Sixes closed, Fives open, FH closed), pivots
    // to single 5 instead of tossing all 5!
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(
        scores = closedLowAndHighSingle,
        dice = listOf(1, 1, 3, 5, 6),
        rollCount = 1,
      ),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(false, false, false, true, false),
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.ChaseUpperBonus(5),
      )
  }

  @Test
  fun lowQuadSplitsForFullHouseAndThreeOfAKindHoldsHighKickers() {
    // Low 4-of-a-kind (2-2-2-2-5) when Yahtzee & Twos are closed and Full House is open -> drops
    // one 2 to roll 2 dice for Full House (25)!
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(
        scores = mapOf(YahtzeeCategory.YAHTZEE to 0, YahtzeeCategory.TWOS to 6),
        dice = listOf(2, 2, 2, 2, 5),
        rollCount = 1,
      ),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, true, false, false),
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.ChaseFullHouse,
      )

    // Three of a Kind kicker holds when only 3oK applies: keeps 6 on Roll 1, keeps 5 on Roll 2.
    val onlyThreeKindForThrees =
      mapOf(
        YahtzeeCategory.THREES to 9,
        YahtzeeCategory.FOUR_OF_A_KIND to 0,
        YahtzeeCategory.FULL_HOUSE to 25,
        YahtzeeCategory.YAHTZEE to 0,
      )
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(
        scores = onlyThreeKindForThrees,
        dice = listOf(3, 3, 3, 6, 2),
        rollCount = 1,
      ),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, true, true, false),
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.BoostKickers,
      )
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(
        scores = onlyThreeKindForThrees,
        dice = listOf(3, 3, 3, 5, 2),
        rollCount = 2,
      ),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, true, true, false),
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.BoostKickers,
      )
    // On Roll 1, 5 kicker is NOT kept (rerolls both kickers chasing 6s).
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(
        scores = onlyThreeKindForThrees,
        dice = listOf(3, 3, 3, 5, 2),
        rollCount = 1,
      ),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, true, false, false),
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.KeepFace(3),
      )
  }

  // ---------------------------------------------------------------------------
  // 3. SqueezeEveryRoll (No Roll 2 "Good Enough" Stops)
  // ---------------------------------------------------------------------------

  @Test
  fun squeezeEveryRollNeverEarlyStopsOnRoll2GoodEnoughHands() {
    // Roll 2 5-5-5-5-4 with Yahtzee closed: Intermediate settles on Roll 2, Advanced squeezes!
    val roll2Quad =
      soloStateWithScores(
        scores = mapOf(YahtzeeCategory.YAHTZEE to 0),
        dice = listOf(5, 5, 5, 5, 4),
        rollCount = 2,
      )
    IntermediateBotStrategy.DEFAULT.decide(roll2Quad, Random(1))
      .shouldBeInstanceOf<BotDecision.Score>()
    AdvancedBotStrategy.DEFAULT.decide(roll2Quad, Random(1)) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, true, true, false),
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.ChaseUpperBonus(5),
      )

    // Roll 2 6-6-6-4-2 with Full House closed: Advanced squeezes for 4th/5th 6!
    val roll2Sixes =
      soloStateWithScores(
        scores = mapOf(YahtzeeCategory.FULL_HOUSE to 25),
        dice = listOf(6, 6, 6, 4, 2),
        rollCount = 2,
      )
    IntermediateBotStrategy.DEFAULT.decide(roll2Sixes, Random(1))
      .shouldBeInstanceOf<BotDecision.Score>()
    AdvancedBotStrategy.DEFAULT.decide(roll2Sixes, Random(1)) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, true, false, false),
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.ChaseUpperBonus(6),
      )

    // Still early-stops on Yahtzee (50), Large Straight (40), and closed-Large Small Straight (30).
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = emptyMap(), dice = listOf(4, 4, 4, 4, 4), rollCount = 1),
      Random(1),
    ) shouldBe
      BotDecision.Score(
        category = YahtzeeCategory.YAHTZEE,
        pacing = BotDecisionPacing.PEAK,
        intent = BotIntent.ScoreYahtzee,
      )
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = emptyMap(), dice = listOf(2, 3, 4, 5, 6), rollCount = 1),
      Random(1),
    ) shouldBe
      BotDecision.Score(
        category = YahtzeeCategory.LARGE_STRAIGHT,
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.ScoreLargeStraight,
      )
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(
        scores = mapOf(YahtzeeCategory.LARGE_STRAIGHT to 40),
        dice = listOf(1, 2, 3, 4, 6),
        rollCount = 1,
      ),
      Random(1),
    ) shouldBe BotDecision.Score(YahtzeeCategory.SMALL_STRAIGHT)
  }

  // ---------------------------------------------------------------------------
  // 4. ClinicalRoll3AndBonus, Chance SafetyNet, SmartDumps vs ScratchZero
  // ---------------------------------------------------------------------------

  @Test
  fun clinicalRoll3PrioritizesUpperBonusSurplusClinchesBonusAndProtectsHighUpperBoxes() {
    // Roll 3 6-6-6-6-5: takes SIXES (24, +6 par surplus) over 4oK (29) while bonus is alive, and
    // switches to FOUR_OF_A_KIND (29) once bonus is clinched or dead!
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = emptyMap(), dice = listOf(6, 6, 6, 6, 5), rollCount = 3),
      Random(1),
    ) shouldBe BotDecision.Score(YahtzeeCategory.SIXES)

    val clinchedScores =
      mapOf(
        YahtzeeCategory.TWOS to 4,
        YahtzeeCategory.THREES to 15,
        YahtzeeCategory.FOURS to 20,
        YahtzeeCategory.FIVES to 25,
      )
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = clinchedScores, dice = listOf(6, 6, 6, 6, 5), rollCount = 3),
      Random(1),
    ) shouldBe BotDecision.Score(YahtzeeCategory.FOUR_OF_A_KIND)

    // Clinching +35 Upper Bonus emits ClinchUpperBonus with HIGH pacing.
    val nearClinch =
      mapOf(
        YahtzeeCategory.ONES to 3,
        YahtzeeCategory.TWOS to 6,
        YahtzeeCategory.THREES to 9,
        YahtzeeCategory.FOURS to 12,
        YahtzeeCategory.FIVES to 15,
      )
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = nearClinch, dice = listOf(6, 6, 6, 2, 1), rollCount = 3),
      Random(1),
    ) shouldBe
      BotDecision.Score(
        category = YahtzeeCategory.SIXES,
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.ClinchUpperBonus,
      )

    // Protects SIXES against a disastrous 2-six (12) dump when Ones = 1 is open -> SmartDump(ONES)!
    val protectSixesScores =
      mapOf(
        YahtzeeCategory.TWOS to 6,
        YahtzeeCategory.THREES to 9,
        YahtzeeCategory.FOURS to 12,
        YahtzeeCategory.FIVES to 15,
        YahtzeeCategory.SMALL_STRAIGHT to 30,
        YahtzeeCategory.LARGE_STRAIGHT to 40,
      )
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(
        scores = protectSixesScores,
        dice = listOf(1, 2, 3, 6, 6),
        rollCount = 3,
      ),
      Random(1),
    ) shouldBe
      BotDecision.Score(
        category = YahtzeeCategory.ONES,
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.SmartDump(YahtzeeCategory.ONES),
      )
  }

  @Test
  fun chanceSafetyNetAndSmartDumpsVsForcedScratchZero() {
    // Round 9 (turnsRemaining = 5 > 3): mediocre sum 17 (6-6-2-2-1 with Ones/Twos closed)
    // deliberately scratches Yahtzee = 0 (SmartDump with HIGH pacing) rather than ruining Sixes
    // (12, -6 par) or burning Chance (17 < 23)!
    val round9Open =
      YahtzeeCategory.entries
        .filter {
          it !in
            setOf(
              YahtzeeCategory.SIXES,
              YahtzeeCategory.CHANCE,
              YahtzeeCategory.YAHTZEE,
              YahtzeeCategory.FOUR_OF_A_KIND,
              YahtzeeCategory.FULL_HOUSE,
            )
        }
        .associateWith { cat ->
          when (cat) {
            YahtzeeCategory.ONES -> 3
            YahtzeeCategory.TWOS -> 6
            YahtzeeCategory.THREES -> 9
            YahtzeeCategory.FOURS -> 12
            YahtzeeCategory.FIVES -> 15
            else -> 20
          }
        }
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = round9Open, dice = listOf(6, 6, 2, 2, 1), rollCount = 3),
      Random(1),
    ) shouldBe
      BotDecision.Score(
        category = YahtzeeCategory.YAHTZEE,
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.SmartDump(YahtzeeCategory.YAHTZEE),
      )

    // Rescue bailout (15+ when ALL other open boxes score 0): takes Chance = 18!
    val bailoutScores =
      YahtzeeCategory.entries
        .filter {
          it !in
            setOf(
              YahtzeeCategory.ONES,
              YahtzeeCategory.FOUR_OF_A_KIND,
              YahtzeeCategory.FULL_HOUSE,
              YahtzeeCategory.YAHTZEE,
              YahtzeeCategory.CHANCE,
            )
        }
        .associateWith { 10 }
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = bailoutScores, dice = listOf(2, 3, 3, 4, 6), rollCount = 3),
      Random(1),
    ) shouldBe BotDecision.Score(YahtzeeCategory.CHANCE)

    // Forced zero (every open box scores 0): emits ScratchZero (NOT SmartDump)!
    val forcedZeroScores =
      YahtzeeCategory.entries
        .filter {
          it !in
            setOf(
              YahtzeeCategory.YAHTZEE,
              YahtzeeCategory.LARGE_STRAIGHT,
              YahtzeeCategory.FULL_HOUSE,
            )
        }
        .associateWith { 10 }
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = forcedZeroScores, dice = listOf(1, 2, 3, 5, 6), rollCount = 3),
      Random(1),
    ) shouldBe
      BotDecision.Score(
        category = YahtzeeCategory.YAHTZEE,
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.ScratchZero(YahtzeeCategory.YAHTZEE),
      )

    // Temperament Chance floor contrast on Round 8 (turnsRemaining = 6, Upper Bonus already
    // clinched at 66): sum = 21 with {ONES, CHANCE, YAHTZEE, FOUR_OF_A_KIND, FULL_HOUSE,
    // LARGE_STRAIGHT} open, dice = 1-4-5-5-6 (Ones = 1, Chance = 21): CONSERVATIVE (floor 21)
    // spends Chance = 21, whereas AGGRESSIVE (floor 24) protects Chance and dumps into Ones = 1!
    val round8Scores =
      YahtzeeCategory.entries
        .filter {
          it !in
            setOf(
              YahtzeeCategory.ONES,
              YahtzeeCategory.CHANCE,
              YahtzeeCategory.YAHTZEE,
              YahtzeeCategory.FOUR_OF_A_KIND,
              YahtzeeCategory.FULL_HOUSE,
              YahtzeeCategory.LARGE_STRAIGHT,
            )
        }
        .associateWith { cat ->
          when (cat) {
            YahtzeeCategory.TWOS -> 6
            YahtzeeCategory.THREES -> 9
            YahtzeeCategory.FOURS -> 12
            YahtzeeCategory.FIVES -> 15
            YahtzeeCategory.SIXES -> 24
            else -> 20
          }
        }
    val chance21State =
      soloStateWithScores(scores = round8Scores, dice = listOf(1, 4, 5, 5, 6), rollCount = 3)
    AdvancedBotStrategy(BotTemperament.CONSERVATIVE).decide(chance21State, Random(1)) shouldBe
      BotDecision.Score(YahtzeeCategory.CHANCE)
    AdvancedBotStrategy(BotTemperament.AGGRESSIVE).decide(chance21State, Random(1)) shouldBe
      BotDecision.Score(
        category = YahtzeeCategory.ONES,
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.SmartDump(YahtzeeCategory.ONES),
      )
  }

  // ---------------------------------------------------------------------------
  // 5. LateGame Scoreboard & Final-Turn Tie Attitudes & HandPriority
  // ---------------------------------------------------------------------------

  @Test
  fun finalTurnTieAttitudesDifferentiateConservativeBalancedAndAggressive() {
    // Round 13, only CHANCE open, myCurrentScore = 200, opponent finished at 222 (need 22 to tie).
    // Roll 1 lands on 5-5-4-4-4 = 22 (exact tie, no safe 4oK+1 upgrade).
    val myCard =
      partialCardWithTotal("Advanced 1", open = setOf(YahtzeeCategory.CHANCE), targetTotal = 200)
    val oppCard = fullCardWithTotal("Intermediate 1", targetTotal = 222)
    val exactTieState =
      multiplayerState(
        players = listOf(myCard, oppCard),
        dice = listOf(5, 5, 4, 4, 4),
        rollCount = 1,
      )

    // CONSERVATIVE and BALANCED lock the guaranteed tie; AGGRESSIVE pushes for an outright win!
    AdvancedBotStrategy(BotTemperament.CONSERVATIVE).decide(exactTieState, Random(1)) shouldBe
      BotDecision.Score(
        category = YahtzeeCategory.CHANCE,
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.ProtectLead,
      )
    AdvancedBotStrategy(BotTemperament.BALANCED).decide(exactTieState, Random(1)) shouldBe
      BotDecision.Score(
        category = YahtzeeCategory.CHANCE,
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.ProtectLead,
      )
    val aggressiveDecision =
      AdvancedBotStrategy(BotTemperament.AGGRESSIVE).decide(exactTieState, Random(1))
    val hold = aggressiveDecision.shouldBeInstanceOf<BotDecision.HoldAndRoll>()
    hold.intent shouldBe BotIntent.ComebackSwing
    hold.pacing shouldBe BotDecisionPacing.MODERATE

    // Single-remaining-Chance all-5s/6s guard: stops in NEUTRAL on 5-5-5-5-6 (26), but swings in
    // COMEBACK_SWING when needing 27 to tie!
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = myCard.scores, dice = listOf(5, 5, 5, 5, 6), rollCount = 1),
      Random(1),
    ) shouldBe BotDecision.Score(YahtzeeCategory.CHANCE)

    val opp227 = fullCardWithTotal("Intermediate 1", targetTotal = 227)
    val comebackChance26 =
      multiplayerState(
        players = listOf(myCard, opp227),
        dice = listOf(5, 5, 5, 5, 6),
        rollCount = 1,
      )
    val swingChance =
      AdvancedBotStrategy.DEFAULT.decide(comebackChance26, Random(1))
        .shouldBeInstanceOf<BotDecision.HoldAndRoll>()
    swingChance.targetHeld.count { it } shouldBe 4
    swingChance.intent shouldBe BotIntent.ComebackSwing
  }

  @Test
  fun handPriorityKeepsJackpotAndHighDramaChasesOnTopOfModeCues() {
    // 4-of-a-kind with Yahtzee open in COMEBACK_SWING emits ChaseYahtzee (PEAK on Roll 2), NOT
    // ComebackSwing!
    val myCard =
      partialCardWithTotal(
        "Advanced 1",
        open = setOf(YahtzeeCategory.YAHTZEE, YahtzeeCategory.SIXES),
        targetTotal = 180,
      )
    val oppCard = fullCardWithTotal("Intermediate 1", targetTotal = 230)
    val state =
      multiplayerState(
        players = listOf(myCard, oppCard),
        dice = listOf(6, 6, 6, 6, 2),
        rollCount = 2,
      )
    AdvancedBotStrategy.DEFAULT.decide(state, Random(1)) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, true, true, false),
        pacing = BotDecisionPacing.PEAK,
        intent = BotIntent.ChaseYahtzee,
      )
  }

  // ---------------------------------------------------------------------------
  // 6. Round 1 Critical/High Regression Tests (Findings 1-6)
  // ---------------------------------------------------------------------------

  @Test
  fun unimprovableFourOfAKindWithSixKickerCommitsImmediatelyWithoutFallthrough() {
    // 5-5-5-5-6 (26) with YAHTZEE, FIVES, FULL_HOUSE closed and FOUR_OF_A_KIND, SIXES, TWOS open:
    // MUST commit FOUR_OF_A_KIND immediately instead of falling through to fallback (holding [6])
    // or scratching TWOS = 0!
    val open4oKSixesTwos =
      YahtzeeCategory.entries
        .filter {
          it !in setOf(YahtzeeCategory.FOUR_OF_A_KIND, YahtzeeCategory.SIXES, YahtzeeCategory.TWOS)
        }
        .associateWith { 10 }
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = open4oKSixesTwos, dice = listOf(5, 5, 5, 5, 6), rollCount = 1),
      Random(1),
    ) shouldBe BotDecision.Score(YahtzeeCategory.FOUR_OF_A_KIND)

    // Only THREE_OF_A_KIND open (4oK closed) with face >= 3 (3-3-3-3-6 = 18, 5-5-5-5-6 = 26) and
    // SIXES open: commits THREE_OF_A_KIND immediately!
    val only3oKAndSixes =
      YahtzeeCategory.entries
        .filter { it !in setOf(YahtzeeCategory.THREE_OF_A_KIND, YahtzeeCategory.SIXES) }
        .associateWith { 10 }
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = only3oKAndSixes, dice = listOf(3, 3, 3, 3, 6), rollCount = 1),
      Random(1),
    ) shouldBe BotDecision.Score(YahtzeeCategory.THREE_OF_A_KIND)
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = only3oKAndSixes, dice = listOf(5, 5, 5, 5, 6), rollCount = 1),
      Random(1),
    ) shouldBe BotDecision.Score(YahtzeeCategory.THREE_OF_A_KIND)

    // Weak 1s/2s quad + 6 kicker with 4oK closed:
    // - On Roll 1 with SIXES open -> falls through to hold [6] (never holds [1,1,1,1] & tosses 6).
    // - On Roll 2 with SIXES open -> commits THREE_OF_A_KIND (10/14) immediately.
    // - On Roll 1 with no high boxes open ({THREE_OF_A_KIND, TWOS}) -> commits THREE_OF_A_KIND!
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = only3oKAndSixes, dice = listOf(1, 1, 1, 1, 6), rollCount = 1),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(false, false, false, false, true),
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.ChaseUpperBonus(6),
      )
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = only3oKAndSixes, dice = listOf(1, 1, 1, 1, 6), rollCount = 2),
      Random(1),
    ) shouldBe BotDecision.Score(YahtzeeCategory.THREE_OF_A_KIND)

    val only3oKAndTwos =
      YahtzeeCategory.entries
        .filter { it !in setOf(YahtzeeCategory.THREE_OF_A_KIND, YahtzeeCategory.TWOS) }
        .associateWith { 10 }
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = only3oKAndTwos, dice = listOf(1, 1, 1, 1, 6), rollCount = 1),
      Random(1),
    ) shouldBe BotDecision.Score(YahtzeeCategory.THREE_OF_A_KIND)

    // COMEBACK_SWING unwinnable low quad guard: {FOUR_OF_A_KIND, LARGE_STRAIGHT}, needed = 55,
    // 1-1-1-1-6 maxes at 10 + 40 = 50 < 55 -> NEVER locks or holds the quad; rerolls all 5!
    val meComeback =
      partialCardWithTotal(
        "Advanced 1",
        open = setOf(YahtzeeCategory.FOUR_OF_A_KIND, YahtzeeCategory.LARGE_STRAIGHT),
        targetTotal = 160,
      )
    val opp215 = fullCardWithTotal("Intermediate 1", targetTotal = 215)
    AdvancedBotStrategy.DEFAULT.decide(
      multiplayerState(
        players = listOf(meComeback, opp215),
        dice = listOf(1, 1, 1, 1, 6),
        rollCount = 1,
      ),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = YahtzeeRules.INITIAL_HELD,
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.RerollAll,
      )
  }

  @Test
  fun finalTurnFourAndThreeOfAKindAndNonFinalThreeOfAKindKeepAllStrongKickersAndDropUnwinnableQuads() {
    // Final-turn 4oK COMEBACK_SWING: needing 20 on 1-1-1-1-6 (max 10 < 20) drops the unwinnable
    // quad to hold [6]; on 1-1-1-1-4 rerolls all 5!
    val final4oK =
      partialCardWithTotal(
        "Advanced 1",
        open = setOf(YahtzeeCategory.FOUR_OF_A_KIND),
        targetTotal = 180,
      )
    val opp200 = fullCardWithTotal("Intermediate 1", targetTotal = 200)
    AdvancedBotStrategy.DEFAULT.decide(
      multiplayerState(
        players = listOf(final4oK, opp200),
        dice = listOf(1, 1, 1, 1, 6),
        rollCount = 1,
      ),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(false, false, false, false, true),
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.ComebackSwing,
      )
    AdvancedBotStrategy.DEFAULT.decide(
      multiplayerState(
        players = listOf(final4oK, opp200),
        dice = listOf(1, 1, 1, 1, 4),
        rollCount = 1,
      ),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = YahtzeeRules.INITIAL_HELD,
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.ComebackSwing,
      )

    // Final-turn 4oK NEUTRAL kicker dominance: keeps 5/6 on Roll 1, keeps 4/5/6 on Roll 2,
    // rerolls 4 on Roll 1 (EV 4.25 > 4).
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = final4oK.scores, dice = listOf(5, 5, 5, 5, 6), rollCount = 1),
      Random(1),
    ) shouldBe BotDecision.Score(YahtzeeCategory.FOUR_OF_A_KIND)
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = final4oK.scores, dice = listOf(3, 3, 3, 3, 5), rollCount = 1),
      Random(1),
    ) shouldBe BotDecision.Score(YahtzeeCategory.FOUR_OF_A_KIND)
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = final4oK.scores, dice = listOf(3, 3, 3, 3, 4), rollCount = 1),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, true, true, false),
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.KeepFace(3),
      )
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = final4oK.scores, dice = listOf(3, 3, 3, 3, 4), rollCount = 2),
      Random(1),
    ) shouldBe BotDecision.Score(YahtzeeCategory.FOUR_OF_A_KIND)

    // Final-turn 3oK: commits [5, 5, 5, 6, 6] immediately (never discards both 6 kickers!),
    // commits [3, 3, 3, 4, 5] on Roll 2 (4 > EV 3.5), and unholds ONLY ONE 5 on [5, 5, 5, 5, 5]
    // needing 26 in COMEBACK_SWING!
    val final3oK =
      partialCardWithTotal(
        "Advanced 1",
        open = setOf(YahtzeeCategory.THREE_OF_A_KIND),
        targetTotal = 180,
      )
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = final3oK.scores, dice = listOf(5, 5, 5, 6, 6), rollCount = 1),
      Random(1),
    ) shouldBe BotDecision.Score(YahtzeeCategory.THREE_OF_A_KIND)
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = final3oK.scores, dice = listOf(3, 3, 3, 4, 5), rollCount = 2),
      Random(1),
    ) shouldBe BotDecision.Score(YahtzeeCategory.THREE_OF_A_KIND)
    val opp206 = fullCardWithTotal("Intermediate 1", targetTotal = 206)
    AdvancedBotStrategy.DEFAULT.decide(
      multiplayerState(
        players = listOf(final3oK, opp206),
        dice = listOf(5, 5, 5, 5, 5),
        rollCount = 1,
      ),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, true, true, false),
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.ComebackSwing,
      )

    // Non-final chooseThreeOfAKindHold when onlyThreeKindApplies:
    // - [5, 5, 5, 6, 6] on Roll 1 commits THREE_OF_A_KIND (27) immediately!
    // - [3, 3, 3, 5, 6] on Roll 2 commits THREE_OF_A_KIND (20) immediately!
    // - [1, 1, 1, 6, 6] on Roll 1 with SIXES open holds the pair of 6s instead of locking 15!
    val only3oKWithSixes =
      mapOf(
        YahtzeeCategory.ONES to 3,
        YahtzeeCategory.THREES to 9,
        YahtzeeCategory.FIVES to 15,
        YahtzeeCategory.FOUR_OF_A_KIND to 0,
        YahtzeeCategory.FULL_HOUSE to 25,
        YahtzeeCategory.YAHTZEE to 0,
      )
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = only3oKWithSixes, dice = listOf(5, 5, 5, 6, 6), rollCount = 1),
      Random(1),
    ) shouldBe BotDecision.Score(YahtzeeCategory.THREE_OF_A_KIND)
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = only3oKWithSixes, dice = listOf(3, 3, 3, 5, 6), rollCount = 2),
      Random(1),
    ) shouldBe BotDecision.Score(YahtzeeCategory.THREE_OF_A_KIND)
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = only3oKWithSixes, dice = listOf(1, 1, 1, 6, 6), rollCount = 1),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(false, false, false, true, true),
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.ChaseUpperBonus(6),
      )
  }

  @Test
  fun consecutiveFourStraightRoll2PairGuardIsNotShadowedByGappedStraightLogic() {
    // Small Straight closed, Large Straight & Fours open, Roll 2:
    // - Consecutive outer 1-2-3-4-4 keeps 4-4 (NOT shadowed by gapped straight!).
    // - Consecutive outer 3-4-5-6-4 keeps 4-4!
    // - True gapped 1-2-4-5-4 on Roll 2 also keeps 4-4!
    // - Open-ended 2-3-4-5-4 (2-out draw) still chases Large Straight!
    val smallClosed = mapOf(YahtzeeCategory.SMALL_STRAIGHT to 30)
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = smallClosed, dice = listOf(1, 2, 3, 4, 4), rollCount = 2),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(false, false, false, true, true),
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.KeepFace(4),
      )
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = smallClosed, dice = listOf(3, 4, 5, 6, 4), rollCount = 2),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(false, true, false, false, true),
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.KeepFace(4),
      )
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = smallClosed, dice = listOf(1, 2, 4, 5, 4), rollCount = 2),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(false, false, true, false, true),
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.KeepFace(4),
      )
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = smallClosed, dice = listOf(2, 3, 4, 5, 4), rollCount = 2),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, true, true, false),
        pacing = BotDecisionPacing.PEAK,
        intent = BotIntent.ChaseLargeStraight,
      )
  }

  @Test
  fun protectLeadEarlyStopPrefersUpperBonusClinchAndEqualKindOverBurningChance() {
    // 1. Open SIXES clinching +35 with count == 3 (6-6-6-5-1, upperSubtotal = 45 -> 18 + 35 = 53):
    //    NEVER burns CHANCE (24); holds [6, 6, 6] for a 0%-risk upgrade!
    val myClinch3Card =
      scorecard(
        "Advanced 1",
        mapOf(
          YahtzeeCategory.ONES to 3,
          YahtzeeCategory.TWOS to 6,
          YahtzeeCategory.THREES to 9,
          YahtzeeCategory.FOURS to 12,
          YahtzeeCategory.FIVES to 15, // upper = 45
          YahtzeeCategory.THREE_OF_A_KIND to 22,
          YahtzeeCategory.FOUR_OF_A_KIND to 24,
          YahtzeeCategory.FULL_HOUSE to 25,
          YahtzeeCategory.SMALL_STRAIGHT to 30,
          YahtzeeCategory.LARGE_STRAIGHT to 40,
          YahtzeeCategory.YAHTZEE to 0,
        ),
      ) // grandTotal = 186, open = {SIXES, CHANCE}, projected = 186 + 17 + 20 + 21 = 244
    val closeOpp240 = fullCardWithTotal("Intermediate 1", targetTotal = 240)
    val clinch3State =
      multiplayerState(
        players = listOf(myClinch3Card, closeOpp240),
        dice = listOf(6, 6, 6, 5, 1),
        rollCount = 1,
      )
    BotScoreboardAnalyzer.analyze(
        clinch3State,
        AdvancedTemperamentProfile.forAdvanced(BotTemperament.BALANCED),
      )
      .mode shouldBe ScoreboardMode.PROTECT_LEAD
    AdvancedBotStrategy.DEFAULT.decide(clinch3State, Random(1)) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, true, false, false),
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.ChaseUpperBonus(6),
      )

    // 2. Open SIXES clinching +35 with count == 2 (6-6-5-5-4, upperSubtotal = 51 -> 12 + 35 = 47):
    //    locks SIXES immediately (ClinchUpperBonus) instead of burning CHANCE (26)!
    val myClinch2Card =
      myClinch3Card.copy(
        scores = myClinch3Card.scores + (YahtzeeCategory.FIVES to 20) + (YahtzeeCategory.ONES to 4),
      )
    // upper = 4 + 6 + 9 + 12 + 20 = 51, grandTotal = 192, projected ~260
    val closeOpp252 = fullCardWithTotal("Intermediate 1", targetTotal = 252)
    val clinch2State =
      multiplayerState(
        players = listOf(myClinch2Card, closeOpp252),
        dice = listOf(6, 6, 5, 5, 4),
        rollCount = 1,
      )
    BotScoreboardAnalyzer.analyze(
        clinch2State,
        AdvancedTemperamentProfile.forAdvanced(BotTemperament.BALANCED),
      )
      .mode shouldBe ScoreboardMode.PROTECT_LEAD
    AdvancedBotStrategy.DEFAULT.decide(clinch2State, Random(1)) shouldBe
      BotDecision.Score(
        category = YahtzeeCategory.SIXES,
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.ClinchUpperBonus,
      )

    // 3. Open ONES clinching +35 with count == 1 (1-5-6-6-5, upperSubtotal = 62 -> 1 + 35 = 36):
    //    locks ONES immediately (ClinchUpperBonus) instead of burning CHANCE (23)!
    val myClinch1Card =
      scorecard(
        "Advanced 1",
        mapOf(
          YahtzeeCategory.TWOS to 6,
          YahtzeeCategory.THREES to 9,
          YahtzeeCategory.FOURS to 12,
          YahtzeeCategory.FIVES to 15,
          YahtzeeCategory.SIXES to 20, // upper = 62
          YahtzeeCategory.THREE_OF_A_KIND to 22,
          YahtzeeCategory.FOUR_OF_A_KIND to 24,
          YahtzeeCategory.FULL_HOUSE to 25,
          YahtzeeCategory.SMALL_STRAIGHT to 30,
          YahtzeeCategory.LARGE_STRAIGHT to 40,
          YahtzeeCategory.YAHTZEE to 0,
        ),
      ) // grandTotal = 203, open = {ONES, CHANCE}
    val closeOpp250 = fullCardWithTotal("Intermediate 1", targetTotal = 250)
    val clinch1State =
      multiplayerState(
        players = listOf(myClinch1Card, closeOpp250),
        dice = listOf(1, 5, 6, 6, 5),
        rollCount = 1,
      )
    BotScoreboardAnalyzer.analyze(
        clinch1State,
        AdvancedTemperamentProfile.forAdvanced(BotTemperament.BALANCED),
      )
      .mode shouldBe ScoreboardMode.PROTECT_LEAD
    AdvancedBotStrategy.DEFAULT.decide(clinch1State, Random(1)) shouldBe
      BotDecision.Score(
        category = YahtzeeCategory.ONES,
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.ClinchUpperBonus,
      )

    // 4. Equal 3oK (24 == CHANCE 24) in PROTECT_LEAD prefers THREE_OF_A_KIND over burning CHANCE!
    val my3oKAndChance =
      partialCardWithTotal(
        "Advanced 1",
        open = setOf(YahtzeeCategory.THREE_OF_A_KIND, YahtzeeCategory.CHANCE),
        targetTotal = 180,
      ) // projected = 180 + 18 + 20 = 218
    val closeOpp210 = fullCardWithTotal("Intermediate 1", targetTotal = 210)
    val equal3oKState =
      multiplayerState(
        players = listOf(my3oKAndChance, closeOpp210),
        dice = listOf(6, 6, 6, 5, 1),
        rollCount = 1,
      )
    BotScoreboardAnalyzer.analyze(
        equal3oKState,
        AdvancedTemperamentProfile.forAdvanced(BotTemperament.BALANCED),
      )
      .mode shouldBe ScoreboardMode.PROTECT_LEAD
    AdvancedBotStrategy.DEFAULT.decide(equal3oKState, Random(1)) shouldBe
      BotDecision.Score(
        category = YahtzeeCategory.THREE_OF_A_KIND,
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.ProtectLead,
      )

    // 5. Equal 4oK (21 == CHANCE 21 for CONSERVATIVE, Yahtzee closed) prefers FOUR_OF_A_KIND!
    val my4oKAndChance =
      partialCardWithTotal(
        "Advanced 1",
        open = setOf(YahtzeeCategory.FOUR_OF_A_KIND, YahtzeeCategory.CHANCE),
        targetTotal = 180,
      ) // projected = 180 + 12 + 20 = 212
    val closeOpp205 = fullCardWithTotal("Intermediate 1", targetTotal = 205)
    val equal4oKState =
      multiplayerState(
        players = listOf(my4oKAndChance, closeOpp205),
        dice = listOf(5, 5, 5, 5, 1),
        rollCount = 1,
      )
    AdvancedBotStrategy(BotTemperament.CONSERVATIVE).decide(equal4oKState, Random(1)) shouldBe
      BotDecision.Score(
        category = YahtzeeCategory.FOUR_OF_A_KIND,
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.ProtectLead,
      )
  }

  @Test
  fun finalTurnEarlyStopGuardsUnfinishedComebackOpponentsAndRollsZeroRiskTieUpgrades() {
    // 1. First-mover COMEBACK_SWING guard: opponent still has Round 13 CHANCE open (projected 203,
    //    NOT finished). Even though 6-6-6-6-2 (24) passes the opponent's projection (204 > 203),
    //    Advanced MUST roll the 2 for a 0%-risk shot at 5x Sixes (30) because the opponent hasn't
    //    rolled yet! Once the opponent IS finished at 203, 24 locks the guaranteed win immediately.
    val myFinalSixes =
      partialCardWithTotal("Advanced 1", open = setOf(YahtzeeCategory.SIXES), targetTotal = 180)
    val unfinishedOpp =
      partialCardWithTotal(
        "Intermediate 1",
        open = setOf(YahtzeeCategory.CHANCE),
        targetTotal = 183,
      )
    val unfinishedState =
      multiplayerState(
        players = listOf(myFinalSixes, unfinishedOpp),
        dice = listOf(6, 6, 6, 6, 2),
        rollCount = 1,
      )
    BotScoreboardAnalyzer.analyze(
        unfinishedState,
        AdvancedTemperamentProfile.forAdvanced(BotTemperament.BALANCED),
      )
      .mode shouldBe ScoreboardMode.COMEBACK_SWING
    AdvancedBotStrategy.DEFAULT.decide(unfinishedState, Random(1)) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, true, true, false),
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.ComebackSwing,
      )

    val finishedOpp203 = fullCardWithTotal("Intermediate 1", targetTotal = 203)
    AdvancedBotStrategy.DEFAULT.decide(
      multiplayerState(
        players = listOf(myFinalSixes, finishedOpp203),
        dice = listOf(6, 6, 6, 6, 2),
        rollCount = 1,
      ),
      Random(1),
    ) shouldBe
      BotDecision.Score(
        category = YahtzeeCategory.SIXES,
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.ProtectLead,
      )

    // 2. Zero-risk Upper tie upgrades for count in 1..4 (both PROTECT_LEAD and COMEBACK_SWING):
    //    BALANCED rolls with 0% risk of losing the tie; CONSERVATIVE still locks the tie.
    //    - count == 2 in PROTECT_LEAD (myProjected = 197 >= 192):
    val finishedOpp192 = fullCardWithTotal("Intermediate 1", targetTotal = 192)
    val upperTieCount2 =
      multiplayerState(
        players = listOf(myFinalSixes, finishedOpp192),
        dice = listOf(6, 6, 3, 2, 1),
        rollCount = 1,
      )
    AdvancedBotStrategy(BotTemperament.BALANCED).decide(upperTieCount2, Random(1)) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, false, false, false),
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.ProtectLead,
      )
    AdvancedBotStrategy(BotTemperament.CONSERVATIVE).decide(upperTieCount2, Random(1)) shouldBe
      BotDecision.Score(
        category = YahtzeeCategory.SIXES,
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.ProtectLead,
      )

    //    - count == 1 in PROTECT_LEAD (myProjected = 197 >= 186):
    val finishedOpp186 = fullCardWithTotal("Intermediate 1", targetTotal = 186)
    AdvancedBotStrategy(BotTemperament.BALANCED)
      .decide(
        multiplayerState(
          players = listOf(myFinalSixes, finishedOpp186),
          dice = listOf(6, 4, 3, 2, 1),
          rollCount = 1,
        ),
        Random(1),
      ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, false, false, false, false),
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.ProtectLead,
      )

    //    - count == 3 in COMEBACK_SWING (myProjected = 197 < 198, neededToTie = 18):
    val finishedOpp198 = fullCardWithTotal("Intermediate 1", targetTotal = 198)
    val upperTieCount3Comeback =
      multiplayerState(
        players = listOf(myFinalSixes, finishedOpp198),
        dice = listOf(6, 6, 6, 2, 1),
        rollCount = 1,
      )
    AdvancedBotStrategy(BotTemperament.BALANCED).decide(upperTieCount3Comeback, Random(1)) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, true, false, false),
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.ComebackSwing,
      )
    AdvancedBotStrategy(BotTemperament.CONSERVATIVE)
      .decide(upperTieCount3Comeback, Random(1)) shouldBe
      BotDecision.Score(
        category = YahtzeeCategory.SIXES,
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.ProtectLead,
      )

    // 3. Quad + 1 kicker zero-risk check:
    //    - 4-4-4-4-1 = 17 in CHANCE or THREE_OF_A_KIND on Roll 1 is NOT zero-risk (hold masks would
    //      drop 4s!) -> BALANCED locks the guaranteed tie!
    //    - 5-5-5-5-1 = 21 in THREE_OF_A_KIND IS zero-risk -> BALANCED holds [5, 5, 5, 5]!
    //    - 4-4-4-4-1 = 17 in FOUR_OF_A_KIND IS zero-risk -> BALANCED holds [4, 4, 4, 4]!
    val finishedOpp217 = fullCardWithTotal("Intermediate 1", targetTotal = 217)
    val finalChance200 =
      partialCardWithTotal("Advanced 1", open = setOf(YahtzeeCategory.CHANCE), targetTotal = 200)
    AdvancedBotStrategy(BotTemperament.BALANCED)
      .decide(
        multiplayerState(
          players = listOf(finalChance200, finishedOpp217),
          dice = listOf(4, 4, 4, 4, 1),
          rollCount = 1,
        ),
        Random(1),
      ) shouldBe
      BotDecision.Score(
        category = YahtzeeCategory.CHANCE,
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.ProtectLead,
      )

    val final3oK200 =
      partialCardWithTotal(
        "Advanced 1",
        open = setOf(YahtzeeCategory.THREE_OF_A_KIND),
        targetTotal = 200,
      )
    AdvancedBotStrategy(BotTemperament.BALANCED)
      .decide(
        multiplayerState(
          players = listOf(final3oK200, finishedOpp217),
          dice = listOf(4, 4, 4, 4, 1),
          rollCount = 1,
        ),
        Random(1),
      ) shouldBe
      BotDecision.Score(
        category = YahtzeeCategory.THREE_OF_A_KIND,
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.ProtectLead,
      )

    val finishedOpp221 = fullCardWithTotal("Intermediate 1", targetTotal = 221)
    AdvancedBotStrategy(BotTemperament.BALANCED)
      .decide(
        multiplayerState(
          players = listOf(final3oK200, finishedOpp221),
          dice = listOf(5, 5, 5, 5, 1),
          rollCount = 1,
        ),
        Random(1),
      ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, true, true, false),
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.ComebackSwing,
      )

    val final4oK200 =
      partialCardWithTotal(
        "Advanced 1",
        open = setOf(YahtzeeCategory.FOUR_OF_A_KIND),
        targetTotal = 200,
      )
    AdvancedBotStrategy(BotTemperament.BALANCED)
      .decide(
        multiplayerState(
          players = listOf(final4oK200, finishedOpp217),
          dice = listOf(4, 4, 4, 4, 1),
          rollCount = 1,
        ),
        Random(1),
      ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, true, true, false),
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.ComebackSwing,
      )
  }

  // ---------------------------------------------------------------------------
  // 7. Round 2 High Regression Tests (PROTECT_LEAD guarded off Round 13)
  // ---------------------------------------------------------------------------

  @Test
  fun finalTurnProtectLeadNeverDelegatesToMultiTurnProtectLeadEarlyStop() {
    val myFinalSixesClinch =
      scorecard(
        "Advanced 1",
        mapOf(
          YahtzeeCategory.ONES to 1,
          YahtzeeCategory.TWOS to 6,
          YahtzeeCategory.THREES to 9,
          YahtzeeCategory.FOURS to 16,
          YahtzeeCategory.FIVES to 20, // upperSubtotal = 52
          YahtzeeCategory.THREE_OF_A_KIND to 15,
          YahtzeeCategory.FOUR_OF_A_KIND to 0,
          YahtzeeCategory.FULL_HOUSE to 25,
          YahtzeeCategory.SMALL_STRAIGHT to 30,
          YahtzeeCategory.LARGE_STRAIGHT to 40,
          YahtzeeCategory.YAHTZEE to 0,
          YahtzeeCategory.CHANCE to 18,
        ),
      ) // grandTotal = 180, open = {SIXES}, projected = 180 + 17 + 35 = 232
    myFinalSixesClinch.upperSubtotal shouldBe 52
    myFinalSixesClinch.grandTotal shouldBe 180

    // 1. Finished opponent at 230: Roll 1 [6, 6, 2, 3, 4] clinches +35 for 227 < 230 in
    //    PROTECT_LEAD. Must hold [6, 6] and take two 0%-risk rerolls instead of forfeiting on
    //    Roll 1!
    val finishedOpp230 = fullCardWithTotal("Intermediate 1", targetTotal = 230)
    val trailingClinchState =
      multiplayerState(
        players = listOf(myFinalSixesClinch, finishedOpp230),
        dice = listOf(6, 6, 2, 3, 4),
        rollCount = 1,
      )
    for (temperament in BotTemperament.entries) {
      BotScoreboardAnalyzer.analyze(
          trailingClinchState,
          AdvancedTemperamentProfile.forAdvanced(temperament),
        )
        .mode shouldBe ScoreboardMode.PROTECT_LEAD
      AdvancedBotStrategy(temperament).decide(trailingClinchState, Random(1)) shouldBe
        BotDecision.HoldAndRoll(
          targetHeld = listOf(true, true, false, false, false),
          pacing = BotDecisionPacing.ROUTINE,
          intent = BotIntent.ChaseUpperBonus(6),
        )
    }

    // 2. Finished opponent at 227 (exact tie 47 == 47 on Roll 1 [6, 6, 2, 3, 4]):
    //    CONSERVATIVE locks the guaranteed tie; BALANCED, BONUS_MINDED, and AGGRESSIVE roll
    //    zero-risk [2, 3, 4] to push for an outright win!
    val finishedOpp227 = fullCardWithTotal("Intermediate 1", targetTotal = 227)
    val exactTieClinchState =
      multiplayerState(
        players = listOf(myFinalSixesClinch, finishedOpp227),
        dice = listOf(6, 6, 2, 3, 4),
        rollCount = 1,
      )
    for (temperament in BotTemperament.entries) {
      BotScoreboardAnalyzer.analyze(
          exactTieClinchState,
          AdvancedTemperamentProfile.forAdvanced(temperament),
        )
        .mode shouldBe ScoreboardMode.PROTECT_LEAD
    }
    AdvancedBotStrategy(BotTemperament.CONSERVATIVE).decide(exactTieClinchState, Random(1)) shouldBe
      BotDecision.Score(
        category = YahtzeeCategory.SIXES,
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.ClinchUpperBonus,
      )
    for (temperament in
      listOf(BotTemperament.BALANCED, BotTemperament.BONUS_MINDED, BotTemperament.AGGRESSIVE)) {
      AdvancedBotStrategy(temperament).decide(exactTieClinchState, Random(1)) shouldBe
        BotDecision.HoldAndRoll(
          targetHeld = listOf(true, true, false, false, false),
          pacing = BotDecisionPacing.ROUTINE,
          intent = BotIntent.ChaseUpperBonus(6),
        )
    }

    // 3. Unfinished opponent (open = {CHANCE}, current = 205, projected = 225,
    //    !allOpponentsComplete) in PROTECT_LEAD: Roll 1 [6, 6, 2, 3, 4] and [6, 6, 6, 6, 1]
    //    keep rolling non-6s instead of stopping on Roll 1!
    val unfinishedOpp205 =
      partialCardWithTotal(
        "Intermediate 1",
        open = setOf(YahtzeeCategory.CHANCE),
        targetTotal = 205,
      )
    val unfinishedTwoSixesState =
      multiplayerState(
        players = listOf(myFinalSixesClinch, unfinishedOpp205),
        dice = listOf(6, 6, 2, 3, 4),
        rollCount = 1,
      )
    val unfinishedFourSixesState =
      multiplayerState(
        players = listOf(myFinalSixesClinch, unfinishedOpp205),
        dice = listOf(6, 6, 6, 6, 1),
        rollCount = 1,
      )
    for (temperament in BotTemperament.entries) {
      BotScoreboardAnalyzer.analyze(
          unfinishedTwoSixesState,
          AdvancedTemperamentProfile.forAdvanced(temperament),
        )
        .mode shouldBe ScoreboardMode.PROTECT_LEAD
      AdvancedBotStrategy(temperament).decide(unfinishedTwoSixesState, Random(1)) shouldBe
        BotDecision.HoldAndRoll(
          targetHeld = listOf(true, true, false, false, false),
          pacing = BotDecisionPacing.ROUTINE,
          intent = BotIntent.ChaseUpperBonus(6),
        )
      AdvancedBotStrategy(temperament).decide(unfinishedFourSixesState, Random(1)) shouldBe
        BotDecision.HoldAndRoll(
          targetHeld = listOf(true, true, true, true, false),
          pacing = BotDecisionPacing.ROUTINE,
          intent = BotIntent.ChaseUpperBonus(6),
        )
    }

    // 4. Unfinished opponent in open = {CHANCE} (myCurrentScore = 200, opp open = {CHANCE}
    //    current = 200, projected = 220, PROTECT_LEAD): Roll 1 [6, 6, 5, 5, 1] (23) holds
    //    [6, 6, 5, 5] and rerolls the 1 instead of stopping on Roll 1! Same first-mover
    //    discipline holds for open = {FOUR_OF_A_KIND} [5, 5, 5, 5, 2] and
    //    open = {THREE_OF_A_KIND} [6, 6, 6, 6, 1].
    val myFinalChance =
      partialCardWithTotal("Advanced 1", open = setOf(YahtzeeCategory.CHANCE), targetTotal = 200)
    val unfinishedOppChance =
      partialCardWithTotal(
        "Intermediate 1",
        open = setOf(YahtzeeCategory.CHANCE),
        targetTotal = 200,
      )
    val unfinishedChanceState =
      multiplayerState(
        players = listOf(myFinalChance, unfinishedOppChance),
        dice = listOf(6, 6, 5, 5, 1),
        rollCount = 1,
      )
    for (temperament in BotTemperament.entries) {
      BotScoreboardAnalyzer.analyze(
          unfinishedChanceState,
          AdvancedTemperamentProfile.forAdvanced(temperament),
        )
        .mode shouldBe ScoreboardMode.PROTECT_LEAD
      AdvancedBotStrategy(temperament).decide(unfinishedChanceState, Random(1)) shouldBe
        BotDecision.HoldAndRoll(
          targetHeld = listOf(true, true, true, true, false),
          pacing = BotDecisionPacing.ROUTINE,
          intent = BotIntent.ProtectLead,
        )
    }

    val myFinal4oK =
      partialCardWithTotal(
        "Advanced 1",
        open = setOf(YahtzeeCategory.FOUR_OF_A_KIND),
        targetTotal = 200,
      )
    val unfinishedOpp4oK =
      partialCardWithTotal(
        "Intermediate 1",
        open = setOf(YahtzeeCategory.FOUR_OF_A_KIND),
        targetTotal = 200,
      )
    val unfinished4oKState =
      multiplayerState(
        players = listOf(myFinal4oK, unfinishedOpp4oK),
        dice = listOf(5, 5, 5, 5, 2),
        rollCount = 1,
      )
    BotScoreboardAnalyzer.analyze(
        unfinished4oKState,
        AdvancedTemperamentProfile.forAdvanced(BotTemperament.BALANCED),
      )
      .mode shouldBe ScoreboardMode.PROTECT_LEAD
    AdvancedBotStrategy.DEFAULT.decide(unfinished4oKState, Random(1)) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, true, true, false),
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.ProtectLead,
      )

    val myFinal3oK =
      partialCardWithTotal(
        "Advanced 1",
        open = setOf(YahtzeeCategory.THREE_OF_A_KIND),
        targetTotal = 200,
      )
    val unfinishedOpp3oK =
      partialCardWithTotal(
        "Intermediate 1",
        open = setOf(YahtzeeCategory.THREE_OF_A_KIND),
        targetTotal = 200,
      )
    val unfinished3oKState =
      multiplayerState(
        players = listOf(myFinal3oK, unfinishedOpp3oK),
        dice = listOf(6, 6, 6, 6, 1),
        rollCount = 1,
      )
    BotScoreboardAnalyzer.analyze(
        unfinished3oKState,
        AdvancedTemperamentProfile.forAdvanced(BotTemperament.BALANCED),
      )
      .mode shouldBe ScoreboardMode.PROTECT_LEAD
    AdvancedBotStrategy.DEFAULT.decide(unfinished3oKState, Random(1)) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, true, true, false),
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.ProtectLead,
      )
  }

  // ---------------------------------------------------------------------------
  // 8. Round 3 Medium Regression Tests (Findings 1-7)
  // ---------------------------------------------------------------------------

  @Test
  fun finalTurnChanceRoll2UnholdsLowestDiceToKeepComebackTargetReachable() {
    val finalChance200 =
      partialCardWithTotal("Advanced 1", open = setOf(YahtzeeCategory.CHANCE), targetTotal = 200)
    val opp223 = fullCardWithTotal("Intermediate 1", targetTotal = 223)

    // Roll 2 [4, 4, 4, 4, 1] needing 23: holding four 4s caps at 16 + 6 = 22 < 23; must unhold one
    // 4 so [4, 4, 4] held leaves 12 + 12 = 24 >= 23 reachable!
    AdvancedBotStrategy.DEFAULT.decide(
      multiplayerState(
        players = listOf(finalChance200, opp223),
        dice = listOf(4, 4, 4, 4, 1),
        rollCount = 2,
      ),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, true, false, false),
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.ComebackSwing,
      )

    // Roll 2 [4, 4, 4, 4, 4] needing 23: unholds one 4 via mask.all { it } and a second 4 via the
    // reachability loop -> holds [4, 4, 4] and rerolls 2 dice!
    AdvancedBotStrategy.DEFAULT.decide(
      multiplayerState(
        players = listOf(finalChance200, opp223),
        dice = listOf(4, 4, 4, 4, 4),
        rollCount = 2,
      ),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, true, false, false),
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.ComebackSwing,
      )

    // Sticky tie-break when unholding a 4 on [4, 4, 4, 4, 1]: prefers unholding a non-held die
    // before an already-held index.
    AdvancedBotStrategy.DEFAULT.decide(
      multiplayerState(
        players = listOf(finalChance200, opp223),
        dice = listOf(4, 4, 4, 4, 1),
        rollCount = 2,
        held = listOf(false, false, false, true, false),
      ),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, false, true, false),
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.ComebackSwing,
      )

    // When needing 22, four 4s + 6 = 22 IS reachable -> keeps all four 4s!
    val opp222 = fullCardWithTotal("Intermediate 1", targetTotal = 222)
    AdvancedBotStrategy.DEFAULT.decide(
      multiplayerState(
        players = listOf(finalChance200, opp222),
        dice = listOf(4, 4, 4, 4, 1),
        rollCount = 2,
      ),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, true, true, false),
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.ComebackSwing,
      )
  }

  @Test
  fun bonusClinchingLowPairsAndLastOpenOnesArePreservedAcrossPreferHighSinglesRerollAllAndComeback() {
    // 1. Clinching [1, 1] (upperSubtotal = 61 -> +2 = 63 -> +35) is kept with ChaseUpperBonus(1)
    //    instead of dropping for 1-2-3 or single 6 in PreferHighSingles!
    val clinchOnesScores =
      mapOf(
        YahtzeeCategory.TWOS to 6,
        YahtzeeCategory.THREES to 15,
        YahtzeeCategory.FOURS to 20,
        YahtzeeCategory.FIVES to 20, // upperSubtotal = 61
        YahtzeeCategory.THREE_OF_A_KIND to 20,
        YahtzeeCategory.FOUR_OF_A_KIND to 20,
        YahtzeeCategory.LARGE_STRAIGHT to 40,
        YahtzeeCategory.YAHTZEE to 0,
        YahtzeeCategory.CHANCE to 20,
      ) // open = {ONES, SIXES, FULL_HOUSE, SMALL_STRAIGHT}
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = clinchOnesScores, dice = listOf(1, 1, 2, 3, 6), rollCount = 1),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, false, false, false),
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.ChaseUpperBonus(1),
      )

    // 2. Clinching [2, 2] (upperSubtotal = 59 -> +4 = 63 -> +35) with Full House closed is kept
    //    against both PreferHighSingles (2-3-4 / 6) and RerollAllWeakPairs!
    val clinchTwosScores =
      mapOf(
        YahtzeeCategory.ONES to 2,
        YahtzeeCategory.THREES to 12,
        YahtzeeCategory.FOURS to 20,
        YahtzeeCategory.FIVES to 25, // upperSubtotal = 59
        YahtzeeCategory.THREE_OF_A_KIND to 20,
        YahtzeeCategory.FULL_HOUSE to 25,
        YahtzeeCategory.LARGE_STRAIGHT to 40,
        YahtzeeCategory.YAHTZEE to 0,
        YahtzeeCategory.CHANCE to 20,
      ) // open = {TWOS, SIXES, FOUR_OF_A_KIND, SMALL_STRAIGHT}
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = clinchTwosScores, dice = listOf(2, 2, 3, 4, 6), rollCount = 1),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, false, false, false),
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.ChaseUpperBonus(2),
      )
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = clinchTwosScores, dice = listOf(2, 2, 1, 3, 5), rollCount = 1),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, false, false, false),
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.ChaseUpperBonus(2),
      )

    // 3. Last open upper category is ONES with upperSubtotal = 60 (bonusAlive, needs 3x Ones):
    //    keeps [1, 1] with ChaseUpperBonus(1) even with Full House closed and 1-2-3 present!
    val lastOpenOnesScores =
      mapOf(
        YahtzeeCategory.TWOS to 6,
        YahtzeeCategory.THREES to 9,
        YahtzeeCategory.FOURS to 12,
        YahtzeeCategory.FIVES to 15,
        YahtzeeCategory.SIXES to 18, // upperSubtotal = 60
        YahtzeeCategory.THREE_OF_A_KIND to 20,
        YahtzeeCategory.FULL_HOUSE to 25,
        YahtzeeCategory.LARGE_STRAIGHT to 40,
        YahtzeeCategory.YAHTZEE to 0,
        YahtzeeCategory.CHANCE to 20,
      ) // open = {ONES, FOUR_OF_A_KIND, SMALL_STRAIGHT}
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = lastOpenOnesScores, dice = listOf(1, 1, 2, 3, 5), rollCount = 1),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, false, false, false),
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.ChaseUpperBonus(1),
      )

    // 4. COMEBACK_SWING with deficit >= 12 still protects a bonus-clinching [1, 1] pair instead
    //    of dropping it for Large Straight or open Sixes!
    val comebackClinchCard =
      scorecard(
        "Advanced 1",
        mapOf(
          YahtzeeCategory.TWOS to 6,
          YahtzeeCategory.THREES to 15,
          YahtzeeCategory.FOURS to 20,
          YahtzeeCategory.FIVES to 20, // upperSubtotal = 61
          YahtzeeCategory.THREE_OF_A_KIND to 20,
          YahtzeeCategory.FOUR_OF_A_KIND to 20,
          YahtzeeCategory.FULL_HOUSE to 25,
          YahtzeeCategory.SMALL_STRAIGHT to 15,
          YahtzeeCategory.YAHTZEE to 0,
          YahtzeeCategory.CHANCE to 20,
        ),
      ) // grandTotal = 161, open = {ONES, SIXES, LARGE_STRAIGHT}, projected = 229, ceiling = 259
    val opp250 = fullCardWithTotal("Intermediate 1", targetTotal = 250)
    val comebackClinchState =
      multiplayerState(
        players = listOf(comebackClinchCard, opp250),
        dice = listOf(1, 1, 2, 3, 6),
        rollCount = 1,
      )
    BotScoreboardAnalyzer.analyze(
        comebackClinchState,
        AdvancedTemperamentProfile.forAdvanced(BotTemperament.BALANCED),
      )
      .mode shouldBe ScoreboardMode.COMEBACK_SWING
    AdvancedBotStrategy.DEFAULT.decide(comebackClinchState, Random(1)) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, false, false, false),
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.ChaseUpperBonus(1),
      )
  }

  @Test
  fun fiveOfAKindCommitsEvDominantFivesAndRoll2FoursUnlessComebackRequiresHigherTotal() {
    val open4oKAndSixes =
      YahtzeeCategory.entries
        .filter { it !in setOf(YahtzeeCategory.FOUR_OF_A_KIND, YahtzeeCategory.SIXES) }
        .associateWith { 10 }
    val open3oKAndSixes =
      YahtzeeCategory.entries
        .filter { it !in setOf(YahtzeeCategory.THREE_OF_A_KIND, YahtzeeCategory.SIXES) }
        .associateWith { 10 }

    // Five 5s (25) with Full House & Fives closed commits immediately on Roll 1 for 4oK and 3oK.
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = open4oKAndSixes, dice = listOf(5, 5, 5, 5, 5), rollCount = 1),
      Random(1),
    ) shouldBe BotDecision.Score(YahtzeeCategory.FOUR_OF_A_KIND)
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = open3oKAndSixes, dice = listOf(5, 5, 5, 5, 5), rollCount = 1),
      Random(1),
    ) shouldBe BotDecision.Score(YahtzeeCategory.THREE_OF_A_KIND)

    // Five 4s (20) with Full House & Fours closed:
    // - Roll 2 commits immediately (20.0 > 19.5 EV).
    // - Roll 1 rerolls 1 die for 4oK (20.25 EV) and 2 dice for 3oK (20.50 EV).
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = open4oKAndSixes, dice = listOf(4, 4, 4, 4, 4), rollCount = 2),
      Random(1),
    ) shouldBe BotDecision.Score(YahtzeeCategory.FOUR_OF_A_KIND)
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = open3oKAndSixes, dice = listOf(4, 4, 4, 4, 4), rollCount = 2),
      Random(1),
    ) shouldBe BotDecision.Score(YahtzeeCategory.THREE_OF_A_KIND)
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = open4oKAndSixes, dice = listOf(4, 4, 4, 4, 4), rollCount = 1),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, true, true, false),
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.BoostKickers,
      )
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = open3oKAndSixes, dice = listOf(4, 4, 4, 4, 4), rollCount = 1),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, true, false, false),
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.BoostKickers,
      )

    // COMEBACK_SWING guard: {FOUR_OF_A_KIND, SMALL_STRAIGHT}, myCurrent = 160, opp = 216
    // (needed = 56): banking 25 caps at 25 + 30 = 55 < 56 -> splits to four 5s to chase a 6!
    // Against opp = 215 (needed = 55), 25 + 30 = 55 >= 55 -> commits immediately!
    val meComeback5s =
      partialCardWithTotal(
        "Advanced 1",
        open = setOf(YahtzeeCategory.FOUR_OF_A_KIND, YahtzeeCategory.SMALL_STRAIGHT),
        targetTotal = 160,
      )
    val opp216 = fullCardWithTotal("Intermediate 1", targetTotal = 216)
    AdvancedBotStrategy.DEFAULT.decide(
      multiplayerState(
        players = listOf(meComeback5s, opp216),
        dice = listOf(5, 5, 5, 5, 5),
        rollCount = 1,
      ),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, true, true, false),
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.ComebackSwing,
      )
    val opp215 = fullCardWithTotal("Intermediate 1", targetTotal = 215)
    AdvancedBotStrategy.DEFAULT.decide(
      multiplayerState(
        players = listOf(meComeback5s, opp215),
        dice = listOf(5, 5, 5, 5, 5),
        rollCount = 1,
      ),
      Random(1),
    ) shouldBe BotDecision.Score(YahtzeeCategory.FOUR_OF_A_KIND)
  }

  @Test
  fun comebackUnwinnableQuadSplitsToThreeDiceWhenFullHouseIsOpenAndReachable() {
    // Round 12 {FOUR_OF_A_KIND, FULL_HOUSE}, myCurrent = 160, opp = 205 (needed = 45):
    // [3, 3, 3, 3, 2] maxes at 18 + 25 = 43 < 45 as a quad, but Full House (25) + 4oK (<= 30) =
    // 55 >= 45 IS reachable -> splits to [3, 3, 3] with ComebackSwing!
    val myCard =
      partialCardWithTotal(
        "Advanced 1",
        open = setOf(YahtzeeCategory.FOUR_OF_A_KIND, YahtzeeCategory.FULL_HOUSE),
        targetTotal = 160,
      )
    val opp205 = fullCardWithTotal("Intermediate 1", targetTotal = 205)
    val state =
      multiplayerState(
        players = listOf(myCard, opp205),
        dice = listOf(3, 3, 3, 3, 2),
        rollCount = 1,
      )
    BotScoreboardAnalyzer.analyze(
        state,
        AdvancedTemperamentProfile.forAdvanced(BotTemperament.BALANCED),
      )
      .mode shouldBe ScoreboardMode.COMEBACK_SWING
    AdvancedBotStrategy.DEFAULT.decide(state, Random(1)) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, true, false, false),
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.ComebackSwing,
      )

    // Preserves sticky indices on Roll 2 when splitting!
    AdvancedBotStrategy.DEFAULT.decide(
      multiplayerState(
        players = listOf(myCard, opp205),
        dice = listOf(3, 3, 3, 3, 2),
        rollCount = 2,
        held = listOf(false, true, true, true, false),
      ),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(false, true, true, true, false),
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.ComebackSwing,
      )
  }

  @Test
  fun roll2GappedFourStraightYieldsCleanlyToOneTwoThreeAndFourFiveSixForSmallStraight() {
    // Roll 2 [1, 1, 2, 3, 5] and [2, 2, 4, 5, 6] with Small Straight open yield from gapped
    // 4-straight to PreferHighSingles and hold 1-2-3 / 4-5-6 (ChaseStraight)!
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = emptyMap(), dice = listOf(1, 1, 2, 3, 5), rollCount = 2),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, false, true, true, false),
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.ChaseStraight,
      )
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = emptyMap(), dice = listOf(2, 2, 4, 5, 6), rollCount = 2),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(false, false, true, true, true),
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.ChaseStraight,
      )

    // When [1, 1] clinches the Upper Bonus, Finding 2 still protects [1, 1] on Roll 2!
    val clinchOnesScores =
      mapOf(
        YahtzeeCategory.TWOS to 6,
        YahtzeeCategory.THREES to 15,
        YahtzeeCategory.FOURS to 20,
        YahtzeeCategory.FIVES to 20, // upperSubtotal = 61
        YahtzeeCategory.THREE_OF_A_KIND to 20,
        YahtzeeCategory.FOUR_OF_A_KIND to 20,
        YahtzeeCategory.LARGE_STRAIGHT to 40,
        YahtzeeCategory.YAHTZEE to 0,
        YahtzeeCategory.CHANCE to 20,
      )
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = clinchOnesScores, dice = listOf(1, 1, 2, 3, 5), rollCount = 2),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, false, false, false),
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.ChaseUpperBonus(1),
      )
  }

  @Test
  fun breakFullHouseIsMonotonicAcrossNeutralAndComebackSwingInRound10() {
    // Round 10 (turnsRemaining = 4), open = {FULL_HOUSE, SIXES, FOUR_OF_A_KIND, SMALL_STRAIGHT},
    // upperSubtotal = 63 (bonus already clinched), grandTotal = 185, projected = 251,
    // afterFH = 260, ceiling = 280. Roll 1 [6, 6, 6, 2, 2] MUST break monotonically across
    // NEUTRAL (solo & opp = 255), COMEBACK_SWING with afterFH >= target (opp = 259), AND
    // COMEBACK_SWING with afterFH < target (opp = 262)!
    val round10Card =
      scorecard(
        "Advanced 1",
        mapOf(
          YahtzeeCategory.ONES to 3,
          YahtzeeCategory.TWOS to 8,
          YahtzeeCategory.THREES to 12,
          YahtzeeCategory.FOURS to 20,
          YahtzeeCategory.FIVES to 20, // upperSubtotal = 63 -> +35 bonus = 98
          YahtzeeCategory.THREE_OF_A_KIND to 25,
          YahtzeeCategory.LARGE_STRAIGHT to 40,
          YahtzeeCategory.YAHTZEE to 0,
          YahtzeeCategory.CHANCE to 22, // 98 + 87 = 185
        ),
      )
    round10Card.upperSubtotal shouldBe 63
    round10Card.grandTotal shouldBe 185

    val expectedBreak =
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, true, false, false),
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.BreakFullHouse(6),
      )

    // NEUTRAL (solo & trailing slightly below comeback threshold at 255).
    val opp255State =
      multiplayerState(
        players = listOf(round10Card, fullCardWithTotal("Intermediate 1", targetTotal = 255)),
        dice = listOf(6, 6, 6, 2, 2),
        rollCount = 1,
      )
    BotScoreboardAnalyzer.analyze(
        opp255State,
        AdvancedTemperamentProfile.forAdvanced(BotTemperament.BALANCED),
      )
      .mode shouldBe ScoreboardMode.NEUTRAL
    AdvancedBotStrategy.DEFAULT.decide(opp255State, Random(1)) shouldBe expectedBreak

    // COMEBACK_SWING with afterFH (260) >= target (259).
    val opp259State =
      multiplayerState(
        players = listOf(round10Card, fullCardWithTotal("Intermediate 1", targetTotal = 259)),
        dice = listOf(6, 6, 6, 2, 2),
        rollCount = 1,
      )
    BotScoreboardAnalyzer.analyze(
        opp259State,
        AdvancedTemperamentProfile.forAdvanced(BotTemperament.BALANCED),
      )
      .mode shouldBe ScoreboardMode.COMEBACK_SWING
    AdvancedBotStrategy.DEFAULT.decide(opp259State, Random(1)) shouldBe expectedBreak

    // COMEBACK_SWING with afterFH (260) < target (262) -> MUST stay monotonic and break!
    val opp262State =
      multiplayerState(
        players = listOf(round10Card, fullCardWithTotal("Intermediate 1", targetTotal = 262)),
        dice = listOf(6, 6, 6, 2, 2),
        rollCount = 1,
      )
    BotScoreboardAnalyzer.analyze(
        opp262State,
        AdvancedTemperamentProfile.forAdvanced(BotTemperament.BALANCED),
      )
      .mode shouldBe ScoreboardMode.COMEBACK_SWING
    AdvancedBotStrategy.DEFAULT.decide(opp262State, Random(1)) shouldBe expectedBreak

    // PROTECT_LEAD (live challenger at 250 <= 251) still banks Full House (25).
    val opp250State =
      multiplayerState(
        players = listOf(round10Card, fullCardWithTotal("Intermediate 1", targetTotal = 250)),
        dice = listOf(6, 6, 6, 2, 2),
        rollCount = 1,
      )
    BotScoreboardAnalyzer.analyze(
        opp250State,
        AdvancedTemperamentProfile.forAdvanced(BotTemperament.BALANCED),
      )
      .mode shouldBe ScoreboardMode.PROTECT_LEAD
    AdvancedBotStrategy.DEFAULT.decide(opp250State, Random(1)) shouldBe
      BotDecision.Score(
        category = YahtzeeCategory.FULL_HOUSE,
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.ScoreFullHouse,
      )
  }

  @Test
  fun twoDieStraightSeedPrefersTwoWayInteriorOverEndCapsAndAnnotatesFiveSixAsChaseStraight() {
    val straightsOnly =
      YahtzeeCategory.entries
        .filter { it !in setOf(YahtzeeCategory.SMALL_STRAIGHT, YahtzeeCategory.LARGE_STRAIGHT) }
        .associateWith { 10 }

    // 2-way interior {3, 5} outranks 1-way end-cap {5, 6} (and {1, 3}) on [1, 3, 5, 6, 1]!
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = straightsOnly, dice = listOf(1, 3, 5, 6, 1), rollCount = 1),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(false, true, true, false, false),
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.ChaseStraight,
      )

    // 2-way interior {2, 4} outranks 1-way end-caps {1, 2} and {4, 6} on [1, 2, 4, 6, 1]!
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = straightsOnly, dice = listOf(1, 2, 4, 6, 1), rollCount = 1),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(false, true, true, false, false),
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.ChaseStraight,
      )

    // Interior adjacent {2, 3} still outranks interior gapped {3, 5} on [2, 3, 5, 2, 5]!
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = straightsOnly, dice = listOf(2, 3, 5, 2, 5), rollCount = 1),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, false, false, false),
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.ChaseStraight,
      )

    // When only end-cap {5, 6} vs {1, 2} exists ([1, 1, 2, 5, 6]), picks {5, 6} AND emits
    // ChaseStraight (not KeepHighDice)!
    AdvancedBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = straightsOnly, dice = listOf(1, 1, 2, 5, 6), rollCount = 1),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(false, false, false, true, true),
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.ChaseStraight,
      )
  }
}
