package com.yahtzeedice.trainer.solo

import com.yahtzeedice.app.bot.expert.Activation
import com.yahtzeedice.app.bot.expert.ExpertTurnEvaluator
import com.yahtzeedice.app.bot.expert.MlpModel
import com.yahtzeedice.app.bot.expert.SoloFeatures
import com.yahtzeedice.app.bot.expert.YahtzeeDiceMath
import com.yahtzeedice.trainer.dp.ExactSoloDpSolver
import com.yahtzeedice.trainer.dp.SoloDpTable
import com.yahtzeedice.trainer.nn.AdamWOptimizer
import com.yahtzeedice.trainer.nn.DeterministicRng
import com.yahtzeedice.trainer.nn.MlpGradBuffer
import com.yahtzeedice.trainer.nn.ScalarLoss
import com.yahtzeedice.trainer.nn.TrainableMlp
import com.yahtzeedice.trainer.nn.cosineLearningRate
import com.yahtzeedice.trainer.nn.executeParallelChunks
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ThreadFactory
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * Hyperparameters and execution settings for Stage 1 Solo value-network distillation onto
 * [ExactSoloDpSolver].
 */
data class SoloTrainingConfig(
  val hiddenDims: List<Int> = listOf(192, 192),
  val epochs: Int = 120,
  val batchSize: Int = 1024,
  val maxLearningRate: Float = 2e-3f,
  val minLearningRate: Float = 5e-5f,
  val warmupEpochs: Int = 4,
  val weightDecay: Float = 1e-4f,
  val maxGradNorm: Float = 5.0f,
  val visitGames: Int = 50_000,
  val visitEpsilonExplore: Float = 0.05f,
  val baseUniformWeight: Float = 0.25f,
  val visitLogWeightScale: Float = 2.0f,
  val evalEveryEpochs: Int = 15,
  val seed: Long = 20260101L,
  val workerCount: Int = defaultWorkerCount(),
  val maxStates: Int? = null,
) {
  init {
    for (i in hiddenDims.indices) {
      require(hiddenDims[i] > 0) { "hiddenDims[$i] must be positive, got ${hiddenDims[i]}" }
    }
    require(epochs > 0) { "epochs must be positive, got $epochs" }
    require(batchSize > 0) { "batchSize must be positive, got $batchSize" }
    require(maxLearningRate.isFinite() && maxLearningRate >= 0f) {
      "maxLearningRate must be finite and non-negative, got $maxLearningRate"
    }
    require(minLearningRate.isFinite() && minLearningRate in 0f..maxLearningRate) {
      "minLearningRate must be finite and in [0, maxLearningRate ($maxLearningRate)], got $minLearningRate"
    }
    require(warmupEpochs >= 0) { "warmupEpochs must be non-negative, got $warmupEpochs" }
    require(weightDecay.isFinite() && weightDecay >= 0f) {
      "weightDecay must be finite and non-negative, got $weightDecay"
    }
    require(maxGradNorm.isFinite() && maxGradNorm >= 0f) {
      "maxGradNorm must be finite and non-negative, got $maxGradNorm"
    }
    require(visitGames >= 0) { "visitGames must be non-negative, got $visitGames" }
    require(visitEpsilonExplore.isFinite() && visitEpsilonExplore in 0f..1f) {
      "visitEpsilonExplore must be finite and in 0.0..1.0, got $visitEpsilonExplore"
    }
    require(baseUniformWeight.isFinite() && baseUniformWeight >= 0f) {
      "baseUniformWeight must be finite and non-negative, got $baseUniformWeight"
    }
    require(visitLogWeightScale.isFinite() && visitLogWeightScale >= 0f) {
      "visitLogWeightScale must be finite and non-negative, got $visitLogWeightScale"
    }
    require(baseUniformWeight > 0f || (visitLogWeightScale > 0f && visitGames > 0)) {
      "At least one positive sample weight source is required (baseUniformWeight > 0 or visitLogWeightScale > 0 with visitGames > 0)"
    }
    require(evalEveryEpochs > 0) { "evalEveryEpochs must be positive, got $evalEveryEpochs" }
    require(workerCount >= 1) { "workerCount must be >= 1, got $workerCount" }
    if (maxStates != null) {
      require(maxStates > 0) { "maxStates must be positive when provided, got $maxStates" }
    }
  }

  companion object {
    fun defaultWorkerCount(): Int = Runtime.getRuntime().availableProcessors().coerceIn(1, 64)

    /** Full production-strength solo distillation preset targeting `< 0.5` pt DP gap. */
    val THOROUGH: SoloTrainingConfig = SoloTrainingConfig()

    /** Fast deterministic preset suitable for unit tests and pipeline smoke verification. */
    val SMOKE: SoloTrainingConfig =
      SoloTrainingConfig(
        hiddenDims = listOf(32, 32),
        epochs = 3,
        batchSize = 512,
        warmupEpochs = 1,
        visitGames = 200,
        evalEveryEpochs = 3,
        maxStates = 8_192,
      )
  }
}

/**
 * Trained Stage 1 Solo value network together with exact zero-variance policy evaluation and RMSE
 * diagnostics against [ExactSoloDpSolver].
 */
data class SoloTrainingResult(
  val model: MlpModel,
  val exactDpOptimalValue: Float,
  val exactPolicyValue: Float,
  val dpGap: Float,
  val weightedRmsePoints: Float,
  val uniformRmsePoints: Float,
  val bestEpoch: Int,
  val elapsedMillis: Long,
  val config: SoloTrainingConfig,
) {
  init {
    require(model.inputDim == SoloFeatures.DIM && model.outputDim == 1) {
      "model schema must be (${SoloFeatures.DIM} -> 1), got (${model.inputDim} -> ${model.outputDim})"
    }
    require(exactDpOptimalValue.isFinite()) {
      "exactDpOptimalValue must be finite, got $exactDpOptimalValue"
    }
    require(exactPolicyValue.isFinite()) {
      "exactPolicyValue must be finite, got $exactPolicyValue"
    }
    require(dpGap.isFinite()) { "dpGap must be finite, got $dpGap" }
    require(weightedRmsePoints.isFinite() && weightedRmsePoints >= 0f) {
      "weightedRmsePoints must be finite and non-negative, got $weightedRmsePoints"
    }
    require(uniformRmsePoints.isFinite() && uniformRmsePoints >= 0f) {
      "uniformRmsePoints must be finite and non-negative, got $uniformRmsePoints"
    }
    require(bestEpoch in 1..config.epochs) {
      "bestEpoch must be in 1..${config.epochs}, got $bestEpoch"
    }
    require(elapsedMillis >= 0L) { "elapsedMillis must be non-negative, got $elapsedMillis" }
  }
}

/**
 * Exact, zero-Monte-Carlo-variance solo policy evaluator.
 *
 * Given an approximate remaining-value function (`predValues` or [MlpModel]), computes the exact
 * expected 13-round solo score achieved by [ExpertTurnEvaluator]'s 2-reroll greedy Bellman policy
 * induced by `predValues`.
 *
 * Because bonus-dead symmetry (`cappedUpper == 63 || cappedUpper + maxRemainingUpper < 63`) need
 * not hold for an approximate neural network whose features depend on `cappedUpper`, every
 * reachable `(openMask, cappedUpper)` state is evaluated directly bottom-up by `popcount(openMask)`
 * from `1` to `13`.
 */
object ExactSoloPolicyEvaluator {
  private const val UPPER_CAP_STATES: Int = YahtzeeDiceMath.UPPER_BONUS_CAP + 1 // 64
  private const val NON_FULL_HOLD_COUNT: Int =
    YahtzeeDiceMath.HOLD_MULTISET_COUNT - YahtzeeDiceMath.DICE_OUTCOME_COUNT // 210

  private val masksByPopcount: Array<IntArray>

  init {
    check(
      YahtzeeDiceMath.holdMultisets[NON_FULL_HOLD_COUNT - 1].size < YahtzeeDiceMath.DICE_COUNT,
    ) {
      "Expected holdMultisets[0 until $NON_FULL_HOLD_COUNT] to have size < ${YahtzeeDiceMath.DICE_COUNT}"
    }
    check(YahtzeeDiceMath.holdMultisets[NON_FULL_HOLD_COUNT].size == YahtzeeDiceMath.DICE_COUNT) {
      "Expected holdMultisets[$NON_FULL_HOLD_COUNT] to have size == ${YahtzeeDiceMath.DICE_COUNT}"
    }

    val buckets = Array(YahtzeeDiceMath.CATEGORY_COUNT + 1) { ArrayList<Int>() }
    for (mask in 1..YahtzeeDiceMath.ALL_OPEN_MASK) {
      buckets[YahtzeeDiceMath.openCountTable[mask]].add(mask)
    }
    masksByPopcount =
      Array(YahtzeeDiceMath.CATEGORY_COUNT + 1) { popcount -> buckets[popcount].toIntArray() }
  }

  /**
   * Computes the exact expected 13-round solo score of the policy induced by [model] with zero
   * Monte Carlo variance.
   *
   * Results are bit-for-bit deterministic regardless of [workerCount].
   */
  fun evaluateExactExpectedScore(
    model: MlpModel,
    dp: SoloDpTable,
    workerCount: Int = SoloTrainingConfig.defaultWorkerCount(),
  ): Float {
    validateSoloModelSchema(model)
    require(workerCount >= 1) { "workerCount must be >= 1, got $workerCount" }

    val executor = if (workerCount > 1) newDaemonPool(workerCount - 1, "solo-policy-eval") else null
    return try {
      val predValues =
        predictAllReachableValues(
          model = model,
          dp = dp,
          workerCount = workerCount,
          executor = executor,
        )
      evaluateExactExpectedScoreInternal(
        predValues = predValues,
        dp = dp,
        workerCount = workerCount,
        executor = executor,
      )
    } finally {
      if (executor != null) {
        shutdownAndAwaitTermination(executor)
      }
    }
  }

  /**
   * Computes the exact expected 13-round solo score of the policy induced by [predValues] (indexed
   * by [ExactSoloDpSolver.stateIndex]) with zero Monte Carlo variance.
   *
   * Terminal `openMask == 0` remaining values are always treated as exact `0f`, matching
   * [ExpertTurnEvaluator.soloOutcomeTable]. Results are bit-for-bit deterministic regardless of
   * [workerCount].
   */
  fun evaluateExactExpectedScore(
    predValues: FloatArray,
    dp: SoloDpTable,
    workerCount: Int = SoloTrainingConfig.defaultWorkerCount(),
  ): Float {
    require(predValues.size == ExactSoloDpSolver.STATE_COUNT) {
      "predValues size must be ${ExactSoloDpSolver.STATE_COUNT}, got ${predValues.size}"
    }
    require(workerCount >= 1) { "workerCount must be >= 1, got $workerCount" }

    val executor = if (workerCount > 1) newDaemonPool(workerCount - 1, "solo-policy-eval") else null
    return try {
      evaluateExactExpectedScoreInternal(
        predValues = predValues,
        dp = dp,
        workerCount = workerCount,
        executor = executor,
      )
    } finally {
      if (executor != null) {
        shutdownAndAwaitTermination(executor)
      }
    }
  }

  internal fun predictAllReachableValues(
    model: MlpModel,
    dp: SoloDpTable,
    workerCount: Int,
    executor: ExecutorService? = null,
    stateIndices: IntArray? = null,
    cachedInputs: Array<FloatArray>? = null,
    out: FloatArray = FloatArray(ExactSoloDpSolver.STATE_COUNT),
  ): FloatArray {
    validateSoloModelSchema(model)
    require(workerCount >= 1) { "workerCount must be >= 1, got $workerCount" }
    require(out.size == ExactSoloDpSolver.STATE_COUNT) {
      "out size must be ${ExactSoloDpSolver.STATE_COUNT}, got ${out.size}"
    }
    val indices = stateIndices ?: collectReachableNonTerminalStates(dp.reachable)
    if (cachedInputs != null) {
      require(cachedInputs.size == indices.size) {
        "cachedInputs size (${cachedInputs.size}) != stateIndices size (${indices.size})"
      }
    }

    // Ensure terminal states are exact 0f.
    out.fill(0f, 0, UPPER_CAP_STATES)
    if (indices.isEmpty()) return out

    val effectiveWorkers = minOf(workerCount, indices.size)
    executeParallelChunks(effectiveWorkers, executor) { workerIdx ->
      val start = (workerIdx.toLong() * indices.size / effectiveWorkers).toInt()
      val end = ((workerIdx + 1).toLong() * indices.size / effectiveWorkers).toInt()
      val featureBuf = if (cachedInputs == null) FloatArray(SoloFeatures.DIM) else null
      val scratchA = FloatArray(model.maxLayerWidth)
      val scratchB = FloatArray(model.maxLayerWidth)

      for (pos in start until end) {
        val stateIdx = indices[pos]
        val input =
          if (cachedInputs != null) {
            cachedInputs[pos]
          } else {
            SoloFeatures.fill(stateIdx ushr 6, stateIdx and 0x3F, featureBuf!!)
            featureBuf
          }
        val predicted = model.predictScalar(input, scratchA, scratchB) * SoloFeatures.VALUE_SCALE
        require(predicted.isFinite()) {
          "Non-finite solo prediction at stateIdx=$stateIdx: $predicted"
        }
        out[stateIdx] = predicted
      }
    }
    return out
  }

  internal fun evaluateExactExpectedScoreInternal(
    predValues: FloatArray,
    dp: SoloDpTable,
    workerCount: Int,
    executor: ExecutorService?,
  ): Float {
    require(predValues.size == ExactSoloDpSolver.STATE_COUNT) {
      "predValues size must be ${ExactSoloDpSolver.STATE_COUNT}, got ${predValues.size}"
    }
    require(workerCount >= 1) { "workerCount must be >= 1, got $workerCount" }
    val startStateIdx = ExactSoloDpSolver.stateIndex(YahtzeeDiceMath.ALL_OPEN_MASK, 0)
    require(dp.reachable[startStateIdx]) {
      "Start state (ALL_OPEN_MASK, 0) must be reachable in dp table"
    }

    for (idx in UPPER_CAP_STATES until ExactSoloDpSolver.STATE_COUNT) {
      if (dp.reachable[idx]) {
        require(predValues[idx].isFinite()) {
          "Non-finite predValues[$idx]: ${predValues[idx]}"
        }
      }
    }

    // Terminal openMask == 0 entries (0..63) are already 0.0.
    val truePolicyValues = DoubleArray(ExactSoloDpSolver.STATE_COUNT)
    val scratches = Array(workerCount) { PolicyEvalScratch() }

    for (popcount in 1..YahtzeeDiceMath.CATEGORY_COUNT) {
      val masks = masksByPopcount[popcount]
      val levelWorkers = minOf(workerCount, masks.size)
      if (levelWorkers == 1) {
        val scratch = scratches[0]
        for (i in masks.indices) {
          evaluateMask(masks[i], dp.reachable, predValues, truePolicyValues, scratch)
        }
      } else {
        val cursor = AtomicInteger(0)
        executeParallelChunks(levelWorkers, executor) { workerIdx ->
          val scratch = scratches[workerIdx]
          while (true) {
            if (Thread.currentThread().isInterrupted) {
              throw InterruptedException("Exact solo policy evaluation interrupted")
            }
            val maskPos = cursor.getAndIncrement()
            if (maskPos >= masks.size) break
            evaluateMask(masks[maskPos], dp.reachable, predValues, truePolicyValues, scratch)
          }
        }
      }
    }

    return truePolicyValues[startStateIdx].toFloat()
  }

  private fun evaluateMask(
    openMask: Int,
    reachable: BooleanArray,
    predValues: FloatArray,
    truePolicyValues: DoubleArray,
    scratch: PolicyEvalScratch,
  ) {
    val rowBase = openMask shl 6
    val predOutcomeValues = scratch.predOutcomeValues
    val trueOutcomeValues = scratch.trueOutcomeValues
    val predRoll3 = scratch.predRoll3
    val trueRoll3 = scratch.trueRoll3
    val predHold2 = scratch.predHold2
    val trueHold2 = scratch.trueHold2
    val predRoll2 = scratch.predRoll2
    val trueRoll2 = scratch.trueRoll2
    val predHold1 = scratch.predHold1
    val trueHold1 = scratch.trueHold1

    val slots = YahtzeeDiceMath.diceOutcomeScoreSlot
    val offsets = YahtzeeDiceMath.holdTransOffsets
    val transDice = YahtzeeDiceMath.holdTransDice
    val transProbs = YahtzeeDiceMath.holdTransProbs

    for (u in 0..YahtzeeDiceMath.UPPER_BONUS_CAP) {
      val stateIdx = rowBase or u
      if (!reachable[stateIdx]) continue

      populateOutcomeTables(
        openMask = openMask,
        cappedUpper = u,
        predValues = predValues,
        truePolicyValues = truePolicyValues,
        predOutcomeValues = predOutcomeValues,
        trueOutcomeValues = trueOutcomeValues,
      )

      // 1. Roll 3: pick best open category under predOutcomeValues; match ExpertTurnEvaluator's
      // uniform tie-breaking within tieTolerance(bestPred) when computing trueRoll3[d].
      for (d in 0 until YahtzeeDiceMath.DICE_OUTCOME_COUNT) {
        var bestPred = Float.NEGATIVE_INFINITY
        var secondBestPred = Float.NEGATIVE_INFINITY
        var bestTrue = 0.0
        val slotBase = d * YahtzeeDiceMath.CATEGORY_COUNT
        for (c in 0 until YahtzeeDiceMath.CATEGORY_COUNT) {
          if ((openMask and (1 shl c)) == 0) continue
          val idx = c * YahtzeeDiceMath.MAX_SCORE_SLOTS + slots[slotBase + c]
          val pv = predOutcomeValues[idx]
          if (pv > bestPred) {
            secondBestPred = bestPred
            bestPred = pv
            bestTrue = trueOutcomeValues[idx]
          } else if (pv > secondBestPred) {
            secondBestPred = pv
          }
        }
        predRoll3[d] = bestPred
        val tol = tieTolerance(bestPred)
        if (secondBestPred >= bestPred - tol) {
          val threshold = bestPred - tol
          var trueSum = 0.0
          var tieCount = 0
          for (c in 0 until YahtzeeDiceMath.CATEGORY_COUNT) {
            if ((openMask and (1 shl c)) == 0) continue
            val idx = c * YahtzeeDiceMath.MAX_SCORE_SLOTS + slots[slotBase + c]
            if (predOutcomeValues[idx] >= threshold) {
              trueSum += trueOutcomeValues[idx]
              tieCount += 1
            }
          }
          trueRoll3[d] = trueSum / tieCount.toDouble()
        } else {
          trueRoll3[d] = bestTrue
        }
      }

      // 2. Roll 2 hold expectations for all non-full holds (size 0..4).
      for (h in 0 until NON_FULL_HOLD_COUNT) {
        var predEv = 0.0
        var trueEv = 0.0
        for (idx in offsets[h] until offsets[h + 1]) {
          val p = transProbs[idx].toDouble()
          val dPrime = transDice[idx]
          predEv += p * predRoll3[dPrime].toDouble()
          trueEv += p * trueRoll3[dPrime]
        }
        predHold2[h] = predEv.toFloat()
        trueHold2[h] = trueEv
      }

      // 3. Roll 2 decisions: propagate Roll 1's planned predRoll2[d] = max(stop, bestHold) and
      // actual trueRoll2[d] under ExpertTurnEvaluator's early-stop and uniform tie-breaking rules.
      for (d in 0 until YahtzeeDiceMath.DICE_OUTCOME_COUNT) {
        val stopPred = predRoll3[d]
        val holds = YahtzeeDiceMath.nonFullHoldsForDice(d)
        var bestHoldPred = Float.NEGATIVE_INFINITY
        var secondHoldPred = Float.NEGATIVE_INFINITY
        var bestHoldTrue = 0.0
        for (i in holds.indices) {
          val h = holds[i]
          val pv = predHold2[h]
          if (pv > bestHoldPred) {
            secondHoldPred = bestHoldPred
            bestHoldPred = pv
            bestHoldTrue = trueHold2[h]
          } else if (pv > secondHoldPred) {
            secondHoldPred = pv
          }
        }
        predRoll2[d] = if (bestHoldPred > stopPred) bestHoldPred else stopPred

        val holdTol = tieTolerance(bestHoldPred)
        if (stopPred >= bestHoldPred - holdTol) {
          trueRoll2[d] = trueRoll3[d]
        } else if (secondHoldPred >= bestHoldPred - holdTol) {
          val threshold = bestHoldPred - holdTol
          var trueSum = 0.0
          var tieCount = 0
          for (i in holds.indices) {
            val h = holds[i]
            if (predHold2[h] >= threshold) {
              trueSum += trueHold2[h]
              tieCount += 1
            }
          }
          trueRoll2[d] = trueSum / tieCount.toDouble()
        } else {
          trueRoll2[d] = bestHoldTrue
        }
      }

      // 4. Roll 1 hold expectations for all non-full holds (size 0..4).
      for (h in 0 until NON_FULL_HOLD_COUNT) {
        var predEv = 0.0
        var trueEv = 0.0
        for (idx in offsets[h] until offsets[h + 1]) {
          val p = transProbs[idx].toDouble()
          val dPrime = transDice[idx]
          predEv += p * predRoll2[dPrime].toDouble()
          trueEv += p * trueRoll2[dPrime]
        }
        predHold1[h] = predEv.toFloat()
        trueHold1[h] = trueEv
      }

      // 5. Roll 1 decisions averaged over Roll 0 empty-hold (h = 0) initial dice distribution.
      var totalTrueEv = 0.0
      for (idx in offsets[0] until offsets[1]) {
        val d = transDice[idx]
        val stopPred = predRoll3[d]
        val holds = YahtzeeDiceMath.nonFullHoldsForDice(d)
        var bestHoldPred = Float.NEGATIVE_INFINITY
        var secondHoldPred = Float.NEGATIVE_INFINITY
        var bestHoldTrue = 0.0
        for (i in holds.indices) {
          val h = holds[i]
          val pv = predHold1[h]
          if (pv > bestHoldPred) {
            secondHoldPred = bestHoldPred
            bestHoldPred = pv
            bestHoldTrue = trueHold1[h]
          } else if (pv > secondHoldPred) {
            secondHoldPred = pv
          }
        }

        val holdTol = tieTolerance(bestHoldPred)
        val trueRoll1Val =
          if (stopPred >= bestHoldPred - holdTol) {
            trueRoll3[d]
          } else if (secondHoldPred >= bestHoldPred - holdTol) {
            val threshold = bestHoldPred - holdTol
            var trueSum = 0.0
            var tieCount = 0
            for (i in holds.indices) {
              val h = holds[i]
              if (predHold1[h] >= threshold) {
                trueSum += trueHold1[h]
                tieCount += 1
              }
            }
            trueSum / tieCount.toDouble()
          } else {
            bestHoldTrue
          }
        totalTrueEv += transProbs[idx].toDouble() * trueRoll1Val
      }

      truePolicyValues[stateIdx] = totalTrueEv
    }
  }

  private fun populateOutcomeTables(
    openMask: Int,
    cappedUpper: Int,
    predValues: FloatArray,
    truePolicyValues: DoubleArray,
    predOutcomeValues: FloatArray,
    trueOutcomeValues: DoubleArray,
  ) {
    for (cat in 0 until YahtzeeDiceMath.CATEGORY_COUNT) {
      if ((openMask and (1 shl cat)) == 0) continue
      val nextMask = openMask xor (1 shl cat)
      val nextRowBase = nextMask shl 6
      val scores = YahtzeeDiceMath.categoryAchievableScores(cat)
      val base = cat * YahtzeeDiceMath.MAX_SCORE_SLOTS

      if (YahtzeeDiceMath.isUpperCategory(cat) && cappedUpper < YahtzeeDiceMath.UPPER_BONUS_CAP) {
        for (slot in scores.indices) {
          val points = scores[slot]
          val bonus = YahtzeeDiceMath.upperBonusDelta(cappedUpper, cat, points)
          val nextUpper = YahtzeeDiceMath.nextUpper(cappedUpper, cat, points)
          val immediate = points + bonus
          if (nextMask == 0) {
            predOutcomeValues[base + slot] = immediate.toFloat()
            trueOutcomeValues[base + slot] = immediate.toDouble()
          } else {
            val nextState = nextRowBase or nextUpper
            predOutcomeValues[base + slot] = immediate + predValues[nextState]
            trueOutcomeValues[base + slot] = immediate.toDouble() + truePolicyValues[nextState]
          }
        }
      } else {
        val predFuture = if (nextMask == 0) 0f else predValues[nextRowBase or cappedUpper]
        val trueFuture = if (nextMask == 0) 0.0 else truePolicyValues[nextRowBase or cappedUpper]
        for (slot in scores.indices) {
          val points = scores[slot]
          predOutcomeValues[base + slot] = points + predFuture
          trueOutcomeValues[base + slot] = points.toDouble() + trueFuture
        }
      }
    }
  }

  private fun tieTolerance(reference: Float): Float =
    maxOf(ExpertTurnEvaluator.TIE_EPSILON, abs(reference) * ExpertTurnEvaluator.TIE_EPSILON)

  private class PolicyEvalScratch {
    val predOutcomeValues: FloatArray =
      FloatArray(YahtzeeDiceMath.CATEGORY_COUNT * YahtzeeDiceMath.MAX_SCORE_SLOTS)
    val trueOutcomeValues: DoubleArray =
      DoubleArray(YahtzeeDiceMath.CATEGORY_COUNT * YahtzeeDiceMath.MAX_SCORE_SLOTS)
    val predRoll3: FloatArray = FloatArray(YahtzeeDiceMath.DICE_OUTCOME_COUNT)
    val trueRoll3: DoubleArray = DoubleArray(YahtzeeDiceMath.DICE_OUTCOME_COUNT)
    val predHold2: FloatArray = FloatArray(NON_FULL_HOLD_COUNT)
    val trueHold2: DoubleArray = DoubleArray(NON_FULL_HOLD_COUNT)
    val predRoll2: FloatArray = FloatArray(YahtzeeDiceMath.DICE_OUTCOME_COUNT)
    val trueRoll2: DoubleArray = DoubleArray(YahtzeeDiceMath.DICE_OUTCOME_COUNT)
    val predHold1: FloatArray = FloatArray(NON_FULL_HOLD_COUNT)
    val trueHold1: DoubleArray = DoubleArray(NON_FULL_HOLD_COUNT)
  }
}

/**
 * Stage 1 Solo Distillation Trainer: trains a compact pure-Kotlin [MlpModel] (`25 -> hiddenDims ->
 * 1`, `SILU` hidden, `LINEAR` output) to approximate [ExactSoloDpSolver]'s optimal remaining-score
 * table using visit-weighted MSE loss, cosine-annealed AdamW, and exact zero-variance policy
 * checkpoint selection.
 */
object SoloDistillationTrainer {
  private const val SEED_SALT_VISITS: Long = 0x51A1_0001L
  private const val SEED_SALT_SUBSAMPLE: Long = 0x51A1_0002L
  private const val SEED_SALT_MODEL_INIT: Long = 0x51A1_0003L
  private const val SEED_SALT_SHUFFLE: Long = 0x51A1_0004L

  /**
   * Computes the visit-weighted distillation sample weight for a state visited [visitCount] times.
   */
  fun sampleWeight(visitCount: Int, config: SoloTrainingConfig): Float {
    require(visitCount >= 0) { "visitCount must be non-negative, got $visitCount" }
    return config.baseUniformWeight + config.visitLogWeightScale * ln(1.0 + visitCount).toFloat()
  }

  /**
   * Trains a Stage 1 Solo value network on [dp] under [config] and returns the best checkpoint
   * together with exact zero-variance policy evaluation and RMSE metrics.
   *
   * Execution is 100% bit-for-bit deterministic given `(config, dp)`.
   */
  fun train(
    config: SoloTrainingConfig,
    dp: SoloDpTable = ExactSoloDpSolver.solve(config.workerCount),
    logger: (String) -> Unit = ::println,
  ): SoloTrainingResult {
    val startNs = System.nanoTime()
    val rootRng = DeterministicRng(config.seed)

    val visitSeed = rootRng.derive(SEED_SALT_VISITS).nextLong()
    val visitCounts =
      ExactSoloDpSolver.collectVisitCounts(
        dp = dp,
        games = config.visitGames,
        seed = visitSeed,
        epsilonExplore = config.visitEpsilonExplore,
        workerCount = config.workerCount,
      )

    val allStateIndices = collectReachableNonTerminalStates(dp.reachable)
    require(allStateIndices.isNotEmpty()) {
      "dp table contains no reachable non-terminal states"
    }
    for (i in allStateIndices.indices) {
      val stateIdx = allStateIndices[i]
      require(dp.values[stateIdx].isFinite()) {
        "Non-finite dp.values[$stateIdx]: ${dp.values[stateIdx]}"
      }
    }
    val allWeights =
      FloatArray(allStateIndices.size) { i ->
        sampleWeight(visitCounts[allStateIndices[i]], config)
      }

    val maxStates = config.maxStates
    val fullDataset: Boolean
    val trainStateIndices =
      if (maxStates == null || maxStates >= allStateIndices.size) {
        fullDataset = true
        allStateIndices
      } else {
        fullDataset = false
        val shuffled = allStateIndices.copyOf()
        rootRng.derive(SEED_SALT_SUBSAMPLE).shuffle(shuffled)
        shuffled.copyOf(maxStates)
      }

    val trainCount = trainStateIndices.size
    val trainInputs =
      Array(trainCount) { i ->
        val stateIdx = trainStateIndices[i]
        FloatArray(SoloFeatures.DIM).also { buf ->
          SoloFeatures.fill(stateIdx ushr 6, stateIdx and 0x3F, buf)
        }
      }
    val trainTargets =
      FloatArray(trainCount) { i ->
        dp.values[trainStateIndices[i]] / SoloFeatures.VALUE_SCALE
      }
    val trainWeights =
      if (fullDataset) {
        allWeights
      } else {
        FloatArray(trainCount) { i -> sampleWeight(visitCounts[trainStateIndices[i]], config) }
      }

    val layerDims = IntArray(config.hiddenDims.size + 2)
    layerDims[0] = SoloFeatures.DIM
    for (i in config.hiddenDims.indices) {
      layerDims[i + 1] = config.hiddenDims[i]
    }
    layerDims[layerDims.lastIndex] = 1

    val mlp =
      TrainableMlp.init(
        layerDims = layerDims,
        hiddenActivation = Activation.SILU,
        outputActivation = Activation.LINEAR,
        rng = rootRng.derive(SEED_SALT_MODEL_INIT),
      )
    val optimizer =
      AdamWOptimizer(
        weightDecay = config.weightDecay,
        maxGradNorm = config.maxGradNorm,
      )

    val stepsPerEpoch =
      ((trainCount.toLong() + config.batchSize.toLong() - 1L) / config.batchSize.toLong()).toInt()
    val totalStepsLong = stepsPerEpoch.toLong() * config.epochs.toLong()
    require(totalStepsLong <= Int.MAX_VALUE) {
      "Total training steps overflow Int: $totalStepsLong"
    }
    val totalSteps = totalStepsLong.toInt()
    val warmupSteps =
      (stepsPerEpoch.toLong() * config.warmupEpochs.toLong())
        .coerceAtMost(Int.MAX_VALUE.toLong())
        .toInt()

    val shuffleRng = rootRng.derive(SEED_SALT_SHUFFLE)
    val order = IntArray(trainCount) { it }
    val workerBuffers = Array(config.workerCount) { MlpGradBuffer(mlp) }
    val predValuesScratch = FloatArray(ExactSoloDpSolver.STATE_COUNT)

    logger(
      "[solo-train] states=$trainCount/${allStateIndices.size} dims=${layerDims.joinToString("->")} " +
        "params=${mlp.parameterCount} epochs=${config.epochs} batch=${config.batchSize} " +
        "workers=${config.workerCount} dpOpt=${format4(dp.optimalStartValue)}",
    )

    val useExactPolicySelection = config.maxStates == null
    var bestModel: MlpModel? = null
    var bestEpoch = 1
    var bestExactPolicyValue = Float.NEGATIVE_INFINITY
    var bestSelectionWeightedRmse = Float.POSITIVE_INFINITY
    var bestFullWeightedRmse = Float.POSITIVE_INFINITY
    var bestFullUniformRmse = Float.POSITIVE_INFINITY

    val executor =
      if (config.workerCount > 1) newDaemonPool(config.workerCount - 1, "solo-distill") else null
    try {
      var globalStep = 0
      for (epoch in 1..config.epochs) {
        shuffleRng.shuffle(order)

        var epochLossSum = 0.0
        var epochWeightSum = 0.0
        var lastLr = config.maxLearningRate
        var batchStart = 0

        while (batchStart < trainCount) {
          val currentBatchSize = minOf(config.batchSize, trainCount - batchStart)
          val lr =
            cosineLearningRate(
              step = globalStep,
              totalSteps = totalSteps,
              maxLr = config.maxLearningRate,
              minLr = config.minLearningRate,
              warmupSteps = warmupSteps,
            )
          lastLr = lr
          val metrics =
            mlp.trainMinibatch(
              inputs = trainInputs,
              targets = trainTargets,
              weights = trainWeights,
              loss = ScalarLoss.Mse,
              optimizer = optimizer,
              learningRate = lr,
              workerCount = config.workerCount,
              executor = executor,
              workerBuffers = workerBuffers,
              indices = order,
              batchStart = batchStart,
              batchSize = currentBatchSize,
            )
          epochLossSum += metrics.meanLoss.toDouble() * metrics.weightSum
          epochWeightSum += metrics.weightSum
          globalStep += 1
          batchStart += currentBatchSize
        }

        val epochMeanLoss =
          if (epochWeightSum > 0.0) (epochLossSum / epochWeightSum).toFloat() else 0f
        val isEvalEpoch = epoch % config.evalEveryEpochs == 0 || epoch == config.epochs

        if (!isEvalEpoch) {
          val elapsedSec = (System.nanoTime() - startNs) / 1_000_000_000.0
          logger(
            "[solo-train] epoch=$epoch/${config.epochs} loss=${format6(epochMeanLoss)} " +
              "lr=${formatSci(lastLr)} elapsed=${format1(elapsedSec)}s",
          )
          continue
        }

        val snapshot = mlp.toMlpModel()
        if (useExactPolicySelection) {
          ExactSoloPolicyEvaluator.predictAllReachableValues(
            model = snapshot,
            dp = dp,
            workerCount = config.workerCount,
            executor = executor,
            stateIndices = allStateIndices,
            cachedInputs = if (fullDataset) trainInputs else null,
            out = predValuesScratch,
          )
          val rmse = computeRmseMetrics(predValuesScratch, dp.values, allStateIndices, allWeights)
          val exactPolicy =
            ExactSoloPolicyEvaluator.evaluateExactExpectedScoreInternal(
              predValues = predValuesScratch,
              dp = dp,
              workerCount = config.workerCount,
              executor = executor,
            )
          val dpGap = dp.optimalStartValue - exactPolicy

          val isBetter =
            bestModel == null ||
              exactPolicy > bestExactPolicyValue ||
              (exactPolicy == bestExactPolicyValue &&
                rmse.weightedRmsePoints < bestFullWeightedRmse)
          if (isBetter) {
            bestModel = snapshot
            bestEpoch = epoch
            bestExactPolicyValue = exactPolicy
            bestFullWeightedRmse = rmse.weightedRmsePoints
            bestFullUniformRmse = rmse.uniformRmsePoints
          }

          val elapsedSec = (System.nanoTime() - startNs) / 1_000_000_000.0
          logger(
            "[solo-train] epoch=$epoch/${config.epochs} loss=${format6(epochMeanLoss)} " +
              "wRmse=${format3(rmse.weightedRmsePoints)} uRmse=${format3(rmse.uniformRmsePoints)} " +
              "exactPolicy=${format4(exactPolicy)} dpGap=${format4(dpGap)} " +
              "lr=${formatSci(lastLr)} elapsed=${format1(elapsedSec)}s",
          )
        } else {
          val subRmse =
            evaluateSubsetRmse(
              model = snapshot,
              inputs = trainInputs,
              stateIndices = trainStateIndices,
              dpValues = dp.values,
              weights = trainWeights,
              workerCount = config.workerCount,
              executor = executor,
            )
          val isBetter = bestModel == null || subRmse.weightedRmsePoints < bestSelectionWeightedRmse
          if (isBetter) {
            bestModel = snapshot
            bestEpoch = epoch
            bestSelectionWeightedRmse = subRmse.weightedRmsePoints
          }

          val elapsedSec = (System.nanoTime() - startNs) / 1_000_000_000.0
          logger(
            "[solo-train] epoch=$epoch/${config.epochs} loss=${format6(epochMeanLoss)} " +
              "wRmse=${format3(subRmse.weightedRmsePoints)} uRmse=${format3(subRmse.uniformRmsePoints)} " +
              "lr=${formatSci(lastLr)} elapsed=${format1(elapsedSec)}s",
          )
        }
      }

      val finalModel = checkNotNull(bestModel) { "Training produced no model checkpoint" }
      val finalExactPolicyValue: Float
      val finalWeightedRmse: Float
      val finalUniformRmse: Float

      if (useExactPolicySelection) {
        finalExactPolicyValue = bestExactPolicyValue
        finalWeightedRmse = bestFullWeightedRmse
        finalUniformRmse = bestFullUniformRmse
      } else {
        ExactSoloPolicyEvaluator.predictAllReachableValues(
          model = finalModel,
          dp = dp,
          workerCount = config.workerCount,
          executor = executor,
          stateIndices = allStateIndices,
          cachedInputs = if (fullDataset) trainInputs else null,
          out = predValuesScratch,
        )
        val fullRmse = computeRmseMetrics(predValuesScratch, dp.values, allStateIndices, allWeights)
        finalWeightedRmse = fullRmse.weightedRmsePoints
        finalUniformRmse = fullRmse.uniformRmsePoints
        finalExactPolicyValue =
          ExactSoloPolicyEvaluator.evaluateExactExpectedScoreInternal(
            predValues = predValuesScratch,
            dp = dp,
            workerCount = config.workerCount,
            executor = executor,
          )
      }

      val finalDpGap = dp.optimalStartValue - finalExactPolicyValue
      val elapsedMillis = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(0L)
      logger(
        "[solo-train] done bestEpoch=$bestEpoch wRmse=${format3(finalWeightedRmse)} " +
          "uRmse=${format3(finalUniformRmse)} exactPolicy=${format4(finalExactPolicyValue)} " +
          "dpGap=${format4(finalDpGap)} elapsed=${format1(elapsedMillis / 1000.0)}s",
      )

      return SoloTrainingResult(
        model = finalModel,
        exactDpOptimalValue = dp.optimalStartValue,
        exactPolicyValue = finalExactPolicyValue,
        dpGap = finalDpGap,
        weightedRmsePoints = finalWeightedRmse,
        uniformRmsePoints = finalUniformRmse,
        bestEpoch = bestEpoch,
        elapsedMillis = elapsedMillis,
        config = config,
      )
    } finally {
      if (executor != null) {
        shutdownAndAwaitTermination(executor)
      }
    }
  }

  private fun evaluateSubsetRmse(
    model: MlpModel,
    inputs: Array<FloatArray>,
    stateIndices: IntArray,
    dpValues: FloatArray,
    weights: FloatArray,
    workerCount: Int,
    executor: ExecutorService?,
  ): RmseMetrics {
    val count = inputs.size
    val effectiveWorkers = minOf(workerCount, count)
    val workerWeightedSqErr = DoubleArray(effectiveWorkers)
    val workerWeightSum = DoubleArray(effectiveWorkers)
    val workerUniformSqErr = DoubleArray(effectiveWorkers)

    executeParallelChunks(effectiveWorkers, executor) { workerIdx ->
      val start = (workerIdx.toLong() * count / effectiveWorkers).toInt()
      val end = ((workerIdx + 1).toLong() * count / effectiveWorkers).toInt()
      val scratchA = FloatArray(model.maxLayerWidth)
      val scratchB = FloatArray(model.maxLayerWidth)
      var wSq = 0.0
      var wSum = 0.0
      var uSq = 0.0
      for (i in start until end) {
        val predPts = model.predictScalar(inputs[i], scratchA, scratchB) * SoloFeatures.VALUE_SCALE
        val targetPts = dpValues[stateIndices[i]]
        val err = predPts.toDouble() - targetPts.toDouble()
        val sq = err * err
        val w = weights[i].toDouble()
        wSq += w * sq
        wSum += w
        uSq += sq
      }
      workerWeightedSqErr[workerIdx] = wSq
      workerWeightSum[workerIdx] = wSum
      workerUniformSqErr[workerIdx] = uSq
    }

    var totalWeightedSqErr = 0.0
    var totalWeight = 0.0
    var totalUniformSqErr = 0.0
    for (w in 0 until effectiveWorkers) {
      totalWeightedSqErr += workerWeightedSqErr[w]
      totalWeight += workerWeightSum[w]
      totalUniformSqErr += workerUniformSqErr[w]
    }

    val weightedRmse =
      if (totalWeight > 0.0) sqrt(totalWeightedSqErr / totalWeight).toFloat() else 0f
    val uniformRmse = if (count > 0) sqrt(totalUniformSqErr / count.toDouble()).toFloat() else 0f
    return RmseMetrics(weightedRmsePoints = weightedRmse, uniformRmsePoints = uniformRmse)
  }

  private fun computeRmseMetrics(
    predValues: FloatArray,
    dpValues: FloatArray,
    stateIndices: IntArray,
    weights: FloatArray,
  ): RmseMetrics {
    var weightedSqErr = 0.0
    var weightSum = 0.0
    var uniformSqErr = 0.0
    for (i in stateIndices.indices) {
      val stateIdx = stateIndices[i]
      val err = predValues[stateIdx].toDouble() - dpValues[stateIdx].toDouble()
      val sq = err * err
      val w = weights[i].toDouble()
      weightedSqErr += w * sq
      weightSum += w
      uniformSqErr += sq
    }
    val weightedRmse = if (weightSum > 0.0) sqrt(weightedSqErr / weightSum).toFloat() else 0f
    val uniformRmse =
      if (stateIndices.isNotEmpty()) {
        sqrt(uniformSqErr / stateIndices.size.toDouble()).toFloat()
      } else {
        0f
      }
    return RmseMetrics(weightedRmsePoints = weightedRmse, uniformRmsePoints = uniformRmse)
  }

  private data class RmseMetrics(
    val weightedRmsePoints: Float,
    val uniformRmsePoints: Float,
  )

  private fun format1(v: Double): String = String.format(Locale.US, "%.1f", v)

  private fun format3(v: Float): String = String.format(Locale.US, "%.3f", v)

  private fun format4(v: Float): String = String.format(Locale.US, "%.4f", v)

  private fun format6(v: Float): String = String.format(Locale.US, "%.6f", v)

  private fun formatSci(v: Float): String = String.format(Locale.US, "%.2e", v)
}

/**
 * Precomputes [ExpertTurnEvaluator.predictSoloRemaining] for every non-terminal `(openMask,
 * cappedUpper)` state into a flat table of size [ExpertTurnEvaluator.SOLO_PRED_TABLE_SIZE] (`8192 *
 * 64`), indexed by `(openMask shl 6) or cappedUpper`, with exact `0f` for terminal `openMask == 0`.
 *
 * Results are bit-for-bit identical to [ExpertTurnEvaluator.predictSoloRemaining] regardless of
 * [workerCount].
 */
fun precomputeSoloPredTable(
  soloModel: MlpModel,
  workerCount: Int = SoloTrainingConfig.defaultWorkerCount(),
  executor: ExecutorService? = null,
): FloatArray {
  validateSoloModelSchema(soloModel)
  require(workerCount >= 1) { "workerCount must be >= 1, got $workerCount" }

  val table = FloatArray(ExpertTurnEvaluator.SOLO_PRED_TABLE_SIZE)
  val firstNonTerminal = YahtzeeDiceMath.UPPER_BONUS_CAP + 1
  val totalNonTerminal = ExpertTurnEvaluator.SOLO_PRED_TABLE_SIZE - firstNonTerminal
  val effectiveWorkers = minOf(workerCount, totalNonTerminal)

  executeParallelChunks(effectiveWorkers, executor) { workerIdx ->
    val startOffset = (workerIdx.toLong() * totalNonTerminal / effectiveWorkers).toInt()
    val endOffset = ((workerIdx + 1).toLong() * totalNonTerminal / effectiveWorkers).toInt()
    val featureBuf = FloatArray(SoloFeatures.DIM)
    val scratchA = FloatArray(soloModel.maxLayerWidth)
    val scratchB = FloatArray(soloModel.maxLayerWidth)
    for (offset in startOffset until endOffset) {
      val idx = firstNonTerminal + offset
      val openMask = idx ushr 6
      val cappedUpper = idx and 0x3F
      val pred =
        ExpertTurnEvaluator.predictSoloRemaining(
          soloModel = soloModel,
          openMask = openMask,
          cappedUpper = cappedUpper,
          featureBuf = featureBuf,
          scratchA = scratchA,
          scratchB = scratchB,
        )
      require(pred.isFinite()) {
        "Non-finite solo prediction at openMask=$openMask cappedUpper=$cappedUpper: $pred"
      }
      table[idx] = pred
    }
  }
  return table
}

private fun validateSoloModelSchema(model: MlpModel) {
  require(model.inputDim == SoloFeatures.DIM && model.outputDim == 1) {
    "soloModel schema must be (${SoloFeatures.DIM} -> 1), got (${model.inputDim} -> ${model.outputDim})"
  }
}

private fun collectReachableNonTerminalStates(reachable: BooleanArray): IntArray {
  val terminalStates = YahtzeeDiceMath.UPPER_BONUS_CAP + 1
  var count = 0
  for (idx in terminalStates until ExactSoloDpSolver.STATE_COUNT) {
    if (reachable[idx]) count += 1
  }
  val result = IntArray(count)
  var pos = 0
  for (idx in terminalStates until ExactSoloDpSolver.STATE_COUNT) {
    if (reachable[idx]) {
      result[pos] = idx
      pos += 1
    }
  }
  return result
}

private fun newDaemonPool(threadCount: Int, threadPrefix: String): ExecutorService =
  Executors.newFixedThreadPool(
    threadCount,
    object : ThreadFactory {
      private val nextId = AtomicInteger(1)

      override fun newThread(r: Runnable): Thread =
        Thread(r, "$threadPrefix-${nextId.getAndIncrement()}").apply { isDaemon = true }
    },
  )

private fun shutdownAndAwaitTermination(executor: ExecutorService) {
  executor.shutdownNow()
  var wasInterrupted = false
  while (!executor.isTerminated) {
    try {
      executor.awaitTermination(1L, TimeUnit.SECONDS)
    } catch (_: InterruptedException) {
      wasInterrupted = true
    }
  }
  if (wasInterrupted) {
    Thread.currentThread().interrupt()
  }
}
