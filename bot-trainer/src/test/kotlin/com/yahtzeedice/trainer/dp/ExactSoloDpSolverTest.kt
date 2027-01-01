package com.yahtzeedice.trainer.dp

import com.yahtzeedice.app.bot.expert.ExpertTurnEvaluator
import com.yahtzeedice.app.bot.expert.ExpertTurnScratch
import com.yahtzeedice.app.bot.expert.YahtzeeDiceMath
import com.yahtzeedice.app.engine.YahtzeeCategory
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.doubles.shouldBeLessThanOrEqual
import io.kotest.matchers.floats.shouldBeGreaterThanOrEqual
import io.kotest.matchers.floats.shouldBeLessThanOrEqual
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.longs.shouldBeLessThan
import io.kotest.matchers.shouldBe
import kotlin.math.abs
import kotlin.math.pow
import org.junit.Test

class ExactSoloDpSolverTest {

  companion object {
    // Lazily solved once and shared across read-only assertions so the suite stays fast.
    private val sharedDp: SoloDpTable by lazy { ExactSoloDpSolver.solve() }
  }

  @Test
  fun computeReachableMatchesBruteForceAndEdgeCases() {
    val reachable = ExactSoloDpSolver.computeReachable()
    reachable.size shouldBe ExactSoloDpSolver.STATE_COUNT

    // Independently enumerate all 6^6 upper count combinations for every upper closed subset.
    val expectedUpperReachable = BooleanArray(64 * 64)
    val closedCounts = IntArray(6)
    for (upperOpenMask in 0 until 64) {
      fun dfs(cat: Int, sum: Int) {
        if (cat == 6) {
          expectedUpperReachable[(upperOpenMask shl 6) or sum.coerceAtMost(63)] = true
          return
        }
        val isOpen = (upperOpenMask and (1 shl cat)) != 0
        if (isOpen) {
          dfs(cat + 1, sum)
        } else {
          val face = cat + 1
          for (count in 0..5) {
            closedCounts[cat] = count
            dfs(cat + 1, sum + count * face)
          }
        }
      }
      dfs(0, 0)
    }

    var expectedTotalReachable = 0
    for (openMask in 0..YahtzeeDiceMath.ALL_OPEN_MASK) {
      val upperOpenMask = openMask and 0x3F
      for (u in 0..YahtzeeDiceMath.UPPER_BONUS_CAP) {
        val idx = ExactSoloDpSolver.stateIndex(openMask, u)
        val expected = expectedUpperReachable[(upperOpenMask shl 6) or u]
        reachable[idx] shouldBe expected
        if (expected) expectedTotalReachable += 1
      }
    }

    // Specific edge cases.
    val allOpen = YahtzeeDiceMath.ALL_OPEN_MASK
    reachable[ExactSoloDpSolver.stateIndex(allOpen, 0)].shouldBeTrue()
    reachable[ExactSoloDpSolver.stateIndex(allOpen, 1)].shouldBeFalse()
    reachable[ExactSoloDpSolver.stateIndex(allOpen, 63)].shouldBeFalse()

    // Only Ones closed: valid upper subtotals are 0..5.
    val onesClosed = allOpen xor (1 shl YahtzeeCategory.ONES.ordinal)
    for (u in 0..5) {
      reachable[ExactSoloDpSolver.stateIndex(onesClosed, u)].shouldBeTrue()
    }
    reachable[ExactSoloDpSolver.stateIndex(onesClosed, 6)].shouldBeFalse()

    // Only Sixes closed: valid upper subtotals are {0, 6, 12, 18, 24, 30}.
    val sixesClosed = allOpen xor (1 shl YahtzeeCategory.SIXES.ordinal)
    for (u in 0..63) {
      reachable[ExactSoloDpSolver.stateIndex(sixesClosed, u)] shouldBe (u <= 30 && u % 6 == 0)
    }

    // All categories closed: every cappedUpper in 0..63 is reachable.
    for (u in 0..63) {
      reachable[ExactSoloDpSolver.stateIndex(0, u)].shouldBeTrue()
    }

    sharedDp.reachableCount shouldBe expectedTotalReachable
    println(
      "ExactSoloDpSolverTest: reachableCount=$expectedTotalReachable / ${ExactSoloDpSolver.STATE_COUNT}",
    )
  }

  @Test
  fun singleCategoryRound13MatchesExactClosedFormValues() {
    val dp = sharedDp
    val tol = 1e-4

    // 1. Only CHANCE open:
    // Single die 1 reroll EV = (3*3.5 + 4 + 5 + 6)/6 = 4.25
    // Single die 2 rerolls EV = (4*4.25 + 5 + 6)/6 = 14/3
    // 5 independent dice -> exact EV = 70/3 = 23.333333...
    val chanceMask = 1 shl YahtzeeCategory.CHANCE.ordinal
    val exactChanceEv = 70.0 / 3.0
    for (u in intArrayOf(0, 31, 62, 63)) {
      dp.isReachable(chanceMask, u).shouldBeTrue()
      abs(dp.valueAt(chanceMask, u).toDouble() - exactChanceEv) shouldBeLessThanOrEqual tol
    }

    // 2. Only YAHTZEE open:
    // Independently compute exact 3-roll Yahtzee probability via the 5-state Markov chain over
    // max-of-a-kind m in 1..5 (always keeping m dice of the modal face, switching if rerolled
    // dice form a larger multiplicity).
    // Known exact rational probability of rolling a Yahtzee in 3 rolls: 347,897 / 7,558,272.
    val exactYahtzeeProb = computeExact3RollYahtzeeProbability()
    val exactYahtzeeEv = 50.0 * exactYahtzeeProb
    abs(exactYahtzeeProb - (347_897.0 / 7_558_272.0)) shouldBeLessThanOrEqual 1e-12
    val yahtzeeMask = 1 shl YahtzeeCategory.YAHTZEE.ordinal
    abs(dp.valueAt(yahtzeeMask, 0).toDouble() - exactYahtzeeEv) shouldBeLessThanOrEqual tol
    abs(dp.valueAt(yahtzeeMask, 63).toDouble() - exactYahtzeeEv) shouldBeLessThanOrEqual tol

    // 3. Only ONES open:
    // Optimal strategy always keeps all 1s and rerolls non-1s, so final count K ~ Binomial(5, q)
    // with q = 1 - (5/6)^3 = 91/216, regardless of the upper bonus threshold (since reward is
    // strictly increasing in K).
    val onesMask = 1 shl YahtzeeCategory.ONES.ordinal
    val q = 1.0 - (5.0 / 6.0).pow(3) // 91 / 216
    val baseOnesEv = 5.0 * q // 455 / 216 ≈ 2.1064815
    val binomProbs = DoubleArray(6) { k -> binomialCoeff(5, k) * q.pow(k) * (1.0 - q).pow(5 - k) }

    // upper = 57 (max possible = 62 < 63): no bonus possible -> exact baseOnesEv.
    val valAt57 = dp.valueAt(onesMask, 57)
    abs(valAt57.toDouble() - baseOnesEv) shouldBeLessThanOrEqual tol

    // upper = 63 (bonus already clinched): same remaining EV as upper = 57 (exact bit equality).
    dp.valueAt(onesMask, 63).toBits() shouldBe valAt57.toBits()

    // upper = 58..62: clinch bonus (+35) whenever K >= 63 - u.
    for (u in 58..62) {
      val needed = 63 - u
      var clinchProb = 0.0
      for (k in needed..5) clinchProb += binomProbs[k]
      val exactEv = baseOnesEv + 35.0 * clinchProb
      abs(dp.valueAt(onesMask, u).toDouble() - exactEv) shouldBeLessThanOrEqual tol
    }

    // Specifically verify the big +35 clinch jump from u = 57 to u = 60.
    val valAt60 = dp.valueAt(onesMask, 60)
    val clinchJump60 = valAt60 - valAt57
    val expectedJump60 = 35.0 * (binomProbs[3] + binomProbs[4] + binomProbs[5])
    abs(clinchJump60.toDouble() - expectedJump60) shouldBeLessThanOrEqual tol
    (clinchJump60 > 10.0f).shouldBeTrue()
  }

  @Test
  fun fullSolveIsFastBitForBitDeterministicAndMatchesDoublePrecision() {
    val startNs = System.nanoTime()
    val dpDefault = ExactSoloDpSolver.solve()
    val defaultMs = (System.nanoTime() - startNs) / 1_000_000L

    val startSingleNs = System.nanoTime()
    val dpSingle = ExactSoloDpSolver.solve(workerCount = 1)
    val singleMs = (System.nanoTime() - startSingleNs) / 1_000_000L

    val startQuadNs = System.nanoTime()
    val dpQuad = ExactSoloDpSolver.solve(workerCount = 4)
    val quadMs = (System.nanoTime() - startQuadNs) / 1_000_000L

    println(
      "ExactSoloDpSolverTest: optimalStartValue=${dpDefault.optimalStartValue} " +
        "defaultMs=$defaultMs singleMs=$singleMs quadMs=$quadMs " +
        "reachableCount=${dpDefault.reachableCount}",
    )

    val maxAllowedMs = if (Runtime.getRuntime().availableProcessors() >= 4) 5_000L else 15_000L
    defaultMs shouldBeLessThan maxAllowedMs
    dpDefault.optimalStartValue.isFinite().shouldBeTrue()
    dpDefault.optimalStartValue shouldBeGreaterThanOrEqual 245.0f
    dpDefault.optimalStartValue shouldBeLessThanOrEqual 250.0f

    // 100% bit-for-bit identical across worker counts.
    dpSingle.values.contentEquals(dpQuad.values).shouldBeTrue()
    dpSingle.values.contentEquals(dpDefault.values).shouldBeTrue()
    dpSingle.reachable.contentEquals(dpQuad.reachable).shouldBeTrue()
    dpSingle.reachableCount shouldBe dpQuad.reachableCount
    dpSingle.optimalStartValue.toBits() shouldBe dpQuad.optimalStartValue.toBits()
    dpSingle shouldBe dpQuad
    dpSingle.hashCode() shouldBe dpQuad.hashCode()

    // Terminal openMask == 0 and unreachable states must be exact 0f; reachable states within
    // theoretical bounds.
    for (openMask in 0..YahtzeeDiceMath.ALL_OPEN_MASK) {
      for (u in 0..YahtzeeDiceMath.UPPER_BONUS_CAP) {
        val idx = ExactSoloDpSolver.stateIndex(openMask, u)
        val v = dpDefault.values[idx]
        if (!dpDefault.reachable[idx] || openMask == 0) {
          v shouldBe 0f
        } else {
          v.isFinite().shouldBeTrue()
          (v >= 0f).shouldBeTrue()
          (v <= YahtzeeDiceMath.maxRemainingTotal(openMask, u).toFloat() + 1e-3f).shouldBeTrue()
        }
      }
    }

    // Verify precision of Float32-backed DP against exact Double Bellman solve (< 1e-3 pt).
    val exactDoubleStart = computeExactDoubleOptimalStartValue(dpDefault.reachable)
    val precisionDrift = abs(dpDefault.optimalStartValue.toDouble() - exactDoubleStart)
    println(
      "ExactSoloDpSolverTest: exactDoubleStart=$exactDoubleStart " +
        "floatStart=${dpDefault.optimalStartValue} drift=$precisionDrift",
    )
    precisionDrift shouldBeLessThanOrEqual 1e-3
  }

  @Test
  fun bonusDeadSymmetryMatchesDirectBellmanEvaluationBitForBit() {
    val dp = sharedDp
    val scratch = ExpertTurnScratch()

    // Check representative masks with 0, 1, and 2 open upper categories.
    val sampleMasks =
      intArrayOf(
        1 shl YahtzeeCategory.CHANCE.ordinal,
        (1 shl YahtzeeCategory.YAHTZEE.ordinal) or (1 shl YahtzeeCategory.FULL_HOUSE.ordinal),
        (1 shl YahtzeeCategory.ONES.ordinal) or (1 shl YahtzeeCategory.CHANCE.ordinal),
        (1 shl YahtzeeCategory.ONES.ordinal) or
          (1 shl YahtzeeCategory.TWOS.ordinal) or
          (1 shl YahtzeeCategory.LARGE_STRAIGHT.ordinal),
      )

    for (openMask in sampleMasks) {
      for (u in 0..YahtzeeDiceMath.UPPER_BONUS_CAP) {
        if (!dp.isReachable(openMask, u)) continue
        val outcomeValues =
          ExpertTurnEvaluator.soloOutcomeTable(
            openMask = openMask,
            cappedUpper = u,
            outcomeValues = scratch.outcomeValues,
          ) { nextMask, nextUpper ->
            dp.valueAt(nextMask, nextUpper)
          }
        val directEv =
          ExpertTurnEvaluator.expectedTurnValueFromRoll0(openMask, outcomeValues, scratch)
        dp.valueAt(openMask, u).toBits() shouldBe directEv.toBits()
      }
    }
  }

  @Test
  fun evaluateExactPolicyMonteCarloMatchesDpOptimalStartValueThroughEngine() {
    val dp = sharedDp
    val games = 1_000
    val seed = 2026L

    val mcAvg = ExactSoloDpSolver.evaluateExactPolicyMonteCarlo(dp, games = games, seed = seed)
    val mcAvgRepeat =
      ExactSoloDpSolver.evaluateExactPolicyMonteCarlo(dp, games = games, seed = seed)
    val diff = abs(mcAvg - dp.optimalStartValue.toDouble())
    println(
      "ExactSoloDpSolverTest: MonteCarlo(games=$games, seed=$seed)=$mcAvg " +
        "vs dp.optimalStartValue=${dp.optimalStartValue} (diff=$diff)",
    )

    mcAvg shouldBe mcAvgRepeat
    diff shouldBeLessThanOrEqual 4.0
  }

  @Test
  fun collectVisitCountsIsDeterministicAcrossWorkerCountsAndRespectsInvariants() {
    val dp = sharedDp
    val games = 200
    val seed = 2026L

    // 1. Exact optimal play (epsilonExplore = 0.0f).
    val counts1 =
      ExactSoloDpSolver.collectVisitCounts(
        dp = dp,
        games = games,
        seed = seed,
        epsilonExplore = 0.0f,
        workerCount = 1,
      )
    val counts4 =
      ExactSoloDpSolver.collectVisitCounts(
        dp = dp,
        games = games,
        seed = seed,
        epsilonExplore = 0.0f,
        workerCount = 4,
      )
    counts1.contentEquals(counts4).shouldBeTrue()
    assertVisitCountInvariants(dp, counts1, games)

    // 2. Exploratory play (epsilonExplore = 0.15f).
    val explore1 =
      ExactSoloDpSolver.collectVisitCounts(
        dp = dp,
        games = games,
        seed = seed,
        epsilonExplore = 0.15f,
        workerCount = 1,
      )
    val explore4 =
      ExactSoloDpSolver.collectVisitCounts(
        dp = dp,
        games = games,
        seed = seed,
        epsilonExplore = 0.15f,
        workerCount = 4,
      )
    explore1.contentEquals(explore4).shouldBeTrue()
    assertVisitCountInvariants(dp, explore1, games)

    val optimalDistinct = counts1.count { it > 0 }
    val exploreDistinct = explore1.count { it > 0 }
    exploreDistinct shouldBeGreaterThan optimalDistinct

    // 3. Full exploration (epsilonExplore = 1.0f) still only visits reachable states.
    val fullExplore =
      ExactSoloDpSolver.collectVisitCounts(
        dp = dp,
        games = 50,
        seed = 99L,
        epsilonExplore = 1.0f,
        workerCount = 2,
      )
    assertVisitCountInvariants(dp, fullExplore, 50)

    // 4. Zero games returns all-zero array of STATE_COUNT length.
    val zeroCounts = ExactSoloDpSolver.collectVisitCounts(dp = dp, games = 0, seed = seed)
    zeroCounts.size shouldBe ExactSoloDpSolver.STATE_COUNT
    zeroCounts.sum() shouldBe 0
  }

  @Test
  fun inputValidationFailsFastOnInvalidArguments() {
    val dp = sharedDp

    shouldThrow<IllegalArgumentException> { ExactSoloDpSolver.stateIndex(-1, 0) }
    shouldThrow<IllegalArgumentException> {
      ExactSoloDpSolver.stateIndex(YahtzeeDiceMath.ALL_OPEN_MASK + 1, 0)
    }
    shouldThrow<IllegalArgumentException> { ExactSoloDpSolver.stateIndex(0, -1) }
    shouldThrow<IllegalArgumentException> {
      ExactSoloDpSolver.stateIndex(0, YahtzeeDiceMath.UPPER_BONUS_CAP + 1)
    }
    shouldThrow<IllegalArgumentException> { ExactSoloDpSolver.solve(workerCount = 0) }
    shouldThrow<IllegalArgumentException> {
      ExactSoloDpSolver.collectVisitCounts(dp, games = -1, seed = 1L)
    }
    shouldThrow<IllegalArgumentException> {
      ExactSoloDpSolver.collectVisitCounts(dp, games = 10, seed = 1L, epsilonExplore = -0.01f)
    }
    shouldThrow<IllegalArgumentException> {
      ExactSoloDpSolver.collectVisitCounts(dp, games = 10, seed = 1L, epsilonExplore = 1.01f)
    }
    shouldThrow<IllegalArgumentException> {
      ExactSoloDpSolver.collectVisitCounts(dp, games = 10, seed = 1L, epsilonExplore = Float.NaN)
    }
    shouldThrow<IllegalArgumentException> {
      ExactSoloDpSolver.collectVisitCounts(dp, games = 10, seed = 1L, workerCount = 0)
    }
    shouldThrow<IllegalArgumentException> {
      ExactSoloDpSolver.evaluateExactPolicyMonteCarlo(dp, games = 0, seed = 1L)
    }
    shouldThrow<IllegalArgumentException> {
      SoloDpTable(
        values = FloatArray(10),
        reachable = BooleanArray(ExactSoloDpSolver.STATE_COUNT),
        reachableCount = 0,
        optimalStartValue = 0f,
      )
    }
    shouldThrow<IllegalArgumentException> {
      SoloDpTable(
        values = FloatArray(ExactSoloDpSolver.STATE_COUNT),
        reachable = BooleanArray(ExactSoloDpSolver.STATE_COUNT),
        reachableCount = 0,
        optimalStartValue = Float.NaN,
      )
    }
  }

  private fun assertVisitCountInvariants(dp: SoloDpTable, counts: IntArray, games: Int) {
    counts.size shouldBe ExactSoloDpSolver.STATE_COUNT
    counts[ExactSoloDpSolver.stateIndex(YahtzeeDiceMath.ALL_OPEN_MASK, 0)] shouldBe games

    val sumByPopcount = IntArray(YahtzeeDiceMath.CATEGORY_COUNT + 1)
    var totalVisits = 0
    for (openMask in 0..YahtzeeDiceMath.ALL_OPEN_MASK) {
      val pop = YahtzeeDiceMath.openCountTable[openMask]
      for (u in 0..YahtzeeDiceMath.UPPER_BONUS_CAP) {
        val idx = ExactSoloDpSolver.stateIndex(openMask, u)
        val c = counts[idx]
        if (c > 0) {
          dp.reachable[idx].shouldBeTrue()
        }
        (c in 0..games).shouldBeTrue()
        sumByPopcount[pop] += c
        totalVisits += c
      }
    }

    totalVisits shouldBe games * (YahtzeeDiceMath.CATEGORY_COUNT + 1)
    for (pop in 0..YahtzeeDiceMath.CATEGORY_COUNT) {
      sumByPopcount[pop] shouldBe games
    }
  }

  private fun binomialCoeff(n: Int, k: Int): Double {
    var num = 1.0
    var den = 1.0
    for (i in 1..k) {
      num *= (n - k + i)
      den *= i
    }
    return num / den
  }

  /**
   * Computes the exact 3-roll probability of rolling a Yahtzee via direct enumeration of the
   * 5-state Markov chain over max-of-a-kind `m in 1..5`, independent of [YahtzeeDiceMath].
   */
  private fun computeExact3RollYahtzeeProbability(): Double {
    // Transition matrix T[m][m'] where m, m' in 0..5 (0 = initial roll of all 5 dice).
    val trans = Array(6) { DoubleArray(6) }
    val counts = IntArray(7)

    for (kept in 0..5) {
      val reroll = 5 - kept
      var total = 1
      repeat(reroll) { total *= 6 }
      val roll = IntArray(reroll)

      fun enumerate(pos: Int) {
        if (pos == reroll) {
          counts.fill(0)
          counts[1] = kept // WLOG kept dice all show face 1.
          for (i in 0 until reroll) counts[roll[i]] += 1
          var maxCount = 0
          for (f in 1..6) {
            if (counts[f] > maxCount) maxCount = counts[f]
          }
          trans[kept][maxCount] += 1.0
          return
        }
        for (face in 1..6) {
          roll[pos] = face
          enumerate(pos + 1)
        }
      }
      enumerate(0)
      for (next in 0..5) {
        trans[kept][next] /= total.toDouble()
      }
    }

    // 3 rolls = T^3 from state 0 to state 5.
    var dist = DoubleArray(6).apply { this[0] = 1.0 }
    repeat(3) {
      val next = DoubleArray(6)
      for (from in 0..5) {
        val p = dist[from]
        if (p == 0.0) continue
        for (to in 0..5) {
          next[to] += p * trans[from][to]
        }
      }
      dist = next
    }
    return dist[5]
  }

  /**
   * Independent full-Double DP solver using exact rational transition probabilities `ways / 6^r`
   * (no Float32 rounding anywhere) to verify Float32 DP numerical precision to `< 1e-3` pt.
   */
  private fun computeExactDoubleOptimalStartValue(reachable: BooleanArray): Double {
    // Recompute exact Double transition probabilities for every (hold, outcome) pair.
    val offsets = YahtzeeDiceMath.holdTransOffsets
    val transDice = YahtzeeDiceMath.holdTransDice
    val exactProbs = DoubleArray(YahtzeeDiceMath.HOLD_TRANSITION_COUNT)
    val factorials = intArrayOf(1, 1, 2, 6, 24, 120)
    val powersOf6 = doubleArrayOf(1.0, 6.0, 36.0, 216.0, 1296.0, 7776.0)
    val heldCounts = IntArray(7)
    val diceCounts = IntArray(7)

    for (h in 0 until YahtzeeDiceMath.HOLD_MULTISET_COUNT) {
      val held = YahtzeeDiceMath.holdMultisets[h]
      val reroll = YahtzeeDiceMath.DICE_COUNT - held.size
      val rFact = factorials[reroll]
      val denom = powersOf6[reroll]
      heldCounts.fill(0)
      for (f in held) heldCounts[f] += 1

      for (idx in offsets[h] until offsets[h + 1]) {
        val outcome = YahtzeeDiceMath.diceOutcomes[transDice[idx]]
        diceCounts.fill(0)
        for (f in outcome) diceCounts[f] += 1
        var multDenom = 1
        for (f in 1..6) {
          multDenom *= factorials[diceCounts[f] - heldCounts[f]]
        }
        exactProbs[idx] = (rFact / multDenom).toDouble() / denom
      }
    }

    val values = DoubleArray(ExactSoloDpSolver.STATE_COUNT)
    val outcomeValues =
      DoubleArray(YahtzeeDiceMath.CATEGORY_COUNT * YahtzeeDiceMath.MAX_SCORE_SLOTS)
    val roll3Val = DoubleArray(YahtzeeDiceMath.DICE_OUTCOME_COUNT)
    val holdEv2 = DoubleArray(YahtzeeDiceMath.HOLD_MULTISET_COUNT)
    val roll2Val = DoubleArray(YahtzeeDiceMath.DICE_OUTCOME_COUNT)
    val holdEv1 = DoubleArray(YahtzeeDiceMath.HOLD_MULTISET_COUNT)
    val slots = YahtzeeDiceMath.diceOutcomeScoreSlot

    val buckets = Array(YahtzeeDiceMath.CATEGORY_COUNT + 1) { ArrayList<Int>() }
    for (mask in 1..YahtzeeDiceMath.ALL_OPEN_MASK) {
      buckets[YahtzeeDiceMath.openCountTable[mask]].add(mask)
    }

    for (pop in 1..YahtzeeDiceMath.CATEGORY_COUNT) {
      for (openMask in buckets[pop]) {
        val rowBase = openMask shl 6
        val maxRemUpper = YahtzeeDiceMath.maxRemainingUpperTable[openMask]
        var hasDead = false
        var deadVal = 0.0

        for (u in 0..YahtzeeDiceMath.UPPER_BONUS_CAP) {
          val stateIdx = rowBase or u
          if (!reachable[stateIdx]) continue
          val isDead = u == 63 || u + maxRemUpper < 63
          if (isDead && hasDead) {
            values[stateIdx] = deadVal
            continue
          }

          for (c in 0 until YahtzeeDiceMath.CATEGORY_COUNT) {
            if ((openMask and (1 shl c)) == 0) continue
            val nextRow = (openMask xor (1 shl c)) shl 6
            val scores = YahtzeeDiceMath.categoryAchievableScores(c)
            val base = c * YahtzeeDiceMath.MAX_SCORE_SLOTS
            for (s in scores.indices) {
              val pts = scores[s]
              val bonus = YahtzeeDiceMath.upperBonusDelta(u, c, pts)
              val nextU = YahtzeeDiceMath.nextUpper(u, c, pts)
              outcomeValues[base + s] = pts + bonus + values[nextRow or nextU]
            }
          }

          for (d in 0 until YahtzeeDiceMath.DICE_OUTCOME_COUNT) {
            var best = Double.NEGATIVE_INFINITY
            val slotBase = d * YahtzeeDiceMath.CATEGORY_COUNT
            for (c in 0 until YahtzeeDiceMath.CATEGORY_COUNT) {
              if ((openMask and (1 shl c)) == 0) continue
              val v = outcomeValues[c * YahtzeeDiceMath.MAX_SCORE_SLOTS + slots[slotBase + c]]
              if (v > best) best = v
            }
            roll3Val[d] = best
          }

          for (h in 0 until YahtzeeDiceMath.HOLD_MULTISET_COUNT) {
            var ev = 0.0
            for (idx in offsets[h] until offsets[h + 1]) {
              ev += exactProbs[idx] * roll3Val[transDice[idx]]
            }
            holdEv2[h] = ev
          }

          for (d in 0 until YahtzeeDiceMath.DICE_OUTCOME_COUNT) {
            var best = roll3Val[d]
            val holds = YahtzeeDiceMath.nonFullHoldsForDice(d)
            for (i in holds.indices) {
              val ev = holdEv2[holds[i]]
              if (ev > best) best = ev
            }
            roll2Val[d] = best
          }

          for (h in 0 until YahtzeeDiceMath.HOLD_MULTISET_COUNT) {
            var ev = 0.0
            for (idx in offsets[h] until offsets[h + 1]) {
              ev += exactProbs[idx] * roll2Val[transDice[idx]]
            }
            holdEv1[h] = ev
          }

          var totalEv = 0.0
          for (idx in offsets[0] until offsets[1]) {
            val d = transDice[idx]
            var best = roll3Val[d]
            val holds = YahtzeeDiceMath.nonFullHoldsForDice(d)
            for (i in holds.indices) {
              val ev = holdEv1[holds[i]]
              if (ev > best) best = ev
            }
            totalEv += exactProbs[idx] * best
          }

          values[stateIdx] = totalEv
          if (isDead) {
            deadVal = totalEv
            hasDead = true
          }
        }
      }
    }

    return values[ExactSoloDpSolver.stateIndex(YahtzeeDiceMath.ALL_OPEN_MASK, 0)]
  }
}
