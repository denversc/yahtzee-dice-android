package com.yahtzeedice.app.bot

import com.yahtzeedice.app.engine.YahtzeeCategory

/**
 * Attitude toward a guaranteed tied finish on Round 13 (`turnsRemaining == 1`) when a reroll could
 * upgrade to an outright win (`+1` or more) at the risk of dropping below the target score.
 */
internal enum class FinalTurnTieAttitude {
  /** Lock in the guaranteed shared tie rather than risking a loss. */
  LOCK_TIE,

  /** Lock in the tie unless a high-probability upgrade is immediately available. */
  HIGH_ODDS_UPGRADE_ONLY,

  /** Swing for an outright win whenever a realistic upgrade box is open. */
  PUSH_FOR_WIN,
}

/**
 * Subtle, skill-neutral policy tuning parameters for an [IntermediateTemperament].
 *
 * Positive [comebackMarginBias] and [protectLeadMarginBias] values make the bot enter
 * [ScoreboardMode.COMEBACK_SWING] or [ScoreboardMode.PROTECT_LEAD] more readily; negative values
 * raise the bar before shifting out of [ScoreboardMode.NEUTRAL].
 */
internal data class IntermediateTemperamentProfile(
  val upperBonusWeight: Float = 1.0f,
  val chanceVoluntaryThreshold: Int = 22,
  val lateGameActivationTurns: Int = 4,
  val comebackMarginBias: Int = 0,
  val protectLeadMarginBias: Int = 0,
  val finalTurnTieAttitude: FinalTurnTieAttitude = FinalTurnTieAttitude.HIGH_ODDS_UPGRADE_ONLY,
) {
  init {
    require(upperBonusWeight > 0f) { "upperBonusWeight must be positive, got $upperBonusWeight" }
    require(chanceVoluntaryThreshold in 5..30) {
      "chanceVoluntaryThreshold must be in 5..30, got $chanceVoluntaryThreshold"
    }
    require(lateGameActivationTurns in 1..YahtzeeCategory.entries.size) {
      "lateGameActivationTurns must be in 1..${YahtzeeCategory.entries.size}, got $lateGameActivationTurns"
    }
  }

  companion object {
    private val BALANCED_PROFILE = IntermediateTemperamentProfile()

    private val AGGRESSIVE_PROFILE =
      IntermediateTemperamentProfile(
        upperBonusWeight = 1.0f,
        chanceVoluntaryThreshold = 23,
        lateGameActivationTurns = 5,
        comebackMarginBias = 3,
        protectLeadMarginBias = -4,
        finalTurnTieAttitude = FinalTurnTieAttitude.PUSH_FOR_WIN,
      )

    private val CONSERVATIVE_PROFILE =
      IntermediateTemperamentProfile(
        upperBonusWeight = 1.0f,
        chanceVoluntaryThreshold = 20,
        lateGameActivationTurns = 5,
        comebackMarginBias = -2,
        protectLeadMarginBias = 5,
        finalTurnTieAttitude = FinalTurnTieAttitude.LOCK_TIE,
      )

    private val BONUS_MINDED_PROFILE =
      IntermediateTemperamentProfile(
        upperBonusWeight = 1.25f,
        chanceVoluntaryThreshold = 22,
        lateGameActivationTurns = 4,
        comebackMarginBias = 0,
        protectLeadMarginBias = 0,
        finalTurnTieAttitude = FinalTurnTieAttitude.HIGH_ODDS_UPGRADE_ONLY,
      )

    fun forTemperament(temperament: IntermediateTemperament): IntermediateTemperamentProfile =
      when (temperament) {
        IntermediateTemperament.BALANCED -> BALANCED_PROFILE
        IntermediateTemperament.AGGRESSIVE -> AGGRESSIVE_PROFILE
        IntermediateTemperament.CONSERVATIVE -> CONSERVATIVE_PROFILE
        IntermediateTemperament.BONUS_MINDED -> BONUS_MINDED_PROFILE
      }
  }
}
