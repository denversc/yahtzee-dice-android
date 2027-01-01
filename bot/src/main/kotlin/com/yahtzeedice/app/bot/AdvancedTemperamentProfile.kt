package com.yahtzeedice.app.bot

import com.yahtzeedice.app.engine.YahtzeeCategory

/**
 * Advanced-tier policy tuning parameters for a [BotTemperament].
 *
 * Implements [BotScoreboardConfig] so [BotScoreboardAnalyzer] reuses the shared `LateGame`
 * scoreboard window, margin biases, and [FinalTurnTieAttitude] semantics while layering tighter
 * `Chance` discipline, stronger Upper Bonus weighting, and subtle `BreakFullHouse` Roll 2 tuning
 * for [AdvancedBotStrategy].
 */
internal data class AdvancedTemperamentProfile(
  val upperBonusWeight: Float = 1.15f,
  val chanceVoluntaryThreshold: Int = 23,
  val allowRoll2BreakFullHouseForKindAndYahtzee: Boolean = false,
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

  /** Whether this profile represents a bonus-focused temperament leaning harder into `+35`. */
  val isBonusMinded: Boolean
    get() = upperBonusWeight > BONUS_MINDED_WEIGHT_THRESHOLD

  companion object {
    internal const val BONUS_MINDED_WEIGHT_THRESHOLD = 1.2f

    private val ADVANCED_BALANCED_PROFILE = AdvancedTemperamentProfile()

    private val ADVANCED_AGGRESSIVE_PROFILE =
      AdvancedTemperamentProfile(
        upperBonusWeight = 1.15f,
        chanceVoluntaryThreshold = 24,
        allowRoll2BreakFullHouseForKindAndYahtzee = true,
        lateGameActivationTurns = 5,
        comebackMarginBias = 3,
        protectLeadMarginBias = -4,
        finalTurnTieAttitude = FinalTurnTieAttitude.PUSH_FOR_WIN,
      )

    private val ADVANCED_CONSERVATIVE_PROFILE =
      AdvancedTemperamentProfile(
        upperBonusWeight = 1.15f,
        chanceVoluntaryThreshold = 21,
        allowRoll2BreakFullHouseForKindAndYahtzee = false,
        lateGameActivationTurns = 5,
        comebackMarginBias = -2,
        protectLeadMarginBias = 5,
        finalTurnTieAttitude = FinalTurnTieAttitude.LOCK_TIE,
      )

    private val ADVANCED_BONUS_MINDED_PROFILE =
      AdvancedTemperamentProfile(
        upperBonusWeight = 1.40f,
        chanceVoluntaryThreshold = 23,
        allowRoll2BreakFullHouseForKindAndYahtzee = false,
        lateGameActivationTurns = 4,
        comebackMarginBias = 0,
        protectLeadMarginBias = 0,
        finalTurnTieAttitude = FinalTurnTieAttitude.HIGH_ODDS_UPGRADE_ONLY,
      )

    fun forAdvanced(temperament: BotTemperament): AdvancedTemperamentProfile =
      when (temperament) {
        BotTemperament.BALANCED -> ADVANCED_BALANCED_PROFILE
        BotTemperament.AGGRESSIVE -> ADVANCED_AGGRESSIVE_PROFILE
        BotTemperament.CONSERVATIVE -> ADVANCED_CONSERVATIVE_PROFILE
        BotTemperament.BONUS_MINDED -> ADVANCED_BONUS_MINDED_PROFILE
      }
  }
}
