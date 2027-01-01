package com.yahtzeedice.app.bot.expert

import com.yahtzeedice.app.engine.YahtzeeCategory
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe
import kotlin.math.abs
import kotlin.math.sqrt
import org.junit.Test

class ExpertFeaturesTest {

  private val eps = 1e-6f

  @Test
  fun soloFeaturesHaveExactDimensionsAndBoundaryValues() {
    SoloFeatures.DIM shouldBe 25
    SoloFeatures.VALUE_SCALE shouldBe 250.0f

    val out = FloatArray(SoloFeatures.DIM)

    // 1. Fresh game: all 13 open, cappedUpper = 0.
    SoloFeatures.fill(YahtzeeDiceMath.ALL_OPEN_MASK, 0, out)
    for (c in 0 until 13) out[c] shouldBe 1f
    assertClose(out[13], 0f)
    out[14] shouldBe 0f // bonus achieved
    assertClose(out[15], 1f) // 63 / 63 needed
    assertClose(out[16], 1f) // 6 / 6 open upper
    assertClose(out[17], 1f) // 7 / 7 open lower
    assertClose(out[18], 1f) // 13 / 13 open total
    assertClose(out[19], 1f) // 105 / 105 maxRemainingUpper
    out[20] shouldBe 1f // bonus reachable
    assertClose(out[21], 0f) // (0 - 0) / 30
    assertClose(out[22], 63f / 105f) // pointsNeeded / maxRemainingUpper = 63 / 105
    out[23] shouldBe 1f // bonus alive & unclinched
    assertClose(out[24], (63f / 6f) / 20f) // 10.5 / 20

    // 2. Terminal state with bonus clinched: openMask = 0, cappedUpper = 63.
    SoloFeatures.fill(0, 63, out)
    for (c in 0 until 13) out[c] shouldBe 0f
    assertClose(out[13], 1f)
    out[14] shouldBe 1f
    assertClose(out[15], 0f)
    assertClose(out[16], 0f)
    assertClose(out[17], 0f)
    assertClose(out[18], 0f)
    assertClose(out[19], 0f)
    out[20] shouldBe 1f // 63 + 0 >= 63
    assertClose(out[21], 0f) // (63 - 63) / 30
    assertClose(out[22], 0f) // bonus clinched -> 0 pressure
    out[23] shouldBe 0f // already clinched, so not alive-unclinched
    assertClose(out[24], 0f) // openUpperCount == 0

    // 3. Bonus dead: only ONES open (max 5), cappedUpper = 40 (40 + 5 = 45 < 63).
    val onesOnly = 1 shl YahtzeeCategory.ONES.ordinal
    SoloFeatures.fill(onesOnly, 40, out)
    out[0] shouldBe 1f
    for (c in 1 until 13) out[c] shouldBe 0f
    assertClose(out[13], 40f / 63f)
    out[14] shouldBe 0f
    assertClose(out[15], 23f / 63f)
    assertClose(out[16], 1f / 6f)
    assertClose(out[17], 0f)
    assertClose(out[18], 1f / 13f)
    assertClose(out[19], 5f / 105f)
    out[20] shouldBe 0f // bonus unreachable
    assertClose(out[21], (40f - 60f) / 30f) // closed upper par = 3*(2+3+4+5+6) = 60
    assertClose(out[22], 2.0f) // (23 / 5).coerceAtMost(2.0f)
    out[23] shouldBe 0f // bonus dead
    assertClose(out[24], (23f / 1f) / 20f)

    // 4. Bonus alive & unclinched: only SIXES open (max 30), cappedUpper = 48 (48 + 30 = 78 >= 63).
    val sixesOnly = 1 shl YahtzeeCategory.SIXES.ordinal
    SoloFeatures.fill(sixesOnly, 48, out)
    out[14] shouldBe 0f
    out[20] shouldBe 1f
    out[23] shouldBe 1f
    assertClose(out[21], (48f - 45f) / 30f) // closed upper par = 3*(1+2+3+4+5) = 45
    assertClose(out[22], 15f / 30f) // pointsNeeded / maxRemainingUpper = 15 / 30
    assertClose(out[24], (15f / 1f) / 20f)

    // 5. Upper-bonus pressure index 22 distinguishes needing 5 pts with ONES open vs SIXES open
    // and is distinct from par-delta index 21.
    val onesNeed5 = FloatArray(SoloFeatures.DIM)
    val sixesNeed5 = FloatArray(SoloFeatures.DIM)
    SoloFeatures.fill(onesOnly, 58, onesNeed5)
    SoloFeatures.fill(sixesOnly, 58, sixesNeed5)
    assertClose(onesNeed5[21], (58f - 60f) / 30f)
    assertClose(onesNeed5[22], 5f / 5f) // 1.0f: needs all five 1s
    assertClose(sixesNeed5[21], (58f - 45f) / 30f)
    assertClose(sixesNeed5[22], 5f / 30f) // 1/6: a single 6 clinches
    (onesNeed5[22] > sixesNeed5[22]).shouldBeTrue()
    (abs(onesNeed5[22] - onesNeed5[21]) > eps).shouldBeTrue()
    (abs(sixesNeed5[22] - sixesNeed5[21]) > eps).shouldBeTrue()

    // 6. Upper-bonus pressure is 0f when no upper categories remain or bonus is already clinched.
    val chanceOnly = 1 shl YahtzeeCategory.CHANCE.ordinal
    SoloFeatures.fill(chanceOnly, 40, out)
    out[22] shouldBe 0f // maxRemainingUpper == 0
    SoloFeatures.fill(sixesOnly, 63, out)
    out[22] shouldBe 0f // bonusClinched == true even with SIXES open
  }

  @Test
  fun multiplayerFeaturesMatchExactSpecsAcrossPlayerCountsTiesAndCompletionStates() {
    MultiplayerFeatures.SELF_DIM shouldBe 29
    MultiplayerFeatures.OPP_DIM shouldBe 29
    MultiplayerFeatures.GLOBAL_DIM shouldBe 17
    MultiplayerFeatures.GLOBAL_INDEX_APPROX_TOP_HEAVY shouldBe 16

    // Self features = 25 SoloFeatures + 3 total/remaining/projected ratios + remStd/45.
    val selfOut = FloatArray(MultiplayerFeatures.SELF_DIM)
    val soloOut = FloatArray(SoloFeatures.DIM)
    val myMask = (1 shl YahtzeeCategory.SIXES.ordinal) or (1 shl YahtzeeCategory.CHANCE.ordinal)
    val myRemVar = YahtzeeDiceMath.remainingScoreVariance(myMask, 51)
    SoloFeatures.fill(myMask, 51, soloOut)
    MultiplayerFeatures.fillSelf(myMask, 51, 180, 50f, selfOut)
    for (i in 0 until SoloFeatures.DIM) selfOut[i] shouldBe soloOut[i]
    assertClose(selfOut[25], 180f / 300f)
    assertClose(selfOut[26], 50f / 250f)
    assertClose(selfOut[27], 230f / 300f)
    assertClose(selfOut[28], sqrt(myRemVar) / 45f)

    // Opponent features: check incomplete opponent with more turns left vs complete tied opponent.
    val oppIncomplete =
      OpponentSnapshot(
        openMask =
          (1 shl YahtzeeCategory.SIXES.ordinal) or
            (1 shl YahtzeeCategory.YAHTZEE.ordinal) or
            (1 shl YahtzeeCategory.CHANCE.ordinal),
        cappedUpper = 45,
        grandTotal = 160,
        soloExpectedRemaining = 80f,
      )
    val oppOut = FloatArray(MultiplayerFeatures.OPP_DIM)
    MultiplayerFeatures.fillOpponent(
      opp = oppIncomplete,
      myNextTotal = 180,
      myNextProj = 230f,
      myNextTurnsLeft = 2,
      out = oppOut,
    )
    oppOut[YahtzeeCategory.SIXES.ordinal] shouldBe 1f
    oppOut[YahtzeeCategory.YAHTZEE.ordinal] shouldBe 1f
    oppOut[YahtzeeCategory.CHANCE.ordinal] shouldBe 1f
    oppOut[YahtzeeCategory.ONES.ordinal] shouldBe 0f
    assertClose(oppOut[13], 45f / 63f)
    oppOut[14] shouldBe 0f
    oppOut[15] shouldBe 1f // 45 + 30 = 75 >= 63
    assertClose(oppOut[16], 3f / 13f)
    oppOut[17] shouldBe 0f // not complete
    assertClose(oppOut[18], 160f / 300f)
    assertClose(oppOut[19], 80f / 250f)
    assertClose(oppOut[20], 240f / 300f)
    assertClose(oppOut[21], (180f - 160f) / 100f)
    assertClose(oppOut[22], (230f - 240f) / 100f)
    oppOut[23] shouldBe 1f // myNextTotal > opp.grandTotal
    oppOut[24] shouldBe 0f // not equal
    oppOut[25] shouldBe 1f // oppTurnsLeft (3) > myNextTurnsLeft (2)
    val oppIncompleteVar = YahtzeeDiceMath.remainingScoreVariance(oppIncomplete.openMask, 45)
    val expectedZIncomplete =
      ((230f - 240f) /
          sqrt(
            MultiplayerFeatures.baseTurnVariance(2) +
              MultiplayerFeatures.baseTurnVariance(3) +
              1.0f,
          ))
        .coerceIn(-5f, 5f)
    assertClose(oppOut[26], sqrt(oppIncompleteVar) / 45f)
    assertClose(oppOut[27], expectedZIncomplete / 5f)
    assertClose(oppOut[28], Activation.SIGMOID.apply(1.702f * expectedZIncomplete))

    val oppCompleteTied =
      OpponentSnapshot(openMask = 0, cappedUpper = 63, grandTotal = 180, soloExpectedRemaining = 0f)
    MultiplayerFeatures.fillOpponent(
      opp = oppCompleteTied,
      myNextTotal = 180,
      myNextProj = 230f,
      myNextTurnsLeft = 2,
      out = oppOut,
    )
    oppOut[14] shouldBe 1f
    oppOut[17] shouldBe 1f // complete
    oppOut[23] shouldBe 0f
    oppOut[24] shouldBe 1f // tied on current total
    oppOut[25] shouldBe 0f // oppTurnsLeft (0) <= myNextTurnsLeft (2)
    oppOut[26] shouldBe 0f // complete opponent has 0 remaining std
    val expectedZComplete =
      ((230f - 180f) / sqrt(MultiplayerFeatures.baseTurnVariance(2) + 1.0f)).coerceIn(-5f, 5f)
    assertClose(oppOut[27], expectedZComplete / 5f)
    assertClose(oppOut[28], Activation.SIGMOID.apply(1.702f * expectedZComplete))

    // Global features in 4P with mixed ahead, tied, behind, complete, and incomplete opponents.
    val opps4P =
      arrayOf(
        OpponentSnapshot(
          openMask = 0,
          cappedUpper = 63,
          grandTotal = 240,
          soloExpectedRemaining = 0f,
        ), // ahead total (240), ahead proj (240)
        OpponentSnapshot(
          openMask = 0,
          cappedUpper = 63,
          grandTotal = 200,
          soloExpectedRemaining = 0f,
        ), // tied total (200), behind proj (200)
        OpponentSnapshot(
          openMask = 1 shl YahtzeeCategory.CHANCE.ordinal,
          cappedUpper = 50,
          grandTotal = 175,
          soloExpectedRemaining = 25f,
        ), // behind total (175), behind proj (200)
      )
    val globalOut = FloatArray(MultiplayerFeatures.GLOBAL_DIM)
    // myNextTotal = 200, myNextProj = 220f, myNextTurnsLeft = 1
    // Totals: [240 (ahead), 200 (tied), 175 (behind)] -> rank = (1 + 0.5) / 3 = 0.5
    // Projs: [240 (ahead), 200 (behind), 200 (behind)] -> rank = 1 / 3
    MultiplayerFeatures.fillGlobal(
      playerCount = 4,
      myNextTotal = 200,
      myNextProj = 220f,
      myNextTurnsLeft = 1,
      opponents = opps4P,
      oppCount = 3,
      out = globalOut,
    )
    assertClose(globalOut[0], 4f / 6f)
    globalOut[1] shouldBe 0f // not 2P
    globalOut[2] shouldBe 1f // >= 3P
    assertClose(globalOut[3], 1f / 13f)
    globalOut[4] shouldBe 0f // not all opps complete
    assertClose(globalOut[5], 2f / 3f) // 2 of 3 complete
    assertClose(globalOut[6], (200f - 240f) / 100f)
    assertClose(globalOut[7], (220f - 240f) / 100f)
    assertClose(globalOut[8], (200f - 240f) / 100f) // closest ahead total = 240
    assertClose(globalOut[9], (220f - 240f) / 100f) // closest ahead proj = 240
    assertClose(globalOut[10], (200f - 175f) / 100f) // closest behind total = 175
    assertClose(globalOut[11], (220f - 200f) / 100f) // closest behind proj = 200
    assertClose(globalOut[12], 1.5f / 3f)
    assertClose(globalOut[13], 1f / 3f)
    val p0 = expectedPairwiseWinProb(200, 220f, 1, opps4P[0])
    val p1 = expectedPairwiseWinProb(200, 220f, 1, opps4P[1])
    val p2 = expectedPairwiseWinProb(200, 220f, 1, opps4P[2])
    assertClose(globalOut[14], p0 * p1 * p2)
    assertClose(globalOut[15], ((1f - p0) + (1f - p1) + (1f - p2)) / 3f)
    assertClose(globalOut[16], naiveExpectedTopHeavy(4, floatArrayOf(p0, p1, p2)))

    // 2P case where I lead outright (no opponent ahead -> [8] = 0f, [9] = 0f) and both complete.
    val opps2P =
      arrayOf(
        OpponentSnapshot(
          openMask = 0,
          cappedUpper = 63,
          grandTotal = 210,
          soloExpectedRemaining = 0f,
        ),
      )
    MultiplayerFeatures.fillGlobal(
      playerCount = 2,
      myNextTotal = 230,
      myNextProj = 230f,
      myNextTurnsLeft = 0,
      opponents = opps2P,
      oppCount = 1,
      out = globalOut,
    )
    assertClose(globalOut[0], 2f / 6f)
    globalOut[1] shouldBe 1f
    globalOut[2] shouldBe 0f
    globalOut[4] shouldBe 1f // all opps complete
    globalOut[5] shouldBe 1f
    globalOut[8] shouldBe 0f // nobody ahead
    globalOut[9] shouldBe 0f // nobody proj ahead
    assertClose(globalOut[10], 20f / 100f)
    assertClose(globalOut[11], 20f / 100f)
    globalOut[12] shouldBe 0f // 1st place
    globalOut[13] shouldBe 0f // 1st place
    globalOut[14] shouldBe 1f // exact terminal win prob
    globalOut[15] shouldBe 0f
    globalOut[16] shouldBe 1f

    // 6P case where I trail everyone (no opponent behind -> [10] = 0f, [11] = 0f, rank = 1f).
    val opps6P =
      Array(5) { idx ->
        OpponentSnapshot(
          openMask = YahtzeeDiceMath.ALL_OPEN_MASK,
          cappedUpper = 0,
          grandTotal = 50 + idx * 10,
          soloExpectedRemaining = 200f,
        )
      }
    MultiplayerFeatures.fillGlobal(
      playerCount = 6,
      myNextTotal = 20,
      myNextProj = 220f,
      myNextTurnsLeft = 12,
      opponents = opps6P,
      oppCount = 5,
      out = globalOut,
    )
    assertClose(globalOut[0], 1f)
    globalOut[1] shouldBe 0f
    globalOut[2] shouldBe 1f
    assertClose(globalOut[8], (20f - 50f) / 100f) // closest ahead total is 50 (not 90!)
    assertClose(globalOut[9], (220f - 250f) / 100f) // closest ahead proj is 250
    globalOut[10] shouldBe 0f // nobody behind
    globalOut[11] shouldBe 0f // nobody proj behind
    globalOut[12] shouldBe 1f // last place
    globalOut[13] shouldBe 1f // last place
    val probs6P = FloatArray(5) { idx -> expectedPairwiseWinProb(20, 220f, 12, opps6P[idx]) }
    assertClose(globalOut[14], probs6P.fold(1f) { acc, p -> acc * p })
    assertClose(globalOut[15], probs6P.sumOf { (1f - it).toDouble() }.toFloat() / 5f)
    assertClose(globalOut[16], naiveExpectedTopHeavy(6, probs6P))
  }

  @Test
  fun varianceGaussianWinProbAndPoissonBinomialFeaturesAreMonotonicExactAndPermutationInvariant() {
    val oppOut = FloatArray(MultiplayerFeatures.OPP_DIM)
    val globalOut = FloatArray(MultiplayerFeatures.GLOBAL_DIM)

    // 0. Category-invariant base turn variance schedule.
    MultiplayerFeatures.baseTurnVariance(-1) shouldBe 0f
    MultiplayerFeatures.baseTurnVariance(0) shouldBe 0f
    assertClose(MultiplayerFeatures.baseTurnVariance(1), 115f)
    assertClose(MultiplayerFeatures.baseTurnVariance(13), 1495f)

    // 1. Exact terminal step (1f / 0.5f / 0f) when myNextTurnsLeft == 0 && oppTurnsLeft == 0.
    val completeOpp200 =
      OpponentSnapshot(openMask = 0, cappedUpper = 63, grandTotal = 200, soloExpectedRemaining = 0f)
    MultiplayerFeatures.fillOpponent(completeOpp200, 201, 201f, 0, oppOut)
    oppOut[26] shouldBe 0f
    assertClose(oppOut[27], 1f / 5f)
    oppOut[28] shouldBe 1f

    MultiplayerFeatures.fillOpponent(completeOpp200, 200, 200f, 0, oppOut)
    oppOut[27] shouldBe 0f
    oppOut[28] shouldBe 0.5f

    MultiplayerFeatures.fillOpponent(completeOpp200, 199, 199f, 0, oppOut)
    assertClose(oppOut[27], -1f / 5f)
    oppOut[28] shouldBe 0f

    // 2P terminal tie -> approxFirstProb = 0.5, approxExpectedRankNorm = 0.5, TopHeavy = 0.5.
    MultiplayerFeatures.fillGlobal(2, 200, 200f, 0, arrayOf(completeOpp200), 1, globalOut)
    globalOut[14] shouldBe 0.5f
    globalOut[15] shouldBe 0.5f
    globalOut[16] shouldBe 0.5f

    // 2. Mixed 3P endgame: I finished at 220 (myNextTurnsLeft = 0), opp0 finished at 219 (p0 = 1f),
    // opp1 still has CHANCE open at 195 + 23 = 218.
    val oppDone219 =
      OpponentSnapshot(openMask = 0, cappedUpper = 63, grandTotal = 219, soloExpectedRemaining = 0f)
    val oppLive =
      OpponentSnapshot(
        openMask = 1 shl YahtzeeCategory.CHANCE.ordinal,
        cappedUpper = 63,
        grandTotal = 195,
        soloExpectedRemaining = 23f,
      )
    MultiplayerFeatures.fillGlobal(
      playerCount = 3,
      myNextTotal = 220,
      myNextProj = 220f,
      myNextTurnsLeft = 0,
      opponents = arrayOf(oppDone219, oppLive),
      oppCount = 2,
      out = globalOut,
    )
    val pLive = expectedPairwiseWinProb(220, 220f, 0, oppLive)
    assertClose(globalOut[14], pLive) // 1.0 * pLive
    assertClose(globalOut[15], (1f - pLive) / 2f) // (0 + (1 - pLive)) / 2
    assertClose(globalOut[16], pLive * 1f + (1f - pLive) * (1f / 3f))

    // 3. Strict monotonicity in myNextProj across early/mid-game 3P and 4P states.
    val midMask =
      (1 shl YahtzeeCategory.SIXES.ordinal) or
        (1 shl YahtzeeCategory.LARGE_STRAIGHT.ordinal) or
        (1 shl YahtzeeCategory.YAHTZEE.ordinal) or
        (1 shl YahtzeeCategory.CHANCE.ordinal)
    val opps3P =
      arrayOf(
        OpponentSnapshot(midMask, 45, 130, 80f), // proj 210
        OpponentSnapshot(
          openMask =
            (1 shl YahtzeeCategory.FOUR_OF_A_KIND.ordinal) or
              (1 shl YahtzeeCategory.CHANCE.ordinal),
          cappedUpper = 63,
          grandTotal = 185,
          soloExpectedRemaining = 40f,
        ), // proj 225
      )
    val projGrid = floatArrayOf(150f, 185f, 210f, 225f, 250f, 290f)
    var prevZ = Float.NEGATIVE_INFINITY
    var prevPairP = -1f
    var prevFirstP = -1f
    var prevRankNorm = 2f
    var prevTopHeavy = -1f
    for (proj in projGrid) {
      MultiplayerFeatures.fillOpponent(opps3P[0], 130, proj, 4, oppOut)
      MultiplayerFeatures.fillGlobal(3, 130, proj, 4, opps3P, 2, globalOut)
      (oppOut[27] > prevZ).shouldBeTrue()
      (oppOut[28] > prevPairP).shouldBeTrue()
      (globalOut[14] > prevFirstP).shouldBeTrue()
      (globalOut[15] < prevRankNorm).shouldBeTrue()
      (globalOut[16] > prevTopHeavy).shouldBeTrue()
      prevZ = oppOut[27]
      prevPairP = oppOut[28]
      prevFirstP = globalOut[14]
      prevRankNorm = globalOut[15]
      prevTopHeavy = globalOut[16]
    }

    // Clamping at +/-5 sigma.
    MultiplayerFeatures.fillOpponent(opps3P[0], 500, 1000f, 4, oppOut)
    oppOut[27] shouldBe 1f
    MultiplayerFeatures.fillOpponent(opps3P[0], 0, -500f, 4, oppOut)
    oppOut[27] shouldBe -1f

    // 4. Exact 4P Poisson-binomial verification and permutation invariance across all 6 orderings.
    val opps4P =
      arrayOf(
        OpponentSnapshot(midMask, 45, 110, 80f), // proj 190
        OpponentSnapshot(1 shl YahtzeeCategory.CHANCE.ordinal, 63, 200, 22f), // proj 222
        OpponentSnapshot(YahtzeeDiceMath.ALL_OPEN_MASK, 0, 0, 245f), // proj 245
      )
    val expectedProbs4P = FloatArray(3) { i -> expectedPairwiseWinProb(140, 220f, 4, opps4P[i]) }
    val expectedFirst4P = expectedProbs4P[0] * expectedProbs4P[1] * expectedProbs4P[2]
    val expectedRank4P =
      ((1f - expectedProbs4P[0]) + (1f - expectedProbs4P[1]) + (1f - expectedProbs4P[2])) / 3f
    val expectedTopHeavy4P = naiveExpectedTopHeavy(4, expectedProbs4P)

    val permutations =
      arrayOf(
        intArrayOf(0, 1, 2),
        intArrayOf(0, 2, 1),
        intArrayOf(1, 0, 2),
        intArrayOf(1, 2, 0),
        intArrayOf(2, 0, 1),
        intArrayOf(2, 1, 0),
      )
    for (perm in permutations) {
      val permuted = Array(3) { k -> opps4P[perm[k]] }
      MultiplayerFeatures.fillGlobal(4, 140, 220f, 4, permuted, 3, globalOut)
      assertClose(globalOut[14], expectedFirst4P)
      assertClose(globalOut[15], expectedRank4P)
      assertClose(globalOut[16], expectedTopHeavy4P)
    }
  }

  @Test
  fun approxExpectedTopHeavyIsCategoryInvariantForSameTurnAndStrictlyMonotonicInProjection() {
    // Compare two post-turn states on Round 1 (myNextTurnsLeft = 12) with identical myNextProj:
    // State A closed YAHTZEE (low remaining variance), State B closed ONES (high remaining
    // variance). Leading against opponent(s), a category-dependent Gaussian denominator would
    // falsely reward scratching YAHTZEE=0; baseTurnVariance eliminates that distortion completely
    // while keeping selfFeatures[28] and oppFeatures[26] category-specific.
    val closedYahtzeeMask =
      YahtzeeDiceMath.ALL_OPEN_MASK xor (1 shl YahtzeeCategory.YAHTZEE.ordinal)
    val closedOnesMask = YahtzeeDiceMath.ALL_OPEN_MASK xor (1 shl YahtzeeCategory.ONES.ordinal)
    val turnsLeft = YahtzeeDiceMath.openCountTable[closedYahtzeeMask]
    turnsLeft shouldBe 12
    YahtzeeDiceMath.openCountTable[closedOnesMask] shouldBe turnsLeft

    val selfA = FloatArray(MultiplayerFeatures.SELF_DIM)
    val selfB = FloatArray(MultiplayerFeatures.SELF_DIM)
    MultiplayerFeatures.fillSelf(closedYahtzeeMask, 0, 40, 220f, selfA)
    MultiplayerFeatures.fillSelf(closedOnesMask, 3, 40, 220f, selfB)
    // DeepSets still receives exact category-specific remaining std dev (ONES closed keeps Yahtzee
    // open -> strictly larger remaining std dev than YAHTZEE closed).
    (selfB[28] > selfA[28]).shouldBeTrue()

    val oppSameTurnsLowVar =
      OpponentSnapshot(
        openMask = closedYahtzeeMask,
        cappedUpper = 0,
        grandTotal = 20,
        soloExpectedRemaining = 215f,
      ) // proj = 235
    val oppSameTurnsHighVar =
      OpponentSnapshot(
        openMask = closedOnesMask,
        cappedUpper = 3,
        grandTotal = 20,
        soloExpectedRemaining = 215f,
      ) // proj = 235
    val opps4P =
      arrayOf(
        oppSameTurnsLowVar,
        OpponentSnapshot(
          openMask = closedOnesMask,
          cappedUpper = 2,
          grandTotal = 35,
          soloExpectedRemaining = 210f,
        ), // proj = 245
        OpponentSnapshot(
          openMask =
            YahtzeeDiceMath.ALL_OPEN_MASK xor (1 shl YahtzeeCategory.LARGE_STRAIGHT.ordinal),
          cappedUpper = 0,
          grandTotal = 40,
          soloExpectedRemaining = 215f,
        ), // proj = 255
      )

    // Opponent features: exact category-specific std at [26] differs across oppSameTurnsLowVar vs
    // oppSameTurnsHighVar, while zScore [27] and pairwiseWinProb [28] are bit-exact equal!
    val oppOutLow = FloatArray(MultiplayerFeatures.OPP_DIM)
    val oppOutHigh = FloatArray(MultiplayerFeatures.OPP_DIM)
    MultiplayerFeatures.fillOpponent(oppSameTurnsLowVar, 40, 260f, turnsLeft, oppOutLow)
    MultiplayerFeatures.fillOpponent(oppSameTurnsHighVar, 40, 260f, turnsLeft, oppOutHigh)
    (oppOutHigh[26] > oppOutLow[26]).shouldBeTrue()
    oppOutLow[27].toBits() shouldBe oppOutHigh[27].toBits()
    oppOutLow[28].toBits() shouldBe oppOutHigh[28].toBits()

    // Exact player symmetry when both players have the same turnsLeft and swapped projections.
    val oppOutSwapA = FloatArray(MultiplayerFeatures.OPP_DIM)
    val oppOutSwapB = FloatArray(MultiplayerFeatures.OPP_DIM)
    val snapA = OpponentSnapshot(closedYahtzeeMask, 0, 50, 210f) // proj 260
    val snapB = OpponentSnapshot(closedOnesMask, 3, 20, 215f) // proj 235
    MultiplayerFeatures.fillOpponent(snapB, 50, 260f, turnsLeft, oppOutSwapA)
    MultiplayerFeatures.fillOpponent(snapA, 20, 235f, turnsLeft, oppOutSwapB)
    assertClose(oppOutSwapA[27], -oppOutSwapB[27])
    assertClose(oppOutSwapA[28] + oppOutSwapB[28], 1f)

    // Same-turn, same-projection states with different closed categories (e.g. scratching
    // YAHTZEE = 0 with total=40 vs scoring ONES = 3 with total=43, or varying the opponent's
    // closed category) produce bit-exact identical approxExpectedTopHeavy (and dp0 / rank)
    // whether leading or trailing in both 2P and 4P.
    val globalA = FloatArray(MultiplayerFeatures.GLOBAL_DIM)
    val globalB = FloatArray(MultiplayerFeatures.GLOBAL_DIM)
    val globalSelfA = FloatArray(MultiplayerFeatures.GLOBAL_DIM)
    val globalSelfB = FloatArray(MultiplayerFeatures.GLOBAL_DIM)
    for (proj in floatArrayOf(210f, 235f, 260f, 285f)) {
      // Vary opponent's closed category (same oppTurnsLeft & oppProj).
      MultiplayerFeatures.fillGlobal(
        2,
        40,
        proj,
        turnsLeft,
        arrayOf(oppSameTurnsLowVar),
        1,
        globalA,
      )
      MultiplayerFeatures.fillGlobal(
        2,
        40,
        proj,
        turnsLeft,
        arrayOf(oppSameTurnsHighVar),
        1,
        globalB,
      )
      globalA[14].toBits() shouldBe globalB[14].toBits()
      globalA[15].toBits() shouldBe globalB[15].toBits()
      globalA[MultiplayerFeatures.GLOBAL_INDEX_APPROX_TOP_HEAVY].toBits() shouldBe
        globalB[MultiplayerFeatures.GLOBAL_INDEX_APPROX_TOP_HEAVY].toBits()

      // Vary our own post-turn state (closed YAHTZEE=0 total=40 vs closed ONES=3 total=43,
      // equal myNextTurnsLeft=12 and equal myNextProj) in both 2P and 4P.
      MultiplayerFeatures.fillSelf(closedYahtzeeMask, 0, 40, proj - 40f, selfA)
      MultiplayerFeatures.fillSelf(closedOnesMask, 3, 43, proj - 43f, selfB)
      (selfB[28] > selfA[28]).shouldBeTrue()
      MultiplayerFeatures.fillGlobal(
        2,
        40,
        proj,
        turnsLeft,
        arrayOf(oppSameTurnsHighVar),
        1,
        globalSelfA,
      )
      MultiplayerFeatures.fillGlobal(
        2,
        43,
        proj,
        turnsLeft,
        arrayOf(oppSameTurnsHighVar),
        1,
        globalSelfB,
      )
      globalSelfA[14].toBits() shouldBe globalSelfB[14].toBits()
      globalSelfA[15].toBits() shouldBe globalSelfB[15].toBits()
      globalSelfA[MultiplayerFeatures.GLOBAL_INDEX_APPROX_TOP_HEAVY].toBits() shouldBe
        globalSelfB[MultiplayerFeatures.GLOBAL_INDEX_APPROX_TOP_HEAVY].toBits()

      MultiplayerFeatures.fillGlobal(4, 40, proj, turnsLeft, opps4P, 3, globalSelfA)
      MultiplayerFeatures.fillGlobal(4, 43, proj, turnsLeft, opps4P, 3, globalSelfB)
      globalSelfA[14].toBits() shouldBe globalSelfB[14].toBits()
      globalSelfA[15].toBits() shouldBe globalSelfB[15].toBits()
      globalSelfA[MultiplayerFeatures.GLOBAL_INDEX_APPROX_TOP_HEAVY].toBits() shouldBe
        globalSelfB[MultiplayerFeatures.GLOBAL_INDEX_APPROX_TOP_HEAVY].toBits()
    }

    // Strict monotonicity in myNextProj on the same turn: any +1 pt projection gain strictly
    // increases approxExpectedTopHeavy in both 2P and 4P.
    var prev2p = -1f
    var prev4p = -1f
    for (projInt in 190..310 step 5) {
      val proj = projInt.toFloat()
      MultiplayerFeatures.fillGlobal(
        2,
        40,
        proj,
        turnsLeft,
        arrayOf(oppSameTurnsHighVar),
        1,
        globalA,
      )
      MultiplayerFeatures.fillGlobal(4, 40, proj, turnsLeft, opps4P, 3, globalB)
      val th2p = globalA[MultiplayerFeatures.GLOBAL_INDEX_APPROX_TOP_HEAVY]
      val th4p = globalB[MultiplayerFeatures.GLOBAL_INDEX_APPROX_TOP_HEAVY]
      (th2p > prev2p).shouldBeTrue()
      (th4p > prev4p).shouldBeTrue()
      prev2p = th2p
      prev4p = th4p
    }
  }

  @Test
  fun allExtractedFeaturesAreFiniteAcrossBoundaryCombinationsAndValidateInputs() {
    val soloBuf = FloatArray(SoloFeatures.DIM)
    val selfBuf = FloatArray(MultiplayerFeatures.SELF_DIM)
    val oppBuf = FloatArray(MultiplayerFeatures.OPP_DIM)
    val globalBuf = FloatArray(MultiplayerFeatures.GLOBAL_DIM)

    val sampleMasks =
      intArrayOf(
        0,
        1,
        1 shl 5,
        1 shl 12,
        0x3F,
        YahtzeeDiceMath.ALL_OPEN_MASK xor 0x3F,
        YahtzeeDiceMath.ALL_OPEN_MASK,
      )
    val sampleUppers = intArrayOf(0, 1, 31, 62, 63)

    for (mask in sampleMasks) {
      for (upper in sampleUppers) {
        SoloFeatures.fill(mask, upper, soloBuf)
        soloBuf.all { it.isFinite() }.shouldBeTrue()
        MultiplayerFeatures.fillSelf(mask, upper, 150, 42.5f, selfBuf)
        selfBuf.all { it.isFinite() }.shouldBeTrue()
      }
    }

    for (playerCount in 2..6) {
      val oppCount = playerCount - 1
      val opps =
        Array(oppCount) { i ->
          OpponentSnapshot(
            openMask = sampleMasks[i % sampleMasks.size],
            cappedUpper = sampleUppers[i % sampleUppers.size],
            grandTotal = 100 + i * 25,
            soloExpectedRemaining = if (sampleMasks[i % sampleMasks.size] == 0) 0f else 55f,
          )
        }
      for (opp in opps) {
        MultiplayerFeatures.fillOpponent(opp, 140, 195f, 3, oppBuf)
        oppBuf.all { it.isFinite() }.shouldBeTrue()
      }
      MultiplayerFeatures.fillGlobal(
        playerCount,
        140,
        195f,
        3,
        opps,
        oppCount,
        globalBuf,
      )
      globalBuf.all { it.isFinite() }.shouldBeTrue()
    }

    shouldThrow<IllegalArgumentException> { SoloFeatures.fill(-1, 0, soloBuf) }
    shouldThrow<IllegalArgumentException> { SoloFeatures.fill(0, 64, soloBuf) }
    shouldThrow<IllegalArgumentException> {
      SoloFeatures.fill(0, 0, FloatArray(SoloFeatures.DIM - 1))
    }
    shouldThrow<IllegalArgumentException> {
      OpponentSnapshot(
        openMask = 0,
        cappedUpper = 0,
        grandTotal = 100,
        soloExpectedRemaining = Float.NaN,
      )
    }
    val dummyOpp = OpponentSnapshot(0, 0, 100, 0f)
    shouldThrow<IllegalArgumentException> {
      MultiplayerFeatures.fillOpponent(dummyOpp, 100, 100f, -1, oppBuf)
    }
    shouldThrow<IllegalArgumentException> {
      MultiplayerFeatures.fillOpponent(dummyOpp, 100, Float.NaN, 0, oppBuf)
    }
    shouldThrow<IllegalArgumentException> {
      MultiplayerFeatures.fillGlobal(2, 100, 100f, 14, arrayOf(dummyOpp), 1, globalBuf)
    }
    shouldThrow<IllegalArgumentException> {
      MultiplayerFeatures.fillGlobal(
        7,
        100,
        100f,
        0,
        Array(6) { dummyOpp },
        6,
        globalBuf,
      )
    }
  }

  private fun expectedPairwiseWinProb(
    myNextTotal: Int,
    myNextProj: Float,
    myNextTurnsLeft: Int,
    opp: OpponentSnapshot,
  ): Float {
    val myBaseVar = MultiplayerFeatures.baseTurnVariance(myNextTurnsLeft)
    val oppBaseVar =
      MultiplayerFeatures.baseTurnVariance(YahtzeeDiceMath.openCountTable[opp.openMask])
    if (myBaseVar == 0f && oppBaseVar == 0f) {
      return when {
        myNextTotal > opp.grandTotal -> 1f
        myNextTotal == opp.grandTotal -> 0.5f
        else -> 0f
      }
    }
    val oppProj = opp.grandTotal + opp.soloExpectedRemaining
    val z = ((myNextProj - oppProj) / sqrt(myBaseVar + oppBaseVar + 1.0f)).coerceIn(-5f, 5f)
    return Activation.SIGMOID.apply(1.702f * z)
  }

  private fun naiveExpectedTopHeavy(playerCount: Int, winProbs: FloatArray): Float {
    val oppCount = winProbs.size
    val rewards = TopHeavyRewards.rankRewards(playerCount)
    var expected = 0.0
    val totalMasks = 1 shl oppCount
    for (mask in 0 until totalMasks) {
      var prob = 1.0
      var losses = 0
      for (j in 0 until oppCount) {
        if ((mask and (1 shl j)) != 0) {
          prob *= (1.0 - winProbs[j].toDouble())
          losses += 1
        } else {
          prob *= winProbs[j].toDouble()
        }
      }
      expected += prob * rewards[losses].toDouble()
    }
    return expected.toFloat()
  }

  private fun assertClose(actual: Float, expected: Float) {
    (abs(actual - expected) <= eps).shouldBeTrue()
  }
}
