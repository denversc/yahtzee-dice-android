package com.yahtzeedice.app.bot

import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeRules
import kotlin.random.Random

/** Semantic reason attached to an Advanced score choice before `HandPriority` annotation. */
internal enum class AdvancedScoreReason {
  STANDARD,
  SMART_DUMP,
  PROTECT_LEAD,
}

/** Category selection result produced by [AdvancedScoringPolicy]. */
internal data class AdvancedScoreChoice(
  val category: YahtzeeCategory,
  val reason: AdvancedScoreReason = AdvancedScoreReason.STANDARD,
)

/**
 * Early-stop and Roll 3 category-selection policy for [AdvancedBotStrategy].
 *
 * Implements:
 * - `SqueezeEveryRoll`: no Roll 2 "good enough" stops; early-stops only on jackpots, final-turn
 *   locks, made Full Houses not broken by `CalculatedBreak`, closed-Large Small Straights,
 *   unimprovable five-of-a-kinds, late-game `PROTECT_LEAD` floors, and single-remaining-`Chance`
 *   all-`5`s/`6`s guards.
 * - `CalculatedBreak`: breaks made high Full Houses (`5`s/`6`s on Roll 1, `6`s on Roll 2 when
 *   justified) and any comeback Full House when banking `25` leaves the bot short of its target and
 *   a higher-upside box is live from holding the triple.
 * - `ClinicalRoll3AndBonus`: full opportunity-cost reservation costs, strong `PaceAware` Upper
 *   Bonus accounting, tight `Chance` `SafetyNet` through Round 10, ruthless `SmartDumps`, and
 *   `LateGame` scoreboard posture adjustments.
 */
internal class AdvancedScoringPolicy(
  private val profile: AdvancedTemperamentProfile,
) {
  /**
   * Returns an [AdvancedScoreChoice] to commit immediately on Rolls 1 and 2, or `null` to continue
   * rolling.
   */
  fun earlyStop(
    context: BotTurnContext,
    pace: UpperBonusPace,
    scoreboard: ScoreboardAssessment,
    allOpponentsComplete: Boolean,
    random: Random,
  ): AdvancedScoreChoice? {
    val open = context.openCategories
    val scores = context.eligibleScores

    // 1. Always lock in an open Yahtzee (50).
    if (
      YahtzeeCategory.YAHTZEE in open &&
        scores[YahtzeeCategory.YAHTZEE] == YahtzeeRules.YAHTZEE_POINTS
    ) {
      return AdvancedScoreChoice(YahtzeeCategory.YAHTZEE)
    }

    // 2. Always lock in an open Large Straight (40).
    if (
      YahtzeeCategory.LARGE_STRAIGHT in open &&
        scores[YahtzeeCategory.LARGE_STRAIGHT] == YahtzeeRules.LARGE_STRAIGHT_POINTS
    ) {
      return AdvancedScoreChoice(YahtzeeCategory.LARGE_STRAIGHT)
    }

    // 3. Final-turn exact-tie / pass / unimprovable handling when only 1 category remains.
    if (scoreboard.isFinalTurn) {
      finalTurnEarlyStop(context, pace, scoreboard, allOpponentsComplete)?.let {
        return it
      }
    }

    // 4. Made Full House (25): stop unless CalculatedBreak intentionally breaks it.
    if (
      YahtzeeCategory.FULL_HOUSE in open &&
        scores[YahtzeeCategory.FULL_HOUSE] == YahtzeeRules.FULL_HOUSE_POINTS
    ) {
      if (!shouldBreakFullHouse(context, pace, scoreboard)) {
        return AdvancedScoreChoice(YahtzeeCategory.FULL_HOUSE)
      }
    }

    // 5. Made Small Straight (30) when Large Straight is closed (or in PROTECT_LEAD).
    if (
      YahtzeeCategory.SMALL_STRAIGHT in open &&
        scores[YahtzeeCategory.SMALL_STRAIGHT] == YahtzeeRules.SMALL_STRAIGHT_POINTS
    ) {
      if (YahtzeeCategory.LARGE_STRAIGHT !in open) {
        return AdvancedScoreChoice(YahtzeeCategory.SMALL_STRAIGHT)
      }
      if (scoreboard.mode == ScoreboardMode.PROTECT_LEAD) {
        return AdvancedScoreChoice(
          category = YahtzeeCategory.SMALL_STRAIGHT,
          reason = AdvancedScoreReason.PROTECT_LEAD,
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

    // 8. Single-remaining-Chance all 5s/6s guard (unless in COMEBACK_SWING needing more from a
    //    rerollable 5).
    if (open.size == 1 && YahtzeeCategory.CHANCE in open && context.dice.all { it >= 5 }) {
      val needed =
        if (scoreboard.mode == ScoreboardMode.COMEBACK_SWING) {
          if (profile.finalTurnTieAttitude == FinalTurnTieAttitude.PUSH_FOR_WIN) {
            scoreboard.pointsNeededToPassTarget
          } else {
            scoreboard.pointsNeededToTieTarget
          }
        } else {
          null
        }
      val currentChance = scores.getValue(YahtzeeCategory.CHANCE)
      val mustSwingForSix = needed != null && currentChance < needed && context.dice.any { it < 6 }
      if (!mustSwingForSix) {
        return AdvancedScoreChoice(
          category = YahtzeeCategory.CHANCE,
          reason =
            if (scoreboard.mode == ScoreboardMode.PROTECT_LEAD) {
              AdvancedScoreReason.PROTECT_LEAD
            } else {
              AdvancedScoreReason.STANDARD
            },
        )
      }
    }

    return null
  }

  /**
   * Returns `true` when [context] holds a made `Full House (25)` that `CalculatedBreak` should
   * break by keeping the 3 matching triple dice and rerolling the pair.
   */
  internal fun shouldBreakFullHouse(
    context: BotTurnContext,
    pace: UpperBonusPace,
    scoreboard: ScoreboardAssessment,
  ): Boolean {
    val open = context.openCategories
    if (YahtzeeCategory.FULL_HOUSE !in open) return false
    if (context.eligibleScores[YahtzeeCategory.FULL_HOUSE] != YahtzeeRules.FULL_HOUSE_POINTS) {
      return false
    }

    // Never break a made Full House while protecting a lead.
    if (scoreboard.mode == ScoreboardMode.PROTECT_LEAD) return false

    val tripleFace = context.faceCounts.entries.firstOrNull { it.value == 3 }?.key ?: return false
    val bonusAlive = pace.isRealisticallyReachable && !pace.isClinched

    // COMEBACK_SWING: break ANY made Full House (even 1s-4s) whenever banking 25 leaves the bot
    // short of pointsNeededToTieTarget (needed > 25) AND an open higher-upside box capable of
    // advancing toward the target is live from holding the triple.
    if (scoreboard.mode == ScoreboardMode.COMEBACK_SWING) {
      val needed = scoreboard.pointsNeededToTieTarget ?: return false
      if (needed <= YahtzeeRules.FULL_HOUSE_POINTS) return false
      return hasComebackFullHouseUpside(
        tripleFace = tripleFace,
        open = open,
        pace = pace,
        needed = needed,
      )
    }

    // Normal play (NEUTRAL): never break 1s-4s Full Houses, and require >= 4 turns remaining so
    // Full House stays readily re-hittable across the rest of the game.
    if (tripleFace < 5 || scoreboard.turnsRemaining < BREAK_FULL_HOUSE_MIN_TURNS_REMAINING) {
      return false
    }

    val matchingUpper = YahtzeeCategory.forFace(tripleFace)
    val upperOpen = matchingUpper in open
    val fourKindOpen = YahtzeeCategory.FOUR_OF_A_KIND in open
    val yahtzeeOpen = YahtzeeCategory.YAHTZEE in open

    if (context.rollCount == 1) {
      if (upperOpen && bonusAlive) return true
      if (tripleFace == 6 && upperOpen && (fourKindOpen || yahtzeeOpen)) return true
      if (tripleFace == 6 && fourKindOpen && yahtzeeOpen) return true
      return false
    }

    // Roll 2: only break 6-6-6-x-x when Sixes is open with Upper Bonus alive and pace/temperament
    // warrants the 1-roll swing.
    return context.rollCount == 2 &&
      tripleFace == 6 &&
      upperOpen &&
      bonusAlive &&
      (pace.parDelta < 0 ||
        profile.isBonusMinded ||
        (profile.allowRoll2BreakFullHouseForKindAndYahtzee && yahtzeeOpen && fourKindOpen))
  }

  private fun hasComebackFullHouseUpside(
    tripleFace: Int,
    open: Set<YahtzeeCategory>,
    pace: UpperBonusPace,
    needed: Int,
  ): Boolean {
    // 1. Yahtzee (50 > 25) is live from any triple (1s-6s).
    if (YahtzeeCategory.YAHTZEE in open) {
      val maxTotal =
        YahtzeeRules.YAHTZEE_POINTS + maxRemainingGainWithout(YahtzeeCategory.YAHTZEE, open, pace)
      if (maxTotal >= needed) return true
    }

    // 2. Four of a Kind (> 25 requires 5s or 6s triple: 4*5+6=26, 5*6=30).
    if (YahtzeeCategory.FOUR_OF_A_KIND in open) {
      val fourKindMax = if (tripleFace == 6) 30 else 4 * tripleFace + 6
      if (fourKindMax > YahtzeeRules.FULL_HOUSE_POINTS) {
        val otherMax = maxRemainingGainWithout(YahtzeeCategory.FOUR_OF_A_KIND, open, pace)
        if (fourKindMax + otherMax >= needed) return true
      }
    }

    // 3. Matching Upper box with raw points + potential +35 bonus clinch exceeding 25.
    val matchingUpper = YahtzeeCategory.forFace(tripleFace)
    if (matchingUpper in open) {
      val maxUpper = YahtzeeRules.DICE_COUNT * tripleFace
      val clinch =
        if (pace.wouldClinch(matchingUpper, maxUpper)) YahtzeeRules.UPPER_BONUS_POINTS else 0
      val upperPotential = maxUpper + clinch
      if (upperPotential > YahtzeeRules.FULL_HOUSE_POINTS) {
        val otherMax = maxRemainingGainWithout(matchingUpper, open, pace)
        if (upperPotential + otherMax >= needed) return true
      }
    }

    return false
  }

  /**
   * Selects the best open category on Roll 3 using full opportunity-cost reservation costs, strong
   * `PaceAware` Upper Bonus accounting, strict `Chance` `SafetyNet` discipline through Round 10,
   * ruthless `SmartDumps`, and `LateGame` scoreboard posture.
   */
  fun chooseCategory(
    context: BotTurnContext,
    pace: UpperBonusPace,
    scoreboard: ScoreboardAssessment,
    random: Random,
  ): AdvancedScoreChoice {
    val scores = context.eligibleScores
    if (scores.size == 1) {
      val only = scores.keys.single()
      val pts = scores.getValue(only)
      val reason =
        if (scoreboard.mode == ScoreboardMode.PROTECT_LEAD && pts > 0) {
          AdvancedScoreReason.PROTECT_LEAD
        } else {
          AdvancedScoreReason.STANDARD
        }
      return AdvancedScoreChoice(only, reason)
    }

    val maxRawPoints = scores.values.max()
    val utilities =
      scores.entries.associate { (category, points) ->
        category to scoreUtility(category, points, context, pace, scoreboard, maxRawPoints)
      }

    val bestUtility = utilities.values.max()
    val topCandidates =
      utilities.entries
        .filter { (_, utility) -> bestUtility - utility <= TIE_EPSILON }
        .map { it.key }
    val chosen =
      if (topCandidates.size == 1) {
        topCandidates.single()
      } else {
        breakUtilityTie(topCandidates, scores, pace, random)
      }

    val chosenPoints = scores.getValue(chosen)
    val reason = classifyScoreReason(chosen, chosenPoints, maxRawPoints, scoreboard)
    return AdvancedScoreChoice(category = chosen, reason = reason)
  }

  private fun finalTurnEarlyStop(
    context: BotTurnContext,
    pace: UpperBonusPace,
    scoreboard: ScoreboardAssessment,
    allOpponentsComplete: Boolean,
  ): AdvancedScoreChoice? {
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
          AdvancedScoreReason.PROTECT_LEAD
        } else {
          AdvancedScoreReason.STANDARD
        }
      return AdvancedScoreChoice(lastCategory, reason)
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
      if (immediateGain >= targetNeededToPass && points > 0) {
        return AdvancedScoreChoice(
          category = lastCategory,
          reason = AdvancedScoreReason.PROTECT_LEAD,
        )
      }

      if (immediateGain == targetNeededToTie && immediateGain > 0) {
        return when (profile.finalTurnTieAttitude) {
          FinalTurnTieAttitude.LOCK_TIE ->
            AdvancedScoreChoice(
              category = lastCategory,
              reason = AdvancedScoreReason.PROTECT_LEAD,
            )
          FinalTurnTieAttitude.PUSH_FOR_WIN -> null
          FinalTurnTieAttitude.HIGH_ODDS_UPGRADE_ONLY ->
            if (hasSafeOrHighOddsFinalTurnUpgrade(context, lastCategory, pace, targetNeededToTie)) {
              null
            } else {
              AdvancedScoreChoice(
                category = lastCategory,
                reason = AdvancedScoreReason.PROTECT_LEAD,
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
    if (
      YahtzeeCategory.LARGE_STRAIGHT in context.openCategories &&
        YahtzeeCategory.SMALL_STRAIGHT in context.openCategories &&
        context.eligibleScores[YahtzeeCategory.SMALL_STRAIGHT] == YahtzeeRules.SMALL_STRAIGHT_POINTS
    ) {
      return true
    }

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

  private fun fiveOfAKindEarlyStop(
    context: BotTurnContext,
    pace: UpperBonusPace,
    scoreboard: ScoreboardAssessment,
    random: Random,
  ): AdvancedScoreChoice? {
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

  private fun protectLeadEarlyStop(
    context: BotTurnContext,
    pace: UpperBonusPace,
    scoreboard: ScoreboardAssessment,
  ): AdvancedScoreChoice? {
    val open = context.openCategories
    val scores = context.eligibleScores
    val yahtzeeClosed = YahtzeeCategory.YAHTZEE !in open

    if (yahtzeeClosed) {
      for (face in 6 downTo 4) {
        val cat = YahtzeeCategory.forFace(face)
        val pts = scores[cat] ?: continue
        if (pts >= 4 * face && pace.wouldClinch(cat, pts)) {
          return AdvancedScoreChoice(cat, AdvancedScoreReason.PROTECT_LEAD)
        }
      }
    }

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
        return AdvancedScoreChoice(
          category = YahtzeeCategory.FOUR_OF_A_KIND,
          reason = AdvancedScoreReason.PROTECT_LEAD,
        )
      }
    }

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
        return AdvancedScoreChoice(
          category = YahtzeeCategory.THREE_OF_A_KIND,
          reason = AdvancedScoreReason.PROTECT_LEAD,
        )
      }
    }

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
      return AdvancedScoreChoice(
        category = YahtzeeCategory.CHANCE,
        reason = AdvancedScoreReason.PROTECT_LEAD,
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
    val lateScale = lateReservationScale(turnsRemaining)
    val modeScale =
      if (scoreboard.mode == ScoreboardMode.PROTECT_LEAD) PROTECT_LEAD_RESERVATION_SCALE else 1.0f
    val reservation = baseReservationCost(category, turnsRemaining) * lateScale * modeScale

    var utility = points.toFloat() - reservation

    // Immediate +35 Upper Bonus clinch or pace-aware Upper Bonus valuation.
    val clinchesBonus = pace.wouldClinch(category, points)
    if (clinchesBonus) {
      utility += YahtzeeRules.UPPER_BONUS_POINTS.toFloat()
    } else if (bonusAlive && category.isUpper) {
      utility += upperBonusPaceAdjustment(category, points, pace)
    }

    // Strict Chance SafetyNet discipline through Round 10 (turnsRemaining > 3).
    if (category == YahtzeeCategory.CHANCE && turnsRemaining > CHANCE_FREE_TURNS_REMAINING) {
      val allOthersZero =
        context.eligibleScores.entries.all { (cat, pts) ->
          cat == YahtzeeCategory.CHANCE || pts == 0
        }
      when {
        points >= profile.chanceVoluntaryThreshold -> {
          // Voluntary spend allowed; no extra penalty beyond reservation.
        }
        allOthersZero && points >= CHANCE_BAILOUT_MIN_POINTS -> {
          // Rescue a decent junk roll (15+) when every other open box scores 0.
          utility += CHANCE_BAILOUT_NUDGE
        }
        else -> {
          // Protect Chance against mediocre early/mid-game totals.
          val deficit = (profile.chanceVoluntaryThreshold - points).coerceAtLeast(1)
          utility -= CHANCE_SAFETY_NET_BASE_PENALTY + deficit * CHANCE_SAFETY_NET_PER_POINT_PENALTY
        }
      }
    }

    // In COMEBACK_SWING, avoid scratching a category that is still required to reach the target
    // rank on remaining turns when another sacrifice keeps the target reachable.
    if (
      scoreboard.mode == ScoreboardMode.COMEBACK_SWING &&
        points == 0 &&
        turnsRemaining >= 2 &&
        scoreboard.pointsNeededToTieTarget != null
    ) {
      val remainingMax = maxRemainingGainWithout(category, context.openCategories, pace)
      if (remainingMax < scoreboard.pointsNeededToTieTarget) {
        utility -= COMEBACK_NEEDED_OUT_PENALTY
      }
    }

    // Tiny tie-break preference for specificity when raw scores are equal and positive.
    if (points > 0 && points == maxRawPoints) {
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
    val par = PAR_DICE_COUNT * face
    val deltaFromPar = points - par

    // Once comfortably ahead of 3x par, extra surplus has diminishing marginal Upper Bonus value
    // so the bot stops sacrificing strong Four of a Kind / Three of a Kind scores for unneeded
    // cushion.
    val cushionScale =
      when {
        pace.parDelta >= 8 -> 0.60f
        else -> 1.0f
      }

    var adjustment =
      if (deltaFromPar >= 0) {
        val parLockReward = par * UPPER_PAR_LOCK_VALUE * cushionScale
        val surplusReward = deltaFromPar * UPPER_PAR_SURPLUS_REWARD * cushionScale
        (parLockReward + surplusReward) * profile.upperBonusWeight
      } else {
        // Falling below par incurs bonus debt; soften when already holding enough par surplus to
        // absorb the deficit cleanly (e.g. taking Twos = 4 after hitting 4x Sixes).
        val absorbsIntoSurplus = pace.parDelta + deltaFromPar >= 0
        val deficitScale =
          when {
            absorbsIntoSurplus -> UPPER_SURPLUS_ABSORBED_DEFICIT_SCALE
            face >= 3 -> profile.upperBonusWeight
            else -> 1.0f
          }
        deltaFromPar * UPPER_PAR_DEFICIT_PENALTY * deficitScale
      }

    // Extra nudge when already behind par and scoring 3+ of a high face.
    if (pace.parDelta < 0 && face >= 4 && points >= par) {
      adjustment += BEHIND_PACE_HIGH_UPPER_NUDGE * profile.upperBonusWeight
    }

    // Penalize a score that kills realistic reachability of the +35 Upper Bonus.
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
  ): AdvancedScoreReason {
    // 1. Deliberate strategic 0 scratch when positive points were available.
    if (chosenPoints == 0 && maxRawPoints > 0) {
      return AdvancedScoreReason.SMART_DUMP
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
      return AdvancedScoreReason.SMART_DUMP
    }

    // 3. Defensive late-game score when protecting a lead.
    if (
      scoreboard.mode == ScoreboardMode.PROTECT_LEAD &&
        chosenPoints > 0 &&
        (chosenPoints >= 15 || scoreboard.turnsRemaining <= 2)
    ) {
      return AdvancedScoreReason.PROTECT_LEAD
    }

    return AdvancedScoreReason.STANDARD
  }

  private fun lateReservationScale(turnsRemaining: Int): Float =
    when {
      turnsRemaining <= 1 -> 0.0f
      turnsRemaining == 2 -> 0.45f
      turnsRemaining == 3 -> 0.70f
      else -> 1.0f
    }

  private fun baseReservationCost(
    category: YahtzeeCategory,
    turnsRemaining: Int,
  ): Float =
    when (category) {
      YahtzeeCategory.ONES -> 2.2f
      YahtzeeCategory.TWOS -> 5.2f
      YahtzeeCategory.THREES -> 8.5f
      YahtzeeCategory.FOURS -> 11.5f
      YahtzeeCategory.FIVES -> 14.5f
      YahtzeeCategory.SIXES -> 17.5f
      YahtzeeCategory.THREE_OF_A_KIND -> 18.5f
      YahtzeeCategory.FOUR_OF_A_KIND -> 13.0f
      YahtzeeCategory.FULL_HOUSE -> 15.5f
      YahtzeeCategory.SMALL_STRAIGHT -> 20.5f
      YahtzeeCategory.LARGE_STRAIGHT -> 13.0f
      YahtzeeCategory.YAHTZEE ->
        when {
          turnsRemaining >= 9 -> 10.5f
          turnsRemaining >= 6 -> 7.5f
          else -> 4.5f
        }
      YahtzeeCategory.CHANCE -> 21.0f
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
    private const val BREAK_FULL_HOUSE_MIN_TURNS_REMAINING = 4
    private const val CHANCE_FREE_TURNS_REMAINING = 3
    private const val CHANCE_BAILOUT_MIN_POINTS = 15
    private const val CHANCE_BAILOUT_NUDGE = 2.5f
    private const val CHANCE_SAFETY_NET_BASE_PENALTY = 0.5f
    private const val CHANCE_SAFETY_NET_PER_POINT_PENALTY = 1.15f
    private const val UPPER_PAR_LOCK_VALUE = 0.28f
    private const val UPPER_PAR_DEFICIT_PENALTY = 1.35f
    private const val UPPER_SURPLUS_ABSORBED_DEFICIT_SCALE = 0.45f
    private const val UPPER_PAR_SURPLUS_REWARD = 1.75f
    private const val BEHIND_PACE_HIGH_UPPER_NUDGE = 3.0f
    private const val KILL_UPPER_BONUS_PENALTY = 12.0f
    private const val PROTECT_LEAD_RESERVATION_SCALE = 0.70f
    private const val COMEBACK_NEEDED_OUT_PENALTY = 25.0f
    private const val TIE_EPSILON = 0.05f
  }
}
