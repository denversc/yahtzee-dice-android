package com.yahtzeedice.app.bot

import com.yahtzeedice.app.engine.BotIntelligence
import com.yahtzeedice.app.engine.GamePhase
import com.yahtzeedice.app.engine.PlayerScorecard
import com.yahtzeedice.app.engine.PlayerType
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeGameState
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.comparables.shouldBeGreaterThanOrEqualTo
import io.kotest.matchers.comparables.shouldBeLessThan
import io.kotest.matchers.shouldBe
import org.junit.Test

class BotScoreboardAnalyzerTest {

  private val balanced = BotTemperamentProfile.forIntermediate(BotTemperament.BALANCED)
  private val aggressive = BotTemperamentProfile.forIntermediate(BotTemperament.AGGRESSIVE)
  private val conservative = BotTemperamentProfile.forIntermediate(BotTemperament.CONSERVATIVE)
  private val bonusMinded = BotTemperamentProfile.forIntermediate(BotTemperament.BONUS_MINDED)

  @Test
  fun soloGameAlwaysStaysNeutralEvenOnFinalTurn() {
    val myCard =
      cardWithOpen(
        name = "Bot 1",
        open = setOf(YahtzeeCategory.CHANCE),
        totalWithoutBonus = 170,
        clinchedBonus = false,
      )
    val state = gameState(players = listOf(myCard), currentPlayerIndex = 0)

    for (temperament in BotTemperament.entries) {
      val assessment =
        BotScoreboardAnalyzer.analyze(
          state,
          BotTemperamentProfile.forIntermediate(temperament),
        )
      assessment.mode shouldBe ScoreboardMode.NEUTRAL
      assessment.turnsRemaining shouldBe 1
      assessment.isFinalTurn.shouldBeTrue()
      assessment.targetRank shouldBe null
      assessment.targetProjectedScore shouldBe null
      assessment.pointsNeededToTieTarget shouldBe null
      assessment.pointsNeededToPassTarget shouldBe null
      assessment.closestChallengerProjected shouldBe null
    }
  }

  @Test
  fun earlyAndMidGameRounds1Through8StayNeutralForAllTemperaments() {
    // Test every turn from Round 1 (13 open) through Round 8 (6 open).
    val allCategories = YahtzeeCategory.entries
    for (filledCount in 0..7) {
      val trailingMe =
        PlayerScorecard(
          name = "Me",
          scores = allCategories.take(filledCount).associateWith { 5 },
          type = PlayerType.Bot(BotIntelligence.INTERMEDIATE),
        )
      val leadingOpp =
        PlayerScorecard(
          name = "Leader",
          scores = allCategories.take(filledCount).associateWith { 20 },
          type = PlayerType.Human,
        )
      val state = gameState(players = listOf(trailingMe, leadingOpp), currentPlayerIndex = 0)

      for (temperament in BotTemperament.entries) {
        val assessment =
          BotScoreboardAnalyzer.analyze(
            state,
            BotTemperamentProfile.forIntermediate(temperament),
          )
        assessment.mode shouldBe ScoreboardMode.NEUTRAL
        assessment.turnsRemaining shouldBe 13 - filledCount
        assessment.isFinalTurn.shouldBeFalse()
        assessment.targetRank shouldBe null
      }
    }
  }

  @Test
  fun round9ActivatesForAggressiveAndConservativeWhileBalancedAndBonusMindedWaitForRound10() {
    // Round 9 = 5 turns remaining.
    val openFive =
      setOf(
        YahtzeeCategory.THREE_OF_A_KIND,
        YahtzeeCategory.FOUR_OF_A_KIND,
        YahtzeeCategory.FULL_HOUSE,
        YahtzeeCategory.SMALL_STRAIGHT,
        YahtzeeCategory.CHANCE,
      )
    val myCard =
      cardWithOpen(
        name = "Me",
        open = openFive,
        totalWithoutBonus = 60,
        clinchedBonus = false,
      )
    val opponentAhead =
      cardWithOpen(
        name = "Leader",
        open = openFive,
        totalWithoutBonus = 74, // +14 projected ahead, well within our upside ceiling
        clinchedBonus = false,
      )
    val trailingState = gameState(players = listOf(myCard, opponentAhead), currentPlayerIndex = 0)

    BotScoreboardAnalyzer.analyze(trailingState, aggressive).mode shouldBe
      ScoreboardMode.COMEBACK_SWING
    BotScoreboardAnalyzer.analyze(trailingState, conservative).mode shouldBe
      ScoreboardMode.COMEBACK_SWING
    BotScoreboardAnalyzer.analyze(trailingState, balanced).mode shouldBe ScoreboardMode.NEUTRAL
    BotScoreboardAnalyzer.analyze(trailingState, bonusMinded).mode shouldBe ScoreboardMode.NEUTRAL

    // Leading by 5 points on Round 9: Aggressive and Conservative activate PROTECT_LEAD.
    val opponentBehind =
      cardWithOpen(
        name = "Challenger",
        open = openFive,
        totalWithoutBonus = 55,
        clinchedBonus = false,
      )
    val leadingState = gameState(players = listOf(myCard, opponentBehind), currentPlayerIndex = 0)

    BotScoreboardAnalyzer.analyze(leadingState, aggressive).mode shouldBe
      ScoreboardMode.PROTECT_LEAD
    BotScoreboardAnalyzer.analyze(leadingState, conservative).mode shouldBe
      ScoreboardMode.PROTECT_LEAD
    BotScoreboardAnalyzer.analyze(leadingState, balanced).mode shouldBe ScoreboardMode.NEUTRAL
    BotScoreboardAnalyzer.analyze(leadingState, bonusMinded).mode shouldBe ScoreboardMode.NEUTRAL
  }

  @Test
  fun round12SixPlayerRankLadderTargetsReachableFifthWhenTopFourAreUnreachable() {
    // Round 12 (turnsRemaining = 2): open LARGE_STRAIGHT (typ 14, hot 40) + CHANCE (typ 20, hot 26)
    // My current = 130 -> typical = 164, upside ceiling = 196.
    val myOpen = setOf(YahtzeeCategory.LARGE_STRAIGHT, YahtzeeCategory.CHANCE)
    val myCard =
      cardWithOpen(
        name = "Me",
        open = myOpen,
        totalWithoutBonus = 130,
        clinchedBonus = false,
      )
    BotScoreboardAnalyzer.projectTypicalFinish(myCard) shouldBe 164
    BotScoreboardAnalyzer.projectUpsideCeiling(myCard) shouldBe 196

    // Opponents finished or projected at: 1st=250, 2nd=230, 3rd=215, 4th=202 (all > 196),
    // and 5th=184 (reachable: 164 < 184 <= 196).
    val p1 = completedCard("P1", grandTotal = 250)
    val p2 = completedCard("P2", grandTotal = 230)
    val p3 = completedCard("P3", grandTotal = 215)
    val p4 = completedCard("P4", grandTotal = 202)
    val p5 = completedCard("P5", grandTotal = 184)

    val state = gameState(players = listOf(p1, p2, p3, p4, p5, myCard), currentPlayerIndex = 5)
    val assessment = BotScoreboardAnalyzer.analyze(state, balanced)

    assessment.mode shouldBe ScoreboardMode.COMEBACK_SWING
    assessment.turnsRemaining shouldBe 2
    assessment.isFinalTurn.shouldBeFalse()
    assessment.myCurrentScore shouldBe 130
    assessment.myProjectedFinish shouldBe 164
    assessment.myUpsideCeiling shouldBe 196
    assessment.targetRank shouldBe 5
    assessment.targetProjectedScore shouldBe 184
    assessment.pointsNeededToTieTarget shouldBe 54 // 184 - 130
    assessment.pointsNeededToPassTarget shouldBe 55 // 184 - 130 + 1
    assessment.closestChallengerProjected shouldBe null

    // If 4th place drops to 194 (now reachable <= 196), we aim higher and target 4th instead!
    val reachableP4 = completedCard("P4", grandTotal = 194)
    val stateWithReachable4th =
      gameState(players = listOf(p1, p2, p3, reachableP4, p5, myCard), currentPlayerIndex = 5)
    val higherTarget = BotScoreboardAnalyzer.analyze(stateWithReachable4th, balanced)

    higherTarget.mode shouldBe ScoreboardMode.COMEBACK_SWING
    higherTarget.targetRank shouldBe 4
    higherTarget.targetProjectedScore shouldBe 194
    higherTarget.pointsNeededToTieTarget shouldBe 64
    higherTarget.pointsNeededToPassTarget shouldBe 65
  }

  @Test
  fun round13UsesExactFinishedOpponentScoresAndExactSingleBoxCeiling() {
    val finishedOpponent = completedCard("Opponent", grandTotal = 200)
    BotScoreboardAnalyzer.projectTypicalFinish(finishedOpponent) shouldBe 200
    BotScoreboardAnalyzer.projectUpsideCeiling(finishedOpponent) shouldBe 200

    // Case A: LARGE_STRAIGHT open (typ 14, exactMax 40), current 172 -> proj 186, ceil 212 >= 200.
    val canPassWithLarge =
      cardWithOpen(
        name = "Me",
        open = setOf(YahtzeeCategory.LARGE_STRAIGHT),
        totalWithoutBonus = 172,
        clinchedBonus = false,
      )
    val passAssessment =
      BotScoreboardAnalyzer.analyze(
        gameState(players = listOf(finishedOpponent, canPassWithLarge), currentPlayerIndex = 1),
        balanced,
      )
    passAssessment.mode shouldBe ScoreboardMode.COMEBACK_SWING
    passAssessment.isFinalTurn.shouldBeTrue()
    passAssessment.myUpsideCeiling shouldBe 212
    passAssessment.targetRank shouldBe 1
    passAssessment.targetProjectedScore shouldBe 200
    passAssessment.pointsNeededToTieTarget shouldBe 28
    passAssessment.pointsNeededToPassTarget shouldBe 29

    // Case B: FULL_HOUSE open (exactMax 25), current 172 -> ceil 197 < 200 (mathematically dead).
    val cannotCatchWithFullHouse =
      cardWithOpen(
        name = "Me",
        open = setOf(YahtzeeCategory.FULL_HOUSE),
        totalWithoutBonus = 172,
        clinchedBonus = false,
      )
    val deadAssessment =
      BotScoreboardAnalyzer.analyze(
        gameState(
          players = listOf(finishedOpponent, cannotCatchWithFullHouse),
          currentPlayerIndex = 1,
        ),
        balanced,
      )
    deadAssessment.myUpsideCeiling shouldBe 197
    deadAssessment.mode shouldBe ScoreboardMode.NEUTRAL
    deadAssessment.targetRank shouldBe null

    // Case C: FULL_HOUSE open (exactMax 25), current 175 -> ceil 200 == 200 (exact tie reachable!).
    val canTieWithFullHouse =
      cardWithOpen(
        name = "Me",
        open = setOf(YahtzeeCategory.FULL_HOUSE),
        totalWithoutBonus = 175,
        clinchedBonus = false,
      )
    val tieAssessment =
      BotScoreboardAnalyzer.analyze(
        gameState(players = listOf(finishedOpponent, canTieWithFullHouse), currentPlayerIndex = 1),
        balanced,
      )
    tieAssessment.myUpsideCeiling shouldBe 200
    tieAssessment.mode shouldBe ScoreboardMode.COMEBACK_SWING
    tieAssessment.targetRank shouldBe 1
    tieAssessment.pointsNeededToTieTarget shouldBe 25
    tieAssessment.pointsNeededToPassTarget shouldBe 26

    // Case D: Final-turn small deficit (projected 193 vs locked 195, gap 2 < BASE_COMEBACK_DEFICIT)
    // still triggers COMEBACK_SWING because targetProjectedScore > myCurrentScore on final turn.
    val smallGapOpponent = completedCard("Opponent", grandTotal = 195)
    val smallStraightFinal =
      cardWithOpen(
        name = "Me",
        open = setOf(YahtzeeCategory.SMALL_STRAIGHT),
        totalWithoutBonus = 172, // typ 21 -> proj 193, exactMax 30 -> ceil 202
        clinchedBonus = false,
      )
    val smallGapAssessment =
      BotScoreboardAnalyzer.analyze(
        gameState(players = listOf(smallGapOpponent, smallStraightFinal), currentPlayerIndex = 1),
        conservative,
      )
    smallGapAssessment.mode shouldBe ScoreboardMode.COMEBACK_SWING
    smallGapAssessment.pointsNeededToTieTarget shouldBe 23
    smallGapAssessment.pointsNeededToPassTarget shouldBe 24

    // Case E: Final turn SIXES open with upperSubtotal = 45 -> exactMax 30 clinches +35 bonus!
    val sixesClinchCard =
      PlayerScorecard(
        name = "Me",
        scores =
          mapOf(
            YahtzeeCategory.ONES to 3,
            YahtzeeCategory.TWOS to 6,
            YahtzeeCategory.THREES to 9,
            YahtzeeCategory.FOURS to 12,
            YahtzeeCategory.FIVES to 15, // upperSubtotal = 45
            YahtzeeCategory.THREE_OF_A_KIND to 20,
            YahtzeeCategory.FOUR_OF_A_KIND to 20,
            YahtzeeCategory.FULL_HOUSE to 25,
            YahtzeeCategory.SMALL_STRAIGHT to 30,
            YahtzeeCategory.LARGE_STRAIGHT to 0,
            YahtzeeCategory.YAHTZEE to 0,
            YahtzeeCategory.CHANCE to 10, // grandTotal = 150
          ),
        type = PlayerType.Bot(BotIntelligence.INTERMEDIATE),
      )
    // Exact ceiling: 150 + 30 (five sixes) + 35 (Upper Bonus) = 215.
    BotScoreboardAnalyzer.projectUpsideCeiling(sixesClinchCard) shouldBe 215
    val bossOpponent = completedCard("Boss", grandTotal = 210)
    val clinchAssessment =
      BotScoreboardAnalyzer.analyze(
        gameState(players = listOf(bossOpponent, sixesClinchCard), currentPlayerIndex = 1),
        balanced,
      )
    clinchAssessment.mode shouldBe ScoreboardMode.COMEBACK_SWING
    clinchAssessment.targetRank shouldBe 1
    clinchAssessment.pointsNeededToTieTarget shouldBe 60
  }

  @Test
  fun protectLeadDefendsAgainstCloseLiveChallengersAndIgnoresAlreadyBeatenFinishedOpponents() {
    val myOpen = setOf(YahtzeeCategory.SMALL_STRAIGHT, YahtzeeCategory.CHANCE)
    // typ = 21 + 20 = 41 -> myProjectedFinish = 150 + 41 = 191.
    val myCard =
      cardWithOpen(name = "Me", open = myOpen, totalWithoutBonus = 150, clinchedBonus = false)

    // Live challenger projected 10 points behind (181): within balanced protect threshold (15).
    val closeChallenger =
      cardWithOpen(
        name = "Challenger",
        open = setOf(YahtzeeCategory.FULL_HOUSE, YahtzeeCategory.CHANCE), // typ 36
        totalWithoutBonus = 145, // proj 181
        clinchedBonus = false,
      )
    val protectAssessment =
      BotScoreboardAnalyzer.analyze(
        gameState(players = listOf(myCard, closeChallenger), currentPlayerIndex = 0),
        balanced,
      )
    protectAssessment.mode shouldBe ScoreboardMode.PROTECT_LEAD
    protectAssessment.targetRank shouldBe null
    protectAssessment.closestChallengerProjected shouldBe 181

    // Exact projected tie on Round 12 also enters PROTECT_LEAD.
    val tiedChallenger =
      cardWithOpen(
        name = "Tied",
        open = setOf(YahtzeeCategory.FULL_HOUSE, YahtzeeCategory.CHANCE),
        totalWithoutBonus = 155, // proj 191
        clinchedBonus = false,
      )
    BotScoreboardAnalyzer.analyze(
        gameState(players = listOf(myCard, tiedChallenger), currentPlayerIndex = 0),
        balanced,
      )
      .mode shouldBe ScoreboardMode.PROTECT_LEAD

    // Distant challenger (30 points behind) -> NEUTRAL.
    val distantChallenger = completedCard("FarBehind", grandTotal = 161)
    val safeAssessment =
      BotScoreboardAnalyzer.analyze(
        gameState(players = listOf(myCard, distantChallenger), currentPlayerIndex = 0),
        balanced,
      )
    safeAssessment.mode shouldBe ScoreboardMode.NEUTRAL
    safeAssessment.closestChallengerProjected shouldBe 161

    // Round 13: finished opponent locked at 174 while myCurrentScore is ALREADY 175 -> cannot lose!
    val finalTurnOnes =
      cardWithOpen(
        name = "Me",
        open = setOf(YahtzeeCategory.ONES),
        totalWithoutBonus = 175, // proj 177
        clinchedBonus = false,
      )
    val alreadyBeaten = completedCard("Beaten", grandTotal = 174)
    BotScoreboardAnalyzer.analyze(
        gameState(players = listOf(alreadyBeaten, finalTurnOnes), currentPlayerIndex = 1),
        conservative,
      )
      .mode shouldBe ScoreboardMode.NEUTRAL

    // Round 13: finished opponent locked at exact 175 (tied with myCurrentScore) -> still live!
    val tiedFinished = completedCard("TiedFinished", grandTotal = 175)
    BotScoreboardAnalyzer.analyze(
        gameState(players = listOf(tiedFinished, finalTurnOnes), currentPlayerIndex = 1),
        balanced,
      )
      .mode shouldBe ScoreboardMode.PROTECT_LEAD
  }

  @Test
  fun strandedPlayerBetweenUnreachableLeadersAndDistantTrailersStaysNeutral() {
    val myCard =
      cardWithOpen(
        name = "Me",
        open = setOf(YahtzeeCategory.THREE_OF_A_KIND, YahtzeeCategory.FULL_HOUSE),
        totalWithoutBonus = 140, // typ 34 -> proj 174, hot 50 -> ceil 190
        clinchedBonus = false,
      )
    val p1 = completedCard("P1", grandTotal = 240)
    val p2 = completedCard("P2", grandTotal = 215)
    val p4 = completedCard("P4", grandTotal = 135)

    val assessment =
      BotScoreboardAnalyzer.analyze(
        gameState(players = listOf(p1, p2, myCard, p4), currentPlayerIndex = 2),
        balanced,
      )
    assessment.mode shouldBe ScoreboardMode.NEUTRAL
    assessment.targetRank shouldBe null
    assessment.closestChallengerProjected shouldBe 135
  }

  @Test
  fun turnOrderFairnessAccountsForUnplayedTurnsAndUpperBonusPace() {
    // Seat 0 already played Round 12: 12 boxes scored, only ONES open, current 188 -> proj 190.
    val seat0AlreadyPlayed =
      cardWithOpen(
        name = "Seat 0",
        open = setOf(YahtzeeCategory.ONES),
        totalWithoutBonus = 188,
        clinchedBonus = false,
      )
    BotScoreboardAnalyzer.projectTypicalFinish(seat0AlreadyPlayed) shouldBe 190

    // Seat 1 (us) has 2 open boxes (SIXES + CHANCE) and upperSubtotal = 48 (bonus projected +27).
    // Raw current score is only 150 (38 behind Seat 0!), yet projected finish is 150 + 17 + 20 + 27
    // = 214.
    val seat1Me =
      PlayerScorecard(
        name = "Me",
        scores =
          mapOf(
            YahtzeeCategory.ONES to 3,
            YahtzeeCategory.TWOS to 6,
            YahtzeeCategory.THREES to 9,
            YahtzeeCategory.FOURS to 12,
            YahtzeeCategory.FIVES to 18, // upperSubtotal = 48
            YahtzeeCategory.THREE_OF_A_KIND to 20,
            YahtzeeCategory.FOUR_OF_A_KIND to 22,
            YahtzeeCategory.FULL_HOUSE to 25,
            YahtzeeCategory.SMALL_STRAIGHT to 30,
            YahtzeeCategory.LARGE_STRAIGHT to 5,
            YahtzeeCategory.YAHTZEE to 0, // grandTotal = 150
          ),
        type = PlayerType.Bot(BotIntelligence.INTERMEDIATE),
      )
    BotScoreboardAnalyzer.projectTypicalFinish(seat1Me) shouldBe 214

    // Against Seat 0 alone, we do NOT panic despite trailing 150 vs 188 in raw current score.
    val twoPlayerAssessment =
      BotScoreboardAnalyzer.analyze(
        gameState(players = listOf(seat0AlreadyPlayed, seat1Me), currentPlayerIndex = 1),
        balanced,
      )
    twoPlayerAssessment.mode shouldBe ScoreboardMode.NEUTRAL
    twoPlayerAssessment.closestChallengerProjected shouldBe 190

    // Add Seat 2 who has NOT played Round 12 yet: raw 170 (lower than Seat 0's 188!), but has
    // FULL_HOUSE + CHANCE left -> projects 170 + 16 + 20 = 206, threatening our 214!
    val seat2Unplayed =
      cardWithOpen(
        name = "Seat 2",
        open = setOf(YahtzeeCategory.FULL_HOUSE, YahtzeeCategory.CHANCE),
        totalWithoutBonus = 170,
        clinchedBonus = false,
      )
    BotScoreboardAnalyzer.projectTypicalFinish(seat2Unplayed) shouldBe 206

    val threePlayerAssessment =
      BotScoreboardAnalyzer.analyze(
        gameState(
          players = listOf(seat0AlreadyPlayed, seat1Me, seat2Unplayed),
          currentPlayerIndex = 1,
        ),
        balanced,
      )
    threePlayerAssessment.mode shouldBe ScoreboardMode.PROTECT_LEAD
    threePlayerAssessment.closestChallengerProjected shouldBe 206
  }

  @Test
  fun temperamentSensitivityShiftsComebackAndProtectLeadThresholds() {
    val myOpen =
      setOf(YahtzeeCategory.THREE_OF_A_KIND, YahtzeeCategory.FULL_HOUSE, YahtzeeCategory.CHANCE)
    // typ = 18 + 16 + 20 = 54 -> myProjectedFinish = 136 + 54 = 190.
    val myCard =
      cardWithOpen(name = "Me", open = myOpen, totalWithoutBonus = 136, clinchedBonus = false)
    BotScoreboardAnalyzer.projectTypicalFinish(myCard) shouldBe 190

    // Deficit of 4 (194 vs 190): Aggressive (threshold 3) swings; Balanced (6) & Conservative (8)
    // stay neutral.
    val aheadBy4 = completedCard("Leader4", grandTotal = 194)
    val stateTrailing4 = gameState(players = listOf(myCard, aheadBy4), currentPlayerIndex = 0)
    BotScoreboardAnalyzer.analyze(stateTrailing4, aggressive).mode shouldBe
      ScoreboardMode.COMEBACK_SWING
    BotScoreboardAnalyzer.analyze(stateTrailing4, balanced).mode shouldBe ScoreboardMode.NEUTRAL
    BotScoreboardAnalyzer.analyze(stateTrailing4, conservative).mode shouldBe ScoreboardMode.NEUTRAL

    // Deficit of 7 (197 vs 190): Aggressive, Balanced, Bonus-Minded swing; Conservative (8) stays
    // neutral.
    val aheadBy7 = completedCard("Leader7", grandTotal = 197)
    val stateTrailing7 = gameState(players = listOf(myCard, aheadBy7), currentPlayerIndex = 0)
    BotScoreboardAnalyzer.analyze(stateTrailing7, aggressive).mode shouldBe
      ScoreboardMode.COMEBACK_SWING
    BotScoreboardAnalyzer.analyze(stateTrailing7, balanced).mode shouldBe
      ScoreboardMode.COMEBACK_SWING
    BotScoreboardAnalyzer.analyze(stateTrailing7, bonusMinded).mode shouldBe
      ScoreboardMode.COMEBACK_SWING
    BotScoreboardAnalyzer.analyze(stateTrailing7, conservative).mode shouldBe ScoreboardMode.NEUTRAL

    // Lead of 13 over live challenger (190 vs 177): Balanced (15) & Conservative (20) protect;
    // Aggressive (11) stays neutral.
    val behindBy13 =
      cardWithOpen(
        name = "Behind13",
        open = setOf(YahtzeeCategory.FULL_HOUSE, YahtzeeCategory.CHANCE), // typ 36
        totalWithoutBonus = 141, // proj 177, ceil 192 >= 136
        clinchedBonus = false,
      )
    val stateLeading13 = gameState(players = listOf(myCard, behindBy13), currentPlayerIndex = 0)
    BotScoreboardAnalyzer.analyze(stateLeading13, aggressive).mode shouldBe ScoreboardMode.NEUTRAL
    BotScoreboardAnalyzer.analyze(stateLeading13, balanced).mode shouldBe
      ScoreboardMode.PROTECT_LEAD
    BotScoreboardAnalyzer.analyze(stateLeading13, conservative).mode shouldBe
      ScoreboardMode.PROTECT_LEAD

    // Lead of 18 (190 vs 172): only Conservative (20) protects; Balanced/BonusMinded/Aggressive
    // stay neutral.
    val behindBy18 =
      cardWithOpen(
        name = "Behind18",
        open = setOf(YahtzeeCategory.FULL_HOUSE, YahtzeeCategory.CHANCE),
        totalWithoutBonus = 136, // proj 172, ceil 187 >= 136
        clinchedBonus = false,
      )
    val stateLeading18 = gameState(players = listOf(myCard, behindBy18), currentPlayerIndex = 0)
    BotScoreboardAnalyzer.analyze(stateLeading18, conservative).mode shouldBe
      ScoreboardMode.PROTECT_LEAD
    BotScoreboardAnalyzer.analyze(stateLeading18, balanced).mode shouldBe ScoreboardMode.NEUTRAL
    BotScoreboardAnalyzer.analyze(stateLeading18, bonusMinded).mode shouldBe ScoreboardMode.NEUTRAL
    BotScoreboardAnalyzer.analyze(stateLeading18, aggressive).mode shouldBe ScoreboardMode.NEUTRAL
  }

  @Test
  fun tiedOpponentsAheadUseStandardCompetitionRanking() {
    val myCard =
      cardWithOpen(
        name = "Me",
        open = setOf(YahtzeeCategory.LARGE_STRAIGHT, YahtzeeCategory.CHANCE),
        totalWithoutBonus = 146, // typ 34 -> proj 180, hot 66 -> ceil 212
        clinchedBonus = false,
      )
    val p1 = completedCard("P1", grandTotal = 240)
    val p2a = completedCard("P2A", grandTotal = 200)
    val p2b = completedCard("P2B", grandTotal = 200)

    val assessment =
      BotScoreboardAnalyzer.analyze(
        gameState(players = listOf(p1, p2a, p2b, myCard), currentPlayerIndex = 3),
        balanced,
      )
    assessment.mode shouldBe ScoreboardMode.COMEBACK_SWING
    assessment.targetRank shouldBe 2
    assessment.targetProjectedScore shouldBe 200
  }

  @Test
  fun projectionInvariantsHoldAcrossBonusStatesAndMultiTurnDamping() {
    // 1. Clinched Upper Bonus must NOT be double-counted in typical finish or upside ceiling.
    val clinchedCard =
      PlayerScorecard(
        name = "Clinched",
        scores =
          mapOf(
            YahtzeeCategory.ONES to 3,
            YahtzeeCategory.TWOS to 6,
            YahtzeeCategory.THREES to 9,
            YahtzeeCategory.FOURS to 12,
            YahtzeeCategory.FIVES to 15,
            YahtzeeCategory.SIXES to 18, // upper = 63 (+35 bonus -> grandTotal = 98)
            YahtzeeCategory.THREE_OF_A_KIND to 20,
            YahtzeeCategory.FOUR_OF_A_KIND to 20,
            YahtzeeCategory.FULL_HOUSE to 25,
            YahtzeeCategory.SMALL_STRAIGHT to 30,
            YahtzeeCategory.LARGE_STRAIGHT to 0,
            YahtzeeCategory.YAHTZEE to 0, // grandTotal = 193, CHANCE open
          ),
      )
    clinchedCard.grandTotal shouldBe 193
    BotScoreboardAnalyzer.projectTypicalFinish(clinchedCard) shouldBe 213 // 193 + 20
    BotScoreboardAnalyzer.projectUpsideCeiling(clinchedCard) shouldBe 223 // 193 + 30

    // 2. Smooth monotonic Upper Bonus projection as subtotal approaches 63 with only Sixes open.
    var previousProjected = Int.MIN_VALUE
    for (upperSubtotal in 35..63) {
      val card =
        PlayerScorecard(
          name = "Ramp",
          scores =
            mapOf(
              YahtzeeCategory.ONES to 0,
              YahtzeeCategory.TWOS to 0,
              YahtzeeCategory.THREES to 0,
              YahtzeeCategory.FOURS to 0,
              YahtzeeCategory.FIVES to upperSubtotal,
              YahtzeeCategory.THREE_OF_A_KIND to 10,
              YahtzeeCategory.FOUR_OF_A_KIND to 10,
              YahtzeeCategory.FULL_HOUSE to 25,
              YahtzeeCategory.SMALL_STRAIGHT to 30,
              YahtzeeCategory.LARGE_STRAIGHT to 0,
              YahtzeeCategory.YAHTZEE to 0,
              YahtzeeCategory.CHANCE to 15,
            ),
        )
      val typical = BotScoreboardAnalyzer.projectTypicalFinish(card)
      val ceiling = BotScoreboardAnalyzer.projectUpsideCeiling(card)
      typical shouldBeGreaterThanOrEqualTo previousProjected
      typical shouldBeGreaterThanOrEqualTo card.grandTotal
      ceiling shouldBeGreaterThanOrEqualTo typical
      previousProjected = typical
    }

    // 3. Multi-turn damping caps simultaneous miracles across 4 longshot boxes.
    val fourLongshotsCard =
      cardWithOpen(
        name = "Longshots",
        open =
          setOf(
            YahtzeeCategory.YAHTZEE, // typ 5, hot 50
            YahtzeeCategory.LARGE_STRAIGHT, // typ 14, hot 40
            YahtzeeCategory.FOUR_OF_A_KIND, // typ 12, hot 26
            YahtzeeCategory.SMALL_STRAIGHT, // typ 21, hot 30
          ),
        totalWithoutBonus = 100,
        clinchedBonus = false,
      )
    val undampedHotTotal = 100 + 50 + 40 + 26 + 30 // 246
    val ceiling = BotScoreboardAnalyzer.projectUpsideCeiling(fourLongshotsCard)
    val typical = BotScoreboardAnalyzer.projectTypicalFinish(fourLongshotsCard)
    ceiling shouldBeLessThan undampedHotTotal
    ceiling shouldBeGreaterThanOrEqualTo typical
  }

  @Test
  fun analyzeAcceptsCustomBotScoreboardConfigImplementations() {
    val myOpen = setOf(YahtzeeCategory.FULL_HOUSE, YahtzeeCategory.CHANCE)
    val myCard =
      cardWithOpen(name = "Me", open = myOpen, totalWithoutBonus = 150, clinchedBonus = false)
    val aheadBy4 = completedCard("Leader", grandTotal = 190) // myProjectedFinish = 186
    val state = gameState(players = listOf(myCard, aheadBy4), currentPlayerIndex = 0)

    val customConfig =
      object : BotScoreboardConfig {
        override val lateGameActivationTurns: Int = 2
        override val comebackMarginBias: Int = 3
        override val protectLeadMarginBias: Int = 0
        override val finalTurnTieAttitude: FinalTurnTieAttitude = FinalTurnTieAttitude.PUSH_FOR_WIN
      }

    BotScoreboardAnalyzer.analyze(state, customConfig).mode shouldBe ScoreboardMode.COMEBACK_SWING
  }

  private fun gameState(
    players: List<PlayerScorecard>,
    currentPlayerIndex: Int,
  ): YahtzeeGameState =
    YahtzeeGameState(
      phase = GamePhase.PLAYING,
      players = players,
      currentPlayerIndex = currentPlayerIndex,
      dice = listOf(1, 2, 3, 4, 5),
      rollCount = 1,
    )

  /**
   * Builds a completed scorecard with exact [grandTotal] (with upper section scored below 63 so
   * `grandTotal` equals the sum of category scores directly).
   */
  private fun completedCard(
    name: String,
    grandTotal: Int,
  ): PlayerScorecard {
    val scores =
      YahtzeeCategory.entries.associateWith { category ->
        if (category == YahtzeeCategory.CHANCE) grandTotal else 0
      }
    return PlayerScorecard(
        name = name,
        scores = scores,
        type = PlayerType.Bot(BotIntelligence.INTERMEDIATE),
      )
      .also { require(it.grandTotal == grandTotal) }
  }

  /**
   * Builds a partial scorecard leaving exactly [open] categories unfilled, with closed upper boxes
   * summing to `0` (unless [clinchedBonus] is true) and the remaining closed total placed in one
   * closed lower box so `grandTotal` is exact and predictable.
   */
  private fun cardWithOpen(
    name: String,
    open: Set<YahtzeeCategory>,
    totalWithoutBonus: Int,
    clinchedBonus: Boolean,
  ): PlayerScorecard {
    val closed = YahtzeeCategory.entries.filter { it !in open }
    require(closed.isNotEmpty())
    val scores = LinkedHashMap<YahtzeeCategory, Int>()
    val closedLower = closed.firstOrNull { !it.isUpper }
    val closedUpper = closed.firstOrNull { it.isUpper }

    if (clinchedBonus) {
      requireNotNull(closedUpper) { "Need at least one closed upper box to clinch bonus" }
      for (cat in closed) {
        scores[cat] =
          when (cat) {
            closedUpper -> 63
            closedLower -> totalWithoutBonus - 63
            else -> 0
          }
      }
    } else {
      val holder = closedLower ?: closed.first()
      for (cat in closed) {
        scores[cat] = if (cat == holder) totalWithoutBonus else 0
      }
    }
    return PlayerScorecard(
      name = name,
      scores = scores,
      type = PlayerType.Bot(BotIntelligence.INTERMEDIATE),
    )
  }
}
