package com.yahtzeedice.app.bot

import com.yahtzeedice.app.engine.GamePhase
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
 * - When continuing to roll (including forced zero-avoidance re-rolls), independently flips a fair
 *   coin for each die up to [MAX_HOLD_ATTEMPTS] times until at least one die is unheld; if all
 *   attempts yield all dice held, falls back to scoring.
 * - When scoring, picks uniformly at random among open categories with a positive score, falling
 *   back to a uniform pick across all open categories only when every open category scores zero.
 */
object MonkeyBotStrategy : BotStrategy {
  const val MAX_HOLD_ATTEMPTS = 10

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

    val hasPositiveScore = eligibleScores.values.any { it > 0 }
    val mustScoreNow = state.rollCount >= YahtzeeRules.MAX_ROLLS_PER_TURN
    if (mustScoreNow || (hasPositiveScore && shouldStopRolling(state.rollCount, random))) {
      return BotDecision.Score(chooseCategory(eligibleScores, random))
    }

    repeat(MAX_HOLD_ATTEMPTS) {
      val candidateHeld = List(YahtzeeRules.DICE_COUNT) { random.nextBoolean() }
      if (candidateHeld.any { !it }) {
        return BotDecision.HoldAndRoll(candidateHeld)
      }
    }

    return BotDecision.Score(chooseCategory(eligibleScores, random))
  }

  private fun shouldStopRolling(
    rollCount: Int,
    random: Random,
  ): Boolean =
    when {
      rollCount >= YahtzeeRules.MAX_ROLLS_PER_TURN -> true
      rollCount == 1 -> random.nextInt(3) == 0
      rollCount == 2 -> random.nextInt(2) == 0
      else -> true
    }

  private fun chooseCategory(
    eligibleScores: Map<YahtzeeCategory, Int>,
    random: Random,
  ): YahtzeeCategory {
    val positiveCategories = eligibleScores.entries.filter { it.value > 0 }.map { it.key }
    val candidates = positiveCategories.ifEmpty { eligibleScores.keys.toList() }
    return candidates[random.nextInt(candidates.size)]
  }
}
