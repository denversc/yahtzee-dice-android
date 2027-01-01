package com.yahtzeedice.trainer.nn

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln1p
import kotlin.math.max

/** Squared error loss `(pred - target)^2`. */
fun mseLoss(pred: Float, target: Float): Float {
  val diff = pred - target
  return diff * diff
}

/** Derivative of [mseLoss] with respect to `pred`: `2 * (pred - target)`. */
fun mseGrad(pred: Float, target: Float): Float = 2f * (pred - target)

/**
 * Huber loss with transition threshold [delta] (`delta > 0`):
 * - `0.5 * (pred - target)^2` when `|pred - target| <= delta`
 * - `delta * (|pred - target| - 0.5 * delta)` otherwise
 */
fun huberLoss(pred: Float, target: Float, delta: Float = 1.0f): Float {
  require(delta.isFinite() && delta > 0f) { "delta must be finite and positive, got $delta" }
  val absDiff = abs(pred - target)
  return if (absDiff <= delta) {
    0.5f * absDiff * absDiff
  } else {
    delta * (absDiff - 0.5f * delta)
  }
}

/** Derivative of [huberLoss] with respect to `pred`. */
fun huberGrad(pred: Float, target: Float, delta: Float = 1.0f): Float {
  require(delta.isFinite() && delta > 0f) { "delta must be finite and positive, got $delta" }
  val diff = pred - target
  return when {
    diff > delta -> delta
    diff < -delta -> -delta
    else -> diff
  }
}

/**
 * Numerically stable binary cross-entropy with raw logit input: `max(z, 0) - z * y + ln(1 +
 * exp(-|z|))`, computed in [Double] and cast to [Float].
 *
 * Guaranteed finite for every finite [logit] and [target].
 */
fun bceWithLogitsLoss(logit: Float, target: Float): Float {
  val z = logit.toDouble()
  val y = target.toDouble()
  val loss = max(z, 0.0) - z * y + ln1p(exp(-abs(z)))
  return loss.toFloat()
}

/**
 * Exact derivative of [bceWithLogitsLoss] with respect to `logit`: `sigmoid(logit) - target`,
 * computed with overflow-safe branches in [Double] and cast to [Float].
 */
fun bceWithLogitsGrad(logit: Float, target: Float): Float {
  val z = logit.toDouble()
  val sig =
    if (z >= 0.0) {
      1.0 / (1.0 + exp(-z))
    } else {
      val e = exp(z)
      e / (1.0 + e)
    }
  return (sig - target.toDouble()).toFloat()
}

/** Supported scalar regression/classification training objectives. */
sealed interface ScalarLoss {
  /**
   * Whether this loss consumes the pre-activation logit directly instead of the post-activation.
   */
  val usesRawLogit: Boolean

  fun loss(value: Float, target: Float): Float

  fun grad(value: Float, target: Float): Float

  data object Mse : ScalarLoss {
    override val usesRawLogit: Boolean = false

    override fun loss(value: Float, target: Float): Float = mseLoss(value, target)

    override fun grad(value: Float, target: Float): Float = mseGrad(value, target)
  }

  data class Huber(val delta: Float = 1.0f) : ScalarLoss {
    init {
      require(delta.isFinite() && delta > 0f) { "delta must be finite and positive, got $delta" }
    }

    override val usesRawLogit: Boolean = false

    override fun loss(value: Float, target: Float): Float = huberLoss(value, target, delta)

    override fun grad(value: Float, target: Float): Float = huberGrad(value, target, delta)
  }

  data object BceWithLogits : ScalarLoss {
    override val usesRawLogit: Boolean = true

    override fun loss(value: Float, target: Float): Float = bceWithLogitsLoss(value, target)

    override fun grad(value: Float, target: Float): Float = bceWithLogitsGrad(value, target)
  }
}

/** Summary statistics returned by minibatch training updates. */
data class MinibatchMetrics(
  val meanLoss: Float,
  val gradNorm: Float,
  val weightSum: Double,
  val sampleCount: Int,
)
