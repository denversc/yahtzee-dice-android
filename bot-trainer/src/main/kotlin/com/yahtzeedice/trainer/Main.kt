package com.yahtzeedice.trainer

import com.yahtzeedice.app.bot.expert.DeepSetsValueModel
import com.yahtzeedice.app.bot.expert.ExpertModelFormat
import com.yahtzeedice.app.bot.expert.MlpModel
import com.yahtzeedice.app.bot.expert.MultiplayerFeatures
import com.yahtzeedice.app.bot.expert.SoloFeatures
import com.yahtzeedice.app.bot.expert.YahtzeeDiceMath
import com.yahtzeedice.trainer.dp.ExactSoloDpSolver
import com.yahtzeedice.trainer.dp.SoloDpTable
import com.yahtzeedice.trainer.eval.BenchmarkSuiteSummary
import com.yahtzeedice.trainer.eval.ExactDpSummary
import com.yahtzeedice.trainer.eval.ExpertProvenanceManifest
import com.yahtzeedice.trainer.eval.MultiplayerModelSummary
import com.yahtzeedice.trainer.eval.PairedDiceBenchmark
import com.yahtzeedice.trainer.eval.PairedMatchupMetrics
import com.yahtzeedice.trainer.eval.SoloModelSummary
import com.yahtzeedice.trainer.multiplayer.MultiplayerRlConfig
import com.yahtzeedice.trainer.multiplayer.MultiplayerRlTrainer
import com.yahtzeedice.trainer.nn.DeterministicRng
import com.yahtzeedice.trainer.solo.ExactSoloPolicyEvaluator
import com.yahtzeedice.trainer.solo.SoloDistillationTrainer
import com.yahtzeedice.trainer.solo.SoloTrainingConfig
import com.yahtzeedice.trainer.solo.precomputeSoloPredTable
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.Locale
import kotlin.math.sqrt
import kotlin.system.exitProcess

const val COMMAND_TRAIN: String = "train"
const val COMMAND_EVAL: String = "eval"
const val COMMAND_HELP: String = "help"

const val DEFAULT_RESOURCE_DIR: String = "bot/src/main/resources/com/yahtzeedice/app/bot/expert"
const val DEFAULT_SMOKE_OUT_DIR: String = "bot-trainer/build/smoke-expert-output"

const val SOLO_MODEL_FILENAME: String = "expert_solo.ymodel"
const val MULTI_MODEL_FILENAME: String = "expert_multi.ymodel"
const val MANIFEST_FILENAME: String = "expert_manifest.json"

const val SOLO_RESOURCE_PATH: String = "com/yahtzeedice/app/bot/expert/expert_solo.ymodel"
const val MULTI_RESOURCE_PATH: String = "com/yahtzeedice/app/bot/expert/expert_multi.ymodel"

const val DEFAULT_EVAL_SEED: Long = 20260303L
const val DEFAULT_THOROUGH_EVAL_DEALS_2P: Int = 2_500
const val DEFAULT_THOROUGH_EVAL_DEALS_3P: Int = 1_500
const val DEFAULT_THOROUGH_EVAL_DEALS_4P: Int = 1_500
const val DEFAULT_THOROUGH_EVAL_DEALS_6P: Int = 1_000
const val DEFAULT_THOROUGH_EVAL_DEALS: Int = DEFAULT_THOROUGH_EVAL_DEALS_2P
const val DEFAULT_SMOKE_EVAL_DEALS: Int = 10
const val DEFAULT_THOROUGH_EVAL_SOLO_GAMES: Int = 5_000
const val DEFAULT_SMOKE_EVAL_SOLO_GAMES: Int = 20

private const val SOLO_SEED_SALT_VISITS: Long = 0x51A1_0001L

/** Per-player-count paired-deal counts passed to [PairedDiceBenchmark.evaluateSuite]. */
data class EvalDealSchedule(
  val pairedDeals2p: Int,
  val pairedDeals3p: Int,
  val pairedDeals4p: Int,
  val pairedDeals6p: Int,
) {
  init {
    require(pairedDeals2p >= 1) { "pairedDeals2p must be >= 1, got $pairedDeals2p." }
    require(pairedDeals3p >= 1) { "pairedDeals3p must be >= 1, got $pairedDeals3p." }
    require(pairedDeals4p >= 1) { "pairedDeals4p must be >= 1, got $pairedDeals4p." }
    require(pairedDeals6p >= 1) { "pairedDeals6p must be >= 1, got $pairedDeals6p." }
  }
}

val DEFAULT_THOROUGH_EVAL_SCHEDULE: EvalDealSchedule =
  EvalDealSchedule(
    pairedDeals2p = DEFAULT_THOROUGH_EVAL_DEALS_2P,
    pairedDeals3p = DEFAULT_THOROUGH_EVAL_DEALS_3P,
    pairedDeals4p = DEFAULT_THOROUGH_EVAL_DEALS_4P,
    pairedDeals6p = DEFAULT_THOROUGH_EVAL_DEALS_6P,
  )

/** Training preset selecting production-strength (`THOROUGH`) vs fast pipeline smoke (`SMOKE`). */
enum class TrainerPreset(val cliName: String) {
  THOROUGH("thorough"),
  SMOKE("smoke"),
}

/** Parsed CLI invocation options for the `:bot-trainer` entrypoint. */
sealed interface TrainerCliOptions {
  data class Train(
    val preset: TrainerPreset = TrainerPreset.THOROUGH,
    val outDir: Path = defaultOutDirFor(preset),
    val soloOnly: Boolean = false,
    val multiOnly: Boolean = false,
    val soloModelPath: Path? = null,
    val workers: Int? = null,
    val soloEpochs: Int? = null,
    val soloSeed: Long? = null,
    val warmStartGames: Int? = null,
    val rlIters: Int? = null,
    val rlGamesPerIter: Int? = null,
    val multiSeed: Long? = null,
    val evalDeals: Int? = null,
    val evalSoloGames: Int = defaultEvalSoloGamesFor(preset),
    val evalSeed: Long = DEFAULT_EVAL_SEED,
    val skipEval: Boolean = false,
  ) : TrainerCliOptions {
    init {
      require(!(soloOnly && multiOnly)) { "Cannot specify both --solo-only and --multi-only." }
      require(soloModelPath == null || multiOnly) {
        "--solo-model can only be used with --multi-only."
      }
      require(soloEpochs == null || !multiOnly) {
        "--solo-epochs cannot be used with --multi-only."
      }
      require(!soloOnly || warmStartGames == null) {
        "--warm-start-games cannot be used with --solo-only."
      }
      require(!soloOnly || rlIters == null) { "--rl-iters cannot be used with --solo-only." }
      require(!soloOnly || rlGamesPerIter == null) {
        "--rl-games-per-iter cannot be used with --solo-only."
      }
      require(!soloOnly || multiSeed == null) { "--multi-seed cannot be used with --solo-only." }
      workers?.let { require(it >= 1) { "--workers must be >= 1, got $it." } }
      soloEpochs?.let { require(it >= 1) { "--solo-epochs must be >= 1, got $it." } }
      warmStartGames?.let { require(it >= 1) { "--warm-start-games must be >= 1, got $it." } }
      rlIters?.let { require(it >= 0) { "--rl-iters must be >= 0, got $it." } }
      rlGamesPerIter?.let { require(it >= 1) { "--rl-games-per-iter must be >= 1, got $it." } }
      evalDeals?.let { require(it >= 1) { "--eval-deals must be >= 1, got $it." } }
      require(evalSoloGames >= 1) { "--eval-solo-games must be >= 1, got $evalSoloGames." }
    }
  }

  data class Eval(
    val modelDir: Path = Path.of(DEFAULT_RESOURCE_DIR),
    val deals: Int? = null,
    val soloGames: Int = DEFAULT_THOROUGH_EVAL_SOLO_GAMES,
    val workers: Int? = null,
    val seed: Long = DEFAULT_EVAL_SEED,
    val verifyManifest: Boolean = false,
    val updateManifest: Boolean = false,
  ) : TrainerCliOptions {
    init {
      deals?.let { require(it >= 1) { "--deals must be >= 1, got $it." } }
      require(soloGames >= 1) { "--solo-games must be >= 1, got $soloGames." }
      workers?.let { require(it >= 1) { "--workers must be >= 1, got $it." } }
    }
  }

  data object Help : TrainerCliOptions
}

/** Artifacts and metrics produced by [runTrain]. */
data class TrainRunSummary(
  val outDir: Path,
  val dpSummary: ExactDpSummary,
  val soloModelPath: Path,
  val soloSummary: SoloModelSummary,
  val multiplayerModelPath: Path?,
  val multiplayerSummary: MultiplayerModelSummary?,
  val benchmarks: BenchmarkSuiteSummary?,
  val manifestPath: Path?,
  val manifest: ExpertProvenanceManifest?,
)

/** Verification status and benchmark metrics produced by [runEval]. */
data class EvalRunSummary(
  val modelDir: Path,
  val soloSha256: String,
  val multiplayerSha256: String,
  val manifestVerified: Boolean,
  val manifestUpdated: Boolean,
  val benchmarks: BenchmarkSuiteSummary,
)

/** Returns the default output directory for [preset], guarding production weights on smoke runs. */
fun defaultOutDirFor(preset: TrainerPreset): Path =
  when (preset) {
    TrainerPreset.THOROUGH -> Path.of(DEFAULT_RESOURCE_DIR)
    TrainerPreset.SMOKE -> Path.of(DEFAULT_SMOKE_OUT_DIR)
  }

fun defaultEvalDealsFor(preset: TrainerPreset): Int =
  when (preset) {
    TrainerPreset.THOROUGH -> DEFAULT_THOROUGH_EVAL_DEALS
    TrainerPreset.SMOKE -> DEFAULT_SMOKE_EVAL_DEALS
  }

fun defaultEvalSoloGamesFor(preset: TrainerPreset): Int =
  when (preset) {
    TrainerPreset.THOROUGH -> DEFAULT_THOROUGH_EVAL_SOLO_GAMES
    TrainerPreset.SMOKE -> DEFAULT_SMOKE_EVAL_SOLO_GAMES
  }

/**
 * Computes calibrated per-player-count deal counts scaled from a 2P base deal count [baseDeals2p]:
 * `2P: N`, `3P: max(1, 3*N/5)`, `4P: max(1, 3*N/5)`, `6P: max(1, 2*N/5)`.
 */
fun scaledEvalDeals(baseDeals2p: Int): EvalDealSchedule {
  require(baseDeals2p >= 1) { "baseDeals2p must be >= 1, got $baseDeals2p." }
  return EvalDealSchedule(
    pairedDeals2p = baseDeals2p,
    pairedDeals3p = ((baseDeals2p.toLong() * 3L) / 5L).coerceAtLeast(1L).toInt(),
    pairedDeals4p = ((baseDeals2p.toLong() * 3L) / 5L).coerceAtLeast(1L).toInt(),
    pairedDeals6p = ((baseDeals2p.toLong() * 2L) / 5L).coerceAtLeast(1L).toInt(),
  )
}

/** Resolves the per-player-count evaluation deal schedule for [options]. */
fun resolveEvalDeals(options: TrainerCliOptions.Train): EvalDealSchedule =
  when {
    options.evalDeals != null -> scaledEvalDeals(options.evalDeals)
    options.preset == TrainerPreset.THOROUGH -> DEFAULT_THOROUGH_EVAL_SCHEDULE
    else -> scaledEvalDeals(DEFAULT_SMOKE_EVAL_DEALS)
  }

/** Resolves the per-player-count evaluation deal schedule for [options]. */
fun resolveEvalDeals(options: TrainerCliOptions.Eval): EvalDealSchedule =
  if (options.deals != null) {
    scaledEvalDeals(options.deals)
  } else {
    DEFAULT_THOROUGH_EVAL_SCHEDULE
  }

/**
 * Parses CLI arguments into [TrainerCliOptions].
 *
 * Throws [IllegalArgumentException] with a clear diagnostic on unknown commands/flags, missing
 * option values, invalid numbers, or conflicting options.
 */
fun parseCliArgs(args: Array<String>): TrainerCliOptions {
  if (args.isEmpty()) return TrainerCliOptions.Help
  return when (val cmd = args[0].trim().lowercase(Locale.US)) {
    COMMAND_HELP,
    "--help",
    "-h" -> TrainerCliOptions.Help
    COMMAND_TRAIN -> parseTrainArgs(args)
    COMMAND_EVAL -> parseEvalArgs(args)
    else ->
      throw IllegalArgumentException(
        "Unknown command: '${args[0]}'. Expected '$COMMAND_TRAIN', '$COMMAND_EVAL', or '$COMMAND_HELP'.",
      )
  }
}

private fun parseTrainArgs(args: Array<String>): TrainerCliOptions {
  for (idx in 1 until args.size) {
    if (args[idx] == "--help" || args[idx] == "-h") {
      return TrainerCliOptions.Help
    }
  }

  var preset = TrainerPreset.THOROUGH
  var explicitOutDir: Path? = null
  var soloOnly = false
  var multiOnly = false
  var soloModelPath: Path? = null
  var workers: Int? = null
  var soloEpochs: Int? = null
  var soloSeed: Long? = null
  var warmStartGames: Int? = null
  var rlIters: Int? = null
  var rlGamesPerIter: Int? = null
  var multiSeed: Long? = null
  var explicitEvalDeals: Int? = null
  var explicitEvalSoloGames: Int? = null
  var evalSeed = DEFAULT_EVAL_SEED
  var skipEval = false

  var i = 1
  while (i < args.size) {
    val raw = args[i]
    val (flag, inlineValue) = splitFlagToken(raw)
    when (flag) {
      "--preset" -> {
        val (value, nextIdx) = requireFlagValue(flag, inlineValue, args, i)
        preset = parsePreset(value)
        i = nextIdx
      }
      "--out-dir" -> {
        val (value, nextIdx) = requireFlagValue(flag, inlineValue, args, i)
        explicitOutDir = Path.of(value)
        i = nextIdx
      }
      "--solo-only" -> {
        requireNoInlineValue(flag, inlineValue, raw)
        soloOnly = true
        i += 1
      }
      "--multi-only" -> {
        requireNoInlineValue(flag, inlineValue, raw)
        multiOnly = true
        i += 1
      }
      "--solo-model" -> {
        val (value, nextIdx) = requireFlagValue(flag, inlineValue, args, i)
        soloModelPath = Path.of(value)
        i = nextIdx
      }
      "--workers" -> {
        val (value, nextIdx) = requireFlagValue(flag, inlineValue, args, i)
        workers = parseIntFlag(flag, value, minValue = 1)
        i = nextIdx
      }
      "--solo-epochs" -> {
        val (value, nextIdx) = requireFlagValue(flag, inlineValue, args, i)
        soloEpochs = parseIntFlag(flag, value, minValue = 1)
        i = nextIdx
      }
      "--solo-seed" -> {
        val (value, nextIdx) = requireFlagValue(flag, inlineValue, args, i)
        soloSeed = parseLongFlag(flag, value)
        i = nextIdx
      }
      "--warm-start-games" -> {
        val (value, nextIdx) = requireFlagValue(flag, inlineValue, args, i)
        warmStartGames = parseIntFlag(flag, value, minValue = 1)
        i = nextIdx
      }
      "--rl-iters" -> {
        val (value, nextIdx) = requireFlagValue(flag, inlineValue, args, i)
        rlIters = parseIntFlag(flag, value, minValue = 0)
        i = nextIdx
      }
      "--rl-games-per-iter" -> {
        val (value, nextIdx) = requireFlagValue(flag, inlineValue, args, i)
        rlGamesPerIter = parseIntFlag(flag, value, minValue = 1)
        i = nextIdx
      }
      "--multi-seed" -> {
        val (value, nextIdx) = requireFlagValue(flag, inlineValue, args, i)
        multiSeed = parseLongFlag(flag, value)
        i = nextIdx
      }
      "--eval-deals" -> {
        val (value, nextIdx) = requireFlagValue(flag, inlineValue, args, i)
        explicitEvalDeals = parseIntFlag(flag, value, minValue = 1)
        i = nextIdx
      }
      "--eval-solo-games" -> {
        val (value, nextIdx) = requireFlagValue(flag, inlineValue, args, i)
        explicitEvalSoloGames = parseIntFlag(flag, value, minValue = 1)
        i = nextIdx
      }
      "--eval-seed" -> {
        val (value, nextIdx) = requireFlagValue(flag, inlineValue, args, i)
        evalSeed = parseLongFlag(flag, value)
        i = nextIdx
      }
      "--skip-eval" -> {
        requireNoInlineValue(flag, inlineValue, raw)
        skipEval = true
        i += 1
      }
      else -> throw IllegalArgumentException("Unknown option for '$COMMAND_TRAIN': '$raw'.")
    }
  }

  return TrainerCliOptions.Train(
    preset = preset,
    outDir = explicitOutDir ?: defaultOutDirFor(preset),
    soloOnly = soloOnly,
    multiOnly = multiOnly,
    soloModelPath = soloModelPath,
    workers = workers,
    soloEpochs = soloEpochs,
    soloSeed = soloSeed,
    warmStartGames = warmStartGames,
    rlIters = rlIters,
    rlGamesPerIter = rlGamesPerIter,
    multiSeed = multiSeed,
    evalDeals = explicitEvalDeals,
    evalSoloGames = explicitEvalSoloGames ?: defaultEvalSoloGamesFor(preset),
    evalSeed = evalSeed,
    skipEval = skipEval,
  )
}

private fun parseEvalArgs(args: Array<String>): TrainerCliOptions {
  for (idx in 1 until args.size) {
    if (args[idx] == "--help" || args[idx] == "-h") {
      return TrainerCliOptions.Help
    }
  }

  var modelDir = Path.of(DEFAULT_RESOURCE_DIR)
  var deals: Int? = null
  var soloGames = DEFAULT_THOROUGH_EVAL_SOLO_GAMES
  var workers: Int? = null
  var seed = DEFAULT_EVAL_SEED
  var verifyManifest = false
  var updateManifest = false

  var i = 1
  while (i < args.size) {
    val raw = args[i]
    val (flag, inlineValue) = splitFlagToken(raw)
    when (flag) {
      "--model-dir" -> {
        val (value, nextIdx) = requireFlagValue(flag, inlineValue, args, i)
        modelDir = Path.of(value)
        i = nextIdx
      }
      "--deals" -> {
        val (value, nextIdx) = requireFlagValue(flag, inlineValue, args, i)
        deals = parseIntFlag(flag, value, minValue = 1)
        i = nextIdx
      }
      "--solo-games" -> {
        val (value, nextIdx) = requireFlagValue(flag, inlineValue, args, i)
        soloGames = parseIntFlag(flag, value, minValue = 1)
        i = nextIdx
      }
      "--workers" -> {
        val (value, nextIdx) = requireFlagValue(flag, inlineValue, args, i)
        workers = parseIntFlag(flag, value, minValue = 1)
        i = nextIdx
      }
      "--seed" -> {
        val (value, nextIdx) = requireFlagValue(flag, inlineValue, args, i)
        seed = parseLongFlag(flag, value)
        i = nextIdx
      }
      "--verify-manifest" -> {
        requireNoInlineValue(flag, inlineValue, raw)
        verifyManifest = true
        i += 1
      }
      "--update-manifest" -> {
        requireNoInlineValue(flag, inlineValue, raw)
        updateManifest = true
        i += 1
      }
      else -> throw IllegalArgumentException("Unknown option for '$COMMAND_EVAL': '$raw'.")
    }
  }

  return TrainerCliOptions.Eval(
    modelDir = modelDir,
    deals = deals,
    soloGames = soloGames,
    workers = workers,
    seed = seed,
    verifyManifest = verifyManifest,
    updateManifest = updateManifest,
  )
}

private fun splitFlagToken(token: String): Pair<String, String?> {
  val eqIdx = token.indexOf('=')
  return if (eqIdx >= 0) {
    token.substring(0, eqIdx) to token.substring(eqIdx + 1)
  } else {
    token to null
  }
}

private fun requireNoInlineValue(flag: String, inlineValue: String?, rawToken: String) {
  if (inlineValue != null) {
    throw IllegalArgumentException("Flag '$flag' does not accept a value (got '$rawToken').")
  }
}

private fun requireFlagValue(
  flag: String,
  inlineValue: String?,
  args: Array<String>,
  currentIdx: Int,
): Pair<String, Int> {
  if (inlineValue != null) {
    if (inlineValue.isBlank()) {
      throw IllegalArgumentException("Missing value for $flag.")
    }
    return inlineValue to (currentIdx + 1)
  }
  val nextIdx = currentIdx + 1
  if (nextIdx >= args.size) {
    throw IllegalArgumentException("Missing value for $flag.")
  }
  val next = args[nextIdx]
  if (next.isBlank() || next.startsWith("--")) {
    throw IllegalArgumentException("Missing value for $flag (found '$next').")
  }
  return next to (currentIdx + 2)
}

private fun parsePreset(raw: String): TrainerPreset =
  when (raw.trim().lowercase(Locale.US)) {
    TrainerPreset.THOROUGH.cliName -> TrainerPreset.THOROUGH
    TrainerPreset.SMOKE.cliName -> TrainerPreset.SMOKE
    else ->
      throw IllegalArgumentException(
        "Invalid --preset value: '$raw'. Expected 'thorough' or 'smoke'.",
      )
  }

private fun parseIntFlag(flag: String, raw: String, minValue: Int): Int {
  val parsed =
    raw.toIntOrNull() ?: throw IllegalArgumentException("Invalid integer value for $flag: '$raw'.")
  require(parsed >= minValue) { "$flag must be >= $minValue, got $parsed." }
  return parsed
}

private fun parseLongFlag(flag: String, raw: String): Long =
  raw.toLongOrNull() ?: throw IllegalArgumentException("Invalid long value for $flag: '$raw'.")

/** Builds the Stage 1 [SoloTrainingConfig] from parsed [TrainerCliOptions.Train]. */
fun buildSoloConfig(options: TrainerCliOptions.Train): SoloTrainingConfig {
  val base =
    when (options.preset) {
      TrainerPreset.THOROUGH -> SoloTrainingConfig.THOROUGH
      TrainerPreset.SMOKE -> SoloTrainingConfig.SMOKE
    }
  return base.copy(
    epochs = options.soloEpochs ?: base.epochs,
    seed = options.soloSeed ?: base.seed,
    workerCount = options.workers ?: base.workerCount,
  )
}

/** Builds the Stage 2 [MultiplayerRlConfig] from parsed [TrainerCliOptions.Train]. */
fun buildMultiplayerConfig(options: TrainerCliOptions.Train): MultiplayerRlConfig {
  val base =
    when (options.preset) {
      TrainerPreset.THOROUGH -> MultiplayerRlConfig.THOROUGH
      TrainerPreset.SMOKE -> MultiplayerRlConfig.SMOKE
    }
  return base.copy(
    warmStartGames = options.warmStartGames ?: base.warmStartGames,
    rlIterations = options.rlIters ?: base.rlIterations,
    gamesPerIteration = options.rlGamesPerIter ?: base.gamesPerIteration,
    seed = options.multiSeed ?: base.seed,
    workerCount = options.workers ?: base.workerCount,
  )
}

/** Returns CLI usage text for the `:bot-trainer` entrypoint. */
fun usageText(): String =
  """
  Usage: bot-trainer <command> [options]

  Commands:
    train    Train Expert bot models, run paired-dice benchmarks, and write provenance manifest
    eval     Evaluate trained Expert bot models against the paired-dice benchmark suite
    help     Show this usage message

  Train options:
    --preset thorough|smoke     Training preset (default: thorough)
    --out-dir <path>            Output directory (default: $DEFAULT_RESOURCE_DIR
                                for thorough; $DEFAULT_SMOKE_OUT_DIR for smoke)
    --solo-only                 Run exact DP + Stage 1 solo distillation only
    --multi-only                Load existing $SOLO_MODEL_FILENAME and run Stage 2 RL + eval
    --solo-model <path>         Path to existing solo .ymodel (requires --multi-only)
    --workers <int>             Worker threads for DP, Stage 1, Stage 2, and eval
    --solo-epochs <int>         Override Stage 1 training epochs
    --solo-seed <long>          Override Stage 1 RNG seed
    --warm-start-games <int>    Override Stage 2a warm-start simulated games
    --rl-iters <int>            Override Stage 2b RL iterations
    --rl-games-per-iter <int>   Override Stage 2b simulated games per iteration
    --multi-seed <long>         Override Stage 2 RNG seed
    --eval-deals <int>          2P paired deals (3P/4P scale 3/5x, 6P scales 2/5x, min 1;
                                default: $DEFAULT_THOROUGH_EVAL_DEALS_2P/$DEFAULT_THOROUGH_EVAL_DEALS_3P/$DEFAULT_THOROUGH_EVAL_DEALS_4P/$DEFAULT_THOROUGH_EVAL_DEALS_6P thorough, $DEFAULT_SMOKE_EVAL_DEALS/6/6/4 smoke)
    --eval-solo-games <int>     Paired solo games (default: $DEFAULT_THOROUGH_EVAL_SOLO_GAMES thorough, $DEFAULT_SMOKE_EVAL_SOLO_GAMES smoke)
    --eval-seed <long>          Evaluation RNG seed (default: $DEFAULT_EVAL_SEED)
    --skip-eval                 Skip final paired-dice evaluation and manifest write

  Eval options:
    --model-dir <path>          Directory containing .ymodel files (default: $DEFAULT_RESOURCE_DIR)
    --deals <int>               2P paired deals (3P/4P scale 3/5x, 6P scales 2/5x, min 1;
                                default: $DEFAULT_THOROUGH_EVAL_DEALS_2P/$DEFAULT_THOROUGH_EVAL_DEALS_3P/$DEFAULT_THOROUGH_EVAL_DEALS_4P/$DEFAULT_THOROUGH_EVAL_DEALS_6P)
    --solo-games <int>          Paired solo games (default: $DEFAULT_THOROUGH_EVAL_SOLO_GAMES)
    --workers <int>             Worker threads for benchmark evaluation
    --seed <long>               Evaluation RNG seed (default: $DEFAULT_EVAL_SEED)
    --verify-manifest           Verify model SHA-256 & byte size against $MANIFEST_FILENAME
    --update-manifest           Verify weights & update benchmarks in $MANIFEST_FILENAME if present
  """
    .trimIndent()

/** Executes the full Expert training pipeline described by [options]. */
fun runTrain(
  options: TrainerCliOptions.Train,
  logger: (String) -> Unit = ::println,
): TrainRunSummary {
  // 1. Solve exact 13-category solo DP ground truth.
  logger("[train] Solving exact 13-category solo DP...")
  val dpStartNs = System.nanoTime()
  val dp =
    if (options.workers != null) {
      ExactSoloDpSolver.solve(options.workers)
    } else {
      ExactSoloDpSolver.solve()
    }
  val dpSolveMillis = ((System.nanoTime() - dpStartNs) / 1_000_000L).coerceAtLeast(0L)
  val dpSummary =
    ExactDpSummary(
      optimalStartValue = dp.optimalStartValue.toDouble(),
      reachableStates = dp.reachableCount,
      solveMillis = dpSolveMillis,
    )
  logger(
    String.format(
      Locale.US,
      "[train] Exact DP solved: optimal=%.4f reachableStates=%d elapsed=%.2fs",
      dpSummary.optimalStartValue,
      dpSummary.reachableStates,
      dpSolveMillis / 1000.0,
    ),
  )

  // 2 & 3. Stage 1 Solo distillation (or load & evaluate existing solo model under --multi-only).
  val soloConfig = buildSoloConfig(options)
  val soloTargetPath = options.outDir.resolve(SOLO_MODEL_FILENAME)
  val soloModel: MlpModel
  val soloSummary: SoloModelSummary

  if (!options.multiOnly) {
    logger(
      "[train] Stage 1 solo distillation: preset=${options.preset.cliName} " +
        "epochs=${soloConfig.epochs} seed=${soloConfig.seed} workers=${soloConfig.workerCount}",
    )
    val soloResult = SoloDistillationTrainer.train(config = soloConfig, dp = dp, logger = logger)
    soloModel = soloResult.model
    val soloBytes = ExpertModelFormat.toBytes(soloModel)
    writeBytesAtomically(soloTargetPath, soloBytes)
    val soloSha256 = ExpertModelFormat.sha256Hex(soloBytes)
    soloSummary =
      SoloModelSummary(
        sha256 = soloSha256,
        bytes = soloBytes.size.toLong(),
        parameterCount = soloModel.parameterCount,
        hiddenDims = soloModel.layers.dropLast(1).map { it.outDim },
        epochs = soloResult.config.epochs,
        seed = soloResult.config.seed,
        exactPolicyScore = soloResult.exactPolicyValue.toDouble(),
        dpGap = soloResult.dpGap.toDouble(),
        weightedRmsePoints = soloResult.weightedRmsePoints.toDouble(),
        uniformRmsePoints = soloResult.uniformRmsePoints.toDouble(),
        bestEpoch = soloResult.bestEpoch,
        trainMillis = soloResult.elapsedMillis,
      )
    logger(
      String.format(
        Locale.US,
        "[train] Wrote %s (%d bytes, sha256=%s, exactPolicy=%.4f, dpGap=%.4f)",
        soloTargetPath,
        soloSummary.bytes,
        soloSummary.sha256,
        soloSummary.exactPolicyScore,
        soloSummary.dpGap,
      ),
    )
  } else {
    val sourceSoloPath = options.soloModelPath ?: soloTargetPath
    require(Files.isRegularFile(sourceSoloPath)) {
      "Solo model not found for --multi-only: $sourceSoloPath"
    }
    val soloBytes = Files.readAllBytes(sourceSoloPath)
    soloModel = ExpertModelFormat.soloFromBytes(soloBytes)
    validateSoloSchema(soloModel)
    if (
      sourceSoloPath.toAbsolutePath().normalize() != soloTargetPath.toAbsolutePath().normalize()
    ) {
      writeBytesAtomically(soloTargetPath, soloBytes)
    }
    val soloSha256 = ExpertModelFormat.sha256Hex(soloBytes)
    val priorMeta = loadMatchingSoloMetadata(sourceSoloPath, soloSha256)
    val evalSoloConfig =
      if (options.soloSeed == null && priorMeta != null) {
        soloConfig.copy(seed = priorMeta.seed)
      } else {
        soloConfig
      }
    logger(
      "[train] Loaded solo model from $sourceSoloPath; evaluating exact DP policy & RMSE...",
    )
    val loadedEval = evaluateLoadedSoloModel(soloModel, dp, evalSoloConfig)
    soloSummary =
      SoloModelSummary(
        sha256 = soloSha256,
        bytes = soloBytes.size.toLong(),
        parameterCount = soloModel.parameterCount,
        hiddenDims = soloModel.layers.dropLast(1).map { it.outDim },
        epochs = priorMeta?.epochs ?: 0,
        seed = evalSoloConfig.seed,
        exactPolicyScore = loadedEval.exactPolicyScore.toDouble(),
        dpGap = loadedEval.dpGap.toDouble(),
        weightedRmsePoints = loadedEval.weightedRmsePoints.toDouble(),
        uniformRmsePoints = loadedEval.uniformRmsePoints.toDouble(),
        bestEpoch = priorMeta?.bestEpoch ?: 0,
        trainMillis = priorMeta?.trainMillis ?: 0L,
      )
    logger(
      String.format(
        Locale.US,
        "[train] Verified solo model %s (%d bytes, sha256=%s, exactPolicy=%.4f, dpGap=%.4f, wRmse=%.3f, uRmse=%.3f)",
        soloTargetPath,
        soloSummary.bytes,
        soloSummary.sha256,
        soloSummary.exactPolicyScore,
        soloSummary.dpGap,
        soloSummary.weightedRmsePoints,
        soloSummary.uniformRmsePoints,
      ),
    )
  }

  if (options.soloOnly) {
    logger("[train] Completed --solo-only run; skipping Stage 2 RL and paired-dice evaluation.")
    return TrainRunSummary(
      outDir = options.outDir,
      dpSummary = dpSummary,
      soloModelPath = soloTargetPath,
      soloSummary = soloSummary,
      multiplayerModelPath = null,
      multiplayerSummary = null,
      benchmarks = null,
      manifestPath = null,
      manifest = null,
    )
  }

  // 4 & 5. Precompute O(1) solo lookup table + Stage 2 Multiplayer RL + atomic export.
  val multiConfig = buildMultiplayerConfig(options)
  val precomputeStartNs = System.nanoTime()
  val soloPredTable =
    precomputeSoloPredTable(soloModel = soloModel, workerCount = multiConfig.workerCount)
  val precomputeMillis = ((System.nanoTime() - precomputeStartNs) / 1_000_000L).coerceAtLeast(0L)
  logger(
    String.format(
      Locale.US,
      "[train] Precomputed solo prediction table (%d entries) in %.2fs",
      soloPredTable.size,
      precomputeMillis / 1000.0,
    ),
  )
  logger(
    "[train] Stage 2 multiplayer RL: preset=${options.preset.cliName} " +
      "warmStartGames=${multiConfig.warmStartGames} rlIters=${multiConfig.rlIterations} " +
      "gamesPerIter=${multiConfig.gamesPerIteration} seed=${multiConfig.seed} " +
      "workers=${multiConfig.workerCount}",
  )
  val multiResult =
    MultiplayerRlTrainer.train(
      soloModel = soloModel,
      config = multiConfig,
      logger = logger,
      soloPredTable = soloPredTable,
    )
  val multiModel = multiResult.bestModel
  val multiBytes = ExpertModelFormat.toBytes(multiModel)
  val multiTargetPath = options.outDir.resolve(MULTI_MODEL_FILENAME)
  writeBytesAtomically(multiTargetPath, multiBytes)
  val multiSha256 = ExpertModelFormat.sha256Hex(multiBytes)
  val multiSummary =
    MultiplayerModelSummary(
      sha256 = multiSha256,
      bytes = multiBytes.size.toLong(),
      parameterCount = multiModel.parameterCount,
      oppEncoderHiddenDims = multiResult.config.oppEncoderHiddenDims,
      headHiddenDims = multiResult.config.headHiddenDims,
      warmStartGames = multiResult.config.warmStartGames,
      rlIterations = multiResult.config.rlIterations,
      gamesPerIteration = multiResult.config.gamesPerIteration,
      totalGamesSimulated = multiResult.totalGamesSimulated,
      tdLambda = multiResult.config.tdLambda.toDouble(),
      seed = multiResult.config.seed,
      bestIteration = multiResult.bestIteration,
      warmStartBce = multiResult.warmStartFinalBce,
      finalBce = multiResult.finalIterBce,
      trainMillis = multiResult.elapsedMillis,
    )
  logger(
    String.format(
      Locale.US,
      "[train] Wrote %s (%d bytes, sha256=%s, bestIter=%d, bestVal=%.4f)",
      multiTargetPath,
      multiSummary.bytes,
      multiSummary.sha256,
      multiSummary.bestIteration,
      multiResult.bestValScore,
    ),
  )

  if (options.skipEval) {
    logger("[train] Skipping final paired-dice evaluation and manifest write (--skip-eval).")
    return TrainRunSummary(
      outDir = options.outDir,
      dpSummary = dpSummary,
      soloModelPath = soloTargetPath,
      soloSummary = soloSummary,
      multiplayerModelPath = multiTargetPath,
      multiplayerSummary = multiSummary,
      benchmarks = null,
      manifestPath = null,
      manifest = null,
    )
  }

  // 6. Paired-dice evaluation suite + provenance manifest.
  val evalWorkers = options.workers ?: PairedDiceBenchmark.defaultWorkerCount()
  val dealSchedule = resolveEvalDeals(options)
  logger(
    "[train] Running paired-dice benchmark suite: soloGames=${options.evalSoloGames} " +
      "deals=2P:${dealSchedule.pairedDeals2p}/3P:${dealSchedule.pairedDeals3p}/" +
      "4P:${dealSchedule.pairedDeals4p}/6P:${dealSchedule.pairedDeals6p} " +
      "seed=${options.evalSeed} workers=$evalWorkers",
  )
  val suite =
    PairedDiceBenchmark.evaluateSuite(
      soloModel = soloModel,
      multiModel = multiModel,
      soloGames = options.evalSoloGames,
      pairedDeals2p = dealSchedule.pairedDeals2p,
      pairedDeals3p = dealSchedule.pairedDeals3p,
      pairedDeals4p = dealSchedule.pairedDeals4p,
      pairedDeals6p = dealSchedule.pairedDeals6p,
      seed = options.evalSeed,
      workerCount = evalWorkers,
      soloPredTable = soloPredTable,
    )
  logger(
    formatBenchmarkSummaryTable(
      suite = suite,
      dpOptimalValue = dpSummary.optimalStartValue,
      exactPolicyScore = soloSummary.exactPolicyScore,
    ),
  )

  val manifest =
    ExpertProvenanceManifest(
      soloModelPath = SOLO_RESOURCE_PATH,
      multiplayerModelPath = MULTI_RESOURCE_PATH,
      exactDpBaseline = dpSummary,
      soloModel = soloSummary,
      multiplayerModel = multiSummary,
      benchmarks = suite,
    )
  val manifestPath = options.outDir.resolve(MANIFEST_FILENAME)
  writeBytesAtomically(
    manifestPath,
    ExpertProvenanceManifest.encodeJson(manifest).toByteArray(StandardCharsets.UTF_8),
  )
  logger("[train] Wrote provenance manifest to $manifestPath")

  return TrainRunSummary(
    outDir = options.outDir,
    dpSummary = dpSummary,
    soloModelPath = soloTargetPath,
    soloSummary = soloSummary,
    multiplayerModelPath = multiTargetPath,
    multiplayerSummary = multiSummary,
    benchmarks = suite,
    manifestPath = manifestPath,
    manifest = manifest,
  )
}

/** Loads trained Expert models from [options.modelDir] and executes the CRN benchmark suite. */
fun runEval(
  options: TrainerCliOptions.Eval,
  logger: (String) -> Unit = ::println,
): EvalRunSummary {
  val soloPath = options.modelDir.resolve(SOLO_MODEL_FILENAME)
  val multiPath = options.modelDir.resolve(MULTI_MODEL_FILENAME)
  val manifestPath = options.modelDir.resolve(MANIFEST_FILENAME)

  require(Files.isRegularFile(soloPath)) { "Solo model not found: $soloPath" }
  require(Files.isRegularFile(multiPath)) { "Multiplayer model not found: $multiPath" }

  val soloBytes = Files.readAllBytes(soloPath)
  val multiBytes = Files.readAllBytes(multiPath)
  val soloSha256 = ExpertModelFormat.sha256Hex(soloBytes)
  val multiSha256 = ExpertModelFormat.sha256Hex(multiBytes)
  val soloModel = ExpertModelFormat.soloFromBytes(soloBytes)
  val multiModel = ExpertModelFormat.multiplayerFromBytes(multiBytes)
  validateSoloSchema(soloModel)
  validateMultiplayerSchema(multiModel)

  logger(
    "[eval] Loaded models from ${options.modelDir} " +
      "(solo=${soloBytes.size}B sha256=${soloSha256.take(12)}..., " +
      "multi=${multiBytes.size}B sha256=${multiSha256.take(12)}...)",
  )

  val manifestExists = Files.isRegularFile(manifestPath)
  if (options.verifyManifest) {
    check(manifestExists) { "Manifest not found for --verify-manifest: $manifestPath" }
  }

  var existingManifest: ExpertProvenanceManifest? = null
  var manifestVerified = false
  if (options.verifyManifest || (options.updateManifest && manifestExists)) {
    val manifest =
      ExpertProvenanceManifest.decodeJson(Files.readString(manifestPath, StandardCharsets.UTF_8))
    verifyManifestMatchesWeights(
      manifest = manifest,
      soloSha256 = soloSha256,
      soloBytes = soloBytes.size.toLong(),
      multiSha256 = multiSha256,
      multiBytes = multiBytes.size.toLong(),
      manifestPath = manifestPath,
    )
    existingManifest = manifest
    manifestVerified = true
    logger(
      "[eval] Verified solo & multiplayer SHA-256 digests and byte sizes against $manifestPath",
    )
  }

  val evalWorkers = options.workers ?: PairedDiceBenchmark.defaultWorkerCount()
  val dealSchedule = resolveEvalDeals(options)
  val soloPredTable = precomputeSoloPredTable(soloModel = soloModel, workerCount = evalWorkers)
  logger(
    "[eval] Running paired-dice benchmark suite: soloGames=${options.soloGames} " +
      "deals=2P:${dealSchedule.pairedDeals2p}/3P:${dealSchedule.pairedDeals3p}/" +
      "4P:${dealSchedule.pairedDeals4p}/6P:${dealSchedule.pairedDeals6p} " +
      "seed=${options.seed} workers=$evalWorkers",
  )
  val suite =
    PairedDiceBenchmark.evaluateSuite(
      soloModel = soloModel,
      multiModel = multiModel,
      soloGames = options.soloGames,
      pairedDeals2p = dealSchedule.pairedDeals2p,
      pairedDeals3p = dealSchedule.pairedDeals3p,
      pairedDeals4p = dealSchedule.pairedDeals4p,
      pairedDeals6p = dealSchedule.pairedDeals6p,
      seed = options.seed,
      workerCount = evalWorkers,
      soloPredTable = soloPredTable,
    )
  logger(
    formatBenchmarkSummaryTable(
      suite = suite,
      dpOptimalValue = existingManifest?.exactDpBaseline?.optimalStartValue,
      exactPolicyScore = existingManifest?.soloModel?.exactPolicyScore,
    ),
  )

  var manifestUpdated = false
  if (options.updateManifest) {
    val baseManifest = existingManifest
    if (baseManifest != null) {
      val updated = baseManifest.copy(benchmarks = suite)
      writeBytesAtomically(
        manifestPath,
        ExpertProvenanceManifest.encodeJson(updated).toByteArray(StandardCharsets.UTF_8),
      )
      manifestUpdated = true
      logger("[eval] Updated benchmarks section of $manifestPath")
    } else {
      logger("[eval] Skipping --update-manifest: $manifestPath does not exist.")
    }
  }

  return EvalRunSummary(
    modelDir = options.modelDir,
    soloSha256 = soloSha256,
    multiplayerSha256 = multiSha256,
    manifestVerified = manifestVerified,
    manifestUpdated = manifestUpdated,
    benchmarks = suite,
  )
}

/** Formats [suite] as a crisp Markdown benchmark summary report. */
fun formatBenchmarkSummaryTable(
  suite: BenchmarkSuiteSummary,
  dpOptimalValue: Double? = null,
  exactPolicyScore: Double? = null,
): String {
  val sb = StringBuilder()
  sb.appendLine()
  sb.appendLine("### Expert Bot Benchmark Summary")
  sb.appendLine()
  if (dpOptimalValue != null && exactPolicyScore != null) {
    sb.appendLine(
      String.format(
        Locale.US,
        "- **Exact Solo DP**: optimal=%.4f, NN exact policy=%.4f (gap=%.4f pts)",
        dpOptimalValue,
        exactPolicyScore,
        dpOptimalValue - exactPolicyScore,
      ),
    )
  }
  val solo = suite.soloStats
  sb.appendLine(
    String.format(
      Locale.US,
      "- **Solo Paired MC** (%d games, seed=%d): Expert=%.2f ± %.2f vs Advanced=%.2f (%+.2f pts) | " +
        "UpperBonus=%.1f%% | AvgChance=%.2f | AvgZeros=%.2f",
      solo.games,
      solo.seed,
      solo.avgGrandTotal,
      solo.stdError,
      solo.advancedAvgGrandTotal,
      solo.avgGrandTotal - solo.advancedAvgGrandTotal,
      solo.upperBonusRate * 100.0,
      solo.avgChance,
      solo.avgZeros,
    ),
  )
  sb.appendLine()
  sb.appendLine(
    "| Matchup | Deals (Games) | Cand 1st% (Tie%) | Rank (Cand vs Base) | " +
      "TopHeavy (Cand vs Base) | Delta ± SE | z-score | Score (Cand vs Base) |",
  )
  sb.appendLine(
    "| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |",
  )

  val matchups =
    listOf(
      suite.twoPlayerVsAdvanced,
      suite.twoPlayerMultiVsSolo,
      suite.threePlayerMultiVsSolo,
      suite.fourPlayer2v2VsAdvanced,
      suite.fourPlayerMultiVsSolo,
      suite.sixPlayerMultiVsSolo,
    )
  for (m in matchups) {
    sb.appendLine(formatMatchupRow(m))
  }
  return sb.toString().trimEnd()
}

private fun formatMatchupRow(m: PairedMatchupMetrics): String =
  String.format(
    Locale.US,
    "| %s | %d (%d) | %.2f%% (%.2f%%) | %.3f vs %.3f | %.4f vs %.4f | %+.4f ± %.4f | %+.2f | %.2f vs %.2f |",
    m.label,
    m.pairedDeals,
    m.totalGames,
    m.candidateWinOrFirstRate * 100.0,
    m.tieFirstRate * 100.0,
    m.candidateAvgRank,
    m.baselineAvgRank,
    m.candidateAvgTopHeavy,
    m.baselineAvgTopHeavy,
    m.topHeavyDelta,
    m.topHeavyDeltaStdError,
    m.topHeavyZScore,
    m.candidateAvgScore,
    m.baselineAvgScore,
  )

private data class LoadedSoloEvalMetrics(
  val exactPolicyScore: Float,
  val dpGap: Float,
  val weightedRmsePoints: Float,
  val uniformRmsePoints: Float,
)

private fun evaluateLoadedSoloModel(
  soloModel: MlpModel,
  dp: SoloDpTable,
  soloConfig: SoloTrainingConfig,
): LoadedSoloEvalMetrics {
  val workerCount = soloConfig.workerCount
  val predValues =
    ExactSoloPolicyEvaluator.predictAllReachableValues(
      model = soloModel,
      dp = dp,
      workerCount = workerCount,
    )
  val exactPolicyScore =
    ExactSoloPolicyEvaluator.evaluateExactExpectedScore(
      predValues = predValues,
      dp = dp,
      workerCount = workerCount,
    )
  val visitSeed = DeterministicRng(soloConfig.seed).derive(SOLO_SEED_SALT_VISITS).nextLong()
  val visitCounts =
    ExactSoloDpSolver.collectVisitCounts(
      dp = dp,
      games = soloConfig.visitGames,
      seed = visitSeed,
      epsilonExplore = soloConfig.visitEpsilonExplore,
      workerCount = workerCount,
    )

  var weightedSqErr = 0.0
  var weightSum = 0.0
  var uniformSqErr = 0.0
  var stateCount = 0
  val terminalStates = YahtzeeDiceMath.UPPER_BONUS_CAP + 1
  for (stateIdx in terminalStates until ExactSoloDpSolver.STATE_COUNT) {
    if (!dp.reachable[stateIdx]) continue
    val err = predValues[stateIdx].toDouble() - dp.values[stateIdx].toDouble()
    val sq = err * err
    val w = SoloDistillationTrainer.sampleWeight(visitCounts[stateIdx], soloConfig).toDouble()
    weightedSqErr += w * sq
    weightSum += w
    uniformSqErr += sq
    stateCount += 1
  }

  val weightedRmse = if (weightSum > 0.0) sqrt(weightedSqErr / weightSum).toFloat() else 0f
  val uniformRmse = if (stateCount > 0) sqrt(uniformSqErr / stateCount.toDouble()).toFloat() else 0f
  return LoadedSoloEvalMetrics(
    exactPolicyScore = exactPolicyScore,
    dpGap = dp.optimalStartValue - exactPolicyScore,
    weightedRmsePoints = weightedRmse,
    uniformRmsePoints = uniformRmse,
  )
}

private fun loadMatchingSoloMetadata(
  sourceSoloPath: Path,
  expectedSha256: String,
): SoloModelSummary? {
  val manifestPath =
    sourceSoloPath.toAbsolutePath().normalize().parent?.resolve(MANIFEST_FILENAME) ?: return null
  if (!Files.isRegularFile(manifestPath)) return null
  return try {
    val decoded =
      ExpertProvenanceManifest.decodeJson(Files.readString(manifestPath, StandardCharsets.UTF_8))
    decoded.soloModel.takeIf { it.sha256 == expectedSha256 }
  } catch (_: Exception) {
    null
  }
}

internal fun verifyManifestMatchesWeights(
  manifest: ExpertProvenanceManifest,
  soloSha256: String,
  soloBytes: Long,
  multiSha256: String,
  multiBytes: Long,
  manifestPath: Path,
) {
  check(manifest.soloModel.sha256 == soloSha256) {
    "Solo model SHA-256 mismatch against $manifestPath: " +
      "manifest=${manifest.soloModel.sha256}, actual=$soloSha256"
  }
  check(manifest.soloModel.bytes == soloBytes) {
    "Solo model byte size mismatch against $manifestPath: " +
      "manifest=${manifest.soloModel.bytes}, actual=$soloBytes"
  }
  check(manifest.multiplayerModel.sha256 == multiSha256) {
    "Multiplayer model SHA-256 mismatch against $manifestPath: " +
      "manifest=${manifest.multiplayerModel.sha256}, actual=$multiSha256"
  }
  check(manifest.multiplayerModel.bytes == multiBytes) {
    "Multiplayer model byte size mismatch against $manifestPath: " +
      "manifest=${manifest.multiplayerModel.bytes}, actual=$multiBytes"
  }
}

private fun validateSoloSchema(model: MlpModel) {
  require(model.inputDim == SoloFeatures.DIM && model.outputDim == 1) {
    "Solo model schema must be (${SoloFeatures.DIM} -> 1), got (${model.inputDim} -> ${model.outputDim})"
  }
}

private fun validateMultiplayerSchema(model: DeepSetsValueModel) {
  require(
    model.selfDim == MultiplayerFeatures.SELF_DIM &&
      model.oppDim == MultiplayerFeatures.OPP_DIM &&
      model.globalDim == MultiplayerFeatures.GLOBAL_DIM,
  ) {
    "Multiplayer model schema must be " +
      "(selfDim=${MultiplayerFeatures.SELF_DIM}, oppDim=${MultiplayerFeatures.OPP_DIM}, globalDim=${MultiplayerFeatures.GLOBAL_DIM}), " +
      "got (selfDim=${model.selfDim}, oppDim=${model.oppDim}, globalDim=${model.globalDim})"
  }
}

internal fun writeBytesAtomically(target: Path, bytes: ByteArray) {
  val absoluteTarget = target.toAbsolutePath().normalize()
  val parentDir = requireNotNull(absoluteTarget.parent) { "Target path has no parent: $target" }
  Files.createDirectories(parentDir)
  val tempFile = Files.createTempFile(parentDir, ".${absoluteTarget.fileName}.", ".tmp")
  try {
    Files.write(tempFile, bytes)
    try {
      Files.move(
        tempFile,
        absoluteTarget,
        StandardCopyOption.ATOMIC_MOVE,
        StandardCopyOption.REPLACE_EXISTING,
      )
    } catch (_: AtomicMoveNotSupportedException) {
      Files.move(tempFile, absoluteTarget, StandardCopyOption.REPLACE_EXISTING)
    }
  } catch (t: Throwable) {
    Files.deleteIfExists(tempFile)
    throw t
  }
}

fun main(args: Array<String>) {
  val options =
    try {
      parseCliArgs(args)
    } catch (e: IllegalArgumentException) {
      System.err.println("Error: ${e.message}")
      System.err.println()
      System.err.println(usageText())
      exitProcess(2)
    }

  when (options) {
    TrainerCliOptions.Help -> println(usageText())
    is TrainerCliOptions.Train -> runTrain(options)
    is TrainerCliOptions.Eval -> runEval(options)
  }
}
