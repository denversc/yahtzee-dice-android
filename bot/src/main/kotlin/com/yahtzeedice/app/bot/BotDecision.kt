package com.yahtzeedice.app.bot

import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeRules

/**
 * Dramatic pacing weight attached to a [BotDecision] so the UI turn runner can add brief suspense
 * beats on high-stakes rerolls, jackpot scores, or forced zero scratches while keeping routine
 * turns brisk.
 */
enum class BotDecisionPacing {
  ROUTINE,
  MODERATE,
  HIGH,
  PEAK,
}

/** Action chosen by a [BotStrategy] after a roll has landed. */
sealed interface BotDecision {
  val pacing: BotDecisionPacing

  /**
   * Set the held flags to [targetHeld] (`true` = held, `false` = rerolled) and roll again.
   *
   * [targetHeld] must have length [YahtzeeRules.DICE_COUNT] and leave at least one die unheld so a
   * reroll always changes at least one die.
   */
  data class HoldAndRoll(
    val targetHeld: List<Boolean>,
    override val pacing: BotDecisionPacing = BotDecisionPacing.ROUTINE,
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
    override val pacing: BotDecisionPacing = BotDecisionPacing.ROUTINE,
  ) : BotDecision
}
