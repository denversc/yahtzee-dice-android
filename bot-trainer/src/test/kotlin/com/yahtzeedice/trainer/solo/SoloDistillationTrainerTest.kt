package com.yahtzeedice.trainer.solo

import com.yahtzeedice.app.bot.BotDecision
import com.yahtzeedice.app.bot.expert.Activation
import com.yahtzeedice.app.bot.expert.ExpertModelFormat
import com.yahtzeedice.app.bot.expert.ExpertTurnEvaluator
import com.yahtzeedice.app.bot.expert.ExpertTurnScratch
import com.yahtzeedice.app.bot.expert.MlpModel
import com.yahtzeedice.app.bot.expert.SoloEvalScratch
import com.yahtzeedice.app.bot.expert.SoloFeatures
import com.yahtzeedice.app.bot.expert.YahtzeeDiceMath
import com.yahtzeedice.app.engine.BotIntelligence
import com.yahtzeedice.app.engine.GamePhase
import com.yahtzeedice.app.engine.PlayerType
import com.yahtzeedice.app.engine.SetupPlayer
import com.yahtzeedice.app.engine.YahtzeeRules
import com.yahtzeedice.trainer.dp.ExactSoloDpSolver
import com.yahtzeedice.trainer.dp.SoloDpTable
import com.yahtzeedice.trainer.nn.DeterministicRng
import com.yahtzeedice.trainer.nn.TrainableMlp
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.doubles.shouldBeLessThanOrEqual
import io.kotest.matchers.floats.shouldBeGreaterThan
import io.kotest.matchers.floats.shouldBeGreaterThanOrEqual
import io.kotest.matchers.floats.shouldBeLessThan
import io.kotest.matchers.floats.shouldBeLessThanOrEqual
import io.kotest.matchers.longs.shouldBeGreaterThanOrEqual
import io.kotest.matchers.shouldBe
import kotlin.math.abs
import kotlin.random.Random
import org.junit.Test

class SoloDistillationTrainerTest {

  companion object {
    // Lazily solved once and shared read-only across tests so the suite stays fast.
    private val sharedDp: SoloDpTable by lazy { ExactSoloDpSolver.solve() }
    private val soloSetupPlayers: List<SetupPlayer> =
      listOf(SetupPlayer(name = "SoloEval", type = PlayerType.Bot(BotIntelligence.EXPERT)))
  }

  @Test
  fun exactPolicyEvaluatorMatchesDpOptimalStartValueAndIsWorkerCountInvariant() {
    val dp = sharedDp

    val startNs = System.nanoTime()
    val scoreDefault = ExactSoloPolicyEvaluator.evaluateExactExpectedScore(dp.values, dp)
    val evalMs = (System.nanoTime() - startNs) / 1_000_000L

    val scoreSingle =
      ExactSoloPolicyEvaluator.evaluateExactExpectedScore(dp.values, dp, workerCount = 1)
    val scoreQuad =
      ExactSoloPolicyEvaluator.evaluateExactExpectedScore(dp.values, dp, workerCount = 4)

    val drift = abs(scoreDefault - dp.optimalStartValue)
    println(
      "SoloDistillationTrainerTest: dpOpt=${dp.optimalStartValue} exactEval=$scoreDefault " +
        "drift=$drift evalMs=$evalMs",
    )

    drift shouldBeLessThanOrEqual 1e-3f
    scoreSingle.toBits() shouldBe scoreQuad.toBits()
    scoreSingle.toBits() shouldBe scoreDefault.toBits()

    // Non-zero garbage in terminal states (0..63) must be ignored (treated as exact 0f).
    val dirtyTerminalValues = dp.values.copyOf()
    for (u in 0..YahtzeeDiceMath.UPPER_BONUS_CAP) {
      dirtyTerminalValues[u] = 999.5f
    }
    val scoreDirtyTerminal =
      ExactSoloPolicyEvaluator.evaluateExactExpectedScore(dirtyTerminalValues, dp, workerCount = 4)
    scoreDirtyTerminal.toBits() shouldBe scoreDefault.toBits()
  }

  @Test
  fun exactPolicyEvaluatorPerturbedRandomAndZeroTablesAreSuboptimalAndMatchEngineMonteCarlo() {
    val dp = sharedDp
    val rng = DeterministicRng(424242L)

    // 1. Noisy perturbation around DP optimal values must score strictly below DP optimal.
    val perturbed = FloatArray(ExactSoloDpSolver.STATE_COUNT)
    for (idx in (YahtzeeDiceMath.UPPER_BONUS_CAP + 1) until ExactSoloDpSolver.STATE_COUNT) {
      if (dp.reachable[idx]) {
        perturbed[idx] = dp.values[idx] + (rng.nextGaussian() * 25.0).toFloat()
      }
    }
    val perturbedScore = ExactSoloPolicyEvaluator.evaluateExactExpectedScore(perturbed, dp)
    perturbedScore.isFinite().shouldBeTrue()
    perturbedScore shouldBeLessThanOrEqual (dp.optimalStartValue + 1e-3f)
    perturbedScore shouldBeLessThan (dp.optimalStartValue - 0.5f)

    // 2. Random value table must score substantially below DP optimal.
    val randomTable = FloatArray(ExactSoloDpSolver.STATE_COUNT)
    for (idx in (YahtzeeDiceMath.UPPER_BONUS_CAP + 1) until ExactSoloDpSolver.STATE_COUNT) {
      if (dp.reachable[idx]) {
        randomTable[idx] = (rng.nextFloat() * 400f) - 100f
      }
    }
    val randomScore = ExactSoloPolicyEvaluator.evaluateExactExpectedScore(randomTable, dp)
    randomScore.isFinite().shouldBeTrue()
    randomScore shouldBeLessThan (dp.optimalStartValue - 10f)

    // 3. All-zero value table (heavy ties, purely myopic turn scoring) vs constant-shifted table.
    val zeroTable = FloatArray(ExactSoloDpSolver.STATE_COUNT)
    val zeroScore = ExactSoloPolicyEvaluator.evaluateExactExpectedScore(zeroTable, dp)
    zeroScore.isFinite().shouldBeTrue()
    zeroScore shouldBeLessThan (dp.optimalStartValue - 10f)

    val shiftedTable = FloatArray(ExactSoloDpSolver.STATE_COUNT)
    for (idx in (YahtzeeDiceMath.UPPER_BONUS_CAP + 1) until ExactSoloDpSolver.STATE_COUNT) {
      if (dp.reachable[idx]) shiftedTable[idx] = 123.45f
    }
    val shiftedScore = ExactSoloPolicyEvaluator.evaluateExactExpectedScore(shiftedTable, dp)
    abs(shiftedScore - zeroScore) shouldBeLessThanOrEqual 1e-2f

    // Verify exact policy evaluator on all-zero table (heavily exercising tie-averaging and
    // early-stop logic) agrees with `:engine` Monte Carlo play of ExpertTurnEvaluator.
    val mcZeroAvg = evaluateTableMonteCarloThroughEngine(zeroTable, games = 2_000, seed = 777L)
    val zeroMcDiff = abs(mcZeroAvg - zeroScore.toDouble())
    println(
      "SoloDistillationTrainerTest: zeroExact=$zeroScore zeroMc=$mcZeroAvg diff=$zeroMcDiff " +
        "perturbed=$perturbedScore random=$randomScore",
    )
    zeroMcDiff shouldBeLessThanOrEqual 3.5

    // 4. MlpModel overload matches manual predictSoloRemaining table bit-for-bit across workers
    // and matches `:engine` Monte Carlo play of ExpertTurnEvaluator.decideSolo.
    val model =
      TrainableMlp.init(
          layerDims = intArrayOf(SoloFeatures.DIM, 16, 1),
          hiddenActivation = Activation.SILU,
          outputActivation = Activation.LINEAR,
          rng = DeterministicRng(9090L),
        )
        .toMlpModel()
    val modelScore2 =
      ExactSoloPolicyEvaluator.evaluateExactExpectedScore(model, dp, workerCount = 2)
    val modelScore4 =
      ExactSoloPolicyEvaluator.evaluateExactExpectedScore(model, dp, workerCount = 4)
    modelScore2.toBits() shouldBe modelScore4.toBits()

    val manualPreds = FloatArray(ExactSoloDpSolver.STATE_COUNT)
    val featBuf = FloatArray(SoloFeatures.DIM)
    val scratchA = FloatArray(model.maxLayerWidth)
    val scratchB = FloatArray(model.maxLayerWidth)
    for (idx in (YahtzeeDiceMath.UPPER_BONUS_CAP + 1) until ExactSoloDpSolver.STATE_COUNT) {
      if (dp.reachable[idx]) {
        manualPreds[idx] =
          ExpertTurnEvaluator.predictSoloRemaining(
            soloModel = model,
            openMask = idx ushr 6,
            cappedUpper = idx and 0x3F,
            featureBuf = featBuf,
            scratchA = scratchA,
            scratchB = scratchB,
          )
      }
    }
    val manualScore =
      ExactSoloPolicyEvaluator.evaluateExactExpectedScore(manualPreds, dp, workerCount = 4)
    modelScore4.toBits() shouldBe manualScore.toBits()

    val mcModelAvg = evaluateModelMonteCarloThroughEngine(model, games = 1_500, seed = 888L)
    abs(mcModelAvg - modelScore4.toDouble()) shouldBeLessThanOrEqual 4.0
  }

  @Test
  fun smokeTrainingDecreasesLossRoundTripsAndIsBitForBitDeterministic() {
    val dp = sharedDp
    val config = SoloTrainingConfig.SMOKE

    val logsRun1 = mutableListOf<String>()
    val startNs = System.nanoTime()
    val result1 = SoloDistillationTrainer.train(config = config, dp = dp, logger = logsRun1::add)
    val wallMs = (System.nanoTime() - startNs) / 1_000_000L

    val logsRun2 = mutableListOf<String>()
    val result2 = SoloDistillationTrainer.train(config = config, dp = dp, logger = logsRun2::add)

    for (line in logsRun1) {
      println(line)
    }
    println(
      "SoloDistillationTrainerTest: SMOKE wallMs=$wallMs resultElapsedMs=${result1.elapsedMillis}",
    )

    // 1. Elapsed duration metadata sanity (avoid tight wall-clock bounds that flake on shared CI).
    result1.elapsedMillis shouldBeGreaterThanOrEqual 0L

    // 2. Training loss strictly decreases across SMOKE epochs, and weighted RMSE drops well below
    // an untrained zero-output baseline.
    val epochLosses = extractLoggedEpochLosses(logsRun1)
    epochLosses.size shouldBe config.epochs
    epochLosses.last() shouldBeLessThan epochLosses.first()
    result1.weightedRmsePoints shouldBeLessThan 60f
    result1.uniformRmsePoints shouldBeLessThan 60f

    // 3. Valid finite metrics and schema.
    result1.exactDpOptimalValue.toBits() shouldBe dp.optimalStartValue.toBits()
    result1.exactPolicyValue.isFinite().shouldBeTrue()
    result1.exactPolicyValue shouldBeGreaterThan 0f
    result1.exactPolicyValue shouldBeLessThanOrEqual (dp.optimalStartValue + 1e-3f)
    result1.dpGap.toBits() shouldBe
      (result1.exactDpOptimalValue - result1.exactPolicyValue).toBits()
    result1.weightedRmsePoints.isFinite().shouldBeTrue()
    result1.weightedRmsePoints shouldBeGreaterThanOrEqual 0f
    result1.uniformRmsePoints.isFinite().shouldBeTrue()
    result1.uniformRmsePoints shouldBeGreaterThanOrEqual 0f
    result1.bestEpoch shouldBe config.epochs
    result1.config shouldBe config

    result1.model.inputDim shouldBe SoloFeatures.DIM
    result1.model.outputDim shouldBe 1
    result1.model.layers.map { it.outDim } shouldBe (config.hiddenDims + 1)
    result1.model.layers.dropLast(1).forEach { it.activation shouldBe Activation.SILU }
    result1.model.layers.last().activation shouldBe Activation.LINEAR

    // Verify returned exactPolicyValue matches direct ExactSoloPolicyEvaluator call bit-for-bit.
    val directExactScore = ExactSoloPolicyEvaluator.evaluateExactExpectedScore(result1.model, dp)
    result1.exactPolicyValue.toBits() shouldBe directExactScore.toBits()

    // 4. Clean round-trip through ExpertModelFormat.
    val bytes1 = ExpertModelFormat.toBytes(result1.model)
    val decoded = ExpertModelFormat.soloFromBytes(bytes1)
    decoded shouldBe result1.model
    ExpertModelFormat.sha256Hex(ExpertModelFormat.toBytes(decoded)) shouldBe
      ExpertModelFormat.sha256Hex(bytes1)

    // 5. Bit-for-bit identical across two runs with the same seed.
    val bytes2 = ExpertModelFormat.toBytes(result2.model)
    bytes1.contentEquals(bytes2).shouldBeTrue()
    result1.model shouldBe result2.model
    result1.exactPolicyValue.toBits() shouldBe result2.exactPolicyValue.toBits()
    result1.dpGap.toBits() shouldBe result2.dpGap.toBits()
    result1.weightedRmsePoints.toBits() shouldBe result2.weightedRmsePoints.toBits()
    result1.uniformRmsePoints.toBits() shouldBe result2.uniformRmsePoints.toBits()
    result1.bestEpoch shouldBe result2.bestEpoch
  }

  @Test
  fun fullDatasetExactPolicySelectionTracksBestCheckpointDeterministically() {
    val dp = sharedDp
    val config =
      SoloTrainingConfig(
        hiddenDims = listOf(16),
        epochs = 2,
        batchSize = 2048,
        warmupEpochs = 1,
        visitGames = 50,
        evalEveryEpochs = 1,
        seed = 123456L,
        maxStates = null,
      )

    val logs = mutableListOf<String>()
    val resA = SoloDistillationTrainer.train(config = config, dp = dp, logger = logs::add)
    val resB = SoloDistillationTrainer.train(config = config, dp = dp, logger = {})

    for (line in logs) {
      println(line)
    }

    val epochLosses = extractLoggedEpochLosses(logs)
    epochLosses.size shouldBe 2
    epochLosses[1] shouldBeLessThan epochLosses[0]

    // Best checkpoint matches the maximum logged epoch exact policy value and direct evaluation.
    val loggedPolicies = extractLoggedEpochExactPolicies(logs)
    loggedPolicies.size shouldBe 2
    val bestLoggedPolicy = loggedPolicies.max()
    abs(resA.exactPolicyValue - bestLoggedPolicy) shouldBeLessThanOrEqual 1e-3f

    val directPolicy = ExactSoloPolicyEvaluator.evaluateExactExpectedScore(resA.model, dp)
    resA.exactPolicyValue.toBits() shouldBe directPolicy.toBits()
    resA.exactPolicyValue shouldBeGreaterThan 100f
    resA.exactPolicyValue shouldBeLessThanOrEqual (dp.optimalStartValue + 1e-3f)
    resA.dpGap.toBits() shouldBe (resA.exactDpOptimalValue - resA.exactPolicyValue).toBits()
    resA.dpGap shouldBeGreaterThanOrEqual -1e-3f

    // Bit-for-bit determinism on full-dataset path too.
    ExpertModelFormat.toBytes(resA.model)
      .contentEquals(ExpertModelFormat.toBytes(resB.model))
      .shouldBeTrue()
    resA.exactPolicyValue.toBits() shouldBe resB.exactPolicyValue.toBits()
    resA.weightedRmsePoints.toBits() shouldBe resB.weightedRmsePoints.toBits()
    resA.uniformRmsePoints.toBits() shouldBe resB.uniformRmsePoints.toBits()
    resA.bestEpoch shouldBe resB.bestEpoch

    // Also verify single-worker execution path runs cleanly and matches multi-worker policy eval.
    val singleConfig =
      SoloTrainingConfig.SMOKE.copy(
        epochs = 2,
        evalEveryEpochs = 2,
        maxStates = 1_024,
        workerCount = 1,
      )
    val singleResult = SoloDistillationTrainer.train(config = singleConfig, dp = dp, logger = {})
    val multiWorkerEval =
      ExactSoloPolicyEvaluator.evaluateExactExpectedScore(singleResult.model, dp, workerCount = 4)
    singleResult.exactPolicyValue.toBits() shouldBe multiWorkerEval.toBits()
  }

  @Test
  fun validationRejectsInvalidConfigsAndEvaluatorInputs() {
    val dp = sharedDp

    shouldThrow<IllegalArgumentException> { SoloTrainingConfig(hiddenDims = listOf(32, 0)) }
    shouldThrow<IllegalArgumentException> { SoloTrainingConfig(epochs = 0) }
    shouldThrow<IllegalArgumentException> { SoloTrainingConfig(batchSize = 0) }
    shouldThrow<IllegalArgumentException> { SoloTrainingConfig(maxLearningRate = -1e-3f) }
    shouldThrow<IllegalArgumentException> {
      SoloTrainingConfig(maxLearningRate = 1e-3f, minLearningRate = 2e-3f)
    }
    shouldThrow<IllegalArgumentException> { SoloTrainingConfig(warmupEpochs = -1) }
    shouldThrow<IllegalArgumentException> { SoloTrainingConfig(weightDecay = -1e-4f) }
    shouldThrow<IllegalArgumentException> { SoloTrainingConfig(maxGradNorm = Float.NaN) }
    shouldThrow<IllegalArgumentException> { SoloTrainingConfig(visitGames = -1) }
    shouldThrow<IllegalArgumentException> { SoloTrainingConfig(visitEpsilonExplore = 1.1f) }
    shouldThrow<IllegalArgumentException> {
      SoloTrainingConfig(baseUniformWeight = 0f, visitLogWeightScale = 0f)
    }
    shouldThrow<IllegalArgumentException> {
      SoloTrainingConfig(baseUniformWeight = 0f, visitLogWeightScale = 2f, visitGames = 0)
    }
    shouldThrow<IllegalArgumentException> { SoloTrainingConfig(evalEveryEpochs = 0) }
    shouldThrow<IllegalArgumentException> { SoloTrainingConfig(workerCount = 0) }
    shouldThrow<IllegalArgumentException> { SoloTrainingConfig(maxStates = 0) }

    shouldThrow<IllegalArgumentException> {
      SoloDistillationTrainer.sampleWeight(visitCount = -1, config = SoloTrainingConfig.SMOKE)
    }

    // Wrong predValues size.
    shouldThrow<IllegalArgumentException> {
      ExactSoloPolicyEvaluator.evaluateExactExpectedScore(FloatArray(16), dp)
    }
    // Non-finite reachable predValues.
    val nanTable = dp.values.copyOf()
    nanTable[ExactSoloDpSolver.stateIndex(YahtzeeDiceMath.ALL_OPEN_MASK, 0)] = Float.NaN
    shouldThrow<IllegalArgumentException> {
      ExactSoloPolicyEvaluator.evaluateExactExpectedScore(nanTable, dp)
    }
    // Invalid workerCount.
    shouldThrow<IllegalArgumentException> {
      ExactSoloPolicyEvaluator.evaluateExactExpectedScore(dp.values, dp, workerCount = 0)
    }
    // Wrong MlpModel schema.
    val badInputModel =
      TrainableMlp.init(
          layerDims = intArrayOf(10, 8, 1),
          hiddenActivation = Activation.SILU,
          outputActivation = Activation.LINEAR,
          rng = DeterministicRng(1L),
        )
        .toMlpModel()
    shouldThrow<IllegalArgumentException> {
      ExactSoloPolicyEvaluator.evaluateExactExpectedScore(badInputModel, dp)
    }
    val badOutputModel =
      TrainableMlp.init(
          layerDims = intArrayOf(SoloFeatures.DIM, 8, 2),
          hiddenActivation = Activation.SILU,
          outputActivation = Activation.LINEAR,
          rng = DeterministicRng(2L),
        )
        .toMlpModel()
    shouldThrow<IllegalArgumentException> {
      ExactSoloPolicyEvaluator.evaluateExactExpectedScore(badOutputModel, dp)
    }
  }

  @Test
  fun precomputeSoloPredTableMatchesPredictSoloRemainingBitForBitAcrossWorkers() {
    val model =
      TrainableMlp.init(
          layerDims = intArrayOf(SoloFeatures.DIM, 16, 1),
          hiddenActivation = Activation.SILU,
          outputActivation = Activation.LINEAR,
          rng = DeterministicRng(4242L),
        )
        .toMlpModel()

    val tableSingle = precomputeSoloPredTable(model, workerCount = 1)
    val tableMulti = precomputeSoloPredTable(model, workerCount = 4)

    tableSingle.size shouldBe ExpertTurnEvaluator.SOLO_PRED_TABLE_SIZE
    tableMulti.size shouldBe ExpertTurnEvaluator.SOLO_PRED_TABLE_SIZE
    tableMulti.contentEquals(tableSingle).shouldBeTrue()

    // Terminal openMask == 0 entries must be exact +0.0f.
    for (u in 0..YahtzeeDiceMath.UPPER_BONUS_CAP) {
      tableMulti[u].toRawBits() shouldBe 0f.toRawBits()
    }

    // Verify bit-for-bit parity against ExpertTurnEvaluator.predictSoloRemaining across
    // boundary masks and deterministic sampled states.
    val featBuf = FloatArray(SoloFeatures.DIM)
    val scratchA = FloatArray(model.maxLayerWidth)
    val scratchB = FloatArray(model.maxLayerWidth)
    val probeMasks =
      intArrayOf(
        1,
        1 shl 5,
        1 shl 12,
        0x3F,
        0x1FC0,
        YahtzeeDiceMath.ALL_OPEN_MASK,
        YahtzeeDiceMath.ALL_OPEN_MASK xor 1,
        0x1555,
        0x0AAA,
      )
    for (mask in probeMasks) {
      for (u in intArrayOf(0, 1, 31, 51, 62, 63)) {
        val expected =
          ExpertTurnEvaluator.predictSoloRemaining(
            soloModel = model,
            openMask = mask,
            cappedUpper = u,
            featureBuf = featBuf,
            scratchA = scratchA,
            scratchB = scratchB,
          )
        tableMulti[(mask shl 6) or u].toRawBits() shouldBe expected.toRawBits()
      }
    }

    val rng = DeterministicRng(98765L)
    repeat(1_000) {
      val mask = 1 + rng.nextInt(YahtzeeDiceMath.ALL_OPEN_MASK)
      val u = rng.nextInt(YahtzeeDiceMath.UPPER_BONUS_CAP + 1)
      val expected =
        ExpertTurnEvaluator.predictSoloRemaining(
          soloModel = model,
          openMask = mask,
          cappedUpper = u,
          featureBuf = featBuf,
          scratchA = scratchA,
          scratchB = scratchB,
        )
      tableMulti[(mask shl 6) or u].toRawBits() shouldBe expected.toRawBits()
    }

    shouldThrow<IllegalArgumentException> { precomputeSoloPredTable(model, workerCount = 0) }
  }

  private fun extractLoggedEpochLosses(logs: List<String>): List<Float> {
    val regex = Regex("""epoch=\d+/\d+\s+loss=([0-9.eE+-]+)""")
    return logs.mapNotNull { line -> regex.find(line)?.groupValues?.get(1)?.toFloat() }
  }

  private fun extractLoggedEpochExactPolicies(logs: List<String>): List<Float> {
    val regex = Regex("""epoch=\d+/\d+\s+.*exactPolicy=([0-9.eE+-]+)""")
    return logs.mapNotNull { line -> regex.find(line)?.groupValues?.get(1)?.toFloat() }
  }

  private fun evaluateTableMonteCarloThroughEngine(
    predValues: FloatArray,
    games: Int,
    seed: Long,
  ): Double {
    val scratch = ExpertTurnScratch()
    var grandTotalSum = 0L
    for (g in 0 until games) {
      val rng = Random(seed + g.toLong() * 0x9E3779B97F4A7C15UL.toLong())
      var state = YahtzeeRules.startNewGame(soloSetupPlayers)
      while (state.phase != GamePhase.GAME_OVER) {
        val scorecard = checkNotNull(state.currentPlayer)
        val openMask = YahtzeeDiceMath.openMaskOf(scorecard)
        val cappedUpper = YahtzeeDiceMath.cappedUpperOf(scorecard)
        ExpertTurnEvaluator.soloOutcomeTable(
          openMask = openMask,
          cappedUpper = cappedUpper,
          outcomeValues = scratch.outcomeValues,
        ) { nextMask, nextUpper ->
          predValues[ExactSoloDpSolver.stateIndex(nextMask, nextUpper)]
        }

        state = YahtzeeRules.roll(state) { rng.nextInt(1, YahtzeeDiceMath.FACE_COUNT + 1) }
        while (true) {
          when (
            val decision =
              ExpertTurnEvaluator.decideFromOutcomeTable(
                dice = state.dice,
                held = state.held,
                rollCount = state.rollCount,
                openMask = openMask,
                outcomeValues = scratch.outcomeValues,
                scratch = scratch,
                random = rng,
              )
          ) {
            is BotDecision.Score -> {
              state = YahtzeeRules.scoreCategory(state, decision.category)
              break
            }
            is BotDecision.HoldAndRoll -> {
              val heldState = YahtzeeRules.setHeld(state, decision.targetHeld)
              state =
                YahtzeeRules.roll(heldState) { rng.nextInt(1, YahtzeeDiceMath.FACE_COUNT + 1) }
            }
          }
        }
      }
      grandTotalSum += state.players.single().grandTotal
    }
    return grandTotalSum.toDouble() / games.toDouble()
  }

  private fun evaluateModelMonteCarloThroughEngine(
    model: MlpModel,
    games: Int,
    seed: Long,
  ): Double {
    val scratch = SoloEvalScratch(model)
    var grandTotalSum = 0L
    for (g in 0 until games) {
      val rng = Random(seed + g.toLong() * 0x9E3779B97F4A7C15UL.toLong())
      var state = YahtzeeRules.startNewGame(soloSetupPlayers)
      while (state.phase != GamePhase.GAME_OVER) {
        val scorecard = checkNotNull(state.currentPlayer)
        val openMask = YahtzeeDiceMath.openMaskOf(scorecard)
        val cappedUpper = YahtzeeDiceMath.cappedUpperOf(scorecard)
        state = YahtzeeRules.roll(state) { rng.nextInt(1, YahtzeeDiceMath.FACE_COUNT + 1) }
        while (true) {
          when (
            val decision =
              ExpertTurnEvaluator.decideSolo(
                dice = state.dice,
                held = state.held,
                rollCount = state.rollCount,
                openMask = openMask,
                cappedUpper = cappedUpper,
                soloModel = model,
                scratch = scratch,
                random = rng,
              )
          ) {
            is BotDecision.Score -> {
              state = YahtzeeRules.scoreCategory(state, decision.category)
              break
            }
            is BotDecision.HoldAndRoll -> {
              val heldState = YahtzeeRules.setHeld(state, decision.targetHeld)
              state =
                YahtzeeRules.roll(heldState) { rng.nextInt(1, YahtzeeDiceMath.FACE_COUNT + 1) }
            }
          }
        }
      }
      grandTotalSum += state.players.single().grandTotal
    }
    return grandTotalSum.toDouble() / games.toDouble()
  }
}
