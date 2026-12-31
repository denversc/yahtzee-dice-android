package com.yahtzeedice.app.bot

import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeGameState
import com.yahtzeedice.app.engine.YahtzeeRules
import kotlin.random.Random

/**
 * Baseline random bot strategy ("Monkey").
 *
 * Behavior:
 * - Stops after 1, 2, or 3 rolls with equal 1/3 probability using stateless conditional stop odds
 *   (1/3 after roll 1, 1/2 after roll 2, and always after roll 3) — except if every open category
 *   currently scores zero while rolls remain (`rollCount < 3`), in which case it must roll again
 *   instead of prematurely accepting zero.
 * - When continuing to roll (including forced zero-avoidance re-rolls), samples a non-full hold
 *   bitmask uniformly across `0 until (1 shl DICE_COUNT) - 1` (31 outcomes), guaranteeing at least
 *   one die remains unheld in a single RNG draw.
 * - When scoring, picks uniformly at random among open categories with a positive score, falling
 *   back to a uniform pick across all open categories only when every open category scores zero.
 */
object MonkeyBotStrategy : BotStrategy {
  private const val NON_FULL_HOLD_MASK_COUNT = (1 shl YahtzeeRules.DICE_COUNT) - 1

  override fun decide(
    state: YahtzeeGameState,
    random: Random,
  ): BotDecision {
    val context = validateTurnContext(state)

    val hasPositiveScore = context.eligibleScores.values.any { it > 0 }
    val mustScoreNow = context.rollCount >= YahtzeeRules.MAX_ROLLS_PER_TURN
    if (mustScoreNow || (hasPositiveScore && shouldStopRolling(context.rollCount, random))) {
      return BotDecision.Score(chooseCategory(context.eligibleScores, random))
    }

    val mask = random.nextInt(NON_FULL_HOLD_MASK_COUNT)
    val targetHeld = List(YahtzeeRules.DICE_COUNT) { i -> (mask and (1 shl i)) != 0 }
    return BotDecision.HoldAndRoll(targetHeld)
  }

  private fun shouldStopRolling(
    rollCount: Int,
    random: Random,
  ): Boolean = random.nextInt(YahtzeeRules.MAX_ROLLS_PER_TURN - rollCount + 1) == 0

  private fun chooseCategory(
    eligibleScores: Map<YahtzeeCategory, Int>,
    random: Random,
  ): YahtzeeCategory {
    val positiveCategories = eligibleScores.entries.filter { it.value > 0 }.map { it.key }
    val candidates = positiveCategories.ifEmpty { eligibleScores.keys.toList() }
    return candidates[random.nextInt(candidates.size)]
  }
}
