package com.yahtzeedice.app.bot

import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeRules
import kotlin.random.Random

/** Semantic reason attached to an Intermediate score choice before `HandPriority` annotation. */
internal enum class IntermediateScoreReason {
  STANDARD,
  SMART_DUMP,
  PROTECT_LEAD,
}

/** Category selection result produced by [IntermediateScoringPolicy]. */
internal data class IntermediateScoreChoice(
  val category: YahtzeeCategory,
  val reason: IntermediateScoreReason = IntermediateScoreReason.STANDARD,
)

/**
 * Early-stop and Roll 3 category-selection policy for [IntermediateBotStrategy].
 *
 * Implements `Roll2GoodEnoughStops`, `GreedyRoll3` raw-point scoring with `ChaseLowerOverUpper`,
 * `RelaxChanceFloor` `SafetyNet` protection through Round 7, `SimplerScratchOrder` smart zero
 * ordering, `LateGame` `BothWays` defensive/comeback adjustments, and `TemperamentBased` final-turn
 * exact-tie handling.
 */
internal class IntermediateScoringPolicy(
  private val profile: IntermediateTemperamentProfile,
) {
  /**
   * Returns an [IntermediateScoreChoice] to commit immediately on Rolls 1 and 2, or `null` to
   * continue rolling.
   */
  fun earlyStop(
    context: BotTurnContext,
    pace: UpperBonusPace,
    scoreboard: ScoreboardAssessment,
    allOpponentsComplete: Boolean,
    random: Random,
  ): IntermediateScoreChoice? {
    val open = context.openCategories
    val scores = context.eligibleScores

    // 1. Always lock in an open Yahtzee (50).
    if (
      YahtzeeCategory.YAHTZEE in open &&
        scores[YahtzeeCategory.YAHTZEE] == YahtzeeRules.YAHTZEE_POINTS
    ) {
      return IntermediateScoreChoice(YahtzeeCategory.YAHTZEE)
    }

    // 2. Always lock in an open Large Straight (40).
    if (
      YahtzeeCategory.LARGE_STRAIGHT in open &&
        scores[YahtzeeCategory.LARGE_STRAIGHT] == YahtzeeRules.LARGE_STRAIGHT_POINTS
    ) {
      return IntermediateScoreChoice(YahtzeeCategory.LARGE_STRAIGHT)
    }

    // 3. Final-turn exact-tie / pass / unimprovable handling when only 1 category remains.
    if (scoreboard.isFinalTurn) {
      finalTurnEarlyStop(context, pace, scoreboard, allOpponentsComplete)?.let {
        return it
      }
    }

    // 4. Made Full House (25): never broken in normal or defensive play (`BreakFullHouse` is
    //    deferred to Advanced). In COMEBACK_SWING, only refuse to settle if Full House alone
    //    cannot reach the target and Yahtzee is the only other open box capable of winning outright
    //    from the current triple.
    if (
      YahtzeeCategory.FULL_HOUSE in open &&
        scores[YahtzeeCategory.FULL_HOUSE] == YahtzeeRules.FULL_HOUSE_POINTS
    ) {
      if (!shouldRefuseFullHouseForComeback(open, scoreboard)) {
        return IntermediateScoreChoice(YahtzeeCategory.FULL_HOUSE)
      }
    }

    // 5. Made Small Straight (30).
    if (
      YahtzeeCategory.SMALL_STRAIGHT in open &&
        scores[YahtzeeCategory.SMALL_STRAIGHT] == YahtzeeRules.SMALL_STRAIGHT_POINTS
    ) {
      if (YahtzeeCategory.LARGE_STRAIGHT !in open) {
        return IntermediateScoreChoice(YahtzeeCategory.SMALL_STRAIGHT)
      }
      if (scoreboard.mode == ScoreboardMode.PROTECT_LEAD) {
        return IntermediateScoreChoice(
          category = YahtzeeCategory.SMALL_STRAIGHT,
          reason = IntermediateScoreReason.PROTECT_LEAD,
        )
      }
    }

    // 6. Five of a kind when Yahtzee is already filled.
    if (context.faceCounts.size == 1) {
      fiveOfAKindEarlyStop(context, pace, scoreboard, random)?.let {
        return it
      }
    }

    // 7. Late-game PROTECT_LEAD defensive early stops on guaranteed high-floor scores.
    if (scoreboard.mode == ScoreboardMode.PROTECT_LEAD) {
      protectLeadEarlyStop(context, pace, scoreboard)?.let {
        return it
      }
    }

    // 8. Roll 2 "good enough" stops (never sacrificing a live Yahtzee 4-of-a-kind chase or a
    //    Large Straight upgrade, and skipped during COMEBACK_SWING).
    if (context.rollCount == 2 && scoreboard.mode != ScoreboardMode.COMEBACK_SWING) {
      roll2GoodEnoughStop(context, pace, scoreboard, random)?.let {
        return it
      }
    }

    // 9. If only Chance is open and all 5 dice are 5s/6s (sum >= 25), lock in Chance so we never
    //    build an invalid all-5-held mask.
    if (open.size == 1 && YahtzeeCategory.CHANCE in open && context.dice.all { it >= 5 }) {
      return IntermediateScoreChoice(
        category = YahtzeeCategory.CHANCE,
        reason =
          if (scoreboard.mode == ScoreboardMode.PROTECT_LEAD) {
            IntermediateScoreReason.PROTECT_LEAD
          } else {
            IntermediateScoreReason.STANDARD
          },
      )
    }

    return null
  }

  /**
   * Selects the best open category on Roll 3 using Upper Bonus pace, `Chance` safety-net
   * discipline, `SmartDumps` opportunity cost, and `LateGame` scoreboard posture.
   */
  fun chooseCategory(
    context: BotTurnContext,
    pace: UpperBonusPace,
    scoreboard: ScoreboardAssessment,
    random: Random,
  ): IntermediateScoreChoice {
    val scores = context.eligibleScores
    if (scores.size == 1) {
      val only = scores.keys.single()
      val pts = scores.getValue(only)
      val reason =
        if (scoreboard.mode == ScoreboardMode.PROTECT_LEAD && pts > 0) {
          IntermediateScoreReason.PROTECT_LEAD
        } else {
          IntermediateScoreReason.STANDARD
        }
      return IntermediateScoreChoice(only, reason)
    }

    val maxRawPoints = scores.values.max()
    val utilities =
      scores.entries.associate { (category, points) ->
        category to scoreUtility(category, points, context, pace, scoreboard, maxRawPoints)
      }

    val bestUtility = utilities.values.max()
    val hasClinchWinner =
      utilities.entries.any { (cat, utility) ->
        bestUtility - utility <= TIE_EPSILON && pace.wouldClinch(cat, scores.getValue(cat))
      }
    val selectionBand =
      if (
        !hasClinchWinner &&
          scoreboard.mode == ScoreboardMode.NEUTRAL &&
          bestUtility > 0f &&
          maxRawPoints > 0
      ) {
        NEAR_TIE_BAND
      } else {
        TIE_EPSILON
      }
    val topCandidates =
      utilities.entries
        .filter { (_, utility) -> bestUtility - utility <= selectionBand }
        .map { it.key }
    val chosen =
      if (topCandidates.size == 1) {
        topCandidates.single()
      } else {
        breakUtilityTie(topCandidates, scores, pace, random)
      }

    val chosenPoints = scores.getValue(chosen)
    val reason = classifyScoreReason(chosen, chosenPoints, maxRawPoints, scoreboard)
    return IntermediateScoreChoice(category = chosen, reason = reason)
  }

  private fun finalTurnEarlyStop(
    context: BotTurnContext,
    pace: UpperBonusPace,
    scoreboard: ScoreboardAssessment,
    allOpponentsComplete: Boolean,
  ): IntermediateScoreChoice? {
    val lastCategory = context.openCategories.single()
    val points = context.eligibleScores.getValue(lastCategory)
    val bonusDelta =
      if (pace.wouldClinch(lastCategory, points)) YahtzeeRules.UPPER_BONUS_POINTS else 0
    val immediateGain = points + bonusDelta

    // Always stop when the single remaining category is already at its maximum possible score.
    val maxPoints = maxPossibleCategoryPoints(lastCategory)
    if (points >= maxPoints) {
      val reason =
        if (scoreboard.mode == ScoreboardMode.PROTECT_LEAD && points > 0) {
          IntermediateScoreReason.PROTECT_LEAD
        } else {
          IntermediateScoreReason.STANDARD
        }
      return IntermediateScoreChoice(lastCategory, reason)
    }

    // Multiplayer exact-tie / outright-pass evaluation on the final turn.
    val targetNeededToTie =
      when (scoreboard.mode) {
        ScoreboardMode.COMEBACK_SWING -> scoreboard.pointsNeededToTieTarget
        ScoreboardMode.PROTECT_LEAD ->
          if (allOpponentsComplete) {
            scoreboard.closestChallengerProjected?.let {
              (it - scoreboard.myCurrentScore).coerceAtLeast(0)
            }
          } else {
            null
          }
        ScoreboardMode.NEUTRAL -> null
      }

    if (targetNeededToTie != null) {
      val targetNeededToPass = targetNeededToTie + 1
      // Already beats the target rank (or finished challenger) outright on the final turn: lock
      // it in!
      if (immediateGain >= targetNeededToPass && points > 0) {
        return IntermediateScoreChoice(
          category = lastCategory,
          reason = IntermediateScoreReason.PROTECT_LEAD,
        )
      }

      // Exact tie on the final turn: consult temperament's FinalTurnTieAttitude.
      if (immediateGain == targetNeededToTie && immediateGain > 0) {
        return when (profile.finalTurnTieAttitude) {
          FinalTurnTieAttitude.LOCK_TIE ->
            IntermediateScoreChoice(
              category = lastCategory,
              reason = IntermediateScoreReason.PROTECT_LEAD,
            )
          FinalTurnTieAttitude.PUSH_FOR_WIN -> null
          FinalTurnTieAttitude.HIGH_ODDS_UPGRADE_ONLY ->
            if (hasSafeOrHighOddsFinalTurnUpgrade(context, lastCategory, pace, targetNeededToTie)) {
              null
            } else {
              IntermediateScoreChoice(
                category = lastCategory,
                reason = IntermediateScoreReason.PROTECT_LEAD,
              )
            }
        }
      }
    }

    return null
  }

  private fun hasSafeOrHighOddsFinalTurnUpgrade(
    context: BotTurnContext,
    category: YahtzeeCategory,
    pace: UpperBonusPace,
    neededToTie: Int,
  ): Boolean {
    // 1. Holding a made Small Straight with Large Straight open (for completeness if called with
    //    both open).
    if (
      YahtzeeCategory.LARGE_STRAIGHT in context.openCategories &&
        YahtzeeCategory.SMALL_STRAIGHT in context.openCategories &&
        context.eligibleScores[YahtzeeCategory.SMALL_STRAIGHT] == YahtzeeRules.SMALL_STRAIGHT_POINTS
    ) {
      return true
    }

    // 2. Open Upper category where 4-of-a-kind is already held: rerolling the 5th die cannot lose
    //    the tie and upgrades on the matching face.
    if (category.isUpper) {
      val face = requireNotNull(category.faceValue)
      val count = context.faceCounts[face] ?: 0
      if (count == 4) {
        val floorPoints = count * face
        val floorGain =
          floorPoints +
            if (pace.wouldClinch(category, floorPoints)) YahtzeeRules.UPPER_BONUS_POINTS else 0
        if (floorGain >= neededToTie) return true
      }
    }

    // 3. Open Four of a Kind / Three of a Kind / Chance with a 4-of-a-kind whose unheld kicker is
    //    a 1: rerolling the 1 cannot decrease the score and wins outright on 5/6 faces!
    if (
      category == YahtzeeCategory.FOUR_OF_A_KIND ||
        category == YahtzeeCategory.THREE_OF_A_KIND ||
        category == YahtzeeCategory.CHANCE
    ) {
      val quadFace = context.faceCounts.entries.firstOrNull { it.value == 4 }?.key
      if (quadFace != null && 1 in context.dice && quadFace != 1) {
        return true
      }
    }

    return false
  }

  private fun shouldRefuseFullHouseForComeback(
    open: Set<YahtzeeCategory>,
    scoreboard: ScoreboardAssessment,
  ): Boolean {
    if (scoreboard.mode != ScoreboardMode.COMEBACK_SWING) return false
    val needed = scoreboard.pointsNeededToTieTarget ?: return false
    // Only break a made Full House when Full House + Yahtzee are the final two boxes and hitting
    // Yahtzee (50) is mandatory while 25 < needed <= 50 (rerolling now gives two extra shots at
    // Yahtzee while still preserving next turn's full Yahtzee attempt if missed).
    return open.size == 2 &&
      YahtzeeCategory.YAHTZEE in open &&
      needed in (YahtzeeRules.FULL_HOUSE_POINTS + 1)..YahtzeeRules.YAHTZEE_POINTS
  }

  private fun fiveOfAKindEarlyStop(
    context: BotTurnContext,
    pace: UpperBonusPace,
    scoreboard: ScoreboardAssessment,
    random: Random,
  ): IntermediateScoreChoice? {
    val face = context.faceCounts.keys.single()
    val open = context.openCategories
    val matchingUpper = YahtzeeCategory.forFace(face)

    // High five-of-a-kind (4s/5s/6s) with matching upper open, or any upper box that clinches +35.
    if (
      matchingUpper in open &&
        (face >= 4 ||
          pace.wouldClinch(matchingUpper, YahtzeeRules.DICE_COUNT * face) ||
          (YahtzeeCategory.FULL_HOUSE !in open &&
            YahtzeeCategory.FOUR_OF_A_KIND !in open &&
            YahtzeeCategory.THREE_OF_A_KIND !in open))
    ) {
      return chooseCategory(context, pace, scoreboard, random)
    }

    // Five 6s (30) when 4oK, 3oK, or Chance is open is completely unimprovable.
    if (
      face == 6 &&
        (YahtzeeCategory.FOUR_OF_A_KIND in open ||
          YahtzeeCategory.THREE_OF_A_KIND in open ||
          YahtzeeCategory.CHANCE in open)
    ) {
      return chooseCategory(context, pace, scoreboard, random)
    }

    return null
  }

  private fun roll2GoodEnoughStop(
    context: BotTurnContext,
    pace: UpperBonusPace,
    scoreboard: ScoreboardAssessment,
    random: Random,
  ): IntermediateScoreChoice? {
    val open = context.openCategories
    val scores = context.eligibleScores
    val hasLiveYahtzeeQuad =
      YahtzeeCategory.YAHTZEE in open && context.faceCounts.values.any { it >= 4 }
    if (hasLiveYahtzeeQuad) return null

    // Solid Four of a Kind (>= 20) when Yahtzee is closed.
    val fourKind = scores[YahtzeeCategory.FOUR_OF_A_KIND] ?: 0
    if (fourKind >= ROLL2_GOOD_ENOUGH_KIND_MIN_POINTS) {
      return chooseCategory(context, pace, scoreboard, random)
    }

    // Solid Three of a Kind (>= 20) when Full House is closed (not giving up an obvious FH chase).
    val threeKind = scores[YahtzeeCategory.THREE_OF_A_KIND] ?: 0
    if (threeKind >= ROLL2_GOOD_ENOUGH_KIND_MIN_POINTS && YahtzeeCategory.FULL_HOUSE !in open) {
      return chooseCategory(context, pace, scoreboard, random)
    }

    // Already at 3x+ par in an open high Upper box (4s/5s/6s).
    for (face in 6 downTo 4) {
      val cat = YahtzeeCategory.forFace(face)
      val pts = scores[cat] ?: continue
      if (pts >= PAR_DICE_COUNT * face) {
        return chooseCategory(context, pace, scoreboard, random)
      }
    }

    return null
  }

  private fun protectLeadEarlyStop(
    context: BotTurnContext,
    pace: UpperBonusPace,
    scoreboard: ScoreboardAssessment,
  ): IntermediateScoreChoice? {
    val open = context.openCategories
    val scores = context.eligibleScores
    val yahtzeeClosed = YahtzeeCategory.YAHTZEE !in open

    // Clinching Upper Bonus on 4-of-a-kind when Yahtzee is already closed.
    if (yahtzeeClosed) {
      for (face in 6 downTo 4) {
        val cat = YahtzeeCategory.forFace(face)
        val pts = scores[cat] ?: continue
        if (pts >= 4 * face && pace.wouldClinch(cat, pts)) {
          return IntermediateScoreChoice(cat, IntermediateScoreReason.PROTECT_LEAD)
        }
      }
    }

    // Strong Four of a Kind (>= 22) when Yahtzee is closed (no free Yahtzee shot lost).
    val fourKind = scores[YahtzeeCategory.FOUR_OF_A_KIND] ?: 0
    if (fourKind >= 22 && yahtzeeClosed) {
      val matchingUpperOpen =
        context.faceCounts.entries
          .firstOrNull { it.value >= 4 }
          ?.key
          ?.let { face ->
            pace.isRealisticallyReachable &&
              !pace.isClinched &&
              face >= 4 &&
              YahtzeeCategory.forFace(face) in open
          } ?: false
      if (!matchingUpperOpen) {
        return IntermediateScoreChoice(
          category = YahtzeeCategory.FOUR_OF_A_KIND,
          reason = IntermediateScoreReason.PROTECT_LEAD,
        )
      }
    }

    // Strong Three of a Kind (>= 25) with high kickers when Full House/Four of a Kind/Yahtzee
    // don't offer a better safe upgrade.
    val threeKind = scores[YahtzeeCategory.THREE_OF_A_KIND] ?: 0
    if (
      threeKind >= 25 && YahtzeeCategory.FOUR_OF_A_KIND !in open && YahtzeeCategory.YAHTZEE !in open
    ) {
      val tripleFace = context.faceCounts.entries.firstOrNull { it.value >= 3 }?.key
      val preferUpper =
        tripleFace != null &&
          tripleFace >= 5 &&
          pace.isRealisticallyReachable &&
          !pace.isClinched &&
          YahtzeeCategory.forFace(tripleFace) in open
      if (!preferUpper) {
        return IntermediateScoreChoice(
          category = YahtzeeCategory.THREE_OF_A_KIND,
          reason = IntermediateScoreReason.PROTECT_LEAD,
        )
      }
    }

    // Safe high Chance in PROTECT_LEAD when no big made pattern is being chased.
    val chanceScore = scores[YahtzeeCategory.CHANCE] ?: 0
    val safeChanceThreshold = if (profile.protectLeadMarginBias > 0) 21 else 23
    val hasStrongAlternativeChase =
      context.faceCounts.values.any { it >= 4 } && YahtzeeCategory.YAHTZEE in open
    if (
      chanceScore >= safeChanceThreshold &&
        !hasStrongAlternativeChase &&
        (scoreboard.turnsRemaining <= 2 ||
          (scoreboard.closestChallengerProjected != null &&
            scoreboard.myCurrentScore + chanceScore >= scoreboard.closestChallengerProjected))
    ) {
      return IntermediateScoreChoice(
        category = YahtzeeCategory.CHANCE,
        reason = IntermediateScoreReason.PROTECT_LEAD,
      )
    }

    return null
  }

  private fun scoreUtility(
    category: YahtzeeCategory,
    points: Int,
    context: BotTurnContext,
    pace: UpperBonusPace,
    scoreboard: ScoreboardAssessment,
    maxRawPoints: Int,
  ): Float {
    val turnsRemaining = scoreboard.turnsRemaining
    val bonusAlive = pace.isRealisticallyReachable && !pace.isClinched

    // For zero scratches, preserve smart dump ordering rather than picking randomly.
    if (points == 0) {
      val lateScale = lateReservationScale(turnsRemaining)
      val modeScale =
        if (scoreboard.mode == ScoreboardMode.PROTECT_LEAD) PROTECT_LEAD_RESERVATION_SCALE else 1.0f
      var utility = -dumpCost(category) * lateScale * modeScale
      if (bonusAlive && category.isUpper && wouldKillRealisticBonus(category, 0, pace)) {
        utility -= KILL_UPPER_BONUS_PENALTY * profile.upperBonusWeight
      }
      if (
        scoreboard.mode == ScoreboardMode.COMEBACK_SWING &&
          turnsRemaining >= 2 &&
          scoreboard.pointsNeededToTieTarget != null
      ) {
        val remainingMax = maxRemainingGainWithout(category, context.openCategories, pace)
        if (remainingMax < scoreboard.pointsNeededToTieTarget) {
          utility -= COMEBACK_NEEDED_OUT_PENALTY
        }
      }
      return utility
    }

    // GreedyRoll3 + SimplerScratchOrder + ChaseLowerOverUpper: start directly from immediate raw
    // points, keeping the +35 Upper Bonus clinch, light kill-bonus awareness, and Chance SafetyNet
    // through Round 7.
    var utility = points.toFloat()

    // Immediate +35 Upper Bonus clinch.
    val clinchesBonus = pace.wouldClinch(category, points)
    if (clinchesBonus) {
      utility += YahtzeeRules.UPPER_BONUS_POINTS.toFloat()
    } else if (bonusAlive && category.isUpper) {
      utility += upperBonusPaceAdjustment(category, points, pace)
    }

    // Chance SafetyNet discipline through Round 7 (turnsRemaining > 6).
    if (category == YahtzeeCategory.CHANCE && turnsRemaining > CHANCE_FREE_TURNS_REMAINING) {
      val allOthersZero =
        context.eligibleScores.entries.all { (cat, pts) ->
          cat == YahtzeeCategory.CHANCE || pts == 0
        }
      when {
        points >= profile.chanceVoluntaryThreshold -> {
          // Voluntary spend allowed.
        }
        allOthersZero && points >= CHANCE_BAILOUT_MIN_POINTS -> {
          // Rescue a decent junk roll (15+) when every other open box scores 0.
          utility += CHANCE_BAILOUT_NUDGE
        }
        else -> {
          // Protect Chance against low early/mid-game totals.
          val deficit = (profile.chanceVoluntaryThreshold - points).coerceAtLeast(1)
          utility -= CHANCE_SAFETY_NET_BASE_PENALTY + deficit * CHANCE_SAFETY_NET_PER_POINT_PENALTY
        }
      }
    }

    // Tiny tie-break preference for specificity when raw scores are equal and positive.
    if (points == maxRawPoints) {
      utility += specificityTieBias(category)
    }

    return utility
  }

  private fun upperBonusPaceAdjustment(
    category: YahtzeeCategory,
    points: Int,
    pace: UpperBonusPace,
  ): Float {
    val face = requireNotNull(category.faceValue)
    var adjustment = 0f

    // BONUS_MINDED keeps a mild preference for hitting 3x+ par in 4s/5s/6s.
    if (profile.upperBonusWeight > 1.0f && face >= 4 && points >= PAR_DICE_COUNT * face) {
      adjustment += BONUS_MINDED_UPPER_PAR_NUDGE
    }

    if (wouldKillRealisticBonus(category, points, pace)) {
      adjustment -= KILL_UPPER_BONUS_PENALTY * profile.upperBonusWeight
    }

    return adjustment
  }

  private fun wouldKillRealisticBonus(
    category: YahtzeeCategory,
    points: Int,
    pace: UpperBonusPace,
  ): Boolean {
    val otherOpenUpper = pace.openUpperCategories.filter { it != category }
    val parSum = otherOpenUpper.sumOf { PAR_DICE_COUNT * requireNotNull(it.faceValue) }
    val upsideSum =
      otherOpenUpper.map { requireNotNull(it.faceValue) }.sortedDescending().take(2).sum()
    return pace.currentUpperSubtotal + points + parSum + upsideSum <
      YahtzeeRules.UPPER_BONUS_THRESHOLD
  }

  private fun maxRemainingGainWithout(
    excluded: YahtzeeCategory,
    openCategories: Set<YahtzeeCategory>,
    pace: UpperBonusPace,
  ): Int {
    val remaining = openCategories.filter { it != excluded }
    val boxMax = remaining.sumOf(::maxPossibleCategoryPoints)
    val maxUpperAdded =
      remaining
        .filter { it.isUpper }
        .sumOf { YahtzeeRules.DICE_COUNT * requireNotNull(it.faceValue) }
    val bonus =
      if (
        !pace.isClinched &&
          pace.currentUpperSubtotal + maxUpperAdded >= YahtzeeRules.UPPER_BONUS_THRESHOLD
      ) {
        YahtzeeRules.UPPER_BONUS_POINTS
      } else {
        0
      }
    return boxMax + bonus
  }

  private fun breakUtilityTie(
    candidates: List<YahtzeeCategory>,
    scores: Map<YahtzeeCategory, Int>,
    pace: UpperBonusPace,
    random: Random,
  ): YahtzeeCategory {
    if (pace.isRealisticallyReachable && !pace.isClinched) {
      val upperCandidates = candidates.filter { it.isUpper && scores.getValue(it) > 0 }
      if (upperCandidates.size == 1) return upperCandidates.single()
    }
    return candidates[random.nextInt(candidates.size)]
  }

  private fun classifyScoreReason(
    chosen: YahtzeeCategory,
    chosenPoints: Int,
    maxRawPoints: Int,
    scoreboard: ScoreboardAssessment,
  ): IntermediateScoreReason {
    // 1. Deliberate strategic 0 scratch when positive points were available.
    if (chosenPoints == 0 && maxRawPoints > 0) {
      return IntermediateScoreReason.SMART_DUMP
    }

    // 2. Deliberate cheap low-upper dump passing up a higher raw-point box (such as Sixes = 6 or
    //    mediocre Chance).
    val isCheapLowUpperDump =
      when (chosen) {
        YahtzeeCategory.ONES -> chosenPoints in 1..2
        YahtzeeCategory.TWOS -> chosenPoints in 1..4
        YahtzeeCategory.THREES -> chosenPoints == 3
        else -> false
      }
    if (isCheapLowUpperDump && chosenPoints < maxRawPoints) {
      return IntermediateScoreReason.SMART_DUMP
    }

    // 3. Defensive late-game score when protecting a lead.
    if (
      scoreboard.mode == ScoreboardMode.PROTECT_LEAD &&
        chosenPoints > 0 &&
        (chosenPoints >= 15 || scoreboard.turnsRemaining <= 2)
    ) {
      return IntermediateScoreReason.PROTECT_LEAD
    }

    return IntermediateScoreReason.STANDARD
  }

  private fun lateReservationScale(turnsRemaining: Int): Float =
    when {
      turnsRemaining <= 1 -> 0.0f
      turnsRemaining == 2 -> 0.45f
      turnsRemaining == 3 -> 0.70f
      else -> 1.0f
    }

  private fun dumpCost(category: YahtzeeCategory): Float =
    when (category) {
      YahtzeeCategory.ONES -> 1.0f
      YahtzeeCategory.TWOS -> 2.5f
      YahtzeeCategory.YAHTZEE -> 3.0f
      YahtzeeCategory.THREES -> 4.0f
      YahtzeeCategory.FOUR_OF_A_KIND -> 5.0f
      YahtzeeCategory.LARGE_STRAIGHT -> 5.5f
      YahtzeeCategory.FOURS -> 6.0f
      YahtzeeCategory.FULL_HOUSE -> 7.0f
      YahtzeeCategory.FIVES -> 7.5f
      YahtzeeCategory.THREE_OF_A_KIND -> 8.0f
      YahtzeeCategory.SIXES -> 9.0f
      YahtzeeCategory.SMALL_STRAIGHT -> 9.5f
      YahtzeeCategory.CHANCE -> 10.0f
    }

  private fun specificityTieBias(category: YahtzeeCategory): Float =
    when (category) {
      YahtzeeCategory.YAHTZEE -> 0.09f
      YahtzeeCategory.LARGE_STRAIGHT -> 0.08f
      YahtzeeCategory.SMALL_STRAIGHT -> 0.07f
      YahtzeeCategory.FULL_HOUSE -> 0.06f
      YahtzeeCategory.FOUR_OF_A_KIND -> 0.05f
      YahtzeeCategory.THREE_OF_A_KIND -> 0.03f
      YahtzeeCategory.CHANCE -> 0.0f
      else -> 0.04f
    }

  private fun maxPossibleCategoryPoints(category: YahtzeeCategory): Int =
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

  companion object {
    private const val PAR_DICE_COUNT = 3
    private const val ROLL2_GOOD_ENOUGH_KIND_MIN_POINTS = 20
    private const val CHANCE_FREE_TURNS_REMAINING = 6
    private const val CHANCE_BAILOUT_MIN_POINTS = 15
    private const val CHANCE_BAILOUT_NUDGE = 2.0f
    private const val CHANCE_SAFETY_NET_BASE_PENALTY = 7.0f
    private const val CHANCE_SAFETY_NET_PER_POINT_PENALTY = 1.2f
    private const val BONUS_MINDED_UPPER_PAR_NUDGE = 2.0f
    private const val KILL_UPPER_BONUS_PENALTY = 2.0f
    private const val PROTECT_LEAD_RESERVATION_SCALE = 0.70f
    private const val COMEBACK_NEEDED_OUT_PENALTY = 25.0f
    private const val NEAR_TIE_BAND = 2.0f
    private const val TIE_EPSILON = 0.05f
  }
}
