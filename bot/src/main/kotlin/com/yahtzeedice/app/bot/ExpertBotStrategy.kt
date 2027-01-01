package com.yahtzeedice.app.bot

import com.yahtzeedice.app.bot.expert.DeepSetsValueModel
import com.yahtzeedice.app.bot.expert.ExpertModelFormat
import com.yahtzeedice.app.bot.expert.ExpertTurnEvaluator
import com.yahtzeedice.app.bot.expert.ExpertTurnScratch
import com.yahtzeedice.app.bot.expert.MlpModel
import com.yahtzeedice.app.bot.expert.MultiplayerEvalScratch
import com.yahtzeedice.app.bot.expert.MultiplayerFeatures
import com.yahtzeedice.app.bot.expert.OpponentSnapshot
import com.yahtzeedice.app.bot.expert.SoloEvalScratch
import com.yahtzeedice.app.bot.expert.SoloFeatures
import com.yahtzeedice.app.bot.expert.YahtzeeDiceMath
import com.yahtzeedice.app.engine.YahtzeeGameState
import com.yahtzeedice.app.engine.YahtzeeRules
import java.io.BufferedInputStream
import java.io.InputStream
import kotlin.random.Random

/**
 * Neural-network-backed expert Yahtzee bot strategy ("Expert").
 *
 * Combines exact intra-turn 3-roll Bellman expectation ([ExpertTurnEvaluator]) with two compact
 * pre-trained pure-Kotlin Float32 value networks packaged as `.ymodel` classpath resources:
 * - **1-player Solo (`state.players.size == 1`)**: Evaluates `V_solo(openMask, cappedUpper)`
 *   distilled from exact Yahtzee dynamic programming (`~245` solo average, `< 0.5` pts from exact
 *   DP optimal). Never loads the multiplayer model.
 * - **2–6-player Multiplayer (`state.players.size >= 2`)**: Evaluates a permutation-invariant
 *   Residual Logit DeepSets utility network (`W_multi`) trained with TD(λ) self-play for top-heavy
 *   rank-placement rewards, switching to exact terminal
 *   [com.yahtzeedice.app.bot.expert.TopHeavyRewards] on Round 13 when all opponents have finished.
 *
 * Thread safety and memory footprint:
 * - Each `.ymodel` weight file is loaded lazily and independently via
 *   [LazyThreadSafetyMode.SYNCHRONIZED]; games without an Expert bot allocate zero model bytes.
 * - Per-thread scratch buffers and a 1-turn outcome-table cache live inside a [ThreadLocal], so
 *   Rolls 1, 2, and 3 of the same turn evaluate the neural network once while matching uncached
 *   [ExpertTurnEvaluator.decideSolo] / [ExpertTurnEvaluator.decideMultiplayer] bit-for-bit on hold
 *   masks and scored categories.
 * - Post-hoc commentary and suspense pacing are attached via [ExpertDecisionAnnotator] without
 *   altering the chosen hold mask or category or consuming randomness; counterfactual `V_solo` and
 *   bonus-clinched `V_solo(openMask, 63)` tables are computed and cached lazily per turn only when
 *   needed to classify late-game multiplayer divergence or upper-bonus hold pivots.
 */
class ExpertBotStrategy
internal constructor(
  private val soloModelLoader: () -> MlpModel,
  private val multiModelLoader: () -> DeepSetsValueModel,
) : BotStrategy {
  constructor() : this(::loadDefaultSoloModel, ::loadDefaultMultiModel)

  private val soloModel: MlpModel by
    lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
      soloModelLoader().also(::validateSoloModelSchema)
    }

  private val multiModel: DeepSetsValueModel by
    lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
      multiModelLoader().also(::validateMultiplayerModelSchema)
    }

  private val threadLocalState: ThreadLocal<TurnScratchAndCache> =
    ThreadLocal.withInitial(::TurnScratchAndCache)

  override fun decide(
    state: YahtzeeGameState,
    random: Random,
  ): BotDecision {
    val context = validateTurnContext(state)
    val playerCount = state.players.size
    require(playerCount in 1..YahtzeeRules.MAX_PLAYERS) {
      "Expected playerCount in 1..${YahtzeeRules.MAX_PLAYERS}, got $playerCount"
    }
    val currentPlayerIndex = state.currentPlayerIndex
    val isMultiplayer = playerCount >= 2
    val local = threadLocalState.get()

    for (i in 0 until playerCount) {
      val card = state.players[i]
      local.probeOpenMasks[i] = YahtzeeDiceMath.openMaskOf(card)
      local.probeCappedUppers[i] = YahtzeeDiceMath.cappedUpperOf(card)
      local.probeGrandTotals[i] = card.grandTotal
    }

    val cacheHit =
      local.matchesCache(
        playerCount = playerCount,
        currentPlayerIndex = currentPlayerIndex,
        isMultiplayer = isMultiplayer,
      )

    if (!isMultiplayer) {
      val model = soloModel
      val scratch = local.getOrCreateSoloScratch(model)
      val openMask = local.probeOpenMasks[0]
      val cappedUpper = local.probeCappedUppers[0]
      if (!cacheHit) {
        local.invalidateCache()
        ExpertTurnEvaluator.soloOutcomeTable(
          openMask = openMask,
          cappedUpper = cappedUpper,
          soloModel = model,
          scratch = scratch,
        )
        local.commitCache(
          playerCount = 1,
          currentPlayerIndex = currentPlayerIndex,
          isMultiplayer = false,
        )
      }
      val rawDecision =
        ExpertTurnEvaluator.decideFromOutcomeTable(
          dice = context.dice,
          held = context.held,
          rollCount = context.rollCount,
          openMask = openMask,
          outcomeValues = scratch.turnScratch.outcomeValues,
          scratch = scratch.turnScratch,
          random = random,
        )
      return ExpertDecisionAnnotator.annotate(
        state = state,
        context = context,
        rawDecision = rawDecision,
        openMask = openMask,
        cappedUpper = cappedUpper,
        primaryOutcomeValues = scratch.turnScratch.outcomeValues,
        counterfactualScratch = local::getOrCreateCounterfactualTurnScratch,
        soloOutcomeValues = { scratch.turnScratch.outcomeValues },
        clinchedSoloOutcomeValues = {
          local.getOrComputeClinchedSoloOutcomes(
            openMask = openMask,
            soloModel = model,
            featureBuf = scratch.featureBuf,
            scratchA = scratch.mlpScratchA,
            scratchB = scratch.mlpScratchB,
          )
        },
      )
    }

    val sModel = soloModel
    val mModel = multiModel
    val scratch = local.getOrCreateMultiScratch(sModel, mModel)
    val openMask = local.probeOpenMasks[currentPlayerIndex]
    val cappedUpper = local.probeCappedUppers[currentPlayerIndex]
    if (!cacheHit) {
      local.invalidateCache()
      val oppCount = playerCount - 1
      val opponentsBuf = local.getOrCreateOpponentsBuf()
      var oppIdx = 0
      for (p in 0 until playerCount) {
        if (p == currentPlayerIndex) continue
        val oppMask = local.probeOpenMasks[p]
        val oppUpper = local.probeCappedUppers[p]
        val oppTotal = local.probeGrandTotals[p]
        val oppSoloRem =
          ExpertTurnEvaluator.predictSoloRemaining(
            soloModel = sModel,
            openMask = oppMask,
            cappedUpper = oppUpper,
            featureBuf = scratch.soloFeatureBuf,
            scratchA = scratch.soloScratchA,
            scratchB = scratch.soloScratchB,
          )
        opponentsBuf[oppIdx] = OpponentSnapshot(oppMask, oppUpper, oppTotal, oppSoloRem)
        oppIdx += 1
      }
      ExpertTurnEvaluator.multiplayerOutcomeTable(
        openMask = openMask,
        cappedUpper = cappedUpper,
        grandTotal = local.probeGrandTotals[currentPlayerIndex],
        opponents = opponentsBuf,
        oppCount = oppCount,
        soloModel = sModel,
        multiModel = mModel,
        scratch = scratch,
      )
      local.commitCache(
        playerCount = playerCount,
        currentPlayerIndex = currentPlayerIndex,
        isMultiplayer = true,
      )
    }
    val rawDecision =
      ExpertTurnEvaluator.decideFromOutcomeTable(
        dice = context.dice,
        held = context.held,
        rollCount = context.rollCount,
        openMask = openMask,
        outcomeValues = scratch.turnScratch.outcomeValues,
        scratch = scratch.turnScratch,
        random = random,
      )
    return ExpertDecisionAnnotator.annotate(
      state = state,
      context = context,
      rawDecision = rawDecision,
      openMask = openMask,
      cappedUpper = cappedUpper,
      primaryOutcomeValues = scratch.turnScratch.outcomeValues,
      counterfactualScratch = local::getOrCreateCounterfactualTurnScratch,
      soloOutcomeValues = {
        local.getOrComputeSoloCounterfactualOutcomes(
          openMask = openMask,
          cappedUpper = cappedUpper,
          soloModel = sModel,
          featureBuf = scratch.soloFeatureBuf,
          scratchA = scratch.soloScratchA,
          scratchB = scratch.soloScratchB,
        )
      },
      clinchedSoloOutcomeValues = {
        local.getOrComputeClinchedSoloOutcomes(
          openMask = openMask,
          soloModel = sModel,
          featureBuf = scratch.soloFeatureBuf,
          scratchA = scratch.soloScratchA,
          scratchB = scratch.soloScratchB,
        )
      },
    )
  }

  /** Number of cached outcome-table computations performed on the calling thread (test hook). */
  internal fun outcomeTableComputationsOnCurrentThread(): Long =
    threadLocalState.get().outcomeTableComputations

  /** Number of lazy `V_solo` counterfactual computations on the calling thread (test hook). */
  internal fun soloCounterfactualComputationsOnCurrentThread(): Long =
    threadLocalState.get().soloCounterfactualComputations

  /** Number of lazy `V_solo(openMask, 63)` counterfactual computations on the calling thread. */
  internal fun clinchedCounterfactualComputationsOnCurrentThread(): Long =
    threadLocalState.get().clinchedCounterfactualComputations

  private class TurnScratchAndCache {
    private var soloScratch: SoloEvalScratch? = null
    private var multiScratch: MultiplayerEvalScratch? = null
    private var opponentsBuf: Array<OpponentSnapshot>? = null
    private var counterfactualTurnScratch: ExpertTurnScratch? = null
    private var counterfactualSoloOutcomes: FloatArray? = null
    private var counterfactualSoloValid: Boolean = false
    private var counterfactualClinchedOutcomes: FloatArray? = null
    private var counterfactualClinchedValid: Boolean = false

    private var cacheValid: Boolean = false
    private var cachedPlayerCount: Int = 0
    private var cachedCurrentPlayerIndex: Int = -1
    private var cachedIsMultiplayer: Boolean = false
    private val cachedOpenMasks: IntArray = IntArray(YahtzeeRules.MAX_PLAYERS)
    private val cachedCappedUppers: IntArray = IntArray(YahtzeeRules.MAX_PLAYERS)
    private val cachedGrandTotals: IntArray = IntArray(YahtzeeRules.MAX_PLAYERS)

    val probeOpenMasks: IntArray = IntArray(YahtzeeRules.MAX_PLAYERS)
    val probeCappedUppers: IntArray = IntArray(YahtzeeRules.MAX_PLAYERS)
    val probeGrandTotals: IntArray = IntArray(YahtzeeRules.MAX_PLAYERS)

    var outcomeTableComputations: Long = 0L
      private set

    var soloCounterfactualComputations: Long = 0L
      private set

    var clinchedCounterfactualComputations: Long = 0L
      private set

    fun getOrCreateSoloScratch(soloModel: MlpModel): SoloEvalScratch {
      val existing = soloScratch
      if (existing != null) return existing
      return SoloEvalScratch(soloModel).also { soloScratch = it }
    }

    fun getOrCreateMultiScratch(
      soloModel: MlpModel,
      multiModel: DeepSetsValueModel,
    ): MultiplayerEvalScratch {
      val existing = multiScratch
      if (existing != null) return existing
      return MultiplayerEvalScratch(soloModel, multiModel).also { multiScratch = it }
    }

    fun getOrCreateOpponentsBuf(): Array<OpponentSnapshot> {
      val existing = opponentsBuf
      if (existing != null) return existing
      val placeholder = OpponentSnapshot(0, 0, 0, 0f)
      return Array(YahtzeeRules.MAX_PLAYERS - 1) { placeholder }.also { opponentsBuf = it }
    }

    fun getOrCreateCounterfactualTurnScratch(): ExpertTurnScratch {
      val existing = counterfactualTurnScratch
      if (existing != null) return existing
      return ExpertTurnScratch().also { counterfactualTurnScratch = it }
    }

    fun getOrComputeSoloCounterfactualOutcomes(
      openMask: Int,
      cappedUpper: Int,
      soloModel: MlpModel,
      featureBuf: FloatArray,
      scratchA: FloatArray,
      scratchB: FloatArray,
    ): FloatArray {
      val existing = counterfactualSoloOutcomes
      if (counterfactualSoloValid && existing != null) return existing
      val out =
        existing
          ?: FloatArray(YahtzeeDiceMath.CATEGORY_COUNT * YahtzeeDiceMath.MAX_SCORE_SLOTS).also {
            counterfactualSoloOutcomes = it
          }
      ExpertTurnEvaluator.soloOutcomeTable(
        openMask = openMask,
        cappedUpper = cappedUpper,
        outcomeValues = out,
      ) { nextMask, nextUpper ->
        ExpertTurnEvaluator.predictSoloRemaining(
          soloModel = soloModel,
          openMask = nextMask,
          cappedUpper = nextUpper,
          featureBuf = featureBuf,
          scratchA = scratchA,
          scratchB = scratchB,
        )
      }
      counterfactualSoloValid = true
      soloCounterfactualComputations += 1L
      return out
    }

    fun getOrComputeClinchedSoloOutcomes(
      openMask: Int,
      soloModel: MlpModel,
      featureBuf: FloatArray,
      scratchA: FloatArray,
      scratchB: FloatArray,
    ): FloatArray {
      val existing = counterfactualClinchedOutcomes
      if (counterfactualClinchedValid && existing != null) return existing
      val out =
        existing
          ?: FloatArray(YahtzeeDiceMath.CATEGORY_COUNT * YahtzeeDiceMath.MAX_SCORE_SLOTS).also {
            counterfactualClinchedOutcomes = it
          }
      ExpertTurnEvaluator.soloOutcomeTable(
        openMask = openMask,
        cappedUpper = YahtzeeDiceMath.UPPER_BONUS_CAP,
        outcomeValues = out,
      ) { nextMask, nextUpper ->
        ExpertTurnEvaluator.predictSoloRemaining(
          soloModel = soloModel,
          openMask = nextMask,
          cappedUpper = nextUpper,
          featureBuf = featureBuf,
          scratchA = scratchA,
          scratchB = scratchB,
        )
      }
      counterfactualClinchedValid = true
      clinchedCounterfactualComputations += 1L
      return out
    }

    fun matchesCache(
      playerCount: Int,
      currentPlayerIndex: Int,
      isMultiplayer: Boolean,
    ): Boolean {
      if (
        !cacheValid ||
          cachedPlayerCount != playerCount ||
          cachedCurrentPlayerIndex != currentPlayerIndex ||
          cachedIsMultiplayer != isMultiplayer
      ) {
        return false
      }
      for (i in 0 until playerCount) {
        if (
          cachedOpenMasks[i] != probeOpenMasks[i] ||
            cachedCappedUppers[i] != probeCappedUppers[i] ||
            cachedGrandTotals[i] != probeGrandTotals[i]
        ) {
          return false
        }
      }
      return true
    }

    fun invalidateCache() {
      cacheValid = false
      counterfactualSoloValid = false
      counterfactualClinchedValid = false
    }

    fun commitCache(
      playerCount: Int,
      currentPlayerIndex: Int,
      isMultiplayer: Boolean,
    ) {
      cachedPlayerCount = playerCount
      cachedCurrentPlayerIndex = currentPlayerIndex
      cachedIsMultiplayer = isMultiplayer
      for (i in 0 until playerCount) {
        cachedOpenMasks[i] = probeOpenMasks[i]
        cachedCappedUppers[i] = probeCappedUppers[i]
        cachedGrandTotals[i] = probeGrandTotals[i]
      }
      cacheValid = true
      outcomeTableComputations += 1L
    }
  }

  companion object {
    const val SOLO_MODEL_RESOURCE_PATH: String = "com/yahtzeedice/app/bot/expert/expert_solo.ymodel"
    const val MULTI_MODEL_RESOURCE_PATH: String =
      "com/yahtzeedice/app/bot/expert/expert_multi.ymodel"

    /** Default strategy instance backed by the packaged trained `.ymodel` weights. */
    val DEFAULT: ExpertBotStrategy = ExpertBotStrategy()

    private const val MODEL_STREAM_BUFFER_BYTES: Int = 16 * 1024
    private val LFS_POINTER_PREFIX: ByteArray =
      "version https://git-lfs.github.com/spec/".toByteArray(Charsets.US_ASCII)

    internal fun loadSoloModelFromStream(path: String, stream: InputStream?): MlpModel =
      loadModelFromStream(path, stream, ExpertModelFormat::readSolo)

    internal fun loadMultiModelFromStream(path: String, stream: InputStream?): DeepSetsValueModel =
      loadModelFromStream(path, stream, ExpertModelFormat::readMultiplayer)

    private fun openModelResource(path: String): InputStream? =
      ExpertBotStrategy::class.java.classLoader?.getResourceAsStream(path)
        ?: Thread.currentThread().contextClassLoader?.getResourceAsStream(path)

    private fun loadDefaultSoloModel(): MlpModel =
      loadSoloModelFromStream(SOLO_MODEL_RESOURCE_PATH, openModelResource(SOLO_MODEL_RESOURCE_PATH))

    private fun loadDefaultMultiModel(): DeepSetsValueModel =
      loadMultiModelFromStream(
        MULTI_MODEL_RESOURCE_PATH,
        openModelResource(MULTI_MODEL_RESOURCE_PATH),
      )

    private inline fun <T> loadModelFromStream(
      path: String,
      stream: InputStream?,
      parser: (InputStream) -> T,
    ): T {
      val nonNullStream =
        stream
          ?: throw IllegalStateException(
            "Missing Expert bot model resource '$path'. Ensure :bot resources are packaged and Git LFS weights are fetched ('git lfs pull').",
          )
      return nonNullStream.use { raw ->
        val buffered = BufferedInputStream(raw, MODEL_STREAM_BUFFER_BYTES)
        buffered.mark(LFS_POINTER_PREFIX.size)
        val probe = ByteArray(LFS_POINTER_PREFIX.size)
        var totalRead = 0
        while (totalRead < probe.size) {
          val read = buffered.read(probe, totalRead, probe.size - totalRead)
          if (read < 0) break
          totalRead += read
        }
        if (totalRead == LFS_POINTER_PREFIX.size && probe.contentEquals(LFS_POINTER_PREFIX)) {
          throw IllegalStateException(
            "Expert bot model resource '$path' appears to be a Git LFS pointer rather than binary .ymodel weights. Run 'git lfs pull' to fetch the trained weights.",
          )
        }
        buffered.reset()
        parser(buffered)
      }
    }

    private fun validateSoloModelSchema(model: MlpModel) {
      require(model.inputDim == SoloFeatures.DIM && model.outputDim == 1) {
        "soloModel schema must be (${SoloFeatures.DIM} -> 1), got (${model.inputDim} -> ${model.outputDim})"
      }
    }

    private fun validateMultiplayerModelSchema(model: DeepSetsValueModel) {
      require(
        model.selfDim == MultiplayerFeatures.SELF_DIM &&
          model.oppDim == MultiplayerFeatures.OPP_DIM &&
          model.globalDim == MultiplayerFeatures.GLOBAL_DIM,
      ) {
        "multiModel schema must be (selfDim=${MultiplayerFeatures.SELF_DIM}, oppDim=${MultiplayerFeatures.OPP_DIM}, globalDim=${MultiplayerFeatures.GLOBAL_DIM}), got (selfDim=${model.selfDim}, oppDim=${model.oppDim}, globalDim=${model.globalDim})"
      }
    }
  }
}
