package com.yahtzeedice.app.bot

import com.yahtzeedice.app.engine.BotIntelligence
import com.yahtzeedice.app.engine.PlayerScorecard
import kotlin.random.Random

/**
 * Subtle, skill-neutral hidden risk temperaments for Intermediate bots.
 *
 * Each temperament keeps average scores squarely in the Intermediate band while giving multi-bot
 * tables recognizable late-game risk and Upper Bonus tendencies (dealt without replacement across
 * up to 4 Intermediate seats, refilling from a fresh shuffled deck if more than 4 are seated).
 */
enum class IntermediateTemperament {
  /** Standard Intermediate Upper Bonus, `Chance`, and late-game scoreboard thresholds. */
  BALANCED,

  /** Enters comeback swings slightly earlier and pushes for outright wins on final-turn ties. */
  AGGRESSIVE,

  /** Locks down leads slightly earlier and accepts guaranteed shared ties on the final turn. */
  CONSERVATIVE,

  /** Leans slightly harder into securing the `+35` Upper Bonus while it remains reachable. */
  BONUS_MINDED;

  companion object {
    /**
     * Deals shuffled temperaments without replacement to every [BotIntelligence.INTERMEDIATE] seat
     * in [players], refilling from a fresh shuffled deck when more than 4 Intermediate bots are
     * seated. Preserves any valid entries already present in [existing] and ignores
     * non-Intermediate seats.
     */
    fun assignForPlayers(
      players: List<PlayerScorecard>,
      existing: Map<Int, IntermediateTemperament> = emptyMap(),
      random: Random = Random.Default,
    ): Map<Int, IntermediateTemperament> {
      val intermediateIndices =
        players.indices.filter { players[it].botIntelligence == BotIntelligence.INTERMEDIATE }
      if (intermediateIndices.isEmpty()) return emptyMap()

      val result = LinkedHashMap<Int, IntermediateTemperament>(intermediateIndices.size)
      val used = HashSet<IntermediateTemperament>()
      for (index in intermediateIndices) {
        val kept = existing[index]
        if (kept != null) {
          result[index] = kept
          used.add(kept)
        }
      }

      val remainingPool = entries.filterNot { it in used }.shuffled(random).toMutableList()
      for (index in intermediateIndices) {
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
