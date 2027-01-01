package com.yahtzeedice.app.bot.expert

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
}

/** Feature extractors for the Stage 2 DeepSets multiplayer utility network (`W_multi`). */
object MultiplayerFeatures {
  const val SELF_DIM: Int = 28
  const val OPP_DIM: Int = 26
  const val GLOBAL_DIM: Int = 14

  private const val UPPER_CAP_F: Float = 63f
  private const val TOTAL_CATS_F: Float = 13f
  private const val SCORE_SCALE_F: Float = 300f
  private const val REMAINING_SCALE_F: Float = 250f
  private const val MARGIN_SCALE_F: Float = 100f
  private const val MAX_PLAYERS_F: Float = 6f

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
    require(playerCount >= TopHeavyRewards.MIN_PLAYERS) {
      "playerCount must be at least ${TopHeavyRewards.MIN_PLAYERS}, got $playerCount"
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

    for (i in 0 until oppCount) {
      val opp = opponents[i]
      if (YahtzeeDiceMath.openCountTable[opp.openMask] == 0) {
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
    }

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
  }
}
