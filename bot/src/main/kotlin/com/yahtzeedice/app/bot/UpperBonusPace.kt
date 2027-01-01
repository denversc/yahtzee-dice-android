package com.yahtzeedice.app.bot

import com.yahtzeedice.app.engine.PlayerScorecard
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeRules

/**
 * Upper Section bonus pace and reachability snapshot for a [PlayerScorecard].
 *
 * Tracks progress toward the `63`-point (`3×` per face) `+35` Upper Bonus threshold, how far ahead
 * or behind `3×` par the scored upper boxes are, and whether `63` remains mathematically and
 * realistically reachable from the remaining open upper boxes.
 */
internal data class UpperBonusPace(
  val currentUpperSubtotal: Int,
  val pointsNeeded: Int,
  val isClinched: Boolean,
  val openUpperCategories: Set<YahtzeeCategory>,
  val maxRemainingUpperPoints: Int,
  val realisticRemainingUpperPoints: Int,
  val isMathematicallyReachable: Boolean,
  val isRealisticallyReachable: Boolean,
  val parDelta: Int,
) {
  /**
   * Returns `true` if scoring [points] in [category] would clinch the `+35` Upper Bonus right now
   * (i.e. bonus is not yet clinched, [category] is an open upper box, and adding [points] reaches
   * `63+`).
   */
  fun wouldClinch(
    category: YahtzeeCategory,
    points: Int,
  ): Boolean =
    !isClinched &&
      category in openUpperCategories &&
      currentUpperSubtotal + points >= YahtzeeRules.UPPER_BONUS_THRESHOLD

  companion object {
    private const val PAR_DICE_PER_UPPER_FACE = 3
    private const val REALISTIC_FOUR_OF_A_KIND_SLOTS = 2

    fun analyze(card: PlayerScorecard): UpperBonusPace {
      val currentUpperSubtotal = card.upperSubtotal
      val pointsNeeded = card.pointsToUpperBonus
      val isClinched = currentUpperSubtotal >= YahtzeeRules.UPPER_BONUS_THRESHOLD
      val openUpperCategories =
        YahtzeeCategory.upperCategories.filterTo(LinkedHashSet()) { card.isOpen(it) }

      val maxRemainingUpperPoints = openUpperCategories.sumOf {
        YahtzeeRules.DICE_COUNT * requireNotNull(it.faceValue)
      }

      // Realistic strong upper finish: 3× par on every remaining open upper box plus an extra die
      // (4×) on up to the two highest open faces, without assuming 5-of-a-kinds or 4-of-a-kinds
      // across every remaining face simultaneously.
      val parRemainingUpperPoints = openUpperCategories.sumOf {
        PAR_DICE_PER_UPPER_FACE * requireNotNull(it.faceValue)
      }
      val realisticUpsidePoints =
        openUpperCategories
          .map { requireNotNull(it.faceValue) }
          .sortedDescending()
          .take(REALISTIC_FOUR_OF_A_KIND_SLOTS)
          .sum()
      val realisticRemainingUpperPoints = parRemainingUpperPoints + realisticUpsidePoints

      val parDelta =
        YahtzeeCategory.upperCategories.sumOf { category ->
          val scored = card.scores[category] ?: return@sumOf 0
          scored - PAR_DICE_PER_UPPER_FACE * requireNotNull(category.faceValue)
        }

      return UpperBonusPace(
        currentUpperSubtotal = currentUpperSubtotal,
        pointsNeeded = pointsNeeded,
        isClinched = isClinched,
        openUpperCategories = openUpperCategories,
        maxRemainingUpperPoints = maxRemainingUpperPoints,
        realisticRemainingUpperPoints = realisticRemainingUpperPoints,
        isMathematicallyReachable = !isClinched && pointsNeeded <= maxRemainingUpperPoints,
        isRealisticallyReachable = !isClinched && pointsNeeded <= realisticRemainingUpperPoints,
        parDelta = parDelta,
      )
    }
  }
}
