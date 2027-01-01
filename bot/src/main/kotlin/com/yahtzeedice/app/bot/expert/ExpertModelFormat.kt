package com.yahtzeedice.app.bot.expert

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

/**
 * Compact versioned big-endian IEEE-754 Float32 binary codec (`.ymodel`) for [MlpModel] and
 * [DeepSetsValueModel].
 *
 * Binary layout:
 * - Magic bytes: `'Y', 'M', 'D', 'L'` (4 bytes)
 * - Format version: `Int` (`1`)
 * - Model kind: `Int` ([KIND_SOLO_MLP] `= 1`, [KIND_MULTI_DEEPSETS] `= 2`,
 *   [KIND_MULTI_RESIDUAL_DEEPSETS] `= 3`)
 * - For [KIND_SOLO_MLP]: `mlpBlock`
 * - For [KIND_MULTI_DEEPSETS]: `selfDim: Int`, `oppDim: Int`, `globalDim: Int`, `oppEncoder:
 *   mlpBlock`, `valueHead: mlpBlock`
 * - For [KIND_MULTI_RESIDUAL_DEEPSETS]: `selfDim: Int`, `oppDim: Int`, `globalDim: Int`,
 *   `residualBaseGlobalIndex: Int`, `oppEncoder: mlpBlock`, `valueHead: mlpBlock`
 * - Where `mlpBlock` is `layerCount: Int` followed by `layerCount` layers of: `inDim: Int`,
 *   `outDim: Int`, `activationId: Int`, `weights[outDim * inDim]: Float`, `biases[outDim]: Float`.
 */
object ExpertModelFormat {
  const val FORMAT_VERSION: Int = 1
  const val KIND_SOLO_MLP: Int = 1
  const val KIND_MULTI_DEEPSETS: Int = 2
  const val KIND_MULTI_RESIDUAL_DEEPSETS: Int = 3

  private val MAGIC_BYTES: ByteArray =
    byteArrayOf(
      'Y'.code.toByte(),
      'M'.code.toByte(),
      'D'.code.toByte(),
      'L'.code.toByte(),
    )

  private const val MAX_LAYERS: Int = 64
  private const val MAX_LAYER_DIM: Int = 4096
  private const val MAX_WEIGHTS_PER_LAYER: Long = 1_048_576L
  private const val MAX_TOTAL_PARAMS: Long = 4_000_000L
  private val HEX_CHARS: CharArray = "0123456789abcdef".toCharArray()

  fun writeSolo(model: MlpModel, out: OutputStream) {
    val dos = DataOutputStream(out)
    writeHeader(dos, KIND_SOLO_MLP)
    writeMlp(dos, model)
    dos.flush()
  }

  fun readSolo(input: InputStream): MlpModel =
    readStrict(input) { dis ->
      val kind = readHeaderKind(dis)
      require(kind == KIND_SOLO_MLP) {
        "Unexpected .ymodel kind: $kind (expected $KIND_SOLO_MLP)"
      }
      val model = readMlp(dis = dis, remainingParamBudget = MAX_TOTAL_PARAMS)
      ensureEndOfStream(dis)
      model
    }

  fun writeMultiplayer(model: DeepSetsValueModel, out: OutputStream) {
    val dos = DataOutputStream(out)
    val isResidual = model.residualBaseGlobalIndex >= 0
    writeHeader(dos, if (isResidual) KIND_MULTI_RESIDUAL_DEEPSETS else KIND_MULTI_DEEPSETS)
    dos.writeInt(model.selfDim)
    dos.writeInt(model.oppDim)
    dos.writeInt(model.globalDim)
    if (isResidual) {
      dos.writeInt(model.residualBaseGlobalIndex)
    }
    writeMlp(dos, model.oppEncoder)
    writeMlp(dos, model.valueHead)
    dos.flush()
  }

  fun readMultiplayer(input: InputStream): DeepSetsValueModel =
    readStrict(input) { dis ->
      val kind = readHeaderKind(dis)
      require(kind == KIND_MULTI_DEEPSETS || kind == KIND_MULTI_RESIDUAL_DEEPSETS) {
        "Unexpected .ymodel kind: $kind (expected $KIND_MULTI_DEEPSETS or $KIND_MULTI_RESIDUAL_DEEPSETS)"
      }
      val selfDim = dis.readInt()
      val oppDim = dis.readInt()
      val globalDim = dis.readInt()
      require(selfDim in 1..MAX_LAYER_DIM) { "Invalid selfDim: $selfDim" }
      require(oppDim in 1..MAX_LAYER_DIM) { "Invalid oppDim: $oppDim" }
      require(globalDim in 1..MAX_LAYER_DIM) { "Invalid globalDim: $globalDim" }
      val residualBaseGlobalIndex =
        if (kind == KIND_MULTI_RESIDUAL_DEEPSETS) {
          val idx = dis.readInt()
          require(idx in 0 until globalDim) {
            "Invalid residualBaseGlobalIndex: $idx (expected in 0 until $globalDim)"
          }
          idx
        } else {
          -1
        }
      val oppEncoder =
        readMlp(
          dis = dis,
          remainingParamBudget = MAX_TOTAL_PARAMS,
          expectedInputDim = oppDim,
        )
      val expectedHeadInLong =
        selfDim.toLong() + 2L * oppEncoder.outputDim.toLong() + globalDim.toLong()
      require(expectedHeadInLong in 1L..MAX_LAYER_DIM.toLong()) {
        "Expected valueHead inputDim ($expectedHeadInLong) exceeds limit ($MAX_LAYER_DIM)"
      }
      val valueHead =
        readMlp(
          dis = dis,
          remainingParamBudget = MAX_TOTAL_PARAMS - oppEncoder.parameterCount.toLong(),
          expectedInputDim = expectedHeadInLong.toInt(),
          expectedOutputDim = 1,
          expectedOutputActivation = if (residualBaseGlobalIndex >= 0) Activation.LINEAR else null,
        )
      ensureEndOfStream(dis)
      DeepSetsValueModel(
        oppEncoder = oppEncoder,
        valueHead = valueHead,
        selfDim = selfDim,
        oppDim = oppDim,
        globalDim = globalDim,
        residualBaseGlobalIndex = residualBaseGlobalIndex,
      )
    }

  fun toBytes(model: MlpModel): ByteArray {
    val baos = ByteArrayOutputStream()
    writeSolo(model, baos)
    return baos.toByteArray()
  }

  fun toBytes(model: DeepSetsValueModel): ByteArray {
    val baos = ByteArrayOutputStream()
    writeMultiplayer(model, baos)
    return baos.toByteArray()
  }

  fun soloFromBytes(bytes: ByteArray): MlpModel = readSolo(ByteArrayInputStream(bytes))

  fun multiplayerFromBytes(bytes: ByteArray): DeepSetsValueModel =
    readMultiplayer(ByteArrayInputStream(bytes))

  /** Lowercase 64-character SHA-256 hex digest of [bytes]. */
  fun sha256Hex(bytes: ByteArray): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
    val hex = CharArray(digest.size * 2)
    for (i in digest.indices) {
      val b = digest[i].toInt() and 0xFF
      hex[i * 2] = HEX_CHARS[b ushr 4]
      hex[i * 2 + 1] = HEX_CHARS[b and 0x0F]
    }
    return String(hex)
  }

  private fun writeHeader(dos: DataOutputStream, kind: Int) {
    dos.write(MAGIC_BYTES)
    dos.writeInt(FORMAT_VERSION)
    dos.writeInt(kind)
  }

  private fun readHeaderKind(dis: DataInputStream): Int {
    val magic = ByteArray(MAGIC_BYTES.size)
    dis.readFully(magic)
    require(magic.contentEquals(MAGIC_BYTES)) { "Invalid .ymodel magic header" }
    val version = dis.readInt()
    require(version == FORMAT_VERSION) {
      "Unsupported .ymodel format version: $version (expected $FORMAT_VERSION)"
    }
    return dis.readInt()
  }

  private fun writeMlp(dos: DataOutputStream, model: MlpModel) {
    dos.writeInt(model.layers.size)
    for (layer in model.layers) {
      dos.writeInt(layer.inDim)
      dos.writeInt(layer.outDim)
      dos.writeInt(layer.activation.id)
      for (w in layer.weights) {
        dos.writeFloat(w)
      }
      for (b in layer.biases) {
        dos.writeFloat(b)
      }
    }
  }

  private fun readMlp(
    dis: DataInputStream,
    remainingParamBudget: Long,
    expectedInputDim: Int? = null,
    expectedOutputDim: Int? = null,
    expectedOutputActivation: Activation? = null,
  ): MlpModel {
    val layerCount = dis.readInt()
    require(layerCount in 1..MAX_LAYERS) { "Invalid layerCount: $layerCount" }
    val layers = ArrayList<DenseLayer>(layerCount)
    var prevOutDim = -1
    var usedParams = 0L
    for (layerIdx in 0 until layerCount) {
      val inDim = dis.readInt()
      val outDim = dis.readInt()
      val activationId = dis.readInt()
      require(inDim in 1..MAX_LAYER_DIM) { "Invalid inDim at layer $layerIdx: $inDim" }
      require(outDim in 1..MAX_LAYER_DIM) { "Invalid outDim at layer $layerIdx: $outDim" }
      if (layerIdx == 0) {
        if (expectedInputDim != null) {
          require(inDim == expectedInputDim) {
            "Layer 0 inDim ($inDim) != expected inputDim ($expectedInputDim)"
          }
        }
      } else {
        require(inDim == prevOutDim) {
          "Layer $layerIdx inDim ($inDim) != previous layer outDim ($prevOutDim)"
        }
      }
      if (layerIdx == layerCount - 1 && expectedOutputDim != null) {
        require(outDim == expectedOutputDim) {
          "Final layer $layerIdx outDim ($outDim) != expected outputDim ($expectedOutputDim)"
        }
      }
      val weightCountLong = outDim.toLong() * inDim.toLong()
      require(weightCountLong in 1L..MAX_WEIGHTS_PER_LAYER) {
        "Weight count $weightCountLong exceeds limit ($MAX_WEIGHTS_PER_LAYER) at layer $layerIdx"
      }
      val layerParamsLong = weightCountLong + outDim.toLong()
      val nextUsedParams = usedParams + layerParamsLong
      require(nextUsedParams <= remainingParamBudget) {
        "Cumulative parameter count exceeds limit ($MAX_TOTAL_PARAMS) at layer $layerIdx"
      }
      val activation = Activation.fromId(activationId)
      if (layerIdx == layerCount - 1 && expectedOutputActivation != null) {
        require(activation == expectedOutputActivation) {
          "Final layer $layerIdx activation ($activation) != expected activation ($expectedOutputActivation)"
        }
      }
      val weightCount = weightCountLong.toInt()
      val weights = FloatArray(weightCount)
      for (i in 0 until weightCount) {
        val w = dis.readFloat()
        require(w.isFinite()) { "Non-finite weight at layer $layerIdx index $i: $w" }
        weights[i] = w
      }
      val biases = FloatArray(outDim)
      for (i in 0 until outDim) {
        val b = dis.readFloat()
        require(b.isFinite()) { "Non-finite bias at layer $layerIdx index $i: $b" }
        biases[i] = b
      }
      layers.add(DenseLayer(inDim, outDim, weights, biases, activation))
      prevOutDim = outDim
      usedParams = nextUsedParams
    }
    return MlpModel(layers)
  }

  private fun ensureEndOfStream(input: InputStream) {
    require(input.read() == -1) { "Unexpected trailing bytes at end of .ymodel stream" }
  }

  private inline fun <T> readStrict(input: InputStream, block: (DataInputStream) -> T): T {
    val dis = DataInputStream(input)
    try {
      return block(dis)
    } catch (e: EOFException) {
      throw IllegalArgumentException("Unexpected end of .ymodel stream", e)
    }
  }
}
