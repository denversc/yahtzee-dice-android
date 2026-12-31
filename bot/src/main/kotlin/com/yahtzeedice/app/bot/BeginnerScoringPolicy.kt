package com.yahtzeedice.app.bot

import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeRules
import kotlin.random.Random

/**
 * Early-stop and category-selection policy for [BeginnerBotStrategy], parameterized by a
 * [BeginnerPersonalityProfile].
 */
internal class BeginnerScoringPolicy(
  private val profile: BeginnerPersonalityProfile,
) {
  /**
   * Returns a category to score immediately on Rolls 1 and 2 when holding a made hand or an
   * unimprovable five-of-a-kind, or `null` to continue rolling.
   */
  fun earlyStopCategory(
    context: BotTurnContext,
    random: Random,
  ): YahtzeeCategory? {
    val open = context.openCategories
    val eligibleScores = context.eligibleScores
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
        (YahtzeeCategory.LARGE_STRAIGHT !in open || profile.earlyStopsSmallStraightWithLargeOpen) &&
        eligibleScores[YahtzeeCategory.SMALL_STRAIGHT] == YahtzeeRules.SMALL_STRAIGHT_POINTS
    ) {
      return YahtzeeCategory.SMALL_STRAIGHT
    }

    if (context.faceCounts.size == 1) {
      val face = context.faceCounts.keys.single()
      val matchingUpper = YahtzeeCategory.forFace(face)
      val maximizedSixes =
        face == 6 &&
          (YahtzeeCategory.FOUR_OF_A_KIND in open ||
            YahtzeeCategory.THREE_OF_A_KIND in open ||
            YahtzeeCategory.CHANCE in open)
      if (matchingUpper in open || maximizedSixes) {
        return chooseCategory(eligibleScores, random)
      }
    }

    return null
  }

  /**
   * Selects the highest-scoring open category using the personality's tie-break priority, or
   * sacrifices a category from the lowest-value open zero-scratch band when all open boxes score 0.
   */
  fun chooseCategory(
    eligibleScores: Map<YahtzeeCategory, Int>,
    random: Random,
  ): YahtzeeCategory {
    val maxScore = eligibleScores.values.max()
    if (maxScore > 0) {
      return profile.positiveTieBreakOrder.first { eligibleScores[it] == maxScore }
    }

    for (band in profile.zeroSacrificeBands) {
      val openInBand = band.filter { it in eligibleScores }
      if (openInBand.isNotEmpty()) {
        return if (openInBand.size == 1) {
          openInBand.single()
        } else {
          openInBand[random.nextInt(openInBand.size)]
        }
      }
    }
    error("Zero-sacrifice bands did not cover open categories: ${eligibleScores.keys}")
  }
}
