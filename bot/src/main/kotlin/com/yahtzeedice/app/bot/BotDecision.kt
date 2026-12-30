package com.yahtzeedice.app.bot

import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeRules

/** Action chosen by a [BotStrategy] after a roll has landed. */
sealed interface BotDecision {
  /**
   * Set the held flags to [targetHeld] (`true` = held, `false` = rerolled) and roll again.
   *
   * [targetHeld] must have length [YahtzeeRules.DICE_COUNT] and leave at least one die unheld so a
   * reroll always changes at least one die.
   */
  data class HoldAndRoll(
    val targetHeld: List<Boolean>,
  ) : BotDecision {
    init {
      require(targetHeld.size == YahtzeeRules.DICE_COUNT) {
        "Expected ${YahtzeeRules.DICE_COUNT} hold flags, got ${targetHeld.size}"
      }
      require(targetHeld.any { !it }) { "At least one die must be unheld when rolling again" }
    }
  }

  /** Commit the current dice to [category] on the active player's scorecard. */
  data class Score(
    val category: YahtzeeCategory,
  ) : BotDecision
}
