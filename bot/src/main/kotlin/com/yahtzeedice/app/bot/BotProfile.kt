package com.yahtzeedice.app.bot

import com.yahtzeedice.app.engine.BotIntelligence

/**
 * Tier-specific seat profile carried alongside a bot player's [BotIntelligence] tier (for example,
 * a [BotTemperament] for [BotIntelligence.INTERMEDIATE] or [BotIntelligence.ADVANCED] seats).
 *
 * Kept tier-agnostic at the API boundary so `:app` can persist, assign, and pass profiles without
 * coupling to tier-specific implementations.
 */
sealed interface BotProfile {
  /** Risk-temperament profile for temperament-backed bot seats (`INTERMEDIATE`, `ADVANCED`). */
  data class Temperament(val temperament: BotTemperament) : BotProfile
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
