package com.yahtzeedice.app.bot

import com.yahtzeedice.app.engine.GamePhase
import com.yahtzeedice.app.engine.YahtzeeGameState
import com.yahtzeedice.app.engine.YahtzeeRules
import kotlin.random.Random

/**
 * Pure decision policy for an automated Yahtzee player.
 *
 * Implementations inspect the current [YahtzeeGameState] after a roll has landed and decide whether
 * to adjust held dice and roll again ([BotDecision.HoldAndRoll]) or commit a scorecard box
 * ([BotDecision.Score]).
 */
fun interface BotStrategy {
  /**
   * Decides the next action for the active player.
   *
   * Preconditions:
   * - `state.phase == `[GamePhase.PLAYING]
   * - `state.rollCount in 1..`[YahtzeeRules.MAX_ROLLS_PER_TURN]
   * - `state.currentPlayer != null` (with at least one open scoring category)
   */
  fun decide(
    state: YahtzeeGameState,
    random: Random,
  ): BotDecision

  /** Decides the next action for the active player using [Random.Default]. */
  fun decide(state: YahtzeeGameState): BotDecision = decide(state, Random.Default)
}
