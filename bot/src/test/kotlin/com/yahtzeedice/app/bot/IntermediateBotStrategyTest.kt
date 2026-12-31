package com.yahtzeedice.app.bot

import com.yahtzeedice.app.engine.BotIntelligence
import com.yahtzeedice.app.engine.GamePhase
import com.yahtzeedice.app.engine.PlayerScorecard
import com.yahtzeedice.app.engine.PlayerType
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeGameState
import com.yahtzeedice.app.engine.YahtzeeRules
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlin.random.Random
import org.junit.Test

class IntermediateBotStrategyTest {

  private fun scorecard(
    name: String,
    scores: Map<YahtzeeCategory, Int>,
    intelligence: BotIntelligence = BotIntelligence.INTERMEDIATE,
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
      players = listOf(scorecard("Intermediate 1", scores)),
      currentPlayerIndex = 0,
      dice = dice,
      rollCount = rollCount,
      held = held,
    )

  private fun partialCardWithTotal(
    name: String,
    open: Set<YahtzeeCategory>,
    targetTotal: Int,
  ): PlayerScorecard {
    // Distribute targetTotal across closed categories without crossing the 63-pt Upper Bonus
    // threshold.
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
    val card = scorecard(name, scores)
    card.grandTotal shouldBe targetTotal
    return card
  }

  private fun fullCardWithTotal(
    name: String,
    targetTotal: Int,
  ): PlayerScorecard =
    partialCardWithTotal(name = name, open = emptySet(), targetTotal = targetTotal)

  // ---------------------------------------------------------------------------
  // 1. PaceAware Upper Bonus
  // ---------------------------------------------------------------------------

  @Test
  fun paceAwareUpperBonusFavorsHighUpperBoxesWhileAliveAndDropsBiasOnceClinchedOrDead() {
    // Bonus alive (fresh card): 3+ of 4s/5s/6s chosen over Three of a Kind & Chance on Roll 3.
    IntermediateBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = emptyMap(), dice = listOf(6, 6, 6, 5, 4), rollCount = 3),
      Random(1),
    ) shouldBe BotDecision.Score(YahtzeeCategory.SIXES)

    IntermediateBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = emptyMap(), dice = listOf(5, 5, 5, 6, 4), rollCount = 3),
      Random(1),
    ) shouldBe BotDecision.Score(YahtzeeCategory.FIVES)

    IntermediateBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = emptyMap(), dice = listOf(4, 4, 4, 6, 5), rollCount = 3),
      Random(1),
    ) shouldBe BotDecision.Score(YahtzeeCategory.FOURS)

    // Bonus already clinched (upperSubtotal = 63): 6-6-6-5-4 (27) prefers Three of a Kind over
    // Sixes (18) — wait: Sixes is open while 1..5 sum to 63? Use 4s=20, 5s=25, 3s=15, 2s=4 -> 64!
    val clinchedScores =
      mapOf(
        YahtzeeCategory.TWOS to 4,
        YahtzeeCategory.THREES to 15,
        YahtzeeCategory.FOURS to 20,
        YahtzeeCategory.FIVES to 25,
      )
    IntermediateBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = clinchedScores, dice = listOf(6, 6, 6, 5, 4), rollCount = 3),
      Random(1),
    ) shouldBe BotDecision.Score(YahtzeeCategory.THREE_OF_A_KIND)

    // Bonus dead/unreachable (Fours=0, Fives=0, Threes=0 -> realistic max remaining = 24+2+1 < 63):
    // 6-6-6-5-4 (27) prefers Three of a Kind over Sixes (18).
    val deadBonusScores =
      mapOf(
        YahtzeeCategory.THREES to 0,
        YahtzeeCategory.FOURS to 0,
        YahtzeeCategory.FIVES to 0,
      )
    IntermediateBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = deadBonusScores, dice = listOf(6, 6, 6, 5, 4), rollCount = 3),
      Random(1),
    ) shouldBe BotDecision.Score(YahtzeeCategory.THREE_OF_A_KIND)
  }

  @Test
  fun clinchingUpperBonusEmitsClinchUpperBonusWithHighPacing() {
    // Upper subtotal = 45 (Ones=3, Twos=6, Threes=9, Fours=12, Fives=15); Sixes=18 reaches 63!
    val nearClinchScores =
      mapOf(
        YahtzeeCategory.ONES to 3,
        YahtzeeCategory.TWOS to 6,
        YahtzeeCategory.THREES to 9,
        YahtzeeCategory.FOURS to 12,
        YahtzeeCategory.FIVES to 15,
      )
    IntermediateBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = nearClinchScores, dice = listOf(6, 6, 6, 2, 1), rollCount = 3),
      Random(1),
    ) shouldBe
      BotDecision.Score(
        category = YahtzeeCategory.SIXES,
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.ClinchUpperBonus,
      )
  }

  @Test
  fun chasingOpenHighUpperEmitsChaseUpperBonusOnlyWhileBonusIsAlive() {
    // Bonus alive: holding pair of 6s on Roll 1 emits ChaseUpperBonus(6) with ROUTINE pacing.
    IntermediateBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = emptyMap(), dice = listOf(6, 6, 1, 3, 4), rollCount = 1),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, false, false, false),
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.ChaseUpperBonus(6),
      )

    // Bonus already clinched: same hold reverts to standard KeepFace(6).
    val clinchedScores =
      mapOf(
        YahtzeeCategory.TWOS to 4,
        YahtzeeCategory.THREES to 15,
        YahtzeeCategory.FOURS to 20,
        YahtzeeCategory.FIVES to 25,
      )
    IntermediateBotStrategy.DEFAULT.decide(
      soloStateWithScores(scores = clinchedScores, dice = listOf(6, 6, 1, 3, 4), rollCount = 1),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, false, false, false),
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.KeepFace(6),
      )
  }

  // ---------------------------------------------------------------------------
  // 2. SafetyNet Chance Discipline
  // ---------------------------------------------------------------------------

  @Test
  fun chanceSafetyNetProtectsMediocreSumsEarlyRescuesForcedZeroAndPlaysFreelyLate() {
    // Early game (turnsRemaining = 11): mediocre sum 18 (1-2-4-5-6 with straights closed) saves
    // Chance and dumps cheaply into Ones (SmartDump).
    val earlyStraightsClosed =
      mapOf(
        YahtzeeCategory.SMALL_STRAIGHT to 30,
        YahtzeeCategory.LARGE_STRAIGHT to 40,
      )
    val mediocreEarly =
      IntermediateBotStrategy.DEFAULT.decide(
        soloStateWithScores(
          scores = earlyStraightsClosed,
          dice = listOf(1, 2, 4, 5, 6),
          rollCount = 3,
        ),
        Random(1),
      )
    mediocreEarly shouldBe
      BotDecision.Score(
        category = YahtzeeCategory.ONES,
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.SmartDump(YahtzeeCategory.ONES),
      )

    // Early game strong sum (24 >= 22) when high upper boxes are closed spends Chance voluntarily.
    val highUpperClosed =
      mapOf(
        YahtzeeCategory.THREES to 9,
        YahtzeeCategory.FOURS to 12,
        YahtzeeCategory.FIVES to 15,
        YahtzeeCategory.SIXES to 18,
        YahtzeeCategory.SMALL_STRAIGHT to 30,
        YahtzeeCategory.LARGE_STRAIGHT to 40,
      )
    IntermediateBotStrategy.DEFAULT.decide(
      soloStateWithScores(
        scores = highUpperClosed,
        dice = listOf(6, 6, 5, 4, 3),
        rollCount = 3,
      ),
      Random(1),
    ) shouldBe BotDecision.Score(YahtzeeCategory.CHANCE)

    // Early/mid-game forced 0 bailout: every other open box scores 0; sum = 17 (>= 15) rescues in
    // Chance.
    val onlyNonMatchingOpen =
      (YahtzeeCategory.entries.toSet() -
          setOf(
            YahtzeeCategory.TWOS,
            YahtzeeCategory.SIXES,
            YahtzeeCategory.YAHTZEE,
            YahtzeeCategory.CHANCE,
          ))
        .associateWith { 10 }
    IntermediateBotStrategy.DEFAULT.decide(
      soloStateWithScores(
        scores = onlyNonMatchingOpen,
        dice = listOf(4, 4, 5, 3, 1),
        rollCount = 3,
      ),
      Random(1),
    ) shouldBe BotDecision.Score(YahtzeeCategory.CHANCE)

    // Same forced 0 board with weak sum = 12 (< 15): preserves Chance and strategically scratches
    // Yahtzee = 0 (SmartDump with HIGH pacing).
    IntermediateBotStrategy.DEFAULT.decide(
      soloStateWithScores(
        scores = onlyNonMatchingOpen,
        dice = listOf(3, 3, 4, 1, 1),
        rollCount = 3,
      ),
      Random(1),
    ) shouldBe
      BotDecision.Score(
        category = YahtzeeCategory.YAHTZEE,
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.SmartDump(YahtzeeCategory.YAHTZEE),
      )

    // Closing turns (turnsRemaining = 3): Chance is used freely even for sum = 18.
    val lateClosing =
      (YahtzeeCategory.entries.toSet() -
          setOf(YahtzeeCategory.ONES, YahtzeeCategory.SIXES, YahtzeeCategory.CHANCE))
        .associateWith { 10 }
    IntermediateBotStrategy.DEFAULT.decide(
      soloStateWithScores(
        scores = lateClosing,
        dice = listOf(1, 2, 4, 5, 6),
        rollCount = 3,
      ),
      Random(1),
    ) shouldBe BotDecision.Score(YahtzeeCategory.CHANCE)
  }

  // ---------------------------------------------------------------------------
  // 3. Smarter Holds: GappedStraights, PreferHighSingles, UpperOverTwoPair, No BreakFullHouse
  // ---------------------------------------------------------------------------

  @Test
  fun gappedStraightsRecognizesAllInsideFourDieDrawsWhenStraightsAreOpen() {
    // 1-2-4-5-1 -> holds 1, 2, 4, 5 (ChaseLargeStraight, HIGH on Roll 1).
    IntermediateBotStrategy.DEFAULT.decide(
      soloStateWithScores(emptyMap(), dice = listOf(1, 2, 4, 5, 1), rollCount = 1),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, true, true, false),
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.ChaseLargeStraight,
      )

    // 2-3-5-6-2 -> holds 2, 3, 5, 6 (ChaseLargeStraight, PEAK on Roll 2).
    IntermediateBotStrategy.DEFAULT.decide(
      soloStateWithScores(emptyMap(), dice = listOf(2, 3, 5, 6, 2), rollCount = 2),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, true, true, false),
        pacing = BotDecisionPacing.PEAK,
        intent = BotIntent.ChaseLargeStraight,
      )

    // 1-3-4-5-1 -> holds 1, 3, 4, 5.
    IntermediateBotStrategy.DEFAULT.decide(
      soloStateWithScores(emptyMap(), dice = listOf(1, 3, 4, 5, 1), rollCount = 1),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, true, true, false),
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.ChaseLargeStraight,
      )

    // 2-4-5-6-2 -> holds 2, 4, 5, 6.
    IntermediateBotStrategy.DEFAULT.decide(
      soloStateWithScores(emptyMap(), dice = listOf(2, 4, 5, 6, 2), rollCount = 1),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, true, true, false),
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.ChaseLargeStraight,
      )

    // Only Small Straight open (Large Straight closed): 1-2-4-5-2 holds 1, 2, 4, 5 (ChaseStraight).
    IntermediateBotStrategy.DEFAULT.decide(
      soloStateWithScores(
        scores = mapOf(YahtzeeCategory.LARGE_STRAIGHT to 40),
        dice = listOf(1, 2, 4, 5, 2),
        rollCount = 1,
      ),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, true, true, false),
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.ChaseStraight,
      )
  }

  @Test
  fun preferHighSinglesDropsWeakUnheldLowPairsForOpenEndedStraightsOrOpenSix() {
    // 1-1-3-4-5 on Roll 1 when Large Straight is closed (Small Straight open): drops pair of 1s
    // for open-ended 3-4-5 straight draw (55.6% per roll vs 33.3% for 1-3-4-5).
    val largeClosed = mapOf(YahtzeeCategory.LARGE_STRAIGHT to 40)
    IntermediateBotStrategy.DEFAULT.decide(
      soloStateWithScores(largeClosed, dice = listOf(1, 1, 3, 4, 5), rollCount = 1),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(false, false, true, true, true),
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.ChaseStraight,
      )

    // 2-2-3-4-6 on Roll 1 when Large Straight is closed (Small Straight open): drops pair of 2s
    // for open-ended 2-3-4 straight draw.
    IntermediateBotStrategy.DEFAULT.decide(
      soloStateWithScores(largeClosed, dice = listOf(2, 2, 3, 4, 6), rollCount = 1),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, false, true, true, false),
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.ChaseStraight,
      )

    // 2-2-1-4-6 on Roll 1 (no 3-straight and no gapped 4-straight): drops pair of 2s to hold open
    // 6 for Upper Bonus!
    IntermediateBotStrategy.DEFAULT.decide(
      soloStateWithScores(emptyMap(), dice = listOf(2, 2, 1, 4, 6), rollCount = 1),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(false, false, false, false, true),
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.ChaseUpperBonus(6),
      )

    // Sticky on Roll 2: if pair of 2s was already held, keeps 2-2 instead of dropping them!
    IntermediateBotStrategy.DEFAULT.decide(
      soloStateWithScores(
        emptyMap(),
        dice = listOf(2, 2, 1, 4, 6),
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

    // When ONLY Ones is open, keeps pair of 1s.
    val onlyOnesOpen = (YahtzeeCategory.entries.toSet() - YahtzeeCategory.ONES).associateWith { 5 }
    IntermediateBotStrategy.DEFAULT.decide(
      soloStateWithScores(onlyOnesOpen, dice = listOf(1, 1, 3, 4, 6), rollCount = 1),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, false, false, false),
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.KeepFace(1),
      )
  }

  @Test
  fun upperOverTwoPairKeepsHighOpenUpperPairOnRoll1OnlyWhenBonusAlive() {
    // Roll 1, bonus alive, Sixes & Full House open: 6-6-2-2-4 keeps 6-6 with ChaseUpperBonus(6).
    IntermediateBotStrategy.DEFAULT.decide(
      soloStateWithScores(emptyMap(), dice = listOf(6, 6, 2, 2, 4), rollCount = 1),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, false, false, false),
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.ChaseUpperBonus(6),
      )

    // Roll 2 on same dice: keeps Two Pair for Full House (ChaseFullHouse, HIGH on final roll).
    IntermediateBotStrategy.DEFAULT.decide(
      soloStateWithScores(emptyMap(), dice = listOf(6, 6, 2, 2, 4), rollCount = 2),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, true, true, false),
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.ChaseFullHouse,
      )

    // Roll 1 when Upper Bonus is already clinched: keeps Two Pair for Full House (MODERATE).
    val clinchedScores =
      mapOf(
        YahtzeeCategory.TWOS to 4,
        YahtzeeCategory.THREES to 15,
        YahtzeeCategory.FOURS to 20,
        YahtzeeCategory.FIVES to 25,
      )
    IntermediateBotStrategy.DEFAULT.decide(
      soloStateWithScores(clinchedScores, dice = listOf(6, 6, 2, 2, 4), rollCount = 1),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, true, true, false),
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.ChaseFullHouse,
      )
  }

  @Test
  fun doesNotBreakMadeFullHouseInNormalPlay() {
    // BreakFullHouse is intentionally deferred to Advanced.
    IntermediateBotStrategy.DEFAULT.decide(
      soloStateWithScores(emptyMap(), dice = listOf(6, 6, 6, 2, 2), rollCount = 1),
      Random(1),
    ) shouldBe
      BotDecision.Score(
        category = YahtzeeCategory.FULL_HOUSE,
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.ScoreFullHouse,
      )

    IntermediateBotStrategy.DEFAULT.decide(
      soloStateWithScores(emptyMap(), dice = listOf(6, 6, 6, 5, 5), rollCount = 1),
      Random(1),
    ) shouldBe
      BotDecision.Score(
        category = YahtzeeCategory.FULL_HOUSE,
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.ScoreFullHouse,
      )
  }

  // ---------------------------------------------------------------------------
  // 4. SmartDumps vs Forced ScratchZero
  // ---------------------------------------------------------------------------

  @Test
  fun smartDumpsProtectsPrimeBoxesAndDistinguishesFromForcedAllZeroScratches() {
    // Ugly Roll 3 with Ones open and bonus alive: dumps into Ones=2 (SmartDump, MODERATE) instead
    // of ruining Sixes=6 or burning Chance=14.
    val straightsClosed =
      mapOf(
        YahtzeeCategory.SMALL_STRAIGHT to 30,
        YahtzeeCategory.LARGE_STRAIGHT to 40,
      )
    IntermediateBotStrategy.DEFAULT.decide(
      soloStateWithScores(straightsClosed, dice = listOf(1, 1, 2, 4, 6), rollCount = 3),
      Random(1),
    ) shouldBe
      BotDecision.Score(
        category = YahtzeeCategory.ONES,
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.SmartDump(YahtzeeCategory.ONES),
      )

    // Ugly Roll 3 when Ones/Twos/Threes are closed and bonus is alive: strategically scratches
    // Yahtzee=0 (SmartDump, HIGH) instead of ruining Sixes=6 or Fours=4!
    val lowUpperAndStraightsClosed =
      mapOf(
        YahtzeeCategory.ONES to 3,
        YahtzeeCategory.TWOS to 6,
        YahtzeeCategory.THREES to 9,
        YahtzeeCategory.SMALL_STRAIGHT to 30,
        YahtzeeCategory.LARGE_STRAIGHT to 40,
      )
    IntermediateBotStrategy.DEFAULT.decide(
      soloStateWithScores(
        lowUpperAndStraightsClosed,
        dice = listOf(1, 2, 3, 4, 6),
        rollCount = 3,
      ),
      Random(1),
    ) shouldBe
      BotDecision.Score(
        category = YahtzeeCategory.YAHTZEE,
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.SmartDump(YahtzeeCategory.YAHTZEE),
      )

    // Pure unavoidable all-zero scratch (every open box scores 0): falls back to ScratchZero.
    val allZeroOpen =
      (YahtzeeCategory.entries.toSet() -
          setOf(YahtzeeCategory.FIVES, YahtzeeCategory.FULL_HOUSE, YahtzeeCategory.YAHTZEE))
        .associateWith { 10 }
    IntermediateBotStrategy.DEFAULT.decide(
      soloStateWithScores(allZeroOpen, dice = listOf(1, 2, 3, 4, 6), rollCount = 3),
      Random(1),
    ) shouldBe
      BotDecision.Score(
        category = YahtzeeCategory.YAHTZEE,
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.ScratchZero(YahtzeeCategory.YAHTZEE),
      )
  }

  // ---------------------------------------------------------------------------
  // 5. Late-Game Multiplayer Scoreboard (Rank Ladder, Comeback, Protect, Stranded, Exact Tie)
  // ---------------------------------------------------------------------------

  @Test
  fun lateGameTargetsReachableFifthPlaceWhenFirstThroughFourthAreOutOfReach() {
    // Round 12 (2 turns remaining: Full House & Yahtzee open; current = 130, typical = 151,
    // upside ceiling = 130 + 25 + 50 = 205).
    // 1st..4th are locked at 230..265 (unreachable > 205); 5th is locked at 175 (reachable!).
    val me =
      partialCardWithTotal(
        name = "Me (6th)",
        open = setOf(YahtzeeCategory.FULL_HOUSE, YahtzeeCategory.YAHTZEE),
        targetTotal = 130,
      )

    val players =
      listOf(
        me,
        fullCardWithTotal("1st", 265),
        fullCardWithTotal("2nd", 255),
        fullCardWithTotal("3rd", 245),
        fullCardWithTotal("4th", 230),
        fullCardWithTotal("5th", 175),
      )

    // Verify scoreboard analyzer picks COMEBACK_SWING targeting rank 5 (not stranded!).
    val state =
      multiplayerState(
        players = players,
        currentPlayerIndex = 0,
        dice = listOf(6, 6, 6, 2, 2),
        rollCount = 1,
      )
    val assessment = IntermediateScoreboardAnalyzer.analyze(state)
    assessment.mode shouldBe ScoreboardMode.COMEBACK_SWING
    assessment.targetRank shouldBe 5
    assessment.pointsNeededToTieTarget shouldBe 45

    // With {FULL_HOUSE, YAHTZEE} open and 45 needed to catch 5th (25 < 45 <= 50), refuses to
    // settle for losing Full House (25) and swings on 6-6-6 for Yahtzee (50) with ComebackSwing!
    IntermediateBotStrategy.DEFAULT.decide(state, Random(1)) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, true, false, false),
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.ComebackSwing,
      )
  }

  @Test
  fun lateGameComebackSwingTakesBiggerRiskAndEscalatesSuspenseOnFinalRoll() {
    // Round 12 (2 turns left: Full House & Sixes open; current = 160, typical = 193, ceiling =
    // 209).
    // Leader finished at 205 -> COMEBACK_SWING with deficit = 12 (splits Two Pair 6-6-2-2-4 to
    // swing on 6-6 instead of Full House 25!).
    val me =
      partialCardWithTotal(
        name = "Me",
        open = setOf(YahtzeeCategory.FULL_HOUSE, YahtzeeCategory.SIXES),
        targetTotal = 160,
      )
    val leader = fullCardWithTotal("Leader", 205)

    // Roll 1 -> MODERATE pacing with ComebackSwing.
    IntermediateBotStrategy.DEFAULT.decide(
      multiplayerState(
        players = listOf(me, leader),
        dice = listOf(6, 6, 2, 2, 4),
        rollCount = 1,
      ),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, false, false, false),
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.ComebackSwing,
      )

    // Roll 2 -> HIGH pacing with ComebackSwing.
    IntermediateBotStrategy.DEFAULT.decide(
      multiplayerState(
        players = listOf(me, leader),
        dice = listOf(6, 6, 2, 2, 4),
        rollCount = 2,
      ),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, false, false, false),
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.ComebackSwing,
      )
  }

  @Test
  fun lateGameProtectLeadLocksInSafeSmallStraightEvenWhenLargeStraightIsOpen() {
    // Round 12 (2 turns left: Small Straight & Large Straight open; current = 170, typical = 205).
    // Challenger finished at 196 (within protect margin <= 15, live because 196 >= 170) ->
    // PROTECT_LEAD!
    val me =
      partialCardWithTotal(
        name = "Me",
        open = setOf(YahtzeeCategory.SMALL_STRAIGHT, YahtzeeCategory.LARGE_STRAIGHT),
        targetTotal = 170,
      )
    val challenger = fullCardWithTotal("Challenger", 196)

    // Small Straight (30) immediately locked in with ProtectLead + MODERATE even with Large
    // Straight open!
    IntermediateBotStrategy.DEFAULT.decide(
      multiplayerState(
        players = listOf(me, challenger),
        dice = listOf(2, 3, 4, 5, 5),
        rollCount = 1,
      ),
      Random(1),
    ) shouldBe
      BotDecision.Score(
        category = YahtzeeCategory.SMALL_STRAIGHT,
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.ProtectLead,
      )
  }

  @Test
  fun strandedPlayerPlaysNormalNeutralStrategy() {
    // Round 12 (Small Straight & Large Straight open; current = 170, typical = 205, ceiling = 240).
    // 1st locked at 270 (unreachable > 240), 3rd locked at 140 (already beaten < 170) -> NEUTRAL!
    val me =
      partialCardWithTotal(
        name = "Me",
        open = setOf(YahtzeeCategory.SMALL_STRAIGHT, YahtzeeCategory.LARGE_STRAIGHT),
        targetTotal = 170,
      )
    val players = listOf(me, fullCardWithTotal("1st", 270), fullCardWithTotal("3rd", 140))

    val state =
      multiplayerState(
        players = players,
        dice = listOf(2, 3, 4, 5, 5),
        rollCount = 1,
      )
    IntermediateScoreboardAnalyzer.analyze(state).mode shouldBe ScoreboardMode.NEUTRAL

    // Plays normally: rolls 5th die for Large Straight instead of locking Small Straight early!
    IntermediateBotStrategy.DEFAULT.decide(state, Random(1)) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, true, true, false),
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.ChaseLargeStraight,
      )
  }

  @Test
  fun round13ExactTieFollowsTemperamentAttitudeForRiskyAndSafeUpgrades() {
    // Case A: Risky upgrade (Chance open, current = 180, opponent finished at 202 -> need 22 to
    // tie). Dice = [6, 5, 4, 4, 3] (sum = 22). Rerolling risks losing the tie!
    val meChance =
      partialCardWithTotal(
        name = "Me",
        open = setOf(YahtzeeCategory.CHANCE),
        targetTotal = 180,
      )
    val opponent202 = fullCardWithTotal("Opponent", 202)
    val riskyTieState =
      multiplayerState(
        players = listOf(meChance, opponent202),
        dice = listOf(6, 5, 4, 4, 3),
        rollCount = 1,
      )

    // CONSERVATIVE locks the tie (ProtectLead).
    IntermediateBotStrategy(IntermediateTemperament.CONSERVATIVE)
      .decide(
        riskyTieState,
        Random(1),
      ) shouldBe
      BotDecision.Score(
        category = YahtzeeCategory.CHANCE,
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.ProtectLead,
      )

    // BALANCED & BONUS_MINDED also lock the risky tie (no zero-downside / high-odds upgrade).
    for (temp in listOf(IntermediateTemperament.BALANCED, IntermediateTemperament.BONUS_MINDED)) {
      IntermediateBotStrategy(temp).decide(riskyTieState, Random(1)) shouldBe
        BotDecision.Score(
          category = YahtzeeCategory.CHANCE,
          pacing = BotDecisionPacing.MODERATE,
          intent = BotIntent.ProtectLead,
        )
    }

    // AGGRESSIVE pushes for an outright +1 win (ComebackSwing)!
    val aggressiveRisky =
      IntermediateBotStrategy(IntermediateTemperament.AGGRESSIVE)
        .decide(riskyTieState, Random(1))
        .shouldBeInstanceOf<BotDecision.HoldAndRoll>()
    aggressiveRisky.intent shouldBe BotIntent.ComebackSwing
    aggressiveRisky.pacing shouldBe BotDecisionPacing.MODERATE

    // Case B: Zero-downside 4-of-a-kind upgrade (Sixes open, current = 180, opponent finished at
    // 204 -> need 24 to tie; dice = [6, 6, 6, 6, 2], holding four 6s cannot lose the 24-pt tie!).
    val meSixes =
      partialCardWithTotal(
        name = "Me",
        open = setOf(YahtzeeCategory.SIXES),
        targetTotal = 180,
      )
    val opponent204 = fullCardWithTotal("Opponent", 204)
    val safeQuadTieState =
      multiplayerState(
        players = listOf(meSixes, opponent204),
        dice = listOf(6, 6, 6, 6, 2),
        rollCount = 1,
      )

    // CONSERVATIVE still locks the guaranteed tie.
    IntermediateBotStrategy(IntermediateTemperament.CONSERVATIVE)
      .decide(
        safeQuadTieState,
        Random(1),
      ) shouldBe
      BotDecision.Score(
        category = YahtzeeCategory.SIXES,
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.ProtectLead,
      )

    // BALANCED, BONUS_MINDED, and AGGRESSIVE all roll the 5th die for 30 (cannot lose tie!).
    for (temp in
      listOf(
        IntermediateTemperament.BALANCED,
        IntermediateTemperament.BONUS_MINDED,
        IntermediateTemperament.AGGRESSIVE,
      )) {
      IntermediateBotStrategy(temp).decide(safeQuadTieState, Random(1)) shouldBe
        BotDecision.HoldAndRoll(
          targetHeld = listOf(true, true, true, true, false),
          pacing = BotDecisionPacing.MODERATE,
          intent = BotIntent.ComebackSwing,
        )
    }

    // Case C: Zero-downside Four of a Kind kicker=1 upgrade (Four of a Kind open, current = 180,
    // opponent = 201 -> need 21; dice = [5, 5, 5, 5, 1] = 21, rerolling 1 wins on 5/6 faces!).
    val meFourKind =
      partialCardWithTotal(
        name = "Me",
        open = setOf(YahtzeeCategory.FOUR_OF_A_KIND),
        targetTotal = 180,
      )
    val safeFourKindTieState =
      multiplayerState(
        players = listOf(meFourKind, fullCardWithTotal("Opponent", 201)),
        dice = listOf(5, 5, 5, 5, 1),
        rollCount = 1,
      )
    IntermediateBotStrategy(IntermediateTemperament.CONSERVATIVE)
      .decide(
        safeFourKindTieState,
        Random(1),
      ) shouldBe
      BotDecision.Score(
        category = YahtzeeCategory.FOUR_OF_A_KIND,
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.ProtectLead,
      )
    IntermediateBotStrategy(IntermediateTemperament.BALANCED)
      .decide(
        safeFourKindTieState,
        Random(1),
      ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, true, true, false),
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.ComebackSwing,
      )
  }

  @Test
  fun round13ProtectLeadDoesNotEarlyStopOnWeakChanceWhileOpponentStillHasATurnLeft() {
    // Both players still have Chance open on Round 13 (my current = 180, projected = 200;
    // opponent current = 172, projected = 192 -> PROTECT_LEAD, but opponent is NOT finished!).
    val me =
      partialCardWithTotal(
        name = "Me",
        open = setOf(YahtzeeCategory.CHANCE),
        targetTotal = 180,
      )
    val opp =
      partialCardWithTotal(
        name = "Opp",
        open = setOf(YahtzeeCategory.CHANCE),
        targetTotal = 172,
      )
    val state =
      multiplayerState(
        players = listOf(me, opp),
        dice = listOf(5, 4, 2, 1, 1), // sum = 13 (193 > 192 projected, but way too weak!)
        rollCount = 1,
      )
    IntermediateScoreboardAnalyzer.analyze(state).mode shouldBe ScoreboardMode.PROTECT_LEAD

    // Must keep rolling instead of locking in a weak 13 in Chance!
    IntermediateBotStrategy.DEFAULT.decide(state, Random(1))
      .shouldBeInstanceOf<BotDecision.HoldAndRoll>()
  }

  // ---------------------------------------------------------------------------
  // 6. HandPriority & Sticky Holds
  // ---------------------------------------------------------------------------

  @Test
  fun handPriorityKeepsJackpotsClinchAndHighDramaChasesAboveScoreboardModes() {
    // 1. ScoreYahtzee (PEAK) outranks ProtectLead.
    val protectMe =
      partialCardWithTotal(
        name = "Me",
        open = setOf(YahtzeeCategory.YAHTZEE, YahtzeeCategory.LARGE_STRAIGHT),
        targetTotal = 175,
      )
    val protectChallenger = fullCardWithTotal("Challenger", 190)
    IntermediateBotStrategy.DEFAULT.decide(
      multiplayerState(
        players = listOf(protectMe, protectChallenger),
        dice = listOf(5, 5, 5, 5, 5),
        rollCount = 1,
      ),
      Random(1),
    ) shouldBe
      BotDecision.Score(
        category = YahtzeeCategory.YAHTZEE,
        pacing = BotDecisionPacing.PEAK,
        intent = BotIntent.ScoreYahtzee,
      )

    // 2. ClinchUpperBonus (HIGH) outranks ProtectLead on Round 13 final-turn clinch!
    val clinchFinalScores =
      mapOf(
        YahtzeeCategory.ONES to 3,
        YahtzeeCategory.TWOS to 6,
        YahtzeeCategory.THREES to 9,
        YahtzeeCategory.FOURS to 12,
        YahtzeeCategory.FIVES to 15, // upper = 45
        YahtzeeCategory.THREE_OF_A_KIND to 20,
        YahtzeeCategory.FOUR_OF_A_KIND to 20,
        YahtzeeCategory.FULL_HOUSE to 25,
        YahtzeeCategory.SMALL_STRAIGHT to 30,
        YahtzeeCategory.LARGE_STRAIGHT to 40,
        YahtzeeCategory.YAHTZEE to 0,
        YahtzeeCategory.CHANCE to 20,
      ) // total = 200; Sixes = 24 clinches +35 -> 259!
    IntermediateBotStrategy.DEFAULT.decide(
      multiplayerState(
        players = listOf(scorecard("Me", clinchFinalScores), fullCardWithTotal("Close", 240)),
        dice = listOf(6, 6, 6, 6, 2),
        rollCount = 1,
      ),
      Random(1),
    ) shouldBe
      BotDecision.Score(
        category = YahtzeeCategory.SIXES,
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.ClinchUpperBonus,
      )

    // 3. ChaseYahtzee (HIGH/PEAK) outranks ComebackSwing.
    val comebackLeader = fullCardWithTotal("Leader", 220)
    IntermediateBotStrategy.DEFAULT.decide(
      multiplayerState(
        players = listOf(protectMe, comebackLeader),
        dice = listOf(6, 6, 6, 6, 2),
        rollCount = 2,
      ),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, true, true, false),
        pacing = BotDecisionPacing.PEAK,
        intent = BotIntent.ChaseYahtzee,
      )

    // 4. ChaseLargeStraight (HIGH/PEAK) outranks ComebackSwing.
    IntermediateBotStrategy.DEFAULT.decide(
      multiplayerState(
        players = listOf(protectMe, comebackLeader),
        dice = listOf(1, 2, 4, 5, 1),
        rollCount = 2,
      ),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, true, true, false),
        pacing = BotDecisionPacing.PEAK,
        intent = BotIntent.ChaseLargeStraight,
      )
  }

  @Test
  fun stickyHoldsPreserveAlreadyHeldDuplicateIndicesWithoutPointlessChurn() {
    // Gapped 4-straight [1, 2, 4, 5, 5] where index 4 (second 5) is already held: keeps index 4
    // instead of toggling index 3 on and index 4 off!
    IntermediateBotStrategy.DEFAULT.decide(
      soloStateWithScores(
        emptyMap(),
        dice = listOf(1, 2, 4, 5, 5),
        rollCount = 2,
        held = listOf(true, true, true, false, true),
      ),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, true, false, true),
        pacing = BotDecisionPacing.PEAK,
        intent = BotIntent.ChaseLargeStraight,
      )

    // Consecutive 4-straight [2, 3, 4, 5, 2] where index 4 (second 2) is already held: keeps
    // index 4!
    IntermediateBotStrategy.DEFAULT.decide(
      soloStateWithScores(
        emptyMap(),
        dice = listOf(2, 3, 4, 5, 2),
        rollCount = 2,
        held = listOf(false, true, true, true, true),
      ),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(false, true, true, true, true),
        pacing = BotDecisionPacing.PEAK,
        intent = BotIntent.ChaseLargeStraight,
      )

    // Equivalent Yahtzee-only pairs (only Yahtzee open): keeps already-held pair deterministically
    // and breaks equal-held ties using random.
    val onlyYahtzee =
      (YahtzeeCategory.entries.toSet() - YahtzeeCategory.YAHTZEE).associateWith { 10 }
    IntermediateBotStrategy.DEFAULT.decide(
      soloStateWithScores(
        onlyYahtzee,
        dice = listOf(2, 2, 5, 5, 1),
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

    // When both pairs have equal held counts on a multi-open-box Yahtzee+FullHouse-closed board,
    // random breaks the exact tie cleanly.
    val onlyYahtzeeAndLarge =
      (YahtzeeCategory.entries.toSet() -
          setOf(YahtzeeCategory.YAHTZEE, YahtzeeCategory.LARGE_STRAIGHT))
        .associateWith { 10 }
    val seenMasks =
      (0..1).map { choice ->
        val rng = ScriptedRandom(intSequence = listOf(choice).iterator())
        IntermediateBotStrategy.DEFAULT.decide(
            soloStateWithScores(
              onlyYahtzeeAndLarge,
              dice = listOf(2, 2, 5, 5, 1),
              rollCount = 1,
            ),
            rng,
          )
          .shouldBeInstanceOf<BotDecision.HoldAndRoll>()
          .targetHeld
      }
    seenMasks shouldContain listOf(true, true, false, false, false)
    seenMasks shouldContain listOf(false, false, true, true, false)
  }
}
