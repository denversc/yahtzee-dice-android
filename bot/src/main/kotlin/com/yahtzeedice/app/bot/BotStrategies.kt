package com.yahtzeedice.app.bot

import com.yahtzeedice.app.engine.BotIntelligence
import com.yahtzeedice.app.engine.PlayerScorecard
import kotlin.random.Random

/**
 * Registry mapping each [BotIntelligence] tier (and optional seat [BotProfile]) to its
 * [BotStrategy] implementation, plus tier-agnostic profile assignment and serialization helpers.
 */
object BotStrategies : BotStrategyResolver {
  private val TEMPERAMENT_TIERS: List<BotIntelligence> =
    listOf(BotIntelligence.INTERMEDIATE, BotIntelligence.ADVANCED)

  private val intermediateByTemperament: Map<BotTemperament, IntermediateBotStrategy> =
    BotTemperament.entries.associateWith(::IntermediateBotStrategy)

  private val advancedByTemperament: Map<BotTemperament, AdvancedBotStrategy> =
    BotTemperament.entries.associateWith(::AdvancedBotStrategy)

  /**
   * Returns the [BotStrategy] for [intelligence] and optional seat [profile].
   *
   * `EXPERT` routes to [ExpertBotStrategy.DEFAULT] (unified neural policy with no seat
   * [BotProfile]).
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
          (profile as? BotProfile.Temperament)?.temperament ?: BotTemperament.BALANCED
        intermediateByTemperament.getValue(temperament)
      }
      BotIntelligence.ADVANCED -> {
        val temperament =
          (profile as? BotProfile.Temperament)?.temperament ?: BotTemperament.BALANCED
        advancedByTemperament.getValue(temperament)
      }
      BotIntelligence.EXPERT -> ExpertBotStrategy.DEFAULT
    }

  /**
   * Assigns seat [BotProfile]s for all bots in [players] whose tier uses profiles, preserving any
   * valid entries already present in [existing].
   *
   * Temperaments are dealt independently without replacement per temperament-backed tier
   * ([BotIntelligence.INTERMEDIATE] and [BotIntelligence.ADVANCED]) so mixed tables each receive
   * unique temperaments within their tier.
   */
  fun assignProfiles(
    players: List<PlayerScorecard>,
    existing: Map<Int, BotProfile> = emptyMap(),
    random: Random = Random.Default,
  ): Map<Int, BotProfile> {
    val existingTemperaments = buildMap {
      for ((index, profile) in existing) {
        if (profile is BotProfile.Temperament) {
          put(index, profile.temperament)
        }
      }
    }
    val byIndex = LinkedHashMap<Int, BotProfile>()
    for (tier in TEMPERAMENT_TIERS) {
      val assigned =
        BotTemperament.assignForPlayers(
          players = players,
          tier = tier,
          existing = existingTemperaments,
          random = random,
        )
      for ((index, temperament) in assigned) {
        byIndex[index] = BotProfile.Temperament(temperament)
      }
    }
    return buildMap(byIndex.size) {
      for (index in players.indices) {
        byIndex[index]?.let { put(index, it) }
      }
    }
  }

  /** Encodes [profile] into a stable persistence token. */
  fun encodeProfile(profile: BotProfile): String =
    when (profile) {
      is BotProfile.Temperament -> profile.temperament.name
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
      BotIntelligence.INTERMEDIATE,
      BotIntelligence.ADVANCED ->
        BotTemperament.entries.firstOrNull { it.name == token }?.let(BotProfile::Temperament)
      BotIntelligence.MONKEY,
      BotIntelligence.BEGINNER,
      BotIntelligence.EXPERT -> null
    }
}
