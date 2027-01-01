package com.yahtzeedice.trainer.multiplayer

import com.yahtzeedice.app.bot.BotDecision
import com.yahtzeedice.app.bot.BotDecisionPacing
import com.yahtzeedice.app.bot.expert.DeepSetsScratch
import com.yahtzeedice.app.bot.expert.DeepSetsValueModel
import com.yahtzeedice.app.bot.expert.ExpertTurnEvaluator
import com.yahtzeedice.app.bot.expert.ExpertTurnScratch
import com.yahtzeedice.app.bot.expert.MlpModel
import com.yahtzeedice.app.bot.expert.MultiplayerEvalScratch
import com.yahtzeedice.app.bot.expert.MultiplayerFeatures
import com.yahtzeedice.app.bot.expert.OpponentSnapshot
import com.yahtzeedice.app.bot.expert.SoloEvalScratch
import com.yahtzeedice.app.bot.expert.TopHeavyRewards
import com.yahtzeedice.app.bot.expert.YahtzeeDiceMath
import com.yahtzeedice.app.engine.BotIntelligence
import com.yahtzeedice.app.engine.GamePhase
import com.yahtzeedice.app.engine.PlayerScorecard
import com.yahtzeedice.app.engine.PlayerType
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeGameState
import com.yahtzeedice.app.engine.YahtzeeRules
import com.yahtzeedice.trainer.nn.DeepSetsSample
import com.yahtzeedice.trainer.nn.DeterministicRng
import java.util.IdentityHashMap
import kotlin.random.Random

/**
 * Computes exact `TD(lambda)` return targets along a trajectory `s_0, ..., s_{T-1}`:
 * - `G_{T-1} = terminalReward` (clamped to `[0, 1]`)
 * - For `t = T - 2 down to 0`: `G_t = ((1 - lambda) * bootstrappedValues[t + 1] + lambda * G_{t +
 *   1}).coerceIn(0f, 1f)`
 *
 * When `lambda == 1.0f`, every state receives the exact Monte Carlo [terminalReward]. When `lambda
 * == 0.0f`, every non-final state receives the one-step target `bootstrappedValues[t + 1]` (clamped
 * to `[0, 1]`).
 */
fun computeTdLambdaTargets(
  bootstrappedValues: FloatArray,
  terminalReward: Float,
  lambda: Float,
): FloatArray {
  require(lambda.isFinite() && lambda in 0f..1f) {
    "lambda must be finite and in [0, 1], got $lambda"
  }
  require(terminalReward.isFinite() && terminalReward in 0f..1f) {
    "terminalReward must be finite and in [0, 1], got $terminalReward"
  }
  val n = bootstrappedValues.size
  for (i in 0 until n) {
    require(bootstrappedValues[i].isFinite()) {
      "Non-finite bootstrappedValues[$i]: ${bootstrappedValues[i]}"
    }
  }
  if (n == 0) return FloatArray(0)

  val targets = FloatArray(n)
  targets[n - 1] = terminalReward.coerceIn(0f, 1f)
  val lambdaD = lambda.toDouble()
  val oneMinusLambdaD = 1.0 - lambdaD
  for (t in n - 2 downTo 0) {
    val g =
      oneMinusLambdaD * bootstrappedValues[t + 1].toDouble() + lambdaD * targets[t + 1].toDouble()
    targets[t] = g.toFloat().coerceIn(0f, 1f)
  }
  return targets
}

/**
 * Exact post-turn afterstate feature snapshot captured for a tracked seat during multiplayer game
 * simulation, matching [MultiplayerFeatures] bit-for-bit.
 */
class CapturedAfterstate(
  val selfFeatures: FloatArray,
  val oppFeatures: Array<FloatArray>,
  val oppCount: Int,
  val globalFeatures: FloatArray,
  val turnIndex: Int,
  val myNextTurnsLeft: Int,
) {
  init {
    require(selfFeatures.size == MultiplayerFeatures.SELF_DIM) {
      "selfFeatures size (${selfFeatures.size}) != ${MultiplayerFeatures.SELF_DIM}"
    }
    require(oppCount in 1 until YahtzeeRules.MAX_PLAYERS) {
      "oppCount must be in 1..${YahtzeeRules.MAX_PLAYERS - 1}, got $oppCount"
    }
    require(oppFeatures.size == oppCount) {
      "oppFeatures size (${oppFeatures.size}) != oppCount ($oppCount)"
    }
    require(globalFeatures.size == MultiplayerFeatures.GLOBAL_DIM) {
      "globalFeatures size (${globalFeatures.size}) != ${MultiplayerFeatures.GLOBAL_DIM}"
    }
    require(turnIndex in 0 until YahtzeeDiceMath.CATEGORY_COUNT) {
      "turnIndex must be in 0 until ${YahtzeeDiceMath.CATEGORY_COUNT}, got $turnIndex"
    }
    require(myNextTurnsLeft in 0 until YahtzeeDiceMath.CATEGORY_COUNT) {
      "myNextTurnsLeft must be in 0 until ${YahtzeeDiceMath.CATEGORY_COUNT}, got $myNextTurnsLeft"
    }
  }
}

/** Complete captured trajectory and terminal outcome for one tracked seat in a simulated game. */
class SeatTrajectory(
  val seatIndex: Int,
  val afterstates: List<CapturedAfterstate>,
  val finalScore: Int,
  val terminalReward: Float,
)

/** Outcome and optional tracked trajectories of a simulated multiplayer game. */
class SimulatedGameResult(
  val finalScores: IntArray,
  val terminalRewards: FloatArray,
  val trajectories: List<SeatTrajectory>,
  val perCategoryScores: Array<IntArray>? = null,
)

/**
 * Reusable per-worker scratch buffers for allocation-conscious [MultiplayerGameSimulator]
 * execution. Not thread-safe; allocate one instance per worker thread.
 */
class MultiplayerSimScratch {
  internal val dicePool: IntArray =
    IntArray(
      YahtzeeRules.MAX_PLAYERS *
        YahtzeeDiceMath.CATEGORY_COUNT *
        YahtzeeRules.MAX_ROLLS_PER_TURN *
        YahtzeeDiceMath.DICE_COUNT,
    )
  internal val openMask: IntArray = IntArray(YahtzeeRules.MAX_PLAYERS)
  internal val cappedUpper: IntArray = IntArray(YahtzeeRules.MAX_PLAYERS)
  internal val grandTotal: IntArray = IntArray(YahtzeeRules.MAX_PLAYERS)
  internal val scores: Array<IntArray> =
    Array(YahtzeeRules.MAX_PLAYERS) { IntArray(YahtzeeDiceMath.CATEGORY_COUNT) }
  internal val cachedSoloRem: FloatArray = FloatArray(YahtzeeRules.MAX_PLAYERS)
  internal val cachedSnapshots: Array<OpponentSnapshot?> = arrayOfNulls(YahtzeeRules.MAX_PLAYERS)
  internal val oppSnapshotsBuf: Array<OpponentSnapshot> =
    Array(YahtzeeRules.MAX_PLAYERS - 1) { DUMMY_SNAPSHOT }
  internal val scorecardDirty: BooleanArray = BooleanArray(YahtzeeRules.MAX_PLAYERS)
  internal val cachedScorecards: Array<PlayerScorecard?> = arrayOfNulls(YahtzeeRules.MAX_PLAYERS)
  internal val dice: IntArray = IntArray(YahtzeeDiceMath.DICE_COUNT)
  internal val held: BooleanArray = BooleanArray(YahtzeeDiceMath.DICE_COUNT)
  internal val diceListView: List<Int> = IntArrayListView(dice)
  internal val heldListView: List<Boolean> = BooleanArrayListView(held)
  internal val turnScratch: ExpertTurnScratch = ExpertTurnScratch()

  private val soloScratches: IdentityHashMap<MlpModel, SoloEvalScratch> = IdentityHashMap()
  private val multiScratches:
    IdentityHashMap<DeepSetsValueModel, IdentityHashMap<MlpModel, MultiplayerEvalScratch>> =
    IdentityHashMap()
  private val targetScratches: IdentityHashMap<DeepSetsValueModel, DeepSetsScratch> =
    IdentityHashMap()

  internal fun soloScratchFor(soloModel: MlpModel): SoloEvalScratch {
    val existing = soloScratches[soloModel]
    if (existing != null) return existing
    val created = SoloEvalScratch(soloModel)
    soloScratches[soloModel] = created
    return created
  }

  internal fun multiScratchFor(
    soloModel: MlpModel,
    multiModel: DeepSetsValueModel,
  ): MultiplayerEvalScratch {
    var bySolo = multiScratches[multiModel]
    if (bySolo == null) {
      bySolo = IdentityHashMap()
      multiScratches[multiModel] = bySolo
    }
    val existing = bySolo[soloModel]
    if (existing != null) return existing
    val created = MultiplayerEvalScratch(soloModel, multiModel)
    bySolo[soloModel] = created
    return created
  }

  internal fun targetScratchFor(targetModel: DeepSetsValueModel): DeepSetsScratch {
    val existing = targetScratches[targetModel]
    if (existing != null) return existing
    val created = DeepSetsScratch(targetModel)
    targetScratches[targetModel] = created
    return created
  }

  /** Releases cached per-model DeepSets scratch buffers so retired checkpoints can be GC'd. */
  fun clearDeepSetsModelCaches() {
    multiScratches.clear()
    targetScratches.clear()
  }

  private companion object {
    val DUMMY_SNAPSHOT: OpponentSnapshot = OpponentSnapshot(0, 0, 0, 0f)
  }
}

internal interface TurnStepListener {
  fun onRoll(seatIndex: Int, round: Int, rollCount: Int, dice: IntArray, held: BooleanArray)

  fun onDecision(seatIndex: Int, round: Int, rollCount: Int, decision: BotDecision)

  fun onScored(
    seatIndex: Int,
    round: Int,
    category: YahtzeeCategory,
    points: Int,
    grandTotal: Int,
  )
}

/**
 * Fast, allocation-conscious, `:engine`-exact multiplayer Yahtzee simulator supporting 2..6 players
 * across [SeatPolicy.LearnerMultiplayer], [SeatPolicy.SoloExpectedScore], and
 * [SeatPolicy.HeuristicBot] seats.
 *
 * Key optimizations & invariants:
 * - Builds per-turn `outcomeValues` **once** at Roll 1 for `LearnerMultiplayer` and
 *   `SoloExpectedScore` seats (reusing cached opponent [OpponentSnapshot]s and `V_solo`
 *   predictions), and reuses that exact table across Roll 1, Roll 2, and Roll 3.
 * - Lazily materializes `:engine` [PlayerScorecard] maps **only** when a `HeuristicBot` seat acts.
 * - Evaluates Roll 13 when `allOpponentsComplete` using exact [TopHeavyRewards] with zero
 *   exploration noise or random actions.
 * - Pre-draws per-`(seat, round, roll, die)` faces deterministically from
 *   [DeterministicRng]`(gameSeed)` so paired-dice seat swaps share identical dice streams
 *   regardless of differing hold/stop decisions, and parallel simulation across any `workerCount`
 *   produces 100% bit-for-bit identical trajectories.
 */
object MultiplayerGameSimulator {
  private const val DICE_STREAM_SALT: Long = 0x517cc1b727220a95L
  private const val POLICY_STREAM_SALT: Long = -0x61c8864680b583ebL
  private const val ROLLS_PER_TURN: Int = YahtzeeRules.MAX_ROLLS_PER_TURN
  private const val DICE_COUNT: Int = YahtzeeDiceMath.DICE_COUNT
  private const val ROUNDS_PER_GAME: Int = YahtzeeDiceMath.CATEGORY_COUNT
  private const val DICE_PER_ROUND: Int = ROLLS_PER_TURN * DICE_COUNT // 15
  private const val DICE_PER_SEAT: Int = ROUNDS_PER_GAME * DICE_PER_ROUND // 195

  /** Delegates to top-level [computeTdLambdaTargets]. */
  fun computeTdLambdaTargets(
    bootstrappedValues: FloatArray,
    terminalReward: Float,
    lambda: Float,
  ): FloatArray =
    com.yahtzeedice.trainer.multiplayer.computeTdLambdaTargets(
      bootstrappedValues = bootstrappedValues,
      terminalReward = terminalReward,
      lambda = lambda,
    )

  /**
   * Converts a captured [SeatTrajectory] into [DeepSetsSample] training examples with `TD(lambda)`
   * targets evaluated via [targetModel] (or exact Monte Carlo `terminalReward` when `targetModel ==
   * null || lambda == 1.0f`).
   */
  fun buildTrainingSamples(
    trajectory: SeatTrajectory,
    targetModel: DeepSetsValueModel?,
    lambda: Float,
    scratch: MultiplayerSimScratch? = null,
  ): List<DeepSetsSample> {
    require(lambda.isFinite() && lambda in 0f..1f) {
      "lambda must be finite and in [0, 1], got $lambda"
    }
    val states = trajectory.afterstates
    if (states.isEmpty()) return emptyList()

    if (targetModel == null || lambda == 1.0f) {
      val mcTarget = trajectory.terminalReward.coerceIn(0f, 1f)
      return List(states.size) { i ->
        val s = states[i]
        DeepSetsSample(
          selfFeatures = s.selfFeatures,
          oppFeatures = s.oppFeatures,
          oppCount = s.oppCount,
          globalFeatures = s.globalFeatures,
          target = mcTarget,
        )
      }
    }

    validateMultiSchema(targetModel)
    val deepSetsScratch = scratch?.targetScratchFor(targetModel) ?: DeepSetsScratch(targetModel)
    val n = states.size
    val bootstrapped = FloatArray(n)
    // bootstrapped[0] is never read by computeTdLambdaTargets (only indices 1 until n).
    for (t in 1 until n) {
      val s = states[t]
      bootstrapped[t] =
        targetModel.predictUtility(
          selfFeatures = s.selfFeatures,
          oppFeatures = s.oppFeatures,
          oppCount = s.oppCount,
          globalFeatures = s.globalFeatures,
          scratch = deepSetsScratch,
        )
    }
    val targets = computeTdLambdaTargets(bootstrapped, trajectory.terminalReward, lambda)
    return List(n) { i ->
      val s = states[i]
      DeepSetsSample(
        selfFeatures = s.selfFeatures,
        oppFeatures = s.oppFeatures,
        oppCount = s.oppCount,
        globalFeatures = s.globalFeatures,
        target = targets[i],
      )
    }
  }

  /**
   * Simulates a complete 13-round multiplayer game of `policies.size` (`2..6`) players seeded
   * exclusively from [gameSeed].
   *
   * @param gameSeed Deterministic seed for all dice rolls, tie-breaking, and exploration noise.
   * @param policies Per-seat policies (`2..6` players, turn order `0..N-1`).
   * @param trackedSeats Optional boolean mask of length `policies.size`; when non-null, captures
   *   exact post-turn afterstates for each seat where `trackedSeats[seat] == true` whenever
   *   `!(myNextTurnsLeft == 0 && allOpponentsComplete)`.
   * @param featureSoloModel Optional `V_solo` model used to populate captured afterstate features
   *   when [trackedSeats] tracks at least one seat; inferred from [policies] if omitted.
   * @param scratch Optional per-worker [MultiplayerSimScratch] to eliminate hot-loop allocations.
   * @param recordScorecards When `true`, populates [SimulatedGameResult.perCategoryScores].
   * @param soloPredTable Optional precomputed O(1) solo remaining-value table (length
   *   [ExpertTurnEvaluator.SOLO_PRED_TABLE_SIZE]) matching `featureSoloModel` (or the inferred solo
   *   model in [policies]) to avoid repeated `V_solo` MLP evaluations.
   */
  fun simulateGame(
    gameSeed: Long,
    policies: List<SeatPolicy>,
    trackedSeats: BooleanArray? = null,
    featureSoloModel: MlpModel? = null,
    scratch: MultiplayerSimScratch? = null,
    recordScorecards: Boolean = false,
    soloPredTable: FloatArray? = null,
  ): SimulatedGameResult =
    simulateGameInternal(
      gameSeed = gameSeed,
      policies = policies,
      trackedSeats = trackedSeats,
      featureSoloModel = featureSoloModel,
      scratch = scratch,
      recordScorecards = recordScorecards,
      soloPredTable = soloPredTable,
      listener = null,
    )

  internal fun simulateGameInternal(
    gameSeed: Long,
    policies: List<SeatPolicy>,
    trackedSeats: BooleanArray? = null,
    featureSoloModel: MlpModel? = null,
    scratch: MultiplayerSimScratch? = null,
    recordScorecards: Boolean = false,
    soloPredTable: FloatArray? = null,
    listener: TurnStepListener? = null,
  ): SimulatedGameResult {
    val playerCount = policies.size
    require(playerCount in TopHeavyRewards.MIN_PLAYERS..YahtzeeRules.MAX_PLAYERS) {
      "playerCount must be in ${TopHeavyRewards.MIN_PLAYERS}..${YahtzeeRules.MAX_PLAYERS}, got $playerCount"
    }
    if (soloPredTable != null) {
      require(soloPredTable.size == ExpertTurnEvaluator.SOLO_PRED_TABLE_SIZE) {
        "soloPredTable length (${soloPredTable.size}) != ${ExpertTurnEvaluator.SOLO_PRED_TABLE_SIZE}"
      }
    }
    var anyTracked = false
    if (trackedSeats != null) {
      require(trackedSeats.size == playerCount) {
        "trackedSeats size (${trackedSeats.size}) != playerCount ($playerCount)"
      }
      for (i in 0 until playerCount) {
        if (trackedSeats[i]) {
          anyTracked = true
          break
        }
      }
    }

    val effectiveFeatureSoloModel =
      if (anyTracked) {
        val resolved =
          featureSoloModel
            ?: findSoloModel(policies)
            ?: throw IllegalArgumentException(
              "featureSoloModel is required when tracking seats without any neural SeatPolicy",
            )
        validateSoloSchema(resolved)
        resolved
      } else {
        featureSoloModel?.also(::validateSoloSchema) ?: findSoloModel(policies)
      }

    val sim = scratch ?: MultiplayerSimScratch()
    val baseRng = DeterministicRng(gameSeed)

    // Pre-draw independent per-(seat, round, roll, die) dice faces so paired-dice seat swaps
    // receive identical dice streams regardless of hold/early-stop differences.
    val dicePool = sim.dicePool
    val policyRngs = Array(playerCount) { p -> baseRng.derive(POLICY_STREAM_SALT + p.toLong()) }
    val policyKotlinRngs = Array(playerCount) { p -> DeterministicKotlinRandom(policyRngs[p]) }
    for (p in 0 until playerCount) {
      val seatDiceRng = baseRng.derive(DICE_STREAM_SALT + p.toLong())
      val baseOffset = p * DICE_PER_SEAT
      for (i in 0 until DICE_PER_SEAT) {
        dicePool[baseOffset + i] = seatDiceRng.nextInt(YahtzeeDiceMath.FACE_COUNT) + 1
      }
    }

    // Initialize player states.
    val openMask = sim.openMask
    val cappedUpper = sim.cappedUpper
    val grandTotal = sim.grandTotal
    val scores = sim.scores
    val cachedSoloRem = sim.cachedSoloRem
    val cachedSnapshots = sim.cachedSnapshots
    val scorecardDirty = sim.scorecardDirty
    val cachedScorecards = sim.cachedScorecards

    val initialSoloRem =
      if (effectiveFeatureSoloModel != null) {
        if (soloPredTable != null) {
          soloPredTable[(YahtzeeDiceMath.ALL_OPEN_MASK shl 6) or 0]
        } else {
          val soloScratch = sim.soloScratchFor(effectiveFeatureSoloModel)
          ExpertTurnEvaluator.predictSoloRemaining(
            soloModel = effectiveFeatureSoloModel,
            openMask = YahtzeeDiceMath.ALL_OPEN_MASK,
            cappedUpper = 0,
            featureBuf = soloScratch.featureBuf,
            scratchA = soloScratch.mlpScratchA,
            scratchB = soloScratch.mlpScratchB,
          )
        }
      } else {
        0f
      }
    val initialSnapshot =
      if (effectiveFeatureSoloModel != null) {
        OpponentSnapshot(YahtzeeDiceMath.ALL_OPEN_MASK, 0, 0, initialSoloRem)
      } else {
        null
      }

    for (p in 0 until playerCount) {
      openMask[p] = YahtzeeDiceMath.ALL_OPEN_MASK
      cappedUpper[p] = 0
      grandTotal[p] = 0
      scores[p].fill(-1)
      cachedSoloRem[p] = initialSoloRem
      cachedSnapshots[p] = initialSnapshot
      scorecardDirty[p] = true
      cachedScorecards[p] = null
    }

    val seatAfterstates: Array<ArrayList<CapturedAfterstate>?> =
      Array(playerCount) { p ->
        if (trackedSeats != null && trackedSeats[p]) ArrayList(ROUNDS_PER_GAME) else null
      }

    val dice = sim.dice
    val held = sim.held
    val diceView = sim.diceListView
    val heldView = sim.heldListView
    val oppSnapshotsBuf = sim.oppSnapshotsBuf
    val oppCount = playerCount - 1

    // Play 13 full rounds in round-robin order 0..playerCount-1.
    for (round in 0 until ROUNDS_PER_GAME) {
      for (p in 0 until playerCount) {
        val policy = policies[p]
        val seatRng = policyRngs[p]
        val seatKotlinRng = policyKotlinRngs[p]
        val seatRoundDiceBase = p * DICE_PER_SEAT + round * DICE_PER_ROUND

        // Roll 1: roll all 5 dice, clear holds.
        for (d in 0 until DICE_COUNT) {
          dice[d] = dicePool[seatRoundDiceBase + d]
          held[d] = false
        }
        listener?.onRoll(p, round, 1, dice, held)

        val chosenCatOrdinal: Int =
          when (policy) {
            is SeatPolicy.HeuristicBot -> {
              runHeuristicTurn(
                playerIndex = p,
                round = round,
                playerCount = playerCount,
                policy = policy,
                policies = policies,
                scores = scores,
                scorecardDirty = scorecardDirty,
                cachedScorecards = cachedScorecards,
                dice = dice,
                held = held,
                dicePool = dicePool,
                seatRoundDiceBase = seatRoundDiceBase,
                seatKotlinRng = seatKotlinRng,
                listener = listener,
              )
            }
            is SeatPolicy.SoloExpectedScore -> {
              val turnScratch: ExpertTurnScratch
              val outcomeValues: FloatArray
              if (soloPredTable != null && policy.soloModel === effectiveFeatureSoloModel) {
                turnScratch = sim.turnScratch
                outcomeValues =
                  ExpertTurnEvaluator.soloOutcomeTable(
                    openMask = openMask[p],
                    cappedUpper = cappedUpper[p],
                    soloPredTable = soloPredTable,
                    outcomeValues = turnScratch.outcomeValues,
                  )
              } else {
                val soloScratch = sim.soloScratchFor(policy.soloModel)
                turnScratch = soloScratch.turnScratch
                outcomeValues =
                  ExpertTurnEvaluator.soloOutcomeTable(
                    openMask = openMask[p],
                    cappedUpper = cappedUpper[p],
                    soloModel = policy.soloModel,
                    scratch = soloScratch,
                  )
              }
              if (policy.noiseStdPoints > 0f) {
                addOutcomeNoise(
                  openMask = openMask[p],
                  outcomeValues = outcomeValues,
                  noiseStd = policy.noiseStdPoints,
                  rng = seatRng,
                )
              }
              runOutcomeTableTurn(
                playerIndex = p,
                round = round,
                openMask = openMask[p],
                outcomeValues = outcomeValues,
                turnScratch = turnScratch,
                allowEpsilonRandom = false,
                epsilonRandomAction = 0f,
                dice = dice,
                held = held,
                diceView = diceView,
                heldView = heldView,
                dicePool = dicePool,
                seatRoundDiceBase = seatRoundDiceBase,
                seatRng = seatRng,
                seatKotlinRng = seatKotlinRng,
                listener = listener,
              )
            }
            is SeatPolicy.LearnerMultiplayer -> {
              val multiScratch = sim.multiScratchFor(policy.soloModel, policy.multiModel)
              fillOpponentSnapshots(
                playerIndex = p,
                playerCount = playerCount,
                openMask = openMask,
                cappedUpper = cappedUpper,
                grandTotal = grandTotal,
                cachedSoloModel = effectiveFeatureSoloModel,
                cachedSnapshots = cachedSnapshots,
                requiredSoloModel = policy.soloModel,
                sim = sim,
                out = oppSnapshotsBuf,
              )
              val isExactTerminal =
                YahtzeeDiceMath.openCountTable[openMask[p]] == 1 &&
                  areAllOpponentsComplete(p, playerCount, openMask)
              val outcomeValues =
                if (soloPredTable != null && policy.soloModel === effectiveFeatureSoloModel) {
                  ExpertTurnEvaluator.multiplayerOutcomeTable(
                    openMask = openMask[p],
                    cappedUpper = cappedUpper[p],
                    grandTotal = grandTotal[p],
                    opponents = oppSnapshotsBuf,
                    oppCount = oppCount,
                    soloPredTable = soloPredTable,
                    multiModel = policy.multiModel,
                    scratch = multiScratch,
                  )
                } else {
                  ExpertTurnEvaluator.multiplayerOutcomeTable(
                    openMask = openMask[p],
                    cappedUpper = cappedUpper[p],
                    grandTotal = grandTotal[p],
                    opponents = oppSnapshotsBuf,
                    oppCount = oppCount,
                    soloModel = policy.soloModel,
                    multiModel = policy.multiModel,
                    scratch = multiScratch,
                  )
                }
              if (!isExactTerminal && policy.explorationNoise > 0f) {
                addOutcomeNoise(
                  openMask = openMask[p],
                  outcomeValues = outcomeValues,
                  noiseStd = policy.explorationNoise,
                  rng = seatRng,
                )
              }
              runOutcomeTableTurn(
                playerIndex = p,
                round = round,
                openMask = openMask[p],
                outcomeValues = outcomeValues,
                turnScratch = multiScratch.turnScratch,
                allowEpsilonRandom = !isExactTerminal && policy.epsilonRandomAction > 0f,
                epsilonRandomAction = policy.epsilonRandomAction,
                dice = dice,
                held = held,
                diceView = diceView,
                heldView = heldView,
                dicePool = dicePool,
                seatRoundDiceBase = seatRoundDiceBase,
                seatRng = seatRng,
                seatKotlinRng = seatKotlinRng,
                listener = listener,
              )
            }
          }

        // Apply exact scoring update matching YahtzeeRules.
        check((openMask[p] and (1 shl chosenCatOrdinal)) != 0) {
          "Seat $p attempted to score closed category ${YahtzeeCategory.entries[chosenCatOrdinal]}"
        }
        val diceIndex = YahtzeeDiceMath.diceToIndex(dice[0], dice[1], dice[2], dice[3], dice[4])
        val points = YahtzeeDiceMath.score(diceIndex, chosenCatOrdinal)
        val bonusDelta = YahtzeeDiceMath.upperBonusDelta(cappedUpper[p], chosenCatOrdinal, points)
        cappedUpper[p] = YahtzeeDiceMath.nextUpper(cappedUpper[p], chosenCatOrdinal, points)
        grandTotal[p] += points + bonusDelta
        openMask[p] = openMask[p] xor (1 shl chosenCatOrdinal)
        scores[p][chosenCatOrdinal] = points
        scorecardDirty[p] = true
        listener?.onScored(
          seatIndex = p,
          round = round,
          category = YahtzeeCategory.entries[chosenCatOrdinal],
          points = points,
          grandTotal = grandTotal[p],
        )

        // Keep cached OpponentSnapshot for seat p continuously up-to-date.
        if (effectiveFeatureSoloModel != null) {
          val nextSoloRem =
            if (openMask[p] == 0) {
              0f
            } else if (soloPredTable != null) {
              soloPredTable[(openMask[p] shl 6) or cappedUpper[p]]
            } else {
              val soloScratch = sim.soloScratchFor(effectiveFeatureSoloModel)
              ExpertTurnEvaluator.predictSoloRemaining(
                soloModel = effectiveFeatureSoloModel,
                openMask = openMask[p],
                cappedUpper = cappedUpper[p],
                featureBuf = soloScratch.featureBuf,
                scratchA = soloScratch.mlpScratchA,
                scratchB = soloScratch.mlpScratchB,
              )
            }
          cachedSoloRem[p] = nextSoloRem
          cachedSnapshots[p] =
            OpponentSnapshot(
              openMask = openMask[p],
              cappedUpper = cappedUpper[p],
              grandTotal = grandTotal[p],
              soloExpectedRemaining = nextSoloRem,
            )
        }

        // Capture post-turn afterstate for tracked learner seats (skipping exact terminal state
        // myNextTurnsLeft == 0 && allOpponentsComplete).
        val afterstateList = seatAfterstates[p]
        if (afterstateList != null) {
          val myNextTurnsLeft = YahtzeeDiceMath.openCountTable[openMask[p]]
          val allOppDone = areAllOpponentsComplete(p, playerCount, openMask)
          if (!(myNextTurnsLeft == 0 && allOppDone)) {
            val myNextTotal = grandTotal[p]
            val myNextSoloRem = cachedSoloRem[p]
            val myNextProj = myNextTotal + myNextSoloRem
            val myNextRemVar = YahtzeeDiceMath.remainingScoreVariance(openMask[p], cappedUpper[p])

            var oppIdx = 0
            for (j in 0 until playerCount) {
              if (j != p) {
                oppSnapshotsBuf[oppIdx] = checkNotNull(cachedSnapshots[j])
                oppIdx += 1
              }
            }

            val selfFeat = FloatArray(MultiplayerFeatures.SELF_DIM)
            MultiplayerFeatures.fillSelf(
              openMask = openMask[p],
              cappedUpper = cappedUpper[p],
              grandTotal = myNextTotal,
              soloExpectedRemaining = myNextSoloRem,
              out = selfFeat,
            )
            val oppFeats =
              Array(oppCount) { k ->
                FloatArray(MultiplayerFeatures.OPP_DIM).also { buf ->
                  MultiplayerFeatures.fillOpponent(
                    opp = oppSnapshotsBuf[k],
                    myNextTotal = myNextTotal,
                    myNextProj = myNextProj,
                    myNextTurnsLeft = myNextTurnsLeft,
                    myNextRemVar = myNextRemVar,
                    out = buf,
                  )
                }
              }
            val globalFeat = FloatArray(MultiplayerFeatures.GLOBAL_DIM)
            MultiplayerFeatures.fillGlobal(
              playerCount = playerCount,
              myNextTotal = myNextTotal,
              myNextProj = myNextProj,
              myNextTurnsLeft = myNextTurnsLeft,
              myNextRemVar = myNextRemVar,
              opponents = oppSnapshotsBuf,
              oppCount = oppCount,
              out = globalFeat,
            )
            afterstateList.add(
              CapturedAfterstate(
                selfFeatures = selfFeat,
                oppFeatures = oppFeats,
                oppCount = oppCount,
                globalFeatures = globalFeat,
                turnIndex = round,
                myNextTurnsLeft = myNextTurnsLeft,
              ),
            )
          }
        }
      }
    }

    val finalScores = IntArray(playerCount) { grandTotal[it] }
    val terminalRewards = TopHeavyRewards.computeTerminalRewards(finalScores)
    val trajectories = ArrayList<SeatTrajectory>(playerCount)
    for (p in 0 until playerCount) {
      val list = seatAfterstates[p]
      if (list != null) {
        trajectories.add(
          SeatTrajectory(
            seatIndex = p,
            afterstates = list,
            finalScore = finalScores[p],
            terminalReward = terminalRewards[p],
          ),
        )
      }
    }
    val recordedScores =
      if (recordScorecards) {
        Array(playerCount) { p -> scores[p].copyOf() }
      } else {
        null
      }
    return SimulatedGameResult(
      finalScores = finalScores,
      terminalRewards = terminalRewards,
      trajectories = trajectories,
      perCategoryScores = recordedScores,
    )
  }

  private fun runHeuristicTurn(
    playerIndex: Int,
    round: Int,
    playerCount: Int,
    policy: SeatPolicy.HeuristicBot,
    policies: List<SeatPolicy>,
    scores: Array<IntArray>,
    scorecardDirty: BooleanArray,
    cachedScorecards: Array<PlayerScorecard?>,
    dice: IntArray,
    held: BooleanArray,
    dicePool: IntArray,
    seatRoundDiceBase: Int,
    seatKotlinRng: Random,
    listener: TurnStepListener?,
  ): Int {
    val players =
      materializeScorecards(playerCount, policies, scores, scorecardDirty, cachedScorecards)
    var rollCount = 1
    while (true) {
      val state =
        YahtzeeGameState(
          phase = GamePhase.PLAYING,
          players = players,
          currentPlayerIndex = playerIndex,
          dice = dice.toList(),
          held = held.toList(),
          rollCount = rollCount,
        )
      val decision = policy.strategy.decide(state, seatKotlinRng)
      listener?.onDecision(playerIndex, round, rollCount, decision)
      when (decision) {
        is BotDecision.Score -> return decision.category.ordinal
        is BotDecision.HoldAndRoll -> {
          check(rollCount < ROLLS_PER_TURN) {
            "Seat $playerIndex returned HoldAndRoll on roll $rollCount"
          }
          rollCount += 1
          val rollDiceOffset = seatRoundDiceBase + (rollCount - 1) * DICE_COUNT
          for (d in 0 until DICE_COUNT) {
            val keep = decision.targetHeld[d]
            held[d] = keep
            if (!keep) {
              dice[d] = dicePool[rollDiceOffset + d]
            }
          }
          listener?.onRoll(playerIndex, round, rollCount, dice, held)
        }
      }
    }
  }

  private fun runOutcomeTableTurn(
    playerIndex: Int,
    round: Int,
    openMask: Int,
    outcomeValues: FloatArray,
    turnScratch: ExpertTurnScratch,
    allowEpsilonRandom: Boolean,
    epsilonRandomAction: Float,
    dice: IntArray,
    held: BooleanArray,
    diceView: List<Int>,
    heldView: List<Boolean>,
    dicePool: IntArray,
    seatRoundDiceBase: Int,
    seatRng: DeterministicRng,
    seatKotlinRng: Random,
    listener: TurnStepListener?,
  ): Int {
    var rollCount = 1
    while (true) {
      val decision =
        if (
          allowEpsilonRandom &&
            rollCount < ROLLS_PER_TURN &&
            seatRng.nextFloat() < epsilonRandomAction
        ) {
          sampleRandomLegalAction(dice, diceView, heldView, openMask, seatRng)
        } else {
          ExpertTurnEvaluator.decideFromOutcomeTable(
            dice = diceView,
            held = heldView,
            rollCount = rollCount,
            openMask = openMask,
            outcomeValues = outcomeValues,
            scratch = turnScratch,
            random = seatKotlinRng,
          )
        }
      listener?.onDecision(playerIndex, round, rollCount, decision)
      when (decision) {
        is BotDecision.Score -> return decision.category.ordinal
        is BotDecision.HoldAndRoll -> {
          check(rollCount < ROLLS_PER_TURN) {
            "Seat $playerIndex returned HoldAndRoll on roll $rollCount"
          }
          rollCount += 1
          val rollDiceOffset = seatRoundDiceBase + (rollCount - 1) * DICE_COUNT
          for (d in 0 until DICE_COUNT) {
            val keep = decision.targetHeld[d]
            held[d] = keep
            if (!keep) {
              dice[d] = dicePool[rollDiceOffset + d]
            }
          }
          listener?.onRoll(playerIndex, round, rollCount, dice, held)
        }
      }
    }
  }

  private fun sampleRandomLegalAction(
    dice: IntArray,
    diceView: List<Int>,
    heldView: List<Boolean>,
    openMask: Int,
    rng: DeterministicRng,
  ): BotDecision {
    val diceIndex = YahtzeeDiceMath.diceToIndex(dice[0], dice[1], dice[2], dice[3], dice[4])
    val nonFullHolds = YahtzeeDiceMath.nonFullHoldsForDice(diceIndex)
    val openCount = YahtzeeDiceMath.openCountTable[openMask]
    val pick = rng.nextInt(nonFullHolds.size + openCount)
    return if (pick < nonFullHolds.size) {
      val stickyMask = YahtzeeDiceMath.resolveStickyHoldMask(diceView, heldView, nonFullHolds[pick])
      BotDecision.HoldAndRoll(stickyMask, BotDecisionPacing.ROUTINE, null)
    } else {
      val catOrd = nthOpenCategory(openMask, pick - nonFullHolds.size)
      BotDecision.Score(YahtzeeCategory.entries[catOrd], BotDecisionPacing.ROUTINE, null)
    }
  }

  private fun nthOpenCategory(openMask: Int, targetIdx: Int): Int {
    var remaining = targetIdx
    for (c in 0 until YahtzeeDiceMath.CATEGORY_COUNT) {
      if ((openMask and (1 shl c)) != 0) {
        if (remaining == 0) return c
        remaining -= 1
      }
    }
    error("No open category at index $targetIdx for openMask=$openMask")
  }

  private fun addOutcomeNoise(
    openMask: Int,
    outcomeValues: FloatArray,
    noiseStd: Float,
    rng: DeterministicRng,
  ) {
    val stdD = noiseStd.toDouble()
    for (cat in 0 until YahtzeeDiceMath.CATEGORY_COUNT) {
      if ((openMask and (1 shl cat)) == 0) continue
      val slotCount = YahtzeeDiceMath.categoryAchievableScores(cat).size
      val base = cat * YahtzeeDiceMath.MAX_SCORE_SLOTS
      for (slot in 0 until slotCount) {
        outcomeValues[base + slot] += (rng.nextGaussian() * stdD).toFloat()
      }
    }
  }

  private fun fillOpponentSnapshots(
    playerIndex: Int,
    playerCount: Int,
    openMask: IntArray,
    cappedUpper: IntArray,
    grandTotal: IntArray,
    cachedSoloModel: MlpModel?,
    cachedSnapshots: Array<OpponentSnapshot?>,
    requiredSoloModel: MlpModel,
    sim: MultiplayerSimScratch,
    out: Array<OpponentSnapshot>,
  ) {
    val useCache = requiredSoloModel === cachedSoloModel
    val soloScratch = if (useCache) null else sim.soloScratchFor(requiredSoloModel)
    var outIdx = 0
    for (j in 0 until playerCount) {
      if (j == playerIndex) continue
      out[outIdx] =
        if (useCache) {
          checkNotNull(cachedSnapshots[j])
        } else {
          val s = checkNotNull(soloScratch)
          val rem =
            if (openMask[j] == 0) {
              0f
            } else {
              ExpertTurnEvaluator.predictSoloRemaining(
                soloModel = requiredSoloModel,
                openMask = openMask[j],
                cappedUpper = cappedUpper[j],
                featureBuf = s.featureBuf,
                scratchA = s.mlpScratchA,
                scratchB = s.mlpScratchB,
              )
            }
          OpponentSnapshot(openMask[j], cappedUpper[j], grandTotal[j], rem)
        }
      outIdx += 1
    }
  }

  private fun areAllOpponentsComplete(
    playerIndex: Int,
    playerCount: Int,
    openMask: IntArray,
  ): Boolean {
    for (j in 0 until playerCount) {
      if (j != playerIndex && openMask[j] != 0) return false
    }
    return true
  }

  private fun materializeScorecards(
    playerCount: Int,
    policies: List<SeatPolicy>,
    scores: Array<IntArray>,
    scorecardDirty: BooleanArray,
    cachedScorecards: Array<PlayerScorecard?>,
  ): List<PlayerScorecard> {
    val categories = YahtzeeCategory.entries
    for (p in 0 until playerCount) {
      if (scorecardDirty[p] || cachedScorecards[p] == null) {
        val playerScores = scores[p]
        val scoreMap = LinkedHashMap<YahtzeeCategory, Int>(YahtzeeDiceMath.CATEGORY_COUNT * 2)
        for (c in 0 until YahtzeeDiceMath.CATEGORY_COUNT) {
          val pts = playerScores[c]
          if (pts >= 0) {
            scoreMap[categories[c]] = pts
          }
        }
        val intelligence =
          when (val pol = policies[p]) {
            is SeatPolicy.HeuristicBot -> pol.intelligence
            is SeatPolicy.LearnerMultiplayer,
            is SeatPolicy.SoloExpectedScore -> BotIntelligence.EXPERT
          }
        cachedScorecards[p] =
          PlayerScorecard(
            name = "Seat $p",
            scores = scoreMap,
            type = PlayerType.Bot(intelligence),
            colorIndex = p,
          )
        scorecardDirty[p] = false
      }
    }
    return List(playerCount) { p -> checkNotNull(cachedScorecards[p]) }
  }

  private fun findSoloModel(policies: List<SeatPolicy>): MlpModel? {
    for (i in policies.indices) {
      when (val p = policies[i]) {
        is SeatPolicy.LearnerMultiplayer -> return p.soloModel
        is SeatPolicy.SoloExpectedScore -> return p.soloModel
        is SeatPolicy.HeuristicBot -> continue
      }
    }
    return null
  }
}

/** Deterministic [kotlin.random.Random] adapter backed exclusively by [DeterministicRng]. */
internal class DeterministicKotlinRandom(private val rng: DeterministicRng) : Random() {
  override fun nextBits(bitCount: Int): Int =
    when {
      bitCount <= 0 -> 0
      bitCount >= 32 -> (rng.nextLong() ushr 32).toInt()
      else -> (rng.nextLong() ushr (64 - bitCount)).toInt()
    }

  override fun nextInt(): Int = (rng.nextLong() ushr 32).toInt()

  override fun nextInt(until: Int): Int = rng.nextInt(until)

  override fun nextLong(): Long = rng.nextLong()

  override fun nextDouble(): Double = rng.nextDouble()

  override fun nextFloat(): Float = rng.nextFloat()
}

private class IntArrayListView(private val backing: IntArray) : AbstractList<Int>() {
  override val size: Int
    get() = backing.size

  override fun get(index: Int): Int = backing[index]
}

private class BooleanArrayListView(private val backing: BooleanArray) : AbstractList<Boolean>() {
  override val size: Int
    get() = backing.size

  override fun get(index: Int): Boolean = backing[index]
}
