package com.yahtzeedice.app.bot.expert

import com.yahtzeedice.app.engine.YahtzeeCategory
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe
import kotlin.math.abs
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
    MultiplayerFeatures.SELF_DIM shouldBe 28
    MultiplayerFeatures.OPP_DIM shouldBe 26
    MultiplayerFeatures.GLOBAL_DIM shouldBe 14

    // Self features = 25 SoloFeatures + 3 total/remaining/projected ratios.
    val selfOut = FloatArray(MultiplayerFeatures.SELF_DIM)
    val soloOut = FloatArray(SoloFeatures.DIM)
    val myMask = (1 shl YahtzeeCategory.SIXES.ordinal) or (1 shl YahtzeeCategory.CHANCE.ordinal)
    SoloFeatures.fill(myMask, 51, soloOut)
    MultiplayerFeatures.fillSelf(myMask, 51, 180, 50f, selfOut)
    for (i in 0 until SoloFeatures.DIM) selfOut[i] shouldBe soloOut[i]
    assertClose(selfOut[25], 180f / 300f)
    assertClose(selfOut[26], 50f / 250f)
    assertClose(selfOut[27], 230f / 300f)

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
        ), // behind total (175), tied proj (200? wait: 175+25=200)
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

    // 2P case where I lead outright (no opponent ahead -> [8] = 0f, [9] = 0f) and opp is complete.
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
      MultiplayerFeatures.fillGlobal(playerCount, 140, 195f, 3, opps, oppCount, globalBuf)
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
  }

  private fun assertClose(actual: Float, expected: Float) {
    (abs(actual - expected) <= eps).shouldBeTrue()
  }
}
