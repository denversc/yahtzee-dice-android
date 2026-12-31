package com.yahtzeedice.app.bot

import com.yahtzeedice.app.engine.YahtzeeCategory

/**
 * Policy parameters defining a [BeginnerPersonality]'s play-style tendencies across early stopping,
 * positive tie-breaking, zero-sacrifice priorities, and hold preferences.
 */
internal data class BeginnerPersonalityProfile(
  val earlyStopsSmallStraightWithLargeOpen: Boolean = false,
  val positiveTieBreakOrder: List<YahtzeeCategory> = SPECIFICITY_TIE_BREAK_ORDER,
  val zeroSacrificeBands: List<List<YahtzeeCategory>> = DEFAULT_ZERO_SACRIFICE_BANDS,
  val prefersHighPairOverTwoPairOnRoll1Yahtzee: Boolean = false,
  val prefersOpenHighUpperPairOverTwoPair: Boolean = false,
  val maxPairFaceYieldedToThreeStraight: Int = 0,
  val maxPairFaceYieldedToSix: Int = 0,
) {
  companion object {
    val SPECIFICITY_TIE_BREAK_ORDER: List<YahtzeeCategory> =
      listOf(
        YahtzeeCategory.YAHTZEE,
        YahtzeeCategory.LARGE_STRAIGHT,
        YahtzeeCategory.SMALL_STRAIGHT,
        YahtzeeCategory.FULL_HOUSE,
        YahtzeeCategory.FOUR_OF_A_KIND,
        YahtzeeCategory.THREE_OF_A_KIND,
        YahtzeeCategory.SIXES,
        YahtzeeCategory.FIVES,
        YahtzeeCategory.FOURS,
        YahtzeeCategory.THREES,
        YahtzeeCategory.TWOS,
        YahtzeeCategory.ONES,
        YahtzeeCategory.CHANCE,
      )

    val UPPER_HUNTER_TIE_BREAK_ORDER: List<YahtzeeCategory> =
      listOf(
        YahtzeeCategory.YAHTZEE,
        YahtzeeCategory.LARGE_STRAIGHT,
        YahtzeeCategory.SMALL_STRAIGHT,
        YahtzeeCategory.FULL_HOUSE,
        YahtzeeCategory.SIXES,
        YahtzeeCategory.FIVES,
        YahtzeeCategory.FOURS,
        YahtzeeCategory.THREES,
        YahtzeeCategory.TWOS,
        YahtzeeCategory.ONES,
        YahtzeeCategory.FOUR_OF_A_KIND,
        YahtzeeCategory.THREE_OF_A_KIND,
        YahtzeeCategory.CHANCE,
      )

    val DEFAULT_ZERO_SACRIFICE_BANDS: List<List<YahtzeeCategory>> =
      listOf(
        listOf(YahtzeeCategory.ONES, YahtzeeCategory.TWOS),
        listOf(YahtzeeCategory.YAHTZEE),
        listOf(YahtzeeCategory.THREES),
        listOf(YahtzeeCategory.LARGE_STRAIGHT, YahtzeeCategory.FOUR_OF_A_KIND),
        listOf(YahtzeeCategory.FOURS),
        listOf(YahtzeeCategory.SMALL_STRAIGHT, YahtzeeCategory.FULL_HOUSE),
        listOf(YahtzeeCategory.FIVES),
        listOf(YahtzeeCategory.THREE_OF_A_KIND),
        listOf(YahtzeeCategory.SIXES),
        listOf(YahtzeeCategory.CHANCE),
      )

    val SAFE_SCORER_ZERO_SACRIFICE_BANDS: List<List<YahtzeeCategory>> =
      listOf(
        listOf(YahtzeeCategory.YAHTZEE, YahtzeeCategory.LARGE_STRAIGHT),
        listOf(YahtzeeCategory.FOUR_OF_A_KIND),
        listOf(YahtzeeCategory.ONES, YahtzeeCategory.TWOS),
        listOf(YahtzeeCategory.THREES),
        listOf(YahtzeeCategory.SMALL_STRAIGHT, YahtzeeCategory.FULL_HOUSE),
        listOf(YahtzeeCategory.FOURS),
        listOf(YahtzeeCategory.FIVES),
        listOf(YahtzeeCategory.THREE_OF_A_KIND),
        listOf(YahtzeeCategory.SIXES),
        listOf(YahtzeeCategory.CHANCE),
      )

    val YAHTZEE_DREAMER_ZERO_SACRIFICE_BANDS: List<List<YahtzeeCategory>> =
      listOf(
        listOf(YahtzeeCategory.ONES, YahtzeeCategory.TWOS),
        listOf(YahtzeeCategory.THREES),
        listOf(YahtzeeCategory.LARGE_STRAIGHT, YahtzeeCategory.FOUR_OF_A_KIND),
        listOf(YahtzeeCategory.FOURS),
        listOf(YahtzeeCategory.SMALL_STRAIGHT, YahtzeeCategory.FULL_HOUSE),
        listOf(YahtzeeCategory.FIVES),
        listOf(YahtzeeCategory.THREE_OF_A_KIND),
        listOf(YahtzeeCategory.YAHTZEE),
        listOf(YahtzeeCategory.SIXES),
        listOf(YahtzeeCategory.CHANCE),
      )

    val UPPER_HUNTER_ZERO_SACRIFICE_BANDS: List<List<YahtzeeCategory>> =
      listOf(
        listOf(YahtzeeCategory.ONES, YahtzeeCategory.TWOS),
        listOf(YahtzeeCategory.YAHTZEE),
        listOf(YahtzeeCategory.THREES),
        listOf(YahtzeeCategory.LARGE_STRAIGHT, YahtzeeCategory.FOUR_OF_A_KIND),
        listOf(YahtzeeCategory.SMALL_STRAIGHT, YahtzeeCategory.FULL_HOUSE),
        listOf(YahtzeeCategory.THREE_OF_A_KIND),
        listOf(YahtzeeCategory.FOURS),
        listOf(YahtzeeCategory.FIVES),
        listOf(YahtzeeCategory.SIXES),
        listOf(YahtzeeCategory.CHANCE),
      )

    private val BALANCED_PROFILE = BeginnerPersonalityProfile()
    private val STRAIGHT_FAN_PROFILE =
      BeginnerPersonalityProfile(maxPairFaceYieldedToThreeStraight = 3)
    private val SAFE_SCORER_PROFILE =
      BeginnerPersonalityProfile(
        earlyStopsSmallStraightWithLargeOpen = true,
        zeroSacrificeBands = SAFE_SCORER_ZERO_SACRIFICE_BANDS,
      )
    private val YAHTZEE_DREAMER_PROFILE =
      BeginnerPersonalityProfile(
        zeroSacrificeBands = YAHTZEE_DREAMER_ZERO_SACRIFICE_BANDS,
        prefersHighPairOverTwoPairOnRoll1Yahtzee = true,
      )
    private val UPPER_HUNTER_PROFILE =
      BeginnerPersonalityProfile(
        positiveTieBreakOrder = UPPER_HUNTER_TIE_BREAK_ORDER,
        zeroSacrificeBands = UPPER_HUNTER_ZERO_SACRIFICE_BANDS,
        prefersOpenHighUpperPairOverTwoPair = true,
      )
    private val HIGH_ROLLER_PROFILE = BeginnerPersonalityProfile(maxPairFaceYieldedToSix = 2)

    fun forPersonality(personality: BeginnerPersonality): BeginnerPersonalityProfile =
      when (personality) {
        BeginnerPersonality.BALANCED -> BALANCED_PROFILE
        BeginnerPersonality.STRAIGHT_FAN -> STRAIGHT_FAN_PROFILE
        BeginnerPersonality.SAFE_SCORER -> SAFE_SCORER_PROFILE
        BeginnerPersonality.YAHTZEE_DREAMER -> YAHTZEE_DREAMER_PROFILE
        BeginnerPersonality.UPPER_HUNTER -> UPPER_HUNTER_PROFILE
        BeginnerPersonality.HIGH_ROLLER -> HIGH_ROLLER_PROFILE
      }
  }
}
