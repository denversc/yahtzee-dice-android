package com.yahtzeedice.app.bot.expert

import com.yahtzeedice.app.engine.YahtzeeRules
import kotlin.math.sqrt

/**
 * 25-dimensional feature extractor for Stage 1 Solo value network (`V_solo(openMask,
 * cappedUpper)`).
 *
 * Raw network output is scaled by [VALUE_SCALE] (`250.0f`) to obtain expected remaining points.
 */
object SoloFeatures {
  const val DIM: Int = 25
  const val VALUE_SCALE: Float = 250.0f

  private const val UPPER_CAP_F: Float = 63f
  private const val UPPER_CATS_F: Float = 6f
  private const val LOWER_CATS_F: Float = 7f
  private const val TOTAL_CATS_F: Float = 13f
  private const val MAX_UPPER_SUM_F: Float = 105f
  private const val PAR_SCALE_F: Float = 30f
  private const val PER_CAT_NEEDED_SCALE_F: Float = 20f

  /** Fills `out[0 until DIM]` with normalized solo state features (zero heap allocations). */
  fun fill(openMask: Int, cappedUpper: Int, out: FloatArray) {
    require(openMask in 0..YahtzeeDiceMath.ALL_OPEN_MASK) {
      "openMask must be in 0..${YahtzeeDiceMath.ALL_OPEN_MASK}, got $openMask"
    }
    require(cappedUpper in 0..YahtzeeDiceMath.UPPER_BONUS_CAP) {
      "cappedUpper must be in 0..${YahtzeeDiceMath.UPPER_BONUS_CAP}, got $cappedUpper"
    }
    require(out.size >= DIM) { "out length (${out.size}) < SoloFeatures.DIM ($DIM)" }

    for (c in 0 until YahtzeeDiceMath.CATEGORY_COUNT) {
      out[c] = if ((openMask and (1 shl c)) != 0) 1f else 0f
    }

    val openCount = YahtzeeDiceMath.openCountTable[openMask]
    val openUpperCount = YahtzeeDiceMath.openUpperCountTable[openMask]
    val openLowerCount = openCount - openUpperCount
    val maxRemainingUpper = YahtzeeDiceMath.maxRemainingUpperTable[openMask]
    val closedUpperPar = YahtzeeDiceMath.closedUpperParTable[openMask]
    val pointsNeeded = (YahtzeeDiceMath.UPPER_BONUS_CAP - cappedUpper).coerceAtLeast(0)
    val bonusClinched = cappedUpper >= YahtzeeDiceMath.UPPER_BONUS_CAP
    val bonusReachable = cappedUpper + maxRemainingUpper >= YahtzeeDiceMath.UPPER_BONUS_CAP

    out[13] = cappedUpper / UPPER_CAP_F
    out[14] = if (bonusClinched) 1f else 0f
    out[15] = pointsNeeded / UPPER_CAP_F
    out[16] = openUpperCount / UPPER_CATS_F
    out[17] = openLowerCount / LOWER_CATS_F
    out[18] = openCount / TOTAL_CATS_F
    out[19] = maxRemainingUpper / MAX_UPPER_SUM_F
    out[20] = if (bonusReachable) 1f else 0f
    out[21] = (cappedUpper - closedUpperPar) / PAR_SCALE_F
    out[22] =
      if (!bonusClinched && maxRemainingUpper > 0) {
        (pointsNeeded.toFloat() / maxRemainingUpper.toFloat()).coerceAtMost(2.0f)
      } else {
        0.0f
      }
    out[23] = if (!bonusClinched && bonusReachable) 1f else 0f
    out[24] =
      if (openUpperCount > 0) {
        (pointsNeeded.toFloat() / openUpperCount.toFloat()) / PER_CAT_NEEDED_SCALE_F
      } else {
        0f
      }
  }
}

/** Pre-evaluated snapshot of a single opponent's scorecard and solo expected remaining points. */
data class OpponentSnapshot(
  val openMask: Int,
  val cappedUpper: Int,
  val grandTotal: Int,
  val soloExpectedRemaining: Float,
) {
  init {
    require(openMask in 0..YahtzeeDiceMath.ALL_OPEN_MASK) {
      "openMask must be in 0..${YahtzeeDiceMath.ALL_OPEN_MASK}, got $openMask"
    }
    require(cappedUpper in 0..YahtzeeDiceMath.UPPER_BONUS_CAP) {
      "cappedUpper must be in 0..${YahtzeeDiceMath.UPPER_BONUS_CAP}, got $cappedUpper"
    }
    require(grandTotal >= 0) { "grandTotal must be non-negative, got $grandTotal" }
    require(soloExpectedRemaining.isFinite()) {
      "soloExpectedRemaining must be finite, got $soloExpectedRemaining"
    }
  }

  /** Precomputed remaining-score variance for this opponent snapshot. */
  val remainingScoreVariance: Float = YahtzeeDiceMath.remainingScoreVariance(openMask, cappedUpper)

  /** Precomputed remaining-score standard deviation for this opponent snapshot. */
  val remainingScoreStd: Float = sqrt(remainingScoreVariance)
}

/** Feature extractors for the Stage 2 DeepSets multiplayer utility network (`W_multi`). */
object MultiplayerFeatures {
  const val SELF_DIM: Int = 29
  const val OPP_DIM: Int = 29
  const val GLOBAL_DIM: Int = 17
  const val GLOBAL_INDEX_APPROX_TOP_HEAVY: Int = 16

  private const val UPPER_CAP_F: Float = 63f
  private const val TOTAL_CATS_F: Float = 13f
  private const val SCORE_SCALE_F: Float = 300f
  private const val REMAINING_SCALE_F: Float = 250f
  private const val MARGIN_SCALE_F: Float = 100f
  private const val MAX_PLAYERS_F: Float = 6f
  private const val REM_STD_SCALE_F: Float = 45f
  private const val Z_SCORE_CLAMP_F: Float = 5f
  private const val GAUSSIAN_SIGMOID_K: Float = 1.702f
  private const val TURN_VARIANCE_PER_TURN: Float = 115.0f

  /**
   * Category-invariant remaining-score variance proxy for Gaussian win-probability estimation.
   *
   * Returns `0f` at game end (`turnsLeft <= 0`) and `1495f` (`std ≈ 38.66`) at Round 0 (`13` turns
   * left), keeping `zScore`, `pairwiseWinProb`, and `approxExpectedTopHeavy` strictly monotonic in
   * `myNextProj` across all open categories on the same turn while `selfFeatures[28]` and
   * `oppFeatures[26]` continue to expose exact category-specific remaining standard deviation.
   */
  fun baseTurnVariance(turnsLeft: Int): Float = turnsLeft.coerceAtLeast(0) * TURN_VARIANCE_PER_TURN

  /** Fills `out[0 until SELF_DIM]` with normalized self afterstate features. */
  fun fillSelf(
    openMask: Int,
    cappedUpper: Int,
    grandTotal: Int,
    soloExpectedRemaining: Float,
    out: FloatArray,
  ) {
    require(grandTotal >= 0) { "grandTotal must be non-negative, got $grandTotal" }
    require(soloExpectedRemaining.isFinite()) {
      "soloExpectedRemaining must be finite, got $soloExpectedRemaining"
    }
    require(out.size >= SELF_DIM) {
      "out length (${out.size}) < MultiplayerFeatures.SELF_DIM ($SELF_DIM)"
    }
    SoloFeatures.fill(openMask, cappedUpper, out)
    out[25] = grandTotal / SCORE_SCALE_F
    out[26] = soloExpectedRemaining / REMAINING_SCALE_F
    out[27] = (grandTotal + soloExpectedRemaining) / SCORE_SCALE_F
    out[28] = sqrt(YahtzeeDiceMath.remainingScoreVariance(openMask, cappedUpper)) / REM_STD_SCALE_F
  }

  /** Fills `out[0 until OPP_DIM]` with normalized features for [opp] relative to our afterstate. */
  fun fillOpponent(
    opp: OpponentSnapshot,
    myNextTotal: Int,
    myNextProj: Float,
    myNextTurnsLeft: Int,
    out: FloatArray,
  ) {
    require(myNextTurnsLeft in 0..YahtzeeDiceMath.CATEGORY_COUNT) {
      "myNextTurnsLeft must be in 0..${YahtzeeDiceMath.CATEGORY_COUNT}, got $myNextTurnsLeft"
    }
    require(myNextProj.isFinite()) { "myNextProj must be finite, got $myNextProj" }
    require(out.size >= OPP_DIM) {
      "out length (${out.size}) < MultiplayerFeatures.OPP_DIM ($OPP_DIM)"
    }

    val mask = opp.openMask
    for (c in 0 until YahtzeeDiceMath.CATEGORY_COUNT) {
      out[c] = if ((mask and (1 shl c)) != 0) 1f else 0f
    }

    val maxRemUpper = YahtzeeDiceMath.maxRemainingUpperTable[mask]
    val oppTurnsLeft = YahtzeeDiceMath.openCountTable[mask]
    val oppProj = opp.grandTotal + opp.soloExpectedRemaining
    val myBaseVar = baseTurnVariance(myNextTurnsLeft)
    val oppBaseVar = baseTurnVariance(oppTurnsLeft)
    val zScore = computeZScore(myNextProj, oppProj, myBaseVar, oppBaseVar)
    val pairwiseWinProb =
      computePairwiseWinProb(myNextTotal, opp.grandTotal, myBaseVar, oppBaseVar, zScore)

    out[13] = opp.cappedUpper / UPPER_CAP_F
    out[14] = if (opp.cappedUpper >= YahtzeeDiceMath.UPPER_BONUS_CAP) 1f else 0f
    out[15] = if (opp.cappedUpper + maxRemUpper >= YahtzeeDiceMath.UPPER_BONUS_CAP) 1f else 0f
    out[16] = oppTurnsLeft / TOTAL_CATS_F
    out[17] = if (oppTurnsLeft == 0) 1f else 0f
    out[18] = opp.grandTotal / SCORE_SCALE_F
    out[19] = opp.soloExpectedRemaining / REMAINING_SCALE_F
    out[20] = oppProj / SCORE_SCALE_F
    out[21] = (myNextTotal - opp.grandTotal) / MARGIN_SCALE_F
    out[22] = (myNextProj - oppProj) / MARGIN_SCALE_F
    out[23] = if (myNextTotal > opp.grandTotal) 1f else 0f
    out[24] = if (myNextTotal == opp.grandTotal) 1f else 0f
    out[25] = if (oppTurnsLeft > myNextTurnsLeft) 1f else 0f
    out[26] = opp.remainingScoreStd / REM_STD_SCALE_F
    out[27] = zScore / Z_SCORE_CLAMP_F
    out[28] = pairwiseWinProb
  }

  /** Fills `out[0 until GLOBAL_DIM]` with normalized global scoreboard and rank features. */
  fun fillGlobal(
    playerCount: Int,
    myNextTotal: Int,
    myNextProj: Float,
    myNextTurnsLeft: Int,
    opponents: Array<OpponentSnapshot>,
    oppCount: Int,
    out: FloatArray,
  ) {
    require(playerCount in TopHeavyRewards.MIN_PLAYERS..YahtzeeRules.MAX_PLAYERS) {
      "playerCount must be in ${TopHeavyRewards.MIN_PLAYERS}..${YahtzeeRules.MAX_PLAYERS}, got $playerCount"
    }
    require(oppCount == playerCount - 1) {
      "oppCount ($oppCount) must equal playerCount - 1 (${playerCount - 1})"
    }
    require(opponents.size >= oppCount) {
      "opponents.size (${opponents.size}) < oppCount ($oppCount)"
    }
    require(myNextTurnsLeft in 0..YahtzeeDiceMath.CATEGORY_COUNT) {
      "myNextTurnsLeft must be in 0..${YahtzeeDiceMath.CATEGORY_COUNT}, got $myNextTurnsLeft"
    }
    require(myNextProj.isFinite()) { "myNextProj must be finite, got $myNextProj" }
    require(out.size >= GLOBAL_DIM) {
      "out length (${out.size}) < MultiplayerFeatures.GLOBAL_DIM ($GLOBAL_DIM)"
    }

    var completedOppCount = 0
    var maxOppTotal = Int.MIN_VALUE
    var maxOppProj = Float.NEGATIVE_INFINITY

    var hasAheadTotal = false
    var closestAheadTotal = Int.MAX_VALUE
    var hasBehindTotal = false
    var closestBehindTotal = Int.MIN_VALUE

    var hasAheadProj = false
    var closestAheadProj = Float.POSITIVE_INFINITY
    var hasBehindProj = false
    var closestBehindProj = Float.NEGATIVE_INFINITY

    var currentRankZeroBased = 0f
    var projRankZeroBased = 0f

    val myBaseVar = baseTurnVariance(myNextTurnsLeft)

    // Exact Poisson-binomial DP over k = 0..5 opponents finishing ahead of us (zero allocations).
    var dp0 = 1f
    var dp1 = 0f
    var dp2 = 0f
    var dp3 = 0f
    var dp4 = 0f
    var dp5 = 0f
    var sumOppBeatProb = 0f

    for (i in 0 until oppCount) {
      val opp = opponents[i]
      val oppTurnsLeft = YahtzeeDiceMath.openCountTable[opp.openMask]
      if (oppTurnsLeft == 0) {
        completedOppCount += 1
      }

      val oppTotal = opp.grandTotal
      val oppProj = opp.grandTotal + opp.soloExpectedRemaining

      if (oppTotal > maxOppTotal) maxOppTotal = oppTotal
      if (oppProj > maxOppProj) maxOppProj = oppProj

      if (oppTotal > myNextTotal) {
        currentRankZeroBased += 1f
        if (!hasAheadTotal || oppTotal < closestAheadTotal) {
          hasAheadTotal = true
          closestAheadTotal = oppTotal
        }
      } else if (oppTotal == myNextTotal) {
        currentRankZeroBased += 0.5f
      } else {
        if (!hasBehindTotal || oppTotal > closestBehindTotal) {
          hasBehindTotal = true
          closestBehindTotal = oppTotal
        }
      }

      if (oppProj > myNextProj) {
        projRankZeroBased += 1f
        if (!hasAheadProj || oppProj < closestAheadProj) {
          hasAheadProj = true
          closestAheadProj = oppProj
        }
      } else if (oppProj == myNextProj) {
        projRankZeroBased += 0.5f
      } else {
        if (!hasBehindProj || oppProj > closestBehindProj) {
          hasBehindProj = true
          closestBehindProj = oppProj
        }
      }

      val oppBaseVar = baseTurnVariance(oppTurnsLeft)
      val zScore = computeZScore(myNextProj, oppProj, myBaseVar, oppBaseVar)
      val pWin = computePairwiseWinProb(myNextTotal, oppTotal, myBaseVar, oppBaseVar, zScore)
      val qLose = 1f - pWin
      sumOppBeatProb += qLose
      dp5 = dp5 * pWin + dp4 * qLose
      dp4 = dp4 * pWin + dp3 * qLose
      dp3 = dp3 * pWin + dp2 * qLose
      dp2 = dp2 * pWin + dp1 * qLose
      dp1 = dp1 * pWin + dp0 * qLose
      dp0 *= pWin
    }

    var approxExpectedTopHeavy = dp0 * TopHeavyRewards.rankReward(playerCount, 0)
    if (oppCount >= 1) approxExpectedTopHeavy += dp1 * TopHeavyRewards.rankReward(playerCount, 1)
    if (oppCount >= 2) approxExpectedTopHeavy += dp2 * TopHeavyRewards.rankReward(playerCount, 2)
    if (oppCount >= 3) approxExpectedTopHeavy += dp3 * TopHeavyRewards.rankReward(playerCount, 3)
    if (oppCount >= 4) approxExpectedTopHeavy += dp4 * TopHeavyRewards.rankReward(playerCount, 4)
    if (oppCount >= 5) approxExpectedTopHeavy += dp5 * TopHeavyRewards.rankReward(playerCount, 5)

    val denomRanks = (playerCount - 1).toFloat()
    out[0] = playerCount / MAX_PLAYERS_F
    out[1] = if (playerCount == 2) 1f else 0f
    out[2] = if (playerCount >= 3) 1f else 0f
    out[3] = myNextTurnsLeft / TOTAL_CATS_F
    out[4] = if (completedOppCount == oppCount) 1f else 0f
    out[5] = completedOppCount / oppCount.toFloat()
    out[6] = (myNextTotal - maxOppTotal) / MARGIN_SCALE_F
    out[7] = (myNextProj - maxOppProj) / MARGIN_SCALE_F
    out[8] = if (hasAheadTotal) (myNextTotal - closestAheadTotal) / MARGIN_SCALE_F else 0f
    out[9] = if (hasAheadProj) (myNextProj - closestAheadProj) / MARGIN_SCALE_F else 0f
    out[10] = if (hasBehindTotal) (myNextTotal - closestBehindTotal) / MARGIN_SCALE_F else 0f
    out[11] = if (hasBehindProj) (myNextProj - closestBehindProj) / MARGIN_SCALE_F else 0f
    out[12] = currentRankZeroBased / denomRanks
    out[13] = projRankZeroBased / denomRanks
    out[14] = dp0
    out[15] = sumOppBeatProb / denomRanks
    out[GLOBAL_INDEX_APPROX_TOP_HEAVY] = approxExpectedTopHeavy
  }

  private fun computeZScore(
    myNextProj: Float,
    oppProj: Float,
    myBaseVar: Float,
    oppBaseVar: Float,
  ): Float =
    ((myNextProj - oppProj) / sqrt(myBaseVar + oppBaseVar + 1.0f)).coerceIn(
      -Z_SCORE_CLAMP_F,
      Z_SCORE_CLAMP_F,
    )

  private fun computePairwiseWinProb(
    myNextTotal: Int,
    oppTotal: Int,
    myBaseVar: Float,
    oppBaseVar: Float,
    zScore: Float,
  ): Float =
    if (myBaseVar == 0f && oppBaseVar == 0f) {
      when {
        myNextTotal > oppTotal -> 1f
        myNextTotal == oppTotal -> 0.5f
        else -> 0f
      }
    } else {
      Activation.SIGMOID.apply(GAUSSIAN_SIGMOID_K * zScore)
    }
}
