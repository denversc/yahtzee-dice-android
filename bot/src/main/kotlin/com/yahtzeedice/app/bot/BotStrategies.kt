package com.yahtzeedice.app.bot

import com.yahtzeedice.app.engine.BotIntelligence
import com.yahtzeedice.app.engine.PlayerScorecard
import kotlin.random.Random

/**
 * Registry mapping each [BotIntelligence] tier (and optional seat [BotProfile]) to its
 * [BotStrategy] implementation, plus tier-agnostic profile assignment and serialization helpers.
 */
object BotStrategies : BotStrategyResolver {
  private val intermediateByTemperament: Map<IntermediateTemperament, IntermediateBotStrategy> =
    IntermediateTemperament.entries.associateWith(::IntermediateBotStrategy)

  /**
   * Returns the [BotStrategy] for [intelligence] and optional seat [profile].
   *
   * `ADVANCED` and `EXPERT` currently route to [MonkeyBotStrategy] until their dedicated strategies
   * are implemented.
   */
  override fun resolve(
    intelligence: BotIntelligence,
    profile: BotProfile?,
  ): BotStrategy =
    when (intelligence) {
      BotIntelligence.MONKEY -> MonkeyBotStrategy
      BotIntelligence.BEGINNER -> BeginnerBotStrategy
      BotIntelligence.INTERMEDIATE -> {
        val temperament =
          (profile as? BotProfile.Intermediate)?.temperament ?: IntermediateTemperament.BALANCED
        intermediateByTemperament.getValue(temperament)
      }
      BotIntelligence.ADVANCED -> MonkeyBotStrategy
      BotIntelligence.EXPERT -> MonkeyBotStrategy
    }

  /**
   * Assigns seat [BotProfile]s for all bots in [players] whose tier uses profiles, preserving any
   * valid entries already present in [existing].
   */
  fun assignProfiles(
    players: List<PlayerScorecard>,
    existing: Map<Int, BotProfile> = emptyMap(),
    random: Random = Random.Default,
  ): Map<Int, BotProfile> {
    val existingIntermediate = buildMap {
      for ((index, profile) in existing) {
        if (profile is BotProfile.Intermediate) {
          put(index, profile.temperament)
        }
      }
    }
    val intermediateProfiles =
      IntermediateTemperament.assignForPlayers(
        players = players,
        existing = existingIntermediate,
        random = random,
      )
    return buildMap(intermediateProfiles.size) {
      for ((index, temperament) in intermediateProfiles) {
        put(index, BotProfile.Intermediate(temperament))
      }
    }
  }

  /** Encodes [profile] into a stable persistence token. */
  fun encodeProfile(profile: BotProfile): String =
    when (profile) {
      is BotProfile.Intermediate -> profile.temperament.name
    }

  /**
   * Decodes a persisted [token] for a seat with [intelligence], returning `null` if [token] is
   * unrecognized or does not belong to [intelligence].
   */
  fun decodeProfile(
    intelligence: BotIntelligence,
    token: String,
  ): BotProfile? =
    when (intelligence) {
      BotIntelligence.INTERMEDIATE ->
        IntermediateTemperament.entries
          .firstOrNull { it.name == token }
          ?.let(BotProfile::Intermediate)
      BotIntelligence.MONKEY,
      BotIntelligence.BEGINNER,
      BotIntelligence.ADVANCED,
      BotIntelligence.EXPERT -> null
    }
}
