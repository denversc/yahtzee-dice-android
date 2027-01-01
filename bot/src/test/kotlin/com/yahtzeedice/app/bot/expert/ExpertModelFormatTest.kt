package com.yahtzeedice.app.bot.expert

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.InputStream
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

  @Test
  fun codecRejectsContinuityMismatchOversizedLayersAndSchemaErrorsBeforeAllocation() {
    fun encodeBytes(block: DataOutputStream.() -> Unit): ByteArray =
      ByteArrayOutputStream().apply { DataOutputStream(this).use { it.block() } }.toByteArray()

    // 1. Layer-continuity mismatch in readSolo must fail BEFORE allocating layer 1 (no payload
    // bytes after layer 1 header -> proves it does not allocate or hit EOF first).
    val discontinuityBytes = encodeBytes {
      writeBytes("YMDL")
      writeInt(ExpertModelFormat.FORMAT_VERSION)
      writeInt(ExpertModelFormat.KIND_SOLO_MLP)
      writeInt(2) // layerCount
      // Layer 0: 2 -> 3
      writeInt(2)
      writeInt(3)
      writeInt(Activation.LINEAR.id)
      repeat(2 * 3 + 3) { writeFloat(0f) }
      // Layer 1: 1024 -> 1024 (mismatched inDim != 3, no payload)
      writeInt(1024)
      writeInt(1024)
      writeInt(Activation.LINEAR.id)
    }
    val discontinuityEx =
      shouldThrow<IllegalArgumentException> {
        ExpertModelFormat.soloFromBytes(discontinuityBytes)
      }
    discontinuityEx.message.orEmpty() shouldContain "previous layer outDim"

    // 2. Single-layer oversized weight count (> 1_048_576) fails BEFORE allocation/OOM (no
    // payload).
    for ((inDim, outDim) in listOf(4096 to 4096, 1025 to 1024)) {
      val oversizedLayerBytes = encodeBytes {
        writeBytes("YMDL")
        writeInt(ExpertModelFormat.FORMAT_VERSION)
        writeInt(ExpertModelFormat.KIND_SOLO_MLP)
        writeInt(1)
        writeInt(inDim)
        writeInt(outDim)
        writeInt(Activation.LINEAR.id)
      }
      val ex =
        shouldThrow<IllegalArgumentException> {
          ExpertModelFormat.soloFromBytes(oversizedLayerBytes)
        }
      ex.message.orEmpty() shouldContain "Weight count"
    }

    // 3. Cumulative MAX_TOTAL_PARAMS (4_000_000) rejection across layers in readSolo before
    // allocating layer 3 (4 layers of 1024x1024: 3 * 1_049_600 = 3_148_800 <= 4M, 4th = 4_198_400).
    val layer1024Header = encodeBytes {
      writeInt(1024)
      writeInt(1024)
      writeInt(Activation.LINEAR.id)
    }
    val layer1024PayloadBytes = (1024 * 1024 + 1024) * 4
    val soloOverTotalStream =
      BufferedInputStream(
        ChunkedZeroStream(
          listOf(
            encodeBytes {
              writeBytes("YMDL")
              writeInt(ExpertModelFormat.FORMAT_VERSION)
              writeInt(ExpertModelFormat.KIND_SOLO_MLP)
              writeInt(4)
            },
            layer1024Header,
            layer1024PayloadBytes,
            layer1024Header,
            layer1024PayloadBytes,
            layer1024Header,
            layer1024PayloadBytes,
            // Layer 3 header only (no payload): must reject on cumulative budget before allocating.
            layer1024Header,
          ),
        ),
        65_536,
      )
    val soloTotalEx =
      shouldThrow<IllegalArgumentException> { ExpertModelFormat.readSolo(soloOverTotalStream) }
    soloTotalEx.message.orEmpty() shouldContain "Cumulative parameter count"

    // 4. Cumulative MAX_TOTAL_PARAMS rejection across oppEncoder + valueHead in readMultiplayer.
    // oppEncoder uses 3_148_800 params (valid alone); valueHead layer 0 requests 2050 * 511 + 511 =
    // 1_048_061 params (valid per-layer, combined 4_196_861 > 4_000_000) with no payload bytes.
    val multiOverTotalStream =
      BufferedInputStream(
        ChunkedZeroStream(
          listOf(
            encodeBytes {
              writeBytes("YMDL")
              writeInt(ExpertModelFormat.FORMAT_VERSION)
              writeInt(ExpertModelFormat.KIND_MULTI_DEEPSETS)
              writeInt(1) // selfDim
              writeInt(1024) // oppDim
              writeInt(1) // globalDim
              writeInt(3) // oppEncoder layerCount
            },
            layer1024Header,
            layer1024PayloadBytes,
            layer1024Header,
            layer1024PayloadBytes,
            layer1024Header,
            layer1024PayloadBytes,
            encodeBytes {
              writeInt(2) // valueHead layerCount
              writeInt(2050) // selfDim(1) + 2*embDim(1024) + globalDim(1)
              writeInt(511) // 2050 * 511 = 1_047_550 <= 1_048_576
              writeInt(Activation.LINEAR.id)
            },
          ),
        ),
        65_536,
      )
    val multiTotalEx =
      shouldThrow<IllegalArgumentException> {
        ExpertModelFormat.readMultiplayer(multiOverTotalStream)
      }
    multiTotalEx.message.orEmpty() shouldContain "Cumulative parameter count"

    // 5. Mismatched oppEncoder.inputDim != oppDim fails before allocating oppEncoder (no payload).
    val badOppEncoderInBytes = encodeBytes {
      writeBytes("YMDL")
      writeInt(ExpertModelFormat.FORMAT_VERSION)
      writeInt(ExpertModelFormat.KIND_MULTI_DEEPSETS)
      writeInt(2) // selfDim
      writeInt(3) // oppDim
      writeInt(1) // globalDim
      writeInt(1) // oppEncoder layerCount
      writeInt(1024) // wrong inDim != oppDim(3), no payload
      writeInt(1024)
      writeInt(Activation.LINEAR.id)
    }
    val badOppEx =
      shouldThrow<IllegalArgumentException> {
        ExpertModelFormat.multiplayerFromBytes(badOppEncoderInBytes)
      }
    badOppEx.message.orEmpty() shouldContain "expected inputDim"

    // 6. Mismatched valueHead.inputDim != selfDim + 2*embDim + globalDim fails before allocation.
    val badValueHeadInBytes = encodeBytes {
      writeBytes("YMDL")
      writeInt(ExpertModelFormat.FORMAT_VERSION)
      writeInt(ExpertModelFormat.KIND_MULTI_DEEPSETS)
      writeInt(2) // selfDim
      writeInt(2) // oppDim
      writeInt(1) // globalDim
      // Valid oppEncoder: 2 -> 2 (expected valueHead inputDim = 2 + 4 + 1 = 7)
      writeInt(1)
      writeInt(2)
      writeInt(2)
      writeInt(Activation.LINEAR.id)
      repeat(2 * 2 + 2) { writeFloat(0f) }
      // valueHead layer 0 claims inDim = 1024 instead of 7 (no payload)
      writeInt(1)
      writeInt(1024)
      writeInt(1)
      writeInt(Activation.LINEAR.id)
    }
    val badHeadInEx =
      shouldThrow<IllegalArgumentException> {
        ExpertModelFormat.multiplayerFromBytes(badValueHeadInBytes)
      }
    badHeadInEx.message.orEmpty() shouldContain "expected inputDim"

    // 7. Mismatched valueHead final outDim != 1 fails before allocating final layer (no payload).
    val badValueHeadOutBytes = encodeBytes {
      writeBytes("YMDL")
      writeInt(ExpertModelFormat.FORMAT_VERSION)
      writeInt(ExpertModelFormat.KIND_MULTI_DEEPSETS)
      writeInt(2) // selfDim
      writeInt(2) // oppDim
      writeInt(1) // globalDim
      // Valid oppEncoder: 2 -> 2
      writeInt(1)
      writeInt(2)
      writeInt(2)
      writeInt(Activation.LINEAR.id)
      repeat(2 * 2 + 2) { writeFloat(0f) }
      // 2-layer valueHead: layer 0 is 7 -> 2 (valid), layer 1 claims 2 -> 1024 != 1 (no payload)
      writeInt(2)
      writeInt(7)
      writeInt(2)
      writeInt(Activation.LINEAR.id)
      repeat(7 * 2 + 2) { writeFloat(0f) }
      writeInt(2)
      writeInt(1024)
      writeInt(Activation.LINEAR.id)
    }
    val badHeadOutEx =
      shouldThrow<IllegalArgumentException> {
        ExpertModelFormat.multiplayerFromBytes(badValueHeadOutBytes)
      }
    badHeadOutEx.message.orEmpty() shouldContain "expected outputDim"

    // 8. Expected valueHead inputDim exceeding MAX_LAYER_DIM fails before reading valueHead.
    val overflowHeadInBytes = encodeBytes {
      writeBytes("YMDL")
      writeInt(ExpertModelFormat.FORMAT_VERSION)
      writeInt(ExpertModelFormat.KIND_MULTI_DEEPSETS)
      writeInt(4096) // selfDim
      writeInt(1) // oppDim
      writeInt(4096) // globalDim
      // Valid tiny oppEncoder: 1 -> 1 -> expectedHeadIn = 4096 + 2 + 4096 = 8194 > 4096
      writeInt(1)
      writeInt(1)
      writeInt(1)
      writeInt(Activation.LINEAR.id)
      writeFloat(0f)
      writeFloat(0f)
    }
    val overflowHeadEx =
      shouldThrow<IllegalArgumentException> {
        ExpertModelFormat.multiplayerFromBytes(overflowHeadInBytes)
      }
    overflowHeadEx.message.orEmpty() shouldContain "Expected valueHead inputDim"
  }

  @Test
  fun mlpForwardRejectsInputAliasingWithScratchBOnMultiLayerModel() {
    val twoLayerModel =
      MlpModel(
        listOf(
          DenseLayer(
            inDim = 3,
            outDim = 4,
            weights = FloatArray(12) { 0.5f },
            biases = FloatArray(4) { 0.1f },
            activation = Activation.RELU,
          ),
          DenseLayer(
            inDim = 4,
            outDim = 1,
            weights = FloatArray(4) { 0.25f },
            biases = floatArrayOf(0.2f),
            activation = Activation.LINEAR,
          ),
        ),
      )

    val input = floatArrayOf(1.0f, -2.0f, 3.0f, 0.0f)
    val originalInput = input.copyOf()
    val scratchA = FloatArray(twoLayerModel.maxLayerWidth)

    val ex =
      shouldThrow<IllegalArgumentException> {
        twoLayerModel.forward(input = input, scratchA = scratchA, scratchB = input)
      }
    ex.message.orEmpty() shouldContain "scratchB"
    // Must fail before mutating input.
    input.contentEquals(originalInput).shouldBeTrue()

    shouldThrow<IllegalArgumentException> {
      twoLayerModel.predictScalar(input = input, scratchA = scratchA, scratchB = input)
    }
    shouldThrow<IllegalArgumentException> {
      twoLayerModel.forward(input = input, scratchA = input, scratchB = scratchA)
    }
    shouldThrow<IllegalArgumentException> {
      twoLayerModel.forward(input = input, scratchA = scratchA, scratchB = scratchA)
    }
  }

  @Test
  fun residualDeepSetsRoundTripIsBitExactMatchesReferenceAndZeroInitMatchesBaseProb() {
    // 1. probToResidualBaseLogit clamping, symmetry, finiteness, and NaN/Inf rejection.
    DeepSetsValueModel.RESIDUAL_PROB_EPS shouldBe 1e-4f
    DeepSetsValueModel.probToResidualBaseLogit(0.5f) shouldBe 0f
    val lowLogit = DeepSetsValueModel.probToResidualBaseLogit(0f)
    val highLogit = DeepSetsValueModel.probToResidualBaseLogit(1f)
    (lowLogit.isFinite() && lowLogit in -9.21025f..-9.21023f).shouldBeTrue()
    (highLogit.isFinite() && highLogit in 9.2100f..9.21025f).shouldBeTrue()
    DeepSetsValueModel.probToResidualBaseLogit(-5f) shouldBe lowLogit
    DeepSetsValueModel.probToResidualBaseLogit(5f) shouldBe highLogit
    shouldThrow<IllegalArgumentException> { DeepSetsValueModel.probToResidualBaseLogit(Float.NaN) }
    shouldThrow<IllegalArgumentException> {
      DeepSetsValueModel.probToResidualBaseLogit(Float.POSITIVE_INFINITY)
    }
    shouldThrow<IllegalArgumentException> {
      DeepSetsValueModel.probToResidualBaseLogit(Float.NEGATIVE_INFINITY)
    }

    // 2. Round-trip bit-exact serialization & reference math parity for residual DeepSets.
    val rng = Random(2027)
    val selfDim = 6
    val oppDim = 5
    val globalDim = 4
    val embDim = 3
    val residualIdx = 3

    val oppEncoder =
      MlpModel(
        listOf(
          randomDense(oppDim, 7, Activation.SILU, rng),
          randomDense(7, embDim, Activation.SILU, rng),
        ),
      )
    val valueHead =
      MlpModel(
        listOf(
          randomDense(selfDim + 2 * embDim + globalDim, 8, Activation.SILU, rng),
          randomDense(8, 1, Activation.LINEAR, rng),
        ),
      )
    val residualModel =
      DeepSetsValueModel(
        oppEncoder = oppEncoder,
        valueHead = valueHead,
        selfDim = selfDim,
        oppDim = oppDim,
        globalDim = globalDim,
        residualBaseGlobalIndex = residualIdx,
      )
    val nonResidualSameWeights =
      DeepSetsValueModel(
        oppEncoder = oppEncoder,
        valueHead = valueHead,
        selfDim = selfDim,
        oppDim = oppDim,
        globalDim = globalDim,
        residualBaseGlobalIndex = -1,
      )
    val residualDiffIndex =
      DeepSetsValueModel(
        oppEncoder = oppEncoder,
        valueHead = valueHead,
        selfDim = selfDim,
        oppDim = oppDim,
        globalDim = globalDim,
        residualBaseGlobalIndex = 2,
      )
    (residualModel == nonResidualSameWeights).shouldBeFalse()
    (residualModel == residualDiffIndex).shouldBeFalse()

    val bytes = ExpertModelFormat.toBytes(residualModel)
    // Header layout: bytes 0..3 = "YMDL", 4..7 = version(1), 8..11 = kind(3).
    bytes[11].toInt() shouldBe ExpertModelFormat.KIND_MULTI_RESIDUAL_DEEPSETS
    val nonResidualBytes = ExpertModelFormat.toBytes(nonResidualSameWeights)
    nonResidualBytes[11].toInt() shouldBe ExpertModelFormat.KIND_MULTI_DEEPSETS
    bytes.size shouldBe nonResidualBytes.size + 4

    val decoded = ExpertModelFormat.multiplayerFromBytes(bytes)
    decoded shouldBe residualModel
    decoded.residualBaseGlobalIndex shouldBe residualIdx
    ExpertModelFormat.toBytes(decoded).contentEquals(bytes).shouldBeTrue()
    ExpertModelFormat.sha256Hex(ExpertModelFormat.toBytes(decoded)) shouldBe
      ExpertModelFormat.sha256Hex(bytes)

    // Reading KIND_MULTI_RESIDUAL_DEEPSETS via soloFromBytes must fail.
    shouldThrow<IllegalArgumentException> { ExpertModelFormat.soloFromBytes(bytes) }

    val selfFeat = FloatArray(selfDim) { (it - 2) * 0.25f }
    val opp0 = FloatArray(oppDim) { 0.4f + it * 0.15f }
    val opp1 = FloatArray(oppDim) { -0.3f + it * 0.2f }
    val opp2 = FloatArray(oppDim) { 0.1f - it * 0.25f }
    val globalFeat = floatArrayOf(0.5f, -0.2f, 0.3f, 0.72f)

    val scratch = DeepSetsScratch(decoded)
    val predA = decoded.predictUtility(selfFeat, arrayOf(opp0, opp1, opp2), 3, globalFeat, scratch)
    val predB = decoded.predictUtility(selfFeat, arrayOf(opp2, opp0, opp1), 3, globalFeat, scratch)
    (abs(predA - predB) <= 1e-6f).shouldBeTrue()

    val e0 = naiveMlpForward(oppEncoder, opp0)
    val e1 = naiveMlpForward(oppEncoder, opp1)
    val e2 = naiveMlpForward(oppEncoder, opp2)
    val meanEmb = FloatArray(embDim) { j -> (e0[j] + e1[j] + e2[j]) / 3f }
    val maxEmb = FloatArray(embDim) { j -> maxOf(e0[j], maxOf(e1[j], e2[j])) }
    val rawResidual = naiveMlpForward(valueHead, selfFeat + meanEmb + maxEmb + globalFeat)[0]
    val expected =
      Activation.SIGMOID.apply(
        DeepSetsValueModel.probToResidualBaseLogit(globalFeat[residualIdx]) + rawResidual,
      )
    (abs(predA - expected) <= 1e-6f).shouldBeTrue()

    // 3. Zero-initialized final layer outputs exact approxExpectedTopHeavy across [0, 1].
    val zeroFinalHead =
      MlpModel(
        listOf(
          randomDense(selfDim + 2 * embDim + globalDim, 8, Activation.SILU, rng),
          DenseLayer(8, 1, FloatArray(8), FloatArray(1), Activation.LINEAR),
        ),
      )
    val zeroResidualModel =
      DeepSetsValueModel(
        oppEncoder = oppEncoder,
        valueHead = zeroFinalHead,
        selfDim = selfDim,
        oppDim = oppDim,
        globalDim = globalDim,
        residualBaseGlobalIndex = residualIdx,
      )
    val zeroScratch = DeepSetsScratch(zeroResidualModel)
    for (p in floatArrayOf(0.001f, 0.1f, 0.25f, 0.5f, 0.73f, 0.99f, 0.999f)) {
      globalFeat[residualIdx] = p
      val pred =
        zeroResidualModel.predictUtility(selfFeat, arrayOf(opp0, opp1), 2, globalFeat, zeroScratch)
      (abs(pred - p) <= 1e-6f).shouldBeTrue()
    }
    // Clamped extremes: 0f -> RESIDUAL_PROB_EPS, 1f -> 1f - RESIDUAL_PROB_EPS.
    globalFeat[residualIdx] = 0f
    val predZero =
      zeroResidualModel.predictUtility(selfFeat, arrayOf(opp0, opp1), 2, globalFeat, zeroScratch)
    (abs(predZero - DeepSetsValueModel.RESIDUAL_PROB_EPS) <= 1e-6f).shouldBeTrue()

    globalFeat[residualIdx] = 1f
    val predOne =
      zeroResidualModel.predictUtility(selfFeat, arrayOf(opp0, opp1), 2, globalFeat, zeroScratch)
    (abs(predOne - (1.0f - DeepSetsValueModel.RESIDUAL_PROB_EPS)) <= 1e-6f).shouldBeTrue()
  }

  @Test
  fun residualDeepSetsRejectsInvalidIndexAndNonLinearFinalLayerBeforeAllocation() {
    fun encodeBytes(block: DataOutputStream.() -> Unit): ByteArray =
      ByteArrayOutputStream().apply { DataOutputStream(this).use { it.block() } }.toByteArray()

    val oppEncoder =
      MlpModel(listOf(DenseLayer(2, 2, FloatArray(4), FloatArray(2), Activation.SILU)))
    val linearHead =
      MlpModel(listOf(DenseLayer(8, 1, FloatArray(8), FloatArray(1), Activation.LINEAR)))
    val sigmoidHead =
      MlpModel(listOf(DenseLayer(8, 1, FloatArray(8), FloatArray(1), Activation.SIGMOID)))

    // Constructor rejections: out-of-range residualBaseGlobalIndex & non-LINEAR final layer.
    for (badIdx in intArrayOf(-2, 2, 10)) {
      shouldThrow<IllegalArgumentException> {
        DeepSetsValueModel(
          oppEncoder = oppEncoder,
          valueHead = linearHead,
          selfDim = 2,
          oppDim = 2,
          globalDim = 2,
          residualBaseGlobalIndex = badIdx,
        )
      }
    }
    for (badAct in listOf(Activation.SIGMOID, Activation.RELU, Activation.SILU, Activation.TANH)) {
      val badHead = MlpModel(listOf(DenseLayer(8, 1, FloatArray(8), FloatArray(1), badAct)))
      shouldThrow<IllegalArgumentException> {
        DeepSetsValueModel(
          oppEncoder = oppEncoder,
          valueHead = badHead,
          selfDim = 2,
          oppDim = 2,
          globalDim = 2,
          residualBaseGlobalIndex = 1,
        )
      }
    }
    // Non-residual model still accepts SIGMOID final layer.
    DeepSetsValueModel(
        oppEncoder = oppEncoder,
        valueHead = sigmoidHead,
        selfDim = 2,
        oppDim = 2,
        globalDim = 2,
        residualBaseGlobalIndex = -1,
      )
      .residualBaseGlobalIndex shouldBe -1

    // Binary codec rejects invalid residualBaseGlobalIndex BEFORE reading oppEncoder (no payload).
    for (badIdx in intArrayOf(-1, -5, 3, 99)) {
      val badIdxBytes = encodeBytes {
        writeBytes("YMDL")
        writeInt(ExpertModelFormat.FORMAT_VERSION)
        writeInt(ExpertModelFormat.KIND_MULTI_RESIDUAL_DEEPSETS)
        writeInt(2) // selfDim
        writeInt(2) // oppDim
        writeInt(3) // globalDim
        writeInt(badIdx)
      }
      val ex =
        shouldThrow<IllegalArgumentException> {
          ExpertModelFormat.multiplayerFromBytes(badIdxBytes)
        }
      ex.message.orEmpty() shouldContain "residualBaseGlobalIndex"
    }

    // Binary codec rejects non-LINEAR valueHead final layer BEFORE allocating final layer weights.
    val nonLinearHeadBytes = encodeBytes {
      writeBytes("YMDL")
      writeInt(ExpertModelFormat.FORMAT_VERSION)
      writeInt(ExpertModelFormat.KIND_MULTI_RESIDUAL_DEEPSETS)
      writeInt(2) // selfDim
      writeInt(2) // oppDim
      writeInt(3) // globalDim
      writeInt(2) // valid residualBaseGlobalIndex
      // Valid oppEncoder: 2 -> 2
      writeInt(1)
      writeInt(2)
      writeInt(2)
      writeInt(Activation.SILU.id)
      repeat(2 * 2 + 2) { writeFloat(0f) }
      // valueHead: 1 layer 9 -> 1 with SIGMOID (no weight payload -> fails before allocation!)
      writeInt(1)
      writeInt(9)
      writeInt(1)
      writeInt(Activation.SIGMOID.id)
    }
    val actEx =
      shouldThrow<IllegalArgumentException> {
        ExpertModelFormat.multiplayerFromBytes(nonLinearHeadBytes)
      }
    actEx.message.orEmpty() shouldContain "LINEAR"
  }

  private class ChunkedZeroStream(private val segments: List<Any>) : InputStream() {
    private var segIdx = 0
    private var pos = 0

    override fun read(): Int {
      while (segIdx < segments.size) {
        when (val seg = segments[segIdx]) {
          is ByteArray -> {
            if (pos < seg.size) {
              val v = seg[pos++].toInt() and 0xFF
              if (pos == seg.size) {
                segIdx += 1
                pos = 0
              }
              return v
            }
            segIdx += 1
            pos = 0
          }
          is Int -> {
            if (pos < seg) {
              pos += 1
              if (pos == seg) {
                segIdx += 1
                pos = 0
              }
              return 0
            }
            segIdx += 1
            pos = 0
          }
          else -> error("Unexpected segment: $seg")
        }
      }
      return -1
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
      if (len == 0) return 0
      while (segIdx < segments.size) {
        when (val seg = segments[segIdx]) {
          is ByteArray -> {
            val avail = seg.size - pos
            if (avail > 0) {
              val take = minOf(avail, len)
              System.arraycopy(seg, pos, b, off, take)
              pos += take
              if (pos == seg.size) {
                segIdx += 1
                pos = 0
              }
              return take
            }
            segIdx += 1
            pos = 0
          }
          is Int -> {
            val avail = seg - pos
            if (avail > 0) {
              val take = minOf(avail, len)
              b.fill(0, off, off + take)
              pos += take
              if (pos == seg) {
                segIdx += 1
                pos = 0
              }
              return take
            }
            segIdx += 1
            pos = 0
          }
          else -> error("Unexpected segment: $seg")
        }
      }
      return -1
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
