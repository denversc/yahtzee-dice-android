package com.yahtzeedice.app.bot

import com.yahtzeedice.app.engine.GamePhase
import com.yahtzeedice.app.engine.PlayerScorecard
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeGameState
import com.yahtzeedice.app.engine.YahtzeeRules

/** Pre-validated snapshot of the active bot turn shared across `:bot` strategies. */
internal data class BotTurnContext(
  val player: PlayerScorecard,
  val dice: List<Int>,
  val held: List<Boolean>,
  val rollCount: Int,
  val eligibleScores: Map<YahtzeeCategory, Int>,
  val openCategories: Set<YahtzeeCategory>,
  val faceCounts: Map<Int, Int>,
)

/**
 * Validates all [BotStrategy.decide] preconditions for [state] and builds a [BotTurnContext] with
 * precomputed eligible scores and die-face frequencies.
 */
internal fun validateTurnContext(state: YahtzeeGameState): BotTurnContext {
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
  return BotTurnContext(
    player = player,
    dice = state.dice,
    held = state.held,
    rollCount = state.rollCount,
    eligibleScores = eligibleScores,
    openCategories = eligibleScores.keys,
    faceCounts = state.dice.groupingBy { it }.eachCount(),
  )
}

internal fun hasUpperKindOrYahtzee(
  face: Int,
  open: Set<YahtzeeCategory>,
): Boolean =
  YahtzeeCategory.forFace(face) in open ||
    YahtzeeCategory.THREE_OF_A_KIND in open ||
    YahtzeeCategory.FOUR_OF_A_KIND in open ||
    YahtzeeCategory.YAHTZEE in open

internal fun hasAnyMultipleCategory(
  face: Int,
  open: Set<YahtzeeCategory>,
): Boolean = hasUpperKindOrYahtzee(face, open) || YahtzeeCategory.FULL_HOUSE in open
