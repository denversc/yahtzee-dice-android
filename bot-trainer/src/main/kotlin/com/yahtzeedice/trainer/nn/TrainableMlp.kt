package com.yahtzeedice.trainer.nn

import com.yahtzeedice.app.bot.expert.Activation
import com.yahtzeedice.app.bot.expert.MlpModel
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.ThreadFactory
import java.util.concurrent.atomic.AtomicInteger

/**
 * Reusable per-worker activation and gradient accumulator buffers for zero-allocation
 * [TrainableMlp] minibatch training.
 */
class MlpGradBuffer(mlp: TrainableMlp) {
  val gradW: Array<FloatArray> = Array(mlp.layers.size) { FloatArray(mlp.layers[it].weights.size) }
  val gradB: Array<FloatArray> = Array(mlp.layers.size) { FloatArray(mlp.layers[it].biases.size) }
  val preActs: Array<FloatArray> = Array(mlp.layers.size) { FloatArray(mlp.layers[it].outDim) }
  val postActs: Array<FloatArray> = Array(mlp.layers.size) { FloatArray(mlp.layers[it].outDim) }
  val gradA: FloatArray = FloatArray(mlp.maxLayerWidth)
  val gradBVec: FloatArray = FloatArray(mlp.maxLayerWidth)

  var lossSum: Double = 0.0
  var weightSum: Double = 0.0

  /** Zeroes all accumulated parameter gradients and scalar loss/weight sums. */
  fun zeroGradients() {
    for (l in gradW.indices) {
      gradW[l].fill(0f)
      gradB[l].fill(0f)
    }
    lossSum = 0.0
    weightSum = 0.0
  }

  /** Accumulates gradients and loss/weight sums from [other] into this buffer. */
  fun addFrom(other: MlpGradBuffer) {
    require(other !== this) { "Cannot add MlpGradBuffer to itself" }
    require(gradW.size == other.gradW.size) {
      "MlpGradBuffer layer count mismatch (${gradW.size} vs ${other.gradW.size})"
    }
    for (l in gradW.indices) {
      val dstW = gradW[l]
      val srcW = other.gradW[l]
      require(dstW.size == srcW.size) {
        "MlpGradBuffer gradW[$l] size mismatch (${dstW.size} vs ${srcW.size})"
      }
      for (i in dstW.indices) {
        dstW[i] += srcW[i]
      }
      val dstB = gradB[l]
      val srcB = other.gradB[l]
      require(dstB.size == srcB.size) {
        "MlpGradBuffer gradB[$l] size mismatch (${dstB.size} vs ${srcB.size})"
      }
      for (i in dstB.indices) {
        dstB[i] += srcB[i]
      }
    }
    lossSum += other.lossSum
    weightSum += other.weightSum
  }

  internal fun matches(mlp: TrainableMlp): Boolean {
    if (gradW.size != mlp.layers.size || gradB.size != mlp.layers.size) return false
    if (preActs.size != mlp.layers.size || postActs.size != mlp.layers.size) return false
    if (gradA.size < mlp.maxLayerWidth || gradBVec.size < mlp.maxLayerWidth) return false
    for (l in mlp.layers.indices) {
      val layer = mlp.layers[l]
      if (gradW[l].size != layer.weights.size) return false
      if (gradB[l].size != layer.biases.size) return false
      if (preActs[l].size < layer.outDim || postActs[l].size < layer.outDim) return false
    }
    return true
  }
}

/**
 * Trainable feed-forward multi-layer perceptron with zero-allocation per-sample backprop,
 * deterministic multi-threaded minibatch training, and bit-exact export to [MlpModel].
 */
class TrainableMlp(val layers: List<TrainableDenseLayer>) {
  val inputDim: Int
  val outputDim: Int
  val maxLayerWidth: Int
  val parameterCount: Int

  private val maxOutputDim: Int

  init {
    require(layers.isNotEmpty()) { "TrainableMlp requires at least one TrainableDenseLayer" }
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
      "TrainableMlp parameterCount overflows Int: $totalParamsLong"
    }
    parameterCount = totalParamsLong.toInt()
  }

  /** Zeroes AdamW moments across all layers. */
  fun resetOptimizerState() {
    for (layer in layers) {
      layer.resetOptimizerState()
    }
  }

  /**
   * Forward pass populating [buffer.preActs] and [buffer.postActs] with zero allocations.
   *
   * @return reference to `buffer.postActs.last()`.
   */
  fun forward(input: FloatArray, buffer: MlpGradBuffer): FloatArray {
    require(buffer.matches(this)) { "MlpGradBuffer dimensions do not match this TrainableMlp" }
    return forwardInto(input, buffer.preActs, buffer.postActs)
  }

  internal fun forwardInto(
    input: FloatArray,
    preActs: Array<FloatArray>,
    postActs: Array<FloatArray>,
  ): FloatArray {
    var currentIn = input
    for (l in layers.indices) {
      layers[l].forward(currentIn, preActs[l], postActs[l])
      currentIn = postActs[l]
    }
    return currentIn
  }

  /**
   * Backpropagates [gradOutput] through all layers, accumulating parameter gradients into [buffer]
   * and optionally writing input gradients into [gradInputOut].
   */
  fun backward(
    input: FloatArray,
    gradOutput: FloatArray,
    buffer: MlpGradBuffer,
    gradInputOut: FloatArray? = null,
    skipFinalActivationDeriv: Boolean = false,
  ) {
    require(buffer.matches(this)) { "MlpGradBuffer dimensions do not match this TrainableMlp" }
    backwardFrom(
      input = input,
      preActs = buffer.preActs,
      postActs = buffer.postActs,
      gradOutput = gradOutput,
      gradA = buffer.gradA,
      gradBVec = buffer.gradBVec,
      gradW = buffer.gradW,
      gradB = buffer.gradB,
      gradInputOut = gradInputOut,
      skipFinalActivationDeriv = skipFinalActivationDeriv,
    )
  }

  internal fun backwardFrom(
    input: FloatArray,
    preActs: Array<FloatArray>,
    postActs: Array<FloatArray>,
    gradOutput: FloatArray,
    gradA: FloatArray,
    gradBVec: FloatArray,
    gradW: Array<FloatArray>,
    gradB: Array<FloatArray>,
    gradInputOut: FloatArray?,
    skipFinalActivationDeriv: Boolean,
  ) {
    if (gradInputOut != null) {
      require(gradInputOut !== gradA && gradInputOut !== gradBVec) {
        "gradInputOut must not alias internal scratch buffers"
      }
    }
    var curGrad = gradOutput
    var nextGrad = if (curGrad === gradA) gradBVec else gradA
    var altGrad = if (nextGrad === gradA) gradBVec else gradA
    val lastIdx = layers.size - 1
    for (l in lastIdx downTo 0) {
      val layerInput = if (l == 0) input else postActs[l - 1]
      val targetGradIn = if (l == 0) gradInputOut else nextGrad
      val skipDeriv = skipFinalActivationDeriv && (l == lastIdx)
      layers[l].accumulateBackward(
        input = layerInput,
        preAct = preActs[l],
        postAct = postActs[l],
        gradOutput = curGrad,
        gradInputOut = targetGradIn,
        gradWAccum = gradW[l],
        gradBAccum = gradB[l],
        skipOutputActivationDeriv = skipDeriv,
      )
      if (l > 0) {
        curGrad = nextGrad
        nextGrad = altGrad
        altGrad = curGrad
      }
    }
  }

  /**
   * Evaluates a single scalar-output sample, adding weighted loss, weight sum, and parameter
   * gradients into [buffer] with zero allocations.
   */
  fun accumulateScalarSample(
    input: FloatArray,
    target: Float,
    sampleWeight: Float,
    loss: ScalarLoss,
    buffer: MlpGradBuffer,
  ): Double {
    require(outputDim == 1) { "accumulateScalarSample requires outputDim == 1, got $outputDim" }
    require(target.isFinite()) { "Non-finite target: $target" }
    require(sampleWeight.isFinite() && sampleWeight >= 0f) {
      "sampleWeight must be finite and non-negative, got $sampleWeight"
    }
    if (loss.usesRawLogit) {
      val finalAct = layers.last().activation
      require(finalAct == Activation.SIGMOID || finalAct == Activation.LINEAR) {
        "BceWithLogits requires SIGMOID or LINEAR final activation, got $finalAct"
      }
    }
    require(buffer.matches(this)) { "MlpGradBuffer dimensions do not match this TrainableMlp" }
    require(input.size >= inputDim) { "input length (${input.size}) < inputDim ($inputDim)" }
    require(input !== buffer.preActs[0]) { "input and preActOut must not alias" }
    require(input !== buffer.postActs[0]) { "input and postActOut must not alias" }
    if (sampleWeight == 0f) {
      return 0.0
    }
    forwardInto(input, buffer.preActs, buffer.postActs)
    val lastIdx = layers.size - 1
    val value = if (loss.usesRawLogit) buffer.preActs[lastIdx][0] else buffer.postActs[lastIdx][0]
    val sampleLoss = loss.loss(value, target)
    val weightedLoss = sampleLoss.toDouble() * sampleWeight.toDouble()
    buffer.lossSum += weightedLoss
    buffer.weightSum += sampleWeight.toDouble()
    buffer.gradA[0] = loss.grad(value, target) * sampleWeight
    backwardFrom(
      input = input,
      preActs = buffer.preActs,
      postActs = buffer.postActs,
      gradOutput = buffer.gradA,
      gradA = buffer.gradA,
      gradBVec = buffer.gradBVec,
      gradW = buffer.gradW,
      gradB = buffer.gradB,
      gradInputOut = null,
      skipFinalActivationDeriv = loss.usesRawLogit,
    )
    return weightedLoss
  }

  /**
   * Runs one deterministic minibatch update using weighted [loss] and [optimizer].
   *
   * Samples are partitioned into deterministic contiguous index chunks across up to [workerCount]
   * threads; per-worker [MlpGradBuffer]s are summed in fixed index order `0 until effectiveWorkers`
   * on the calling thread before invoking [AdamWOptimizer.step], guaranteeing bit-for-bit identical
   * weight updates regardless of thread scheduling.
   */
  fun trainMinibatch(
    inputs: Array<FloatArray>,
    targets: FloatArray,
    weights: FloatArray? = null,
    loss: ScalarLoss,
    optimizer: AdamWOptimizer,
    learningRate: Float,
    workerCount: Int = 1,
    executor: ExecutorService? = null,
    workerBuffers: Array<MlpGradBuffer>? = null,
    indices: IntArray? = null,
    batchStart: Int = 0,
    batchSize: Int = (indices?.size ?: inputs.size) - batchStart,
  ): MinibatchMetrics {
    require(outputDim == 1) { "trainMinibatch requires outputDim == 1, got $outputDim" }
    require(targets.size == inputs.size) {
      "targets size (${targets.size}) != inputs size (${inputs.size})"
    }
    if (weights != null) {
      require(weights.size == inputs.size) {
        "weights size (${weights.size}) != inputs size (${inputs.size})"
      }
    }
    require(workerCount >= 1) { "workerCount must be >= 1, got $workerCount" }
    require(batchStart >= 0) { "batchStart must be non-negative, got $batchStart" }
    require(batchSize > 0) { "batchSize must be positive, got $batchSize" }
    val indexPoolSize = indices?.size ?: inputs.size
    require(batchStart.toLong() + batchSize.toLong() <= indexPoolSize.toLong()) {
      "Batch slice [$batchStart, ${batchStart.toLong() + batchSize.toLong()}) exceeds pool size $indexPoolSize"
    }
    if (loss.usesRawLogit) {
      val finalAct = layers.last().activation
      require(finalAct == Activation.SIGMOID || finalAct == Activation.LINEAR) {
        "BceWithLogits requires SIGMOID or LINEAR final activation, got $finalAct"
      }
    }

    val effectiveWorkers = minOf(workerCount, batchSize)
    val buffers =
      if (workerBuffers != null) {
        require(workerBuffers.size >= effectiveWorkers) {
          "workerBuffers size (${workerBuffers.size}) < effectiveWorkers ($effectiveWorkers)"
        }
        for (w in 0 until effectiveWorkers) {
          require(workerBuffers[w].matches(this)) {
            "workerBuffers[$w] dimensions do not match this TrainableMlp"
          }
          for (other in w + 1 until effectiveWorkers) {
            require(workerBuffers[w] !== workerBuffers[other]) {
              "workerBuffers[$w] and workerBuffers[$other] must be distinct instances"
            }
          }
        }
        workerBuffers
      } else {
        Array(effectiveWorkers) { MlpGradBuffer(this) }
      }

    executeParallelChunks(effectiveWorkers, executor) { workerIdx ->
      val chunkStart = batchStart + (workerIdx.toLong() * batchSize / effectiveWorkers).toInt()
      val chunkEnd = batchStart + ((workerIdx + 1).toLong() * batchSize / effectiveWorkers).toInt()
      val buf = buffers[workerIdx]
      buf.zeroGradients()
      for (pos in chunkStart until chunkEnd) {
        val sampleIdx = indices?.get(pos) ?: pos
        val w = weights?.get(sampleIdx) ?: 1f
        accumulateScalarSample(
          input = inputs[sampleIdx],
          target = targets[sampleIdx],
          sampleWeight = w,
          loss = loss,
          buffer = buf,
        )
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
        layers = layers,
        gradW = primary.gradW,
        gradB = primary.gradB,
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

  /** Zero-allocation inference forward pass matching [MlpModel.forward] bit-for-bit. */
  fun forwardInference(
    input: FloatArray,
    scratchA: FloatArray,
    scratchB: FloatArray,
  ): FloatArray {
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
    for (l in layers.indices) {
      layers[l].forwardInference(currentIn, currentOut)
      currentIn = currentOut
      val tmp = currentOut
      currentOut = nextOut
      nextOut = tmp
    }
    return currentIn
  }

  /** Evaluates scalar output (`outputDim == 1`) with caller-supplied ping-pong buffers. */
  fun predictScalar(input: FloatArray, scratchA: FloatArray, scratchB: FloatArray): Float {
    require(outputDim == 1) { "predictScalar requires outputDim == 1, got $outputDim" }
    return forwardInference(input, scratchA, scratchB)[0]
  }

  /**
   * Convenience scalar prediction (`outputDim == 1`) matching [MlpModel.predictScalar] bit-exact.
   */
  fun predictScalar(input: FloatArray): Float {
    require(outputDim == 1) { "predictScalar requires outputDim == 1, got $outputDim" }
    val scratchA = FloatArray(maxOutputDim)
    val scratchB = FloatArray(maxOutputDim)
    return forwardInference(input, scratchA, scratchB)[0]
  }

  /** Exports an [MlpModel] snapshot with defensive copies of all layer weights and biases. */
  fun toMlpModel(): MlpModel = MlpModel(layers.map { it.toDenseLayer() })

  companion object {
    /**
     * Initializes a [TrainableMlp] with consecutive layer widths [layerDims] (`layerDims.size >=
     * 2`), applying [hiddenActivation] to all hidden layers and [outputActivation] to the final
     * layer.
     */
    fun init(
      layerDims: IntArray,
      hiddenActivation: Activation,
      outputActivation: Activation,
      rng: DeterministicRng,
    ): TrainableMlp {
      require(layerDims.size >= 2) {
        "layerDims must contain at least input and output dimensions, got size ${layerDims.size}"
      }
      val layers =
        List(layerDims.size - 1) { idx ->
          val act = if (idx == layerDims.size - 2) outputActivation else hiddenActivation
          TrainableDenseLayer.init(
            inDim = layerDims[idx],
            outDim = layerDims[idx + 1],
            activation = act,
            rng = rng,
          )
        }
      return TrainableMlp(layers)
    }

    /** Creates a [TrainableMlp] with defensive copies of [model]'s layers. */
    fun fromMlpModel(model: MlpModel): TrainableMlp =
      TrainableMlp(model.layers.map { TrainableDenseLayer.fromDenseLayer(it) })
  }
}

private const val WORKER_PENDING = 0
private const val WORKER_RUNNING = 1
private const val WORKER_CANCELLED = 2

private class ParallelWorkerHandle(
  val future: Future<*>,
  val state: AtomicInteger,
  val doneLatch: CountDownLatch,
)

internal fun executeParallelChunks(
  effectiveWorkers: Int,
  executor: ExecutorService?,
  task: (workerIdx: Int) -> Unit,
) {
  if (effectiveWorkers <= 1) {
    task(0)
    return
  }
  val ownedExecutor = executor == null
  val pool =
    executor
      ?: Executors.newFixedThreadPool(
        effectiveWorkers - 1,
        object : ThreadFactory {
          private val nextId = AtomicInteger(1)

          override fun newThread(r: Runnable): Thread =
            Thread(r, "nn-minibatch-worker-${nextId.getAndIncrement()}").apply { isDaemon = true }
        },
      )
  val handles = ArrayList<ParallelWorkerHandle>(effectiveWorkers - 1)
  var failed = false
  try {
    for (w in 1 until effectiveWorkers) {
      val workerIdx = w
      val state = AtomicInteger(WORKER_PENDING)
      val doneLatch = CountDownLatch(1)
      val future = pool.submit {
        if (!state.compareAndSet(WORKER_PENDING, WORKER_RUNNING)) {
          return@submit
        }
        try {
          task(workerIdx)
        } finally {
          doneLatch.countDown()
        }
      }
      handles.add(ParallelWorkerHandle(future, state, doneLatch))
    }
    task(0)
    for (handle in handles) {
      try {
        handle.future.get()
      } catch (e: ExecutionException) {
        val cause = e.cause
        when (cause) {
          is RuntimeException -> throw cause
          is Error -> throw cause
          else -> throw RuntimeException(cause ?: e)
        }
      } catch (e: InterruptedException) {
        Thread.currentThread().interrupt()
        throw RuntimeException("Parallel minibatch worker interrupted", e)
      }
    }
  } catch (t: Throwable) {
    failed = true
    val cancelledBeforeStart = BooleanArray(handles.size)
    for (i in handles.indices) {
      val handle = handles[i]
      cancelledBeforeStart[i] = handle.state.compareAndSet(WORKER_PENDING, WORKER_CANCELLED)
      handle.future.cancel(true)
    }
    var wasInterrupted = false
    for (i in handles.indices) {
      val handle = handles[i]
      if (!cancelledBeforeStart[i]) {
        while (true) {
          try {
            handle.doneLatch.await()
            break
          } catch (_: InterruptedException) {
            wasInterrupted = true
          }
        }
      }
      while (true) {
        try {
          handle.future.get()
          break
        } catch (_: CancellationException) {
          break
        } catch (_: ExecutionException) {
          break
        } catch (_: InterruptedException) {
          wasInterrupted = true
        }
      }
    }
    if (wasInterrupted) {
      Thread.currentThread().interrupt()
    }
    throw t
  } finally {
    if (ownedExecutor) {
      if (failed) {
        pool.shutdownNow()
      } else {
        pool.shutdown()
      }
    }
  }
}
