package com.yahtzeedice.app.bot.expert

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.tanh
import kotlin.random.Random
import org.junit.Test

class ExpertModelFormatTest {

  @Test
  fun soloMlpRoundTripIsBitExactAndMatchesNaiveReferenceMath() {
    val model =
      MlpModel(
        listOf(
          DenseLayer(
            inDim = 4,
            outDim = 5,
            weights =
              floatArrayOf(
                0.25f,
                -0.5f,
                1.25f,
                0.125f,
                -1.0f,
                0.75f,
                0.0f,
                -0.25f,
                0.5f,
                0.5f,
                -0.75f,
                1.5f,
                -0.125f,
                -0.25f,
                -0.5f,
                -1.0f,
                2.0f,
                -1.5f,
                0.375f,
                0.625f,
              ),
            biases = floatArrayOf(0.1f, -0.2f, 0.3f, -0.4f, 0.0f),
            activation = Activation.SILU,
          ),
          DenseLayer(
            inDim = 5,
            outDim = 3,
            weights =
              floatArrayOf(
                0.4f,
                -0.3f,
                0.2f,
                -0.1f,
                0.5f,
                -0.6f,
                0.7f,
                -0.8f,
                0.9f,
                -1.0f,
                0.15f,
                0.25f,
                -0.35f,
                0.45f,
                -0.55f,
              ),
            biases = floatArrayOf(-0.05f, 0.15f, 0.25f),
            activation = Activation.TANH,
          ),
          DenseLayer(
            inDim = 3,
            outDim = 1,
            weights = floatArrayOf(1.2f, -0.8f, 0.6f),
            biases = floatArrayOf(0.42f),
            activation = Activation.LINEAR,
          ),
        ),
      )

    model.inputDim shouldBe 4
    model.outputDim shouldBe 1
    model.maxLayerWidth shouldBe 5
    model.parameterCount shouldBe (20 + 5) + (15 + 3) + (3 + 1)

    val bytes = ExpertModelFormat.toBytes(model)
    val decoded = ExpertModelFormat.soloFromBytes(bytes)
    decoded shouldBe model

    // Bit-exact verification of weights and biases.
    for (i in model.layers.indices) {
      val orig = model.layers[i]
      val copy = decoded.layers[i]
      orig.inDim shouldBe copy.inDim
      orig.outDim shouldBe copy.outDim
      orig.activation shouldBe copy.activation
      for (wIdx in orig.weights.indices) {
        copy.weights[wIdx].toRawBits() shouldBe orig.weights[wIdx].toRawBits()
      }
      for (bIdx in orig.biases.indices) {
        copy.biases[bIdx].toRawBits() shouldBe orig.biases[bIdx].toRawBits()
      }
    }

    // Re-serializing produces byte-identical output and identical SHA-256 hex digest.
    val bytes2 = ExpertModelFormat.toBytes(decoded)
    bytes2.contentEquals(bytes).shouldBeTrue()
    val sha1 = ExpertModelFormat.sha256Hex(bytes)
    val sha2 = ExpertModelFormat.sha256Hex(bytes2)
    sha1 shouldBe sha2
    sha1.length shouldBe 64
    sha1.all { it in '0'..'9' || it in 'a'..'f' }.shouldBeTrue()

    // Forward pass matches naive reference computation and returns same output across repeated
    // calls.
    val input = floatArrayOf(1.1f, -0.7f, 0.3f, 2.2f)
    val scratchA = FloatArray(model.maxLayerWidth)
    val scratchB = FloatArray(model.maxLayerWidth)
    val actual = decoded.predictScalar(input, scratchA, scratchB)
    val expected = naiveMlpForward(model, input)[0]
    (abs(actual - expected) <= 1e-6f).shouldBeTrue()
    // Repeated call reuses scratch cleanly without stale state contamination.
    decoded.predictScalar(input, scratchA, scratchB) shouldBe actual
  }

  @Test
  fun deepSetsRoundTripIsBitExactPermutationInvariantAndMatchesNaiveReference() {
    val rng = Random(42)
    val selfDim = 6
    val oppDim = 5
    val globalDim = 4
    val embDim = 3

    val oppEncoder =
      MlpModel(
        listOf(
          randomDense(oppDim, 7, Activation.RELU, rng),
          randomDense(7, embDim, Activation.SILU, rng),
        ),
      )
    val valueHead =
      MlpModel(
        listOf(
          randomDense(selfDim + 2 * embDim + globalDim, 8, Activation.TANH, rng),
          randomDense(8, 1, Activation.SIGMOID, rng),
        ),
      )
    val model =
      DeepSetsValueModel(
        oppEncoder = oppEncoder,
        valueHead = valueHead,
        selfDim = selfDim,
        oppDim = oppDim,
        globalDim = globalDim,
      )

    val bytes = ExpertModelFormat.toBytes(model)
    val decoded = ExpertModelFormat.multiplayerFromBytes(bytes)
    decoded shouldBe model
    ExpertModelFormat.toBytes(decoded).contentEquals(bytes).shouldBeTrue()

    val selfFeat = FloatArray(selfDim) { (it - 2) * 0.3f }
    val opp0 = FloatArray(oppDim) { 0.5f + it * 0.2f }
    val opp1 = FloatArray(oppDim) { -0.4f + it * 0.15f }
    val opp2 = FloatArray(oppDim) { 0.1f - it * 0.35f }
    val globalFeat = FloatArray(globalDim) { 0.2f * (it + 1) }

    val scratch = DeepSetsScratch(decoded)
    val predOrderA =
      decoded.predictUtility(selfFeat, arrayOf(opp0, opp1, opp2), 3, globalFeat, scratch)
    val predOrderB =
      decoded.predictUtility(selfFeat, arrayOf(opp2, opp0, opp1), 3, globalFeat, scratch)
    val predOrderC =
      decoded.predictUtility(selfFeat, arrayOf(opp1, opp2, opp0), 3, globalFeat, scratch)

    // Permutation invariance across opponent orderings.
    (abs(predOrderA - predOrderB) <= 1e-6f).shouldBeTrue()
    (abs(predOrderA - predOrderC) <= 1e-6f).shouldBeTrue()

    // Matches naive reference math.
    val e0 = naiveMlpForward(oppEncoder, opp0)
    val e1 = naiveMlpForward(oppEncoder, opp1)
    val e2 = naiveMlpForward(oppEncoder, opp2)
    val meanEmb = FloatArray(embDim) { j -> (e0[j] + e1[j] + e2[j]) / 3f }
    val maxEmb = FloatArray(embDim) { j -> maxOf(e0[j], maxOf(e1[j], e2[j])) }
    val headIn = selfFeat + meanEmb + maxEmb + globalFeat
    val expected = naiveMlpForward(valueHead, headIn)[0]
    (abs(predOrderA - expected) <= 1e-6f).shouldBeTrue()

    // Works for single opponent (oppCount = 1) where mean == max.
    val predSingle = decoded.predictUtility(selfFeat, arrayOf(opp0, opp1), 1, globalFeat, scratch)
    val singleExpected = naiveMlpForward(valueHead, selfFeat + e0 + e0 + globalFeat)[0]
    (abs(predSingle - singleExpected) <= 1e-6f).shouldBeTrue()
  }

  @Test
  fun allActivationsHandleExtremesAndRoundTripIds() {
    for (act in Activation.entries) {
      Activation.fromId(act.id) shouldBe act
      for (x in floatArrayOf(-1000f, -50f, -1f, 0f, 1f, 50f, 1000f)) {
        act.apply(x).isFinite().shouldBeTrue()
      }
    }
    Activation.LINEAR.apply(-3.5f) shouldBe -3.5f
    Activation.RELU.apply(-3.5f) shouldBe 0f
    Activation.RELU.apply(3.5f) shouldBe 3.5f
    Activation.SIGMOID.apply(0f) shouldBe 0.5f
    Activation.TANH.apply(0f) shouldBe 0f
    Activation.SILU.apply(0f) shouldBe 0f
    shouldThrow<IllegalArgumentException> { Activation.fromId(-1) }
    shouldThrow<IllegalArgumentException> { Activation.fromId(99) }
  }

  @Test
  fun malformedStreamsAreRejectedWithIllegalArgumentException() {
    val validSolo =
      MlpModel(listOf(DenseLayer(2, 1, floatArrayOf(1f, -1f), floatArrayOf(0.5f), Activation.RELU)))
    val validBytes = ExpertModelFormat.toBytes(validSolo)

    // Empty / truncated header
    shouldThrow<IllegalArgumentException> { ExpertModelFormat.soloFromBytes(ByteArray(0)) }
    shouldThrow<IllegalArgumentException> { ExpertModelFormat.soloFromBytes(byteArrayOf(1, 2)) }

    // Bad magic
    val badMagic = validBytes.copyOf().apply { this[0] = 'X'.code.toByte() }
    shouldThrow<IllegalArgumentException> { ExpertModelFormat.soloFromBytes(badMagic) }

    // Unsupported version (byte 7 is low byte of version int)
    val badVersion = validBytes.copyOf().apply { this[7] = 2 }
    shouldThrow<IllegalArgumentException> { ExpertModelFormat.soloFromBytes(badVersion) }

    // Wrong model kind (reading Solo bytes as Multiplayer and vice versa)
    shouldThrow<IllegalArgumentException> { ExpertModelFormat.multiplayerFromBytes(validBytes) }
    val validMulti =
      DeepSetsValueModel(
        oppEncoder =
          MlpModel(listOf(DenseLayer(2, 2, FloatArray(4), FloatArray(2), Activation.RELU))),
        valueHead =
          MlpModel(listOf(DenseLayer(7, 1, FloatArray(7), FloatArray(1), Activation.LINEAR))),
        selfDim = 2,
        oppDim = 2,
        globalDim = 1,
      )
    val validMultiBytes = ExpertModelFormat.toBytes(validMulti)
    shouldThrow<IllegalArgumentException> { ExpertModelFormat.soloFromBytes(validMultiBytes) }

    // Unknown model kind (99)
    val unknownKind = validBytes.copyOf().apply { this[11] = 99 }
    shouldThrow<IllegalArgumentException> { ExpertModelFormat.soloFromBytes(unknownKind) }

    // Zero / negative layer count
    val zeroLayers =
      ByteArrayOutputStream()
        .apply {
          DataOutputStream(this).use { dos ->
            dos.writeBytes("YMDL")
            dos.writeInt(ExpertModelFormat.FORMAT_VERSION)
            dos.writeInt(ExpertModelFormat.KIND_SOLO_MLP)
            dos.writeInt(0)
          }
        }
        .toByteArray()
    shouldThrow<IllegalArgumentException> { ExpertModelFormat.soloFromBytes(zeroLayers) }

    // Mismatched DeepSets dims inside binary payload
    val badMultiDims =
      validMultiBytes.copyOf().apply { this[15] = 9 } // corrupt selfDim from 2 -> 9
    shouldThrow<IllegalArgumentException> {
      ExpertModelFormat.multiplayerFromBytes(badMultiDims)
    }

    // Truncated mid-payload
    val truncated = validBytes.copyOf(validBytes.size - 2)
    shouldThrow<IllegalArgumentException> { ExpertModelFormat.soloFromBytes(truncated) }

    // Trailing unexpected byte
    val withTrailing = validBytes + byteArrayOf(0)
    shouldThrow<IllegalArgumentException> { ExpertModelFormat.soloFromBytes(withTrailing) }

    // Non-finite float (NaN and +Infinity) inside binary payload
    for (badFloat in floatArrayOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
      val baos = ByteArrayOutputStream()
      DataOutputStream(baos).use { dos ->
        dos.writeBytes("YMDL")
        dos.writeInt(ExpertModelFormat.FORMAT_VERSION)
        dos.writeInt(ExpertModelFormat.KIND_SOLO_MLP)
        dos.writeInt(1) // layerCount
        dos.writeInt(1) // inDim
        dos.writeInt(1) // outDim
        dos.writeInt(Activation.LINEAR.id)
        dos.writeFloat(badFloat) // weight
        dos.writeFloat(0f) // bias
      }
      shouldThrow<IllegalArgumentException> { ExpertModelFormat.soloFromBytes(baos.toByteArray()) }
    }

    // Invalid activation id in payload
    val badAct =
      ByteArrayOutputStream()
        .apply {
          DataOutputStream(this).use { dos ->
            dos.writeBytes("YMDL")
            dos.writeInt(ExpertModelFormat.FORMAT_VERSION)
            dos.writeInt(ExpertModelFormat.KIND_SOLO_MLP)
            dos.writeInt(1)
            dos.writeInt(1)
            dos.writeInt(1)
            dos.writeInt(99)
            dos.writeFloat(1f)
            dos.writeFloat(0f)
          }
        }
        .toByteArray()
    shouldThrow<IllegalArgumentException> { ExpertModelFormat.soloFromBytes(badAct) }

    // DenseLayer / MlpModel / DeepSets constructor validations
    shouldThrow<IllegalArgumentException> {
      DenseLayer(2, 1, floatArrayOf(Float.NaN, 0f), floatArrayOf(0f), Activation.LINEAR)
    }
    shouldThrow<IllegalArgumentException> {
      DenseLayer(2, 1, floatArrayOf(1f), floatArrayOf(0f), Activation.LINEAR)
    }
    shouldThrow<IllegalArgumentException> { MlpModel(emptyList()) }
    shouldThrow<IllegalArgumentException> {
      MlpModel(
        listOf(
          DenseLayer(2, 3, FloatArray(6), FloatArray(3), Activation.RELU),
          DenseLayer(4, 1, FloatArray(4), FloatArray(1), Activation.LINEAR),
        ),
      )
    }
  }

  private fun randomDense(inDim: Int, outDim: Int, act: Activation, rng: Random): DenseLayer =
    DenseLayer(
      inDim = inDim,
      outDim = outDim,
      weights = FloatArray(outDim * inDim) { (rng.nextFloat() * 2f - 1f) * 0.5f },
      biases = FloatArray(outDim) { (rng.nextFloat() * 2f - 1f) * 0.2f },
      activation = act,
    )

  private fun naiveMlpForward(model: MlpModel, input: FloatArray): FloatArray {
    var vec = input.copyOf()
    for (layer in model.layers) {
      val next = FloatArray(layer.outDim)
      for (o in 0 until layer.outDim) {
        var acc = layer.biases[o]
        for (i in 0 until layer.inDim) {
          acc += layer.weights[o * layer.inDim + i] * vec[i]
        }
        next[o] =
          when (layer.activation) {
            Activation.LINEAR -> acc
            Activation.RELU -> if (acc > 0f) acc else 0f
            Activation.SILU -> (acc / (1.0 + exp(-acc.toDouble()))).toFloat()
            Activation.TANH -> tanh(acc.toDouble()).toFloat()
            Activation.SIGMOID -> (1.0 / (1.0 + exp(-acc.toDouble()))).toFloat()
          }
      }
      vec = next
    }
    return vec
  }
}
