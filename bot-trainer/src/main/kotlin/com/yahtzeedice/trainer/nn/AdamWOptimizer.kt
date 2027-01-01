package com.yahtzeedice.trainer.nn

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Decoupled AdamW optimizer (Loshchilov & Hutter, 2019) with global L2 gradient norm clipping.
 *
 * Weight decay is applied strictly to layer weights and NEVER to biases. Moment and parameter
 * update arithmetic runs in [Double] precision before writing back to [Float] storage to avoid
 * cancellation on small learning rates and variance terms.
 */
class AdamWOptimizer(
  val beta1: Float = 0.9f,
  val beta2: Float = 0.999f,
  val eps: Float = 1e-8f,
  val weightDecay: Float = 0.0f,
  val maxGradNorm: Float = 1.0f,
) {
  /** Number of optimizer steps applied so far (used for exact bias correction). */
  var stepCount: Long = 0L
    private set

  init {
    require(beta1.isFinite() && beta1 >= 0f && beta1 < 1f) {
      "beta1 must be in [0, 1), got $beta1"
    }
    require(beta2.isFinite() && beta2 >= 0f && beta2 < 1f) {
      "beta2 must be in [0, 1), got $beta2"
    }
    require(eps.isFinite() && eps > 0f) { "eps must be finite and positive, got $eps" }
    require(weightDecay.isFinite() && weightDecay >= 0f) {
      "weightDecay must be finite and non-negative, got $weightDecay"
    }
    require(maxGradNorm.isFinite() && maxGradNorm >= 0f) {
      "maxGradNorm must be finite and non-negative, got $maxGradNorm"
    }
  }

  /** Resets [stepCount] back to zero (caller should also reset layer moments if restarting). */
  fun reset() {
    stepCount = 0L
  }

  /**
   * Scales accumulated gradients by [gradScale], clips global L2 norm across all parameters in
   * [layers] to [maxGradNorm] (when `maxGradNorm > 0`), and applies an in-place decoupled AdamW
   * update.
   *
   * @return the pre-clip global L2 norm of the scaled gradients.
   */
  fun step(
    layers: List<TrainableDenseLayer>,
    gradW: Array<FloatArray>,
    gradB: Array<FloatArray>,
    learningRate: Float,
    gradScale: Double = 1.0,
  ): Float {
    require(layers.isNotEmpty()) { "layers must not be empty" }
    require(gradW.size == layers.size) {
      "gradW size (${gradW.size}) != layers size (${layers.size})"
    }
    require(gradB.size == layers.size) {
      "gradB size (${gradB.size}) != layers size (${layers.size})"
    }
    require(learningRate.isFinite() && learningRate >= 0f) {
      "learningRate must be finite and non-negative, got $learningRate"
    }
    require(gradScale.isFinite() && gradScale >= 0.0) {
      "gradScale must be finite and non-negative, got $gradScale"
    }

    val scaleD = gradScale
    var sumSq = 0.0
    for (l in layers.indices) {
      val layer = layers[l]
      val gw = gradW[l]
      val gb = gradB[l]
      require(gw.size == layer.weights.size) {
        "gradW[$l] size (${gw.size}) != weights size (${layer.weights.size})"
      }
      require(gb.size == layer.biases.size) {
        "gradB[$l] size (${gb.size}) != biases size (${layer.biases.size})"
      }
      for (i in gw.indices) {
        val g = gw[i].toDouble() * scaleD
        require(g.isFinite()) { "Non-finite weight gradient at layer $l index $i: ${gw[i]}" }
        sumSq += g * g
      }
      for (i in gb.indices) {
        val g = gb[i].toDouble() * scaleD
        require(g.isFinite()) { "Non-finite bias gradient at layer $l index $i: ${gb[i]}" }
        sumSq += g * g
      }
    }

    val globalGradNorm = sqrt(sumSq)
    val clipCoeff =
      if (maxGradNorm > 0f && globalGradNorm > maxGradNorm.toDouble()) {
        maxGradNorm.toDouble() / globalGradNorm
      } else {
        1.0
      }
    val effectiveScale = scaleD * clipCoeff

    stepCount += 1L
    val b1 = beta1.toDouble()
    val b2 = beta2.toDouble()
    val oneMinusB1 = 1.0 - b1
    val oneMinusB2 = 1.0 - b2
    val biasCorrection1 = 1.0 - b1.pow(stepCount.toDouble())
    val biasCorrection2 = 1.0 - b2.pow(stepCount.toDouble())
    val lrD = learningRate.toDouble()
    val epsD = eps.toDouble()
    val weightDecayFactor = 1.0 - lrD * weightDecay.toDouble()

    for (l in layers.indices) {
      val layer = layers[l]
      val w = layer.weights
      val mW = layer.mW
      val vW = layer.vW
      val gw = gradW[l]
      for (i in w.indices) {
        val g = gw[i].toDouble() * effectiveScale
        val m = b1 * mW[i].toDouble() + oneMinusB1 * g
        val v = b2 * vW[i].toDouble() + oneMinusB2 * g * g
        mW[i] = m.toFloat()
        vW[i] = v.toFloat()
        val mHat = m / biasCorrection1
        val vHat = v / biasCorrection2
        val updated = w[i].toDouble() * weightDecayFactor - lrD * (mHat / (sqrt(vHat) + epsD))
        w[i] = updated.toFloat()
      }

      val b = layer.biases
      val mB = layer.mB
      val vB = layer.vB
      val gb = gradB[l]
      for (i in b.indices) {
        val g = gb[i].toDouble() * effectiveScale
        val m = b1 * mB[i].toDouble() + oneMinusB1 * g
        val v = b2 * vB[i].toDouble() + oneMinusB2 * g * g
        mB[i] = m.toFloat()
        vB[i] = v.toFloat()
        val mHat = m / biasCorrection1
        val vHat = v / biasCorrection2
        val updated = b[i].toDouble() - lrD * (mHat / (sqrt(vHat) + epsD))
        b[i] = updated.toFloat()
      }
    }

    return globalGradNorm.toFloat()
  }

  /** Convenience overload accepting a [Float] [gradScale]. */
  fun step(
    layers: List<TrainableDenseLayer>,
    gradW: Array<FloatArray>,
    gradB: Array<FloatArray>,
    learningRate: Float,
    gradScale: Float,
  ): Float =
    step(
      layers = layers,
      gradW = gradW,
      gradB = gradB,
      learningRate = learningRate,
      gradScale = gradScale.toDouble(),
    )
}

/**
 * Computes a cosine-annealing learning rate schedule with optional linear warmup.
 *
 * For 0-indexed `step`:
 * - When `warmupSteps > 0 && step < warmupSteps`, linearly ramps `maxLr * (step + 1) /
 *   warmupSteps`.
 * - For `step >= warmupSteps`, decays smoothly along `0.5 * (1 + cos(pi * progress))` from [maxLr]
 *   to [minLr] over `totalSteps - warmupSteps` steps, clamped at [minLr] once `step >= totalSteps`.
 */
fun cosineLearningRate(
  step: Int,
  totalSteps: Int,
  maxLr: Float,
  minLr: Float,
  warmupSteps: Int = 0,
): Float {
  require(step >= 0) { "step must be non-negative, got $step" }
  require(totalSteps > 0) { "totalSteps must be positive, got $totalSteps" }
  require(warmupSteps >= 0) { "warmupSteps must be non-negative, got $warmupSteps" }
  require(maxLr.isFinite() && maxLr >= 0f) { "maxLr must be finite and non-negative, got $maxLr" }
  require(minLr.isFinite() && minLr >= 0f && minLr <= maxLr) {
    "minLr must be finite and in [0, maxLr ($maxLr)], got $minLr"
  }

  if (warmupSteps > 0 && step < warmupSteps) {
    val ramp = (step + 1).toDouble() / warmupSteps.toDouble()
    return (maxLr.toDouble() * ramp).toFloat()
  }
  if (step >= totalSteps) {
    return minLr
  }
  val decaySteps = (totalSteps - warmupSteps).coerceAtLeast(1)
  val progress = ((step - warmupSteps).toDouble() / decaySteps.toDouble()).coerceIn(0.0, 1.0)
  val cosine = 0.5 * (1.0 + cos(PI * progress))
  return (minLr.toDouble() + (maxLr.toDouble() - minLr.toDouble()) * cosine).toFloat()
}
