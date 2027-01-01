package com.yahtzeedice.app.bot.expert

import com.yahtzeedice.app.engine.YahtzeeRules
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.tanh

/** Supported elementwise activations for pure-Kotlin [DenseLayer] inference. */
enum class Activation(val id: Int) {
  LINEAR(0) {
    override fun apply(x: Float): Float = x
  },
  RELU(1) {
    override fun apply(x: Float): Float = if (x > 0f) x else 0f
  },
  SILU(2) {
    override fun apply(x: Float): Float =
      if (x >= 0f) {
        val e = exp(-x.toDouble())
        (x.toDouble() / (1.0 + e)).toFloat()
      } else {
        val e = exp(x.toDouble())
        (x.toDouble() * e / (1.0 + e)).toFloat()
      }
  },
  TANH(3) {
    override fun apply(x: Float): Float = tanh(x.toDouble()).toFloat()
  },
  SIGMOID(4) {
    override fun apply(x: Float): Float =
      if (x >= 0f) {
        val e = exp(-x.toDouble())
        (1.0 / (1.0 + e)).toFloat()
      } else {
        val e = exp(x.toDouble())
        (e / (1.0 + e)).toFloat()
      }
  };

  abstract fun apply(x: Float): Float

  companion object {
    fun fromId(id: Int): Activation =
      when (id) {
        LINEAR.id -> LINEAR
        RELU.id -> RELU
        SILU.id -> SILU
        TANH.id -> TANH
        SIGMOID.id -> SIGMOID
        else -> throw IllegalArgumentException("Unknown activation id: $id")
      }
  }
}

/**
 * Single dense affine layer (`output = activation(W * input + b)`) with row-major weights of shape
 * `[outDim, inDim]`.
 */
class DenseLayer(
  val inDim: Int,
  val outDim: Int,
  val weights: FloatArray,
  val biases: FloatArray,
  val activation: Activation,
) {
  val parameterCount: Int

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
      "DenseLayer parameterCount overflows Int: $totalParamsLong"
    }
    for (i in weights.indices) {
      require(weights[i].isFinite()) { "Non-finite weight at index $i: ${weights[i]}" }
    }
    for (i in biases.indices) {
      require(biases[i].isFinite()) { "Non-finite bias at index $i: ${biases[i]}" }
    }
    parameterCount = totalParamsLong.toInt()
  }

  /**
   * Computes `output[0 until outDim] = activation(W * input[0 until inDim] + b)` with zero allocs.
   *
   * Uses a deterministic 4-way unrolled dot product matching `TrainableDenseLayer.forward`
   * bit-for-bit.
   */
  fun forward(input: FloatArray, output: FloatArray) {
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

  override fun equals(other: Any?): Boolean {
    if (this === other) return true
    if (other !is DenseLayer) return false
    return inDim == other.inDim &&
      outDim == other.outDim &&
      activation == other.activation &&
      weights.contentEquals(other.weights) &&
      biases.contentEquals(other.biases)
  }

  override fun hashCode(): Int {
    var result = inDim
    result = 31 * result + outDim
    result = 31 * result + activation.hashCode()
    result = 31 * result + weights.contentHashCode()
    result = 31 * result + biases.contentHashCode()
    return result
  }
}

/** Feed-forward multi-layer perceptron supporting zero-allocation ping-pong inference. */
class MlpModel(val layers: List<DenseLayer>) {
  val inputDim: Int
  val outputDim: Int
  val maxLayerWidth: Int
  val parameterCount: Int

  private val maxOutputDim: Int

  init {
    require(layers.isNotEmpty()) { "MlpModel requires at least one DenseLayer" }
    for (i in 1 until layers.size) {
      require(layers[i - 1].outDim == layers[i].inDim) {
        "Layer $i inDim (${layers[i].inDim}) != previous layer outDim (${layers[i - 1].outDim})"
      }
    }
    inputDim = layers.first().inDim
    outputDim = layers.last().outDim
    maxLayerWidth = layers.maxOf { maxOf(it.inDim, it.outDim) }
    maxOutputDim = layers.maxOf { it.outDim }
    var totalParamsLong = 0L
    for (layer in layers) {
      totalParamsLong += layer.parameterCount.toLong()
    }
    require(totalParamsLong <= Int.MAX_VALUE) {
      "MlpModel parameterCount overflows Int: $totalParamsLong"
    }
    parameterCount = totalParamsLong.toInt()
  }

  /**
   * Runs all layers in sequence using [scratchA] and [scratchB] as ping-pong buffers and returns a
   * reference to whichever scratch buffer holds the final output (`0 until outputDim`).
   */
  fun forward(input: FloatArray, scratchA: FloatArray, scratchB: FloatArray): FloatArray {
    require(input.size >= inputDim) { "input length (${input.size}) < inputDim ($inputDim)" }
    require(scratchA.size >= maxOutputDim) {
      "scratchA length (${scratchA.size}) < maxOutputDim ($maxOutputDim)"
    }
    require(scratchB.size >= maxOutputDim) {
      "scratchB length (${scratchB.size}) < maxOutputDim ($maxOutputDim)"
    }
    require(input !== scratchA) { "input and scratchA must not alias" }
    if (layers.size > 1) {
      require(input !== scratchB) { "input and scratchB must not alias" }
      require(scratchA !== scratchB) { "scratchA and scratchB must not alias" }
    }

    var currentIn = input
    var currentOut = scratchA
    var nextOut = scratchB
    for (i in layers.indices) {
      layers[i].forward(currentIn, currentOut)
      currentIn = currentOut
      val tmp = currentOut
      currentOut = nextOut
      nextOut = tmp
    }
    return currentIn
  }

  /** Runs forward inference and returns the single scalar output (`outputDim == 1`). */
  fun predictScalar(input: FloatArray, scratchA: FloatArray, scratchB: FloatArray): Float {
    require(outputDim == 1) { "predictScalar requires outputDim == 1, got $outputDim" }
    return forward(input, scratchA, scratchB)[0]
  }

  override fun equals(other: Any?): Boolean {
    if (this === other) return true
    if (other !is MlpModel) return false
    return layers == other.layers
  }

  override fun hashCode(): Int = layers.hashCode()
}

/**
 * Permutation-invariant DeepSets multiplayer value network.
 *
 * Encodes each opponent through [oppEncoder], aggregates embeddings with both mean and elementwise
 * max pooling, concatenates `[selfFeatures, meanEmb, maxEmb, globalFeatures]`, and evaluates
 * [valueHead] to a scalar utility estimate.
 *
 * When [residualBaseGlobalIndex] `>= 0`, [valueHead] outputs a linear residual logit added to
 * [probToResidualBaseLogit]`(globalFeatures[residualBaseGlobalIndex])` before applying
 * [Activation.SIGMOID].
 */
class DeepSetsValueModel(
  val oppEncoder: MlpModel,
  val valueHead: MlpModel,
  val selfDim: Int,
  val oppDim: Int,
  val globalDim: Int,
  val residualBaseGlobalIndex: Int = -1,
) {
  val embDim: Int = oppEncoder.outputDim
  val parameterCount: Int

  init {
    require(selfDim > 0) { "selfDim must be positive, got $selfDim" }
    require(oppDim > 0) { "oppDim must be positive, got $oppDim" }
    require(globalDim > 0) { "globalDim must be positive, got $globalDim" }
    require(oppEncoder.inputDim == oppDim) {
      "oppEncoder.inputDim (${oppEncoder.inputDim}) != oppDim ($oppDim)"
    }
    val expectedHeadInLong = selfDim.toLong() + 2L * embDim.toLong() + globalDim.toLong()
    require(valueHead.inputDim.toLong() == expectedHeadInLong) {
      "valueHead.inputDim (${valueHead.inputDim}) != selfDim + 2*embDim + globalDim ($expectedHeadInLong)"
    }
    require(valueHead.outputDim == 1) {
      "valueHead.outputDim must be 1, got ${valueHead.outputDim}"
    }
    require(residualBaseGlobalIndex == -1 || residualBaseGlobalIndex in 0 until globalDim) {
      "residualBaseGlobalIndex must be -1 or in 0 until globalDim ($globalDim), got $residualBaseGlobalIndex"
    }
    if (residualBaseGlobalIndex >= 0) {
      val finalAct = valueHead.layers.last().activation
      require(finalAct == Activation.LINEAR) {
        "Residual DeepSetsValueModel requires LINEAR valueHead final activation, got $finalAct"
      }
    }
    val totalParamsLong = oppEncoder.parameterCount.toLong() + valueHead.parameterCount.toLong()
    require(totalParamsLong <= Int.MAX_VALUE) {
      "DeepSetsValueModel parameterCount overflows Int: $totalParamsLong"
    }
    parameterCount = totalParamsLong.toInt()
  }

  /**
   * Evaluates scalar utility over `oppCount in 1..5` opponents with mean + max pooling and zero
   * heap allocations.
   */
  fun predictUtility(
    selfFeatures: FloatArray,
    oppFeatures: Array<FloatArray>,
    oppCount: Int,
    globalFeatures: FloatArray,
    scratch: DeepSetsScratch,
  ): Float {
    require(oppCount in 1 until YahtzeeRules.MAX_PLAYERS) {
      "oppCount must be in 1..${YahtzeeRules.MAX_PLAYERS - 1}, got $oppCount"
    }
    require(oppFeatures.size >= oppCount) {
      "oppFeatures.size (${oppFeatures.size}) < oppCount ($oppCount)"
    }
    require(selfFeatures.size >= selfDim) {
      "selfFeatures.size (${selfFeatures.size}) < selfDim ($selfDim)"
    }
    require(globalFeatures.size >= globalDim) {
      "globalFeatures.size (${globalFeatures.size}) < globalDim ($globalDim)"
    }
    require(scratch.meanEmb.size >= embDim && scratch.maxEmb.size >= embDim) {
      "DeepSetsScratch embedding buffers too small for embDim=$embDim"
    }
    require(scratch.headInput.size >= valueHead.inputDim) {
      "DeepSetsScratch headInput buffer too small for valueHead.inputDim=${valueHead.inputDim}"
    }

    val meanEmb = scratch.meanEmb
    val maxEmb = scratch.maxEmb

    val firstEmb = oppEncoder.forward(oppFeatures[0], scratch.oppScratchA, scratch.oppScratchB)
    for (j in 0 until embDim) {
      val v = firstEmb[j]
      meanEmb[j] = v
      maxEmb[j] = v
    }

    for (k in 1 until oppCount) {
      val emb = oppEncoder.forward(oppFeatures[k], scratch.oppScratchA, scratch.oppScratchB)
      for (j in 0 until embDim) {
        val v = emb[j]
        meanEmb[j] += v
        if (v > maxEmb[j]) {
          maxEmb[j] = v
        }
      }
    }

    if (oppCount > 1) {
      val invCount = 1f / oppCount.toFloat()
      for (j in 0 until embDim) {
        meanEmb[j] *= invCount
      }
    }

    val headInput = scratch.headInput
    selfFeatures.copyInto(headInput, destinationOffset = 0, startIndex = 0, endIndex = selfDim)
    meanEmb.copyInto(headInput, destinationOffset = selfDim, startIndex = 0, endIndex = embDim)
    maxEmb.copyInto(
      headInput,
      destinationOffset = selfDim + embDim,
      startIndex = 0,
      endIndex = embDim,
    )
    globalFeatures.copyInto(
      headInput,
      destinationOffset = selfDim + 2 * embDim,
      startIndex = 0,
      endIndex = globalDim,
    )

    val headOut = valueHead.predictScalar(headInput, scratch.headScratchA, scratch.headScratchB)
    return if (residualBaseGlobalIndex >= 0) {
      val baseLogit = probToResidualBaseLogit(globalFeatures[residualBaseGlobalIndex])
      Activation.SIGMOID.apply(baseLogit + headOut)
    } else {
      headOut
    }
  }

  override fun equals(other: Any?): Boolean {
    if (this === other) return true
    if (other !is DeepSetsValueModel) return false
    return selfDim == other.selfDim &&
      oppDim == other.oppDim &&
      globalDim == other.globalDim &&
      residualBaseGlobalIndex == other.residualBaseGlobalIndex &&
      oppEncoder == other.oppEncoder &&
      valueHead == other.valueHead
  }

  override fun hashCode(): Int {
    var result = oppEncoder.hashCode()
    result = 31 * result + valueHead.hashCode()
    result = 31 * result + selfDim
    result = 31 * result + oppDim
    result = 31 * result + globalDim
    result = 31 * result + residualBaseGlobalIndex
    return result
  }

  companion object {
    const val RESIDUAL_PROB_EPS: Float = 1e-4f

    /**
     * Converts a base probability in `[0, 1]` to a strictly finite residual base logit in
     * `[-9.21024f, +9.21024f]` by clamping to `[RESIDUAL_PROB_EPS, 1.0f - RESIDUAL_PROB_EPS]`.
     */
    fun probToResidualBaseLogit(prob: Float): Float {
      require(prob.isFinite()) { "Residual base probability must be finite, got $prob" }
      val p = prob.coerceIn(RESIDUAL_PROB_EPS, 1.0f - RESIDUAL_PROB_EPS).toDouble()
      return ln(p / (1.0 - p)).toFloat()
    }
  }
}

/** Reusable scratch buffers for zero-allocation [DeepSetsValueModel.predictUtility] calls. */
class DeepSetsScratch(model: DeepSetsValueModel) {
  internal val oppScratchA: FloatArray = FloatArray(model.oppEncoder.maxLayerWidth)
  internal val oppScratchB: FloatArray = FloatArray(model.oppEncoder.maxLayerWidth)
  internal val meanEmb: FloatArray = FloatArray(model.embDim)
  internal val maxEmb: FloatArray = FloatArray(model.embDim)
  internal val headInput: FloatArray = FloatArray(model.valueHead.inputDim)
  internal val headScratchA: FloatArray = FloatArray(model.valueHead.maxLayerWidth)
  internal val headScratchB: FloatArray = FloatArray(model.valueHead.maxLayerWidth)
}
