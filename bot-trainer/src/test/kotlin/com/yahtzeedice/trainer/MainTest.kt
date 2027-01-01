package com.yahtzeedice.trainer

import com.yahtzeedice.app.bot.BotDecision
import com.yahtzeedice.app.bot.BotStrategies
import com.yahtzeedice.app.bot.ExpertBotStrategy
import com.yahtzeedice.app.bot.expert.Activation
import com.yahtzeedice.app.bot.expert.ExpertModelFormat
import com.yahtzeedice.app.bot.expert.MultiplayerFeatures
import com.yahtzeedice.app.bot.expert.SoloFeatures
import com.yahtzeedice.app.engine.BotIntelligence
import com.yahtzeedice.app.engine.PlayerType
import com.yahtzeedice.app.engine.SetupPlayer
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeRules
import com.yahtzeedice.trainer.eval.BenchmarkSuiteSummary
import com.yahtzeedice.trainer.eval.ExactDpSummary
import com.yahtzeedice.trainer.eval.ExpertProvenanceManifest
import com.yahtzeedice.trainer.eval.MultiplayerModelSummary
import com.yahtzeedice.trainer.eval.PairedMatchupMetrics
import com.yahtzeedice.trainer.eval.SoloBenchmarkMetrics
import com.yahtzeedice.trainer.eval.SoloModelSummary
import com.yahtzeedice.trainer.multiplayer.MultiplayerRlConfig
import com.yahtzeedice.trainer.nn.DeterministicRng
import com.yahtzeedice.trainer.nn.TrainableDeepSets
import com.yahtzeedice.trainer.nn.TrainableMlp
import com.yahtzeedice.trainer.solo.SoloTrainingConfig
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.doubles.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import java.io.ByteArrayInputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import kotlin.random.Random
import org.junit.Test

class MainTest {

  @Test
  fun parseCliArgsRecognizesHelpVariantsAndUsageText() {
    parseCliArgs(emptyArray()) shouldBe TrainerCliOptions.Help
    parseCliArgs(arrayOf("help")) shouldBe TrainerCliOptions.Help
    parseCliArgs(arrayOf("  HELP  ")) shouldBe TrainerCliOptions.Help
    parseCliArgs(arrayOf("--help")) shouldBe TrainerCliOptions.Help
    parseCliArgs(arrayOf("-h")) shouldBe TrainerCliOptions.Help
    parseCliArgs(arrayOf("train", "--help")) shouldBe TrainerCliOptions.Help
    parseCliArgs(arrayOf("train", "-h")) shouldBe TrainerCliOptions.Help
    parseCliArgs(arrayOf("eval", "--help")) shouldBe TrainerCliOptions.Help
    parseCliArgs(arrayOf("eval", "-h")) shouldBe TrainerCliOptions.Help

    val usage = usageText()
    usage shouldContain COMMAND_TRAIN
    usage shouldContain COMMAND_EVAL
    usage shouldContain "--preset"
    usage shouldContain "--out-dir"
    usage shouldContain "--verify-manifest"
    usage shouldContain "--update-manifest"
    usage shouldContain DEFAULT_SMOKE_OUT_DIR
  }

  @Test
  fun parseCliArgsTrainDefaultsAndSmokeSafetyGuard() {
    val thorough = parseCliArgs(arrayOf("train")) as TrainerCliOptions.Train
    thorough.preset shouldBe TrainerPreset.THOROUGH
    thorough.outDir shouldBe Path.of(DEFAULT_RESOURCE_DIR)
    thorough.soloOnly.shouldBeFalse()
    thorough.multiOnly.shouldBeFalse()
    thorough.soloModelPath shouldBe null
    thorough.workers shouldBe null
    thorough.evalDeals shouldBe null
    resolveEvalDeals(thorough) shouldBe EvalDealSchedule(2_500, 1_500, 1_500, 1_000)
    thorough.evalSoloGames shouldBe 5_000
    thorough.evalSeed shouldBe DEFAULT_EVAL_SEED
    thorough.skipEval.shouldBeFalse()

    // Safety guard: --preset smoke without explicit --out-dir NEVER targets production resources.
    val smokeDefault =
      parseCliArgs(arrayOf("TRAIN", "--preset", "smoke")) as TrainerCliOptions.Train
    smokeDefault.preset shouldBe TrainerPreset.SMOKE
    smokeDefault.outDir shouldBe Path.of(DEFAULT_SMOKE_OUT_DIR)
    (smokeDefault.outDir != Path.of(DEFAULT_RESOURCE_DIR)).shouldBeTrue()
    smokeDefault.evalDeals shouldBe null
    resolveEvalDeals(smokeDefault) shouldBe EvalDealSchedule(10, 6, 6, 4)
    smokeDefault.evalSoloGames shouldBe 20

    // Flag order independence: explicit --out-dir and --eval-deals before --preset smoke are kept.
    val smokeExplicitBefore =
      parseCliArgs(
        arrayOf(
          "train",
          "--out-dir",
          "custom/smoke-dir",
          "--eval-deals",
          "42",
          "--preset=SMOKE",
        ),
      )
        as TrainerCliOptions.Train
    smokeExplicitBefore.preset shouldBe TrainerPreset.SMOKE
    smokeExplicitBefore.outDir shouldBe Path.of("custom/smoke-dir")
    smokeExplicitBefore.evalDeals shouldBe 42
    resolveEvalDeals(smokeExplicitBefore) shouldBe EvalDealSchedule(42, 25, 25, 16)
    smokeExplicitBefore.evalSoloGames shouldBe DEFAULT_SMOKE_EVAL_SOLO_GAMES
  }

  @Test
  fun scaledAndResolvedEvalDealsApplyCalibratedPlayerCountScaling() {
    scaledEvalDeals(2_500) shouldBe DEFAULT_THOROUGH_EVAL_SCHEDULE
    scaledEvalDeals(2_500) shouldBe EvalDealSchedule(2_500, 1_500, 1_500, 1_000)
    scaledEvalDeals(1_000) shouldBe EvalDealSchedule(1_000, 600, 600, 400)
    scaledEvalDeals(10) shouldBe EvalDealSchedule(10, 6, 6, 4)
    scaledEvalDeals(4) shouldBe EvalDealSchedule(4, 2, 2, 1)
    scaledEvalDeals(2) shouldBe EvalDealSchedule(2, 1, 1, 1)
    scaledEvalDeals(1) shouldBe EvalDealSchedule(1, 1, 1, 1)
    shouldThrow<IllegalArgumentException> { scaledEvalDeals(0) }

    val evalDefault = parseCliArgs(arrayOf("eval")) as TrainerCliOptions.Eval
    evalDefault.deals shouldBe null
    resolveEvalDeals(evalDefault) shouldBe EvalDealSchedule(2_500, 1_500, 1_500, 1_000)
    evalDefault.soloGames shouldBe 5_000

    val evalExplicit = parseCliArgs(arrayOf("eval", "--deals", "500")) as TrainerCliOptions.Eval
    evalExplicit.deals shouldBe 500
    resolveEvalDeals(evalExplicit) shouldBe EvalDealSchedule(500, 300, 300, 200)
  }

  @Test
  fun parseCliArgsTrainAndEvalOverridesAndConfigBuilders() {
    val train =
      parseCliArgs(
        arrayOf(
          "  train  ",
          "--preset",
          "thorough",
          "--out-dir=out/custom",
          "--workers",
          "6",
          "--solo-epochs",
          "45",
          "--solo-seed",
          "-12345",
          "--warm-start-games",
          "5000",
          "--rl-iters",
          "10",
          "--rl-games-per-iter=2500",
          "--multi-seed",
          "987654321",
          "--eval-deals",
          "250",
          "--eval-solo-games",
          "500",
          "--eval-seed",
          "777",
          "--skip-eval",
        ),
      )
        as TrainerCliOptions.Train

    train.preset shouldBe TrainerPreset.THOROUGH
    train.outDir shouldBe Path.of("out/custom")
    train.workers shouldBe 6
    train.soloEpochs shouldBe 45
    train.soloSeed shouldBe -12345L
    train.warmStartGames shouldBe 5_000
    train.rlIters shouldBe 10
    train.rlGamesPerIter shouldBe 2_500
    train.multiSeed shouldBe 987654321L
    train.evalDeals shouldBe 250
    train.evalSoloGames shouldBe 500
    train.evalSeed shouldBe 777L
    train.skipEval.shouldBeTrue()

    val soloConfig = buildSoloConfig(train)
    soloConfig.hiddenDims shouldBe SoloTrainingConfig.THOROUGH.hiddenDims
    soloConfig.epochs shouldBe 45
    soloConfig.seed shouldBe -12345L
    soloConfig.workerCount shouldBe 6

    val multiConfig = buildMultiplayerConfig(train)
    multiConfig.oppEncoderHiddenDims shouldBe MultiplayerRlConfig.THOROUGH.oppEncoderHiddenDims
    multiConfig.headHiddenDims shouldBe MultiplayerRlConfig.THOROUGH.headHiddenDims
    multiConfig.warmStartGames shouldBe 5_000
    multiConfig.rlIterations shouldBe 10
    multiConfig.gamesPerIteration shouldBe 2_500
    multiConfig.seed shouldBe 987654321L
    multiConfig.workerCount shouldBe 6

    val multiOnly =
      parseCliArgs(
        arrayOf(
          "train",
          "--preset",
          "smoke",
          "--multi-only",
          "--solo-model",
          "saved/solo.ymodel",
          "--rl-iters",
          "0",
        ),
      )
        as TrainerCliOptions.Train
    multiOnly.multiOnly.shouldBeTrue()
    multiOnly.soloModelPath shouldBe Path.of("saved/solo.ymodel")
    multiOnly.rlIters shouldBe 0

    val evalDefault = parseCliArgs(arrayOf("Eval")) as TrainerCliOptions.Eval
    evalDefault.modelDir shouldBe Path.of(DEFAULT_RESOURCE_DIR)
    evalDefault.deals shouldBe null
    resolveEvalDeals(evalDefault) shouldBe DEFAULT_THOROUGH_EVAL_SCHEDULE
    evalDefault.soloGames shouldBe DEFAULT_THOROUGH_EVAL_SOLO_GAMES
    evalDefault.workers shouldBe null
    evalDefault.seed shouldBe DEFAULT_EVAL_SEED
    evalDefault.verifyManifest.shouldBeFalse()
    evalDefault.updateManifest.shouldBeFalse()

    val evalCustom =
      parseCliArgs(
        arrayOf(
          "eval",
          "--model-dir",
          "custom/models",
          "--deals=100",
          "--solo-games",
          "200",
          "--workers",
          "4",
          "--seed",
          "-99",
          "--verify-manifest",
          "--update-manifest",
        ),
      )
        as TrainerCliOptions.Eval
    evalCustom.modelDir shouldBe Path.of("custom/models")
    evalCustom.deals shouldBe 100
    evalCustom.soloGames shouldBe 200
    evalCustom.workers shouldBe 4
    evalCustom.seed shouldBe -99L
    evalCustom.verifyManifest.shouldBeTrue()
    evalCustom.updateManifest.shouldBeTrue()
  }

  @Test
  fun parseCliArgsRejectsUnknownFlagsMissingValuesAndConflicts() {
    shouldThrow<IllegalArgumentException> { parseCliArgs(arrayOf("unknown")) }.message shouldContain
      "Unknown command"

    shouldThrow<IllegalArgumentException> { parseCliArgs(arrayOf("train", "--bogus-flag")) }
      .message shouldContain "Unknown option"
    shouldThrow<IllegalArgumentException> { parseCliArgs(arrayOf("eval", "--bogus-flag")) }
      .message shouldContain "Unknown option"

    // Missing values at end of args or followed by another flag.
    shouldThrow<IllegalArgumentException> { parseCliArgs(arrayOf("train", "--out-dir")) }
      .message shouldContain "Missing value"
    shouldThrow<IllegalArgumentException> {
        parseCliArgs(arrayOf("train", "--out-dir", "--solo-only"))
      }
      .message shouldContain "Missing value"
    shouldThrow<IllegalArgumentException> { parseCliArgs(arrayOf("eval", "--deals")) }
      .message shouldContain "Missing value"
    shouldThrow<IllegalArgumentException> {
        parseCliArgs(arrayOf("eval", "--model-dir", "--verify-manifest"))
      }
      .message shouldContain "Missing value"

    // Boolean flags reject inline values.
    shouldThrow<IllegalArgumentException> { parseCliArgs(arrayOf("train", "--solo-only=true")) }
      .message shouldContain "does not accept a value"
    shouldThrow<IllegalArgumentException> {
        parseCliArgs(arrayOf("eval", "--verify-manifest=true"))
      }
      .message shouldContain "does not accept a value"

    // Invalid preset / numeric values / bounds.
    shouldThrow<IllegalArgumentException> { parseCliArgs(arrayOf("train", "--preset", "fast")) }
      .message shouldContain "Invalid --preset"
    shouldThrow<IllegalArgumentException> { parseCliArgs(arrayOf("train", "--workers", "0")) }
      .message shouldContain "--workers"
    shouldThrow<IllegalArgumentException> { parseCliArgs(arrayOf("train", "--solo-epochs", "0")) }
      .message shouldContain "--solo-epochs"
    shouldThrow<IllegalArgumentException> { parseCliArgs(arrayOf("train", "--rl-iters", "-1")) }
      .message shouldContain "--rl-iters"
    shouldThrow<IllegalArgumentException> { parseCliArgs(arrayOf("train", "--eval-deals", "0")) }
      .message shouldContain "--eval-deals"
    shouldThrow<IllegalArgumentException> { parseCliArgs(arrayOf("train", "--solo-seed", "abc")) }
      .message shouldContain "Invalid long"
    shouldThrow<IllegalArgumentException> { parseCliArgs(arrayOf("eval", "--deals", "0")) }
      .message shouldContain "--deals"
    shouldThrow<IllegalArgumentException> { parseCliArgs(arrayOf("eval", "--solo-games", "-5")) }
      .message shouldContain "--solo-games"

    // Conflicting flag combinations.
    shouldThrow<IllegalArgumentException> {
        parseCliArgs(arrayOf("train", "--solo-only", "--multi-only"))
      }
      .message shouldContain "Cannot specify both"
    shouldThrow<IllegalArgumentException> {
        parseCliArgs(arrayOf("train", "--solo-model", "solo.ymodel"))
      }
      .message shouldContain "--multi-only"
    shouldThrow<IllegalArgumentException> {
        parseCliArgs(arrayOf("train", "--multi-only", "--solo-epochs", "5"))
      }
      .message shouldContain "--solo-epochs"
    shouldThrow<IllegalArgumentException> {
        parseCliArgs(arrayOf("train", "--solo-only", "--rl-iters", "2"))
      }
      .message shouldContain "--rl-iters"
  }

  @Test
  fun endToEndSmokeTrainAndEvalVerifyAndUpdateManifestAndMultiOnlyFlow() {
    val tempDir = Files.createTempDirectory("yahtzee-trainer-smoke-")
    val multiOnlyDir = Files.createTempDirectory("yahtzee-trainer-multionly-")
    try {
      // 1. Full end-to-end smoke train via parsed CLI args.
      val trainArgs =
        arrayOf(
          "train",
          "--preset",
          "smoke",
          "--out-dir",
          tempDir.toString(),
          "--eval-deals",
          "4",
          "--eval-solo-games",
          "8",
        )
      val trainOptions = parseCliArgs(trainArgs) as TrainerCliOptions.Train
      val trainLogs = mutableListOf<String>()
      val trainSummary = runTrain(trainOptions, logger = trainLogs::add)

      val soloPath = tempDir.resolve(SOLO_MODEL_FILENAME)
      val multiPath = tempDir.resolve(MULTI_MODEL_FILENAME)
      val manifestPath = tempDir.resolve(MANIFEST_FILENAME)
      Files.isRegularFile(soloPath).shouldBeTrue()
      Files.isRegularFile(multiPath).shouldBeTrue()
      Files.isRegularFile(manifestPath).shouldBeTrue()

      // No stray atomic-write temp files left behind.
      Files.list(tempDir).use { stream ->
        val names = stream.map { it.fileName.toString() }.toList()
        names.none { it.endsWith(".tmp") }.shouldBeTrue()
      }

      // Reload both .ymodel files via ExpertModelFormat and verify SHA-256 & byte lengths.
      val soloBytes = Files.readAllBytes(soloPath)
      val multiBytes = Files.readAllBytes(multiPath)
      val reloadedSolo = ExpertModelFormat.soloFromBytes(soloBytes)
      val reloadedMulti = ExpertModelFormat.multiplayerFromBytes(multiBytes)
      reloadedSolo.inputDim shouldBe SoloFeatures.DIM
      reloadedSolo.outputDim shouldBe 1
      reloadedMulti.selfDim shouldBe MultiplayerFeatures.SELF_DIM
      reloadedMulti.oppDim shouldBe MultiplayerFeatures.OPP_DIM
      reloadedMulti.globalDim shouldBe MultiplayerFeatures.GLOBAL_DIM

      val manifestJson = Files.readString(manifestPath, StandardCharsets.UTF_8)
      manifestJson.endsWith("\n").shouldBeTrue()
      manifestJson.endsWith("\n\n").shouldBeFalse()
      val manifest = ExpertProvenanceManifest.decodeJson(manifestJson)

      manifest shouldBe trainSummary.manifest.shouldNotBeNull()
      manifest.soloModelPath shouldBe SOLO_RESOURCE_PATH
      manifest.multiplayerModelPath shouldBe MULTI_RESOURCE_PATH
      manifest.soloModel.sha256 shouldBe ExpertModelFormat.sha256Hex(soloBytes)
      manifest.soloModel.bytes shouldBe soloBytes.size.toLong()
      manifest.soloModel.parameterCount shouldBe reloadedSolo.parameterCount
      manifest.multiplayerModel.sha256 shouldBe ExpertModelFormat.sha256Hex(multiBytes)
      manifest.multiplayerModel.bytes shouldBe multiBytes.size.toLong()
      manifest.multiplayerModel.parameterCount shouldBe reloadedMulti.parameterCount
      manifest.exactDpBaseline.optimalStartValue shouldBeGreaterThan 245.0
      manifest.benchmarks.soloStats.games shouldBe 8
      manifest.benchmarks.twoPlayerVsAdvanced.pairedDeals shouldBe 4
      manifest.benchmarks.twoPlayerMultiVsSolo.pairedDeals shouldBe 4
      manifest.benchmarks.threePlayerMultiVsSolo.pairedDeals shouldBe 2
      manifest.benchmarks.fourPlayer2v2VsAdvanced.pairedDeals shouldBe 2
      manifest.benchmarks.fourPlayerMultiVsSolo.pairedDeals shouldBe 2
      manifest.benchmarks.sixPlayerMultiVsSolo.pairedDeals shouldBe 1

      val joinedLogs = trainLogs.joinToString("\n")
      joinedLogs shouldContain "### Expert Bot Benchmark Summary"
      joinedLogs shouldContain "2P Expert vs Advanced (1v1)"
      joinedLogs shouldContain "6P Multi vs Solo (1v5)"

      // 2. runEval with --verify-manifest succeeds and matches train benchmarks bit-for-bit.
      val evalOptions =
        parseCliArgs(
          arrayOf(
            "eval",
            "--model-dir",
            tempDir.toString(),
            "--deals",
            "4",
            "--solo-games",
            "8",
            "--seed",
            DEFAULT_EVAL_SEED.toString(),
            "--verify-manifest",
          ),
        )
          as TrainerCliOptions.Eval
      val evalSummary = runEval(evalOptions, logger = {})
      evalSummary.manifestVerified.shouldBeTrue()
      evalSummary.manifestUpdated.shouldBeFalse()
      evalSummary.soloSha256 shouldBe manifest.soloModel.sha256
      evalSummary.multiplayerSha256 shouldBe manifest.multiplayerModel.sha256
      evalSummary.benchmarks shouldBe manifest.benchmarks

      // 3. runEval with --update-manifest updates benchmarks in place while keeping model metadata.
      val updateOptions =
        parseCliArgs(
          arrayOf(
            "eval",
            "--model-dir",
            tempDir.toString(),
            "--deals",
            "2",
            "--solo-games",
            "4",
            "--seed",
            "99999",
            "--verify-manifest",
            "--update-manifest",
          ),
        )
          as TrainerCliOptions.Eval
      val updateSummary = runEval(updateOptions, logger = {})
      updateSummary.manifestVerified.shouldBeTrue()
      updateSummary.manifestUpdated.shouldBeTrue()
      val updatedManifest =
        ExpertProvenanceManifest.decodeJson(Files.readString(manifestPath, StandardCharsets.UTF_8))
      updatedManifest.exactDpBaseline shouldBe manifest.exactDpBaseline
      updatedManifest.soloModel shouldBe manifest.soloModel
      updatedManifest.multiplayerModel shouldBe manifest.multiplayerModel
      updatedManifest.benchmarks shouldBe updateSummary.benchmarks
      updatedManifest.benchmarks.soloStats.games shouldBe 4
      updatedManifest.benchmarks.twoPlayerVsAdvanced.pairedDeals shouldBe 2

      // 4. --multi-only loads existing solo model, copies it to outDir, preserves solo metrics,
      // runs Stage 2 RL, writes manifest, and verifies cleanly.
      val multiOnlyOptions =
        parseCliArgs(
          arrayOf(
            "train",
            "--preset",
            "smoke",
            "--multi-only",
            "--solo-model",
            soloPath.toString(),
            "--out-dir",
            multiOnlyDir.toString(),
            "--warm-start-games",
            "20",
            "--rl-iters",
            "1",
            "--rl-games-per-iter",
            "20",
            "--eval-deals",
            "2",
            "--eval-solo-games",
            "4",
          ),
        )
          as TrainerCliOptions.Train
      val multiOnlySummary = runTrain(multiOnlyOptions, logger = {})
      val multiOnlyManifest = multiOnlySummary.manifest.shouldNotBeNull()
      multiOnlyManifest.soloModel.sha256 shouldBe manifest.soloModel.sha256
      multiOnlyManifest.soloModel.epochs shouldBe manifest.soloModel.epochs
      multiOnlyManifest.soloModel.bestEpoch shouldBe manifest.soloModel.bestEpoch
      multiOnlyManifest.soloModel.exactPolicyScore.toBits() shouldBe
        manifest.soloModel.exactPolicyScore.toBits()
      multiOnlyManifest.soloModel.weightedRmsePoints.toBits() shouldBe
        manifest.soloModel.weightedRmsePoints.toBits()
      multiOnlyManifest.soloModel.uniformRmsePoints.toBits() shouldBe
        manifest.soloModel.uniformRmsePoints.toBits()
      multiOnlyManifest.multiplayerModel.rlIterations shouldBe 1

      val verifyMultiOnly =
        runEval(
          TrainerCliOptions.Eval(
            modelDir = multiOnlyDir,
            deals = 2,
            soloGames = 4,
            verifyManifest = true,
          ),
          logger = {},
        )
      verifyMultiOnly.manifestVerified.shouldBeTrue()

      // 5. Tampering with a recorded SHA-256 fails --verify-manifest cleanly.
      val tampered =
        updatedManifest.copy(
          multiplayerModel =
            updatedManifest.multiplayerModel.copy(
              sha256 = "0".repeat(64),
            ),
        )
      writeBytesAtomically(
        manifestPath,
        ExpertProvenanceManifest.encodeJson(tampered).toByteArray(StandardCharsets.UTF_8),
      )
      shouldThrow<IllegalStateException> {
          runEval(
            TrainerCliOptions.Eval(
              modelDir = tempDir,
              deals = 1,
              soloGames = 2,
              verifyManifest = true,
            ),
            logger = {},
          )
        }
        .message shouldContain "SHA-256 mismatch"
    } finally {
      deleteRecursively(tempDir)
      deleteRecursively(multiOnlyDir)
    }
  }

  @Test
  fun soloOnlyThenMultiOnlySkipEvalAndAbsentManifestUpdateFlow() {
    val dir = Files.createTempDirectory("yahtzee-trainer-staged-")
    try {
      // 1. --solo-only writes only expert_solo.ymodel.
      val soloOnlyOpts =
        parseCliArgs(
          arrayOf(
            "train",
            "--preset",
            "smoke",
            "--solo-only",
            "--solo-epochs",
            "1",
            "--out-dir",
            dir.toString(),
          ),
        )
          as TrainerCliOptions.Train
      val soloOnlySummary = runTrain(soloOnlyOpts, logger = {})
      Files.isRegularFile(dir.resolve(SOLO_MODEL_FILENAME)).shouldBeTrue()
      Files.exists(dir.resolve(MULTI_MODEL_FILENAME)).shouldBeFalse()
      Files.exists(dir.resolve(MANIFEST_FILENAME)).shouldBeFalse()
      soloOnlySummary.multiplayerModelPath shouldBe null
      soloOnlySummary.manifestPath shouldBe null

      // 2. --multi-only --skip-eval loads <out-dir>/expert_solo.ymodel and writes only multi model.
      val multiSkipOpts =
        parseCliArgs(
          arrayOf(
            "train",
            "--preset",
            "smoke",
            "--multi-only",
            "--skip-eval",
            "--warm-start-games",
            "20",
            "--rl-iters",
            "0",
            "--out-dir",
            dir.toString(),
          ),
        )
          as TrainerCliOptions.Train
      val multiSkipSummary = runTrain(multiSkipOpts, logger = {})
      Files.isRegularFile(dir.resolve(MULTI_MODEL_FILENAME)).shouldBeTrue()
      Files.exists(dir.resolve(MANIFEST_FILENAME)).shouldBeFalse()
      multiSkipSummary.soloSummary.sha256 shouldBe soloOnlySummary.soloSummary.sha256
      multiSkipSummary.soloSummary.epochs shouldBe 0
      multiSkipSummary.benchmarks shouldBe null
      multiSkipSummary.manifest shouldBe null

      // 3. eval --update-manifest skips cleanly when expert_manifest.json is absent.
      val evalNoManifest =
        runEval(
          TrainerCliOptions.Eval(
            modelDir = dir,
            deals = 1,
            soloGames = 2,
            updateManifest = true,
          ),
          logger = {},
        )
      evalNoManifest.manifestVerified.shouldBeFalse()
      evalNoManifest.manifestUpdated.shouldBeFalse()
      Files.exists(dir.resolve(MANIFEST_FILENAME)).shouldBeFalse()
    } finally {
      deleteRecursively(dir)
    }
  }

  @Test
  fun evalUpdateManifestFailsFastOnMismatchedWeightsAndLeavesManifestUnchanged() {
    val dir = Files.createTempDirectory("yahtzee-trainer-update-mismatch-")
    try {
      val soloModel =
        TrainableMlp.init(
            layerDims = intArrayOf(SoloFeatures.DIM, 8, 1),
            hiddenActivation = Activation.SILU,
            outputActivation = Activation.LINEAR,
            rng = DeterministicRng(101L),
          )
          .toMlpModel()
      val multiModel =
        TrainableDeepSets.init(
            selfDim = MultiplayerFeatures.SELF_DIM,
            oppDim = MultiplayerFeatures.OPP_DIM,
            globalDim = MultiplayerFeatures.GLOBAL_DIM,
            oppEncoderHiddenDims = intArrayOf(8),
            embDim = 4,
            valueHeadHiddenDims = intArrayOf(8),
            hiddenActivation = Activation.SILU,
            outputActivation = Activation.SIGMOID,
            rng = DeterministicRng(202L),
          )
          .toDeepSetsValueModel()

      val soloBytes = ExpertModelFormat.toBytes(soloModel)
      val multiBytes = ExpertModelFormat.toBytes(multiModel)
      val soloPath = dir.resolve(SOLO_MODEL_FILENAME)
      val multiPath = dir.resolve(MULTI_MODEL_FILENAME)
      val manifestPath = dir.resolve(MANIFEST_FILENAME)
      writeBytesAtomically(soloPath, soloBytes)
      writeBytesAtomically(multiPath, multiBytes)

      val matchingManifest =
        buildSyntheticManifest(
          soloSha256 = ExpertModelFormat.sha256Hex(soloBytes),
          soloBytes = soloBytes.size.toLong(),
          soloParams = soloModel.parameterCount,
          multiSha256 = ExpertModelFormat.sha256Hex(multiBytes),
          multiBytes = multiBytes.size.toLong(),
          multiParams = multiModel.parameterCount,
        )

      fun assertUpdateFailsFastUnchanged(
        manifestToWrite: ExpertProvenanceManifest,
        expectedErrorSubstring: String,
      ) {
        val serializedBytes =
          ExpertProvenanceManifest.encodeJson(manifestToWrite).toByteArray(StandardCharsets.UTF_8)
        writeBytesAtomically(manifestPath, serializedBytes)

        val logs = mutableListOf<String>()
        val evalOptions =
          parseCliArgs(
            arrayOf(
              "eval",
              "--model-dir",
              dir.toString(),
              "--deals",
              "1",
              "--solo-games",
              "2",
              "--update-manifest",
            ),
          )
            as TrainerCliOptions.Eval
        evalOptions.verifyManifest.shouldBeFalse()
        evalOptions.updateManifest.shouldBeTrue()

        shouldThrow<IllegalStateException> { runEval(evalOptions, logger = logs::add) }
          .message shouldContain expectedErrorSubstring

        // Fail fast before benchmark execution begins.
        logs.none { it.contains("Running paired-dice benchmark suite") }.shouldBeTrue()
        // Manifest must remain byte-for-byte untouched.
        Files.readAllBytes(manifestPath).contentEquals(serializedBytes).shouldBeTrue()
      }

      // 1. Solo SHA-256 mismatch.
      assertUpdateFailsFastUnchanged(
        manifestToWrite =
          matchingManifest.copy(
            soloModel = matchingManifest.soloModel.copy(sha256 = "a".repeat(64)),
          ),
        expectedErrorSubstring = "Solo model SHA-256 mismatch",
      )

      // 2. Solo byte size mismatch.
      assertUpdateFailsFastUnchanged(
        manifestToWrite =
          matchingManifest.copy(
            soloModel = matchingManifest.soloModel.copy(bytes = soloBytes.size.toLong() + 1L),
          ),
        expectedErrorSubstring = "Solo model byte size mismatch",
      )

      // 3. Multiplayer SHA-256 mismatch.
      assertUpdateFailsFastUnchanged(
        manifestToWrite =
          matchingManifest.copy(
            multiplayerModel = matchingManifest.multiplayerModel.copy(sha256 = "b".repeat(64)),
          ),
        expectedErrorSubstring = "Multiplayer model SHA-256 mismatch",
      )

      // 4. Multiplayer byte size mismatch.
      assertUpdateFailsFastUnchanged(
        manifestToWrite =
          matchingManifest.copy(
            multiplayerModel =
              matchingManifest.multiplayerModel.copy(bytes = multiBytes.size.toLong() + 1L),
          ),
        expectedErrorSubstring = "Multiplayer model byte size mismatch",
      )

      // 5. Replacing on-disk .ymodel weights against an otherwise valid manifest fails fast and
      // leaves expert_manifest.json byte-for-byte unchanged.
      val originalManifestBytes =
        ExpertProvenanceManifest.encodeJson(matchingManifest).toByteArray(StandardCharsets.UTF_8)
      writeBytesAtomically(manifestPath, originalManifestBytes)

      val alteredMultiModel =
        TrainableDeepSets.init(
            selfDim = MultiplayerFeatures.SELF_DIM,
            oppDim = MultiplayerFeatures.OPP_DIM,
            globalDim = MultiplayerFeatures.GLOBAL_DIM,
            oppEncoderHiddenDims = intArrayOf(8),
            embDim = 4,
            valueHeadHiddenDims = intArrayOf(8),
            hiddenActivation = Activation.SILU,
            outputActivation = Activation.SIGMOID,
            rng = DeterministicRng(999L),
          )
          .toDeepSetsValueModel()
      writeBytesAtomically(multiPath, ExpertModelFormat.toBytes(alteredMultiModel))

      val swappedLogs = mutableListOf<String>()
      shouldThrow<IllegalStateException> {
          runEval(
            TrainerCliOptions.Eval(
              modelDir = dir,
              deals = 1,
              soloGames = 2,
              verifyManifest = false,
              updateManifest = true,
            ),
            logger = swappedLogs::add,
          )
        }
        .message shouldContain "Multiplayer model SHA-256 mismatch"
      swappedLogs.none { it.contains("Running paired-dice benchmark suite") }.shouldBeTrue()
      Files.readAllBytes(manifestPath).contentEquals(originalManifestBytes).shouldBeTrue()

      // 6. Restoring matching weights allows --update-manifest (alone) to verify & update cleanly.
      writeBytesAtomically(multiPath, multiBytes)
      val updatedSummary =
        runEval(
          TrainerCliOptions.Eval(
            modelDir = dir,
            deals = 1,
            soloGames = 2,
            seed = 7777L,
            verifyManifest = false,
            updateManifest = true,
          ),
          logger = {},
        )
      updatedSummary.manifestVerified.shouldBeTrue()
      updatedSummary.manifestUpdated.shouldBeTrue()
      val updatedManifest =
        ExpertProvenanceManifest.decodeJson(Files.readString(manifestPath, StandardCharsets.UTF_8))
      updatedManifest.soloModel shouldBe matchingManifest.soloModel
      updatedManifest.multiplayerModel shouldBe matchingManifest.multiplayerModel
      updatedManifest.benchmarks shouldBe updatedSummary.benchmarks
      updatedManifest.benchmarks.soloStats.games shouldBe 2
      (updatedManifest.benchmarks != matchingManifest.benchmarks).shouldBeTrue()

      // 7. Missing manifest with --verify-manifest throws IllegalStateException before eval.
      Files.delete(manifestPath)
      val missingLogs = mutableListOf<String>()
      shouldThrow<IllegalStateException> {
          runEval(
            TrainerCliOptions.Eval(
              modelDir = dir,
              deals = 1,
              soloGames = 2,
              verifyManifest = true,
            ),
            logger = missingLogs::add,
          )
        }
        .message shouldContain "Manifest not found for --verify-manifest"
      missingLogs.none { it.contains("Running paired-dice benchmark suite") }.shouldBeTrue()
    } finally {
      deleteRecursively(dir)
    }
  }

  @Test
  fun packagedManifestMatchesCommittedWeightsAndSchema() {
    val classLoader = MainTest::class.java.classLoader.shouldNotBeNull()

    fun readRequiredResource(path: String): ByteArray =
      classLoader.getResourceAsStream(path)?.use { it.readBytes() }
        ?: error(
          "Missing packaged resource '$path'. Ensure :bot resources are on the classpath and Git LFS weights are fetched.",
        )

    val soloBytes = readRequiredResource(ExpertBotStrategy.SOLO_MODEL_RESOURCE_PATH)
    val multiBytes = readRequiredResource(ExpertBotStrategy.MULTI_MODEL_RESOURCE_PATH)
    val manifestBytes = readRequiredResource(ExpertProvenanceManifest.DEFAULT_MANIFEST_PATH)

    val manifest =
      ExpertProvenanceManifest.decodeJson(manifestBytes.toString(StandardCharsets.UTF_8))
    manifest.schemaVersion shouldBe ExpertProvenanceManifest.SCHEMA_VERSION
    manifest.soloModelPath shouldBe ExpertBotStrategy.SOLO_MODEL_RESOURCE_PATH
    manifest.multiplayerModelPath shouldBe ExpertBotStrategy.MULTI_MODEL_RESOURCE_PATH

    val soloSha256 = ExpertModelFormat.sha256Hex(soloBytes)
    val multiSha256 = ExpertModelFormat.sha256Hex(multiBytes)
    verifyManifestMatchesWeights(
      manifest = manifest,
      soloSha256 = soloSha256,
      soloBytes = soloBytes.size.toLong(),
      multiSha256 = multiSha256,
      multiBytes = multiBytes.size.toLong(),
      manifestPath = Path.of(ExpertProvenanceManifest.DEFAULT_MANIFEST_PATH),
    )

    val soloModel = ExpertModelFormat.readSolo(ByteArrayInputStream(soloBytes))
    soloModel.inputDim shouldBe SoloFeatures.DIM
    soloModel.outputDim shouldBe 1
    soloModel.parameterCount shouldBe manifest.soloModel.parameterCount
    soloModel.layers.dropLast(1).map { it.outDim } shouldBe manifest.soloModel.hiddenDims
    soloModel.layers.last().activation shouldBe Activation.LINEAR

    val multiModel = ExpertModelFormat.readMultiplayer(ByteArrayInputStream(multiBytes))
    multiModel.selfDim shouldBe MultiplayerFeatures.SELF_DIM
    multiModel.oppDim shouldBe MultiplayerFeatures.OPP_DIM
    multiModel.globalDim shouldBe MultiplayerFeatures.GLOBAL_DIM
    multiModel.parameterCount shouldBe manifest.multiplayerModel.parameterCount
    multiModel.oppEncoder.inputDim shouldBe MultiplayerFeatures.OPP_DIM
    multiModel.oppEncoder.layers.map { it.outDim } shouldBe
      manifest.multiplayerModel.oppEncoderHiddenDims
    multiModel.valueHead.inputDim shouldBe
      (MultiplayerFeatures.SELF_DIM + 2 * multiModel.embDim + MultiplayerFeatures.GLOBAL_DIM)
    multiModel.valueHead.outputDim shouldBe 1
    multiModel.valueHead.layers.dropLast(1).map { it.outDim } shouldBe
      manifest.multiplayerModel.headHiddenDims
    multiModel.residualBaseGlobalIndex shouldBe MultiplayerFeatures.GLOBAL_INDEX_APPROX_TOP_HEAVY
    multiModel.valueHead.layers.last().activation shouldBe Activation.LINEAR
  }

  @Test
  fun engineAndBotClassesAreReachableFromTrainer() {
    val start =
      YahtzeeRules.startNewGame(
        listOf(
          SetupPlayer(
            name = "Advanced",
            type = PlayerType.Bot(BotIntelligence.ADVANCED),
          ),
        ),
      )
    val rolled = YahtzeeRules.roll(start) { 6 }

    YahtzeeRules.standardScore(rolled.dice, YahtzeeCategory.YAHTZEE) shouldBe
      YahtzeeRules.YAHTZEE_POINTS

    val strategy = BotStrategies.resolve(BotIntelligence.ADVANCED)
    val decision = strategy.decide(rolled, Random(2026))
    (decision is BotDecision.Score && decision.category == YahtzeeCategory.YAHTZEE).shouldBeTrue()
  }

  private fun buildSyntheticManifest(
    soloSha256: String,
    soloBytes: Long,
    soloParams: Int,
    multiSha256: String,
    multiBytes: Long,
    multiParams: Int,
  ): ExpertProvenanceManifest {
    fun dummyMatchup(label: String, players: Int, seats: Int): PairedMatchupMetrics =
      PairedMatchupMetrics(
        label = label,
        playerCount = players,
        candidateSeats = seats,
        pairedDeals = 1,
        totalGames = players,
        seed = 1L,
        candidateWinOrFirstRate = 0.5,
        tieFirstRate = 0.0,
        candidateAvgRank = (players + 1) / 2.0,
        baselineAvgRank = (players + 1) / 2.0,
        candidateAvgTopHeavy = 0.5,
        baselineAvgTopHeavy = 0.5,
        topHeavyDelta = 0.0,
        topHeavyDeltaStdError = 0.0,
        topHeavyZScore = 0.0,
        candidateAvgScore = 200.0,
        baselineAvgScore = 200.0,
      )

    return ExpertProvenanceManifest(
      soloModelPath = SOLO_RESOURCE_PATH,
      multiplayerModelPath = MULTI_RESOURCE_PATH,
      exactDpBaseline =
        ExactDpSummary(
          optimalStartValue = 245.87,
          reachableStates = 413_184,
          solveMillis = 100L,
        ),
      soloModel =
        SoloModelSummary(
          sha256 = soloSha256,
          bytes = soloBytes,
          parameterCount = soloParams,
          hiddenDims = listOf(8),
          epochs = 1,
          seed = 101L,
          exactPolicyScore = 240.0,
          dpGap = 5.87,
          weightedRmsePoints = 1.0,
          uniformRmsePoints = 1.5,
          bestEpoch = 1,
          trainMillis = 50L,
        ),
      multiplayerModel =
        MultiplayerModelSummary(
          sha256 = multiSha256,
          bytes = multiBytes,
          parameterCount = multiParams,
          oppEncoderHiddenDims = listOf(8),
          headHiddenDims = listOf(8),
          warmStartGames = 10,
          rlIterations = 1,
          gamesPerIteration = 10,
          totalGamesSimulated = 20L,
          tdLambda = 0.8,
          seed = 202L,
          bestIteration = 1,
          warmStartBce = 0.5,
          finalBce = 0.4,
          trainMillis = 50L,
        ),
      benchmarks =
        BenchmarkSuiteSummary(
          soloStats =
            SoloBenchmarkMetrics(
              games = 2,
              seed = 1L,
              avgGrandTotal = 200.0,
              stdError = 1.0,
              upperBonusRate = 0.5,
              avgChance = 20.0,
              avgZeros = 1.0,
              advancedAvgGrandTotal = 195.0,
            ),
          twoPlayerVsAdvanced = dummyMatchup("2P Expert vs Advanced (1v1)", 2, 1),
          twoPlayerMultiVsSolo = dummyMatchup("2P Multi vs Solo (1v1)", 2, 1),
          threePlayerMultiVsSolo = dummyMatchup("3P Multi vs Solo (1v2)", 3, 1),
          fourPlayer2v2VsAdvanced = dummyMatchup("4P Expert vs Advanced (2v2)", 4, 2),
          fourPlayerMultiVsSolo = dummyMatchup("4P Multi vs Solo (1v3)", 4, 1),
          sixPlayerMultiVsSolo = dummyMatchup("6P Multi vs Solo (1v5)", 6, 1),
        ),
    )
  }

  private fun deleteRecursively(root: Path) {
    if (!Files.exists(root)) return
    Files.walk(root).use { stream ->
      stream.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
    }
  }
}
