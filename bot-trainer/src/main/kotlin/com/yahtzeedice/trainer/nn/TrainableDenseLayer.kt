package com.yahtzeedice.trainer.nn

import com.yahtzeedice.app.bot.expert.Activation
import com.yahtzeedice.app.bot.expert.DenseLayer
import kotlin.math.exp
import kotlin.math.sqrt

/**
 * Exact elementwise derivative `d(activation(preAct)) / d(preAct)`.
 *
 * Numerically stable across the entire finite [Float] domain (no `NaN`/`Infinity` at extreme
 * negative or positive inputs).
 */
fun activationDerivative(activation: Activation, preAct: Float, postAct: Float): Float =
  when (activation) {
    Activation.LINEAR -> 1f
    Activation.RELU -> if (preAct > 0f) 1f else 0f
    Activation.SILU -> {
      val x = preAct.toDouble()
      val deriv =
        if (x >= 0.0) {
          val e = exp(-x)
          val inv = 1.0 / (1.0 + e)
          val oneMinusSig = e * inv
          inv * (1.0 + x * oneMinusSig)
        } else {
          val e = exp(x)
          val inv = 1.0 / (1.0 + e)
          val sig = e * inv
          sig * (1.0 + x * inv)
        }
      if (deriv == 0.0) 0f else deriv.toFloat()
    }
    Activation.TANH -> 1f - postAct * postAct
    Activation.SIGMOID -> postAct * (1f - postAct)
  }

/**
 * Trainable dense affine layer (`output = activation(W * input + b)`) with row-major weights of
 * shape `[outDim, inDim]` and embedded AdamW first/second moment buffers.
 */
class TrainableDenseLayer(
  val inDim: Int,
  val outDim: Int,
  val activation: Activation,
  val weights: FloatArray,
  val biases: FloatArray,
) {
  val parameterCount: Int

  /** AdamW first moment buffer for [weights]. */
  val mW: FloatArray

  /** AdamW second moment buffer for [weights]. */
  val vW: FloatArray

  /** AdamW first moment buffer for [biases]. */
  val mB: FloatArray

  /** AdamW second moment buffer for [biases]. */
  val vB: FloatArray

  init {
    require(inDim > 0) { "inDim must be positive, got $inDim" }
    require(outDim > 0) { "outDim must be positive, got $outDim" }
    val expectedWeights = outDim.toLong() * inDim.toLong()
    require(weights.size.toLong() == expectedWeights) {
      "Expected $expectedWeights weights ($outDim x $inDim), got ${weights.size}"
    }
    require(biases.size == outDim) { "Expected $outDim biases, got ${biases.size}" }
    val totalParamsLong = expectedWeights + outDim.toLong()
    require(totalParamsLong <= Int.MAX_VALUE) {
      "TrainableDenseLayer parameterCount overflows Int: $totalParamsLong"
    }
    for (i in weights.indices) {
      require(weights[i].isFinite()) { "Non-finite weight at index $i: ${weights[i]}" }
    }
    for (i in biases.indices) {
      require(biases[i].isFinite()) { "Non-finite bias at index $i: ${biases[i]}" }
    }
    parameterCount = totalParamsLong.toInt()
    mW = FloatArray(weights.size)
    vW = FloatArray(weights.size)
    mB = FloatArray(biases.size)
    vB = FloatArray(biases.size)
  }

  /** Zeroes all AdamW moment accumulators for this layer. */
  fun resetOptimizerState() {
    mW.fill(0f)
    vW.fill(0f)
    mB.fill(0f)
    vB.fill(0f)
  }

  /**
   * Forward pass recording both pre-activation ([preActOut]) and post-activation ([postActOut])
   * vectors with zero allocations.
   *
   * Uses the exact same 4-way unrolled float accumulation order as [DenseLayer.forward] for
   * bit-identical parity.
   */
  fun forward(input: FloatArray, preActOut: FloatArray, postActOut: FloatArray) {
    require(input !== preActOut) { "input and preActOut must not alias" }
    require(input !== postActOut) { "input and postActOut must not alias" }
    require(preActOut !== postActOut) { "preActOut and postActOut must not alias" }
    require(input.size >= inDim) { "input length (${input.size}) < inDim ($inDim)" }
    require(preActOut.size >= outDim) { "preActOut length (${preActOut.size}) < outDim ($outDim)" }
    require(postActOut.size >= outDim) {
      "postActOut length (${postActOut.size}) < outDim ($outDim)"
    }
    val weights = this.weights
    val biases = this.biases
    val inDim = this.inDim
    val outDim = this.outDim
    val inDim4 = inDim and 3.inv()
    var rowOffset = 0
    for (o in 0 until outDim) {
      var acc0 = 0f
      var acc1 = 0f
      var acc2 = 0f
      var acc3 = 0f
      var i = 0
      while (i < inDim4) {
        val base = rowOffset + i
        acc0 += weights[base] * input[i]
        acc1 += weights[base + 1] * input[i + 1]
        acc2 += weights[base + 2] * input[i + 2]
        acc3 += weights[base + 3] * input[i + 3]
        i += 4
      }
      while (i < inDim) {
        acc0 += weights[rowOffset + i] * input[i]
        i += 1
      }
      val acc = biases[o] + ((acc0 + acc1) + (acc2 + acc3))
      preActOut[o] = acc
      postActOut[o] = activation.apply(acc)
      rowOffset += inDim
    }
  }

  /**
   * Inference-only forward pass matching [DenseLayer.forward] bit-for-bit without storing
   * pre-activations.
   */
  fun forwardInference(input: FloatArray, output: FloatArray) {
    require(input !== output) { "input and output buffers must not alias" }
    require(input.size >= inDim) { "input length (${input.size}) < inDim ($inDim)" }
    require(output.size >= outDim) { "output length (${output.size}) < outDim ($outDim)" }
    val weights = this.weights
    val biases = this.biases
    val inDim = this.inDim
    val outDim = this.outDim
    val inDim4 = inDim and 3.inv()
    var rowOffset = 0
    for (o in 0 until outDim) {
      var acc0 = 0f
      var acc1 = 0f
      var acc2 = 0f
      var acc3 = 0f
      var i = 0
      while (i < inDim4) {
        val base = rowOffset + i
        acc0 += weights[base] * input[i]
        acc1 += weights[base + 1] * input[i + 1]
        acc2 += weights[base + 2] * input[i + 2]
        acc3 += weights[base + 3] * input[i + 3]
        i += 4
      }
      while (i < inDim) {
        acc0 += weights[rowOffset + i] * input[i]
        i += 1
      }
      val acc = biases[o] + ((acc0 + acc1) + (acc2 + acc3))
      output[o] = activation.apply(acc)
      rowOffset += inDim
    }
  }

  /**
   * Backpropagates [gradOutput] through this layer, accumulating parameter gradients into
   * [gradWAccum] and [gradBAccum] and optionally writing input gradients into [gradInputOut].
   *
   * When [skipOutputActivationDeriv] is `true`, [gradOutput] is treated directly as `dL /
   * d(preAct)` (for numerically exact fused losses such as BCE-with-logits into a `SIGMOID` final
   * layer).
   */
  fun accumulateBackward(
    input: FloatArray,
    preAct: FloatArray,
    postAct: FloatArray,
    gradOutput: FloatArray,
    gradInputOut: FloatArray?,
    gradWAccum: FloatArray,
    gradBAccum: FloatArray,
    skipOutputActivationDeriv: Boolean = false,
  ) {
    require(input.size >= inDim) { "input length (${input.size}) < inDim ($inDim)" }
    require(preAct.size >= outDim) { "preAct length (${preAct.size}) < outDim ($outDim)" }
    require(postAct.size >= outDim) { "postAct length (${postAct.size}) < outDim ($outDim)" }
    require(gradOutput.size >= outDim) {
      "gradOutput length (${gradOutput.size}) < outDim ($outDim)"
    }
    require(gradWAccum.size >= weights.size) {
      "gradWAccum length (${gradWAccum.size}) < weights.size (${weights.size})"
    }
    require(gradBAccum.size >= outDim) {
      "gradBAccum length (${gradBAccum.size}) < outDim ($outDim)"
    }
    if (gradInputOut != null) {
      require(gradInputOut.size >= inDim) {
        "gradInputOut length (${gradInputOut.size}) < inDim ($inDim)"
      }
      require(gradInputOut !== gradOutput) { "gradInputOut and gradOutput must not alias" }
      require(gradInputOut !== input) { "gradInputOut and input must not alias" }
      require(gradInputOut !== preAct) { "gradInputOut and preAct must not alias" }
      require(gradInputOut !== postAct) { "gradInputOut and postAct must not alias" }
      gradInputOut.fill(0f, 0, inDim)
    }

    val weights = this.weights
    val inDim = this.inDim
    val outDim = this.outDim
    val inDim4 = inDim and 3.inv()
    var rowOffset = 0
    for (o in 0 until outDim) {
      val delta =
        if (skipOutputActivationDeriv) {
          gradOutput[o]
        } else {
          gradOutput[o] * activationDerivative(activation, preAct[o], postAct[o])
        }
      gradBAccum[o] += delta
      if (delta != 0f) {
        if (gradInputOut != null) {
          var i = 0
          while (i < inDim4) {
            val base = rowOffset + i
            gradWAccum[base] += delta * input[i]
            gradWAccum[base + 1] += delta * input[i + 1]
            gradWAccum[base + 2] += delta * input[i + 2]
            gradWAccum[base + 3] += delta * input[i + 3]
            gradInputOut[i] += weights[base] * delta
            gradInputOut[i + 1] += weights[base + 1] * delta
            gradInputOut[i + 2] += weights[base + 2] * delta
            gradInputOut[i + 3] += weights[base + 3] * delta
            i += 4
          }
          while (i < inDim) {
            val idx = rowOffset + i
            gradWAccum[idx] += delta * input[i]
            gradInputOut[i] += weights[idx] * delta
            i += 1
          }
        } else {
          var i = 0
          while (i < inDim4) {
            val base = rowOffset + i
            gradWAccum[base] += delta * input[i]
            gradWAccum[base + 1] += delta * input[i + 1]
            gradWAccum[base + 2] += delta * input[i + 2]
            gradWAccum[base + 3] += delta * input[i + 3]
            i += 4
          }
          while (i < inDim) {
            gradWAccum[rowOffset + i] += delta * input[i]
            i += 1
          }
        }
      }
      rowOffset += inDim
    }
  }

  /** Exports an immutable-intent [DenseLayer] snapshot with defensive copies of all arrays. */
  fun toDenseLayer(): DenseLayer =
    DenseLayer(
      inDim = inDim,
      outDim = outDim,
      weights = weights.copyOf(),
      biases = biases.copyOf(),
      activation = activation,
    )

  companion object {
    /**
     * Initializes a new [TrainableDenseLayer] with He/Kaiming scaling for `RELU`/`SILU`,
     * Xavier/Glorot scaling for `LINEAR`/`TANH`/`SIGMOID`, and zero biases.
     */
    fun init(
      inDim: Int,
      outDim: Int,
      activation: Activation,
      rng: DeterministicRng,
    ): TrainableDenseLayer {
      require(inDim > 0) { "inDim must be positive, got $inDim" }
      require(outDim > 0) { "outDim must be positive, got $outDim" }
      val weightCountLong = outDim.toLong() * inDim.toLong()
      require(weightCountLong + outDim.toLong() <= Int.MAX_VALUE) {
        "TrainableDenseLayer parameterCount overflows Int: ${weightCountLong + outDim.toLong()}"
      }
      val std =
        when (activation) {
          Activation.RELU,
          Activation.SILU -> sqrt(2.0 / inDim.toDouble())
          Activation.LINEAR,
          Activation.TANH,
          Activation.SIGMOID -> sqrt(2.0 / (inDim + outDim).toDouble())
        }
      val weights = FloatArray(weightCountLong.toInt()) { (rng.nextGaussian() * std).toFloat() }
      val biases = FloatArray(outDim)
      return TrainableDenseLayer(
        inDim = inDim,
        outDim = outDim,
        activation = activation,
        weights = weights,
        biases = biases,
      )
    }

    /** Creates a [TrainableDenseLayer] with defensive copies of [layer]'s weights and biases. */
    fun fromDenseLayer(layer: DenseLayer): TrainableDenseLayer =
      TrainableDenseLayer(
        inDim = layer.inDim,
        outDim = layer.outDim,
        activation = layer.activation,
        weights = layer.weights.copyOf(),
        biases = layer.biases.copyOf(),
      )
  }
}
