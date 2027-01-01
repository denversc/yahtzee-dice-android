package com.yahtzeedice.trainer.multiplayer

import com.yahtzeedice.app.bot.BotTemperament
import com.yahtzeedice.app.bot.expert.Activation
import com.yahtzeedice.app.bot.expert.DeepSetsValueModel
import com.yahtzeedice.app.bot.expert.ExpertTurnEvaluator
import com.yahtzeedice.app.bot.expert.MlpModel
import com.yahtzeedice.app.bot.expert.MultiplayerFeatures
import com.yahtzeedice.trainer.nn.AdamWOptimizer
import com.yahtzeedice.trainer.nn.DeepSetsGradBuffer
import com.yahtzeedice.trainer.nn.DeepSetsSample
import com.yahtzeedice.trainer.nn.DeterministicRng
import com.yahtzeedice.trainer.nn.ScalarLoss
import com.yahtzeedice.trainer.nn.TrainableDeepSets
import com.yahtzeedice.trainer.nn.cosineLearningRate
import com.yahtzeedice.trainer.solo.precomputeSoloPredTable
import java.util.ArrayDeque
import java.util.Locale
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.ThreadFactory
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Hyperparameters for Stage 2 Multiplayer RL training (Stage 2a Monte Carlo warm-start followed by
 * Stage 2b self-play / mixed-league `TD(lambda)` value iteration).
 *
 * Note on [oppEncoderHiddenDims]: the final element is the opponent embedding dimension (`embDim`);
 * preceding elements are hidden layer widths of `oppEncoder` (e.g., `listOf(64, 64)` builds a
 * 2-layer `29 -> 64 -> 64` encoder with `embDim = 64`).
 */
data class MultiplayerRlConfig(
  val oppEncoderHiddenDims: List<Int> = listOf(64, 64),
  val headHiddenDims: List<Int> = listOf(160, 160),
  val warmStartGames: Int = 60_000,
  val warmStartEpochs: Int = 10,
  val warmStartMaxLr: Float = 6e-4f,
  val warmStartMinLr: Float = 5e-5f,
  val rlIterations: Int = 16,
  val gamesPerIteration: Int = 16_000,
  val replayWindowIterations: Int = 4,
  val epochsPerIteration: Int = 3,
  val batchSize: Int = 1024,
  val rlMaxLr: Float = 2.5e-4f,
  val rlMinLr: Float = 1.5e-5f,
  val weightDecay: Float = 5e-4f,
  val maxGradNorm: Float = 2.0f,
  val tdLambda: Float = 0.85f,
  val initialExplorationNoise: Float = 0.015f,
  val finalExplorationNoise: Float = 0.002f,
  val initialEpsilonRandom: Float = 0.02f,
  val finalEpsilonRandom: Float = 0.002f,
  val maxLeagueSize: Int = 8,
  val leagueAddEveryIters: Int = 3,
  val valEveryIters: Int = 4,
  val valPairedGames2p: Int = 2_400,
  val valPairedGames4p: Int = 1_600,
  val seed: Long = 20260202L,
  val workerCount: Int = defaultWorkerCount(),
) {
  init {
    require(oppEncoderHiddenDims.isNotEmpty() && oppEncoderHiddenDims.all { it > 0 }) {
      "oppEncoderHiddenDims must be non-empty positive dimensions, got $oppEncoderHiddenDims"
    }
    require(headHiddenDims.all { it > 0 }) {
      "headHiddenDims must contain positive dimensions, got $headHiddenDims"
    }
    require(warmStartGames > 0) { "warmStartGames must be positive, got $warmStartGames" }
    require(warmStartEpochs > 0) { "warmStartEpochs must be positive, got $warmStartEpochs" }
    require(warmStartMaxLr.isFinite() && warmStartMaxLr > 0f) {
      "warmStartMaxLr must be finite and positive, got $warmStartMaxLr"
    }
    require(warmStartMinLr.isFinite() && warmStartMinLr in 0f..warmStartMaxLr) {
      "warmStartMinLr must be finite and in [0, warmStartMaxLr], got $warmStartMinLr"
    }
    require(rlIterations >= 0) { "rlIterations must be non-negative, got $rlIterations" }
    require(gamesPerIteration > 0) { "gamesPerIteration must be positive, got $gamesPerIteration" }
    require(replayWindowIterations > 0) {
      "replayWindowIterations must be positive, got $replayWindowIterations"
    }
    require(epochsPerIteration > 0) {
      "epochsPerIteration must be positive, got $epochsPerIteration"
    }
    require(batchSize > 0) { "batchSize must be positive, got $batchSize" }
    require(rlMaxLr.isFinite() && rlMaxLr > 0f) {
      "rlMaxLr must be finite and positive, got $rlMaxLr"
    }
    require(rlMinLr.isFinite() && rlMinLr in 0f..rlMaxLr) {
      "rlMinLr must be finite and in [0, rlMaxLr], got $rlMinLr"
    }
    require(weightDecay.isFinite() && weightDecay >= 0f) {
      "weightDecay must be finite and non-negative, got $weightDecay"
    }
    require(maxGradNorm.isFinite() && maxGradNorm >= 0f) {
      "maxGradNorm must be finite and non-negative, got $maxGradNorm"
    }
    require(tdLambda.isFinite() && tdLambda in 0f..1f) {
      "tdLambda must be finite and in [0, 1], got $tdLambda"
    }
    require(initialExplorationNoise.isFinite() && initialExplorationNoise >= 0f) {
      "initialExplorationNoise must be finite and non-negative, got $initialExplorationNoise"
    }
    require(finalExplorationNoise.isFinite() && finalExplorationNoise >= 0f) {
      "finalExplorationNoise must be finite and non-negative, got $finalExplorationNoise"
    }
    require(initialEpsilonRandom.isFinite() && initialEpsilonRandom in 0f..1f) {
      "initialEpsilonRandom must be finite and in [0, 1], got $initialEpsilonRandom"
    }
    require(finalEpsilonRandom.isFinite() && finalEpsilonRandom in 0f..1f) {
      "finalEpsilonRandom must be finite and in [0, 1], got $finalEpsilonRandom"
    }
    require(maxLeagueSize >= 0) { "maxLeagueSize must be non-negative, got $maxLeagueSize" }
    require(leagueAddEveryIters > 0) {
      "leagueAddEveryIters must be positive, got $leagueAddEveryIters"
    }
    require(valEveryIters > 0) { "valEveryIters must be positive, got $valEveryIters" }
    require(valPairedGames2p >= 2 && valPairedGames2p % 2 == 0) {
      "valPairedGames2p must be an even integer >= 2, got $valPairedGames2p"
    }
    require(valPairedGames4p >= 4 && valPairedGames4p % 4 == 0) {
      "valPairedGames4p must be a multiple of 4 >= 4, got $valPairedGames4p"
    }
    require(workerCount >= 1) { "workerCount must be >= 1, got $workerCount" }
  }

  companion object {
    fun defaultWorkerCount(): Int = Runtime.getRuntime().availableProcessors().coerceIn(1, 64)

    /** Full production training preset (316K simulated games across Stage 2a + Stage 2b). */
    val THOROUGH: MultiplayerRlConfig = MultiplayerRlConfig()

    /** Fast end-to-end smoke preset for unit tests and CI checks (`< 5` seconds). */
    val SMOKE: MultiplayerRlConfig =
      MultiplayerRlConfig(
        oppEncoderHiddenDims = listOf(16, 16),
        headHiddenDims = listOf(32, 32),
        warmStartGames = 60,
        warmStartEpochs = 2,
        rlIterations = 2,
        gamesPerIteration = 40,
        replayWindowIterations = 2,
        epochsPerIteration = 1,
        batchSize = 64,
        valEveryIters = 1,
        valPairedGames2p = 20,
        valPairedGames4p = 12,
      )
  }
}

/** Paired-dice validation metrics for a candidate `W_multi` checkpoint. */
data class MultiplayerValidationMetrics(
  val val2pVsSolo: Double,
  val val4pVsSolo: Double,
  val val2pVsAdv: Double,
  val compositeScore: Double,
)

/** Summary and trained models returned by [MultiplayerRlTrainer.train]. */
data class MultiplayerRlResult(
  val bestModel: DeepSetsValueModel,
  val finalModel: DeepSetsValueModel,
  val bestIteration: Int,
  val bestValScore: Double,
  val warmStartFinalBce: Double,
  val finalIterBce: Double,
  val totalGamesSimulated: Long,
  val elapsedMillis: Long,
  val config: MultiplayerRlConfig,
)

/**
 * Stage 2 Multiplayer RL Trainer for the zero-initialized Residual Logit DeepSets utility network
 * (`W_multi(s) = sigmoid(logit(globalFeatures[16]) + f_theta(s))`).
 *
 * Runs:
 * 0. **Stage 2-Init (`t = 0`)**: evaluates the zero-residual analytical Poisson-binomial baseline,
 *    seeding `bestModel` (`bestIteration = -1`) and (when `val2pVsSolo >= 0.48`) the self-play
 *    league so training can never regress below the calibrated analytical anchor.
 * 1. **Stage 2a Warm-Start**: pure Monte Carlo (`lambda = 1.0f`) mixing 50% clean `V_solo` and 50%
 *    explored `V_solo` (`noiseStdPoints` in `{4f, 8f, 14f}`) vs [MixedOpponentPool] so `W_multi`
 *    learns both accurate calibration and off-policy action contrast across 2P..6P.
 * 2. **Stage 2b RL Self-Play Loop**: iterative parallel deterministic simulation against the
 *    evolving `Mixed` opponent league (tracking both the explored learner seat and clean
 *    `currentModel` opponent seats), `TD(lambda)` targets computed from a frozen target network,
 *    rolling replay buffer, BCE-with-logits + AdamW updates, validated league gating, and
 *    paired-dice validation tracking the best checkpoint.
 */
object MultiplayerRlTrainer {
  internal val WARMSTART_EXPLORE_NOISE_STDS: FloatArray = floatArrayOf(4f, 8f, 14f)
  internal const val LEAGUE_MIN_VAL_2P_VS_SOLO: Double = 0.48
  internal const val LEAGUE_FALLBACK_MIN_ITER: Int = 2

  private const val SALT_MODEL_INIT: Long = 0x1111_2222_3333_4444L
  private const val SALT_WARMSTART_SIM: Long = 0x2222_3333_4444_5555L
  private const val SALT_WARMSTART_SHUFFLE: Long = 0x3333_4444_5555_6666L
  private const val SALT_RL_SHUFFLE: Long = 0x4444_5555_6666_7777L
  private const val SALT_RL_ITER_BASE: Long = 0x5555_6666_7777_8888L
  private const val SALT_SEAT_SETUP: Long = 0x6666_7777_8888_9999L
  private const val SALT_VAL_2P_SOLO: Long = 0x7777_8888_9999_AAAAL
  private const val SALT_VAL_4P_SOLO: Long = -0x7777_6666_5555_4445L
  private const val SALT_VAL_2P_ADV: Long = -0x6666_5555_4444_3334L

  private const val VAL_WEIGHT_2P_SOLO: Double = 0.45
  private const val VAL_WEIGHT_4P_SOLO: Double = 0.45
  private const val VAL_WEIGHT_2P_ADV: Double = 0.10

  private const val WORKER_PENDING: Int = 0
  private const val WORKER_RUNNING: Int = 1
  private const val WORKER_CANCELLED: Int = 2

  /**
   * Trains `W_multi` end-to-end starting from a trained Stage 1 [soloModel].
   *
   * When [soloPredTable] is omitted, precomputes an O(1) lookup table for [soloModel] once up front
   * so Stage 2 simulation and validation execute zero redundant `V_solo` MLP forward passes.
   */
  fun train(
    soloModel: MlpModel,
    config: MultiplayerRlConfig = MultiplayerRlConfig.THOROUGH,
    logger: (String) -> Unit = ::println,
    soloPredTable: FloatArray? = null,
  ): MultiplayerRlResult {
    validateSoloSchema(soloModel)
    if (soloPredTable != null) {
      require(soloPredTable.size == ExpertTurnEvaluator.SOLO_PRED_TABLE_SIZE) {
        "soloPredTable length (${soloPredTable.size}) != ${ExpertTurnEvaluator.SOLO_PRED_TABLE_SIZE}"
      }
    }
    val startNanos = System.nanoTime()

    val baseRng = DeterministicRng(config.seed)
    val initRng = baseRng.derive(SALT_MODEL_INIT)
    val trainable =
      TrainableDeepSets.init(
        selfDim = MultiplayerFeatures.SELF_DIM,
        oppDim = MultiplayerFeatures.OPP_DIM,
        globalDim = MultiplayerFeatures.GLOBAL_DIM,
        oppEncoderHiddenDims = config.oppEncoderHiddenDims.dropLast(1).toIntArray(),
        embDim = config.oppEncoderHiddenDims.last(),
        valueHeadHiddenDims = config.headHiddenDims.toIntArray(),
        hiddenActivation = Activation.SILU,
        oppOutputActivation = Activation.SILU,
        outputActivation = Activation.LINEAR,
        residualBaseGlobalIndex = MultiplayerFeatures.GLOBAL_INDEX_APPROX_TOP_HEAVY,
        zeroInitFinalLayer = true,
        rng = initRng,
      )

    val workerGradBuffers = Array(config.workerCount) { DeepSetsGradBuffer(trainable) }
    val workerSimScratches = Array(config.workerCount) { MultiplayerSimScratch() }
    val executor: ExecutorService? =
      if (config.workerCount > 1) newDaemonPool(config.workerCount - 1) else null

    try {
      val resolvedSoloPredTable =
        soloPredTable
          ?: precomputeSoloPredTable(
            soloModel = soloModel,
            workerCount = config.workerCount,
            executor = executor,
          )
      var totalGamesSimulated = 0L

      // -----------------------------------------------------------------------
      // Stage 2-Init (t = 0): Zero-Residual Baseline Evaluation & Seeding
      // -----------------------------------------------------------------------
      val initModel = trainable.toDeepSetsValueModel()
      val initVal =
        evaluateValidation(
          candidateModel = initModel,
          soloModel = soloModel,
          config = config,
          executor = executor,
          workerScratches = workerSimScratches,
          soloPredTable = resolvedSoloPredTable,
        )

      var bestModel = initModel
      var bestIteration = -1
      var bestValScore = initVal.compositeScore

      val league = ArrayDeque<DeepSetsValueModel>(config.maxLeagueSize + 1)
      var lastLeagueAddIter = -config.leagueAddEveryIters
      if (
        shouldAddCheckpointToLeague(
          leagueSize = league.size,
          maxLeagueSize = config.maxLeagueSize,
          iter = -1,
          lastLeagueAddIter = lastLeagueAddIter,
          leagueAddEveryIters = config.leagueAddEveryIters,
          val2pVsSolo = initVal.val2pVsSolo,
        )
      ) {
        addCheckpointToLeague(league, initModel, config.maxLeagueSize)
        lastLeagueAddIter = -1
      }

      logger(
        String.format(
          Locale.US,
          "[Stage2-Init] val2pVsSolo=%.4f val4pVsSolo=%.4f val2pVsAdv=%.4f composite=%.4f best=%d league=%d elapsed=%.1fs",
          initVal.val2pVsSolo,
          initVal.val4pVsSolo,
          initVal.val2pVsAdv,
          initVal.compositeScore,
          bestIteration,
          league.size,
          elapsedSeconds(startNanos),
        ),
      )

      // -----------------------------------------------------------------------
      // Stage 2a: Pure Monte Carlo Warm-Start (50% clean / 50% explored V_solo)
      // -----------------------------------------------------------------------
      val warmStartPool =
        MixedOpponentPool(
          soloModel = soloModel,
          leagueCheckpoints = emptyList(),
          currentModel = null,
        )
      val cleanSoloPolicy = SeatPolicy.SoloExpectedScore(soloModel = soloModel, noiseStdPoints = 0f)
      val exploredWarmStartPolicies =
        Array(WARMSTART_EXPLORE_NOISE_STDS.size) { idx ->
          SeatPolicy.SoloExpectedScore(
            soloModel = soloModel,
            noiseStdPoints = WARMSTART_EXPLORE_NOISE_STDS[idx],
          )
        }
      val warmStartSimSeed = mixSeed(config.seed, SALT_WARMSTART_SIM)
      val warmStartSamples =
        simulateBatchGames(
          gameCount = config.warmStartGames,
          baseSeed = warmStartSimSeed,
          pool = warmStartPool,
          learnerPolicySelector = { rng ->
            selectWarmStartLearnerPolicy(rng, cleanSoloPolicy, exploredWarmStartPolicies)
          },
          soloModel = soloModel,
          targetModel = null,
          tdLambda = 1.0f,
          workerCount = config.workerCount,
          executor = executor,
          workerScratches = workerSimScratches,
          soloPredTable = resolvedSoloPredTable,
        )
      totalGamesSimulated += config.warmStartGames.toLong()

      val warmInitBce =
        evaluateDatasetBce(
          model = trainable,
          samples = warmStartSamples,
          workerCount = config.workerCount,
          executor = executor,
          workerBuffers = workerGradBuffers,
        )

      val warmOptimizer =
        AdamWOptimizer(weightDecay = config.weightDecay, maxGradNorm = config.maxGradNorm)
      val warmShuffleRng = baseRng.derive(SALT_WARMSTART_SHUFFLE)
      val warmIndices = IntArray(warmStartSamples.size) { it }
      val warmBatchesPerEpoch = (warmStartSamples.size + config.batchSize - 1) / config.batchSize
      val totalWarmSteps = config.warmStartEpochs * warmBatchesPerEpoch
      val warmWarmupSteps = if (totalWarmSteps > 2) (totalWarmSteps / 10).coerceIn(1, 50) else 0

      var warmStep = 0
      for (epoch in 0 until config.warmStartEpochs) {
        warmShuffleRng.shuffle(warmIndices)
        var batchStart = 0
        while (batchStart < warmStartSamples.size) {
          val actualBatch = minOf(config.batchSize, warmStartSamples.size - batchStart)
          val lr =
            cosineLearningRate(
              step = warmStep,
              totalSteps = totalWarmSteps,
              maxLr = config.warmStartMaxLr,
              minLr = config.warmStartMinLr,
              warmupSteps = warmWarmupSteps,
            )
          trainable.trainMinibatch(
            samples = warmStartSamples,
            loss = ScalarLoss.BceWithLogits,
            optimizer = warmOptimizer,
            learningRate = lr,
            workerCount = config.workerCount,
            executor = executor,
            workerBuffers = workerGradBuffers,
            indices = warmIndices,
            batchStart = batchStart,
            batchSize = actualBatch,
          )
          batchStart += actualBatch
          warmStep += 1
        }
      }
      val warmStartFinalBce =
        evaluateDatasetBce(
          model = trainable,
          samples = warmStartSamples,
          workerCount = config.workerCount,
          executor = executor,
          workerBuffers = workerGradBuffers,
        )

      val warmStartModel = trainable.toDeepSetsValueModel()
      val baselineVal =
        evaluateValidation(
          candidateModel = warmStartModel,
          soloModel = soloModel,
          config = config,
          executor = executor,
          workerScratches = workerSimScratches,
          soloPredTable = resolvedSoloPredTable,
        )

      if (baselineVal.compositeScore > bestValScore) {
        bestValScore = baselineVal.compositeScore
        bestModel = warmStartModel
        bestIteration = 0
      }
      var finalModel = warmStartModel
      var finalIterBce = warmStartFinalBce

      if (
        shouldAddCheckpointToLeague(
          leagueSize = league.size,
          maxLeagueSize = config.maxLeagueSize,
          iter = 0,
          lastLeagueAddIter = lastLeagueAddIter,
          leagueAddEveryIters = config.leagueAddEveryIters,
          val2pVsSolo = baselineVal.val2pVsSolo,
        )
      ) {
        addCheckpointToLeague(league, warmStartModel, config.maxLeagueSize)
        lastLeagueAddIter = 0
      }

      logger(
        String.format(
          Locale.US,
          "[Stage2a] games=%d samples=%d epochs=%d initBce=%.5f finalBce=%.5f val2pVsSolo=%.4f val4pVsSolo=%.4f val2pVsAdv=%.4f composite=%.4f best=%d league=%d elapsed=%.1fs",
          config.warmStartGames,
          warmStartSamples.size,
          config.warmStartEpochs,
          warmInitBce,
          warmStartFinalBce,
          baselineVal.val2pVsSolo,
          baselineVal.val4pVsSolo,
          baselineVal.val2pVsAdv,
          baselineVal.compositeScore,
          bestIteration,
          league.size,
          elapsedSeconds(startNanos),
        ),
      )

      // -----------------------------------------------------------------------
      // Stage 2b: Self-Play / Mixed-League TD(lambda) RL Loop
      // -----------------------------------------------------------------------

      val replayWindow = ArrayDeque<List<DeepSetsSample>>(config.replayWindowIterations + 1)
      trainable.resetOptimizerState()
      val rlOptimizer =
        AdamWOptimizer(weightDecay = config.weightDecay, maxGradNorm = config.maxGradNorm)
      val rlShuffleRng = baseRng.derive(SALT_RL_SHUFFLE)

      for (iter in 1..config.rlIterations) {
        // Release retired DeepSets scratch cache entries between iterations.
        for (w in workerSimScratches.indices) {
          workerSimScratches[w].clearDeepSetsModelCaches()
        }

        val progress =
          if (config.rlIterations <= 1) {
            0.0
          } else {
            (iter - 1).toDouble() / (config.rlIterations - 1).toDouble()
          }
        val explorationNoise =
          (config.initialExplorationNoise +
              (config.finalExplorationNoise - config.initialExplorationNoise) * progress)
            .toFloat()
        val epsilonRandom =
          (config.initialEpsilonRandom +
              (config.finalEpsilonRandom - config.initialEpsilonRandom) * progress)
            .toFloat()

        val targetModel = trainable.toDeepSetsValueModel()
        val learnerPolicy =
          SeatPolicy.LearnerMultiplayer(
            multiModel = targetModel,
            soloModel = soloModel,
            explorationNoise = explorationNoise,
            epsilonRandomAction = epsilonRandom,
          )
        val opponentPool =
          MixedOpponentPool(
            soloModel = soloModel,
            leagueCheckpoints = league.toList(),
            currentModel = targetModel,
          )

        val iterSimSeed = mixSeed(config.seed, SALT_RL_ITER_BASE + iter.toLong())
        val iterSamples =
          simulateBatchGames(
            gameCount = config.gamesPerIteration,
            baseSeed = iterSimSeed,
            pool = opponentPool,
            learnerPolicy = learnerPolicy,
            soloModel = soloModel,
            targetModel = targetModel,
            tdLambda = config.tdLambda,
            workerCount = config.workerCount,
            executor = executor,
            workerScratches = workerSimScratches,
            soloPredTable = resolvedSoloPredTable,
          )
        totalGamesSimulated += config.gamesPerIteration.toLong()

        replayWindow.addLast(iterSamples)
        while (replayWindow.size > config.replayWindowIterations) {
          replayWindow.removeFirst()
        }

        var totalReplaySize = 0
        for (chunk in replayWindow) {
          totalReplaySize += chunk.size
        }
        val replaySamples = ArrayList<DeepSetsSample>(totalReplaySize)
        for (chunk in replayWindow) {
          replaySamples.addAll(chunk)
        }

        val rlIndices = IntArray(replaySamples.size) { it }
        val iterLr =
          if (config.rlIterations <= 1) {
            config.rlMaxLr
          } else {
            cosineLearningRate(
              step = iter - 1,
              totalSteps = config.rlIterations - 1,
              maxLr = config.rlMaxLr,
              minLr = config.rlMinLr,
              warmupSteps = 0,
            )
          }

        var iterEpochBce = 0.0
        for (epoch in 0 until config.epochsPerIteration) {
          rlShuffleRng.shuffle(rlIndices)
          var lossSum = 0.0
          var weightSum = 0.0
          var batchStart = 0
          while (batchStart < replaySamples.size) {
            val actualBatch = minOf(config.batchSize, replaySamples.size - batchStart)
            val metrics =
              trainable.trainMinibatch(
                samples = replaySamples,
                loss = ScalarLoss.BceWithLogits,
                optimizer = rlOptimizer,
                learningRate = iterLr,
                workerCount = config.workerCount,
                executor = executor,
                workerBuffers = workerGradBuffers,
                indices = rlIndices,
                batchStart = batchStart,
                batchSize = actualBatch,
              )
            lossSum += metrics.meanLoss.toDouble() * metrics.weightSum
            weightSum += metrics.weightSum
            batchStart += actualBatch
          }
          iterEpochBce = if (weightSum > 0.0) lossSum / weightSum else 0.0
        }
        finalIterBce = iterEpochBce

        val updatedModel = trainable.toDeepSetsValueModel()
        finalModel = updatedModel

        val shouldValidate = iter % config.valEveryIters == 0 || iter == config.rlIterations
        if (shouldValidate) {
          val valMetrics =
            evaluateValidation(
              candidateModel = updatedModel,
              soloModel = soloModel,
              config = config,
              executor = executor,
              workerScratches = workerSimScratches,
              soloPredTable = resolvedSoloPredTable,
            )
          if (valMetrics.compositeScore > bestValScore) {
            bestValScore = valMetrics.compositeScore
            bestModel = updatedModel
            bestIteration = iter
          }
          if (
            shouldAddCheckpointToLeague(
              leagueSize = league.size,
              maxLeagueSize = config.maxLeagueSize,
              iter = iter,
              lastLeagueAddIter = lastLeagueAddIter,
              leagueAddEveryIters = config.leagueAddEveryIters,
              val2pVsSolo = valMetrics.val2pVsSolo,
            )
          ) {
            addCheckpointToLeague(league, updatedModel, config.maxLeagueSize)
            lastLeagueAddIter = iter
          }
          logger(
            String.format(
              Locale.US,
              "[Stage2b] iter=%d/%d games=%d replay=%d bce=%.5f lr=%.2e val2pVsSolo=%.4f val4pVsSolo=%.4f val2pVsAdv=%.4f best=%d league=%d elapsed=%.1fs",
              iter,
              config.rlIterations,
              config.gamesPerIteration,
              replaySamples.size,
              iterEpochBce,
              iterLr,
              valMetrics.val2pVsSolo,
              valMetrics.val4pVsSolo,
              valMetrics.val2pVsAdv,
              bestIteration,
              league.size,
              elapsedSeconds(startNanos),
            ),
          )
        } else {
          logger(
            String.format(
              Locale.US,
              "[Stage2b] iter=%d/%d games=%d replay=%d bce=%.5f lr=%.2e val2pVsSolo=- val4pVsSolo=- val2pVsAdv=- league=%d elapsed=%.1fs",
              iter,
              config.rlIterations,
              config.gamesPerIteration,
              replaySamples.size,
              iterEpochBce,
              iterLr,
              league.size,
              elapsedSeconds(startNanos),
            ),
          )
        }
      }

      val elapsedMillis = ((System.nanoTime() - startNanos) / 1_000_000L).coerceAtLeast(0L)
      return MultiplayerRlResult(
        bestModel = bestModel,
        finalModel = finalModel,
        bestIteration = bestIteration,
        bestValScore = bestValScore,
        warmStartFinalBce = warmStartFinalBce,
        finalIterBce = finalIterBce,
        totalGamesSimulated = totalGamesSimulated,
        elapsedMillis = elapsedMillis,
        config = config,
      )
    } finally {
      if (executor != null) {
        shutdownAndAwaitTermination(executor)
      }
    }
  }

  /**
   * Selects a deterministic Stage 2a warm-start learner policy: 50% clean `V_solo` and 50% explored
   * `V_solo` sampled uniformly from [exploredSoloPolicies].
   */
  internal fun selectWarmStartLearnerPolicy(
    rng: DeterministicRng,
    cleanSoloPolicy: SeatPolicy.SoloExpectedScore,
    exploredSoloPolicies: Array<SeatPolicy.SoloExpectedScore>,
  ): SeatPolicy =
    if (rng.nextInt(2) == 0) {
      cleanSoloPolicy
    } else {
      exploredSoloPolicies[rng.nextInt(exploredSoloPolicies.size)]
    }

  /**
   * Returns `true` iff a validated checkpoint at [iter] with [val2pVsSolo] should be admitted to
   * the self-play league.
   *
   * Prevents weak checkpoints (`val2pVsSolo < 0.48`) from polluting the league while ensuring the
   * league is seeded by `iter >= 2` if no earlier checkpoint met the threshold.
   */
  internal fun shouldAddCheckpointToLeague(
    leagueSize: Int,
    maxLeagueSize: Int,
    iter: Int,
    lastLeagueAddIter: Int,
    leagueAddEveryIters: Int,
    val2pVsSolo: Double,
  ): Boolean {
    if (maxLeagueSize <= 0) return false
    if (leagueSize == 0) {
      return val2pVsSolo >= LEAGUE_MIN_VAL_2P_VS_SOLO || iter >= LEAGUE_FALLBACK_MIN_ITER
    }
    return (iter - lastLeagueAddIter >= leagueAddEveryIters) &&
      val2pVsSolo >= LEAGUE_MIN_VAL_2P_VS_SOLO
  }

  /**
   * Appends [checkpoint] to [league] and evicts oldest entries FIFO so `league.size` never exceeds
   * [maxLeagueSize].
   */
  internal fun addCheckpointToLeague(
    league: ArrayDeque<DeepSetsValueModel>,
    checkpoint: DeepSetsValueModel,
    maxLeagueSize: Int,
  ) {
    if (maxLeagueSize <= 0) return
    league.addLast(checkpoint)
    while (league.size > maxLeagueSize) {
      league.removeFirst()
    }
  }

  /**
   * Simulates [gameCount] deterministic games in parallel across [workerCount] threads and returns
   * all tracked [DeepSetsSample]s in exact ascending `(gameIndex, seatIndex)` order, producing
   * bit-for-bit identical output regardless of [workerCount].
   *
   * Tracks `learnerSeat` in every game plus any opponent seat whose [SeatPolicy.LearnerMultiplayer]
   * wraps the exact [targetModel] instance (`multiModel === targetModel`).
   */
  internal fun simulateBatchGames(
    gameCount: Int,
    baseSeed: Long,
    pool: MixedOpponentPool,
    learnerPolicy: SeatPolicy,
    soloModel: MlpModel,
    targetModel: DeepSetsValueModel?,
    tdLambda: Float,
    workerCount: Int,
    executor: ExecutorService?,
    workerScratches: Array<MultiplayerSimScratch>,
    soloPredTable: FloatArray? = null,
  ): List<DeepSetsSample> =
    simulateBatchGames(
      gameCount = gameCount,
      baseSeed = baseSeed,
      pool = pool,
      learnerPolicySelector = { learnerPolicy },
      soloModel = soloModel,
      targetModel = targetModel,
      tdLambda = tdLambda,
      workerCount = workerCount,
      executor = executor,
      workerScratches = workerScratches,
      soloPredTable = soloPredTable,
    )

  /**
   * Simulates [gameCount] deterministic games in parallel across [workerCount] threads using
   * [learnerPolicySelector] to pick the learner seat policy per game from its deterministic
   * per-game `setupRng`.
   */
  internal fun simulateBatchGames(
    gameCount: Int,
    baseSeed: Long,
    pool: MixedOpponentPool,
    learnerPolicySelector: (DeterministicRng) -> SeatPolicy,
    soloModel: MlpModel,
    targetModel: DeepSetsValueModel?,
    tdLambda: Float,
    workerCount: Int,
    executor: ExecutorService?,
    workerScratches: Array<MultiplayerSimScratch>,
    soloPredTable: FloatArray? = null,
  ): List<DeepSetsSample> {
    val effectiveWorkers = minOf(workerCount, gameCount).coerceAtLeast(1)
    val chunkLists = Array<ArrayList<DeepSetsSample>>(effectiveWorkers) { ArrayList() }
    val expectedSamplesPerGame = if (targetModel != null) 26 else 13

    runParallel(effectiveWorkers, executor) { workerIdx ->
      val chunkStart = (workerIdx.toLong() * gameCount / effectiveWorkers).toInt()
      val chunkEnd = ((workerIdx + 1).toLong() * gameCount / effectiveWorkers).toInt()
      val simScratch = workerScratches[workerIdx]
      val out = ArrayList<DeepSetsSample>((chunkEnd - chunkStart) * expectedSamplesPerGame)

      for (g in chunkStart until chunkEnd) {
        val gameSeed = deriveIndexedSeed(baseSeed, g)
        val setupRng = DeterministicRng(gameSeed).derive(SALT_SEAT_SETUP)
        val playerCount = pool.samplePlayerCount(setupRng)
        val learnerSeat = setupRng.nextInt(playerCount)
        val gameLearnerPolicy = learnerPolicySelector(setupRng)
        val policies =
          List(playerCount) { seat ->
            if (seat == learnerSeat) gameLearnerPolicy else pool.sampleOpponent(setupRng)
          }
        val trackedSeats =
          BooleanArray(playerCount) { seat ->
            seat == learnerSeat ||
              (targetModel != null &&
                (policies[seat] as? SeatPolicy.LearnerMultiplayer)?.multiModel === targetModel)
          }
        val result =
          MultiplayerGameSimulator.simulateGame(
            gameSeed = gameSeed,
            policies = policies,
            trackedSeats = trackedSeats,
            featureSoloModel = soloModel,
            scratch = simScratch,
            soloPredTable = soloPredTable,
          )
        for (tIdx in result.trajectories.indices) {
          val samples =
            MultiplayerGameSimulator.buildTrainingSamples(
              trajectory = result.trajectories[tIdx],
              targetModel = targetModel,
              lambda = tdLambda,
              scratch = simScratch,
            )
          out.addAll(samples)
        }
      }
      chunkLists[workerIdx] = out
    }

    var totalSize = 0
    for (w in 0 until effectiveWorkers) {
      totalSize += chunkLists[w].size
    }
    val combined = ArrayList<DeepSetsSample>(totalSize)
    for (w in 0 until effectiveWorkers) {
      combined.addAll(chunkLists[w])
    }
    return combined
  }

  /**
   * Evaluates [candidateModel] via paired-dice validation against `V_solo` (2P and 4P) and
   * `Advanced` (2P across all 4 temperaments) using fixed seeds derived from `config.seed`.
   */
  internal fun evaluateValidation(
    candidateModel: DeepSetsValueModel,
    soloModel: MlpModel,
    config: MultiplayerRlConfig,
    executor: ExecutorService?,
    workerScratches: Array<MultiplayerSimScratch>,
    soloPredTable: FloatArray? = null,
  ): MultiplayerValidationMetrics {
    val evalPolicy =
      SeatPolicy.LearnerMultiplayer(
        multiModel = candidateModel,
        soloModel = soloModel,
        explorationNoise = 0f,
        epsilonRandomAction = 0f,
      )
    val cleanSoloPolicy = SeatPolicy.SoloExpectedScore(soloModel = soloModel, noiseStdPoints = 0f)

    val val2pVsSolo =
      evaluatePaired2p(
        candidatePolicy = evalPolicy,
        opponentForPair = { cleanSoloPolicy },
        pairCount = config.valPairedGames2p / 2,
        baseSeed = mixSeed(config.seed, SALT_VAL_2P_SOLO),
        soloModel = soloModel,
        soloPredTable = soloPredTable,
        workerCount = config.workerCount,
        executor = executor,
        workerScratches = workerScratches,
      )

    val val4pVsSolo =
      evaluatePaired4p(
        candidatePolicy = evalPolicy,
        baselinePolicy = cleanSoloPolicy,
        quartetCount = config.valPairedGames4p / 4,
        baseSeed = mixSeed(config.seed, SALT_VAL_4P_SOLO),
        soloModel = soloModel,
        soloPredTable = soloPredTable,
        workerCount = config.workerCount,
        executor = executor,
        workerScratches = workerScratches,
      )

    val temperaments = BotTemperament.entries
    val val2pVsAdv =
      evaluatePaired2p(
        candidatePolicy = evalPolicy,
        opponentForPair = { pairIdx ->
          MixedOpponentPool.advancedPolicy(temperaments[pairIdx % temperaments.size])
        },
        pairCount = config.valPairedGames2p / 2,
        baseSeed = mixSeed(config.seed, SALT_VAL_2P_ADV),
        soloModel = soloModel,
        soloPredTable = soloPredTable,
        workerCount = config.workerCount,
        executor = executor,
        workerScratches = workerScratches,
      )

    val composite =
      VAL_WEIGHT_2P_SOLO * val2pVsSolo +
        VAL_WEIGHT_4P_SOLO * val4pVsSolo +
        VAL_WEIGHT_2P_ADV * val2pVsAdv
    return MultiplayerValidationMetrics(
      val2pVsSolo = val2pVsSolo,
      val4pVsSolo = val4pVsSolo,
      val2pVsAdv = val2pVsAdv,
      compositeScore = composite,
    )
  }

  private fun evaluatePaired2p(
    candidatePolicy: SeatPolicy,
    opponentForPair: (pairIndex: Int) -> SeatPolicy,
    pairCount: Int,
    baseSeed: Long,
    soloModel: MlpModel,
    soloPredTable: FloatArray?,
    workerCount: Int,
    executor: ExecutorService?,
    workerScratches: Array<MultiplayerSimScratch>,
  ): Double {
    val effectiveWorkers = minOf(workerCount, pairCount).coerceAtLeast(1)
    val pairRewards = DoubleArray(pairCount)

    runParallel(effectiveWorkers, executor) { workerIdx ->
      val start = (workerIdx.toLong() * pairCount / effectiveWorkers).toInt()
      val end = ((workerIdx + 1).toLong() * pairCount / effectiveWorkers).toInt()
      val simScratch = workerScratches[workerIdx]
      for (k in start until end) {
        val pairSeed = deriveIndexedSeed(baseSeed, k)
        val opp = opponentForPair(k)
        val resA =
          MultiplayerGameSimulator.simulateGame(
            gameSeed = pairSeed,
            policies = listOf(candidatePolicy, opp),
            featureSoloModel = soloModel,
            scratch = simScratch,
            soloPredTable = soloPredTable,
          )
        val resB =
          MultiplayerGameSimulator.simulateGame(
            gameSeed = pairSeed,
            policies = listOf(opp, candidatePolicy),
            featureSoloModel = soloModel,
            scratch = simScratch,
            soloPredTable = soloPredTable,
          )
        pairRewards[k] = resA.terminalRewards[0].toDouble() + resB.terminalRewards[1].toDouble()
      }
    }

    var total = 0.0
    for (k in 0 until pairCount) {
      total += pairRewards[k]
    }
    return total / (pairCount.toDouble() * 2.0)
  }

  private fun evaluatePaired4p(
    candidatePolicy: SeatPolicy,
    baselinePolicy: SeatPolicy,
    quartetCount: Int,
    baseSeed: Long,
    soloModel: MlpModel,
    soloPredTable: FloatArray?,
    workerCount: Int,
    executor: ExecutorService?,
    workerScratches: Array<MultiplayerSimScratch>,
  ): Double {
    val effectiveWorkers = minOf(workerCount, quartetCount).coerceAtLeast(1)
    val quartetRewards = DoubleArray(quartetCount)

    runParallel(effectiveWorkers, executor) { workerIdx ->
      val start = (workerIdx.toLong() * quartetCount / effectiveWorkers).toInt()
      val end = ((workerIdx + 1).toLong() * quartetCount / effectiveWorkers).toInt()
      val simScratch = workerScratches[workerIdx]
      for (k in start until end) {
        val quartetSeed = deriveIndexedSeed(baseSeed, k)
        var qSum = 0.0
        for (seat in 0 until 4) {
          val policies = List(4) { idx -> if (idx == seat) candidatePolicy else baselinePolicy }
          val res =
            MultiplayerGameSimulator.simulateGame(
              gameSeed = quartetSeed,
              policies = policies,
              featureSoloModel = soloModel,
              scratch = simScratch,
              soloPredTable = soloPredTable,
            )
          qSum += res.terminalRewards[seat].toDouble()
        }
        quartetRewards[k] = qSum
      }
    }

    var total = 0.0
    for (k in 0 until quartetCount) {
      total += quartetRewards[k]
    }
    return total / (quartetCount.toDouble() * 4.0)
  }

  private fun evaluateDatasetBce(
    model: TrainableDeepSets,
    samples: List<DeepSetsSample>,
    workerCount: Int,
    executor: ExecutorService?,
    workerBuffers: Array<DeepSetsGradBuffer>,
  ): Double {
    if (samples.isEmpty()) return 0.0
    val effectiveWorkers = minOf(workerCount, samples.size).coerceAtLeast(1)
    val partialLoss = DoubleArray(effectiveWorkers)
    val partialWeight = DoubleArray(effectiveWorkers)

    runParallel(effectiveWorkers, executor) { workerIdx ->
      val start = (workerIdx.toLong() * samples.size / effectiveWorkers).toInt()
      val end = ((workerIdx + 1).toLong() * samples.size / effectiveWorkers).toInt()
      val buf = workerBuffers[workerIdx]
      var lSum = 0.0
      var wSum = 0.0
      for (i in start until end) {
        val s = samples[i]
        if (s.weight == 0f) continue
        model.forward(s.selfFeatures, s.oppFeatures, s.oppCount, s.globalFeatures, buf)
        val logit = buf.lastLogit
        lSum += ScalarLoss.BceWithLogits.loss(logit, s.target).toDouble() * s.weight.toDouble()
        wSum += s.weight.toDouble()
      }
      partialLoss[workerIdx] = lSum
      partialWeight[workerIdx] = wSum
    }

    var totalLoss = 0.0
    var totalWeight = 0.0
    for (w in 0 until effectiveWorkers) {
      totalLoss += partialLoss[w]
      totalWeight += partialWeight[w]
    }
    return if (totalWeight > 0.0) totalLoss / totalWeight else 0.0
  }

  private fun elapsedSeconds(startNanos: Long): Double =
    ((System.nanoTime() - startNanos).coerceAtLeast(0L)).toDouble() / 1_000_000_000.0

  private fun mixSeed(seed: Long, salt: Long): Long = splitMix64(seed xor splitMix64(salt))

  private fun deriveIndexedSeed(baseSeed: Long, index: Int): Long =
    splitMix64(baseSeed + (index.toLong() + 1L) * -7046029254386353131L)

  private fun splitMix64(z: Long): Long {
    var x = z
    x = (x xor (x ushr 30)) * -4658895280553007687L
    x = (x xor (x ushr 27)) * -7723592293110705685L
    return x xor (x ushr 31)
  }

  private fun newDaemonPool(poolSize: Int): ExecutorService =
    Executors.newFixedThreadPool(
      poolSize,
      object : ThreadFactory {
        private val nextId = AtomicInteger(1)

        override fun newThread(r: Runnable): Thread =
          Thread(r, "multi-rl-worker-${nextId.getAndIncrement()}").apply { isDaemon = true }
      },
    )

  private class WorkerHandle(
    val future: Future<*>,
    val state: AtomicInteger,
    val doneLatch: CountDownLatch,
  )

  private fun runParallel(
    effectiveWorkers: Int,
    executor: ExecutorService?,
    task: (workerIdx: Int) -> Unit,
  ) {
    if (effectiveWorkers <= 1 || executor == null) {
      for (w in 0 until effectiveWorkers) {
        task(w)
      }
      return
    }
    val handles = ArrayList<WorkerHandle>(effectiveWorkers - 1)
    try {
      for (w in 1 until effectiveWorkers) {
        val workerIdx = w
        val state = AtomicInteger(WORKER_PENDING)
        val doneLatch = CountDownLatch(1)
        val future = executor.submit {
          if (!state.compareAndSet(WORKER_PENDING, WORKER_RUNNING)) {
            return@submit
          }
          try {
            task(workerIdx)
          } finally {
            doneLatch.countDown()
          }
        }
        handles.add(WorkerHandle(future, state, doneLatch))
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
          throw RuntimeException("Parallel RL worker interrupted", e)
        }
      }
    } catch (t: Throwable) {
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
    }
  }

  private fun shutdownAndAwaitTermination(executor: ExecutorService) {
    executor.shutdownNow()
    var wasInterrupted = false
    while (!executor.isTerminated) {
      try {
        executor.awaitTermination(1L, TimeUnit.SECONDS)
      } catch (_: InterruptedException) {
        wasInterrupted = true
      }
    }
    if (wasInterrupted) {
      Thread.currentThread().interrupt()
    }
  }
}
