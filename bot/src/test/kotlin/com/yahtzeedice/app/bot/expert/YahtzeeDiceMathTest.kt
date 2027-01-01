package com.yahtzeedice.app.bot.expert

import com.yahtzeedice.app.engine.PlayerScorecard
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeRules
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.floats.shouldBeWithinPercentageOf
import io.kotest.matchers.ints.shouldBeGreaterThanOrEqual
import io.kotest.matchers.ints.shouldBeLessThan
import io.kotest.matchers.shouldBe
import kotlin.math.abs
import org.junit.Test

class YahtzeeDiceMathTest {

  @Test
  fun combinatoricsSizesAndTransitionRowSumsAreExact() {
    YahtzeeDiceMath.diceOutcomes.size shouldBe 252
    YahtzeeDiceMath.holdMultisets.size shouldBe 462
    YahtzeeDiceMath.holdTransOffsets.size shouldBe 463
    YahtzeeDiceMath.holdTransDice.size shouldBe 4368
    YahtzeeDiceMath.holdTransProbs.size shouldBe 4368
    YahtzeeDiceMath.holdTransOffsets[0] shouldBe 0
    YahtzeeDiceMath.holdTransOffsets[462] shouldBe 4368

    // Verify dice outcomes are strictly sorted and unique.
    val uniqueDiceKeys = HashSet<List<Int>>(252)
    for (outcome in YahtzeeDiceMath.diceOutcomes) {
      outcome.size shouldBe 5
      for (i in 0 until 5) {
        (outcome[i] in 1..6).shouldBeTrue()
        if (i > 0) (outcome[i - 1] <= outcome[i]).shouldBeTrue()
      }
      uniqueDiceKeys.add(outcome.toList()).shouldBeTrue()
    }
    uniqueDiceKeys.size shouldBe 252

    // Verify hold multisets are sorted, unique, and have expected counts per size k = 0..5.
    val countBySize = IntArray(6)
    val uniqueHoldKeys = HashSet<List<Int>>(462)
    for (hold in YahtzeeDiceMath.holdMultisets) {
      (hold.size in 0..5).shouldBeTrue()
      countBySize[hold.size] += 1
      for (i in hold.indices) {
        (hold[i] in 1..6).shouldBeTrue()
        if (i > 0) (hold[i - 1] <= hold[i]).shouldBeTrue()
      }
      uniqueHoldKeys.add(hold.toList()).shouldBeTrue()
    }
    countBySize.toList() shouldBe listOf(1, 6, 21, 56, 126, 252)
    uniqueHoldKeys.size shouldBe 462

    // Verify every CSR row has strictly ascending dice indices, positive probs, and sums to 1.0.
    for (h in 0 until YahtzeeDiceMath.HOLD_MULTISET_COUNT) {
      val start = YahtzeeDiceMath.holdTransOffsets[h]
      val end = YahtzeeDiceMath.holdTransOffsets[h + 1]
      (end > start).shouldBeTrue()
      var rowSum = 0.0
      var prevDice = -1
      for (idx in start until end) {
        val d = YahtzeeDiceMath.holdTransDice[idx]
        val p = YahtzeeDiceMath.holdTransProbs[idx]
        (d in 0 until 252).shouldBeTrue()
        (d > prevDice).shouldBeTrue()
        (p > 0f && p <= 1f).shouldBeTrue()
        prevDice = d
        rowSum += p.toDouble()
      }
      (abs(rowSum - 1.0) <= 1e-5).shouldBeTrue()
    }

    // Spot-check known probabilities from empty hold (hold index 0):
    // Yahtzee [6,6,6,6,6]: 1 / 7776; Large straight [1,2,3,4,5]: 120 / 7776.
    val yahtzeeSixesIdx = YahtzeeDiceMath.diceToIndex(6, 6, 6, 6, 6)
    val straight15Idx = YahtzeeDiceMath.diceToIndex(1, 2, 3, 4, 5)
    var foundYahtzeeProb = -1f
    var foundStraightProb = -1f
    for (idx in YahtzeeDiceMath.holdTransOffsets[0] until YahtzeeDiceMath.holdTransOffsets[1]) {
      when (YahtzeeDiceMath.holdTransDice[idx]) {
        yahtzeeSixesIdx -> foundYahtzeeProb = YahtzeeDiceMath.holdTransProbs[idx]
        straight15Idx -> foundStraightProb = YahtzeeDiceMath.holdTransProbs[idx]
      }
    }
    foundYahtzeeProb.shouldBeWithinPercentageOf((1.0 / 7776.0).toFloat(), 1e-4)
    foundStraightProb.shouldBeWithinPercentageOf((120.0 / 7776.0).toFloat(), 1e-4)
  }

  @Test
  fun scoreTableAndAchievableScoreSlotsMatchYahtzeeRulesForAll3276Pairs() {
    YahtzeeDiceMath.scoreTable.size shouldBe 252 * 13
    YahtzeeDiceMath.diceOutcomeScoreSlot.size shouldBe 252 * 13

    val categories = YahtzeeCategory.entries
    for (d in 0 until YahtzeeDiceMath.DICE_OUTCOME_COUNT) {
      val dice = YahtzeeDiceMath.diceOutcomes[d].asList()
      for (c in 0 until YahtzeeDiceMath.CATEGORY_COUNT) {
        val expected = YahtzeeRules.standardScore(dice, categories[c])
        YahtzeeDiceMath.score(d, c) shouldBe expected
        val slot = YahtzeeDiceMath.scoreSlot(d, c)
        val achievable = YahtzeeDiceMath.categoryAchievableScores(c)
        achievable[slot] shouldBe expected
      }
    }

    // Verify achievable score lists are strictly ascending and within MAX_SCORE_SLOTS.
    for (c in 0 until YahtzeeDiceMath.CATEGORY_COUNT) {
      val achievable = YahtzeeDiceMath.categoryAchievableScores(c)
      (achievable.size in 2..YahtzeeDiceMath.MAX_SCORE_SLOTS).shouldBeTrue()
      for (i in 1 until achievable.size) {
        (achievable[i - 1] < achievable[i]).shouldBeTrue()
      }
    }
  }

  @Test
  fun diceToIndexMatchesAll7776OrderedTuplesAndValidatesInputs() {
    val freq = IntArray(YahtzeeDiceMath.DICE_OUTCOME_COUNT)
    for (d0 in 1..6) {
      for (d1 in 1..6) {
        for (d2 in 1..6) {
          for (d3 in 1..6) {
            for (d4 in 1..6) {
              val idx = YahtzeeDiceMath.diceToIndex(d0, d1, d2, d3, d4)
              val listIdx = YahtzeeDiceMath.diceToIndex(listOf(d0, d1, d2, d3, d4))
              idx shouldBe listIdx
              val sorted = intArrayOf(d0, d1, d2, d3, d4).apply { sort() }
              YahtzeeDiceMath.diceOutcomes[idx].toList() shouldBe sorted.toList()
              freq[idx] += 1
            }
          }
        }
      }
    }

    // Frequency of each outcome across 6^5 tuples must match empty-hold probability * 7776.
    for (idx in YahtzeeDiceMath.holdTransOffsets[0] until YahtzeeDiceMath.holdTransOffsets[1]) {
      val d = YahtzeeDiceMath.holdTransDice[idx]
      val p = YahtzeeDiceMath.holdTransProbs[idx]
      abs(freq[d] / 7776.0 - p.toDouble()).let { (it <= 1e-6).shouldBeTrue() }
    }

    shouldThrow<IllegalArgumentException> { YahtzeeDiceMath.diceToIndex(0, 1, 2, 3, 4) }
    shouldThrow<IllegalArgumentException> { YahtzeeDiceMath.diceToIndex(1, 2, 3, 4, 7) }
    shouldThrow<IllegalArgumentException> { YahtzeeDiceMath.diceToIndex(listOf(1, 2, 3, 4)) }
  }

  @Test
  fun nonFullHoldsForDiceCoversExactSubMultisetsStrictlySmallerThanFive() {
    // 5 distinct dice [1,2,3,4,5] -> 2^5 - 1 = 31 non-full holds.
    val straightIdx = YahtzeeDiceMath.diceToIndex(1, 2, 3, 4, 5)
    YahtzeeDiceMath.nonFullHoldsForDice(straightIdx).size shouldBe 31

    // 5 identical dice [6,6,6,6,6] -> 6 - 1 = 5 non-full holds (0..4 sixes).
    val yahtzeeIdx = YahtzeeDiceMath.diceToIndex(6, 6, 6, 6, 6)
    val yahtzeeHolds = YahtzeeDiceMath.nonFullHoldsForDice(yahtzeeIdx)
    yahtzeeHolds.size shouldBe 5
    yahtzeeHolds.map { YahtzeeDiceMath.holdMultisets[it].size } shouldBe listOf(0, 1, 2, 3, 4)

    // Verify invariants across all 252 dice outcomes.
    for (d in 0 until YahtzeeDiceMath.DICE_OUTCOME_COUNT) {
      val dice = YahtzeeDiceMath.diceOutcomes[d]
      val diceCounts = IntArray(7)
      for (face in dice) diceCounts[face] += 1
      var expectedSubMultisets = 1
      for (face in 1..6) expectedSubMultisets *= (diceCounts[face] + 1)

      val holds = YahtzeeDiceMath.nonFullHoldsForDice(d)
      holds.size shouldBe expectedSubMultisets - 1
      holds[0] shouldBe 0 // Empty hold always included

      val seen = HashSet<Int>(holds.size * 2)
      for (h in holds) {
        seen.add(h).shouldBeTrue()
        val multiset = YahtzeeDiceMath.holdMultisets[h]
        multiset.size shouldBeLessThan 5
        val holdCounts = IntArray(7)
        for (face in multiset) holdCounts[face] += 1
        for (face in 1..6) {
          diceCounts[face] shouldBeGreaterThanOrEqual holdCounts[face]
        }
      }
    }
  }

  @Test
  fun resolveStickyHoldMaskPreservesHeldDiceAndLeavesAtLeastOneUnheld() {
    val dice = listOf(3, 5, 3, 3, 6)
    val currentHeld = listOf(false, false, false, true, false)

    // Find hold multiset [3, 3].
    val holdTwoThrees =
      YahtzeeDiceMath.holdMultisets.indexOfFirst { it.contentEquals(intArrayOf(3, 3)) }
    val resolved = YahtzeeDiceMath.resolveStickyHoldMask(dice, currentHeld, holdTwoThrees)
    // Index 3 was already held, so preserve index 3 and pick leftmost unheld 3 (index 0).
    resolved shouldBe listOf(true, false, false, true, false)

    // Every non-full hold for these dice must resolve cleanly and keep at least one die unheld.
    val diceIdx = YahtzeeDiceMath.diceToIndex(dice)
    for (h in YahtzeeDiceMath.nonFullHoldsForDice(diceIdx)) {
      val mask = YahtzeeDiceMath.resolveStickyHoldMask(dice, currentHeld, h)
      mask.size shouldBe 5
      mask.any { !it }.shouldBeTrue()
      val heldFaces = dice.filterIndexed { index, _ -> mask[index] }.sorted()
      heldFaces shouldBe YahtzeeDiceMath.holdMultisets[h].toList()
    }

    // Requesting a hold multiset not contained in dice must fail fast.
    val holdTwoSixes =
      YahtzeeDiceMath.holdMultisets.indexOfFirst { it.contentEquals(intArrayOf(6, 6)) }
    shouldThrow<IllegalArgumentException> {
      YahtzeeDiceMath.resolveStickyHoldMask(dice, currentHeld, holdTwoSixes)
    }
  }

  @Test
  fun holdToIndexMapsAll462MultisetsAndDiceHoldMasksAndValidatesInputs() {
    for (h in 0 until YahtzeeDiceMath.HOLD_MULTISET_COUNT) {
      val multiset = YahtzeeDiceMath.holdMultisets[h].toList()
      YahtzeeDiceMath.holdToIndex(multiset) shouldBe h
      YahtzeeDiceMath.holdToIndex(multiset.reversed()) shouldBe h
    }

    // (dice, held) overload matches unsorted dice and empty/partial/full hold masks.
    val dice = listOf(6, 2, 5, 2, 1)
    YahtzeeDiceMath.holdToIndex(dice, listOf(false, false, false, false, false)) shouldBe 0
    YahtzeeDiceMath.holdToIndex(dice, listOf(true, true, false, true, false)) shouldBe
      YahtzeeDiceMath.holdToIndex(listOf(2, 2, 6))
    YahtzeeDiceMath.holdToIndex(dice, listOf(true, true, true, true, true)) shouldBe
      YahtzeeDiceMath.holdToIndex(listOf(1, 2, 2, 5, 6))

    shouldThrow<IllegalArgumentException> { YahtzeeDiceMath.holdToIndex(listOf(1, 2, 3, 4, 5, 6)) }
    shouldThrow<IllegalArgumentException> { YahtzeeDiceMath.holdToIndex(listOf(0)) }
    shouldThrow<IllegalArgumentException> { YahtzeeDiceMath.holdToIndex(listOf(7)) }
    shouldThrow<IllegalArgumentException> {
      YahtzeeDiceMath.holdToIndex(listOf(1, 2, 3, 4), listOf(true, false, false, false, false))
    }
    shouldThrow<IllegalArgumentException> {
      YahtzeeDiceMath.holdToIndex(listOf(1, 2, 3, 4, 5), listOf(true, false))
    }
    shouldThrow<IllegalArgumentException> {
      YahtzeeDiceMath.holdToIndex(listOf(1, 2, 3, 4, 7), listOf(true, false, false, false, false))
    }
  }

  @Test
  fun scorecardBitmaskHelpersAndLookupTablesAreExact() {
    val emptyCard = PlayerScorecard(name = "P1")
    YahtzeeDiceMath.openMaskOf(emptyCard) shouldBe YahtzeeDiceMath.ALL_OPEN_MASK
    YahtzeeDiceMath.cappedUpperOf(emptyCard) shouldBe 0
    YahtzeeDiceMath.openCountTable[YahtzeeDiceMath.ALL_OPEN_MASK] shouldBe 13
    YahtzeeDiceMath.openUpperCountTable[YahtzeeDiceMath.ALL_OPEN_MASK] shouldBe 6
    YahtzeeDiceMath.maxRemainingUpperTable[YahtzeeDiceMath.ALL_OPEN_MASK] shouldBe 105
    YahtzeeDiceMath.closedUpperParTable[YahtzeeDiceMath.ALL_OPEN_MASK] shouldBe 0
    YahtzeeDiceMath.closedUpperParTable[0] shouldBe 63
    YahtzeeDiceMath.maxRemainingTotalTable[YahtzeeDiceMath.ALL_OPEN_MASK] shouldBe 340
    YahtzeeDiceMath.maxRemainingTotal(YahtzeeDiceMath.ALL_OPEN_MASK, 0) shouldBe 375
    YahtzeeDiceMath.maxRemainingTotal(YahtzeeDiceMath.ALL_OPEN_MASK, 63) shouldBe 340

    // Closed upper par for any mask and its upper-section complement always sum to 63.
    for (mask in 0 until YahtzeeDiceMath.MASK_COUNT) {
      YahtzeeDiceMath.closedUpperParTable[mask] +
        YahtzeeDiceMath.closedUpperParTable[mask xor 0x3F] shouldBe 63
    }

    // Partial card with high upper subtotal caps at 63.
    val partial =
      PlayerScorecard(
        name = "P1",
        scores =
          mapOf(
            YahtzeeCategory.FIVES to 25,
            YahtzeeCategory.SIXES to 30,
            YahtzeeCategory.FOURS to 16,
            YahtzeeCategory.YAHTZEE to 50,
          ),
      )
    YahtzeeDiceMath.cappedUpperOf(partial) shouldBe 63
    val partialMask = YahtzeeDiceMath.openMaskOf(partial)
    YahtzeeDiceMath.openCountTable[partialMask] shouldBe 9
    YahtzeeDiceMath.openUpperCountTable[partialMask] shouldBe 3
    // Open upper: 1, 2, 3 -> maxRemainingUpper = 5*(1+2+3) = 30.
    YahtzeeDiceMath.maxRemainingUpperTable[partialMask] shouldBe 30
    // Closed upper par: 3*(4+5+6) = 45.
    YahtzeeDiceMath.closedUpperParTable[partialMask] shouldBe 45

    // Only SIXES open: test upper bonus reachability and delta.
    val sixesOnly = 1 shl YahtzeeCategory.SIXES.ordinal
    YahtzeeDiceMath.maxRemainingTotal(sixesOnly, 40) shouldBe 65 // 30 + 35 bonus
    YahtzeeDiceMath.maxRemainingTotal(sixesOnly, 32) shouldBe 30 // 32 + 30 = 62 < 63
    YahtzeeDiceMath.maxRemainingTotal(sixesOnly, 63) shouldBe 30 // bonus already earned

    YahtzeeDiceMath.isUpperCategory(0).shouldBeTrue()
    YahtzeeDiceMath.isUpperCategory(5).shouldBeTrue()
    YahtzeeDiceMath.isUpperCategory(6).shouldBeFalse()
    YahtzeeDiceMath.isUpperCategory(12).shouldBeFalse()

    YahtzeeDiceMath.nextUpper(55, YahtzeeCategory.SIXES.ordinal, 12) shouldBe 63
    YahtzeeDiceMath.nextUpper(55, YahtzeeCategory.CHANCE.ordinal, 25) shouldBe 55
    YahtzeeDiceMath.upperBonusDelta(55, YahtzeeCategory.SIXES.ordinal, 12) shouldBe 35
    YahtzeeDiceMath.upperBonusDelta(55, YahtzeeCategory.SIXES.ordinal, 6) shouldBe 0
    YahtzeeDiceMath.upperBonusDelta(63, YahtzeeCategory.SIXES.ordinal, 18) shouldBe 0
    YahtzeeDiceMath.upperBonusDelta(55, YahtzeeCategory.CHANCE.ordinal, 25) shouldBe 0

    // Remaining-score variance table & helper.
    val eps = 1e-4f
    YahtzeeDiceMath.openCategoryVarianceTable.size shouldBe YahtzeeDiceMath.MASK_COUNT
    YahtzeeDiceMath.openCategoryVarianceTable[0] shouldBe 0f
    (abs(YahtzeeDiceMath.openCategoryVarianceTable[YahtzeeDiceMath.ALL_OPEN_MASK] - 721.5f) <= eps)
      .shouldBeTrue()
    // Start of game: (721.5 + 280.0) * 1.45 = 1452.175 -> std dev ~ 38.11 pts.
    (abs(YahtzeeDiceMath.remainingScoreVariance(YahtzeeDiceMath.ALL_OPEN_MASK, 0) - 1452.175f) <=
        eps)
      .shouldBeTrue()
    // Upper bonus already clinched: 721.5 * 1.45 = 1046.175.
    (abs(YahtzeeDiceMath.remainingScoreVariance(YahtzeeDiceMath.ALL_OPEN_MASK, 63) - 1046.175f) <=
        eps)
      .shouldBeTrue()
    // Terminal openMask == 0 always has exact 0.0f variance.
    YahtzeeDiceMath.remainingScoreVariance(0, 0) shouldBe 0.0f
    YahtzeeDiceMath.remainingScoreVariance(0, 40) shouldBe 0.0f
    YahtzeeDiceMath.remainingScoreVariance(0, 63) shouldBe 0.0f
    // Reachable unclinched bonus adds +280; unreachable bonus does not.
    (abs(YahtzeeDiceMath.remainingScoreVariance(sixesOnly, 40) - (45.0f + 280.0f) * 1.45f) <= eps)
      .shouldBeTrue()
    (abs(YahtzeeDiceMath.remainingScoreVariance(sixesOnly, 32) - 45.0f * 1.45f) <= eps)
      .shouldBeTrue()
    (abs(YahtzeeDiceMath.remainingScoreVariance(sixesOnly, 63) - 45.0f * 1.45f) <= eps)
      .shouldBeTrue()
    val expectedBaseVars =
      floatArrayOf(
        1.5f,
        5.0f,
        11.0f,
        20.0f,
        31.0f,
        45.0f,
        36.0f,
        80.0f,
        75.0f,
        85.0f,
        210.0f,
        110.0f,
        12.0f,
      )
    for (c in 0 until YahtzeeDiceMath.CATEGORY_COUNT) {
      YahtzeeDiceMath.openCategoryVarianceTable[1 shl c] shouldBe expectedBaseVars[c]
    }
    shouldThrow<IllegalArgumentException> { YahtzeeDiceMath.remainingScoreVariance(-1, 0) }
    shouldThrow<IllegalArgumentException> { YahtzeeDiceMath.remainingScoreVariance(0, 64) }
  }

  @Test
  fun topHeavyRewardsMatchExactRationalCurveAndTieSplitting() {
    val eps = 1e-6f

    // Verify exact rank curves for N = 2..6.
    assertFloatArrayClose(TopHeavyRewards.rankRewards(2), floatArrayOf(1f, 0f), eps)
    assertFloatArrayClose(TopHeavyRewards.rankRewards(3), floatArrayOf(1f, 1f / 3f, 0f), eps)
    assertFloatArrayClose(
      TopHeavyRewards.rankRewards(4),
      floatArrayOf(1f, 3f / 7f, 1f / 7f, 0f),
      eps,
    )
    assertFloatArrayClose(
      TopHeavyRewards.rankRewards(5),
      floatArrayOf(1f, 7f / 15f, 3f / 15f, 1f / 15f, 0f),
      eps,
    )
    assertFloatArrayClose(
      TopHeavyRewards.rankRewards(6),
      floatArrayOf(1f, 15f / 31f, 7f / 31f, 3f / 31f, 1f / 31f, 0f),
      eps,
    )

    // Verify allocation-free rankReward(n, rank) matches rankRewards(n)[rank] across cached &
    // uncached player counts.
    for (n in 2..8) {
      val vec = TopHeavyRewards.rankRewards(n)
      for (r in 0 until n) {
        (abs(TopHeavyRewards.rankReward(n, r) - vec[r]) <= eps).shouldBeTrue()
      }
    }
    shouldThrow<IllegalArgumentException> { TopHeavyRewards.rankReward(1, 0) }
    shouldThrow<IllegalArgumentException> { TopHeavyRewards.rankReward(4, -1) }
    shouldThrow<IllegalArgumentException> { TopHeavyRewards.rankReward(4, 4) }

    // 2P tie -> [0.5, 0.5]
    assertFloatArrayClose(
      TopHeavyRewards.computeTerminalRewards(intArrayOf(220, 220)),
      floatArrayOf(0.5f, 0.5f),
      eps,
    )

    // 4P 2-way tie for 1st -> each gets (1 + 3/7)/2 = 5/7; 3rd gets 1/7; 4th gets 0.
    val fourWayScores = intArrayOf(250, 200, 250, 180)
    assertFloatArrayClose(
      TopHeavyRewards.computeTerminalRewards(fourWayScores),
      floatArrayOf(5f / 7f, 1f / 7f, 5f / 7f, 0f),
      eps,
    )

    // 3P all-way tie -> (1 + 1/3 + 0) / 3 = 4/9 each.
    assertFloatArrayClose(
      TopHeavyRewards.computeTerminalRewards(intArrayOf(190, 190, 190)),
      floatArrayOf(4f / 9f, 4f / 9f, 4f / 9f),
      eps,
    )

    // Verify single-player allocation-free helper agrees with computeTerminalRewards across cases.
    val testCases =
      listOf(
        intArrayOf(240, 210),
        intArrayOf(210, 210),
        intArrayOf(200, 250, 250),
        intArrayOf(260, 230, 230, 180),
        intArrayOf(300, 280, 260, 260, 260, 190),
      )
    for (scores in testCases) {
      val allRewards = TopHeavyRewards.computeTerminalRewards(scores)
      val rankSum = TopHeavyRewards.rankRewards(scores.size).sum()
      (abs(allRewards.sum() - rankSum) <= 1e-5f).shouldBeTrue()
      for (i in scores.indices) {
        val opps = IntArray(scores.size - 1)
        var k = 0
        for (j in scores.indices) {
          if (j != i) opps[k++] = scores[j]
        }
        val single = TopHeavyRewards.computePlayerTerminalReward(scores[i], opps)
        (abs(single - allRewards[i]) <= eps).shouldBeTrue()
      }
    }

    shouldThrow<IllegalArgumentException> { TopHeavyRewards.rankRewards(1) }
    shouldThrow<IllegalArgumentException> {
      TopHeavyRewards.computeTerminalRewards(intArrayOf(200))
    }
    shouldThrow<IllegalArgumentException> {
      TopHeavyRewards.computePlayerTerminalReward(200, IntArray(0))
    }
  }

  private fun assertFloatArrayClose(actual: FloatArray, expected: FloatArray, eps: Float) {
    actual.size shouldBe expected.size
    for (i in actual.indices) {
      (abs(actual[i] - expected[i]) <= eps).shouldBeTrue()
    }
  }
}
