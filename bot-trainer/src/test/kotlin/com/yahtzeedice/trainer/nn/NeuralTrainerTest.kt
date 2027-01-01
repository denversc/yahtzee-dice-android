package com.yahtzeedice.trainer.nn

import com.yahtzeedice.app.bot.expert.Activation
import com.yahtzeedice.app.bot.expert.DeepSetsScratch
import com.yahtzeedice.app.bot.expert.DeepSetsValueModel
import com.yahtzeedice.app.bot.expert.ExpertModelFormat
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.doubles.shouldBeLessThan
import io.kotest.matchers.floats.shouldBeLessThan
import io.kotest.matchers.shouldBe
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln1p
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh
import org.junit.Test

class NeuralTrainerTest {

  @Test
  fun deterministicRngIsReproducibleUnbiasedAndPureOnDerive() {
    for (seed in longArrayOf(0L, 1L, -1L, 42L, Long.MIN_VALUE, Long.MAX_VALUE)) {
      val a = DeterministicRng(seed)
      val b = Xoshiro256StarStar(seed)
      repeat(64) { a.nextLong() shouldBe b.nextLong() }
    }

    val rng = DeterministicRng(12345L)
    shouldThrow<IllegalArgumentException> { rng.nextInt(0) }
    shouldThrow<IllegalArgumentException> { rng.nextInt(-5) }

    for (bound in intArrayOf(1, 2, 3, 7, 16, 100)) {
      repeat(200) {
        val v = rng.nextInt(bound)
        (v in 0 until bound).shouldBeTrue()
      }
    }

    repeat(500) {
      val d = rng.nextDouble()
      (d >= 0.0 && d < 1.0).shouldBeTrue()
      val f = rng.nextFloat()
      (f >= 0f && f < 1f).shouldBeTrue()
    }

    // Box-Muller Gaussian mean/variance sanity check.
    val n = 20_000
    var sum = 0.0
    var sumSq = 0.0
    repeat(n) {
      val g = rng.nextGaussian()
      g.isFinite().shouldBeTrue()
      sum += g
      sumSq += g * g
    }
    val mean = sum / n
    val variance = sumSq / n - mean * mean
    abs(mean) shouldBeLessThan 0.04
    abs(variance - 1.0) shouldBeLessThan 0.06

    // Shuffle produces deterministic valid permutations.
    val permA = IntArray(32) { it }
    val permB = IntArray(32) { it }
    DeterministicRng(777L).shuffle(permA)
    DeterministicRng(777L).shuffle(permB)
    permA.contentEquals(permB).shouldBeTrue()
    permA.sortedArray().contentEquals(IntArray(32) { it }).shouldBeTrue()

    // derive() is pure (does not mutate parent) and yields distinct independent streams per salt.
    val parent1 = DeterministicRng(999L)
    val parent2 = DeterministicRng(999L)
    val childA = parent1.derive(0L)
    val childA2 = parent1.derive(0L)
    val childB = parent1.derive(1L)
    parent1.nextLong() shouldBe parent2.nextLong()
    repeat(16) { childA.nextLong() shouldBe childA2.nextLong() }
    val distinctCount = (0 until 16).count { childA.nextLong() != childB.nextLong() }
    (distinctCount >= 15).shouldBeTrue()
  }

  @Test
  fun activationDerivativesAndLossFunctionsAreNumericallyStableAndExact() {
    val extremes =
      floatArrayOf(
        -Float.MAX_VALUE,
        -1000f,
        -80f,
        -50f,
        -5f,
        -1f,
        0f,
        1f,
        5f,
        50f,
        80f,
        1000f,
        Float.MAX_VALUE,
      )
    for (act in Activation.entries) {
      for (x in extremes) {
        val y = act.apply(x)
        val dy = activationDerivative(act, x, y)
        dy.isFinite().shouldBeTrue()
      }
    }

    // Verify activationDerivative against Double central finite differences away from ReLU kink.
    val eps = 1e-5
    val testPoints = doubleArrayOf(-3.2, -1.1, -0.35, 0.35, 1.1, 3.2)
    for (act in Activation.entries) {
      for (x in testPoints) {
        val xF = x.toFloat()
        val yF = act.apply(xF)
        val analytic = activationDerivative(act, xF, yF).toDouble()
        val numeric =
          (applyActivationDouble(act, x + eps) - applyActivationDouble(act, x - eps)) / (2.0 * eps)
        abs(analytic - numeric) shouldBeLessThan 1e-5
      }
    }

    // BCE-with-logits extreme stability and derivative accuracy.
    for (z in floatArrayOf(-1000f, -100f, -50f, -1f, 0f, 1f, 50f, 100f, 1000f)) {
      for (y in floatArrayOf(0f, 0.25f, 0.5f, 1f)) {
        bceWithLogitsLoss(z, y).isFinite().shouldBeTrue()
        bceWithLogitsGrad(z, y).isFinite().shouldBeTrue()
      }
    }
    bceWithLogitsLoss(1000f, 1f) shouldBe 0f
    bceWithLogitsLoss(-1000f, 0f) shouldBe 0f
    bceWithLogitsGrad(1000f, 1f) shouldBe 0f
    bceWithLogitsGrad(-1000f, 0f) shouldBe 0f
    bceWithLogitsGrad(1000f, 0f) shouldBe 1f
    bceWithLogitsGrad(-1000f, 1f) shouldBe -1f

    // Direct finite difference checks for MSE, Huber (quadratic + linear), and BCE-with-logits.
    for (pred in doubleArrayOf(-2.3, -0.4, 0.2, 1.9)) {
      for (target in doubleArrayOf(0.0, 0.3, 1.0)) {
        // MSE
        val mseAnalytic = mseGrad(pred.toFloat(), target.toFloat()).toDouble()
        val mseNum =
          (mseLossDouble(pred + eps, target) - mseLossDouble(pred - eps, target)) / (2.0 * eps)
        abs(mseAnalytic - mseNum) shouldBeLessThan 1e-5

        // Huber (skip points too close to |pred - target| == delta)
        val delta = 0.75
        if (abs(abs(pred - target) - delta) > 0.05) {
          val hubAnalytic = huberGrad(pred.toFloat(), target.toFloat(), delta.toFloat()).toDouble()
          val hubNum =
            (huberLossDouble(pred + eps, target, delta) -
              huberLossDouble(pred - eps, target, delta)) / (2.0 * eps)
          abs(hubAnalytic - hubNum) shouldBeLessThan 1e-5
        }

        // BCE-with-logits
        val bceAnalytic = bceWithLogitsGrad(pred.toFloat(), target.toFloat()).toDouble()
        val bceNum =
          (bceWithLogitsLossDouble(pred + eps, target) -
            bceWithLogitsLossDouble(pred - eps, target)) / (2.0 * eps)
        abs(bceAnalytic - bceNum) shouldBeLessThan 1e-5
      }
    }
  }

  @Test
  fun numericalGradientCheckMlpAllActivationsAndLosses() {
    val rng = DeterministicRng(202601L)
    val inDim = 4
    val batchSize = 5
    val inputs = Array(batchSize) { FloatArray(inDim) { (rng.nextGaussian() * 0.7).toFloat() } }
    val sampleWeights = floatArrayOf(0.5f, 1.25f, 0.75f, 2.0f, 1.0f)

    var worstObservedError = 0.0

    // 1. Check every activation as hidden activation under weighted MSE (with LINEAR & SIGMOID
    // out).
    for (hiddenAct in Activation.entries) {
      for (outAct in listOf(Activation.LINEAR, Activation.SIGMOID, Activation.TANH)) {
        val mlp =
          findKinkFreeMlp(
            layerDims = intArrayOf(inDim, 5, 4, 1),
            hiddenActivation = hiddenAct,
            outputActivation = outAct,
            inputs = inputs,
            seedBase = 1000L + hiddenAct.id * 100L + outAct.id * 10L,
          )
        val targets = floatArrayOf(-0.8f, 0.1f, 0.65f, 1.3f, -0.25f)
        val err = checkMlpGradients(mlp, inputs, targets, sampleWeights, ScalarLoss.Mse)
        worstObservedError = max(worstObservedError, err)
        err shouldBeLessThan 2e-3
      }
    }

    // 2. Check every activation under weighted Huber loss, exercising BOTH quadratic & linear
    // sides.
    for (hiddenAct in Activation.entries) {
      val mlp =
        findKinkFreeMlp(
          layerDims = intArrayOf(inDim, 5, 4, 1),
          hiddenActivation = hiddenAct,
          outputActivation = Activation.LINEAR,
          inputs = inputs,
          seedBase = 3000L + hiddenAct.id * 100L,
        )
      val delta = 0.5f
      // Place targets deliberately inside (|diff| < 0.25) and outside (|diff| > 1.0) Huber delta.
      val targets =
        FloatArray(batchSize) { idx ->
          val pred = mlp.predictScalar(inputs[idx])
          when (idx) {
            0 -> pred + 0.15f
            1 -> pred - 0.20f
            2 -> pred + 1.25f
            3 -> pred - 1.40f
            else -> pred + 0.10f
          }
        }
      val err = checkMlpGradients(mlp, inputs, targets, sampleWeights, ScalarLoss.Huber(delta))
      worstObservedError = max(worstObservedError, err)
      err shouldBeLessThan 2e-3
    }

    // 3. Check every activation under weighted BCE-with-logits with BOTH SIGMOID and LINEAR output.
    for (hiddenAct in Activation.entries) {
      for (outAct in listOf(Activation.SIGMOID, Activation.LINEAR)) {
        val mlp =
          findKinkFreeMlp(
            layerDims = intArrayOf(inDim, 5, 4, 1),
            hiddenActivation = hiddenAct,
            outputActivation = outAct,
            inputs = inputs,
            seedBase = 5000L + hiddenAct.id * 100L + outAct.id * 10L,
          )
        val targets = floatArrayOf(0f, 1f, 0.25f, 0.8f, 1f)
        val err = checkMlpGradients(mlp, inputs, targets, sampleWeights, ScalarLoss.BceWithLogits)
        worstObservedError = max(worstObservedError, err)
        err shouldBeLessThan 2e-3
      }
    }

    // 4. Check a single heterogeneous 5-layer MLP chaining ALL 5 activations in sequence!
    val mixedMlp = findKinkFreeHeterogeneousMlp(inputs, seedBase = 9000L)
    val mixedTargets = floatArrayOf(0.4f, -0.9f, 1.1f, -0.2f, 0.75f)
    val mixedErr = checkMlpGradients(mixedMlp, inputs, mixedTargets, sampleWeights, ScalarLoss.Mse)
    worstObservedError = max(worstObservedError, mixedErr)
    mixedErr shouldBeLessThan 2e-3

    println(
      "MLP gradient check max normalized error across all activations & losses: $worstObservedError",
    )
  }

  @Test
  fun numericalGradientCheckDeepSetsAcrossVariableOpponentCounts() {
    val selfDim = 4
    val oppDim = 3
    val globalDim = 2
    val embDim = 4

    // Build a mixed batch containing 1, 2, 3, and 5 opponents with distinct perturbed features.
    val dataRng = DeterministicRng(424242L)
    val oppCounts = intArrayOf(1, 2, 3, 5)
    val targets = floatArrayOf(0f, 1f, 0.35f, 0.82f)
    val weights = floatArrayOf(0.75f, 1.5f, 1.0f, 2.0f)

    val samples =
      List(oppCounts.size) { idx ->
        val k = oppCounts[idx]
        val selfFeat = FloatArray(selfDim) { (dataRng.nextGaussian() * 0.8).toFloat() }
        // Spread opponents apart so max-pooling argmax has a clean gap away from ties.
        val oppFeats =
          Array(k) { oppIdx ->
            FloatArray(oppDim) { d ->
              ((oppIdx - 1.5) * 0.65 + (d - 1) * 0.35 + dataRng.nextGaussian() * 0.5).toFloat()
            }
          }
        val globalFeat = FloatArray(globalDim) { (dataRng.nextGaussian() * 0.6).toFloat() }
        DeepSetsSample(
          selfFeatures = selfFeat,
          oppFeatures = oppFeats,
          oppCount = k,
          globalFeatures = globalFeat,
          target = targets[idx],
          weight = weights[idx],
        )
      }

    // 1. Primary case: SILU hidden layers + SIGMOID output trained with BCE-with-logits.
    val bceModel =
      findMaxPoolTieFreeDeepSets(
        selfDim = selfDim,
        oppDim = oppDim,
        globalDim = globalDim,
        oppHidden = intArrayOf(5),
        embDim = embDim,
        headHidden = intArrayOf(6),
        hiddenAct = Activation.SILU,
        outputAct = Activation.SIGMOID,
        samples = samples,
        seedBase = 7000L,
      )
    val bceErr = checkDeepSetsGradients(bceModel, samples, ScalarLoss.BceWithLogits)
    bceErr shouldBeLessThan 2e-3

    // 2. Also verify MSE through SIGMOID output and MSE through LINEAR output.
    val mseSigmoidErr = checkDeepSetsGradients(bceModel, samples, ScalarLoss.Mse)
    mseSigmoidErr shouldBeLessThan 2e-3

    val linearModel =
      findMaxPoolTieFreeDeepSets(
        selfDim = selfDim,
        oppDim = oppDim,
        globalDim = globalDim,
        oppHidden = intArrayOf(5),
        embDim = embDim,
        headHidden = intArrayOf(6),
        hiddenAct = Activation.SILU,
        outputAct = Activation.LINEAR,
        samples = samples,
        seedBase = 8000L,
      )
    val mseLinearErr = checkDeepSetsGradients(linearModel, samples, ScalarLoss.Mse)
    mseLinearErr shouldBeLessThan 2e-3

    println(
      "DeepSets gradient check max normalized errors: " +
        "BCE(SIGMOID)=$bceErr, MSE(SIGMOID)=$mseSigmoidErr, MSE(LINEAR)=$mseLinearErr",
    )
  }

  @Test
  fun numericalGradientCheckResidualDeepSetsAcrossVariableOpponentCountsAndLosses() {
    val selfDim = 4
    val oppDim = 3
    val globalDim = 3
    val embDim = 4
    val residualIdx = 2

    val dataRng = DeterministicRng(515151L)
    val oppCounts = intArrayOf(1, 2, 3, 5)
    val baseProbs = floatArrayOf(0.18f, 0.50f, 0.72f, 0.87f)
    val targets = floatArrayOf(0f, 1f, 0.35f, 0.82f)
    val weights = floatArrayOf(0.75f, 1.5f, 1.0f, 2.0f)

    val samples =
      List(oppCounts.size) { idx ->
        val k = oppCounts[idx]
        val selfFeat = FloatArray(selfDim) { (dataRng.nextGaussian() * 0.8).toFloat() }
        val oppFeats =
          Array(k) { oppIdx ->
            FloatArray(oppDim) { d ->
              ((oppIdx - 1.5) * 0.65 + (d - 1) * 0.35 + dataRng.nextGaussian() * 0.5).toFloat()
            }
          }
        val globalFeat =
          floatArrayOf(
            (dataRng.nextGaussian() * 0.6).toFloat(),
            (dataRng.nextGaussian() * 0.6).toFloat(),
            baseProbs[idx],
          )
        DeepSetsSample(
          selfFeatures = selfFeat,
          oppFeatures = oppFeats,
          oppCount = k,
          globalFeatures = globalFeat,
          target = targets[idx],
          weight = weights[idx],
        )
      }

    // 1. Finite-difference gradient check for residual DeepSets across BCE-with-logits, MSE, Huber.
    val residualModel =
      findMaxPoolTieFreeDeepSets(
        selfDim = selfDim,
        oppDim = oppDim,
        globalDim = globalDim,
        oppHidden = intArrayOf(5),
        embDim = embDim,
        headHidden = intArrayOf(6),
        hiddenAct = Activation.SILU,
        outputAct = Activation.LINEAR,
        residualBaseGlobalIndex = residualIdx,
        samples = samples,
        seedBase = 12_000L,
      )
    val bceErr = checkDeepSetsGradients(residualModel, samples, ScalarLoss.BceWithLogits)
    val mseErr = checkDeepSetsGradients(residualModel, samples, ScalarLoss.Mse)
    // Pick targets clearly inside/outside Huber delta = 0.25f to avoid the Huber transition kink.
    val huberEvalBuf = DeepSetsGradBuffer(residualModel)
    val huberSamples = samples.mapIndexed { idx, s ->
      val pred =
        residualModel.predictUtility(
          s.selfFeatures,
          s.oppFeatures,
          s.oppCount,
          s.globalFeatures,
          huberEvalBuf,
        )
      val target =
        when (idx) {
          0 -> (pred + 0.08f).coerceIn(0f, 1f)
          1 -> (pred - 0.10f).coerceIn(0f, 1f)
          2 -> if (pred < 0.5f) 0.98f else 0.02f
          else -> if (pred > 0.5f) 0.02f else 0.98f
        }
      DeepSetsSample(
        selfFeatures = s.selfFeatures,
        oppFeatures = s.oppFeatures,
        oppCount = s.oppCount,
        globalFeatures = s.globalFeatures,
        target = target,
        weight = s.weight,
      )
    }
    val huberErr = checkDeepSetsGradients(residualModel, huberSamples, ScalarLoss.Huber(0.25f))

    println(
      "Residual DeepSets gradient check max normalized errors: " +
        "BCE=$bceErr, MSE=$mseErr, Huber=$huberErr",
    )
    bceErr shouldBeLessThan 2e-3
    mseErr shouldBeLessThan 2e-3
    huberErr shouldBeLessThan 2e-3

    // 2. Bit-for-bit export parity (toRawBits) with DeepSetsValueModel + .ymodel round-trip.
    val exported = residualModel.toDeepSetsValueModel()
    exported.residualBaseGlobalIndex shouldBe residualIdx
    val decoded = ExpertModelFormat.multiplayerFromBytes(ExpertModelFormat.toBytes(exported))
    decoded shouldBe exported
    val reimported = TrainableDeepSets.fromDeepSetsValueModel(decoded)
    reimported.residualBaseGlobalIndex shouldBe residualIdx

    val botScratch = DeepSetsScratch(exported)
    val trainBuf = DeepSetsGradBuffer(residualModel)
    for (s in samples) {
      val trainPred =
        residualModel.predictUtility(
          s.selfFeatures,
          s.oppFeatures,
          s.oppCount,
          s.globalFeatures,
          trainBuf,
        )
      val botPred =
        exported.predictUtility(
          s.selfFeatures,
          s.oppFeatures,
          s.oppCount,
          s.globalFeatures,
          botScratch,
        )
      val decodedPred =
        decoded.predictUtility(
          s.selfFeatures,
          s.oppFeatures,
          s.oppCount,
          s.globalFeatures,
          botScratch,
        )
      val reimportedPred =
        reimported.predictUtility(s.selfFeatures, s.oppFeatures, s.oppCount, s.globalFeatures)

      trainPred.toRawBits() shouldBe botPred.toRawBits()
      decodedPred.toRawBits() shouldBe botPred.toRawBits()
      reimportedPred.toRawBits() shouldBe botPred.toRawBits()
    }

    // 3. zeroInitFinalLayer=true starts with exact f_theta(s) == 0 while hidden layers are non-zero
    // and trains cleanly across AdamW steps.
    val zeroInitModel =
      TrainableDeepSets.init(
        selfDim = selfDim,
        oppDim = oppDim,
        globalDim = globalDim,
        oppEncoderHiddenDims = intArrayOf(5),
        embDim = embDim,
        valueHeadHiddenDims = intArrayOf(6),
        hiddenActivation = Activation.SILU,
        outputActivation = Activation.LINEAR,
        residualBaseGlobalIndex = residualIdx,
        zeroInitFinalLayer = true,
        rng = DeterministicRng(77_777L),
      )
    val lastLayer = zeroInitModel.valueHead.layers.last()
    lastLayer.weights.all { it == 0f }.shouldBeTrue()
    lastLayer.biases.all { it == 0f }.shouldBeTrue()
    zeroInitModel.oppEncoder.layers.first().weights.any { it != 0f }.shouldBeTrue()
    zeroInitModel.valueHead.layers.first().weights.any { it != 0f }.shouldBeTrue()

    val zeroBuf = DeepSetsGradBuffer(zeroInitModel)
    val zeroExported = zeroInitModel.toDeepSetsValueModel()
    val zeroBotScratch = DeepSetsScratch(zeroExported)
    for (s in samples) {
      val pred =
        zeroInitModel.predictUtility(
          s.selfFeatures,
          s.oppFeatures,
          s.oppCount,
          s.globalFeatures,
          zeroBuf,
        )
      val expectedBaseLogit =
        DeepSetsValueModel.probToResidualBaseLogit(s.globalFeatures[residualIdx])
      val expectedProb = Activation.SIGMOID.apply(expectedBaseLogit)
      zeroBuf.lastLogit.toRawBits() shouldBe expectedBaseLogit.toRawBits()
      pred.toRawBits() shouldBe expectedProb.toRawBits()
      zeroExported
        .predictUtility(s.selfFeatures, s.oppFeatures, s.oppCount, s.globalFeatures, zeroBotScratch)
        .toRawBits() shouldBe pred.toRawBits()
    }

    val opt = AdamWOptimizer(weightDecay = 1e-4f, maxGradNorm = 2.0f)
    val oppBefore = zeroInitModel.oppEncoder.layers.first().weights.copyOf()
    val step1 =
      zeroInitModel.trainMinibatch(
        samples = samples,
        loss = ScalarLoss.BceWithLogits,
        optimizer = opt,
        learningRate = 1e-2f,
      )
    val step2 =
      zeroInitModel.trainMinibatch(
        samples = samples,
        loss = ScalarLoss.BceWithLogits,
        optimizer = opt,
        learningRate = 1e-2f,
      )
    (step1.gradNorm > 0f).shouldBeTrue()
    (step2.gradNorm > 0f).shouldBeTrue()
    lastLayer.weights.any { it != 0f }.shouldBeTrue()
    zeroInitModel.oppEncoder.layers.first().weights.contentEquals(oppBefore).shouldBeFalse()

    // 4. Validation rejections for invalid residualBaseGlobalIndex & non-LINEAR output activation.
    shouldThrow<IllegalArgumentException> {
      TrainableDeepSets.init(
        selfDim = selfDim,
        oppDim = oppDim,
        globalDim = globalDim,
        oppEncoderHiddenDims = intArrayOf(4),
        embDim = 4,
        valueHeadHiddenDims = intArrayOf(4),
        outputActivation = Activation.SIGMOID,
        residualBaseGlobalIndex = 2,
        rng = DeterministicRng(1L),
      )
    }
    shouldThrow<IllegalArgumentException> {
      TrainableDeepSets.init(
        selfDim = selfDim,
        oppDim = oppDim,
        globalDim = globalDim,
        oppEncoderHiddenDims = intArrayOf(4),
        embDim = 4,
        valueHeadHiddenDims = intArrayOf(4),
        outputActivation = Activation.LINEAR,
        residualBaseGlobalIndex = globalDim,
        rng = DeterministicRng(1L),
      )
    }
    shouldThrow<IllegalArgumentException> {
      TrainableDeepSets.init(
        selfDim = selfDim,
        oppDim = oppDim,
        globalDim = globalDim,
        oppEncoderHiddenDims = intArrayOf(4),
        embDim = 4,
        valueHeadHiddenDims = intArrayOf(4),
        outputActivation = Activation.LINEAR,
        residualBaseGlobalIndex = -2,
        rng = DeterministicRng(1L),
      )
    }
  }

  @Test
  fun exportToBotModelsIsBitForBitIdenticalAndDefensivelyCopied() {
    val rng = DeterministicRng(5555L)

    // 0. Per-layer 4-way unrolled dot-product parity across all mod-4 remainders and prod widths.
    for (inDim in intArrayOf(1, 2, 3, 4, 5, 7, 25, 26, 64, 170)) {
      val outDim = 5
      val tLayer = TrainableDenseLayer.init(inDim, outDim, Activation.SILU, rng)
      for (o in 0 until outDim) tLayer.biases[o] = (rng.nextGaussian() * 0.25).toFloat()
      val dLayer = tLayer.toDenseLayer()
      val x = FloatArray(inDim) { (rng.nextGaussian() * 1.1).toFloat() }
      val preAct = FloatArray(outDim)
      val postAct = FloatArray(outDim)
      val trainInf = FloatArray(outDim)
      val denseOut = FloatArray(outDim)
      tLayer.forward(x, preAct, postAct)
      tLayer.forwardInference(x, trainInf)
      dLayer.forward(x, denseOut)
      for (o in 0 until outDim) {
        postAct[o].toRawBits() shouldBe denseOut[o].toRawBits()
        trainInf[o].toRawBits() shouldBe denseOut[o].toRawBits()
      }
    }

    // 1. TrainableMlp <-> MlpModel + .ymodel binary round-trip.
    val trainableMlp =
      TrainableMlp.init(
        layerDims = intArrayOf(6, 12, 8, 1),
        hiddenActivation = Activation.SILU,
        outputActivation = Activation.LINEAR,
        rng = rng,
      )
    val exportedMlp = trainableMlp.toMlpModel()
    val roundTrippedMlp = ExpertModelFormat.soloFromBytes(ExpertModelFormat.toBytes(exportedMlp))
    val reimportedMlp = TrainableMlp.fromMlpModel(roundTrippedMlp)

    val scratchA = FloatArray(exportedMlp.maxLayerWidth)
    val scratchB = FloatArray(exportedMlp.maxLayerWidth)
    val mlpBuf = MlpGradBuffer(trainableMlp)
    repeat(20) {
      val input = FloatArray(6) { (rng.nextGaussian() * 1.2).toFloat() }
      val trainPred = trainableMlp.predictScalar(input)
      val trainFwdPred = trainableMlp.forward(input, mlpBuf)[0]
      val botPred = exportedMlp.predictScalar(input, scratchA, scratchB)
      val decodedPred = roundTrippedMlp.predictScalar(input, scratchA, scratchB)
      val reimportedPred = reimportedMlp.predictScalar(input)

      trainPred.toRawBits() shouldBe botPred.toRawBits()
      trainFwdPred.toRawBits() shouldBe botPred.toRawBits()
      decodedPred.toRawBits() shouldBe botPred.toRawBits()
      reimportedPred.toRawBits() shouldBe botPred.toRawBits()
    }

    // Defensive copy verification: mutating trainable weights must NOT affect exported MlpModel.
    val probeIn = FloatArray(6) { 0.5f * (it + 1) }
    val beforeMut = exportedMlp.predictScalar(probeIn, scratchA, scratchB)
    trainableMlp.layers[0].weights[0] += 100f
    exportedMlp.predictScalar(probeIn, scratchA, scratchB).toRawBits() shouldBe
      beforeMut.toRawBits()

    // 2. TrainableDeepSets <-> DeepSetsValueModel + .ymodel binary round-trip across 1..5 opps.
    val trainableDs =
      TrainableDeepSets.init(
        selfDim = 5,
        oppDim = 4,
        globalDim = 3,
        oppEncoderHiddenDims = intArrayOf(8),
        embDim = 6,
        valueHeadHiddenDims = intArrayOf(10, 6),
        hiddenActivation = Activation.SILU,
        outputActivation = Activation.SIGMOID,
        rng = rng,
      )
    val exportedDs = trainableDs.toDeepSetsValueModel()
    val roundTrippedDs =
      ExpertModelFormat.multiplayerFromBytes(ExpertModelFormat.toBytes(exportedDs))
    val reimportedDs = TrainableDeepSets.fromDeepSetsValueModel(roundTrippedDs)

    val botScratch = DeepSetsScratch(exportedDs)
    val trainBuf = DeepSetsGradBuffer(trainableDs)
    for (oppCount in 1..5) {
      repeat(5) {
        val selfFeat = FloatArray(5) { (rng.nextGaussian() * 0.9).toFloat() }
        val oppFeats = Array(oppCount) { FloatArray(4) { (rng.nextGaussian() * 0.9).toFloat() } }
        val globalFeat = FloatArray(3) { (rng.nextGaussian() * 0.9).toFloat() }

        val trainPred =
          trainableDs.predictUtility(selfFeat, oppFeats, oppCount, globalFeat, trainBuf)
        val botPred =
          exportedDs.predictUtility(selfFeat, oppFeats, oppCount, globalFeat, botScratch)
        val decodedPred =
          roundTrippedDs.predictUtility(selfFeat, oppFeats, oppCount, globalFeat, botScratch)
        val reimportedPred = reimportedDs.predictUtility(selfFeat, oppFeats, oppCount, globalFeat)

        trainPred.toRawBits() shouldBe botPred.toRawBits()
        decodedPred.toRawBits() shouldBe botPred.toRawBits()
        reimportedPred.toRawBits() shouldBe botPred.toRawBits()
      }
    }

    // Defensive copy verification for DeepSets.
    val probeSelf = FloatArray(5) { 0.3f }
    val probeOpps = arrayOf(FloatArray(4) { -0.2f }, FloatArray(4) { 0.7f })
    val probeGlobal = FloatArray(3) { 0.1f }
    val beforeDsMut = exportedDs.predictUtility(probeSelf, probeOpps, 2, probeGlobal, botScratch)
    trainableDs.oppEncoder.layers[0].weights[0] += 100f
    trainableDs.valueHead.layers[0].biases[0] -= 50f
    exportedDs.predictUtility(probeSelf, probeOpps, 2, probeGlobal, botScratch).toRawBits() shouldBe
      beforeDsMut.toRawBits()
  }

  @Test
  fun multiThreadedMinibatchTrainingIsBitForBitDeterministic() {
    val pool = Executors.newFixedThreadPool(4)
    try {
      // --- 1. TrainableMlp determinism across 10 minibatches with workerCount = 4 ---
      val dataRng = DeterministicRng(8888L)
      val batchSize = 64
      val inDim = 8
      val batchesIn =
        Array(10) { Array(batchSize) { FloatArray(inDim) { (dataRng.nextGaussian()).toFloat() } } }
      val batchesTarget = Array(10) { FloatArray(batchSize) { (dataRng.nextGaussian()).toFloat() } }
      val batchesWeight =
        Array(10) { FloatArray(batchSize) { (0.25 + dataRng.nextDouble() * 1.5).toFloat() } }

      fun runMlp(workers: Int): Pair<TrainableMlp, List<MinibatchMetrics>> {
        val model =
          TrainableMlp.init(
            layerDims = intArrayOf(inDim, 24, 16, 1),
            hiddenActivation = Activation.SILU,
            outputActivation = Activation.LINEAR,
            rng = DeterministicRng(1337L),
          )
        val opt = AdamWOptimizer(weightDecay = 1e-3f, maxGradNorm = 1.0f)
        val bufs = Array(workers) { MlpGradBuffer(model) }
        val metrics =
          (0 until 10).map { step ->
            model.trainMinibatch(
              inputs = batchesIn[step],
              targets = batchesTarget[step],
              weights = batchesWeight[step],
              loss = ScalarLoss.Huber(1.0f),
              optimizer = opt,
              learningRate = 3e-3f,
              workerCount = workers,
              executor = pool,
              workerBuffers = bufs,
            )
          }
        return model to metrics
      }

      val (mlpRunA, mlpMetricsA) = runMlp(workers = 4)
      val (mlpRunB, mlpMetricsB) = runMlp(workers = 4)
      val (mlpSingle, _) = runMlp(workers = 1)

      mlpMetricsA.size shouldBe mlpMetricsB.size
      for (i in mlpMetricsA.indices) {
        mlpMetricsA[i].meanLoss.toRawBits() shouldBe mlpMetricsB[i].meanLoss.toRawBits()
        mlpMetricsA[i].gradNorm.toRawBits() shouldBe mlpMetricsB[i].gradNorm.toRawBits()
      }
      for (l in mlpRunA.layers.indices) {
        mlpRunA.layers[l].weights.contentEquals(mlpRunB.layers[l].weights).shouldBeTrue()
        mlpRunA.layers[l].biases.contentEquals(mlpRunB.layers[l].biases).shouldBeTrue()
        // Compare 4-worker parallel vs 1-worker sequential within tight Float accumulation
        // tolerance.
        for (i in mlpRunA.layers[l].weights.indices) {
          abs(mlpRunA.layers[l].weights[i] - mlpSingle.layers[l].weights[i]) shouldBeLessThan 1e-5f
        }
        for (i in mlpRunA.layers[l].biases.indices) {
          abs(mlpRunA.layers[l].biases[i] - mlpSingle.layers[l].biases[i]) shouldBeLessThan 1e-5f
        }
      }

      // --- 2. TrainableDeepSets determinism across 10 minibatches with workerCount = 4 ---
      val dsBatches =
        Array(10) {
          List(batchSize) {
            val k = 1 + dataRng.nextInt(5)
            DeepSetsSample(
              selfFeatures = FloatArray(4) { dataRng.nextGaussian().toFloat() },
              oppFeatures = Array(k) { FloatArray(3) { dataRng.nextGaussian().toFloat() } },
              oppCount = k,
              globalFeatures = FloatArray(2) { dataRng.nextGaussian().toFloat() },
              target = if (dataRng.nextDouble() < 0.5) 0f else 1f,
              weight = (0.5 + dataRng.nextDouble()).toFloat(),
            )
          }
        }

      fun runDeepSets(workers: Int): Pair<TrainableDeepSets, List<MinibatchMetrics>> {
        val model =
          TrainableDeepSets.init(
            selfDim = 4,
            oppDim = 3,
            globalDim = 2,
            oppEncoderHiddenDims = intArrayOf(12),
            embDim = 8,
            valueHeadHiddenDims = intArrayOf(16),
            hiddenActivation = Activation.SILU,
            outputActivation = Activation.SIGMOID,
            rng = DeterministicRng(2027L),
          )
        val opt = AdamWOptimizer(weightDecay = 1e-3f, maxGradNorm = 1.0f)
        val bufs = Array(workers) { DeepSetsGradBuffer(model) }
        val metrics =
          (0 until 10).map { step ->
            model.trainMinibatch(
              samples = dsBatches[step],
              loss = ScalarLoss.BceWithLogits,
              optimizer = opt,
              learningRate = 3e-3f,
              workerCount = workers,
              executor = pool,
              workerBuffers = bufs,
            )
          }
        return model to metrics
      }

      val (dsRunA, dsMetricsA) = runDeepSets(workers = 4)
      val (dsRunB, dsMetricsB) = runDeepSets(workers = 4)
      val (dsSingle, _) = runDeepSets(workers = 1)

      for (i in dsMetricsA.indices) {
        dsMetricsA[i].meanLoss.toRawBits() shouldBe dsMetricsB[i].meanLoss.toRawBits()
        dsMetricsA[i].gradNorm.toRawBits() shouldBe dsMetricsB[i].gradNorm.toRawBits()
      }
      for (l in dsRunA.allLayers.indices) {
        dsRunA.allLayers[l].weights.contentEquals(dsRunB.allLayers[l].weights).shouldBeTrue()
        dsRunA.allLayers[l].biases.contentEquals(dsRunB.allLayers[l].biases).shouldBeTrue()
        for (i in dsRunA.allLayers[l].weights.indices) {
          abs(dsRunA.allLayers[l].weights[i] - dsSingle.allLayers[l].weights[i]) shouldBeLessThan
            1e-5f
        }
        for (i in dsRunA.allLayers[l].biases.indices) {
          abs(dsRunA.allLayers[l].biases[i] - dsSingle.allLayers[l].biases[i]) shouldBeLessThan
            1e-5f
        }
      }
    } finally {
      pool.shutdownNow()
    }
  }

  @Test
  fun adamWAppliesWeightDecayOnlyToWeightsAndClipsGlobalGradNorm() {
    // 1. Zero-gradient step: weights shrink by (1 - lr * wd), biases remain bit-for-bit untouched!
    val layer =
      TrainableDenseLayer(
        inDim = 2,
        outDim = 2,
        activation = Activation.LINEAR,
        weights = floatArrayOf(2.0f, -4.0f, 1.5f, 0.5f),
        biases = floatArrayOf(3.0f, -2.5f),
      )
    val origBiases = layer.biases.copyOf()
    val opt = AdamWOptimizer(weightDecay = 0.1f, maxGradNorm = 1.0f)
    val lr = 0.05f
    val zeroNorm =
      opt.step(
        layers = listOf(layer),
        gradW = arrayOf(FloatArray(4)),
        gradB = arrayOf(FloatArray(2)),
        learningRate = lr,
      )
    zeroNorm shouldBe 0f
    opt.stepCount shouldBe 1L

    val expectedDecay = 1.0 - lr.toDouble() * 0.1
    abs(layer.weights[0] - (2.0 * expectedDecay).toFloat()) shouldBeLessThan 1e-6f
    abs(layer.weights[1] - (-4.0 * expectedDecay).toFloat()) shouldBeLessThan 1e-6f
    layer.biases[0].toRawBits() shouldBe origBiases[0].toRawBits()
    layer.biases[1].toRawBits() shouldBe origBiases[1].toRawBits()

    // 2. Global gradient clipping across 2 layers: verify returned pre-clip norm and exact clipped
    // first moment `m = (1 - beta1) * g_clipped`.
    val l1 = TrainableDenseLayer(1, 1, Activation.LINEAR, floatArrayOf(1f), floatArrayOf(1f))
    val l2 = TrainableDenseLayer(1, 1, Activation.LINEAR, floatArrayOf(1f), floatArrayOf(1f))
    val clipOpt = AdamWOptimizer(beta1 = 0.9f, beta2 = 0.999f, weightDecay = 0f, maxGradNorm = 2.0f)
    // Raw gradients: [3, 4, 0, 0] -> L2 norm = 5.0; clipped to norm 2.0 -> [1.2, 1.6, 0, 0].
    val preClipNorm =
      clipOpt.step(
        layers = listOf(l1, l2),
        gradW = arrayOf(floatArrayOf(3f), floatArrayOf(0f)),
        gradB = arrayOf(floatArrayOf(4f), floatArrayOf(0f)),
        learningRate = 0.01f,
      )
    abs(preClipNorm - 5.0f) shouldBeLessThan 1e-5f
    abs(l1.mW[0] - 0.1f * 1.2f) shouldBeLessThan 1e-6f
    abs(l1.mB[0] - 0.1f * 1.6f) shouldBeLessThan 1e-6f

    // 3. Cosine learning rate schedule with warmup.
    val maxLr = 1e-2f
    val minLr = 1e-4f
    abs(cosineLearningRate(0, 100, maxLr, minLr, warmupSteps = 10) - 1e-3f) shouldBeLessThan 1e-7f
    abs(cosineLearningRate(9, 100, maxLr, minLr, warmupSteps = 10) - maxLr) shouldBeLessThan 1e-7f
    abs(cosineLearningRate(10, 100, maxLr, minLr, warmupSteps = 10) - maxLr) shouldBeLessThan 1e-7f
    abs(
      cosineLearningRate(55, 100, maxLr, minLr, warmupSteps = 10) - 0.5f * (maxLr + minLr),
    ) shouldBeLessThan 1e-6f
    abs(cosineLearningRate(100, 100, maxLr, minLr, warmupSteps = 10) - minLr) shouldBeLessThan 1e-7f
    abs(cosineLearningRate(150, 100, maxLr, minLr, warmupSteps = 10) - minLr) shouldBeLessThan 1e-7f
  }

  @Test
  fun mlpConvergesOnNonlinearSyntheticFunctionFast() {
    val startNanos = System.nanoTime()
    val dataRng = DeterministicRng(314159L)
    val sampleCount = 256
    val inputs =
      Array(sampleCount) {
        floatArrayOf(
          (dataRng.nextDouble() * 2.0 - 1.0).toFloat() * 1.5f,
          (dataRng.nextDouble() * 2.0 - 1.0).toFloat() * 1.5f,
        )
      }
    val targets =
      FloatArray(sampleCount) { i ->
        val x0 = inputs[i][0].toDouble()
        val x1 = inputs[i][1].toDouble()
        (sin(x0) * cos(x1) + 0.4 * x0 * x1).toFloat()
      }

    val mlp =
      TrainableMlp.init(
        layerDims = intArrayOf(2, 32, 32, 1),
        hiddenActivation = Activation.SILU,
        outputActivation = Activation.LINEAR,
        rng = DeterministicRng(271828L),
      )
    val optimizer = AdamWOptimizer(weightDecay = 1e-4f, maxGradNorm = 2.0f)
    val shuffleRng = DeterministicRng(9001L)
    val indices = IntArray(sampleCount) { it }
    val buffers = Array(1) { MlpGradBuffer(mlp) }

    val epochs = 80
    val batchSize = 32
    val stepsPerEpoch = sampleCount / batchSize
    val totalSteps = epochs * stepsPerEpoch
    var step = 0
    for (epoch in 0 until epochs) {
      shuffleRng.shuffle(indices)
      var offset = 0
      while (offset < sampleCount) {
        val lr =
          cosineLearningRate(step, totalSteps, maxLr = 1.5e-2f, minLr = 5e-4f, warmupSteps = 10)
        mlp.trainMinibatch(
          inputs = inputs,
          targets = targets,
          loss = ScalarLoss.Mse,
          optimizer = optimizer,
          learningRate = lr,
          workerCount = 1,
          workerBuffers = buffers,
          indices = indices,
          batchStart = offset,
          batchSize = batchSize,
        )
        offset += batchSize
        step += 1
      }
    }

    var mseSum = 0.0
    for (i in 0 until sampleCount) {
      val diff = mlp.predictScalar(inputs[i]).toDouble() - targets[i].toDouble()
      mseSum += diff * diff
    }
    val finalMse = mseSum / sampleCount
    val elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L
    println("Synthetic nonlinear MLP convergence: finalMse=$finalMse in ${elapsedMs}ms")
    finalMse shouldBeLessThan 0.01
    (elapsedMs < 2_000L).shouldBeTrue()
  }

  @Test
  fun deepSetsConvergesOnPermutationInvariantMaxVsThresholdTaskFast() {
    val startNanos = System.nanoTime()
    val dataRng = DeterministicRng(602214L)

    fun makeSample(): DeepSetsSample {
      val oppCount = 1 + dataRng.nextInt(5)
      val selfThreshold = (dataRng.nextDouble() * 2.0 - 1.0).toFloat()
      val oppFeats =
        Array(oppCount) {
          floatArrayOf(
            (dataRng.nextDouble() * 2.0 - 1.0).toFloat(),
            (dataRng.nextDouble() * 2.0 - 1.0).toFloat(),
          )
        }
      // Label is 1 iff max_k (opp_k[0] + 0.5 * opp_k[1]) > selfThreshold (strictly
      // permutation-invariant).
      var maxThreat = Float.NEGATIVE_INFINITY
      for (k in 0 until oppCount) {
        val threat = oppFeats[k][0] + 0.5f * oppFeats[k][1]
        if (threat > maxThreat) maxThreat = threat
      }
      val label = if (maxThreat > selfThreshold) 1f else 0f
      return DeepSetsSample(
        selfFeatures = floatArrayOf(selfThreshold),
        oppFeatures = oppFeats,
        oppCount = oppCount,
        globalFeatures = floatArrayOf(oppCount / 5f),
        target = label,
      )
    }

    val trainSamples = List(512) { makeSample() }
    val evalSamples = List(200) { makeSample() }

    val model =
      TrainableDeepSets.init(
        selfDim = 1,
        oppDim = 2,
        globalDim = 1,
        oppEncoderHiddenDims = intArrayOf(12),
        embDim = 8,
        valueHeadHiddenDims = intArrayOf(16),
        hiddenActivation = Activation.SILU,
        outputActivation = Activation.SIGMOID,
        rng = DeterministicRng(161803L),
      )
    val optimizer = AdamWOptimizer(weightDecay = 1e-4f, maxGradNorm = 2.0f)
    val shuffleRng = DeterministicRng(54321L)
    val indices = IntArray(trainSamples.size) { it }
    val buffers = Array(1) { DeepSetsGradBuffer(model) }

    val epochs = 35
    val batchSize = 32
    val totalSteps = epochs * (trainSamples.size / batchSize)
    var step = 0
    for (epoch in 0 until epochs) {
      shuffleRng.shuffle(indices)
      var offset = 0
      while (offset < trainSamples.size) {
        val lr =
          cosineLearningRate(step, totalSteps, maxLr = 1.5e-2f, minLr = 1e-3f, warmupSteps = 10)
        model.trainMinibatch(
          samples = trainSamples,
          loss = ScalarLoss.BceWithLogits,
          optimizer = optimizer,
          learningRate = lr,
          workerCount = 1,
          workerBuffers = buffers,
          indices = indices,
          batchStart = offset,
          batchSize = batchSize,
        )
        offset += batchSize
        step += 1
      }
    }

    val evalBuf = DeepSetsGradBuffer(model)
    var correct = 0
    for (s in evalSamples) {
      val prob =
        model.predictUtility(s.selfFeatures, s.oppFeatures, s.oppCount, s.globalFeatures, evalBuf)
      val predLabel = if (prob >= 0.5f) 1f else 0f
      if (predLabel == s.target) correct += 1

      // Also verify permutation invariance on reversed opponent order!
      if (s.oppCount > 1) {
        val reversed = Array(s.oppCount) { i -> s.oppFeatures[s.oppCount - 1 - i] }
        val revProb =
          model.predictUtility(s.selfFeatures, reversed, s.oppCount, s.globalFeatures, evalBuf)
        abs(prob - revProb) shouldBeLessThan 1e-5f
      }
    }
    val accuracy = correct.toDouble() / evalSamples.size.toDouble()
    val elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L
    println("Synthetic DeepSets max-vs-threshold convergence: accuracy=$accuracy in ${elapsedMs}ms")
    (accuracy > 0.95).shouldBeTrue()
    (elapsedMs < 2_000L).shouldBeTrue()
  }

  @Test
  fun denseLayerInitFollowsHeAndXavierScalingWithZeroBiases() {
    val inDim = 100
    val outDim = 50
    val rng = DeterministicRng(77777L)
    for (act in Activation.entries) {
      val layer = TrainableDenseLayer.init(inDim, outDim, act, rng)
      layer.biases.all { it == 0f }.shouldBeTrue()
      val expectedStd =
        when (act) {
          Activation.RELU,
          Activation.SILU -> sqrt(2.0 / inDim.toDouble())
          Activation.LINEAR,
          Activation.TANH,
          Activation.SIGMOID -> sqrt(2.0 / (inDim + outDim).toDouble())
        }
      var sum = 0.0
      var sumSq = 0.0
      for (w in layer.weights) {
        sum += w.toDouble()
        sumSq += w.toDouble() * w.toDouble()
      }
      val mean = sum / layer.weights.size
      val empiricalStd = sqrt(sumSq / layer.weights.size - mean * mean)
      abs(mean) shouldBeLessThan 0.02
      abs(empiricalStd - expectedStd) / expectedStd shouldBeLessThan 0.08
    }
  }

  @Test
  fun extremeLogitsBceWithLogitsProducesExactFiniteGradientsThroughSigmoidOutput() {
    // Force final layer pre-activation logit to +50f (sigmoid saturates to 1.0f in Float32)
    // and target = 0f -> naive dL/dp * sigmoid'(z) would yield Inf * 0 = NaN, whereas fused
    // skipOutputActivationDeriv yields exact finite gradient dL/dz = +1.0f!
    val mlp =
      TrainableMlp(
        listOf(
          TrainableDenseLayer(
            inDim = 2,
            outDim = 2,
            activation = Activation.SILU,
            weights = floatArrayOf(1f, 0f, 0f, 1f),
            biases = floatArrayOf(0f, 0f),
          ),
          TrainableDenseLayer(
            inDim = 2,
            outDim = 1,
            activation = Activation.SIGMOID,
            weights = floatArrayOf(1f, 1f),
            biases = floatArrayOf(50f),
          ),
        ),
      )
    val buf = MlpGradBuffer(mlp)
    val lossPos =
      mlp.accumulateScalarSample(
        input = floatArrayOf(1f, -1f),
        target = 0f,
        sampleWeight = 1f,
        loss = ScalarLoss.BceWithLogits,
        buffer = buf,
      )
    lossPos.isFinite().shouldBeTrue()
    // Sigmoid saturates to exact 1.0f in Float32, yet BCE-with-logits remains exact & finite!
    buf.postActs[1][0] shouldBe 1.0f
    abs(lossPos - buf.preActs[1][0].toDouble()) shouldBeLessThan 1e-4
    // Final bias gradient must be exact sigmoid(50) - 0 = 1.0f, and layer 0 gradients must be
    // finite & non-zero!
    abs(buf.gradB[1][0] - 1f) shouldBeLessThan 1e-5f
    buf.gradW[0].all { it.isFinite() }.shouldBeTrue()
    buf.gradB[0].all { it.isFinite() }.shouldBeTrue()
    (abs(buf.gradB[0][0]) > 0.1f).shouldBeTrue()

    // Same extreme-logit test (-50f, target = 1f) through TrainableDeepSets into oppEncoder.
    val ds =
      TrainableDeepSets(
        oppEncoder =
          TrainableMlp(
            listOf(
              TrainableDenseLayer(
                inDim = 2,
                outDim = 2,
                activation = Activation.SILU,
                weights = floatArrayOf(1f, 0.5f, -0.5f, 1f),
                biases = floatArrayOf(0.1f, -0.1f),
              ),
            ),
          ),
        valueHead =
          TrainableMlp(
            listOf(
              TrainableDenseLayer(
                inDim = 6,
                outDim = 1,
                activation = Activation.SIGMOID,
                weights = floatArrayOf(0.5f, 1f, 1f, 1f, 1f, 0.5f),
                biases = floatArrayOf(-120f),
              ),
            ),
          ),
        selfDim = 1,
        oppDim = 2,
        globalDim = 1,
      )
    val dsBuf = DeepSetsGradBuffer(ds)
    val dsSample =
      DeepSetsSample(
        selfFeatures = floatArrayOf(0.2f),
        oppFeatures = arrayOf(floatArrayOf(0.5f, 0.3f), floatArrayOf(-0.4f, 0.8f)),
        oppCount = 2,
        globalFeatures = floatArrayOf(0.4f),
        target = 1f,
      )
    val dsLoss = ds.accumulateSample(dsSample, ScalarLoss.BceWithLogits, dsBuf)
    dsLoss.isFinite().shouldBeTrue()
    dsBuf.headBuffer.postActs[0][0] shouldBe 0.0f
    abs(dsLoss - (-dsBuf.headBuffer.preActs[0][0].toDouble())) shouldBeLessThan 1e-4
    abs(dsBuf.headBuffer.gradB[0][0] - (-1f)) shouldBeLessThan 1e-5f
    dsBuf.oppGradW[0].all { it.isFinite() }.shouldBeTrue()
    dsBuf.oppGradB[0].all { it.isFinite() }.shouldBeTrue()
    (abs(dsBuf.oppGradB[0][0]) > 0.1f).shouldBeTrue()
  }

  @Test
  fun edgeCasesValidationAndOwnedExecutorPoolWorkCleanly() {
    val rng = DeterministicRng(4040L)
    val mlp =
      TrainableMlp.init(
        layerDims = intArrayOf(3, 6, 1),
        hiddenActivation = Activation.SILU,
        outputActivation = Activation.LINEAR,
        rng = rng,
      )
    val inputs = Array(5) { FloatArray(3) { rng.nextGaussian().toFloat() } }
    val targets = FloatArray(5) { rng.nextGaussian().toFloat() }

    // 1. Zero-weight minibatch skips optimizer update cleanly without NaN.
    val optZero = AdamWOptimizer()
    val weightsBefore = mlp.layers[0].weights.copyOf()
    val zeroMetrics =
      mlp.trainMinibatch(
        inputs = inputs,
        targets = targets,
        weights = FloatArray(5) { 0f },
        loss = ScalarLoss.Mse,
        optimizer = optZero,
        learningRate = 1e-2f,
        workerCount = 2,
      )
    zeroMetrics.meanLoss shouldBe 0f
    zeroMetrics.gradNorm shouldBe 0f
    zeroMetrics.weightSum shouldBe 0.0
    optZero.stepCount shouldBe 0L
    mlp.layers[0].weights.contentEquals(weightsBefore).shouldBeTrue()

    // 2. Owned executor (executor = null) + workerCount > batchSize + indices slicing parity.
    val modelA =
      TrainableMlp.init(
        intArrayOf(3, 8, 1),
        Activation.SILU,
        Activation.LINEAR,
        DeterministicRng(11L),
      )
    val modelB =
      TrainableMlp.init(
        intArrayOf(3, 8, 1),
        Activation.SILU,
        Activation.LINEAR,
        DeterministicRng(11L),
      )
    val indices = intArrayOf(4, 1, 3, 0, 2)
    val slicedInputs = arrayOf(inputs[1], inputs[3], inputs[0])
    val slicedTargets = floatArrayOf(targets[1], targets[3], targets[0])
    val mA =
      modelA.trainMinibatch(
        inputs = inputs,
        targets = targets,
        loss = ScalarLoss.Mse,
        optimizer = AdamWOptimizer(),
        learningRate = 1e-2f,
        workerCount = 8, // > batchSize (3)
        executor = null, // owned internal executor
        indices = indices,
        batchStart = 1,
        batchSize = 3,
      )
    val mB =
      modelB.trainMinibatch(
        inputs = slicedInputs,
        targets = slicedTargets,
        loss = ScalarLoss.Mse,
        optimizer = AdamWOptimizer(),
        learningRate = 1e-2f,
        workerCount = 8,
        executor = null,
      )
    mA.meanLoss.toRawBits() shouldBe mB.meanLoss.toRawBits()
    mA.gradNorm.toRawBits() shouldBe mB.gradNorm.toRawBits()
    for (l in modelA.layers.indices) {
      modelA.layers[l].weights.contentEquals(modelB.layers[l].weights).shouldBeTrue()
      modelA.layers[l].biases.contentEquals(modelB.layers[l].biases).shouldBeTrue()
    }

    // 3. Invalid configurations are rejected cleanly.
    val reluOutMlp =
      TrainableMlp.init(intArrayOf(3, 4, 1), Activation.RELU, Activation.RELU, DeterministicRng(1L))
    shouldThrow<IllegalArgumentException> {
      reluOutMlp.trainMinibatch(
        inputs = inputs,
        targets = targets,
        loss = ScalarLoss.BceWithLogits,
        optimizer = AdamWOptimizer(),
        learningRate = 1e-2f,
      )
    }

    // Duplicate worker buffers must be rejected.
    val dupBuf = MlpGradBuffer(mlp)
    shouldThrow<IllegalArgumentException> {
      mlp.trainMinibatch(
        inputs = inputs,
        targets = targets,
        loss = ScalarLoss.Mse,
        optimizer = AdamWOptimizer(),
        learningRate = 1e-2f,
        workerCount = 2,
        workerBuffers = arrayOf(dupBuf, dupBuf),
      )
    }

    // DeepSets rejects non-SIGMOID/LINEAR final activation and out-of-range oppCount.
    shouldThrow<IllegalArgumentException> {
      TrainableDeepSets.init(
        selfDim = 2,
        oppDim = 2,
        globalDim = 1,
        oppEncoderHiddenDims = intArrayOf(4),
        embDim = 3,
        valueHeadHiddenDims = intArrayOf(4),
        outputActivation = Activation.TANH,
        rng = DeterministicRng(2L),
      )
    }
    shouldThrow<IllegalArgumentException> {
      DeepSetsSample(
        selfFeatures = floatArrayOf(0f),
        oppFeatures = emptyArray(),
        oppCount = 0,
        globalFeatures = floatArrayOf(0f),
        target = 0f,
      )
    }
    shouldThrow<IllegalArgumentException> {
      DeepSetsSample(
        selfFeatures = floatArrayOf(0f),
        oppFeatures = Array(6) { floatArrayOf(0f) },
        oppCount = 6,
        globalFeatures = floatArrayOf(0f),
        target = 0f,
      )
    }
  }

  @Test
  fun subnormalAndExtremeWeightSumsTrainCleanlyInDoubleGradScale() {
    // 1. Subnormal weight sum (~1e-40f): (1.0 / weightSum) overflows Float32 to Infinity,
    //    but remains exact and finite in Double.
    val subMlp =
      TrainableMlp(
        listOf(
          TrainableDenseLayer(
            inDim = 2,
            outDim = 2,
            activation = Activation.SILU,
            weights = floatArrayOf(0.5f, -0.4f, 0.3f, 0.6f),
            biases = floatArrayOf(0.1f, -0.1f),
          ),
          TrainableDenseLayer(
            inDim = 2,
            outDim = 1,
            activation = Activation.LINEAR,
            weights = floatArrayOf(0.7f, -0.5f),
            biases = floatArrayOf(0.2f),
          ),
        ),
      )
    val subMlpBefore = subMlp.layers.last().biases.copyOf()
    val subMlpOpt = AdamWOptimizer(weightDecay = 1e-3f, maxGradNorm = 1.0f)
    val subInputs = arrayOf(floatArrayOf(1.0f, -0.5f), floatArrayOf(-0.8f, 1.2f))
    val subTargets = floatArrayOf(2.5f, -1.5f)
    val subMlpMetrics =
      subMlp.trainMinibatch(
        inputs = subInputs,
        targets = subTargets,
        weights = floatArrayOf(5e-41f, 5e-41f),
        loss = ScalarLoss.Mse,
        optimizer = subMlpOpt,
        learningRate = 1e-2f,
      )
    subMlpOpt.stepCount shouldBe 1L
    subMlpMetrics.meanLoss.isFinite().shouldBeTrue()
    (subMlpMetrics.meanLoss > 0f).shouldBeTrue()
    subMlpMetrics.gradNorm.isFinite().shouldBeTrue()
    (subMlpMetrics.gradNorm > 0f).shouldBeTrue()
    (subMlpMetrics.weightSum > 0.0).shouldBeTrue()
    for (layer in subMlp.layers) {
      layer.weights.all { it.isFinite() }.shouldBeTrue()
      layer.biases.all { it.isFinite() }.shouldBeTrue()
    }
    (subMlp.layers.last().biases[0] != subMlpBefore[0]).shouldBeTrue()

    val subDs =
      TrainableDeepSets.init(
        selfDim = 2,
        oppDim = 2,
        globalDim = 1,
        oppEncoderHiddenDims = intArrayOf(4),
        embDim = 3,
        valueHeadHiddenDims = intArrayOf(4),
        hiddenActivation = Activation.SILU,
        outputActivation = Activation.LINEAR,
        rng = DeterministicRng(7101L),
      )
    val subDsOpt = AdamWOptimizer(weightDecay = 1e-3f, maxGradNorm = 1.0f)
    val subDsSamples =
      listOf(
        DeepSetsSample(
          selfFeatures = floatArrayOf(0.8f, -0.6f),
          oppFeatures = arrayOf(floatArrayOf(0.5f, 0.7f), floatArrayOf(-0.3f, 0.9f)),
          oppCount = 2,
          globalFeatures = floatArrayOf(0.4f),
          target = 2.0f,
          weight = 5e-41f,
        ),
        DeepSetsSample(
          selfFeatures = floatArrayOf(-0.7f, 0.5f),
          oppFeatures = arrayOf(floatArrayOf(-0.4f, 0.6f)),
          oppCount = 1,
          globalFeatures = floatArrayOf(-0.2f),
          target = -1.5f,
          weight = 5e-41f,
        ),
      )
    val subDsMetrics =
      subDs.trainMinibatch(
        samples = subDsSamples,
        loss = ScalarLoss.Mse,
        optimizer = subDsOpt,
        learningRate = 1e-2f,
      )
    subDsOpt.stepCount shouldBe 1L
    subDsMetrics.meanLoss.isFinite().shouldBeTrue()
    (subDsMetrics.meanLoss > 0f).shouldBeTrue()
    subDsMetrics.gradNorm.isFinite().shouldBeTrue()
    (subDsMetrics.gradNorm > 0f).shouldBeTrue()
    for (layer in subDs.allLayers) {
      layer.weights.all { it.isFinite() }.shouldBeTrue()
      layer.biases.all { it.isFinite() }.shouldBeTrue()
    }

    // 2. Extreme positive weight sum (Float.MAX_VALUE * 2 across samples):
    //    weightSum exceeds Float.MAX_VALUE, yet Double gradScale stays exact and normal.
    val hugeMlp =
      TrainableMlp(
        listOf(
          TrainableDenseLayer(
            inDim = 2,
            outDim = 2,
            activation = Activation.SILU,
            weights = floatArrayOf(0.2f, -0.15f, 0.1f, 0.25f),
            biases = floatArrayOf(0.05f, -0.05f),
          ),
          TrainableDenseLayer(
            inDim = 2,
            outDim = 1,
            activation = Activation.LINEAR,
            weights = floatArrayOf(0.2f, -0.15f),
            biases = floatArrayOf(0.0f),
          ),
        ),
      )
    val hugeMlpOpt = AdamWOptimizer(weightDecay = 1e-3f, maxGradNorm = 1.0f)
    val hugeInputs = arrayOf(floatArrayOf(0.3f, -0.2f), floatArrayOf(-0.25f, 0.35f))
    val hugeTargets = floatArrayOf(1.5f, -1.5f)
    val hugeMlpMetrics =
      hugeMlp.trainMinibatch(
        inputs = hugeInputs,
        targets = hugeTargets,
        weights = floatArrayOf(Float.MAX_VALUE, Float.MAX_VALUE),
        loss = ScalarLoss.Huber(delta = 0.25f),
        optimizer = hugeMlpOpt,
        learningRate = 1e-2f,
      )
    hugeMlpOpt.stepCount shouldBe 1L
    hugeMlpMetrics.weightSum shouldBe Float.MAX_VALUE.toDouble() * 2.0
    hugeMlpMetrics.meanLoss.isFinite().shouldBeTrue()
    (hugeMlpMetrics.meanLoss > 0f).shouldBeTrue()
    hugeMlpMetrics.gradNorm.isFinite().shouldBeTrue()
    (hugeMlpMetrics.gradNorm > 0f).shouldBeTrue()
    for (layer in hugeMlp.layers) {
      layer.weights.all { it.isFinite() }.shouldBeTrue()
      layer.biases.all { it.isFinite() }.shouldBeTrue()
    }

    val hugeDs =
      TrainableDeepSets(
        oppEncoder =
          TrainableMlp(
            listOf(
              TrainableDenseLayer(
                inDim = 2,
                outDim = 2,
                activation = Activation.SILU,
                weights = floatArrayOf(0.2f, -0.1f, 0.15f, 0.2f),
                biases = floatArrayOf(0.0f, 0.0f),
              ),
            ),
          ),
        valueHead =
          TrainableMlp(
            listOf(
              TrainableDenseLayer(
                inDim = 6,
                outDim = 1,
                activation = Activation.LINEAR,
                weights = floatArrayOf(0.15f, 0.1f, -0.1f, 0.1f, -0.1f, 0.15f),
                biases = floatArrayOf(0.0f),
              ),
            ),
          ),
        selfDim = 1,
        oppDim = 2,
        globalDim = 1,
      )
    val hugeDsOpt = AdamWOptimizer(weightDecay = 1e-3f, maxGradNorm = 1.0f)
    val hugeDsSamples =
      listOf(
        DeepSetsSample(
          selfFeatures = floatArrayOf(0.25f),
          oppFeatures = arrayOf(floatArrayOf(0.2f, -0.15f), floatArrayOf(-0.1f, 0.3f)),
          oppCount = 2,
          globalFeatures = floatArrayOf(0.2f),
          target = 1.5f,
          weight = Float.MAX_VALUE,
        ),
        DeepSetsSample(
          selfFeatures = floatArrayOf(-0.2f),
          oppFeatures = arrayOf(floatArrayOf(-0.25f, 0.1f)),
          oppCount = 1,
          globalFeatures = floatArrayOf(-0.15f),
          target = -1.5f,
          weight = Float.MAX_VALUE,
        ),
      )
    val hugeDsMetrics =
      hugeDs.trainMinibatch(
        samples = hugeDsSamples,
        loss = ScalarLoss.Huber(delta = 0.25f),
        optimizer = hugeDsOpt,
        learningRate = 1e-2f,
      )
    hugeDsOpt.stepCount shouldBe 1L
    hugeDsMetrics.weightSum shouldBe Float.MAX_VALUE.toDouble() * 2.0
    hugeDsMetrics.meanLoss.isFinite().shouldBeTrue()
    (hugeDsMetrics.meanLoss > 0f).shouldBeTrue()
    hugeDsMetrics.gradNorm.isFinite().shouldBeTrue()
    (hugeDsMetrics.gradNorm > 0f).shouldBeTrue()
    for (layer in hugeDs.allLayers) {
      layer.weights.all { it.isFinite() }.shouldBeTrue()
      layer.biases.all { it.isFinite() }.shouldBeTrue()
    }

    // 3. Direct AdamWOptimizer.step Double gradScale avoids Float underflow-to-0 and
    //    overflow-to-Infinity, while Float overload delegates cleanly.
    val tinyScaleLayer =
      TrainableDenseLayer(1, 1, Activation.LINEAR, floatArrayOf(1.0f), floatArrayOf(0.0f))
    val tinyScaleOpt = AdamWOptimizer(weightDecay = 0f, maxGradNorm = 0f)
    // 1e-46 underflows to 0.0f in Float32, but stays exact in Double: 1e38 * 1e-46 = 1e-8.
    val tinyGradNorm =
      tinyScaleOpt.step(
        layers = listOf(tinyScaleLayer),
        gradW = arrayOf(floatArrayOf(1e38f)),
        gradB = arrayOf(floatArrayOf(0f)),
        learningRate = 1e-2f,
        gradScale = 1e-46,
      )
    tinyGradNorm.isFinite().shouldBeTrue()
    abs(tinyGradNorm - 1e-8f) shouldBeLessThan 1e-12f
    (tinyScaleLayer.weights[0] < 1.0f).shouldBeTrue()

    val floatOverloadLayer =
      TrainableDenseLayer(1, 1, Activation.LINEAR, floatArrayOf(1.0f), floatArrayOf(0.0f))
    val floatOverloadOpt = AdamWOptimizer(weightDecay = 0f, maxGradNorm = 0f)
    val floatOverloadNorm =
      floatOverloadOpt.step(
        layers = listOf(floatOverloadLayer),
        gradW = arrayOf(floatArrayOf(4.0f)),
        gradB = arrayOf(floatArrayOf(0.0f)),
        learningRate = 1e-2f,
        gradScale = 0.25f,
      )
    abs(floatOverloadNorm - 1.0f) shouldBeLessThan 1e-6f

    shouldThrow<IllegalArgumentException> {
      floatOverloadOpt.step(
        layers = listOf(floatOverloadLayer),
        gradW = arrayOf(floatArrayOf(1.0f)),
        gradB = arrayOf(floatArrayOf(0.0f)),
        learningRate = 1e-2f,
        gradScale = Double.POSITIVE_INFINITY,
      )
    }
    shouldThrow<IllegalArgumentException> {
      floatOverloadOpt.step(
        layers = listOf(floatOverloadLayer),
        gradW = arrayOf(floatArrayOf(1.0f)),
        gradB = arrayOf(floatArrayOf(0.0f)),
        learningRate = 1e-2f,
        gradScale = -1.0,
      )
    }
  }

  @Test
  fun zeroWeightSampleWithExtremeTargetDoesNotPoisonMeanLossAndPreservesPreconditions() {
    val dataRng = DeterministicRng(9191L)

    // 1. TrainableMlp: mixed batch with zero-weight extreme target (1e20f under MSE -> Inf^2)
    //    matches the omitted-sample batch bit-for-bit without NaN poisoning.
    val cleanInputs = Array(4) { FloatArray(3) { dataRng.nextGaussian().toFloat() } }
    val cleanTargets = FloatArray(4) { dataRng.nextGaussian().toFloat() }
    val cleanWeights = floatArrayOf(1.0f, 0.5f, 2.0f, 1.5f)

    val mixedInputs =
      arrayOf(
        cleanInputs[0],
        cleanInputs[1],
        floatArrayOf(0.5f, -0.5f, 0.25f),
        cleanInputs[2],
        cleanInputs[3],
      )
    val mixedTargets =
      floatArrayOf(cleanTargets[0], cleanTargets[1], 1e20f, cleanTargets[2], cleanTargets[3])
    val mixedWeights =
      floatArrayOf(cleanWeights[0], cleanWeights[1], 0f, cleanWeights[2], cleanWeights[3])

    val mlpClean =
      TrainableMlp.init(
        layerDims = intArrayOf(3, 8, 1),
        hiddenActivation = Activation.SILU,
        outputActivation = Activation.LINEAR,
        rng = DeterministicRng(1234L),
      )
    val mlpMixed =
      TrainableMlp.init(
        layerDims = intArrayOf(3, 8, 1),
        hiddenActivation = Activation.SILU,
        outputActivation = Activation.LINEAR,
        rng = DeterministicRng(1234L),
      )
    val mlpMixedParallel =
      TrainableMlp.init(
        layerDims = intArrayOf(3, 8, 1),
        hiddenActivation = Activation.SILU,
        outputActivation = Activation.LINEAR,
        rng = DeterministicRng(1234L),
      )

    val cleanMetrics =
      mlpClean.trainMinibatch(
        inputs = cleanInputs,
        targets = cleanTargets,
        weights = cleanWeights,
        loss = ScalarLoss.Mse,
        optimizer = AdamWOptimizer(weightDecay = 1e-3f),
        learningRate = 1e-2f,
        workerCount = 1,
      )
    val mixedMetrics =
      mlpMixed.trainMinibatch(
        inputs = mixedInputs,
        targets = mixedTargets,
        weights = mixedWeights,
        loss = ScalarLoss.Mse,
        optimizer = AdamWOptimizer(weightDecay = 1e-3f),
        learningRate = 1e-2f,
        workerCount = 1,
      )
    val parallelMetrics =
      mlpMixedParallel.trainMinibatch(
        inputs = mixedInputs,
        targets = mixedTargets,
        weights = mixedWeights,
        loss = ScalarLoss.Mse,
        optimizer = AdamWOptimizer(weightDecay = 1e-3f),
        learningRate = 1e-2f,
        workerCount = 2,
      )

    mixedMetrics.meanLoss.isFinite().shouldBeTrue()
    mixedMetrics.meanLoss.toRawBits() shouldBe cleanMetrics.meanLoss.toRawBits()
    mixedMetrics.gradNorm.toRawBits() shouldBe cleanMetrics.gradNorm.toRawBits()
    mixedMetrics.weightSum shouldBe cleanMetrics.weightSum
    parallelMetrics.meanLoss.isFinite().shouldBeTrue()
    abs(parallelMetrics.meanLoss - cleanMetrics.meanLoss) shouldBeLessThan 1e-5f
    for (l in mlpClean.layers.indices) {
      mlpMixed.layers[l].weights.contentEquals(mlpClean.layers[l].weights).shouldBeTrue()
      mlpMixed.layers[l].biases.contentEquals(mlpClean.layers[l].biases).shouldBeTrue()
    }

    // Zero-weight sample still enforces all preconditions on TrainableMlp.accumulateScalarSample.
    val validBuf = MlpGradBuffer(mlpClean)
    val wrongBuf =
      MlpGradBuffer(
        TrainableMlp.init(intArrayOf(4, 2, 1), Activation.SILU, Activation.LINEAR, dataRng),
      )
    val reluOutMlp =
      TrainableMlp.init(intArrayOf(3, 4, 1), Activation.RELU, Activation.RELU, dataRng)
    val multiOutMlp =
      TrainableMlp.init(intArrayOf(3, 4, 2), Activation.SILU, Activation.LINEAR, dataRng)
    shouldThrow<IllegalArgumentException> {
      mlpClean.accumulateScalarSample(cleanInputs[0], Float.NaN, 0f, ScalarLoss.Mse, validBuf)
    }
    shouldThrow<IllegalArgumentException> {
      mlpClean.accumulateScalarSample(floatArrayOf(1f), 0f, 0f, ScalarLoss.Mse, validBuf)
    }
    shouldThrow<IllegalArgumentException> {
      mlpClean.accumulateScalarSample(cleanInputs[0], 0f, 0f, ScalarLoss.Mse, wrongBuf)
    }
    shouldThrow<IllegalArgumentException> {
      reluOutMlp.accumulateScalarSample(
        cleanInputs[0],
        0f,
        0f,
        ScalarLoss.BceWithLogits,
        MlpGradBuffer(reluOutMlp),
      )
    }
    shouldThrow<IllegalArgumentException> {
      multiOutMlp.accumulateScalarSample(
        cleanInputs[0],
        0f,
        0f,
        ScalarLoss.Mse,
        MlpGradBuffer(multiOutMlp),
      )
    }

    // 2. TrainableDeepSets: mixed batch with zero-weight extreme target (1e20f) matches
    //    omitted-sample batch bit-for-bit without NaN poisoning.
    val cleanDsSamples =
      List(4) { idx ->
        val k = 1 + (idx % 3)
        DeepSetsSample(
          selfFeatures = FloatArray(3) { dataRng.nextGaussian().toFloat() },
          oppFeatures = Array(k) { FloatArray(2) { dataRng.nextGaussian().toFloat() } },
          oppCount = k,
          globalFeatures = FloatArray(2) { dataRng.nextGaussian().toFloat() },
          target = dataRng.nextGaussian().toFloat(),
          weight = cleanWeights[idx],
        )
      }
    val zeroWeightExtremeSample =
      DeepSetsSample(
        selfFeatures = floatArrayOf(0.1f, 0.2f, 0.3f),
        oppFeatures = arrayOf(floatArrayOf(0.4f, -0.5f), floatArrayOf(-0.2f, 0.6f)),
        oppCount = 2,
        globalFeatures = floatArrayOf(0.1f, -0.1f),
        target = 1e20f,
        weight = 0f,
      )
    val mixedDsSamples =
      listOf(
        cleanDsSamples[0],
        cleanDsSamples[1],
        zeroWeightExtremeSample,
        cleanDsSamples[2],
        cleanDsSamples[3],
      )

    val dsClean =
      TrainableDeepSets.init(
        selfDim = 3,
        oppDim = 2,
        globalDim = 2,
        oppEncoderHiddenDims = intArrayOf(6),
        embDim = 4,
        valueHeadHiddenDims = intArrayOf(6),
        hiddenActivation = Activation.SILU,
        outputActivation = Activation.LINEAR,
        rng = DeterministicRng(5678L),
      )
    val dsMixed =
      TrainableDeepSets.init(
        selfDim = 3,
        oppDim = 2,
        globalDim = 2,
        oppEncoderHiddenDims = intArrayOf(6),
        embDim = 4,
        valueHeadHiddenDims = intArrayOf(6),
        hiddenActivation = Activation.SILU,
        outputActivation = Activation.LINEAR,
        rng = DeterministicRng(5678L),
      )

    val dsCleanMetrics =
      dsClean.trainMinibatch(
        samples = cleanDsSamples,
        loss = ScalarLoss.Mse,
        optimizer = AdamWOptimizer(weightDecay = 1e-3f),
        learningRate = 1e-2f,
        workerCount = 1,
      )
    val dsMixedMetrics =
      dsMixed.trainMinibatch(
        samples = mixedDsSamples,
        loss = ScalarLoss.Mse,
        optimizer = AdamWOptimizer(weightDecay = 1e-3f),
        learningRate = 1e-2f,
        workerCount = 1,
      )

    dsMixedMetrics.meanLoss.isFinite().shouldBeTrue()
    dsMixedMetrics.meanLoss.toRawBits() shouldBe dsCleanMetrics.meanLoss.toRawBits()
    dsMixedMetrics.gradNorm.toRawBits() shouldBe dsCleanMetrics.gradNorm.toRawBits()
    dsMixedMetrics.weightSum shouldBe dsCleanMetrics.weightSum
    for (l in dsClean.allLayers.indices) {
      dsMixed.allLayers[l].weights.contentEquals(dsClean.allLayers[l].weights).shouldBeTrue()
      dsMixed.allLayers[l].biases.contentEquals(dsClean.allLayers[l].biases).shouldBeTrue()
    }

    // Zero-weight sample still enforces all preconditions on TrainableDeepSets.accumulateSample.
    val dsValidBuf = DeepSetsGradBuffer(dsClean)
    val dsWrongBuf =
      DeepSetsGradBuffer(
        TrainableDeepSets.init(
          selfDim = 4,
          oppDim = 2,
          globalDim = 2,
          oppEncoderHiddenDims = intArrayOf(4),
          embDim = 4,
          valueHeadHiddenDims = intArrayOf(4),
          rng = dataRng,
        ),
      )
    shouldThrow<IllegalArgumentException> {
      dsClean.accumulateSample(zeroWeightExtremeSample, ScalarLoss.Mse, dsWrongBuf)
    }
    shouldThrow<IllegalArgumentException> {
      dsClean.accumulateSample(
        DeepSetsSample(
          selfFeatures = floatArrayOf(0.1f), // < selfDim (3)
          oppFeatures = arrayOf(floatArrayOf(0.1f, 0.2f)),
          oppCount = 1,
          globalFeatures = floatArrayOf(0.1f, 0.2f),
          target = 0f,
          weight = 0f,
        ),
        ScalarLoss.Mse,
        dsValidBuf,
      )
    }
    shouldThrow<IllegalArgumentException> {
      dsClean.accumulateSample(
        DeepSetsSample(
          selfFeatures = floatArrayOf(0.1f, 0.2f, 0.3f),
          oppFeatures = arrayOf(floatArrayOf(0.1f, 0.2f), floatArrayOf(0.1f)), // opp[1] < oppDim
          oppCount = 2,
          globalFeatures = floatArrayOf(0.1f, 0.2f),
          target = 0f,
          weight = 0f,
        ),
        ScalarLoss.Mse,
        dsValidBuf,
      )
    }
    shouldThrow<IllegalArgumentException> {
      dsClean.accumulateSample(
        DeepSetsSample(
          selfFeatures = floatArrayOf(0.1f, 0.2f, 0.3f),
          oppFeatures = arrayOf(floatArrayOf(0.1f, 0.2f)),
          oppCount = 1,
          globalFeatures = floatArrayOf(0.1f), // < globalDim (2)
          target = 0f,
          weight = 0f,
        ),
        ScalarLoss.Mse,
        dsValidBuf,
      )
    }
  }

  @Test
  fun parallelChunkExceptionDrainsSiblingWorkersAndUsesDaemonPool() {
    fun uninterruptibleWaitMs(ms: Long) {
      val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(ms)
      while (System.nanoTime() < deadline) {
        val remainingMs =
          TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime()).coerceAtLeast(1L)
        try {
          Thread.sleep(remainingMs)
        } catch (_: InterruptedException) {
          // Intentionally ignore interrupt to simulate pure CPU work that cannot stop mid-chunk.
        }
      }
    }

    // 1. Worker 0 throws while sibling worker 1 is actively running on a shared pool:
    //    worker 1 must finish completely before control returns to caller's catch block.
    val sharedPool = Executors.newFixedThreadPool(2)
    try {
      val siblingStarted = CountDownLatch(1)
      val siblingFinished = AtomicBoolean(false)
      val thrown =
        shouldThrow<IllegalStateException> {
          executeParallelChunks(effectiveWorkers = 2, executor = sharedPool) { workerIdx ->
            if (workerIdx == 0) {
              siblingStarted.await(5, TimeUnit.SECONDS).shouldBeTrue()
              throw IllegalStateException("worker-0 failure")
            } else {
              siblingStarted.countDown()
              uninterruptibleWaitMs(60L)
              siblingFinished.set(true)
            }
          }
        }
      thrown.message shouldBe "worker-0 failure"
      siblingFinished.get().shouldBeTrue()
    } finally {
      sharedPool.shutdownNow()
    }

    // 2. Worker 1 throws while sibling worker 2 is actively running on an owned pool (executor =
    //    null): worker 2 must finish before control returns AND owned pool threads must be daemon.
    val worker2Started = CountDownLatch(1)
    val worker2Finished = AtomicBoolean(false)
    val allOwnedWorkersDaemon = AtomicBoolean(true)
    val worker1Thrown =
      shouldThrow<IllegalArgumentException> {
        executeParallelChunks(effectiveWorkers = 3, executor = null) { workerIdx ->
          when (workerIdx) {
            0 -> Unit
            1 -> {
              if (!Thread.currentThread().isDaemon) allOwnedWorkersDaemon.set(false)
              worker2Started.await(5, TimeUnit.SECONDS).shouldBeTrue()
              throw IllegalArgumentException("worker-1 failure")
            }
            else -> {
              if (!Thread.currentThread().isDaemon) allOwnedWorkersDaemon.set(false)
              worker2Started.countDown()
              uninterruptibleWaitMs(60L)
              worker2Finished.set(true)
            }
          }
        }
      }
    worker1Thrown.message shouldBe "worker-1 failure"
    worker2Finished.get().shouldBeTrue()
    allOwnedWorkersDaemon.get().shouldBeTrue()

    // 3. Single-threaded shared executor with 2 pooled chunks (worker 1 running, worker 2 queued):
    //    worker 0 throws -> running worker 1 drains completely and queued worker 2 never runs.
    val singlePool = Executors.newSingleThreadExecutor()
    try {
      val worker1Started = CountDownLatch(1)
      val worker1Finished = AtomicBoolean(false)
      val worker2Ran = AtomicBoolean(false)
      shouldThrow<IllegalStateException> {
        executeParallelChunks(effectiveWorkers = 3, executor = singlePool) { workerIdx ->
          when (workerIdx) {
            0 -> {
              worker1Started.await(5, TimeUnit.SECONDS).shouldBeTrue()
              throw IllegalStateException("worker-0 single-pool failure")
            }
            1 -> {
              worker1Started.countDown()
              uninterruptibleWaitMs(50L)
              worker1Finished.set(true)
            }
            else -> {
              worker2Ran.set(true)
            }
          }
        }
      }
      worker1Finished.get().shouldBeTrue()
      // Flush the single-threaded pool queue to confirm worker 2 was cancelled and never executes.
      singlePool.submit {}.get(5, TimeUnit.SECONDS)
      worker2Ran.get().shouldBeFalse()
    } finally {
      singlePool.shutdownNow()
    }

    // 4. Interrupt received on caller thread while draining siblings is restored before rethrow.
    val interruptPool = Executors.newFixedThreadPool(2)
    try {
      val siblingStarted = CountDownLatch(1)
      val aboutToThrow = CountDownLatch(1)
      val interruptSent = CountDownLatch(1)
      val siblingFinished = AtomicBoolean(false)
      val callerThread = Thread.currentThread()
      val interrupter = Thread {
        if (aboutToThrow.await(5, TimeUnit.SECONDS)) {
          Thread.sleep(15L)
          callerThread.interrupt()
          interruptSent.countDown()
        }
      }
        .apply { isDaemon = true }
      interrupter.start()
      try {
        shouldThrow<IllegalStateException> {
          executeParallelChunks(effectiveWorkers = 2, executor = interruptPool) { workerIdx ->
            if (workerIdx == 0) {
              siblingStarted.await(5, TimeUnit.SECONDS).shouldBeTrue()
              aboutToThrow.countDown()
              throw IllegalStateException("worker-0 interrupt-drain failure")
            } else {
              siblingStarted.countDown()
              val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5L)
              while (interruptSent.count > 0L && System.nanoTime() < deadline) {
                try {
                  interruptSent.await(
                    (deadline - System.nanoTime()).coerceAtLeast(1L),
                    TimeUnit.NANOSECONDS,
                  )
                } catch (_: InterruptedException) {
                  // Ignore future.cancel(true) interrupt until caller interrupt is delivered.
                }
              }
              siblingFinished.set(true)
            }
          }
        }
        siblingFinished.get().shouldBeTrue()
        Thread.currentThread().isInterrupted.shouldBeTrue()
      } finally {
        interrupter.join(5_000L)
        // Clear interrupt flag so subsequent tests are unaffected.
        Thread.interrupted()
      }
    } finally {
      interruptPool.shutdownNow()
    }
  }

  // --- Helpers for Double-precision numerical finite-difference gradient checking ---

  private fun findKinkFreeMlp(
    layerDims: IntArray,
    hiddenActivation: Activation,
    outputActivation: Activation,
    inputs: Array<FloatArray>,
    seedBase: Long,
  ): TrainableMlp {
    for (attempt in 0 until 200) {
      val candidate =
        TrainableMlp.init(
          layerDims = layerDims,
          hiddenActivation = hiddenActivation,
          outputActivation = outputActivation,
          rng = DeterministicRng(seedBase + attempt),
        )
      // Give non-zero biases too so bias gradients & downstream interactions are fully exercised.
      val biasRng = DeterministicRng(seedBase + 10_000L + attempt)
      for (layer in candidate.layers) {
        for (i in layer.biases.indices) {
          layer.biases[i] = (biasRng.nextGaussian() * 0.3).toFloat()
        }
      }
      if (hasNoReluKinks(candidate, inputs)) {
        return candidate
      }
    }
    error("Failed to sample kink-free MLP for hidden=$hiddenActivation output=$outputActivation")
  }

  private fun findKinkFreeHeterogeneousMlp(
    inputs: Array<FloatArray>,
    seedBase: Long,
  ): TrainableMlp {
    for (attempt in 0 until 200) {
      val rng = DeterministicRng(seedBase + attempt)
      val layers =
        listOf(
          TrainableDenseLayer.init(4, 5, Activation.RELU, rng),
          TrainableDenseLayer.init(5, 5, Activation.SILU, rng),
          TrainableDenseLayer.init(5, 4, Activation.TANH, rng),
          TrainableDenseLayer.init(4, 4, Activation.SIGMOID, rng),
          TrainableDenseLayer.init(4, 1, Activation.LINEAR, rng),
        )
      for (layer in layers) {
        for (i in layer.biases.indices) {
          layer.biases[i] = (rng.nextGaussian() * 0.25).toFloat()
        }
      }
      val candidate = TrainableMlp(layers)
      if (hasNoReluKinks(candidate, inputs)) {
        return candidate
      }
    }
    error("Failed to sample kink-free heterogeneous MLP")
  }

  private fun hasNoReluKinks(mlp: TrainableMlp, inputs: Array<FloatArray>): Boolean {
    val buf = MlpGradBuffer(mlp)
    for (input in inputs) {
      mlp.forward(input, buf)
      for (l in mlp.layers.indices) {
        if (mlp.layers[l].activation == Activation.RELU) {
          for (v in buf.preActs[l]) {
            if (abs(v) < 0.02f) return false
          }
        }
      }
    }
    return true
  }

  private fun findMaxPoolTieFreeDeepSets(
    selfDim: Int,
    oppDim: Int,
    globalDim: Int,
    oppHidden: IntArray,
    embDim: Int,
    headHidden: IntArray,
    hiddenAct: Activation,
    outputAct: Activation,
    samples: List<DeepSetsSample>,
    seedBase: Long,
    residualBaseGlobalIndex: Int = -1,
  ): TrainableDeepSets {
    for (attempt in 0 until 300) {
      val rng = DeterministicRng(seedBase + attempt)
      val model =
        TrainableDeepSets.init(
          selfDim = selfDim,
          oppDim = oppDim,
          globalDim = globalDim,
          oppEncoderHiddenDims = oppHidden,
          embDim = embDim,
          valueHeadHiddenDims = headHidden,
          hiddenActivation = hiddenAct,
          outputActivation = outputAct,
          residualBaseGlobalIndex = residualBaseGlobalIndex,
          rng = rng,
        )
      for (layer in model.allLayers) {
        for (i in layer.biases.indices) {
          layer.biases[i] = (rng.nextGaussian() * 0.25).toFloat()
        }
      }
      val buf = DeepSetsGradBuffer(model)
      var clean = true
      for (s in samples) {
        model.forward(s.selfFeatures, s.oppFeatures, s.oppCount, s.globalFeatures, buf)
        if (s.oppCount > 1) {
          for (e in 0 until model.embDim) {
            var top1 = Float.NEGATIVE_INFINITY
            var top2 = Float.NEGATIVE_INFINITY
            for (k in 0 until s.oppCount) {
              val v = buf.oppPostActs[k].last()[e]
              if (v > top1) {
                top2 = top1
                top1 = v
              } else if (v > top2) {
                top2 = v
              }
            }
            if (top1 - top2 < 0.02f) {
              clean = false
              break
            }
          }
        }
        if (!clean) break
      }
      if (clean) return model
    }
    error("Failed to sample max-pool tie-free DeepSets model")
  }

  private fun checkMlpGradients(
    mlp: TrainableMlp,
    inputs: Array<FloatArray>,
    targets: FloatArray,
    sampleWeights: FloatArray,
    loss: ScalarLoss,
    eps: Double = 1e-4,
  ): Double {
    val buf = MlpGradBuffer(mlp)
    buf.zeroGradients()
    for (i in inputs.indices) {
      mlp.accumulateScalarSample(inputs[i], targets[i], sampleWeights[i], loss, buf)
    }

    // Build Double-precision shadow weights/biases for exact central finite differences.
    val weightsD =
      Array(mlp.layers.size) { l ->
        DoubleArray(mlp.layers[l].weights.size) { mlp.layers[l].weights[it].toDouble() }
      }
    val biasesD =
      Array(mlp.layers.size) { l ->
        DoubleArray(mlp.layers[l].biases.size) { mlp.layers[l].biases[it].toDouble() }
      }

    fun evalTotalLoss(): Double {
      var total = 0.0
      for (i in inputs.indices) {
        val (preLast, postLast) = forwardMlpDouble(mlp.layers, weightsD, biasesD, inputs[i])
        val value = if (loss.usesRawLogit) preLast[0] else postLast[0]
        total += sampleWeights[i].toDouble() * evalLossDouble(loss, value, targets[i].toDouble())
      }
      return total
    }

    var maxErr = 0.0
    for (l in mlp.layers.indices) {
      val wD = weightsD[l]
      val gradW = buf.gradW[l]
      for (i in wD.indices) {
        val orig = wD[i]
        wD[i] = orig + eps
        val lossPlus = evalTotalLoss()
        wD[i] = orig - eps
        val lossMinus = evalTotalLoss()
        wD[i] = orig
        val numeric = (lossPlus - lossMinus) / (2.0 * eps)
        val analytic = gradW[i].toDouble()
        maxErr = max(maxErr, normalizedError(analytic, numeric))
      }

      val bD = biasesD[l]
      val gradB = buf.gradB[l]
      for (i in bD.indices) {
        val orig = bD[i]
        bD[i] = orig + eps
        val lossPlus = evalTotalLoss()
        bD[i] = orig - eps
        val lossMinus = evalTotalLoss()
        bD[i] = orig
        val numeric = (lossPlus - lossMinus) / (2.0 * eps)
        val analytic = gradB[i].toDouble()
        maxErr = max(maxErr, normalizedError(analytic, numeric))
      }
    }
    return maxErr
  }

  private fun checkDeepSetsGradients(
    model: TrainableDeepSets,
    samples: List<DeepSetsSample>,
    loss: ScalarLoss,
    eps: Double = 1e-4,
  ): Double {
    val buf = DeepSetsGradBuffer(model)
    buf.zeroGradients()
    for (s in samples) {
      model.accumulateSample(s, loss, buf)
    }

    val oppWeightsD =
      Array(model.oppEncoder.layers.size) { l ->
        DoubleArray(model.oppEncoder.layers[l].weights.size) {
          model.oppEncoder.layers[l].weights[it].toDouble()
        }
      }
    val oppBiasesD =
      Array(model.oppEncoder.layers.size) { l ->
        DoubleArray(model.oppEncoder.layers[l].biases.size) {
          model.oppEncoder.layers[l].biases[it].toDouble()
        }
      }
    val headWeightsD =
      Array(model.valueHead.layers.size) { l ->
        DoubleArray(model.valueHead.layers[l].weights.size) {
          model.valueHead.layers[l].weights[it].toDouble()
        }
      }
    val headBiasesD =
      Array(model.valueHead.layers.size) { l ->
        DoubleArray(model.valueHead.layers[l].biases.size) {
          model.valueHead.layers[l].biases[it].toDouble()
        }
      }

    fun evalTotalLoss(): Double {
      var total = 0.0
      val embDim = model.embDim
      val headIn = DoubleArray(model.valueHead.inputDim)
      for (s in samples) {
        val meanEmb = DoubleArray(embDim)
        val maxEmb = DoubleArray(embDim) { Double.NEGATIVE_INFINITY }
        for (k in 0 until s.oppCount) {
          val (_, oppEmb) =
            forwardMlpDouble(model.oppEncoder.layers, oppWeightsD, oppBiasesD, s.oppFeatures[k])
          for (e in 0 until embDim) {
            meanEmb[e] += oppEmb[e]
            if (oppEmb[e] > maxEmb[e]) maxEmb[e] = oppEmb[e]
          }
        }
        val invCount = 1.0 / s.oppCount.toDouble()
        for (e in 0 until embDim) {
          meanEmb[e] *= invCount
        }
        for (i in 0 until model.selfDim) headIn[i] = s.selfFeatures[i].toDouble()
        for (e in 0 until embDim) headIn[model.selfDim + e] = meanEmb[e]
        for (e in 0 until embDim) headIn[model.selfDim + embDim + e] = maxEmb[e]
        for (i in 0 until model.globalDim) {
          headIn[model.selfDim + 2 * embDim + i] = s.globalFeatures[i].toDouble()
        }
        val (preLast, postLast) =
          forwardMlpDoubleFromDouble(model.valueHead.layers, headWeightsD, headBiasesD, headIn)
        val value =
          if (model.residualBaseGlobalIndex >= 0) {
            val baseLogit =
              DeepSetsValueModel.probToResidualBaseLogit(
                  s.globalFeatures[model.residualBaseGlobalIndex],
                )
                .toDouble()
            val totalLogit = baseLogit + preLast[0]
            if (loss.usesRawLogit) {
              totalLogit
            } else {
              applyActivationDouble(Activation.SIGMOID, totalLogit)
            }
          } else {
            if (loss.usesRawLogit) preLast[0] else postLast[0]
          }
        total += s.weight.toDouble() * evalLossDouble(loss, value, s.target.toDouble())
      }
      return total
    }

    var maxErr = 0.0

    // Check EVERY weight & bias in oppEncoder.
    for (l in model.oppEncoder.layers.indices) {
      val wD = oppWeightsD[l]
      val gradW = buf.oppGradW[l]
      for (i in wD.indices) {
        val orig = wD[i]
        wD[i] = orig + eps
        val lossPlus = evalTotalLoss()
        wD[i] = orig - eps
        val lossMinus = evalTotalLoss()
        wD[i] = orig
        maxErr =
          max(maxErr, normalizedError(gradW[i].toDouble(), (lossPlus - lossMinus) / (2.0 * eps)))
      }
      val bD = oppBiasesD[l]
      val gradB = buf.oppGradB[l]
      for (i in bD.indices) {
        val orig = bD[i]
        bD[i] = orig + eps
        val lossPlus = evalTotalLoss()
        bD[i] = orig - eps
        val lossMinus = evalTotalLoss()
        bD[i] = orig
        maxErr =
          max(maxErr, normalizedError(gradB[i].toDouble(), (lossPlus - lossMinus) / (2.0 * eps)))
      }
    }

    // Check EVERY weight & bias in valueHead.
    for (l in model.valueHead.layers.indices) {
      val wD = headWeightsD[l]
      val gradW = buf.headBuffer.gradW[l]
      for (i in wD.indices) {
        val orig = wD[i]
        wD[i] = orig + eps
        val lossPlus = evalTotalLoss()
        wD[i] = orig - eps
        val lossMinus = evalTotalLoss()
        wD[i] = orig
        maxErr =
          max(maxErr, normalizedError(gradW[i].toDouble(), (lossPlus - lossMinus) / (2.0 * eps)))
      }
      val bD = headBiasesD[l]
      val gradB = buf.headBuffer.gradB[l]
      for (i in bD.indices) {
        val orig = bD[i]
        bD[i] = orig + eps
        val lossPlus = evalTotalLoss()
        bD[i] = orig - eps
        val lossMinus = evalTotalLoss()
        bD[i] = orig
        maxErr =
          max(maxErr, normalizedError(gradB[i].toDouble(), (lossPlus - lossMinus) / (2.0 * eps)))
      }
    }

    return maxErr
  }

  private fun normalizedError(analytic: Double, numeric: Double): Double {
    val absErr = abs(analytic - numeric)
    val denom = max(1e-3, max(abs(analytic), abs(numeric)))
    return absErr / denom
  }

  private fun forwardMlpDouble(
    layers: List<TrainableDenseLayer>,
    weightsD: Array<DoubleArray>,
    biasesD: Array<DoubleArray>,
    input: FloatArray,
  ): Pair<DoubleArray, DoubleArray> =
    forwardMlpDoubleFromDouble(
      layers = layers,
      weightsD = weightsD,
      biasesD = biasesD,
      input = DoubleArray(layers.first().inDim) { input[it].toDouble() },
    )

  private fun forwardMlpDoubleFromDouble(
    layers: List<TrainableDenseLayer>,
    weightsD: Array<DoubleArray>,
    biasesD: Array<DoubleArray>,
    input: DoubleArray,
  ): Pair<DoubleArray, DoubleArray> {
    var cur = input
    var lastPre = DoubleArray(0)
    for (l in layers.indices) {
      val layer = layers[l]
      val w = weightsD[l]
      val b = biasesD[l]
      val pre = DoubleArray(layer.outDim)
      val post = DoubleArray(layer.outDim)
      for (o in 0 until layer.outDim) {
        var acc = b[o]
        val rowOffset = o * layer.inDim
        for (i in 0 until layer.inDim) {
          acc += w[rowOffset + i] * cur[i]
        }
        pre[o] = acc
        post[o] = applyActivationDouble(layer.activation, acc)
      }
      lastPre = pre
      cur = post
    }
    return lastPre to cur
  }

  private fun applyActivationDouble(activation: Activation, x: Double): Double =
    when (activation) {
      Activation.LINEAR -> x
      Activation.RELU -> if (x > 0.0) x else 0.0
      Activation.SILU ->
        if (x >= 0.0) {
          x / (1.0 + exp(-x))
        } else {
          val e = exp(x)
          x * e / (1.0 + e)
        }
      Activation.TANH -> tanh(x)
      Activation.SIGMOID ->
        if (x >= 0.0) {
          1.0 / (1.0 + exp(-x))
        } else {
          val e = exp(x)
          e / (1.0 + e)
        }
    }

  private fun evalLossDouble(loss: ScalarLoss, value: Double, target: Double): Double =
    when (loss) {
      ScalarLoss.Mse -> mseLossDouble(value, target)
      is ScalarLoss.Huber -> huberLossDouble(value, target, loss.delta.toDouble())
      ScalarLoss.BceWithLogits -> bceWithLogitsLossDouble(value, target)
    }

  private fun mseLossDouble(pred: Double, target: Double): Double {
    val diff = pred - target
    return diff * diff
  }

  private fun huberLossDouble(pred: Double, target: Double, delta: Double): Double {
    val absDiff = abs(pred - target)
    return if (absDiff <= delta) {
      0.5 * absDiff * absDiff
    } else {
      delta * (absDiff - 0.5 * delta)
    }
  }

  private fun bceWithLogitsLossDouble(logit: Double, target: Double): Double =
    max(logit, 0.0) - logit * target + ln1p(exp(-abs(logit)))
}
