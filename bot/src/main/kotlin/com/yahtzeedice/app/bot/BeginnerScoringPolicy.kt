package com.yahtzeedice.app.bot

import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeRules
import kotlin.random.Random

/**
 * Early-stop and category-selection policy for [BeginnerBotStrategy].
 *
 * - **Always-stop jackpots**: Stops early on Rolls 1–2 for open Yahtzee, Large Straight, Small
 *   Straight (even with Large Straight open), Full House, or a five-of-a-kind with at least one
 *   rewarding open box (`upper`, `4oK`, `3oK`, or `Chance`).
 * - **Impatient stops (`Probabilistic`)**: Keeps dramatic 1-die jackpot chases (`4-of-a-kind` with
 *   `Yahtzee` open; `4-in-a-row` straight with `Large Straight` open) rolling, never stops early
 *   when every open box scores zero, and probabilistically stops early on Roll 1 when a "good
 *   enough" open hand lands (`Four of a Kind` with `Yahtzee` closed, `Three of a Kind`, `2+`
 *   matching dice for an open upper box, or solid `Chance >= 18`) and at a higher probability on
 *   Roll 2 whenever any positive open box is available.
 * - **Positive scoring (`PlausibleTop`)**: Always takes obvious made jackpots (`Yahtzee`, `Large
 *   Straight`, `Small Straight`, `Full House`, highest-scoring first); otherwise picks uniformly at
 *   random among open positive categories scoring at least `ceil(maxScore * PLAUSIBLE_SCORE_PERCENT
 *   / 100.0)`.
 * - **Zero scratches (`NaiveScratches`)**: Picks uniformly at random among all open categories when
 *   every open category scores zero.
 */
internal object BeginnerScoringPolicy {
  internal const val SOLID_CHANCE_THRESHOLD: Int = 18
  internal const val IMPATIENT_STOP_ROLL_1_PROBABILITY: Float = 0.55f
  internal const val IMPATIENT_STOP_ROLL_2_PROBABILITY: Float = 0.85f
  internal const val PLAUSIBLE_SCORE_PERCENT: Int = 60

  private val FOUR_STRAIGHT_RUNS: List<IntRange> = listOf(3..6, 2..5, 1..4)

  /**
   * Returns a category to score immediately on Rolls 1 and 2 when holding a made jackpot, a
   * five-of-a-kind with a rewarding open box, or a probabilistically accepted hand, or `null` to
   * continue rolling.
   */
  fun earlyStopCategory(
    context: BotTurnContext,
    random: Random,
  ): YahtzeeCategory? {
    val open = context.openCategories
    val eligibleScores = context.eligibleScores

    madeJackpotCategory(eligibleScores)?.let {
      return it
    }

    if (context.faceCounts.size == 1) {
      val face = context.faceCounts.keys.single()
      val hasRewardingBox =
        YahtzeeCategory.forFace(face) in open ||
          YahtzeeCategory.FOUR_OF_A_KIND in open ||
          YahtzeeCategory.THREE_OF_A_KIND in open ||
          YahtzeeCategory.CHANCE in open
      return if (hasRewardingBox) {
        chooseCategory(eligibleScores, random)
      } else {
        null
      }
    }

    val maxCount = context.faceCounts.values.max()
    // Keep dramatic 1-die jackpot chases rolling for suspense.
    if (maxCount == 4 && YahtzeeCategory.YAHTZEE in open) {
      return null
    }
    if (YahtzeeCategory.LARGE_STRAIGHT in open && hasFourStraight(context.dice)) {
      return null
    }

    val stopProbability =
      if (context.rollCount == 1) {
        if (isGoodEnoughRoll1Hand(context, maxCount)) IMPATIENT_STOP_ROLL_1_PROBABILITY else 0f
      } else {
        if (eligibleScores.values.any { it > 0 }) IMPATIENT_STOP_ROLL_2_PROBABILITY else 0f
      }

    return if (stopProbability > 0f && random.nextFloat() < stopProbability) {
      chooseCategory(eligibleScores, random)
    } else {
      null
    }
  }

  /**
   * Selects an open made jackpot (highest-scoring first), or a uniformly random category from the
   * plausible top band on positive rolls, or a uniformly random open category when all boxes score
   * zero.
   */
  fun chooseCategory(
    eligibleScores: Map<YahtzeeCategory, Int>,
    random: Random,
  ): YahtzeeCategory {
    madeJackpotCategory(eligibleScores)?.let {
      return it
    }

    val maxScore = eligibleScores.values.max()
    if (maxScore > 0) {
      val threshold = (maxScore * PLAUSIBLE_SCORE_PERCENT + 99) / 100
      val plausible =
        eligibleScores.entries.filter { it.value >= threshold && it.value > 0 }.map { it.key }
      return if (plausible.size == 1) {
        plausible.single()
      } else {
        plausible[random.nextInt(plausible.size)]
      }
    }

    val openCategories = eligibleScores.keys.toList()
    return if (openCategories.size == 1) {
      openCategories.single()
    } else {
      openCategories[random.nextInt(openCategories.size)]
    }
  }

  internal fun madeJackpotCategory(
    eligibleScores: Map<YahtzeeCategory, Int>,
  ): YahtzeeCategory? =
    when {
      eligibleScores[YahtzeeCategory.YAHTZEE] == YahtzeeRules.YAHTZEE_POINTS ->
        YahtzeeCategory.YAHTZEE
      eligibleScores[YahtzeeCategory.LARGE_STRAIGHT] == YahtzeeRules.LARGE_STRAIGHT_POINTS ->
        YahtzeeCategory.LARGE_STRAIGHT
      eligibleScores[YahtzeeCategory.SMALL_STRAIGHT] == YahtzeeRules.SMALL_STRAIGHT_POINTS ->
        YahtzeeCategory.SMALL_STRAIGHT
      eligibleScores[YahtzeeCategory.FULL_HOUSE] == YahtzeeRules.FULL_HOUSE_POINTS ->
        YahtzeeCategory.FULL_HOUSE
      else -> null
    }

  private fun isGoodEnoughRoll1Hand(
    context: BotTurnContext,
    maxCount: Int,
  ): Boolean {
    val open = context.openCategories
    if (maxCount >= 4 && YahtzeeCategory.FOUR_OF_A_KIND in open) return true
    if (maxCount >= 3 && YahtzeeCategory.THREE_OF_A_KIND in open) return true
    if (
      context.faceCounts.any { (face, count) ->
        count >= 2 && YahtzeeCategory.forFace(face) in open
      }
    ) {
      return true
    }
    val chanceScore = context.eligibleScores[YahtzeeCategory.CHANCE]
    return chanceScore != null && chanceScore >= SOLID_CHANCE_THRESHOLD
  }

  private fun hasFourStraight(dice: List<Int>): Boolean {
    val present = dice.toSet()
    return FOUR_STRAIGHT_RUNS.any { run -> run.all { it in present } }
  }
}
