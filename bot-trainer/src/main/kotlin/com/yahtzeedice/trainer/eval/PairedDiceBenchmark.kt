package com.yahtzeedice.trainer.eval

import com.yahtzeedice.app.bot.AdvancedBotStrategy
import com.yahtzeedice.app.bot.BotDecision
import com.yahtzeedice.app.bot.BotStrategy
import com.yahtzeedice.app.bot.expert.DeepSetsValueModel
import com.yahtzeedice.app.bot.expert.ExpertTurnEvaluator
import com.yahtzeedice.app.bot.expert.MlpModel
import com.yahtzeedice.app.bot.expert.MultiplayerEvalScratch
import com.yahtzeedice.app.bot.expert.MultiplayerFeatures
import com.yahtzeedice.app.bot.expert.OpponentSnapshot
import com.yahtzeedice.app.bot.expert.SoloEvalScratch
import com.yahtzeedice.app.bot.expert.SoloFeatures
import com.yahtzeedice.app.bot.expert.TopHeavyRewards
import com.yahtzeedice.app.bot.expert.YahtzeeDiceMath
import com.yahtzeedice.app.engine.BotIntelligence
import com.yahtzeedice.app.engine.GamePhase
import com.yahtzeedice.app.engine.PlayerType
import com.yahtzeedice.app.engine.SetupPlayer
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeGameState
import com.yahtzeedice.app.engine.YahtzeeRules
import com.yahtzeedice.trainer.nn.DeterministicRng
import com.yahtzeedice.trainer.solo.precomputeSoloPredTable
import java.util.concurrent.CancellationException
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.ThreadFactory
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * [BotStrategy] wrapper around a trained Stage 1 Solo [MlpModel] (`V_solo`) with reusable scratch
 * buffers, optional O(1) precomputed [soloPredTable] lookup, and exact 1-turn outcome-table caching
 * across Rolls 1–3.
 *
 * Instances are NOT thread-safe; create one instance per worker thread via
 * [PairedDiceBenchmark.soloModelStrategyFactory].
 */
class SoloModelStrategy(
  private val soloModel: MlpModel,
  private val soloPredTable: FloatArray? = null,
) : BotStrategy {
  private val scratch: SoloEvalScratch = SoloEvalScratch(soloModel)
  private var cachedOpenMask: Int = -1
  private var cachedCappedUpper: Int = -1

  init {
    if (soloPredTable != null) {
      require(soloPredTable.size == ExpertTurnEvaluator.SOLO_PRED_TABLE_SIZE) {
        "soloPredTable length (${soloPredTable.size}) != ${ExpertTurnEvaluator.SOLO_PRED_TABLE_SIZE}"
      }
    }
  }

  internal var outcomeTableComputations: Long = 0L
    private set

  override fun decide(state: YahtzeeGameState, random: Random): BotDecision {
    require(state.phase == GamePhase.PLAYING) {
      "Cannot decide outside GamePhase.PLAYING (was ${state.phase})"
    }
    require(state.rollCount in 1..YahtzeeRules.MAX_ROLLS_PER_TURN) {
      "Expected rollCount in 1..${YahtzeeRules.MAX_ROLLS_PER_TURN}, got ${state.rollCount}"
    }
    val player =
      requireNotNull(state.currentPlayer) {
        "No active player at index ${state.currentPlayerIndex}"
      }
    val openMask = YahtzeeDiceMath.openMaskOf(player)
    require(openMask != 0) { "Active player '${player.name}' has no open categories to score" }
    val cappedUpper = YahtzeeDiceMath.cappedUpperOf(player)

    if (cachedOpenMask != openMask || cachedCappedUpper != cappedUpper) {
      cachedOpenMask = -1
      if (soloPredTable != null) {
        ExpertTurnEvaluator.soloOutcomeTable(
          openMask = openMask,
          cappedUpper = cappedUpper,
          soloPredTable = soloPredTable,
          outcomeValues = scratch.turnScratch.outcomeValues,
        )
      } else {
        ExpertTurnEvaluator.soloOutcomeTable(
          openMask = openMask,
          cappedUpper = cappedUpper,
          soloModel = soloModel,
          scratch = scratch,
        )
      }
      cachedOpenMask = openMask
      cachedCappedUpper = cappedUpper
      outcomeTableComputations += 1L
    }

    return ExpertTurnEvaluator.decideFromOutcomeTable(
      dice = state.dice,
      held = state.held,
      rollCount = state.rollCount,
      openMask = openMask,
      outcomeValues = scratch.turnScratch.outcomeValues,
      scratch = scratch.turnScratch,
      random = random,
    )
  }
}

/**
 * [BotStrategy] wrapper around a trained Stage 2 Multiplayer [DeepSetsValueModel] (`W_multi`) +
 * Stage 1 [MlpModel] (`V_solo`) with reusable scratch buffers, optional O(1) precomputed
 * [soloPredTable] lookup, and exact 1-turn outcome-table caching across Rolls 1–3.
 *
 * Falls back cleanly to [soloModel] when invoked on a 1-player game state. Instances are NOT
 * thread-safe; create one instance per worker thread via
 * [PairedDiceBenchmark.multiplayerModelStrategyFactory].
 */
class MultiplayerModelStrategy(
  private val soloModel: MlpModel,
  private val multiModel: DeepSetsValueModel,
  private val soloPredTable: FloatArray? = null,
) : BotStrategy {
  private val scratch: MultiplayerEvalScratch = MultiplayerEvalScratch(soloModel, multiModel)
  private val opponentSnapshots: Array<OpponentSnapshot> =
    Array(YahtzeeRules.MAX_PLAYERS - 1) { OpponentSnapshot(0, 0, 0, 0f) }

  init {
    if (soloPredTable != null) {
      require(soloPredTable.size == ExpertTurnEvaluator.SOLO_PRED_TABLE_SIZE) {
        "soloPredTable length (${soloPredTable.size}) != ${ExpertTurnEvaluator.SOLO_PRED_TABLE_SIZE}"
      }
    }
  }

  private var hasCache: Boolean = false
  private var cachedOppCount: Int = -1
  private var cachedOpenMask: Int = -1
  private var cachedCappedUpper: Int = -1
  private var cachedGrandTotal: Int = -1
  private val cachedOppOpenMasks: IntArray = IntArray(YahtzeeRules.MAX_PLAYERS - 1)
  private val cachedOppCappedUppers: IntArray = IntArray(YahtzeeRules.MAX_PLAYERS - 1)
  private val cachedOppGrandTotals: IntArray = IntArray(YahtzeeRules.MAX_PLAYERS - 1)

  internal var outcomeTableComputations: Long = 0L
    private set

  override fun decide(state: YahtzeeGameState, random: Random): BotDecision {
    require(state.phase == GamePhase.PLAYING) {
      "Cannot decide outside GamePhase.PLAYING (was ${state.phase})"
    }
    require(state.rollCount in 1..YahtzeeRules.MAX_ROLLS_PER_TURN) {
      "Expected rollCount in 1..${YahtzeeRules.MAX_ROLLS_PER_TURN}, got ${state.rollCount}"
    }
    val playerCount = state.players.size
    require(playerCount in YahtzeeRules.MIN_PLAYERS..YahtzeeRules.MAX_PLAYERS) {
      "playerCount must be in ${YahtzeeRules.MIN_PLAYERS}..${YahtzeeRules.MAX_PLAYERS}, got $playerCount"
    }
    val player =
      requireNotNull(state.currentPlayer) {
        "No active player at index ${state.currentPlayerIndex}"
      }
    val openMask = YahtzeeDiceMath.openMaskOf(player)
    require(openMask != 0) { "Active player '${player.name}' has no open categories to score" }
    val cappedUpper = YahtzeeDiceMath.cappedUpperOf(player)
    val oppCount = playerCount - 1

    if (oppCount == 0) {
      val soloCacheHit =
        hasCache &&
          cachedOppCount == 0 &&
          cachedOpenMask == openMask &&
          cachedCappedUpper == cappedUpper
      if (!soloCacheHit) {
        hasCache = false
        if (soloPredTable != null) {
          ExpertTurnEvaluator.soloOutcomeTable(
            openMask = openMask,
            cappedUpper = cappedUpper,
            soloPredTable = soloPredTable,
            outcomeValues = scratch.turnScratch.outcomeValues,
          )
        } else {
          ExpertTurnEvaluator.soloOutcomeTable(
            openMask = openMask,
            cappedUpper = cappedUpper,
            outcomeValues = scratch.turnScratch.outcomeValues,
          ) { nextMask, nextUpper ->
            ExpertTurnEvaluator.predictSoloRemaining(
              soloModel = soloModel,
              openMask = nextMask,
              cappedUpper = nextUpper,
              featureBuf = scratch.soloFeatureBuf,
              scratchA = scratch.soloScratchA,
              scratchB = scratch.soloScratchB,
            )
          }
        }
        hasCache = true
        cachedOppCount = 0
        cachedOpenMask = openMask
        cachedCappedUpper = cappedUpper
        cachedGrandTotal = -1
        outcomeTableComputations += 1L
      }
    } else {
      val grandTotal = player.grandTotal
      var multiCacheHit =
        hasCache &&
          cachedOppCount == oppCount &&
          cachedOpenMask == openMask &&
          cachedCappedUpper == cappedUpper &&
          cachedGrandTotal == grandTotal
      if (multiCacheHit) {
        var oppIdx = 0
        for (p in 0 until playerCount) {
          if (p == state.currentPlayerIndex) continue
          val opp = state.players[p]
          if (
            cachedOppOpenMasks[oppIdx] != YahtzeeDiceMath.openMaskOf(opp) ||
              cachedOppCappedUppers[oppIdx] != YahtzeeDiceMath.cappedUpperOf(opp) ||
              cachedOppGrandTotals[oppIdx] != opp.grandTotal
          ) {
            multiCacheHit = false
            break
          }
          oppIdx += 1
        }
      }

      if (!multiCacheHit) {
        hasCache = false
        var oppIdx = 0
        for (p in 0 until playerCount) {
          if (p == state.currentPlayerIndex) continue
          val opp = state.players[p]
          val oppMask = YahtzeeDiceMath.openMaskOf(opp)
          val oppUpper = YahtzeeDiceMath.cappedUpperOf(opp)
          val oppTotal = opp.grandTotal
          val oppSoloRem =
            if (oppMask == 0) {
              0f
            } else if (soloPredTable != null) {
              soloPredTable[(oppMask shl 6) or oppUpper]
            } else {
              ExpertTurnEvaluator.predictSoloRemaining(
                soloModel = soloModel,
                openMask = oppMask,
                cappedUpper = oppUpper,
                featureBuf = scratch.soloFeatureBuf,
                scratchA = scratch.soloScratchA,
                scratchB = scratch.soloScratchB,
              )
            }
          opponentSnapshots[oppIdx] = OpponentSnapshot(oppMask, oppUpper, oppTotal, oppSoloRem)
          cachedOppOpenMasks[oppIdx] = oppMask
          cachedOppCappedUppers[oppIdx] = oppUpper
          cachedOppGrandTotals[oppIdx] = oppTotal
          oppIdx += 1
        }
        if (soloPredTable != null) {
          ExpertTurnEvaluator.multiplayerOutcomeTable(
            openMask = openMask,
            cappedUpper = cappedUpper,
            grandTotal = grandTotal,
            opponents = opponentSnapshots,
            oppCount = oppCount,
            soloPredTable = soloPredTable,
            multiModel = multiModel,
            scratch = scratch,
          )
        } else {
          ExpertTurnEvaluator.multiplayerOutcomeTable(
            openMask = openMask,
            cappedUpper = cappedUpper,
            grandTotal = grandTotal,
            opponents = opponentSnapshots,
            oppCount = oppCount,
            soloModel = soloModel,
            multiModel = multiModel,
            scratch = scratch,
          )
        }
        hasCache = true
        cachedOppCount = oppCount
        cachedOpenMask = openMask
        cachedCappedUpper = cappedUpper
        cachedGrandTotal = grandTotal
        outcomeTableComputations += 1L
      }
    }

    return ExpertTurnEvaluator.decideFromOutcomeTable(
      dice = state.dice,
      held = state.held,
      rollCount = state.rollCount,
      openMask = openMask,
      outcomeValues = scratch.turnScratch.outcomeValues,
      scratch = scratch.turnScratch,
      random = random,
    )
  }
}

/**
 * Variance-reduced Common Random Numbers (CRN) paired-dice benchmark suite running every turn
 * through `:engine`'s authoritative [YahtzeeRules].
 *
 * Parallelizes cleanly across CPU cores with daemon thread pools, safe cancel/drain error handling,
 * and fixed-order per-deal reduction so results are bit-for-bit identical regardless of
 * `workerCount`.
 */
object PairedDiceBenchmark {
  private const val TURNS_PER_GAME: Int = YahtzeeDiceMath.CATEGORY_COUNT
  private const val ROLLS_PER_TURN: Int = YahtzeeRules.MAX_ROLLS_PER_TURN
  private const val DICE_COUNT: Int = YahtzeeRules.DICE_COUNT
  private const val DICE_PER_SEAT: Int = TURNS_PER_GAME * ROLLS_PER_TURN * DICE_COUNT

  // SplitMix64 mixing constants matching DeterministicRng and ExactSoloDpSolver.
  private const val SPLITMIX_INCREMENT: Long = -0x61c8864680b583ebL
  private const val SPLITMIX_MUL1: Long = -0x40a7b892e31b1a47L
  private const val SPLITMIX_MUL2: Long = -0x6b2fb644ecceee15L

  /** Default worker thread count scaled to available CPU cores. */
  fun defaultWorkerCount(): Int = Runtime.getRuntime().availableProcessors().coerceIn(1, 64)

  /**
   * Returns a per-worker [BotStrategy] factory wrapping [soloModel] with reusable scratch buffers,
   * optional precomputed [soloPredTable], and 1-turn outcome caching.
   */
  fun soloModelStrategyFactory(
    soloModel: MlpModel,
    soloPredTable: FloatArray? = null,
  ): () -> BotStrategy {
    require(soloModel.inputDim == SoloFeatures.DIM && soloModel.outputDim == 1) {
      "soloModel schema must be (${SoloFeatures.DIM} -> 1), got (${soloModel.inputDim} -> ${soloModel.outputDim})"
    }
    if (soloPredTable != null) {
      require(soloPredTable.size == ExpertTurnEvaluator.SOLO_PRED_TABLE_SIZE) {
        "soloPredTable length (${soloPredTable.size}) != ${ExpertTurnEvaluator.SOLO_PRED_TABLE_SIZE}"
      }
    }
    return { SoloModelStrategy(soloModel, soloPredTable) }
  }

  /**
   * Returns a per-worker [BotStrategy] factory wrapping [soloModel] + [multiModel] with reusable
   * scratch buffers, optional precomputed [soloPredTable], and 1-turn outcome caching.
   */
  fun multiplayerModelStrategyFactory(
    soloModel: MlpModel,
    multiModel: DeepSetsValueModel,
    soloPredTable: FloatArray? = null,
  ): () -> BotStrategy {
    require(soloModel.inputDim == SoloFeatures.DIM && soloModel.outputDim == 1) {
      "soloModel schema must be (${SoloFeatures.DIM} -> 1), got (${soloModel.inputDim} -> ${soloModel.outputDim})"
    }
    require(
      multiModel.selfDim == MultiplayerFeatures.SELF_DIM &&
        multiModel.oppDim == MultiplayerFeatures.OPP_DIM &&
        multiModel.globalDim == MultiplayerFeatures.GLOBAL_DIM,
    ) {
      "multiModel schema must be (selfDim=${MultiplayerFeatures.SELF_DIM}, oppDim=${MultiplayerFeatures.OPP_DIM}, globalDim=${MultiplayerFeatures.GLOBAL_DIM}), got (selfDim=${multiModel.selfDim}, oppDim=${multiModel.oppDim}, globalDim=${multiModel.globalDim})"
    }
    if (soloPredTable != null) {
      require(soloPredTable.size == ExpertTurnEvaluator.SOLO_PRED_TABLE_SIZE) {
        "soloPredTable length (${soloPredTable.size}) != ${ExpertTurnEvaluator.SOLO_PRED_TABLE_SIZE}"
      }
    }
    return { MultiplayerModelStrategy(soloModel, multiModel, soloPredTable) }
  }

  /**
   * Evaluates a solo [BotStrategy] against an `Advanced` baseline across [games] paired 13-round
   * dice streams through `:engine`'s [YahtzeeRules].
   *
   * Results are bit-for-bit deterministic regardless of [workerCount].
   */
  fun evaluateSolo(
    strategyFactory: () -> BotStrategy,
    advancedFactory: () -> BotStrategy = { AdvancedBotStrategy.DEFAULT },
    games: Int,
    seed: Long,
    workerCount: Int = defaultWorkerCount(),
  ): SoloBenchmarkMetrics {
    require(games >= 1) { "games must be at least 1, got $games" }
    require(workerCount >= 1) { "workerCount must be at least 1, got $workerCount" }

    val candGrandTotals = IntArray(games)
    val candUpperBonuses = IntArray(games)
    val candChances = IntArray(games)
    val candZeros = IntArray(games)
    val advGrandTotals = IntArray(games)

    val effectiveWorkers = minOf(workerCount, games)
    val soloSetupPlayers = createNeutralSetupPlayers(1)

    runParallelWorkers(effectiveWorkers, "paired-solo-eval") { workerIdx ->
      val sliceStart = (workerIdx.toLong() * games / effectiveWorkers).toInt()
      val sliceEnd = ((workerIdx + 1).toLong() * games / effectiveWorkers).toInt()
      val candStrategy = arrayOf(strategyFactory())
      val advStrategy = arrayOf(advancedFactory())
      val diceStream = IntArray(DICE_PER_SEAT)
      val decisionSeeds = LongArray(TURNS_PER_GAME)
      val scoreBuf = IntArray(1)

      for (g in sliceStart until sliceEnd) {
        if (Thread.currentThread().isInterrupted) {
          throw InterruptedException("Solo benchmark worker interrupted")
        }
        generateDealStreams(
          dealSeed = dealSeed(seed, g),
          playerCount = 1,
          diceStreamOut = diceStream,
          decisionSeedsOut = decisionSeeds,
        )

        val candState =
          playPairedGame(
            setupPlayers = soloSetupPlayers,
            seatStrategies = candStrategy,
            diceStream = diceStream,
            decisionSeeds = decisionSeeds,
            finalScoresOut = scoreBuf,
          )
        val candCard = candState.players[0]
        candGrandTotals[g] = candCard.grandTotal
        candUpperBonuses[g] = if (candCard.upperBonus > 0) 1 else 0
        candChances[g] = candCard.scores.getValue(YahtzeeCategory.CHANCE)
        var zeroCount = 0
        for (score in candCard.scores.values) {
          if (score == 0) zeroCount += 1
        }
        candZeros[g] = zeroCount

        val advState =
          playPairedGame(
            setupPlayers = soloSetupPlayers,
            seatStrategies = advStrategy,
            diceStream = diceStream,
            decisionSeeds = decisionSeeds,
            finalScoresOut = scoreBuf,
          )
        advGrandTotals[g] = advState.players[0].grandTotal
      }
    }

    var candTotalSum = 0L
    var upperBonusSum = 0L
    var chanceSum = 0L
    var zerosSum = 0L
    var advTotalSum = 0L
    for (g in 0 until games) {
      candTotalSum += candGrandTotals[g]
      upperBonusSum += candUpperBonuses[g]
      chanceSum += candChances[g]
      zerosSum += candZeros[g]
      advTotalSum += advGrandTotals[g]
    }

    val gamesD = games.toDouble()
    val avgGrandTotal = candTotalSum.toDouble() / gamesD
    val stdError =
      if (games > 1) {
        var sqDiffSum = 0.0
        for (g in 0 until games) {
          val diff = candGrandTotals[g].toDouble() - avgGrandTotal
          sqDiffSum += diff * diff
        }
        val sampleVariance = sqDiffSum / (games - 1).toDouble()
        sqrt(sampleVariance / gamesD)
      } else {
        0.0
      }

    return SoloBenchmarkMetrics(
      games = games,
      seed = seed,
      avgGrandTotal = avgGrandTotal,
      stdError = stdError,
      upperBonusRate = upperBonusSum.toDouble() / gamesD,
      avgChance = chanceSum.toDouble() / gamesD,
      avgZeros = zerosSum.toDouble() / gamesD,
      advancedAvgGrandTotal = advTotalSum.toDouble() / gamesD,
    )
  }

  /**
   * Evaluates [candidateFactory] against [baselineFactory] across [pairedDeals] variance-reduced
   * CRN deals for any [playerCount] in `2..6` and [candidateSeats] in `1 until playerCount`.
   *
   * - When `candidateSeats * 2 == playerCount` (`2P 1v1`, `4P 2v2`, `6P 3v3`), each deal runs `2`
   *   exact mirrored games swapping candidate and baseline seat assignments on the identical
   *   per-seat dice streams.
   * - Otherwise (`3P 1v2`, `4P 1v3`, `6P 1v5`, etc.), each deal runs a full `playerCount`-game
   *   Latin rotation so every seat position and dice stream is assigned equally across candidate
   *   and baseline roles, guaranteeing zero seat-order or luck bias.
   *
   * Results are bit-for-bit deterministic regardless of [workerCount].
   */
  fun evaluateMatchup(
    label: String,
    playerCount: Int,
    candidateSeats: Int,
    candidateFactory: () -> BotStrategy,
    baselineFactory: () -> BotStrategy,
    pairedDeals: Int,
    seed: Long,
    workerCount: Int = defaultWorkerCount(),
  ): PairedMatchupMetrics {
    require(label.isNotBlank()) { "label must not be blank" }
    require(playerCount in TopHeavyRewards.MIN_PLAYERS..YahtzeeRules.MAX_PLAYERS) {
      "playerCount must be in ${TopHeavyRewards.MIN_PLAYERS}..${YahtzeeRules.MAX_PLAYERS}, got $playerCount"
    }
    require(candidateSeats in 1 until playerCount) {
      "candidateSeats must be in 1 until $playerCount, got $candidateSeats"
    }
    require(pairedDeals >= 1) { "pairedDeals must be at least 1, got $pairedDeals" }
    require(workerCount >= 1) { "workerCount must be at least 1, got $workerCount" }

    val isSymmetricSplit = candidateSeats * 2 == playerCount
    val gamesPerDeal = if (isSymmetricSplit) 2 else playerCount
    val totalGamesLong = pairedDeals.toLong() * gamesPerDeal.toLong()
    require(totalGamesLong <= Int.MAX_VALUE) {
      "totalGames overflows Int: $pairedDeals * $gamesPerDeal = $totalGamesLong"
    }
    val totalGames = totalGamesLong.toInt()
    val candAppearancesPerSeat = if (isSymmetricSplit) 1.0 else candidateSeats.toDouble()
    val baseAppearancesPerSeat =
      if (isSymmetricSplit) 1.0 else (playerCount - candidateSeats).toDouble()

    val dealCandTopHeavy = DoubleArray(pairedDeals)
    val dealBaseTopHeavy = DoubleArray(pairedDeals)
    val dealDeltas = DoubleArray(pairedDeals)
    val dealCandRank = DoubleArray(pairedDeals)
    val dealBaseRank = DoubleArray(pairedDeals)
    val dealCandScore = DoubleArray(pairedDeals)
    val dealBaseScore = DoubleArray(pairedDeals)
    val dealCandWinOrFirst = IntArray(pairedDeals)
    val dealTieFirst = IntArray(pairedDeals)

    val effectiveWorkers = minOf(workerCount, pairedDeals)
    val setupPlayers = createNeutralSetupPlayers(playerCount)
    val playerCountD = playerCount.toDouble()

    runParallelWorkers(effectiveWorkers, "paired-matchup-eval") { workerIdx ->
      val sliceStart = (workerIdx.toLong() * pairedDeals / effectiveWorkers).toInt()
      val sliceEnd = ((workerIdx + 1).toLong() * pairedDeals / effectiveWorkers).toInt()

      val candStrategy = candidateFactory()
      val baseStrategy = baselineFactory()
      val diceStream = IntArray(playerCount * DICE_PER_SEAT)
      val decisionSeeds = LongArray(playerCount * TURNS_PER_GAME)
      val seatStrategies = Array<BotStrategy>(playerCount) { baseStrategy }
      val isCandidateSeat = BooleanArray(playerCount)
      val finalScores = IntArray(playerCount)

      val candTopHeavyBySeat = DoubleArray(playerCount)
      val baseTopHeavyBySeat = DoubleArray(playerCount)
      val candRankBySeat = DoubleArray(playerCount)
      val baseRankBySeat = DoubleArray(playerCount)
      val candScoreBySeat = DoubleArray(playerCount)
      val baseScoreBySeat = DoubleArray(playerCount)

      for (d in sliceStart until sliceEnd) {
        if (Thread.currentThread().isInterrupted) {
          throw InterruptedException("Paired-dice benchmark worker interrupted")
        }
        generateDealStreams(
          dealSeed = dealSeed(seed, d),
          playerCount = playerCount,
          diceStreamOut = diceStream,
          decisionSeedsOut = decisionSeeds,
        )

        candTopHeavyBySeat.fill(0.0)
        baseTopHeavyBySeat.fill(0.0)
        candRankBySeat.fill(0.0)
        baseRankBySeat.fill(0.0)
        candScoreBySeat.fill(0.0)
        baseScoreBySeat.fill(0.0)
        var winOrFirstCount = 0
        var tieFirstCount = 0

        for (gameIdx in 0 until gamesPerDeal) {
          for (s in 0 until playerCount) {
            val isCand =
              if (isSymmetricSplit) {
                if (gameIdx == 0) s < candidateSeats else s >= candidateSeats
              } else {
                ((s - gameIdx + playerCount) % playerCount) < candidateSeats
              }
            isCandidateSeat[s] = isCand
            seatStrategies[s] = if (isCand) candStrategy else baseStrategy
          }

          playPairedGame(
            setupPlayers = setupPlayers,
            seatStrategies = seatStrategies,
            diceStream = diceStream,
            decisionSeeds = decisionSeeds,
            finalScoresOut = finalScores,
          )

          var maxScore = Int.MIN_VALUE
          for (s in 0 until playerCount) {
            if (finalScores[s] > maxScore) maxScore = finalScores[s]
          }

          var candInFirst = false
          var baseInFirst = false
          for (s in 0 until playerCount) {
            val score = finalScores[s]
            var higherCount = 0
            var tieCount = 0
            for (other in 0 until playerCount) {
              if (other == s) continue
              val otherScore = finalScores[other]
              if (otherScore > score) {
                higherCount += 1
              } else if (otherScore == score) {
                tieCount += 1
              }
            }
            val topHeavy =
              TopHeavyRewards.computePlayerTerminalRewardFromCounts(
                  playerCount = playerCount,
                  higherCount = higherCount,
                  tieCount = tieCount,
                )
                .toDouble()
            val rank = (higherCount + 1).toDouble() + tieCount.toDouble() * 0.5
            if (isCandidateSeat[s]) {
              if (score == maxScore) candInFirst = true
              candTopHeavyBySeat[s] += topHeavy
              candRankBySeat[s] += rank
              candScoreBySeat[s] += score.toDouble()
            } else {
              if (score == maxScore) baseInFirst = true
              baseTopHeavyBySeat[s] += topHeavy
              baseRankBySeat[s] += rank
              baseScoreBySeat[s] += score.toDouble()
            }
          }

          if (candInFirst) {
            winOrFirstCount += 1
            if (baseInFirst) {
              tieFirstCount += 1
            }
          }
        }

        var candThSum = 0.0
        var baseThSum = 0.0
        var candRankSum = 0.0
        var baseRankSum = 0.0
        var candScoreSum = 0.0
        var baseScoreSum = 0.0
        for (s in 0 until playerCount) {
          candThSum += candTopHeavyBySeat[s] / candAppearancesPerSeat
          baseThSum += baseTopHeavyBySeat[s] / baseAppearancesPerSeat
          candRankSum += candRankBySeat[s] / candAppearancesPerSeat
          baseRankSum += baseRankBySeat[s] / baseAppearancesPerSeat
          candScoreSum += candScoreBySeat[s] / candAppearancesPerSeat
          baseScoreSum += baseScoreBySeat[s] / baseAppearancesPerSeat
        }

        val candTh = candThSum / playerCountD
        val baseTh = baseThSum / playerCountD
        dealCandTopHeavy[d] = candTh
        dealBaseTopHeavy[d] = baseTh
        dealDeltas[d] = candTh - baseTh
        dealCandRank[d] = candRankSum / playerCountD
        dealBaseRank[d] = baseRankSum / playerCountD
        dealCandScore[d] = candScoreSum / playerCountD
        dealBaseScore[d] = baseScoreSum / playerCountD
        dealCandWinOrFirst[d] = winOrFirstCount
        dealTieFirst[d] = tieFirstCount
      }
    }

    var candThTotal = 0.0
    var baseThTotal = 0.0
    var deltaTotal = 0.0
    var candRankTotal = 0.0
    var baseRankTotal = 0.0
    var candScoreTotal = 0.0
    var baseScoreTotal = 0.0
    var winOrFirstTotal = 0L
    var tieFirstTotal = 0L

    for (d in 0 until pairedDeals) {
      candThTotal += dealCandTopHeavy[d]
      baseThTotal += dealBaseTopHeavy[d]
      deltaTotal += dealDeltas[d]
      candRankTotal += dealCandRank[d]
      baseRankTotal += dealBaseRank[d]
      candScoreTotal += dealCandScore[d]
      baseScoreTotal += dealBaseScore[d]
      winOrFirstTotal += dealCandWinOrFirst[d]
      tieFirstTotal += dealTieFirst[d]
    }

    val dealsD = pairedDeals.toDouble()
    val totalGamesD = totalGames.toDouble()
    val topHeavyDelta = deltaTotal / dealsD
    val topHeavyDeltaStdError =
      if (pairedDeals > 1) {
        var sqDiffSum = 0.0
        for (d in 0 until pairedDeals) {
          val diff = dealDeltas[d] - topHeavyDelta
          sqDiffSum += diff * diff
        }
        val sampleVariance = sqDiffSum / (pairedDeals - 1).toDouble()
        sqrt(sampleVariance / dealsD)
      } else {
        0.0
      }
    val topHeavyZScore =
      if (topHeavyDeltaStdError > 0.0) topHeavyDelta / topHeavyDeltaStdError else 0.0

    return PairedMatchupMetrics(
      label = label,
      playerCount = playerCount,
      candidateSeats = candidateSeats,
      pairedDeals = pairedDeals,
      totalGames = totalGames,
      seed = seed,
      candidateWinOrFirstRate = winOrFirstTotal.toDouble() / totalGamesD,
      tieFirstRate = tieFirstTotal.toDouble() / totalGamesD,
      candidateAvgRank = candRankTotal / dealsD,
      baselineAvgRank = baseRankTotal / dealsD,
      candidateAvgTopHeavy = candThTotal / dealsD,
      baselineAvgTopHeavy = baseThTotal / dealsD,
      topHeavyDelta = topHeavyDelta,
      topHeavyDeltaStdError = topHeavyDeltaStdError,
      topHeavyZScore = topHeavyZScore,
      candidateAvgScore = candScoreTotal / dealsD,
      baselineAvgScore = baseScoreTotal / dealsD,
    )
  }

  /**
   * Runs the full 7-benchmark evaluation suite populating [BenchmarkSuiteSummary] for a trained
   * ([soloModel], [multiModel]) pair.
   *
   * When [soloPredTable] is omitted, precomputes an O(1) lookup table for [soloModel] once up front
   * so all 7 benchmarks execute zero redundant `V_solo` MLP forward passes.
   */
  fun evaluateSuite(
    soloModel: MlpModel,
    multiModel: DeepSetsValueModel,
    soloGames: Int = 5_000,
    pairedDeals2p: Int = 2_500,
    pairedDeals3p: Int = 1_500,
    pairedDeals4p: Int = 1_500,
    pairedDeals6p: Int = 1_000,
    seed: Long = 20260101L,
    workerCount: Int = defaultWorkerCount(),
    soloPredTable: FloatArray? = null,
  ): BenchmarkSuiteSummary {
    require(workerCount >= 1) { "workerCount must be at least 1, got $workerCount" }
    val resolvedSoloPredTable =
      if (soloPredTable != null) {
        require(soloPredTable.size == ExpertTurnEvaluator.SOLO_PRED_TABLE_SIZE) {
          "soloPredTable length (${soloPredTable.size}) != ${ExpertTurnEvaluator.SOLO_PRED_TABLE_SIZE}"
        }
        soloPredTable
      } else {
        precomputeSoloPredTable(soloModel = soloModel, workerCount = workerCount)
      }
    val soloFactory = soloModelStrategyFactory(soloModel, resolvedSoloPredTable)
    val multiFactory = multiplayerModelStrategyFactory(soloModel, multiModel, resolvedSoloPredTable)
    val advancedFactory: () -> BotStrategy = { AdvancedBotStrategy.DEFAULT }

    return BenchmarkSuiteSummary(
      soloStats =
        evaluateSolo(
          strategyFactory = soloFactory,
          advancedFactory = advancedFactory,
          games = soloGames,
          seed = deriveSuiteSeed(seed, 1L),
          workerCount = workerCount,
        ),
      twoPlayerVsAdvanced =
        evaluateMatchup(
          label = "2P Expert vs Advanced (1v1)",
          playerCount = 2,
          candidateSeats = 1,
          candidateFactory = multiFactory,
          baselineFactory = advancedFactory,
          pairedDeals = pairedDeals2p,
          seed = deriveSuiteSeed(seed, 2L),
          workerCount = workerCount,
        ),
      twoPlayerMultiVsSolo =
        evaluateMatchup(
          label = "2P Multi vs Solo (1v1)",
          playerCount = 2,
          candidateSeats = 1,
          candidateFactory = multiFactory,
          baselineFactory = soloFactory,
          pairedDeals = pairedDeals2p,
          seed = deriveSuiteSeed(seed, 3L),
          workerCount = workerCount,
        ),
      threePlayerMultiVsSolo =
        evaluateMatchup(
          label = "3P Multi vs Solo (1v2)",
          playerCount = 3,
          candidateSeats = 1,
          candidateFactory = multiFactory,
          baselineFactory = soloFactory,
          pairedDeals = pairedDeals3p,
          seed = deriveSuiteSeed(seed, 4L),
          workerCount = workerCount,
        ),
      fourPlayer2v2VsAdvanced =
        evaluateMatchup(
          label = "4P Expert vs Advanced (2v2)",
          playerCount = 4,
          candidateSeats = 2,
          candidateFactory = multiFactory,
          baselineFactory = advancedFactory,
          pairedDeals = pairedDeals4p,
          seed = deriveSuiteSeed(seed, 5L),
          workerCount = workerCount,
        ),
      fourPlayerMultiVsSolo =
        evaluateMatchup(
          label = "4P Multi vs Solo (1v3)",
          playerCount = 4,
          candidateSeats = 1,
          candidateFactory = multiFactory,
          baselineFactory = soloFactory,
          pairedDeals = pairedDeals4p,
          seed = deriveSuiteSeed(seed, 6L),
          workerCount = workerCount,
        ),
      sixPlayerMultiVsSolo =
        evaluateMatchup(
          label = "6P Multi vs Solo (1v5)",
          playerCount = 6,
          candidateSeats = 1,
          candidateFactory = multiFactory,
          baselineFactory = soloFactory,
          pairedDeals = pairedDeals6p,
          seed = deriveSuiteSeed(seed, 7L),
          workerCount = workerCount,
        ),
    )
  }

  internal fun dealSeed(baseSeed: Long, dealIndex: Int): Long =
    mix64(baseSeed + (dealIndex.toLong() + 1L) * SPLITMIX_INCREMENT)

  private fun deriveSuiteSeed(baseSeed: Long, salt: Long): Long =
    mix64(baseSeed xor mix64(salt * SPLITMIX_INCREMENT))

  private fun mix64(value: Long): Long {
    var z = value
    z = (z xor (z ushr 30)) * SPLITMIX_MUL1
    z = (z xor (z ushr 27)) * SPLITMIX_MUL2
    return z xor (z ushr 31)
  }

  private fun createNeutralSetupPlayers(playerCount: Int): List<SetupPlayer> =
    List(playerCount) { seat ->
      SetupPlayer(name = "Seat ${seat + 1}", type = PlayerType.Bot(BotIntelligence.EXPERT))
    }

  private fun generateDealStreams(
    dealSeed: Long,
    playerCount: Int,
    diceStreamOut: IntArray,
    decisionSeedsOut: LongArray,
  ) {
    val dealRng = DeterministicRng(dealSeed)
    val diceTotal = playerCount * DICE_PER_SEAT
    for (i in 0 until diceTotal) {
      diceStreamOut[i] = dealRng.nextInt(YahtzeeDiceMath.FACE_COUNT) + 1
    }
    val decisionTotal = playerCount * TURNS_PER_GAME
    for (i in 0 until decisionTotal) {
      decisionSeedsOut[i] = dealRng.nextLong()
    }
  }

  private fun playPairedGame(
    setupPlayers: List<SetupPlayer>,
    seatStrategies: Array<BotStrategy>,
    diceStream: IntArray,
    decisionSeeds: LongArray,
    finalScoresOut: IntArray,
  ): YahtzeeGameState {
    val playerCount = setupPlayers.size
    var state = YahtzeeRules.startNewGame(setupPlayers)
    val turnsCompleted = IntArray(playerCount)

    while (state.phase == GamePhase.PLAYING) {
      val seat = state.currentPlayerIndex
      val turn = turnsCompleted[seat]
      check(turn in 0 until TURNS_PER_GAME) {
        "Seat $seat exceeded $TURNS_PER_GAME turns (turn=$turn)"
      }
      val turnRng =
        DeterministicKotlinRandom(DeterministicRng(decisionSeeds[seat * TURNS_PER_GAME + turn]))
      val strategy = seatStrategies[seat]

      state = rollFromStream(state, diceStream, seat, turn)
      check(state.rollCount == 1) {
        "Expected rollCount == 1 after initial roll, got ${state.rollCount}"
      }

      var turnComplete = false
      while (!turnComplete) {
        when (val decision = strategy.decide(state, turnRng)) {
          is BotDecision.HoldAndRoll -> {
            val prevRollCount = state.rollCount
            check(prevRollCount < ROLLS_PER_TURN) {
              "Strategy returned HoldAndRoll on rollCount=$prevRollCount"
            }
            val heldState = YahtzeeRules.setHeld(state, decision.targetHeld)
            check(heldState.held == decision.targetHeld) {
              "YahtzeeRules.setHeld rejected hold mask ${decision.targetHeld}"
            }
            val rerolled = rollFromStream(heldState, diceStream, seat, turn)
            check(rerolled.rollCount == prevRollCount + 1) {
              "Expected rollCount == ${prevRollCount + 1}, got ${rerolled.rollCount}"
            }
            state = rerolled
          }
          is BotDecision.Score -> {
            val scored = YahtzeeRules.scoreCategory(state, decision.category)
            check(scored !== state) {
              "YahtzeeRules.scoreCategory rejected category ${decision.category} for seat $seat"
            }
            turnsCompleted[seat] = turn + 1
            state = scored
            turnComplete = true
          }
        }
      }
    }

    check(state.phase == GamePhase.GAME_OVER) {
      "Expected GamePhase.GAME_OVER, got ${state.phase}"
    }
    for (s in 0 until playerCount) {
      val card = state.players[s]
      check(card.isComplete) { "Seat $s scorecard incomplete at GAME_OVER" }
      finalScoresOut[s] = card.grandTotal
    }
    return state
  }

  private fun rollFromStream(
    state: YahtzeeGameState,
    diceStream: IntArray,
    seat: Int,
    turn: Int,
  ): YahtzeeGameState {
    val rollIdx = state.rollCount
    check(rollIdx in 0 until ROLLS_PER_TURN) { "Invalid rollIdx=$rollIdx for rollFromStream" }
    val base = ((seat * TURNS_PER_GAME + turn) * ROLLS_PER_TURN + rollIdx) * DICE_COUNT
    val held = state.held
    var slot = 0
    return YahtzeeRules.roll(state) {
      if (rollIdx == 0) {
        diceStream[base + slot++]
      } else {
        while (held[slot]) {
          slot += 1
        }
        diceStream[base + slot++]
      }
    }
  }

  private fun runParallelWorkers(
    effectiveWorkers: Int,
    threadPrefix: String,
    task: (workerIdx: Int) -> Unit,
  ) {
    if (effectiveWorkers <= 1) {
      task(0)
      return
    }

    val executor = newDaemonWorkerPool(effectiveWorkers, threadPrefix)
    val futures = ArrayList<Future<*>>(effectiveWorkers)
    try {
      for (w in 0 until effectiveWorkers) {
        val workerIdx = w
        futures.add(executor.submit { task(workerIdx) })
      }
      for (i in futures.indices) {
        awaitFuture(futures[i])
      }
    } catch (t: Throwable) {
      cancelAndDrain(futures)
      throw t
    } finally {
      shutdownAndAwaitTermination(executor)
    }
  }

  private fun newDaemonWorkerPool(workerCount: Int, threadPrefix: String): ExecutorService =
    Executors.newFixedThreadPool(
      workerCount,
      object : ThreadFactory {
        private val nextId = AtomicInteger(1)

        override fun newThread(r: Runnable): Thread =
          Thread(r, "$threadPrefix-${nextId.getAndIncrement()}").apply { isDaemon = true }
      },
    )

  private fun awaitFuture(future: Future<*>) {
    try {
      future.get()
    } catch (e: InterruptedException) {
      Thread.currentThread().interrupt()
      throw e
    } catch (e: ExecutionException) {
      val cause = e.cause
      when (cause) {
        is RuntimeException -> throw cause
        is Error -> throw cause
        else -> throw RuntimeException(cause ?: e)
      }
    }
  }

  private fun cancelAndDrain(futures: List<Future<*>>) {
    for (i in futures.indices) {
      futures[i].cancel(true)
    }
    var wasInterrupted = false
    for (i in futures.indices) {
      val future = futures[i]
      while (true) {
        try {
          future.get()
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

private class DeterministicKotlinRandom(private val rng: DeterministicRng) : Random() {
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

  override fun nextBoolean(): Boolean = (rng.nextLong() and 1L) != 0L
}
