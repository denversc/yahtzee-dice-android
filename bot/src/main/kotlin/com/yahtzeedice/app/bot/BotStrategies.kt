package com.yahtzeedice.app.bot

import com.yahtzeedice.app.engine.BotIntelligence
import com.yahtzeedice.app.engine.PlayerScorecard
import kotlin.random.Random

/**
 * Registry mapping each [BotIntelligence] tier (and optional seat [BotProfile]) to its
 * [BotStrategy] implementation, plus tier-agnostic profile assignment and serialization helpers.
 */
object BotStrategies : BotStrategyResolver {
  private val beginnerByPersonality: Map<BeginnerPersonality, BeginnerBotStrategy> =
    BeginnerPersonality.entries.associateWith(::BeginnerBotStrategy)

  /**
   * Returns the [BotStrategy] for [intelligence] and optional seat [profile].
   *
   * `INTERMEDIATE` and `EXPERT` currently route to [MonkeyBotStrategy] until their dedicated
   * strategies are implemented.
   */
  override fun resolve(
    intelligence: BotIntelligence,
    profile: BotProfile?,
  ): BotStrategy =
    when (intelligence) {
      BotIntelligence.MONKEY -> MonkeyBotStrategy
      BotIntelligence.BEGINNER -> {
        val personality =
          (profile as? BotProfile.Beginner)?.personality ?: BeginnerPersonality.BALANCED
        beginnerByPersonality.getValue(personality)
      }
      BotIntelligence.INTERMEDIATE -> MonkeyBotStrategy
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
    val existingBeginner = buildMap {
      for ((index, profile) in existing) {
        if (profile is BotProfile.Beginner) {
          put(index, profile.personality)
        }
      }
    }
    return BeginnerPersonality.assignForPlayers(
        players = players,
        existing = existingBeginner,
        random = random,
      )
      .mapValues { (_, personality) -> BotProfile.Beginner(personality) }
  }

  /** Encodes [profile] into a stable persistence token. */
  fun encodeProfile(profile: BotProfile): String =
    when (profile) {
      is BotProfile.Beginner -> profile.personality.name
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
      BotIntelligence.BEGINNER ->
        BeginnerPersonality.entries.firstOrNull { it.name == token }?.let(BotProfile::Beginner)
      BotIntelligence.MONKEY,
      BotIntelligence.INTERMEDIATE,
      BotIntelligence.EXPERT -> null
    }

  /** Compatibility bridge for callers not yet migrated to [resolve] with [BotProfile]. */
  fun forIntelligence(
    intelligence: BotIntelligence,
    beginnerPersonality: BeginnerPersonality = BeginnerPersonality.BALANCED,
  ): BotStrategy =
    resolve(
      intelligence = intelligence,
      profile =
        if (intelligence == BotIntelligence.BEGINNER) {
          BotProfile.Beginner(beginnerPersonality)
        } else {
          null
        },
    )
}
