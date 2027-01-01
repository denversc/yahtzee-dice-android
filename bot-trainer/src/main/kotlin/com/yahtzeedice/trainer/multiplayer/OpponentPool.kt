package com.yahtzeedice.trainer.multiplayer

import com.yahtzeedice.app.bot.AdvancedBotStrategy
import com.yahtzeedice.app.bot.BeginnerBotStrategy
import com.yahtzeedice.app.bot.BotStrategy
import com.yahtzeedice.app.bot.BotTemperament
import com.yahtzeedice.app.bot.IntermediateBotStrategy
import com.yahtzeedice.app.bot.MonkeyBotStrategy
import com.yahtzeedice.app.bot.expert.DeepSetsValueModel
import com.yahtzeedice.app.bot.expert.MlpModel
import com.yahtzeedice.app.bot.expert.MultiplayerFeatures
import com.yahtzeedice.app.bot.expert.SoloFeatures
import com.yahtzeedice.app.engine.BotIntelligence
import com.yahtzeedice.trainer.nn.DeterministicRng

/**
 * Policy controlling a single seat in a simulated multiplayer game.
 *
 * Opponent identities are strictly private to the simulator and are NEVER exposed as features to
 * any learner network — the learner observes visible scorecards only.
 */
sealed interface SeatPolicy {
  /**
   * Multiplayer Expert seat driven by [multiModel] (`W_multi`) and [soloModel] (`V_solo`), with
   * optional non-terminal training exploration ([explorationNoise], [epsilonRandomAction]).
   */
  data class LearnerMultiplayer(
    val multiModel: DeepSetsValueModel,
    val soloModel: MlpModel,
    val explorationNoise: Float = 0f,
    val epsilonRandomAction: Float = 0f,
  ) : SeatPolicy {
    init {
      validateSoloSchema(soloModel)
      validateMultiSchema(multiModel)
      require(explorationNoise.isFinite() && explorationNoise >= 0f) {
        "explorationNoise must be finite and non-negative, got $explorationNoise"
      }
      require(epsilonRandomAction.isFinite() && epsilonRandomAction in 0f..1f) {
        "epsilonRandomAction must be finite and in [0, 1], got $epsilonRandomAction"
      }
    }
  }

  /**
   * Solo expected-score seat driven by [soloModel] (`V_solo`) with optional Gaussian noise
   * ([noiseStdPoints] in points) added to per-turn outcome values to synthesize realistic
   * `~185-245` human-like opponents quickly.
   */
  data class SoloExpectedScore(
    val soloModel: MlpModel,
    val noiseStdPoints: Float = 0f,
  ) : SeatPolicy {
    init {
      validateSoloSchema(soloModel)
      require(noiseStdPoints.isFinite() && noiseStdPoints >= 0f) {
        "noiseStdPoints must be finite and non-negative, got $noiseStdPoints"
      }
    }
  }

  /**
   * Heuristic `:bot` strategy seat wrapping [AdvancedBotStrategy], [IntermediateBotStrategy],
   * [BeginnerBotStrategy], or [MonkeyBotStrategy].
   */
  data class HeuristicBot(
    val strategy: BotStrategy,
    val intelligence: BotIntelligence,
  ) : SeatPolicy
}

/**
 * Confirmed `Mixed` opponent pool for Stage 2 multiplayer RL training (visible scorecards only).
 *
 * Opponent sampling mix (100% total):
 * - **60% Self-play / Expert league**:
 *     - 35% current `W_multi` (falls back to league checkpoint or clean `V_solo` if absent)
 *     - 15% past league `W_multi` checkpoints (falls back to current `W_multi` or clean `V_solo`)
 *     - 10% clean `V_solo` (`noiseStdPoints = 0f`)
 * - **40% Varied-strength realistic opponents**:
 *     - 14% `:bot` `Advanced` (uniform random [BotTemperament])
 *     - 10% `:bot` `Intermediate` (uniform random [BotTemperament])
 *     - 5% `:bot` `Beginner`
 *     - 1% `:bot` `Monkey`
 *     - 10% noisy `V_solo` (`noiseStdPoints` sampled uniformly from `{3f, 8f, 15f}`)
 *
 * Player count sampling (`N in 2..6`): `35% 2P, 20% 3P, 25% 4P, 10% 5P, 10% 6P`.
 */
class MixedOpponentPool(
  val soloModel: MlpModel,
  leagueCheckpoints: List<DeepSetsValueModel> = emptyList(),
  val currentModel: DeepSetsValueModel? = null,
) {
  val leagueCheckpoints: List<DeepSetsValueModel> = leagueCheckpoints.toList()
  private val cleanSoloPolicy: SeatPolicy.SoloExpectedScore
  private val noisySoloPolicies: Array<SeatPolicy.SoloExpectedScore>
  private val currentPolicy: SeatPolicy.LearnerMultiplayer?
  private val leaguePolicies: Array<SeatPolicy.LearnerMultiplayer>

  init {
    validateSoloSchema(soloModel)
    if (currentModel != null) {
      validateMultiSchema(currentModel)
    }
    for (i in this.leagueCheckpoints.indices) {
      validateMultiSchema(this.leagueCheckpoints[i])
    }
    cleanSoloPolicy = SeatPolicy.SoloExpectedScore(soloModel = soloModel, noiseStdPoints = 0f)
    noisySoloPolicies =
      Array(NOISY_SOLO_STD_POINTS.size) { idx ->
        SeatPolicy.SoloExpectedScore(
          soloModel = soloModel,
          noiseStdPoints = NOISY_SOLO_STD_POINTS[idx],
        )
      }
    currentPolicy = currentModel?.let {
      SeatPolicy.LearnerMultiplayer(multiModel = it, soloModel = soloModel)
    }
    leaguePolicies =
      Array(this.leagueCheckpoints.size) { idx ->
        SeatPolicy.LearnerMultiplayer(
          multiModel = this.leagueCheckpoints[idx],
          soloModel = soloModel,
        )
      }
  }

  /**
   * Samples a single opponent [SeatPolicy] from the `Mixed` distribution using [rng] with zero heap
   * allocations.
   */
  fun sampleOpponent(rng: DeterministicRng): SeatPolicy {
    val roll = rng.nextInt(100)
    return when {
      roll < CUM_CURRENT -> {
        currentPolicy
          ?: if (leaguePolicies.isNotEmpty()) {
            leaguePolicies[rng.nextInt(leaguePolicies.size)]
          } else {
            cleanSoloPolicy
          }
      }
      roll < CUM_LEAGUE -> {
        if (leaguePolicies.isNotEmpty()) {
          leaguePolicies[rng.nextInt(leaguePolicies.size)]
        } else {
          currentPolicy ?: cleanSoloPolicy
        }
      }
      roll < CUM_CLEAN_SOLO -> cleanSoloPolicy
      roll < CUM_ADVANCED -> ADVANCED_POLICIES[rng.nextInt(ADVANCED_POLICIES.size)]
      roll < CUM_INTERMEDIATE -> INTERMEDIATE_POLICIES[rng.nextInt(INTERMEDIATE_POLICIES.size)]
      roll < CUM_BEGINNER -> BEGINNER_POLICY
      roll < CUM_MONKEY -> MONKEY_POLICY
      else -> noisySoloPolicies[rng.nextInt(noisySoloPolicies.size)]
    }
  }

  /**
   * Samples a table player count `N in 2..6` with weights `35% 2P, 20% 3P, 25% 4P, 10% 5P, 10% 6P`.
   */
  fun samplePlayerCount(rng: DeterministicRng): Int = Companion.samplePlayerCount(rng)

  companion object {
    private const val CUM_CURRENT = 35 // 35%
    private const val CUM_LEAGUE = 50 // +15%
    private const val CUM_CLEAN_SOLO = 60 // +10%
    private const val CUM_ADVANCED = 74 // +14%
    private const val CUM_INTERMEDIATE = 84 // +10%
    private const val CUM_BEGINNER = 89 // +5%
    private const val CUM_MONKEY = 90 // +1%
    // 90..99 = +10% noisy V_solo

    private const val CUM_2P = 35 // 35%
    private const val CUM_3P = 55 // +20%
    private const val CUM_4P = 80 // +25%
    private const val CUM_5P = 90 // +10%
    // 90..99 = +10% 6P

    val NOISY_SOLO_STD_POINTS: FloatArray = floatArrayOf(3f, 8f, 15f)

    private val ADVANCED_POLICIES: Array<SeatPolicy.HeuristicBot> =
      BotTemperament.entries
        .map { SeatPolicy.HeuristicBot(AdvancedBotStrategy(it), BotIntelligence.ADVANCED) }
        .toTypedArray()

    private val INTERMEDIATE_POLICIES: Array<SeatPolicy.HeuristicBot> =
      BotTemperament.entries
        .map { SeatPolicy.HeuristicBot(IntermediateBotStrategy(it), BotIntelligence.INTERMEDIATE) }
        .toTypedArray()

    val BEGINNER_POLICY: SeatPolicy.HeuristicBot =
      SeatPolicy.HeuristicBot(BeginnerBotStrategy, BotIntelligence.BEGINNER)

    val MONKEY_POLICY: SeatPolicy.HeuristicBot =
      SeatPolicy.HeuristicBot(MonkeyBotStrategy, BotIntelligence.MONKEY)

    /** Returns the pre-instantiated [SeatPolicy.HeuristicBot] for `Advanced` with [temperament]. */
    fun advancedPolicy(temperament: BotTemperament): SeatPolicy.HeuristicBot =
      ADVANCED_POLICIES[temperament.ordinal]

    /**
     * Returns the pre-instantiated [SeatPolicy.HeuristicBot] for `Intermediate` with [temperament].
     */
    fun intermediatePolicy(temperament: BotTemperament): SeatPolicy.HeuristicBot =
      INTERMEDIATE_POLICIES[temperament.ordinal]

    /**
     * Samples a table player count `N in 2..6` with weights `35% 2P, 20% 3P, 25% 4P, 10% 5P, 10%
     * 6P`.
     */
    fun samplePlayerCount(rng: DeterministicRng): Int {
      val roll = rng.nextInt(100)
      return when {
        roll < CUM_2P -> 2
        roll < CUM_3P -> 3
        roll < CUM_4P -> 4
        roll < CUM_5P -> 5
        else -> 6
      }
    }
  }
}

internal fun validateSoloSchema(soloModel: MlpModel) {
  require(soloModel.inputDim == SoloFeatures.DIM && soloModel.outputDim == 1) {
    "soloModel schema must be (${SoloFeatures.DIM} -> 1), got (${soloModel.inputDim} -> ${soloModel.outputDim})"
  }
}

internal fun validateMultiSchema(multiModel: DeepSetsValueModel) {
  require(
    multiModel.selfDim == MultiplayerFeatures.SELF_DIM &&
      multiModel.oppDim == MultiplayerFeatures.OPP_DIM &&
      multiModel.globalDim == MultiplayerFeatures.GLOBAL_DIM,
  ) {
    "multiModel schema must be (selfDim=${MultiplayerFeatures.SELF_DIM}, oppDim=${MultiplayerFeatures.OPP_DIM}, globalDim=${MultiplayerFeatures.GLOBAL_DIM}), got (selfDim=${multiModel.selfDim}, oppDim=${multiModel.oppDim}, globalDim=${multiModel.globalDim})"
  }
}
