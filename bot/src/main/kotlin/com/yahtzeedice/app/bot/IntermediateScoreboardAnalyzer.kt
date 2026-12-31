package com.yahtzeedice.app.bot

import com.yahtzeedice.app.engine.PlayerScorecard
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeGameState
import com.yahtzeedice.app.engine.YahtzeeRules
import kotlin.math.roundToInt

/** Late-game multiplayer risk posture chosen by [IntermediateScoreboardAnalyzer]. */
internal enum class ScoreboardMode {
  /** Solo play, early/mid-game, or stranded with no reachable target above and no live threat. */
  NEUTRAL,

  /** Trailing a realistically reachable higher rank late in the game; lean toward higher upside. */
  COMEBACK_SWING,

  /** Ahead of or tied with a close live challenger late in the game; lock in guaranteed points. */
  PROTECT_LEAD,
}

/**
 * Late-game multiplayer scoreboard snapshot used by Intermediate decision-making.
 *
 * When [mode] is [ScoreboardMode.COMEBACK_SWING], [targetRank], [targetProjectedScore],
 * [pointsNeededToTieTarget], and [pointsNeededToPassTarget] identify the highest realistically
 * reachable rank ahead of the active player.
 */
internal data class ScoreboardAssessment(
  val mode: ScoreboardMode,
  val turnsRemaining: Int,
  val isFinalTurn: Boolean,
  val myCurrentScore: Int,
  val myProjectedFinish: Int,
  val myUpsideCeiling: Int,
  val targetRank: Int?,
  val targetProjectedScore: Int?,
  val pointsNeededToTieTarget: Int?,
  val pointsNeededToPassTarget: Int?,
  val closestChallengerProjected: Int?,
)

/**
 * Pure late-game multiplayer scoreboard analyzer (`LateGame` + `BothWays` + `Realistic`).
 *
 * Projects every opponent's typical finish from their current score, remaining open boxes, and
 * Upper Bonus pace (using exact locked scores for finished players), compares against the active
 * player's realistic upside ceiling, and selects [ScoreboardMode.COMEBACK_SWING],
 * [ScoreboardMode.PROTECT_LEAD], or [ScoreboardMode.NEUTRAL].
 */
internal object IntermediateScoreboardAnalyzer {
  internal const val BASE_COMEBACK_DEFICIT = 6
  internal const val BASE_PROTECT_LEAD_MARGIN = 15

  private const val COMFORTABLE_BONUS_MARGIN = 6
  private const val AT_PACE_BONUS_POINTS = 24
  private const val MIN_REALISTIC_BONUS_POINTS = 6

  private data class OpponentProjection(
    val projectedFinish: Int,
    val upsideCeiling: Int,
  )

  fun analyze(
    state: YahtzeeGameState,
    profile: IntermediateTemperamentProfile =
      IntermediateTemperamentProfile.forTemperament(IntermediateTemperament.BALANCED),
  ): ScoreboardAssessment {
    val myCard =
      requireNotNull(state.currentPlayer) {
        "No active player at index ${state.currentPlayerIndex}"
      }
    val turnsRemaining = YahtzeeCategory.entries.size - myCard.scores.size
    val isFinalTurn = turnsRemaining == 1
    val myCurrentScore = myCard.grandTotal
    val myProjectedFinish = projectTypicalFinish(myCard)
    val myUpsideCeiling = projectUpsideCeiling(myCard)

    if (state.players.size <= 1 || turnsRemaining !in 1..profile.lateGameActivationTurns) {
      return ScoreboardAssessment(
        mode = ScoreboardMode.NEUTRAL,
        turnsRemaining = turnsRemaining,
        isFinalTurn = isFinalTurn,
        myCurrentScore = myCurrentScore,
        myProjectedFinish = myProjectedFinish,
        myUpsideCeiling = myUpsideCeiling,
        targetRank = null,
        targetProjectedScore = null,
        pointsNeededToTieTarget = null,
        pointsNeededToPassTarget = null,
        closestChallengerProjected = null,
      )
    }

    val opponents =
      state.players.indices
        .filter { it != state.currentPlayerIndex }
        .map { idx ->
          val card = state.players[idx]
          OpponentProjection(
            projectedFinish = projectTypicalFinish(card),
            upsideCeiling = projectUpsideCeiling(card),
          )
        }

    // Highest projected finish among opponents currently behind or tied with us.
    val behindOrTied = opponents.filter { it.projectedFinish <= myProjectedFinish }
    val closestChallengerProjected = behindOrTied.maxOfOrNull { it.projectedFinish }

    // Among opponents projected strictly ahead of us whose projected finish is still within our
    // realistic upside ceiling, pick the highest standing (smallest rank number / highest score).
    val reachableAbove =
      opponents
        .filter { it.projectedFinish > myProjectedFinish && it.projectedFinish <= myUpsideCeiling }
        .maxByOrNull { it.projectedFinish }

    val comebackThreshold = (BASE_COMEBACK_DEFICIT - profile.comebackMarginBias).coerceAtLeast(1)
    if (
      reachableAbove != null &&
        (reachableAbove.projectedFinish - myProjectedFinish >= comebackThreshold ||
          (isFinalTurn && reachableAbove.projectedFinish > myCurrentScore))
    ) {
      val targetScore = reachableAbove.projectedFinish
      val targetRank = 1 + opponents.count { it.projectedFinish > targetScore }
      return ScoreboardAssessment(
        mode = ScoreboardMode.COMEBACK_SWING,
        turnsRemaining = turnsRemaining,
        isFinalTurn = isFinalTurn,
        myCurrentScore = myCurrentScore,
        myProjectedFinish = myProjectedFinish,
        myUpsideCeiling = myUpsideCeiling,
        targetRank = targetRank,
        targetProjectedScore = targetScore,
        pointsNeededToTieTarget = (targetScore - myCurrentScore).coerceAtLeast(0),
        pointsNeededToPassTarget = (targetScore - myCurrentScore + 1).coerceAtLeast(0),
        closestChallengerProjected = closestChallengerProjected,
      )
    }

    // Defend our rank only against live challengers who can still tie or pass our current score.
    val protectThreshold =
      (BASE_PROTECT_LEAD_MARGIN + profile.protectLeadMarginBias).coerceAtLeast(0)
    val closestLiveChallenger =
      behindOrTied.filter { it.upsideCeiling >= myCurrentScore }.maxByOrNull { it.projectedFinish }
    if (
      closestLiveChallenger != null &&
        myProjectedFinish - closestLiveChallenger.projectedFinish <= protectThreshold
    ) {
      return ScoreboardAssessment(
        mode = ScoreboardMode.PROTECT_LEAD,
        turnsRemaining = turnsRemaining,
        isFinalTurn = isFinalTurn,
        myCurrentScore = myCurrentScore,
        myProjectedFinish = myProjectedFinish,
        myUpsideCeiling = myUpsideCeiling,
        targetRank = null,
        targetProjectedScore = null,
        pointsNeededToTieTarget = null,
        pointsNeededToPassTarget = null,
        closestChallengerProjected = closestChallengerProjected,
      )
    }

    return ScoreboardAssessment(
      mode = ScoreboardMode.NEUTRAL,
      turnsRemaining = turnsRemaining,
      isFinalTurn = isFinalTurn,
      myCurrentScore = myCurrentScore,
      myProjectedFinish = myProjectedFinish,
      myUpsideCeiling = myUpsideCeiling,
      targetRank = null,
      targetProjectedScore = null,
      pointsNeededToTieTarget = null,
      pointsNeededToPassTarget = null,
      closestChallengerProjected = closestChallengerProjected,
    )
  }

  /**
   * Projects a realistic typical final grand total for [card].
   *
   * Returns exact [PlayerScorecard.grandTotal] when [card] is complete; otherwise adds expected
   * Intermediate-level points for every open category plus a smooth probability-weighted Upper
   * Bonus contribution when the bonus is unclinched and still realistically reachable.
   */
  fun projectTypicalFinish(card: PlayerScorecard): Int {
    if (card.isComplete) return card.grandTotal

    val pace = UpperBonusPace.analyze(card)
    var typicalOpenSum = 0
    var typicalOpenUpperSum = 0
    for (category in YahtzeeCategory.entries) {
      if (card.isOpen(category)) {
        val expected = typicalCategoryPoints(category)
        typicalOpenSum += expected
        if (category.isUpper) {
          typicalOpenUpperSum += expected
        }
      }
    }

    val projectedBonus =
      projectedUpperBonusContribution(
        currentUpperSubtotal = card.upperSubtotal,
        pace = pace,
        typicalOpenUpperSum = typicalOpenUpperSum,
      )
    return card.grandTotal + typicalOpenSum + projectedBonus
  }

  /**
   * Projects a realistic strong-finish ceiling for [card].
   *
   * - Complete card: exact [PlayerScorecard.grandTotal].
   * - Final turn (`1` open box): exact maximum score achievable from that single open category,
   *   plus `+35` if that score would clinch the Upper Bonus.
   * - Multiple turns left (`2+` open boxes): strong hot-dice ceiling per open box (with upside
   *   above typical damped across 3+ remaining turns so the bot does not assume simultaneous
   *   miracles on consecutive turns), plus `+35` if the Upper Bonus is still mathematically
   *   reachable.
   */
  fun projectUpsideCeiling(card: PlayerScorecard): Int {
    if (card.isComplete) return card.grandTotal

    val openCategories = card.openCategories
    val pace = UpperBonusPace.analyze(card)
    if (openCategories.size == 1) {
      val lastCategory = openCategories.single()
      val maxPoints = exactMaxCategoryPoints(lastCategory)
      val clinchBonus =
        if (pace.wouldClinch(lastCategory, maxPoints)) YahtzeeRules.UPPER_BONUS_POINTS else 0
      return card.grandTotal + maxPoints + clinchBonus
    }

    val typicalOpenSum = openCategories.sumOf(::typicalCategoryPoints)
    val hotOpenSum = openCategories.sumOf(::hotCategoryPoints)
    val dampedBoxUpside =
      ((hotOpenSum - typicalOpenSum) * multiTurnUpsideDamping(openCategories.size)).roundToInt()
    val bonusCeiling =
      if (!pace.isClinched && pace.isMathematicallyReachable) {
        YahtzeeRules.UPPER_BONUS_POINTS
      } else {
        0
      }
    return card.grandTotal + typicalOpenSum + dampedBoxUpside + bonusCeiling
  }

  private fun projectedUpperBonusContribution(
    currentUpperSubtotal: Int,
    pace: UpperBonusPace,
    typicalOpenUpperSum: Int,
  ): Int {
    if (pace.isClinched || !pace.isRealisticallyReachable) return 0

    val projectedUpper = currentUpperSubtotal + typicalOpenUpperSum
    val margin = projectedUpper - YahtzeeRules.UPPER_BONUS_THRESHOLD
    if (margin >= COMFORTABLE_BONUS_MARGIN) {
      return YahtzeeRules.UPPER_BONUS_POINTS
    }
    if (margin >= 0) {
      return AT_PACE_BONUS_POINTS +
        (margin * (YahtzeeRules.UPPER_BONUS_POINTS - AT_PACE_BONUS_POINTS)) /
          COMFORTABLE_BONUS_MARGIN
    }

    val realisticUpper = currentUpperSubtotal + pace.realisticRemainingUpperPoints
    val span = (realisticUpper - projectedUpper).coerceAtLeast(1)
    val deficit = YahtzeeRules.UPPER_BONUS_THRESHOLD - projectedUpper
    val remaining = (span - deficit).coerceIn(0, span)
    return MIN_REALISTIC_BONUS_POINTS +
      (remaining * (AT_PACE_BONUS_POINTS - MIN_REALISTIC_BONUS_POINTS)) / span
  }

  private fun multiTurnUpsideDamping(turnsRemaining: Int): Double =
    when (turnsRemaining) {
      2 -> 1.0
      3 -> 0.85
      4 -> 0.75
      else -> 0.65
    }

  private fun typicalCategoryPoints(category: YahtzeeCategory): Int =
    when (category) {
      YahtzeeCategory.ONES -> 2
      YahtzeeCategory.TWOS -> 5
      YahtzeeCategory.THREES -> 8
      YahtzeeCategory.FOURS -> 11
      YahtzeeCategory.FIVES -> 14
      YahtzeeCategory.SIXES -> 17
      YahtzeeCategory.THREE_OF_A_KIND -> 18
      YahtzeeCategory.FOUR_OF_A_KIND -> 12
      YahtzeeCategory.FULL_HOUSE -> 16
      YahtzeeCategory.SMALL_STRAIGHT -> 21
      YahtzeeCategory.LARGE_STRAIGHT -> 14
      YahtzeeCategory.YAHTZEE -> 5
      YahtzeeCategory.CHANCE -> 20
    }

  private fun hotCategoryPoints(category: YahtzeeCategory): Int =
    when (category) {
      YahtzeeCategory.ONES -> 4
      YahtzeeCategory.TWOS -> 8
      YahtzeeCategory.THREES -> 12
      YahtzeeCategory.FOURS -> 16
      YahtzeeCategory.FIVES -> 20
      YahtzeeCategory.SIXES -> 24
      YahtzeeCategory.THREE_OF_A_KIND -> 25
      YahtzeeCategory.FOUR_OF_A_KIND -> 26
      YahtzeeCategory.FULL_HOUSE -> YahtzeeRules.FULL_HOUSE_POINTS
      YahtzeeCategory.SMALL_STRAIGHT -> YahtzeeRules.SMALL_STRAIGHT_POINTS
      YahtzeeCategory.LARGE_STRAIGHT -> YahtzeeRules.LARGE_STRAIGHT_POINTS
      YahtzeeCategory.YAHTZEE -> YahtzeeRules.YAHTZEE_POINTS
      YahtzeeCategory.CHANCE -> 26
    }

  private fun exactMaxCategoryPoints(category: YahtzeeCategory): Int =
    when (category) {
      YahtzeeCategory.ONES -> 5
      YahtzeeCategory.TWOS -> 10
      YahtzeeCategory.THREES -> 15
      YahtzeeCategory.FOURS -> 20
      YahtzeeCategory.FIVES -> 25
      YahtzeeCategory.SIXES -> 30
      YahtzeeCategory.THREE_OF_A_KIND -> 30
      YahtzeeCategory.FOUR_OF_A_KIND -> 30
      YahtzeeCategory.FULL_HOUSE -> YahtzeeRules.FULL_HOUSE_POINTS
      YahtzeeCategory.SMALL_STRAIGHT -> YahtzeeRules.SMALL_STRAIGHT_POINTS
      YahtzeeCategory.LARGE_STRAIGHT -> YahtzeeRules.LARGE_STRAIGHT_POINTS
      YahtzeeCategory.YAHTZEE -> YahtzeeRules.YAHTZEE_POINTS
      YahtzeeCategory.CHANCE -> 30
    }
}
