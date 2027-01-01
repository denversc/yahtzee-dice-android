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

/**
 * Semantic intent behind a [BotDecision], allowing the UI to telegraph what the bot is aiming for
 * or celebrating without coupling `:bot` to user-facing prose.
 */
sealed interface BotIntent {
  data object ChaseYahtzee : BotIntent

  data object ChaseLargeStraight : BotIntent

  data object ChaseFullHouse : BotIntent

  data object ChaseStraight : BotIntent

  data class KeepFace(val face: Int) : BotIntent {
    init {
      require(face in 1..6) { "Die face must be in 1..6, got $face" }
    }
  }

  data object KeepHighDice : BotIntent

  data object ChaseChance : BotIntent

  data object BoostKickers : BotIntent

  data object RerollAll : BotIntent

  data object ScoreYahtzee : BotIntent

  data object ScoreLargeStraight : BotIntent

  data object ScoreFullHouse : BotIntent

  data class ScratchZero(val category: YahtzeeCategory) : BotIntent

  data class ChaseUpperBonus(val face: Int) : BotIntent {
    init {
      require(face in 1..6) { "Die face must be in 1..6, got $face" }
    }
  }

  data object ClinchUpperBonus : BotIntent

  data class SmartDump(val category: YahtzeeCategory) : BotIntent

  data object ComebackSwing : BotIntent

  data object ProtectLead : BotIntent

  data class BreakFullHouse(val face: Int) : BotIntent {
    init {
      require(face in 1..6) { "Die face must be in 1..6, got $face" }
    }
  }

  data object SealWin : BotIntent

  data object BreakSmallStraight : BotIntent
}

/** Action chosen by a [BotStrategy] after a roll has landed. */
sealed interface BotDecision {
  val pacing: BotDecisionPacing
  val intent: BotIntent?

  /**
   * Set the held flags to [targetHeld] (`true` = held, `false` = rerolled) and roll again.
   *
   * [targetHeld] must have length [YahtzeeRules.DICE_COUNT] and leave at least one die unheld so a
   * reroll always changes at least one die.
   */
  data class HoldAndRoll(
    val targetHeld: List<Boolean>,
    override val pacing: BotDecisionPacing = BotDecisionPacing.ROUTINE,
    override val intent: BotIntent? = null,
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
    override val intent: BotIntent? = null,
  ) : BotDecision
}
