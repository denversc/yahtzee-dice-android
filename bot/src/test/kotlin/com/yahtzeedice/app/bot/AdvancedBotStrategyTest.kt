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
  fun breakFullHouseInComebackSwingBreaksAnyTripleWhenTargetExceeds25AndUpsideBoxIsLive() {
    // Trailing by 40 with {FULL_HOUSE, YAHTZEE} open: breaks even 2-2-2-5-5 to chase Yahtzee (50)!
    val meVsYahtzee =
      partialCardWithTotal(
        "Advanced 1",
        open = setOf(YahtzeeCategory.FULL_HOUSE, YahtzeeCategory.YAHTZEE),
        targetTotal = 180,
      )
    val leader220 = fullCardWithTotal("Intermediate 1", targetTotal = 220)
    val comebackLowFh =
      multiplayerState(
        players = listOf(meVsYahtzee, leader220),
        dice = listOf(2, 5, 2, 5, 2),
        rollCount = 1,
      )
    AdvancedBotStrategy.DEFAULT.decide(comebackLowFh, Random(1)) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, false, true, false, true),
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.BreakFullHouse(2),
      )

    // Trailing by 40 with {FULL_HOUSE, FOUR_OF_A_KIND} open (myProjected = 208, leader = 220,
    // ceiling = 231 -> COMEBACK_SWING, needed = 40 > 25):
    // - 6-6-6-2-2 has Four of a Kind upside up to 30 (> 25) -> breaks holding 6-6-6!
    // - 2-2-2-5-5 has Four of a Kind max 14 (<= 25) -> does NOT break; banks Full House (25)!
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
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, true, false, false),
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.BreakFullHouse(6),
      )
    AdvancedBotStrategy.DEFAULT.decide(
      multiplayerState(
        players = listOf(meVs4oK, leader220),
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

    // When needed <= 25 (banking 25 ties or passes target!), NEVER breaks Full House.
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
}
