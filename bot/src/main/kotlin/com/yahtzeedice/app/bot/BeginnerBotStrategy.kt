package com.yahtzeedice.app.bot

import com.yahtzeedice.app.engine.GamePhase
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeGameState
import com.yahtzeedice.app.engine.YahtzeeRules
import kotlin.random.Random

/**
 * Greedy, scorecard-aware beginner bot strategy ("Beginner").
 *
 * Behavior:
 * - **Early stopping (`MadeHands`)**: Stops early on Rolls 1 and 2 when holding an open Yahtzee,
 *   Large Straight, Full House, Small Straight (when Large Straight is already filled), or a
 *   five-of-a-kind whose rewarding upper/high-face box cannot be improved.
 * - **Die holding (`Aware`, `Standard`, `PairsFirst`, `HighestOpen`, `Sticky`)**: Recognizes
 *   multiples, Two Pair toward Full House, and 3/4-die consecutive straights (only when a rewarding
 *   category is still open), prioritizing pairs over 3-in-a-row straights, falling back to holding
 *   the highest matching open upper face (or `5`s/`6`s for `Chance`), and preferring already-held
 *   dice when selecting among duplicate faces or equivalent Yahtzee-only pairs.
 * - **Scoring (`SpecificFirst`, `LowValue`, `Allow` Chance)**: Picks the highest immediate open
 *   score, breaking ties toward more specific categories, and scratches the lowest-value /
 *   hardest-to-hit open category first when all open categories score zero.
 * - **Pacing (`Tiered` suspense)**: Annotates near-big-hand rerolls (1 die away from Yahtzee, Large
 *   Straight, or Full House), jackpot scores (Yahtzee, Large Straight, Full House), and forced zero
 *   scratches with [BotDecisionPacing] weights that escalate on the final roll.
 */
object BeginnerBotStrategy : BotStrategy {
  internal val SPECIFICITY_TIE_BREAK_ORDER: List<YahtzeeCategory> =
    listOf(
      YahtzeeCategory.YAHTZEE,
      YahtzeeCategory.LARGE_STRAIGHT,
      YahtzeeCategory.SMALL_STRAIGHT,
      YahtzeeCategory.FULL_HOUSE,
      YahtzeeCategory.FOUR_OF_A_KIND,
      YahtzeeCategory.THREE_OF_A_KIND,
      YahtzeeCategory.SIXES,
      YahtzeeCategory.FIVES,
      YahtzeeCategory.FOURS,
      YahtzeeCategory.THREES,
      YahtzeeCategory.TWOS,
      YahtzeeCategory.ONES,
      YahtzeeCategory.CHANCE,
    )

  internal val ZERO_SACRIFICE_ORDER: List<YahtzeeCategory> =
    listOf(
      YahtzeeCategory.ONES,
      YahtzeeCategory.TWOS,
      YahtzeeCategory.YAHTZEE,
      YahtzeeCategory.THREES,
      YahtzeeCategory.LARGE_STRAIGHT,
      YahtzeeCategory.FOUR_OF_A_KIND,
      YahtzeeCategory.FOURS,
      YahtzeeCategory.SMALL_STRAIGHT,
      YahtzeeCategory.FULL_HOUSE,
      YahtzeeCategory.FIVES,
      YahtzeeCategory.THREE_OF_A_KIND,
      YahtzeeCategory.SIXES,
      YahtzeeCategory.CHANCE,
    )

  private val FOUR_STRAIGHT_RUNS: List<IntRange> = listOf(3..6, 2..5, 1..4)
  private val THREE_STRAIGHT_RUNS: List<IntRange> = listOf(3..5, 2..4, 4..6, 1..3)

  override fun decide(
    state: YahtzeeGameState,
    random: Random,
  ): BotDecision {
    require(state.phase == GamePhase.PLAYING) {
      "Cannot decide outside GamePhase.PLAYING (was ${state.phase})"
    }
    require(state.rollCount in 1..YahtzeeRules.MAX_ROLLS_PER_TURN) {
      "Expected rollCount in 1..${YahtzeeRules.MAX_ROLLS_PER_TURN}, got ${state.rollCount}"
    }
    val player =
      requireNotNull(state.currentPlayer) {
        "No active player at index ${state.currentPlayerIndex}"
      }
    val eligibleScores = YahtzeeRules.eligibleScores(state.dice, player)
    require(eligibleScores.isNotEmpty()) {
      "Active player '${player.name}' has no open categories to score"
    }

    if (state.rollCount >= YahtzeeRules.MAX_ROLLS_PER_TURN) {
      return scoreDecision(chooseCategory(eligibleScores), eligibleScores)
    }

    earlyStopCategory(state.dice, eligibleScores)?.let { category ->
      return scoreDecision(category, eligibleScores)
    }

    return chooseHoldDecision(state.dice, state.held, state.rollCount, eligibleScores)
  }

  private fun earlyStopCategory(
    dice: List<Int>,
    eligibleScores: Map<YahtzeeCategory, Int>,
  ): YahtzeeCategory? {
    val open = eligibleScores.keys
    if (
      YahtzeeCategory.YAHTZEE in open &&
        eligibleScores[YahtzeeCategory.YAHTZEE] == YahtzeeRules.YAHTZEE_POINTS
    ) {
      return YahtzeeCategory.YAHTZEE
    }
    if (
      YahtzeeCategory.LARGE_STRAIGHT in open &&
        eligibleScores[YahtzeeCategory.LARGE_STRAIGHT] == YahtzeeRules.LARGE_STRAIGHT_POINTS
    ) {
      return YahtzeeCategory.LARGE_STRAIGHT
    }
    if (
      YahtzeeCategory.FULL_HOUSE in open &&
        eligibleScores[YahtzeeCategory.FULL_HOUSE] == YahtzeeRules.FULL_HOUSE_POINTS
    ) {
      return YahtzeeCategory.FULL_HOUSE
    }
    if (
      YahtzeeCategory.SMALL_STRAIGHT in open &&
        YahtzeeCategory.LARGE_STRAIGHT !in open &&
        eligibleScores[YahtzeeCategory.SMALL_STRAIGHT] == YahtzeeRules.SMALL_STRAIGHT_POINTS
    ) {
      return YahtzeeCategory.SMALL_STRAIGHT
    }

    val counts = dice.groupingBy { it }.eachCount()
    if (counts.size == 1) {
      val face = counts.keys.single()
      val matchingUpper = upperCategoryFor(face)
      val maximizedSixes =
        face == 6 &&
          (YahtzeeCategory.FOUR_OF_A_KIND in open ||
            YahtzeeCategory.THREE_OF_A_KIND in open ||
            YahtzeeCategory.CHANCE in open)
      if (matchingUpper in open || maximizedSixes) {
        return chooseCategory(eligibleScores)
      }
    }

    return null
  }

  private fun chooseHoldDecision(
    dice: List<Int>,
    held: List<Boolean>,
    rollCount: Int,
    eligibleScores: Map<YahtzeeCategory, Int>,
  ): BotDecision {
    val open = eligibleScores.keys
    val counts = dice.groupingBy { it }.eachCount()
    val isFinalRollChase = rollCount == YahtzeeRules.MAX_ROLLS_PER_TURN - 1

    // 0. Five of a kind when Yahtzee & matching upper box are closed (and face < 6).
    if (counts.size == 1) {
      return when {
        YahtzeeCategory.FULL_HOUSE in open -> holdFirstN(dice, held, count = 3)
        YahtzeeCategory.FOUR_OF_A_KIND in open -> holdFirstN(dice, held, count = 4)
        YahtzeeCategory.THREE_OF_A_KIND in open -> holdFirstN(dice, held, count = 3)
        else -> chooseFallbackHold(dice, open)
      }
    }

    // 1. 4-of-a-kind.
    val fourOfAKindFace = counts.entries.firstOrNull { it.value == 4 }?.key
    if (fourOfAKindFace != null) {
      if (hasUpperKindOrYahtzee(fourOfAKindFace, open)) {
        val pacing =
          if (YahtzeeCategory.YAHTZEE in open) {
            if (isFinalRollChase) BotDecisionPacing.PEAK else BotDecisionPacing.HIGH
          } else {
            BotDecisionPacing.ROUTINE
          }
        return BotDecision.HoldAndRoll(dice.map { it == fourOfAKindFace }, pacing = pacing)
      }
      if (YahtzeeCategory.FULL_HOUSE in open) {
        return holdFirstNMatching(dice, held, face = fourOfAKindFace, maxCount = 3)
      }
    }

    // 2. 4-in-a-row straight (Small Straight made with Large Straight open).
    if (YahtzeeCategory.LARGE_STRAIGHT in open || YahtzeeCategory.SMALL_STRAIGHT in open) {
      findFirstRun(dice, FOUR_STRAIGHT_RUNS)?.let { run ->
        val pacing =
          if (YahtzeeCategory.LARGE_STRAIGHT in open) {
            if (isFinalRollChase) BotDecisionPacing.PEAK else BotDecisionPacing.HIGH
          } else {
            BotDecisionPacing.ROUTINE
          }
        return BotDecision.HoldAndRoll(holdOnePerFaceInRun(dice, held, run), pacing = pacing)
      }
    }

    // 3. 3-of-a-kind.
    val threeOfAKindFace = counts.entries.firstOrNull { it.value == 3 }?.key
    if (threeOfAKindFace != null && hasAnyMultipleCategory(threeOfAKindFace, open)) {
      return BotDecision.HoldAndRoll(dice.map { it == threeOfAKindFace })
    }

    // 4. Two Pair -> Full House.
    val pairFaces = counts.entries.filter { it.value == 2 }.map { it.key }
    if (pairFaces.size == 2 && YahtzeeCategory.FULL_HOUSE in open) {
      val pairSet = pairFaces.toSet()
      val pacing = if (isFinalRollChase) BotDecisionPacing.HIGH else BotDecisionPacing.MODERATE
      return BotDecision.HoldAndRoll(dice.map { it in pairSet }, pacing = pacing)
    }

    // 5. Single Pair (preferring faces with an open upper box, sticky already-held pairs when only
    //    Yahtzee applies, then higher face value).
    val faceValueMatters =
      YahtzeeCategory.THREE_OF_A_KIND in open || YahtzeeCategory.FOUR_OF_A_KIND in open
    val bestPairFace =
      pairFaces
        .filter { hasAnyMultipleCategory(it, open) }
        .sortedWith(
          compareByDescending<Int> { upperCategoryFor(it) in open }
            .thenByDescending { face ->
              if (faceValueMatters || upperCategoryFor(face) in open) {
                0
              } else {
                dice.indices.count { dice[it] == face && held[it] }
              }
            }
            .thenByDescending { it },
        )
        .firstOrNull()
    if (bestPairFace != null) {
      return BotDecision.HoldAndRoll(dice.map { it == bestPairFace })
    }

    // 6. 3-in-a-row straight (middle open-ended runs preferred, then higher faces).
    if (YahtzeeCategory.SMALL_STRAIGHT in open || YahtzeeCategory.LARGE_STRAIGHT in open) {
      findFirstRun(dice, THREE_STRAIGHT_RUNS)?.let { run ->
        return BotDecision.HoldAndRoll(holdOnePerFaceInRun(dice, held, run))
      }
    }

    // 7. Fallback: HighestOpen upper face, or 5s/6s for Chance, or reroll all 5.
    return chooseFallbackHold(dice, open)
  }

  private fun chooseFallbackHold(
    dice: List<Int>,
    open: Set<YahtzeeCategory>,
  ): BotDecision {
    val highestOpenUpperFace =
      (6 downTo 1).firstOrNull { face -> face in dice && upperCategoryFor(face) in open }
    if (highestOpenUpperFace != null) {
      return BotDecision.HoldAndRoll(dice.map { it == highestOpenUpperFace })
    }

    if (YahtzeeCategory.CHANCE in open) {
      val highMask = dice.map { it >= 5 }
      return if (highMask.all { it }) {
        BotDecision.Score(YahtzeeCategory.CHANCE)
      } else {
        BotDecision.HoldAndRoll(highMask)
      }
    }

    return BotDecision.HoldAndRoll(YahtzeeRules.INITIAL_HELD)
  }

  private fun scoreDecision(
    category: YahtzeeCategory,
    eligibleScores: Map<YahtzeeCategory, Int>,
  ): BotDecision.Score {
    val points = eligibleScores.getValue(category)
    val pacing =
      when {
        points == 0 ->
          if (category == YahtzeeCategory.YAHTZEE || category == YahtzeeCategory.LARGE_STRAIGHT) {
            BotDecisionPacing.HIGH
          } else {
            BotDecisionPacing.MODERATE
          }
        category == YahtzeeCategory.YAHTZEE -> BotDecisionPacing.PEAK
        category == YahtzeeCategory.LARGE_STRAIGHT -> BotDecisionPacing.HIGH
        category == YahtzeeCategory.FULL_HOUSE -> BotDecisionPacing.MODERATE
        else -> BotDecisionPacing.ROUTINE
      }
    return BotDecision.Score(category, pacing = pacing)
  }

  private fun chooseCategory(eligibleScores: Map<YahtzeeCategory, Int>): YahtzeeCategory {
    val maxScore = eligibleScores.values.max()
    return if (maxScore > 0) {
      SPECIFICITY_TIE_BREAK_ORDER.first { eligibleScores[it] == maxScore }
    } else {
      ZERO_SACRIFICE_ORDER.first { it in eligibleScores }
    }
  }

  private fun hasUpperKindOrYahtzee(
    face: Int,
    open: Set<YahtzeeCategory>,
  ): Boolean =
    upperCategoryFor(face) in open ||
      YahtzeeCategory.THREE_OF_A_KIND in open ||
      YahtzeeCategory.FOUR_OF_A_KIND in open ||
      YahtzeeCategory.YAHTZEE in open

  private fun hasAnyMultipleCategory(
    face: Int,
    open: Set<YahtzeeCategory>,
  ): Boolean = hasUpperKindOrYahtzee(face, open) || YahtzeeCategory.FULL_HOUSE in open

  private fun upperCategoryFor(face: Int): YahtzeeCategory =
    when (face) {
      1 -> YahtzeeCategory.ONES
      2 -> YahtzeeCategory.TWOS
      3 -> YahtzeeCategory.THREES
      4 -> YahtzeeCategory.FOURS
      5 -> YahtzeeCategory.FIVES
      6 -> YahtzeeCategory.SIXES
      else -> throw IllegalArgumentException("Die face must be in 1..6, got $face")
    }

  private fun findFirstRun(
    dice: List<Int>,
    candidateRuns: List<IntRange>,
  ): IntRange? {
    val present = dice.toSet()
    return candidateRuns.firstOrNull { run -> run.all { it in present } }
  }

  private fun holdOnePerFaceInRun(
    dice: List<Int>,
    held: List<Boolean>,
    run: IntRange,
  ): List<Boolean> {
    val selected =
      run
        .mapNotNull { face ->
          dice.indices.firstOrNull { dice[it] == face && held[it] }
            ?: dice.indices.firstOrNull { dice[it] == face }
        }
        .toSet()
    return List(dice.size) { index -> index in selected }
  }

  private fun holdFirstN(
    dice: List<Int>,
    held: List<Boolean>,
    count: Int,
  ): BotDecision.HoldAndRoll {
    val selected =
      (dice.indices.filter { held[it] } + dice.indices.filterNot { held[it] }).take(count).toSet()
    return BotDecision.HoldAndRoll(List(dice.size) { index -> index in selected })
  }

  private fun holdFirstNMatching(
    dice: List<Int>,
    held: List<Boolean>,
    face: Int,
    maxCount: Int,
  ): BotDecision.HoldAndRoll {
    val matchingIndices = dice.indices.filter { dice[it] == face }
    val selected =
      (matchingIndices.filter { held[it] } + matchingIndices.filterNot { held[it] })
        .take(maxCount)
        .toSet()
    return BotDecision.HoldAndRoll(List(dice.size) { index -> index in selected })
  }
}
