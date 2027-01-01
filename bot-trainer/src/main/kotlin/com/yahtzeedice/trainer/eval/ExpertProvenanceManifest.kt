package com.yahtzeedice.trainer.eval

import com.yahtzeedice.app.bot.expert.TopHeavyRewards
import com.yahtzeedice.app.bot.expert.YahtzeeDiceMath
import com.yahtzeedice.app.engine.YahtzeeRules
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Summary of the exact 13-category solo DP solve used as ground truth for solo distillation. */
@Serializable
data class ExactDpSummary(
  val optimalStartValue: Double,
  val reachableStates: Int,
  val solveMillis: Long,
) {
  init {
    require(optimalStartValue.isFinite() && optimalStartValue >= 0.0) {
      "optimalStartValue must be finite and non-negative, got $optimalStartValue"
    }
    require(reachableStates >= 0) {
      "reachableStates must be non-negative, got $reachableStates"
    }
    require(solveMillis >= 0L) { "solveMillis must be non-negative, got $solveMillis" }
  }
}

/** Training provenance and accuracy metrics for the Stage 1 Solo value network (`V_solo`). */
@Serializable
data class SoloModelSummary(
  val sha256: String,
  val bytes: Long,
  val parameterCount: Int,
  val hiddenDims: List<Int>,
  val epochs: Int,
  val seed: Long,
  val exactPolicyScore: Double,
  val dpGap: Double,
  val weightedRmsePoints: Double,
  val uniformRmsePoints: Double,
  val bestEpoch: Int,
  val trainMillis: Long,
) {
  init {
    require(sha256.isNotBlank()) { "sha256 must not be blank" }
    require(bytes >= 0L) { "bytes must be non-negative, got $bytes" }
    require(parameterCount >= 0) { "parameterCount must be non-negative, got $parameterCount" }
    require(hiddenDims.all { it > 0 }) { "hiddenDims must all be positive, got $hiddenDims" }
    require(epochs >= 0) { "epochs must be non-negative, got $epochs" }
    require(exactPolicyScore.isFinite() && exactPolicyScore >= 0.0) {
      "exactPolicyScore must be finite and non-negative, got $exactPolicyScore"
    }
    require(dpGap.isFinite()) { "dpGap must be finite, got $dpGap" }
    require(weightedRmsePoints.isFinite() && weightedRmsePoints >= 0.0) {
      "weightedRmsePoints must be finite and non-negative, got $weightedRmsePoints"
    }
    require(uniformRmsePoints.isFinite() && uniformRmsePoints >= 0.0) {
      "uniformRmsePoints must be finite and non-negative, got $uniformRmsePoints"
    }
    require(bestEpoch >= 0) { "bestEpoch must be non-negative, got $bestEpoch" }
    require(trainMillis >= 0L) { "trainMillis must be non-negative, got $trainMillis" }
  }
}

/**
 * Training provenance and loss metrics for the Stage 2 Multiplayer DeepSets network (`W_multi`).
 */
@Serializable
data class MultiplayerModelSummary(
  val sha256: String,
  val bytes: Long,
  val parameterCount: Int,
  val oppEncoderHiddenDims: List<Int>,
  val headHiddenDims: List<Int>,
  val warmStartGames: Int,
  val rlIterations: Int,
  val gamesPerIteration: Int,
  val totalGamesSimulated: Long,
  val tdLambda: Double,
  val seed: Long,
  val bestIteration: Int,
  val warmStartBce: Double,
  val finalBce: Double,
  val trainMillis: Long,
) {
  init {
    require(sha256.isNotBlank()) { "sha256 must not be blank" }
    require(bytes >= 0L) { "bytes must be non-negative, got $bytes" }
    require(parameterCount >= 0) { "parameterCount must be non-negative, got $parameterCount" }
    require(oppEncoderHiddenDims.all { it > 0 }) {
      "oppEncoderHiddenDims must all be positive, got $oppEncoderHiddenDims"
    }
    require(headHiddenDims.all { it > 0 }) {
      "headHiddenDims must all be positive, got $headHiddenDims"
    }
    require(warmStartGames >= 0) { "warmStartGames must be non-negative, got $warmStartGames" }
    require(rlIterations >= 0) { "rlIterations must be non-negative, got $rlIterations" }
    require(gamesPerIteration >= 0) {
      "gamesPerIteration must be non-negative, got $gamesPerIteration"
    }
    require(totalGamesSimulated >= 0L) {
      "totalGamesSimulated must be non-negative, got $totalGamesSimulated"
    }
    require(tdLambda.isFinite() && tdLambda in 0.0..1.0) {
      "tdLambda must be finite and in 0.0..1.0, got $tdLambda"
    }
    require(bestIteration >= 0) { "bestIteration must be non-negative, got $bestIteration" }
    require(warmStartBce.isFinite() && warmStartBce >= 0.0) {
      "warmStartBce must be finite and non-negative, got $warmStartBce"
    }
    require(finalBce.isFinite() && finalBce >= 0.0) {
      "finalBce must be finite and non-negative, got $finalBce"
    }
    require(trainMillis >= 0L) { "trainMillis must be non-negative, got $trainMillis" }
  }
}

/** Solo Monte Carlo benchmark metrics evaluated on paired dice streams against `Advanced`. */
@Serializable
data class SoloBenchmarkMetrics(
  val games: Int,
  val seed: Long,
  val avgGrandTotal: Double,
  val stdError: Double,
  val upperBonusRate: Double,
  val avgChance: Double,
  val avgZeros: Double,
  val advancedAvgGrandTotal: Double,
) {
  init {
    require(games >= 1) { "games must be at least 1, got $games" }
    require(avgGrandTotal.isFinite() && avgGrandTotal >= 0.0) {
      "avgGrandTotal must be finite and non-negative, got $avgGrandTotal"
    }
    require(stdError.isFinite() && stdError >= 0.0) {
      "stdError must be finite and non-negative, got $stdError"
    }
    require(upperBonusRate.isFinite() && upperBonusRate in 0.0..1.0) {
      "upperBonusRate must be finite and in 0.0..1.0, got $upperBonusRate"
    }
    require(avgChance.isFinite() && avgChance >= 0.0) {
      "avgChance must be finite and non-negative, got $avgChance"
    }
    require(avgZeros.isFinite() && avgZeros in 0.0..YahtzeeDiceMath.CATEGORY_COUNT.toDouble()) {
      "avgZeros must be finite and in 0.0..${YahtzeeDiceMath.CATEGORY_COUNT}, got $avgZeros"
    }
    require(advancedAvgGrandTotal.isFinite() && advancedAvgGrandTotal >= 0.0) {
      "advancedAvgGrandTotal must be finite and non-negative, got $advancedAvgGrandTotal"
    }
  }
}

/**
 * Variance-reduced Common Random Numbers (CRN) paired-dice multiplayer matchup metrics.
 *
 * For `2P` (`1v1`), [candidateOutrightFirstRate] `= candidateWinOrFirstRate - tieFirstRate`, and
 * `candidateOutrightFirstRate + 0.5 * tieFirstRate == candidateAvgTopHeavy`.
 */
@Serializable
data class PairedMatchupMetrics(
  val label: String,
  val playerCount: Int,
  val candidateSeats: Int,
  val pairedDeals: Int,
  val totalGames: Int,
  val seed: Long,
  val candidateWinOrFirstRate: Double,
  val tieFirstRate: Double,
  val candidateAvgRank: Double,
  val baselineAvgRank: Double,
  val candidateAvgTopHeavy: Double,
  val baselineAvgTopHeavy: Double,
  val topHeavyDelta: Double,
  val topHeavyDeltaStdError: Double,
  val topHeavyZScore: Double,
  val candidateAvgScore: Double,
  val baselineAvgScore: Double,
) {
  /** Fraction of games where candidate seat(s) finished 1st strictly ahead of all baselines. */
  val candidateOutrightFirstRate: Double
    get() = (candidateWinOrFirstRate - tieFirstRate).coerceAtLeast(0.0)

  init {
    require(label.isNotBlank()) { "label must not be blank" }
    require(playerCount in TopHeavyRewards.MIN_PLAYERS..YahtzeeRules.MAX_PLAYERS) {
      "playerCount must be in ${TopHeavyRewards.MIN_PLAYERS}..${YahtzeeRules.MAX_PLAYERS}, got $playerCount"
    }
    require(candidateSeats in 1 until playerCount) {
      "candidateSeats must be in 1 until $playerCount, got $candidateSeats"
    }
    require(pairedDeals >= 1) { "pairedDeals must be at least 1, got $pairedDeals" }
    require(totalGames >= pairedDeals) {
      "totalGames ($totalGames) must be >= pairedDeals ($pairedDeals)"
    }
    require(candidateWinOrFirstRate.isFinite() && candidateWinOrFirstRate in 0.0..1.0) {
      "candidateWinOrFirstRate must be finite and in 0.0..1.0, got $candidateWinOrFirstRate"
    }
    require(tieFirstRate.isFinite() && tieFirstRate in 0.0..1.0) {
      "tieFirstRate must be finite and in 0.0..1.0, got $tieFirstRate"
    }
    require(tieFirstRate <= candidateWinOrFirstRate + 1e-12) {
      "tieFirstRate ($tieFirstRate) cannot exceed candidateWinOrFirstRate ($candidateWinOrFirstRate)"
    }
    require(candidateAvgRank.isFinite() && candidateAvgRank in 1.0..playerCount.toDouble()) {
      "candidateAvgRank must be finite and in 1.0..$playerCount, got $candidateAvgRank"
    }
    require(baselineAvgRank.isFinite() && baselineAvgRank in 1.0..playerCount.toDouble()) {
      "baselineAvgRank must be finite and in 1.0..$playerCount, got $baselineAvgRank"
    }
    require(candidateAvgTopHeavy.isFinite() && candidateAvgTopHeavy in 0.0..1.0) {
      "candidateAvgTopHeavy must be finite and in 0.0..1.0, got $candidateAvgTopHeavy"
    }
    require(baselineAvgTopHeavy.isFinite() && baselineAvgTopHeavy in 0.0..1.0) {
      "baselineAvgTopHeavy must be finite and in 0.0..1.0, got $baselineAvgTopHeavy"
    }
    require(topHeavyDelta.isFinite() && topHeavyDelta in -1.0..1.0) {
      "topHeavyDelta must be finite and in -1.0..1.0, got $topHeavyDelta"
    }
    require(topHeavyDeltaStdError.isFinite() && topHeavyDeltaStdError >= 0.0) {
      "topHeavyDeltaStdError must be finite and non-negative, got $topHeavyDeltaStdError"
    }
    require(topHeavyZScore.isFinite()) {
      "topHeavyZScore must be finite, got $topHeavyZScore"
    }
    require(candidateAvgScore.isFinite() && candidateAvgScore >= 0.0) {
      "candidateAvgScore must be finite and non-negative, got $candidateAvgScore"
    }
    require(baselineAvgScore.isFinite() && baselineAvgScore >= 0.0) {
      "baselineAvgScore must be finite and non-negative, got $baselineAvgScore"
    }
  }
}

/** Complete solo and multiplayer paired-dice benchmark suite summary for trained Expert weights. */
@Serializable
data class BenchmarkSuiteSummary(
  val soloStats: SoloBenchmarkMetrics,
  val twoPlayerVsAdvanced: PairedMatchupMetrics,
  val twoPlayerMultiVsSolo: PairedMatchupMetrics,
  val threePlayerMultiVsSolo: PairedMatchupMetrics,
  val fourPlayer2v2VsAdvanced: PairedMatchupMetrics,
  val fourPlayerMultiVsSolo: PairedMatchupMetrics,
  val sixPlayerMultiVsSolo: PairedMatchupMetrics,
)

/**
 * Committed JSON provenance manifest (`expert_manifest.json`) documenting exact DP baseline,
 * trained Solo and Multiplayer `.ymodel` weights, hyperparameters, SHA-256 digests, and CRN
 * paired-dice benchmark results.
 */
@Serializable
data class ExpertProvenanceManifest(
  val schemaVersion: Int = SCHEMA_VERSION,
  val soloModelPath: String,
  val multiplayerModelPath: String,
  val exactDpBaseline: ExactDpSummary,
  val soloModel: SoloModelSummary,
  val multiplayerModel: MultiplayerModelSummary,
  val benchmarks: BenchmarkSuiteSummary,
) {
  init {
    require(schemaVersion >= 1) { "schemaVersion must be >= 1, got $schemaVersion" }
    require(soloModelPath.isNotBlank()) { "soloModelPath must not be blank" }
    require(multiplayerModelPath.isNotBlank()) { "multiplayerModelPath must not be blank" }
  }

  companion object {
    const val SCHEMA_VERSION: Int = 1
    const val DEFAULT_SOLO_MODEL_PATH: String = "com/yahtzeedice/app/bot/expert/expert_solo.ymodel"
    const val DEFAULT_MULTIPLAYER_MODEL_PATH: String =
      "com/yahtzeedice/app/bot/expert/expert_multi.ymodel"
    const val DEFAULT_MANIFEST_PATH: String = "com/yahtzeedice/app/bot/expert/expert_manifest.json"

    @OptIn(ExperimentalSerializationApi::class)
    private val jsonCodec: Json = Json {
      prettyPrint = true
      prettyPrintIndent = "  "
      encodeDefaults = true
    }

    /** Encodes [manifest] to formatted JSON ending with a single trailing LF newline. */
    fun encodeJson(manifest: ExpertProvenanceManifest): String =
      jsonCodec.encodeToString(manifest) + "\n"

    /** Decodes an [ExpertProvenanceManifest] from a JSON string. */
    fun decodeJson(json: String): ExpertProvenanceManifest =
      jsonCodec.decodeFromString<ExpertProvenanceManifest>(json)
  }
}
