package com.yahtzeedice.app.bot.expert

import com.yahtzeedice.app.engine.YahtzeeRules
import kotlin.math.pow

/**
 * Scale-invariant `TopHeavy` geometric rank reward curve (`alpha = 0.5`) for multiplayer games.
 *
 * For `N >= 2` players and 0-based finish rank `r in 0 until N`: `raw[r] = 0.5^r`, `reward[r] =
 * (raw[r] - raw[N - 1]) / (1.0 - raw[N - 1])`.
 *
 * Tied players split the sum of the rewards for the tied rank positions evenly.
 */
object TopHeavyRewards {
  const val ALPHA: Double = 0.5
  const val MIN_PLAYERS: Int = 2

  private val precomputedPrefixSums: Array<DoubleArray?> =
    Array(YahtzeeRules.MAX_PLAYERS + 1) { n ->
      if (n >= MIN_PLAYERS) buildPrefixSums(n) else null
    }

  private val precomputedRankRewards: Array<FloatArray?> =
    Array(YahtzeeRules.MAX_PLAYERS + 1) { n ->
      if (n >= MIN_PLAYERS) buildRankRewards(n) else null
    }

  /**
   * Returns the rank reward vector of length [playerCount] (`rank 0 = 1.0f`, last rank `= 0.0f`).
   */
  fun rankRewards(playerCount: Int): FloatArray {
    require(playerCount >= MIN_PLAYERS) {
      "playerCount must be at least $MIN_PLAYERS, got $playerCount"
    }
    val cached = precomputedRankRewards.getOrNull(playerCount)
    return cached?.copyOf() ?: buildRankRewards(playerCount)
  }

  /** Allocation-free reward lookup for 0-based finish [rank] in `0 until playerCount`. */
  fun rankReward(playerCount: Int, rank: Int): Float {
    require(playerCount >= MIN_PLAYERS) {
      "playerCount must be at least $MIN_PLAYERS, got $playerCount"
    }
    require(rank in 0 until playerCount) { "rank must be in 0 until $playerCount, got $rank" }
    val cached = precomputedRankRewards.getOrNull(playerCount)
    if (cached != null) return cached[rank]
    val minRaw = ALPHA.pow(playerCount - 1)
    val denom = 1.0 - minRaw
    val raw = ALPHA.pow(rank)
    return ((raw - minRaw) / denom).toFloat()
  }

  /**
   * Computes exact `TopHeavy` terminal rewards for all players in [finalScores], splitting tied
   * rank rewards evenly across tied players.
   */
  fun computeTerminalRewards(finalScores: IntArray): FloatArray {
    val playerCount = finalScores.size
    require(playerCount >= MIN_PLAYERS) {
      "finalScores must contain at least $MIN_PLAYERS players, got $playerCount"
    }
    val prefixSums = precomputedPrefixSums.getOrNull(playerCount) ?: buildPrefixSums(playerCount)
    val result = FloatArray(playerCount)
    for (i in 0 until playerCount) {
      val score = finalScores[i]
      var higherCount = 0
      var tieCount = 0
      for (j in 0 until playerCount) {
        if (j == i) continue
        val other = finalScores[j]
        if (other > score) {
          higherCount += 1
        } else if (other == score) {
          tieCount += 1
        }
      }
      result[i] = averageRangeReward(prefixSums, higherCount, tieCount)
    }
    return result
  }

  /**
   * Allocation-free single-player terminal reward helper given [myFinalScore] and all
   * [opponentFinalScores].
   */
  fun computePlayerTerminalReward(myFinalScore: Int, opponentFinalScores: IntArray): Float =
    computePlayerTerminalReward(myFinalScore, opponentFinalScores, opponentFinalScores.size)

  /**
   * Allocation-free single-player terminal reward helper reading the first [oppCount] entries of
   * [opponentFinalScores].
   */
  fun computePlayerTerminalReward(
    myFinalScore: Int,
    opponentFinalScores: IntArray,
    oppCount: Int,
  ): Float {
    require(oppCount >= 1) { "oppCount must be at least 1, got $oppCount" }
    require(oppCount <= opponentFinalScores.size) {
      "oppCount ($oppCount) exceeds opponentFinalScores.size (${opponentFinalScores.size})"
    }
    var higherCount = 0
    var tieCount = 0
    for (i in 0 until oppCount) {
      val oppScore = opponentFinalScores[i]
      if (oppScore > myFinalScore) {
        higherCount += 1
      } else if (oppScore == myFinalScore) {
        tieCount += 1
      }
    }
    return computePlayerTerminalRewardFromCounts(
      playerCount = oppCount + 1,
      higherCount = higherCount,
      tieCount = tieCount,
    )
  }

  /**
   * Allocation-free terminal reward given total [playerCount], the number of opponents with a
   * strictly higher score ([higherCount]), and the number of opponents with an equal score
   * ([tieCount]).
   */
  fun computePlayerTerminalRewardFromCounts(
    playerCount: Int,
    higherCount: Int,
    tieCount: Int,
  ): Float {
    require(playerCount >= MIN_PLAYERS) {
      "playerCount must be at least $MIN_PLAYERS, got $playerCount"
    }
    require(higherCount >= 0 && tieCount >= 0 && higherCount + tieCount < playerCount) {
      "Invalid counts higherCount=$higherCount, tieCount=$tieCount for playerCount=$playerCount"
    }
    val prefixSums = precomputedPrefixSums.getOrNull(playerCount) ?: buildPrefixSums(playerCount)
    return averageRangeReward(prefixSums, higherCount, tieCount)
  }

  private fun averageRangeReward(prefixSums: DoubleArray, higherCount: Int, tieCount: Int): Float {
    val tiedPlayers = tieCount + 1
    val rangeSum = prefixSums[higherCount + tiedPlayers] - prefixSums[higherCount]
    return (rangeSum / tiedPlayers.toDouble()).toFloat()
  }

  private fun buildPrefixSums(playerCount: Int): DoubleArray {
    val minRaw = ALPHA.pow(playerCount - 1)
    val denom = 1.0 - minRaw
    val prefixSums = DoubleArray(playerCount + 1)
    var running = 0.0
    for (rank in 0 until playerCount) {
      val raw = ALPHA.pow(rank)
      val reward = (raw - minRaw) / denom
      running += reward
      prefixSums[rank + 1] = running
    }
    return prefixSums
  }

  private fun buildRankRewards(playerCount: Int): FloatArray {
    val minRaw = ALPHA.pow(playerCount - 1)
    val denom = 1.0 - minRaw
    return FloatArray(playerCount) { rank ->
      val raw = ALPHA.pow(rank)
      ((raw - minRaw) / denom).toFloat()
    }
  }
}
