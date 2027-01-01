package com.yahtzeedice.trainer.nn

import com.yahtzeedice.app.bot.expert.Activation
import com.yahtzeedice.app.bot.expert.DeepSetsValueModel
import com.yahtzeedice.app.engine.YahtzeeRules
import java.util.concurrent.ExecutorService

/** Single multiplayer training example for [TrainableDeepSets]. */
class DeepSetsSample(
  val selfFeatures: FloatArray,
  val oppFeatures: Array<FloatArray>,
  val oppCount: Int,
  val globalFeatures: FloatArray,
  val target: Float,
  val weight: Float = 1.0f,
) {
  init {
    require(oppCount in 1 until YahtzeeRules.MAX_PLAYERS) {
      "oppCount must be in 1..${YahtzeeRules.MAX_PLAYERS - 1}, got $oppCount"
    }
    require(oppFeatures.size >= oppCount) {
      "oppFeatures size (${oppFeatures.size}) < oppCount ($oppCount)"
    }
    require(target.isFinite()) { "Non-finite target: $target" }
    require(weight.isFinite() && weight >= 0f) {
      "weight must be finite and non-negative, got $weight"
    }
  }
}

/**
 * Reusable per-worker activation and gradient accumulator buffers for zero-allocation
 * [TrainableDeepSets] minibatch training across variable opponent counts (`1..5`).
 */
class DeepSetsGradBuffer(model: TrainableDeepSets) {
  val maxOpponents: Int = YahtzeeRules.MAX_PLAYERS - 1

  val oppGradW: Array<FloatArray> =
    Array(model.oppEncoder.layers.size) { FloatArray(model.oppEncoder.layers[it].weights.size) }
  val oppGradB: Array<FloatArray> =
    Array(model.oppEncoder.layers.size) { FloatArray(model.oppEncoder.layers[it].biases.size) }
  val headBuffer: MlpGradBuffer = MlpGradBuffer(model.valueHead)

  /** Combined gradient arrays ordered `[oppEncoder.layers..., valueHead.layers...]` for AdamW. */
  val allGradW: Array<FloatArray> = oppGradW + headBuffer.gradW
  val allGradB: Array<FloatArray> = oppGradB + headBuffer.gradB

  internal val oppPreActs: Array<Array<FloatArray>> =
    Array(maxOpponents) {
      Array(model.oppEncoder.layers.size) { FloatArray(model.oppEncoder.layers[it].outDim) }
    }
  internal val oppPostActs: Array<Array<FloatArray>> =
    Array(maxOpponents) {
      Array(model.oppEncoder.layers.size) { FloatArray(model.oppEncoder.layers[it].outDim) }
    }
  internal val meanEmb: FloatArray = FloatArray(model.embDim)
  internal val maxEmb: FloatArray = FloatArray(model.embDim)
  internal val maxArgIdx: IntArray = IntArray(model.embDim)
  internal val headInput: FloatArray = FloatArray(model.valueHead.inputDim)
  internal val gradHeadInput: FloatArray = FloatArray(model.valueHead.inputDim)
  internal val gradEmb: FloatArray = FloatArray(model.embDim)
  internal val oppGradA: FloatArray = FloatArray(model.oppEncoder.maxLayerWidth)
  internal val oppGradBVec: FloatArray = FloatArray(model.oppEncoder.maxLayerWidth)

  var lossSum: Double = 0.0
  var weightSum: Double = 0.0

  /**
   * Final scalar logit produced by the most recent [TrainableDeepSets.forward] call.
   *
   * For residual models (`residualBaseGlobalIndex >= 0`), holds `baseLogit + rawResidual`; for
   * standard models, holds the pre-activation scalar of `valueHead.layers.last()`.
   */
  var lastLogit: Float = 0f

  /** Zeroes all accumulated parameter gradients and scalar loss/weight sums. */
  fun zeroGradients() {
    for (l in oppGradW.indices) {
      oppGradW[l].fill(0f)
      oppGradB[l].fill(0f)
    }
    headBuffer.zeroGradients()
    lossSum = 0.0
    weightSum = 0.0
    lastLogit = 0f
  }

  /** Accumulates gradients and loss/weight sums from [other] into this buffer. */
  fun addFrom(other: DeepSetsGradBuffer) {
    require(other !== this) { "Cannot add DeepSetsGradBuffer to itself" }
    require(oppGradW.size == other.oppGradW.size) {
      "oppGradW layer count mismatch (${oppGradW.size} vs ${other.oppGradW.size})"
    }
    for (l in oppGradW.indices) {
      val dstW = oppGradW[l]
      val srcW = other.oppGradW[l]
      require(dstW.size == srcW.size) {
        "oppGradW[$l] size mismatch (${dstW.size} vs ${srcW.size})"
      }
      for (i in dstW.indices) {
        dstW[i] += srcW[i]
      }
      val dstB = oppGradB[l]
      val srcB = other.oppGradB[l]
      require(dstB.size == srcB.size) {
        "oppGradB[$l] size mismatch (${dstB.size} vs ${srcB.size})"
      }
      for (i in dstB.indices) {
        dstB[i] += srcB[i]
      }
    }
    headBuffer.addFrom(other.headBuffer)
    lossSum += other.lossSum
    weightSum += other.weightSum
  }

  internal fun matches(model: TrainableDeepSets): Boolean {
    if (!headBuffer.matches(model.valueHead)) return false
    val oppLayers = model.oppEncoder.layers
    if (oppGradW.size != oppLayers.size || oppGradB.size != oppLayers.size) return false
    if (
      meanEmb.size < model.embDim || maxEmb.size < model.embDim || maxArgIdx.size < model.embDim
    ) {
      return false
    }
    if (
      headInput.size < model.valueHead.inputDim || gradHeadInput.size < model.valueHead.inputDim
    ) {
      return false
    }
    if (gradEmb.size < model.embDim) return false
    if (
      oppGradA.size < model.oppEncoder.maxLayerWidth ||
        oppGradBVec.size < model.oppEncoder.maxLayerWidth
    ) {
      return false
    }
    if (oppPreActs.size < maxOpponents || oppPostActs.size < maxOpponents) return false
    for (l in oppLayers.indices) {
      if (oppGradW[l].size != oppLayers[l].weights.size) return false
      if (oppGradB[l].size != oppLayers[l].biases.size) return false
    }
    for (k in 0 until maxOpponents) {
      if (oppPreActs[k].size != oppLayers.size || oppPostActs[k].size != oppLayers.size)
        return false
      for (l in oppLayers.indices) {
        if (oppPreActs[k][l].size < oppLayers[l].outDim) return false
        if (oppPostActs[k][l].size < oppLayers[l].outDim) return false
      }
    }
    return true
  }
}

/**
 * Trainable permutation-invariant DeepSets multiplayer value network with exact backprop through
 * mean + max opponent pooling, deterministic parallel minibatch training, and bit-exact export to
 * [DeepSetsValueModel].
 *
 * When [residualBaseGlobalIndex] `>= 0`, [valueHead] must end with [Activation.LINEAR] and outputs
 * a residual logit added to
 * [DeepSetsValueModel.probToResidualBaseLogit]`(globalFeatures[residualBaseGlobalIndex])` before
 * applying [Activation.SIGMOID].
 */
class TrainableDeepSets(
  val oppEncoder: TrainableMlp,
  val valueHead: TrainableMlp,
  val selfDim: Int,
  val oppDim: Int,
  val globalDim: Int,
  val residualBaseGlobalIndex: Int = -1,
) {
  val embDim: Int = oppEncoder.outputDim
  val parameterCount: Int

  /** All trainable layers ordered `[oppEncoder.layers..., valueHead.layers...]` for joint AdamW. */
  val allLayers: List<TrainableDenseLayer> = oppEncoder.layers + valueHead.layers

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
    val outputAct = valueHead.layers.last().activation
    if (residualBaseGlobalIndex >= 0) {
      require(outputAct == Activation.LINEAR) {
        "Residual TrainableDeepSets requires LINEAR valueHead final activation, got $outputAct"
      }
    } else {
      require(outputAct == Activation.SIGMOID || outputAct == Activation.LINEAR) {
        "valueHead final activation must be SIGMOID or LINEAR, got $outputAct"
      }
    }
    val totalParamsLong = oppEncoder.parameterCount.toLong() + valueHead.parameterCount.toLong()
    require(totalParamsLong <= Int.MAX_VALUE) {
      "TrainableDeepSets parameterCount overflows Int: $totalParamsLong"
    }
    parameterCount = totalParamsLong.toInt()
  }

  /** Zeroes AdamW moments across both [oppEncoder] and [valueHead]. */
  fun resetOptimizerState() {
    oppEncoder.resetOptimizerState()
    valueHead.resetOptimizerState()
  }

  /**
   * Runs forward pass storing per-opponent [oppEncoder] activations,
   * [DeepSetsGradBuffer.maxArgIdx], concatenated [DeepSetsGradBuffer.headInput], and [valueHead]
   * activations with zero allocations.
   *
   * Matches [DeepSetsValueModel.predictUtility] arithmetic bit-for-bit across `oppCount in 1..5`.
   */
  fun forward(
    selfFeatures: FloatArray,
    oppFeatures: Array<FloatArray>,
    oppCount: Int,
    globalFeatures: FloatArray,
    buffer: DeepSetsGradBuffer,
  ): Float {
    validateForwardInputs(selfFeatures, oppFeatures, oppCount, globalFeatures, buffer)
    return forwardValidated(selfFeatures, oppFeatures, oppCount, globalFeatures, buffer)
  }

  private fun validateForwardInputs(
    selfFeatures: FloatArray,
    oppFeatures: Array<FloatArray>,
    oppCount: Int,
    globalFeatures: FloatArray,
    buffer: DeepSetsGradBuffer,
  ) {
    require(buffer.matches(this)) {
      "DeepSetsGradBuffer dimensions do not match this TrainableDeepSets"
    }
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
    for (k in 0 until oppCount) {
      require(oppFeatures[k].size >= oppDim) {
        "oppFeatures[$k].size (${oppFeatures[k].size}) < oppDim ($oppDim)"
      }
    }
  }

  private fun forwardValidated(
    selfFeatures: FloatArray,
    oppFeatures: Array<FloatArray>,
    oppCount: Int,
    globalFeatures: FloatArray,
    buffer: DeepSetsGradBuffer,
  ): Float {
    val meanEmb = buffer.meanEmb
    val maxEmb = buffer.maxEmb
    val maxArgIdx = buffer.maxArgIdx

    val firstEmb =
      oppEncoder.forwardInto(oppFeatures[0], buffer.oppPreActs[0], buffer.oppPostActs[0])
    for (e in 0 until embDim) {
      val v = firstEmb[e]
      meanEmb[e] = v
      maxEmb[e] = v
      maxArgIdx[e] = 0
    }

    for (k in 1 until oppCount) {
      val emb = oppEncoder.forwardInto(oppFeatures[k], buffer.oppPreActs[k], buffer.oppPostActs[k])
      for (e in 0 until embDim) {
        val v = emb[e]
        meanEmb[e] += v
        if (v > maxEmb[e]) {
          maxEmb[e] = v
          maxArgIdx[e] = k
        }
      }
    }

    if (oppCount > 1) {
      val invCount = 1f / oppCount.toFloat()
      for (e in 0 until embDim) {
        meanEmb[e] *= invCount
      }
    }

    val headInput = buffer.headInput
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

    val headOut = valueHead.forward(headInput, buffer.headBuffer)[0]
    return if (residualBaseGlobalIndex >= 0) {
      val baseLogit =
        DeepSetsValueModel.probToResidualBaseLogit(globalFeatures[residualBaseGlobalIndex])
      val totalLogit = baseLogit + headOut
      buffer.lastLogit = totalLogit
      Activation.SIGMOID.apply(totalLogit)
    } else {
      buffer.lastLogit = buffer.headBuffer.preActs[valueHead.layers.size - 1][0]
      headOut
    }
  }

  /**
   * Evaluates a single [DeepSetsSample] and accumulates weighted loss, weight sum, and exact
   * gradients for both [valueHead] and [oppEncoder] into [buffer] with zero allocations.
   *
   * Supports all [ScalarLoss] variants (`BceWithLogits`, `Mse`, `Huber`) in both standard and
   * residual logit modes with exact chain-rule derivatives.
   */
  fun accumulateSample(
    sample: DeepSetsSample,
    loss: ScalarLoss,
    buffer: DeepSetsGradBuffer,
  ): Double {
    validateForwardInputs(
      selfFeatures = sample.selfFeatures,
      oppFeatures = sample.oppFeatures,
      oppCount = sample.oppCount,
      globalFeatures = sample.globalFeatures,
      buffer = buffer,
    )
    if (sample.weight == 0f) {
      return 0.0
    }

    val pred =
      forwardValidated(
        selfFeatures = sample.selfFeatures,
        oppFeatures = sample.oppFeatures,
        oppCount = sample.oppCount,
        globalFeatures = sample.globalFeatures,
        buffer = buffer,
      )
    val value = if (loss.usesRawLogit) buffer.lastLogit else pred
    val sampleLoss = loss.loss(value, sample.target)
    val weightedLoss = sampleLoss.toDouble() * sample.weight.toDouble()
    buffer.lossSum += weightedLoss
    buffer.weightSum += sample.weight.toDouble()

    val rawGrad = loss.grad(value, sample.target)
    val headGrad =
      if (residualBaseGlobalIndex >= 0 && !loss.usesRawLogit) {
        rawGrad * activationDerivative(Activation.SIGMOID, buffer.lastLogit, pred)
      } else {
        rawGrad
      }
    buffer.headBuffer.gradA[0] = headGrad * sample.weight
    valueHead.backward(
      input = buffer.headInput,
      gradOutput = buffer.headBuffer.gradA,
      buffer = buffer.headBuffer,
      gradInputOut = buffer.gradHeadInput,
      skipFinalActivationDeriv = loss.usesRawLogit || residualBaseGlobalIndex >= 0,
    )

    val oppCount = sample.oppCount
    val invCount = 1f / oppCount.toFloat()
    val meanOffset = selfDim
    val maxOffset = selfDim + embDim
    val gradHeadInput = buffer.gradHeadInput
    val maxArgIdx = buffer.maxArgIdx
    val gradEmb = buffer.gradEmb

    for (k in 0 until oppCount) {
      for (e in 0 until embDim) {
        var g = gradHeadInput[meanOffset + e] * invCount
        if (maxArgIdx[e] == k) {
          g += gradHeadInput[maxOffset + e]
        }
        gradEmb[e] = g
      }
      oppEncoder.backwardFrom(
        input = sample.oppFeatures[k],
        preActs = buffer.oppPreActs[k],
        postActs = buffer.oppPostActs[k],
        gradOutput = gradEmb,
        gradA = buffer.oppGradA,
        gradBVec = buffer.oppGradBVec,
        gradW = buffer.oppGradW,
        gradB = buffer.oppGradB,
        gradInputOut = null,
        skipFinalActivationDeriv = false,
      )
    }

    return weightedLoss
  }

  /**
   * Runs one deterministic parallel minibatch update across [samples] using [loss] and [optimizer].
   *
   * Worker chunks are partitioned deterministically and reduced in fixed index order `0 until
   * effectiveWorkers` before a single joint [AdamWOptimizer.step] over [allLayers].
   */
  fun trainMinibatch(
    samples: List<DeepSetsSample>,
    loss: ScalarLoss,
    optimizer: AdamWOptimizer,
    learningRate: Float,
    workerCount: Int = 1,
    executor: ExecutorService? = null,
    workerBuffers: Array<DeepSetsGradBuffer>? = null,
    indices: IntArray? = null,
    batchStart: Int = 0,
    batchSize: Int = (indices?.size ?: samples.size) - batchStart,
  ): MinibatchMetrics {
    require(workerCount >= 1) { "workerCount must be >= 1, got $workerCount" }
    require(batchStart >= 0) { "batchStart must be non-negative, got $batchStart" }
    require(batchSize > 0) { "batchSize must be positive, got $batchSize" }
    val indexPoolSize = indices?.size ?: samples.size
    require(batchStart.toLong() + batchSize.toLong() <= indexPoolSize.toLong()) {
      "Batch slice [$batchStart, ${batchStart.toLong() + batchSize.toLong()}) exceeds pool size $indexPoolSize"
    }

    val effectiveWorkers = minOf(workerCount, batchSize)
    val buffers =
      if (workerBuffers != null) {
        require(workerBuffers.size >= effectiveWorkers) {
          "workerBuffers size (${workerBuffers.size}) < effectiveWorkers ($effectiveWorkers)"
        }
        for (w in 0 until effectiveWorkers) {
          require(workerBuffers[w].matches(this)) {
            "workerBuffers[$w] dimensions do not match this TrainableDeepSets"
          }
          for (other in w + 1 until effectiveWorkers) {
            require(workerBuffers[w] !== workerBuffers[other]) {
              "workerBuffers[$w] and workerBuffers[$other] must be distinct instances"
            }
          }
        }
        workerBuffers
      } else {
        Array(effectiveWorkers) { DeepSetsGradBuffer(this) }
      }

    executeParallelChunks(effectiveWorkers, executor) { workerIdx ->
      val chunkStart = batchStart + (workerIdx.toLong() * batchSize / effectiveWorkers).toInt()
      val chunkEnd = batchStart + ((workerIdx + 1).toLong() * batchSize / effectiveWorkers).toInt()
      val buf = buffers[workerIdx]
      buf.zeroGradients()
      for (pos in chunkStart until chunkEnd) {
        val sampleIdx = indices?.get(pos) ?: pos
        accumulateSample(samples[sampleIdx], loss, buf)
      }
    }

    val primary = buffers[0]
    for (w in 1 until effectiveWorkers) {
      primary.addFrom(buffers[w])
    }

    if (primary.weightSum <= 0.0) {
      return MinibatchMetrics(
        meanLoss = 0f,
        gradNorm = 0f,
        weightSum = 0.0,
        sampleCount = batchSize,
      )
    }

    val gradScale = 1.0 / primary.weightSum
    val gradNorm =
      optimizer.step(
        layers = allLayers,
        gradW = primary.allGradW,
        gradB = primary.allGradB,
        learningRate = learningRate,
        gradScale = gradScale,
      )
    val meanLoss = (primary.lossSum / primary.weightSum).toFloat()
    return MinibatchMetrics(
      meanLoss = meanLoss,
      gradNorm = gradNorm,
      weightSum = primary.weightSum,
      sampleCount = batchSize,
    )
  }

  /**
   * Evaluates scalar utility with a caller-supplied [buffer], matching
   * [DeepSetsValueModel.predictUtility] bit-for-bit.
   */
  fun predictUtility(
    selfFeatures: FloatArray,
    oppFeatures: Array<FloatArray>,
    oppCount: Int,
    globalFeatures: FloatArray,
    buffer: DeepSetsGradBuffer,
  ): Float = forward(selfFeatures, oppFeatures, oppCount, globalFeatures, buffer)

  /**
   * Convenience scalar utility prediction matching [DeepSetsValueModel.predictUtility] bit-for-bit.
   */
  fun predictUtility(
    selfFeatures: FloatArray,
    oppFeatures: Array<FloatArray>,
    oppCount: Int,
    globalFeatures: FloatArray,
  ): Float = forward(selfFeatures, oppFeatures, oppCount, globalFeatures, DeepSetsGradBuffer(this))

  /** Exports a [DeepSetsValueModel] snapshot with defensive copies of all layer arrays. */
  fun toDeepSetsValueModel(): DeepSetsValueModel =
    DeepSetsValueModel(
      oppEncoder = oppEncoder.toMlpModel(),
      valueHead = valueHead.toMlpModel(),
      selfDim = selfDim,
      oppDim = oppDim,
      globalDim = globalDim,
      residualBaseGlobalIndex = residualBaseGlobalIndex,
    )

  companion object {
    /**
     * Initializes a new [TrainableDeepSets] network with the given architecture and [rng].
     *
     * When [zeroInitFinalLayer] is `true`, zeroes the final layer weights and biases of `valueHead`
     * while keeping full Kaiming/He initialization on all hidden layers so residual models begin
     * with exact zero residual logit (`f_theta(s) == 0`).
     */
    fun init(
      selfDim: Int,
      oppDim: Int,
      globalDim: Int,
      oppEncoderHiddenDims: IntArray,
      embDim: Int,
      valueHeadHiddenDims: IntArray,
      hiddenActivation: Activation = Activation.SILU,
      oppOutputActivation: Activation = hiddenActivation,
      outputActivation: Activation = Activation.SIGMOID,
      residualBaseGlobalIndex: Int = -1,
      zeroInitFinalLayer: Boolean = false,
      rng: DeterministicRng,
    ): TrainableDeepSets {
      require(selfDim > 0) { "selfDim must be positive, got $selfDim" }
      require(oppDim > 0) { "oppDim must be positive, got $oppDim" }
      require(globalDim > 0) { "globalDim must be positive, got $globalDim" }
      require(embDim > 0) { "embDim must be positive, got $embDim" }
      require(residualBaseGlobalIndex == -1 || residualBaseGlobalIndex in 0 until globalDim) {
        "residualBaseGlobalIndex must be -1 or in 0 until globalDim ($globalDim), got $residualBaseGlobalIndex"
      }
      if (residualBaseGlobalIndex >= 0) {
        require(outputActivation == Activation.LINEAR) {
          "Residual TrainableDeepSets requires LINEAR outputActivation, got $outputActivation"
        }
      }

      val oppDims = IntArray(oppEncoderHiddenDims.size + 2)
      oppDims[0] = oppDim
      oppEncoderHiddenDims.copyInto(oppDims, destinationOffset = 1)
      oppDims[oppDims.lastIndex] = embDim

      val headInDimLong = selfDim.toLong() + 2L * embDim.toLong() + globalDim.toLong()
      require(headInDimLong <= Int.MAX_VALUE) {
        "valueHead inputDim overflows Int: $headInDimLong"
      }
      val headDims = IntArray(valueHeadHiddenDims.size + 2)
      headDims[0] = headInDimLong.toInt()
      valueHeadHiddenDims.copyInto(headDims, destinationOffset = 1)
      headDims[headDims.lastIndex] = 1

      val oppEncoder =
        TrainableMlp.init(
          layerDims = oppDims,
          hiddenActivation = hiddenActivation,
          outputActivation = oppOutputActivation,
          rng = rng,
        )
      val valueHead =
        TrainableMlp.init(
          layerDims = headDims,
          hiddenActivation = hiddenActivation,
          outputActivation = outputActivation,
          rng = rng,
        )
      if (zeroInitFinalLayer) {
        val lastLayer = valueHead.layers.last()
        lastLayer.weights.fill(0f)
        lastLayer.biases.fill(0f)
      }
      return TrainableDeepSets(
        oppEncoder = oppEncoder,
        valueHead = valueHead,
        selfDim = selfDim,
        oppDim = oppDim,
        globalDim = globalDim,
        residualBaseGlobalIndex = residualBaseGlobalIndex,
      )
    }

    /** Creates a [TrainableDeepSets] with defensive copies of [model]'s layers. */
    fun fromDeepSetsValueModel(model: DeepSetsValueModel): TrainableDeepSets =
      TrainableDeepSets(
        oppEncoder = TrainableMlp.fromMlpModel(model.oppEncoder),
        valueHead = TrainableMlp.fromMlpModel(model.valueHead),
        selfDim = model.selfDim,
        oppDim = model.oppDim,
        globalDim = model.globalDim,
        residualBaseGlobalIndex = model.residualBaseGlobalIndex,
      )
  }
}
