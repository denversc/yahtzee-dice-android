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
 * Late-game scoreboard threshold configuration consumed by [BotScoreboardAnalyzer].
 *
 * Positive [comebackMarginBias] and [protectLeadMarginBias] values make the bot enter
 * [ScoreboardMode.COMEBACK_SWING] or [ScoreboardMode.PROTECT_LEAD] more readily; negative values
 * raise the bar before shifting out of [ScoreboardMode.NEUTRAL].
 */
internal interface BotScoreboardConfig {
  val lateGameActivationTurns: Int
  val comebackMarginBias: Int
  val protectLeadMarginBias: Int
  val finalTurnTieAttitude: FinalTurnTieAttitude
}

/**
 * Subtle, skill-neutral policy tuning parameters for a [BotTemperament].
 *
 * Implements [BotScoreboardConfig] for shared late-game scoreboard evaluation while providing
 * tier-specific factories (such as [forIntermediate]).
 */
internal data class BotTemperamentProfile(
  val upperBonusWeight: Float = 1.0f,
  val chanceVoluntaryThreshold: Int = 19,
  override val lateGameActivationTurns: Int = 4,
  override val comebackMarginBias: Int = 0,
  override val protectLeadMarginBias: Int = 0,
  override val finalTurnTieAttitude: FinalTurnTieAttitude =
    FinalTurnTieAttitude.HIGH_ODDS_UPGRADE_ONLY,
) : BotScoreboardConfig {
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
    private val INTERMEDIATE_BALANCED_PROFILE = BotTemperamentProfile()

    private val INTERMEDIATE_AGGRESSIVE_PROFILE =
      BotTemperamentProfile(
        upperBonusWeight = 1.0f,
        chanceVoluntaryThreshold = 20,
        lateGameActivationTurns = 5,
        comebackMarginBias = 3,
        protectLeadMarginBias = -4,
        finalTurnTieAttitude = FinalTurnTieAttitude.PUSH_FOR_WIN,
      )

    private val INTERMEDIATE_CONSERVATIVE_PROFILE =
      BotTemperamentProfile(
        upperBonusWeight = 1.0f,
        chanceVoluntaryThreshold = 18,
        lateGameActivationTurns = 5,
        comebackMarginBias = -2,
        protectLeadMarginBias = 5,
        finalTurnTieAttitude = FinalTurnTieAttitude.LOCK_TIE,
      )

    private val INTERMEDIATE_BONUS_MINDED_PROFILE =
      BotTemperamentProfile(
        upperBonusWeight = 1.25f,
        chanceVoluntaryThreshold = 19,
        lateGameActivationTurns = 4,
        comebackMarginBias = 0,
        protectLeadMarginBias = 0,
        finalTurnTieAttitude = FinalTurnTieAttitude.HIGH_ODDS_UPGRADE_ONLY,
      )

    fun forIntermediate(temperament: BotTemperament): BotTemperamentProfile =
      when (temperament) {
        BotTemperament.BALANCED -> INTERMEDIATE_BALANCED_PROFILE
        BotTemperament.AGGRESSIVE -> INTERMEDIATE_AGGRESSIVE_PROFILE
        BotTemperament.CONSERVATIVE -> INTERMEDIATE_CONSERVATIVE_PROFILE
        BotTemperament.BONUS_MINDED -> INTERMEDIATE_BONUS_MINDED_PROFILE
      }
  }
}
