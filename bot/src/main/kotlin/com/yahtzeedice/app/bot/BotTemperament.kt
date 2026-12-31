package com.yahtzeedice.app.bot

import com.yahtzeedice.app.engine.BotIntelligence
import com.yahtzeedice.app.engine.PlayerScorecard
import kotlin.random.Random

/**
 * Subtle, skill-neutral hidden risk temperaments shared across temperament-backed bot tiers
 * ([BotIntelligence.INTERMEDIATE] and [BotIntelligence.ADVANCED]).
 *
 * Each temperament keeps average scores squarely in its tier's target band while giving multi-bot
 * tables recognizable late-game risk and Upper Bonus tendencies (dealt independently without
 * replacement per tier across up to 4 seats, refilling from a fresh shuffled deck if more than 4
 * seats of that tier are present).
 */
enum class BotTemperament {
  /** Standard Upper Bonus, `Chance`, and late-game scoreboard thresholds for the bot's tier. */
  BALANCED,

  /** Enters comeback swings slightly earlier and pushes for outright wins on final-turn ties. */
  AGGRESSIVE,

  /** Locks down leads slightly earlier and accepts guaranteed shared ties on the final turn. */
  CONSERVATIVE,

  /** Leans slightly harder into securing the `+35` Upper Bonus while it remains reachable. */
  BONUS_MINDED;

  companion object {
    /**
     * Deals shuffled temperaments without replacement to every seat in [players] whose
     * [PlayerScorecard.botIntelligence] equals [tier], refilling from a fresh shuffled deck when
     * more than 4 seats of that tier are present. Preserves any valid entries already present in
     * [existing] for matching seats and ignores seats of other tiers.
     */
    fun assignForPlayers(
      players: List<PlayerScorecard>,
      tier: BotIntelligence,
      existing: Map<Int, BotTemperament> = emptyMap(),
      random: Random = Random.Default,
    ): Map<Int, BotTemperament> {
      val matchingIndices = players.indices.filter { players[it].botIntelligence == tier }
      if (matchingIndices.isEmpty()) return emptyMap()

      val result = LinkedHashMap<Int, BotTemperament>(matchingIndices.size)
      val used = HashSet<BotTemperament>()
      for (index in matchingIndices) {
        val kept = existing[index]
        if (kept != null) {
          result[index] = kept
          used.add(kept)
        }
      }

      val remainingPool = entries.filterNot { it in used }.shuffled(random).toMutableList()
      for (index in matchingIndices) {
        if (index in result) continue
        if (remainingPool.isEmpty()) {
          remainingPool.addAll(entries.shuffled(random))
        }
        result[index] = remainingPool.removeAt(0)
      }
      return result
    }
  }
}
