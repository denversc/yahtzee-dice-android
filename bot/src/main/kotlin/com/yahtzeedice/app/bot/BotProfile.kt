package com.yahtzeedice.app.bot

import com.yahtzeedice.app.engine.BotIntelligence

/**
 * Tier-specific seat profile carried alongside a bot player's [BotIntelligence] tier (for example,
 * a [BeginnerPersonality] for a [BotIntelligence.BEGINNER] seat).
 *
 * Kept tier-agnostic at the API boundary so `:app` can persist, assign, and pass profiles without
 * coupling to tier-specific implementations.
 */
sealed interface BotProfile {
  /** Play-style profile for a [BotIntelligence.BEGINNER] seat. */
  data class Beginner(val personality: BeginnerPersonality) : BotProfile

  /** Risk-temperament profile for a [BotIntelligence.INTERMEDIATE] seat. */
  data class Intermediate(val temperament: IntermediateTemperament) : BotProfile
}

/**
 * Resolves a [BotStrategy] for a given [BotIntelligence] tier and optional seat [BotProfile].
 *
 * Injectable as a SAM interface so callers and tests can substitute custom strategy routing.
 */
fun interface BotStrategyResolver {
  fun resolve(
    intelligence: BotIntelligence,
    profile: BotProfile?,
  ): BotStrategy

  /** Resolves the default strategy for [intelligence] with no seat profile. */
  fun resolve(intelligence: BotIntelligence): BotStrategy = resolve(intelligence, profile = null)
}
