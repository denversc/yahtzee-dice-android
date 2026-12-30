package com.yahtzeedice.app.bot

import com.yahtzeedice.app.engine.BotIntelligence
import com.yahtzeedice.app.engine.PlayerScorecard
import kotlin.random.Random

/**
 * Subtle, skill-neutral play-style flavors for [BeginnerBotStrategy].
 *
 * Each personality keeps average scores squarely in the Beginner band while giving multi-bot games
 * recognizable tabletop tendencies (dealt without replacement across up to 6 Beginner seats).
 */
enum class BeginnerPersonality {
  /** Baseline Beginner rule priorities with near-tie randomization. */
  BALANCED,

  /** Prefers 3-in-a-row straight draws over low single pairs (`1`s–`3`s). */
  STRAIGHT_FAN,

  /** Locks in made `Small Straight` early and scratches longshots before upper boxes. */
  SAFE_SCORER,

  /** Protects `Yahtzee` from early scratches and swings with high pairs on Roll 1 Two Pair. */
  YAHTZEE_DREAMER,

  /** Favors open high upper boxes on Two Pair, positive ties, and zero scratches. */
  UPPER_HUNTER,

  /** Snubs low single pairs (`1`s–`2`s) in favor of holding a `6` when rewarding boxes are open. */
  HIGH_ROLLER;

  companion object {
    /**
     * Deals unique personalities (shuffled without replacement) to every [BotIntelligence.BEGINNER]
     * seat in [players], preserving any valid entries already present in [existing].
     */
    fun assignForPlayers(
      players: List<PlayerScorecard>,
      existing: Map<Int, BeginnerPersonality> = emptyMap(),
      random: Random = Random.Default,
    ): Map<Int, BeginnerPersonality> {
      val beginnerIndices =
        players.indices.filter { players[it].botIntelligence == BotIntelligence.BEGINNER }
      if (beginnerIndices.isEmpty()) return emptyMap()

      val result = LinkedHashMap<Int, BeginnerPersonality>(beginnerIndices.size)
      val used = HashSet<BeginnerPersonality>()
      for (index in beginnerIndices) {
        val kept = existing[index]
        if (kept != null) {
          result[index] = kept
          used.add(kept)
        }
      }

      val remainingPool = entries.filterNot { it in used }.shuffled(random).toMutableList()
      for (index in beginnerIndices) {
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
