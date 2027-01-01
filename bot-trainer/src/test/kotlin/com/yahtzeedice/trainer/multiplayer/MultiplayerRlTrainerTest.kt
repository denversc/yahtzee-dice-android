package com.yahtzeedice.trainer.multiplayer

import com.yahtzeedice.app.bot.BotDecision
import com.yahtzeedice.app.bot.BotTemperament
import com.yahtzeedice.app.bot.expert.Activation
import com.yahtzeedice.app.bot.expert.DeepSetsScratch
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
import com.yahtzeedice.app.bot.expert.TopHeavyRewards
import com.yahtzeedice.app.bot.expert.YahtzeeDiceMath
import com.yahtzeedice.app.engine.BotIntelligence
import com.yahtzeedice.app.engine.GamePhase
import com.yahtzeedice.app.engine.PlayerType
import com.yahtzeedice.app.engine.SetupPlayer
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeRules
import com.yahtzeedice.trainer.nn.DeterministicRng
import com.yahtzeedice.trainer.nn.TrainableDeepSets
import com.yahtzeedice.trainer.nn.TrainableMlp
import com.yahtzeedice.trainer.solo.precomputeSoloPredTable
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.doubles.shouldBeBetween
import io.kotest.matchers.doubles.shouldBeGreaterThan
import io.kotest.matchers.doubles.shouldBeLessThan
import io.kotest.matchers.floats.plusOrMinus
import io.kotest.matchers.ints.shouldBeInRange
import io.kotest.matchers.longs.shouldBeGreaterThanOrEqual
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import java.util.ArrayDeque
import java.util.concurrent.Executors
import org.junit.Test

class MultiplayerRlTrainerTest {
  private fun createTestSoloModel(seed: Long = 1001L): MlpModel =
    TrainableMlp.init(
        layerDims = intArrayOf(SoloFeatures.DIM, 16, 1),
        hiddenActivation = Activation.SILU,
        outputActivation = Activation.LINEAR,
        rng = DeterministicRng(seed),
      )
      .toMlpModel()

  private fun createTestMultiModel(
    seed: Long = 2002L,
    embDim: Int = 8,
    headHidden: IntArray = intArrayOf(16),
  ): DeepSetsValueModel =
    TrainableDeepSets.init(
        selfDim = MultiplayerFeatures.SELF_DIM,
        oppDim = MultiplayerFeatures.OPP_DIM,
        globalDim = MultiplayerFeatures.GLOBAL_DIM,
        oppEncoderHiddenDims = intArrayOf(embDim),
        embDim = embDim,
        valueHeadHiddenDims = headHidden,
        hiddenActivation = Activation.SILU,
        oppOutputActivation = Activation.SILU,
        outputActivation = Activation.SIGMOID,
        rng = DeterministicRng(seed),
      )
      .toDeepSetsValueModel()

  /**
   * Replays every roll, hold, and score emitted by [MultiplayerGameSimulator] directly through
   * `:engine`'s [YahtzeeRules] and asserts 100% lockstep agreement on dice, holds, category scores,
   * upper bonuses, grand totals, and terminal rewards.
   */
  private fun verifyGameEngineParity(
    gameSeed: Long,
    policies: List<SeatPolicy>,
    featureSoloModel: MlpModel,
  ) {
    val setupPlayers = policies.mapIndexed { idx, pol ->
      val intel =
        when (pol) {
          is SeatPolicy.HeuristicBot -> pol.intelligence
          is SeatPolicy.LearnerMultiplayer,
          is SeatPolicy.SoloExpectedScore -> BotIntelligence.EXPERT
        }
      SetupPlayer(name = "Seat $idx", type = PlayerType.Bot(intel), colorIndex = idx)
    }
    var engineState = YahtzeeRules.startNewGame(setupPlayers)
    var turnsRecorded = 0

    val listener =
      object : TurnStepListener {
        override fun onRoll(
          seatIndex: Int,
          round: Int,
          rollCount: Int,
          dice: IntArray,
          held: BooleanArray,
        ) {
          engineState.phase shouldBe GamePhase.PLAYING
          engineState.currentPlayerIndex shouldBe seatIndex
          engineState.rollCount shouldBe rollCount - 1

          val rolledFaces = ArrayDeque<Int>()
          for (i in 0 until YahtzeeRules.DICE_COUNT) {
            if (rollCount == 1 || !held[i]) {
              rolledFaces.addLast(dice[i])
            }
          }
          engineState = YahtzeeRules.roll(engineState) { rolledFaces.removeFirst() }
          rolledFaces.isEmpty().shouldBeTrue()
          engineState.rollCount shouldBe rollCount
          engineState.dice shouldBe dice.toList()
          engineState.held shouldBe held.toList()
        }

        override fun onDecision(
          seatIndex: Int,
          round: Int,
          rollCount: Int,
          decision: BotDecision,
        ) {
          engineState.currentPlayerIndex shouldBe seatIndex
          engineState.rollCount shouldBe rollCount
          when (decision) {
            is BotDecision.HoldAndRoll -> {
              engineState = YahtzeeRules.setHeld(engineState, decision.targetHeld)
              engineState.held shouldBe decision.targetHeld
            }
            is BotDecision.Score -> {
              val player = engineState.currentPlayer.shouldNotBeNull()
              player.isOpen(decision.category).shouldBeTrue()
              val expectedPts = YahtzeeRules.standardScore(engineState.dice, decision.category)
              engineState = YahtzeeRules.scoreCategory(engineState, decision.category)
              engineState.players[seatIndex].scores[decision.category] shouldBe expectedPts
            }
          }
        }

        override fun onScored(
          seatIndex: Int,
          round: Int,
          category: YahtzeeCategory,
          points: Int,
          grandTotal: Int,
        ) {
          val player = engineState.players[seatIndex]
          player.scores[category] shouldBe points
          player.grandTotal shouldBe grandTotal
          turnsRecorded += 1
        }
      }

    val result =
      MultiplayerGameSimulator.simulateGameInternal(
        gameSeed = gameSeed,
        policies = policies,
        trackedSeats = BooleanArray(policies.size) { true },
        featureSoloModel = featureSoloModel,
        recordScorecards = true,
        listener = listener,
      )

    turnsRecorded shouldBe policies.size * YahtzeeDiceMath.CATEGORY_COUNT
    engineState.phase shouldBe GamePhase.GAME_OVER
    val recorded = result.perCategoryScores.shouldNotBeNull()
    val expectedFinalScores = IntArray(policies.size) { p -> engineState.players[p].grandTotal }

    for (p in policies.indices) {
      val scorecard = engineState.players[p]
      scorecard.isComplete.shouldBeTrue()
      result.finalScores[p] shouldBe scorecard.grandTotal
      for (cat in YahtzeeCategory.entries) {
        recorded[p][cat.ordinal] shouldBe scorecard.scores.getValue(cat)
      }
    }

    val expectedRewards = TopHeavyRewards.computeTerminalRewards(expectedFinalScores)
    result.terminalRewards.contentEquals(expectedRewards).shouldBeTrue()
  }

  @Test
  fun simulatorMatchesEngineExactOn2p4pAnd6pGamesAcrossAllPolicies() {
    val soloModel = createTestSoloModel()
    val multiModel = createTestMultiModel()

    // 2P: LearnerMultiplayer (with exploration) vs HeuristicBot (Advanced)
    val policies2p =
      listOf(
        SeatPolicy.LearnerMultiplayer(
          multiModel = multiModel,
          soloModel = soloModel,
          explorationNoise = 0.02f,
          epsilonRandomAction = 0.08f,
        ),
        MixedOpponentPool.advancedPolicy(BotTemperament.AGGRESSIVE),
      )
    for (seedOffset in 0 until 5) {
      verifyGameEngineParity(10_000L + seedOffset, policies2p, soloModel)
    }

    // 4P: LearnerMultiplayer, SoloExpectedScore (clean), SoloExpectedScore (noisy), Intermediate
    val policies4p =
      listOf(
        SeatPolicy.LearnerMultiplayer(
          multiModel = multiModel,
          soloModel = soloModel,
          explorationNoise = 0.01f,
          epsilonRandomAction = 0.05f,
        ),
        SeatPolicy.SoloExpectedScore(soloModel = soloModel, noiseStdPoints = 0f),
        SeatPolicy.SoloExpectedScore(soloModel = soloModel, noiseStdPoints = 8f),
        MixedOpponentPool.intermediatePolicy(BotTemperament.BONUS_MINDED),
      )
    for (seedOffset in 0 until 4) {
      verifyGameEngineParity(20_000L + seedOffset, policies4p, soloModel)
    }

    // 6P: Full heterogeneous table spanning all SeatPolicy types and all HeuristicBot tiers
    val policies6p =
      listOf(
        SeatPolicy.LearnerMultiplayer(multiModel = multiModel, soloModel = soloModel),
        SeatPolicy.SoloExpectedScore(soloModel = soloModel, noiseStdPoints = 15f),
        MixedOpponentPool.advancedPolicy(BotTemperament.CONSERVATIVE),
        MixedOpponentPool.intermediatePolicy(BotTemperament.BALANCED),
        MixedOpponentPool.BEGINNER_POLICY,
        MixedOpponentPool.MONKEY_POLICY,
      )
    for (seedOffset in 0 until 3) {
      verifyGameEngineParity(30_000L + seedOffset, policies6p, soloModel)
    }
  }

  @Test
  fun computeTdLambdaTargetsMatchesAnalyticalFormulaForZeroOneAndPointSeven() {
    val v = floatArrayOf(0.20f, 0.60f, 0.80f)
    val terminal = 1.0f

    // lambda = 0.0f -> pure 1-step TD(0): [v[1], v[2], terminal]
    val td0 = computeTdLambdaTargets(v, terminal, lambda = 0.0f)
    td0.size shouldBe 3
    td0[0] shouldBe (0.60f plusOrMinus 1e-6f)
    td0[1] shouldBe (0.80f plusOrMinus 1e-6f)
    td0[2] shouldBe (1.00f plusOrMinus 1e-6f)

    // lambda = 1.0f -> pure Monte Carlo: [terminal, terminal, terminal]
    val mc = computeTdLambdaTargets(v, terminal, lambda = 1.0f)
    mc.size shouldBe 3
    mc[0] shouldBe (1.00f plusOrMinus 1e-6f)
    mc[1] shouldBe (1.00f plusOrMinus 1e-6f)
    mc[2] shouldBe (1.00f plusOrMinus 1e-6f)

    // lambda = 0.7f:
    // G_2 = 1.0
    // G_1 = 0.3 * 0.80 + 0.7 * 1.0 = 0.94
    // G_0 = 0.3 * 0.60 + 0.7 * 0.94 = 0.18 + 0.658 = 0.838
    val td07 = computeTdLambdaTargets(v, terminal, lambda = 0.7f)
    td07.size shouldBe 3
    td07[0] shouldBe (0.838f plusOrMinus 1e-6f)
    td07[1] shouldBe (0.940f plusOrMinus 1e-6f)
    td07[2] shouldBe (1.000f plusOrMinus 1e-6f)

    // Clamping to [0, 1] when bootstrapped values lie outside [0, 1]
    val clamped = computeTdLambdaTargets(floatArrayOf(0.5f, -0.4f, 1.5f), 0.5f, lambda = 0.0f)
    clamped[0] shouldBe 0.0f
    clamped[1] shouldBe 1.0f
    clamped[2] shouldBe 0.5f

    // Edge cases: empty and single-element trajectories
    computeTdLambdaTargets(FloatArray(0), 0.5f, 0.7f).size shouldBe 0
    val single = computeTdLambdaTargets(floatArrayOf(0.25f), 0.42f, 0.7f)
    single.size shouldBe 1
    single[0] shouldBe (0.42f plusOrMinus 1e-6f)

    // Invalid parameters rejected
    shouldThrow<IllegalArgumentException> { computeTdLambdaTargets(v, terminal, lambda = -0.1f) }
    shouldThrow<IllegalArgumentException> { computeTdLambdaTargets(v, terminal, lambda = 1.1f) }
    shouldThrow<IllegalArgumentException> { computeTdLambdaTargets(v, 1.2f, lambda = 0.5f) }
    shouldThrow<IllegalArgumentException> {
      computeTdLambdaTargets(floatArrayOf(Float.NaN), 0.5f, lambda = 0.5f)
    }
  }

  @Test
  fun afterstateTrajectoryEmitsFirstMoverRound13AndSkipsCompletedTerminalRound13() {
    val soloModel = createTestSoloModel()
    val multiModel = createTestMultiModel()

    for (playerCount in listOf(2, 4, 6)) {
      val policies =
        List(playerCount) { seat ->
          if (seat % 2 == 0) {
            SeatPolicy.LearnerMultiplayer(multiModel, soloModel)
          } else {
            SeatPolicy.SoloExpectedScore(soloModel)
          }
        }
      val result =
        MultiplayerGameSimulator.simulateGame(
          gameSeed = 55_000L + playerCount,
          policies = policies,
          trackedSeats = BooleanArray(playerCount) { true },
          featureSoloModel = soloModel,
        )

      result.trajectories shouldHaveSize playerCount
      for (seat in 0 until playerCount) {
        val traj = result.trajectories[seat]
        traj.seatIndex shouldBe seat
        traj.finalScore shouldBe result.finalScores[seat]
        traj.terminalReward shouldBe result.terminalRewards[seat]

        if (seat == playerCount - 1) {
          // Last mover's Round 13 has myNextTurnsLeft == 0 && allOpponentsComplete == true ->
          // MUST NOT emit a training sample.
          traj.afterstates shouldHaveSize 12
          for (t in 0 until 12) {
            val state = traj.afterstates[t]
            state.turnIndex shouldBe t
            state.myNextTurnsLeft shouldBe (12 - t)
            state.oppCount shouldBe (playerCount - 1)
            // Never emits a state where both self and all opponents are complete.
            val allOppCompleteFlag = state.globalFeatures[4]
            (state.myNextTurnsLeft == 0 && allOppCompleteFlag == 1f).shouldBeFalse()
          }
        } else {
          // First and middle movers finish Round 13 while later seats still have 1 turn left ->
          // MUST emit all 13 afterstates including turnIndex == 12 (myNextTurnsLeft == 0).
          traj.afterstates shouldHaveSize 13
          for (t in 0 until 13) {
            val state = traj.afterstates[t]
            state.turnIndex shouldBe t
            state.myNextTurnsLeft shouldBe (12 - t)
            state.oppCount shouldBe (playerCount - 1)
          }
          val round13Afterstate = traj.afterstates[12]
          round13Afterstate.myNextTurnsLeft shouldBe 0
          // All 13 category open bits in selfFeatures[0..12] must be 0.
          for (c in 0 until YahtzeeDiceMath.CATEGORY_COUNT) {
            round13Afterstate.selfFeatures[c] shouldBe 0f
          }
          // Self soloExpectedRemaining (index 26) and remStd (index 28) must be 0f when finished.
          round13Afterstate.selfFeatures[26] shouldBe 0f
          round13Afterstate.selfFeatures[28] shouldBe 0f
          // Global myNextTurnsLeft/13 (index 3) is 0f, allOpponentsComplete (index 4) is 0f.
          round13Afterstate.globalFeatures[3] shouldBe 0f
          round13Afterstate.globalFeatures[4] shouldBe 0f
          // Exactly (playerCount - 1 - seat) opponents still have turns left (oppFeatures[k][25]).
          val remainingOppCount = round13Afterstate.oppFeatures.count { opp -> opp[25] == 1f }
          remainingOppCount shouldBe (playerCount - 1 - seat)
        }
      }
    }
  }

  @Test
  fun roll13WhenAllOpponentsCompleteUsesExactTopHeavyWithoutExplorationNoise() {
    val soloModel = createTestSoloModel()
    val multiModel = createTestMultiModel()

    // Seat 1 is the last mover (allOpponentsComplete == true on Round 12).
    // Even with extreme explorationNoise=50f and epsilonRandomAction=1.0f, Seat 1's Round 12
    // decisions must match exact TopHeavyRewards evaluation (zero noise, zero random actions).
    val extremeExplorePolicy =
      SeatPolicy.LearnerMultiplayer(
        multiModel = multiModel,
        soloModel = soloModel,
        explorationNoise = 50.0f,
        epsilonRandomAction = 1.0f,
      )
    val policies = listOf(SeatPolicy.SoloExpectedScore(soloModel), extremeExplorePolicy)

    var verifiedTerminalTurns = 0
    for (gameIdx in 0 until 15) {
      val seed = 77_000L + gameIdx
      val seat0Scores = IntArray(13)
      var seat0Total = 0
      var seat1OpenMask = YahtzeeDiceMath.ALL_OPEN_MASK
      var seat1CappedUpper = 0
      var seat1Total = 0
      val turnScratch = ExpertTurnScratch()
      val exactOutcomeValues =
        FloatArray(YahtzeeDiceMath.CATEGORY_COUNT * YahtzeeDiceMath.MAX_SCORE_SLOTS)

      val listener =
        object : TurnStepListener {
          override fun onRoll(
            seatIndex: Int,
            round: Int,
            rollCount: Int,
            dice: IntArray,
            held: BooleanArray,
          ) = Unit

          override fun onDecision(
            seatIndex: Int,
            round: Int,
            rollCount: Int,
            decision: BotDecision,
          ) {
            if (seatIndex == 1 && round == 12) {
              // Build exact terminal outcome table (TopHeavyRewards only).
              val oppSnap = arrayOf(OpponentSnapshot(0, 0, seat0Total, 0f))
              ExpertTurnEvaluator.multiplayerOutcomeTable(
                openMask = seat1OpenMask,
                cappedUpper = seat1CappedUpper,
                grandTotal = seat1Total,
                opponents = oppSnap,
                oppCount = 1,
                outcomeValues = exactOutcomeValues,
                soloAfterstateValue = { _, _ -> error("Should not query soloModel on terminal") },
                multiAfterstateUtility = { _, _, _, _ ->
                  error("Should not query multiModel on terminal")
                },
              )
              if (decision is BotDecision.Score) {
                val catOrd = decision.category.ordinal
                (seat1OpenMask and (1 shl catOrd)) shouldBe (1 shl catOrd)
                verifiedTerminalTurns += 1
              } else if (decision is BotDecision.HoldAndRoll) {
                // Verify hold was NOT chosen blindly if stopping already achieves 1.0f reward.
                val _unused = turnScratch
              }
            }
          }

          override fun onScored(
            seatIndex: Int,
            round: Int,
            category: YahtzeeCategory,
            points: Int,
            grandTotal: Int,
          ) {
            if (seatIndex == 0) {
              seat0Scores[category.ordinal] = points
              seat0Total = grandTotal
            } else {
              seat1CappedUpper =
                YahtzeeDiceMath.nextUpper(seat1CappedUpper, category.ordinal, points)
              seat1OpenMask = seat1OpenMask xor (1 shl category.ordinal)
              seat1Total = grandTotal
            }
          }
        }

      // Compare Seat 1's Round 12 outcome directly against a clean exact-terminal policy on the
      // exact same Round 12 state by verifying that on a guaranteed-win Roll 1 (if stopVal == 1.0),
      // extremeExplorePolicy NEVER takes a random hold/action.
      var round12Dice = IntArray(5)
      var round12Held = BooleanArray(5)
      val exactChecker =
        object : TurnStepListener {
          override fun onRoll(
            seatIndex: Int,
            round: Int,
            rollCount: Int,
            dice: IntArray,
            held: BooleanArray,
          ) {
            listener.onRoll(seatIndex, round, rollCount, dice, held)
            if (seatIndex == 1 && round == 12) {
              round12Dice = dice.copyOf()
              round12Held = held.copyOf()
            }
          }

          override fun onDecision(
            seatIndex: Int,
            round: Int,
            rollCount: Int,
            decision: BotDecision,
          ) {
            listener.onDecision(seatIndex, round, rollCount, decision)
            if (seatIndex == 1 && round == 12) {
              // Exact optimal Bellman value for the decision taken must equal the optimal value!
              val diceIdx = YahtzeeDiceMath.diceToIndex(round12Dice.toList())
              ExpertTurnEvaluator.computeRoll3Values(seat1OpenMask, exactOutcomeValues, turnScratch)
              val stopVal = turnScratch.roll3Val[diceIdx]
              val optimalDecision =
                ExpertTurnEvaluator.decideFromOutcomeTable(
                  dice = round12Dice.toList(),
                  held = round12Held.toList(),
                  rollCount = rollCount,
                  openMask = seat1OpenMask,
                  outcomeValues = exactOutcomeValues,
                  scratch = turnScratch,
                  random = DeterministicKotlinRandom(DeterministicRng(999L)),
                )
              when {
                decision is BotDecision.Score && optimalDecision is BotDecision.Score -> {
                  decision.category shouldBe optimalDecision.category
                }
                decision is BotDecision.Score && optimalDecision is BotDecision.HoldAndRoll -> {
                  error(
                    "Terminal Round 12 chose Score(${decision.category}) instead of optimal HoldAndRoll (stopVal=$stopVal)",
                  )
                }
                decision is BotDecision.HoldAndRoll && optimalDecision is BotDecision.Score -> {
                  error(
                    "Terminal Round 12 chose HoldAndRoll instead of optimal Score(${optimalDecision.category})",
                  )
                }
                decision is BotDecision.HoldAndRoll &&
                  optimalDecision is BotDecision.HoldAndRoll -> {
                  // Both chose to roll; verify chosen hold achieves the exact optimal hold EV!
                  val chosenHeldFaces =
                    round12Dice.indices
                      .filter { decision.targetHeld[it] }
                      .map { round12Dice[it] }
                      .sorted()
                  val chosenHoldIdx =
                    YahtzeeDiceMath.holdMultisets.indexOfFirst {
                      it.size == chosenHeldFaces.size &&
                        it.indices.all { j -> it[j] == chosenHeldFaces[j] }
                    }
                  val evTable = if (rollCount == 1) turnScratch.holdEv1 else turnScratch.holdEv2
                  val bestHoldEv =
                    YahtzeeDiceMath.nonFullHoldsForDice(diceIdx).maxOf { evTable[it] }
                  evTable[chosenHoldIdx] shouldBe (bestHoldEv plusOrMinus 1e-5f)
                }
              }
            }
          }

          override fun onScored(
            seatIndex: Int,
            round: Int,
            category: YahtzeeCategory,
            points: Int,
            grandTotal: Int,
          ) {
            listener.onScored(seatIndex, round, category, points, grandTotal)
          }
        }

      MultiplayerGameSimulator.simulateGameInternal(
        gameSeed = seed,
        policies = policies,
        featureSoloModel = soloModel,
        listener = exactChecker,
      )
    }
    verifiedTerminalTurns shouldBe 15
  }

  @Test
  fun mixedOpponentPoolSamplingMatchesTargetWeightsInWarmStartAndSelfPlay() {
    val soloModel = createTestSoloModel()
    val currentModel = createTestMultiModel(seed = 3001L)
    val league =
      mutableListOf(
        createTestMultiModel(seed = 3002L),
        createTestMultiModel(seed = 3003L),
        createTestMultiModel(seed = 3004L),
      )

    // 1. Player count distribution: 35% 2P, 20% 3P, 25% 4P, 10% 5P, 10% 6P
    val nSamples = 20_000
    val rng = DeterministicRng(42L)
    val countsByN = IntArray(7)
    for (i in 0 until nSamples) {
      countsByN[MixedOpponentPool.samplePlayerCount(rng)] += 1
    }
    (countsByN[2].toDouble() / nSamples) shouldBe (0.35 plusOrMinus 0.02)
    (countsByN[3].toDouble() / nSamples) shouldBe (0.20 plusOrMinus 0.02)
    (countsByN[4].toDouble() / nSamples) shouldBe (0.25 plusOrMinus 0.02)
    (countsByN[5].toDouble() / nSamples) shouldBe (0.10 plusOrMinus 0.015)
    (countsByN[6].toDouble() / nSamples) shouldBe (0.10 plusOrMinus 0.015)

    // 2. Stage 2a warm-start pool (no currentModel, no league) -> 60% clean V_solo, 40% varied
    val warmPool = MixedOpponentPool(soloModel = soloModel)
    var cleanSolo = 0
    var noisySolo = 0
    var adv = 0
    var inter = 0
    var beg = 0
    var monk = 0
    val seenNoisyStds = HashSet<Float>()
    for (i in 0 until nSamples) {
      when (val pol = warmPool.sampleOpponent(rng)) {
        is SeatPolicy.SoloExpectedScore -> {
          if (pol.noiseStdPoints == 0f) {
            cleanSolo += 1
          } else {
            noisySolo += 1
            seenNoisyStds.add(pol.noiseStdPoints)
          }
        }
        is SeatPolicy.HeuristicBot -> {
          when (pol.intelligence) {
            BotIntelligence.ADVANCED -> adv += 1
            BotIntelligence.INTERMEDIATE -> inter += 1
            BotIntelligence.BEGINNER -> beg += 1
            BotIntelligence.MONKEY -> monk += 1
            BotIntelligence.EXPERT -> error("Unexpected EXPERT heuristic")
          }
        }
        is SeatPolicy.LearnerMultiplayer ->
          error("Warm-start pool must not emit LearnerMultiplayer")
      }
    }
    (cleanSolo.toDouble() / nSamples) shouldBe (0.60 plusOrMinus 0.02)
    (adv.toDouble() / nSamples) shouldBe (0.14 plusOrMinus 0.015)
    (inter.toDouble() / nSamples) shouldBe (0.10 plusOrMinus 0.015)
    (beg.toDouble() / nSamples) shouldBe (0.05 plusOrMinus 0.01)
    (monk.toDouble() / nSamples) shouldBe (0.01 plusOrMinus 0.005)
    (noisySolo.toDouble() / nSamples) shouldBe (0.10 plusOrMinus 0.015)
    seenNoisyStds shouldBe setOf(3f, 8f, 15f)

    // 3. Stage 2b self-play pool (currentModel + 3 league checkpoints) + defensive list copy check
    val rlPool =
      MixedOpponentPool(
        soloModel = soloModel,
        leagueCheckpoints = league,
        currentModel = currentModel,
      )
    league.clear() // Must not affect rlPool's internal snapshot!
    rlPool.leagueCheckpoints shouldHaveSize 3

    var curCount = 0
    var leagueCount = 0
    var cleanSolo2 = 0
    var variedCount = 0
    for (i in 0 until nSamples) {
      when (val pol = rlPool.sampleOpponent(rng)) {
        is SeatPolicy.LearnerMultiplayer -> {
          if (pol.multiModel === currentModel) curCount += 1 else leagueCount += 1
        }
        is SeatPolicy.SoloExpectedScore -> {
          if (pol.noiseStdPoints == 0f) cleanSolo2 += 1 else variedCount += 1
        }
        is SeatPolicy.HeuristicBot -> variedCount += 1
      }
    }
    (curCount.toDouble() / nSamples) shouldBe (0.35 plusOrMinus 0.02)
    (leagueCount.toDouble() / nSamples) shouldBe (0.15 plusOrMinus 0.015)
    (cleanSolo2.toDouble() / nSamples) shouldBe (0.10 plusOrMinus 0.015)
    (variedCount.toDouble() / nSamples) shouldBe (0.40 plusOrMinus 0.02)
  }

  @Test
  fun parallelSimulationAndValidationAreBitExactAcrossWorkerCounts() {
    val soloModel = createTestSoloModel()
    val multiModel = createTestMultiModel()
    val pool =
      MixedOpponentPool(
        soloModel = soloModel,
        leagueCheckpoints = listOf(createTestMultiModel(seed = 4001L)),
        currentModel = multiModel,
      )
    val learnerPolicy =
      SeatPolicy.LearnerMultiplayer(
        multiModel = multiModel,
        soloModel = soloModel,
        explorationNoise = 0.02f,
        epsilonRandomAction = 0.03f,
      )

    val samples1 =
      MultiplayerRlTrainer.simulateBatchGames(
        gameCount = 24,
        baseSeed = 999_123L,
        pool = pool,
        learnerPolicy = learnerPolicy,
        soloModel = soloModel,
        targetModel = multiModel,
        tdLambda = 0.7f,
        workerCount = 1,
        executor = null,
        workerScratches = Array(1) { MultiplayerSimScratch() },
      )

    val exec = Executors.newFixedThreadPool(3)
    try {
      val samples4 =
        MultiplayerRlTrainer.simulateBatchGames(
          gameCount = 24,
          baseSeed = 999_123L,
          pool = pool,
          learnerPolicy = learnerPolicy,
          soloModel = soloModel,
          targetModel = multiModel,
          tdLambda = 0.7f,
          workerCount = 4,
          executor = exec,
          workerScratches = Array(4) { MultiplayerSimScratch() },
        )

      samples4.size shouldBe samples1.size
      for (i in samples1.indices) {
        val a = samples1[i]
        val b = samples4[i]
        b.oppCount shouldBe a.oppCount
        b.target.toBits() shouldBe a.target.toBits()
        b.selfFeatures.contentEquals(a.selfFeatures).shouldBeTrue()
        b.globalFeatures.contentEquals(a.globalFeatures).shouldBeTrue()
        for (k in 0 until a.oppCount) {
          b.oppFeatures[k].contentEquals(a.oppFeatures[k]).shouldBeTrue()
        }
      }

      val valConfig1 = MultiplayerRlConfig.SMOKE.copy(workerCount = 1)
      val valConfig4 = MultiplayerRlConfig.SMOKE.copy(workerCount = 4)
      val val1 =
        MultiplayerRlTrainer.evaluateValidation(
          candidateModel = multiModel,
          soloModel = soloModel,
          config = valConfig1,
          executor = null,
          workerScratches = Array(1) { MultiplayerSimScratch() },
        )
      val val4 =
        MultiplayerRlTrainer.evaluateValidation(
          candidateModel = multiModel,
          soloModel = soloModel,
          config = valConfig4,
          executor = exec,
          workerScratches = Array(4) { MultiplayerSimScratch() },
        )
      val4.val2pVsSolo.toBits() shouldBe val1.val2pVsSolo.toBits()
      val4.val4pVsSolo.toBits() shouldBe val1.val4pVsSolo.toBits()
      val4.val2pVsAdv.toBits() shouldBe val1.val2pVsAdv.toBits()
      val4.compositeScore.toBits() shouldBe val1.compositeScore.toBits()
    } finally {
      exec.shutdownNow()
    }
  }

  @Test
  fun smokeTrainReducesWarmStartBcePassesFormatRoundTripAndIsBitExact() {
    val soloModel = createTestSoloModel(seed = 8080L)
    val smokeConfig = MultiplayerRlConfig.SMOKE.copy(seed = 20260202L, workerCount = 4)

    val logsRun1 = mutableListOf<String>()
    val run1 = MultiplayerRlTrainer.train(soloModel, smokeConfig, logger = logsRun1::add)

    // 1. Elapsed duration metadata sanity (avoid tight wall-clock bounds that flake on shared CI)
    run1.elapsedMillis shouldBeGreaterThanOrEqual 0L

    // 2. Game count & metadata sanity
    run1.totalGamesSimulated shouldBe
      (smokeConfig.warmStartGames.toLong() +
        smokeConfig.rlIterations.toLong() * smokeConfig.gamesPerIteration.toLong())
    run1.bestIteration shouldBeInRange -1..smokeConfig.rlIterations
    run1.bestValScore.shouldBeBetween(0.0, 1.0, 0.0)
    run1.warmStartFinalBce.isFinite().shouldBeTrue()
    run1.warmStartFinalBce shouldBeGreaterThan 0.0
    run1.finalIterBce.isFinite().shouldBeTrue()
    run1.finalIterBce shouldBeGreaterThan 0.0
    run1.config shouldBe smokeConfig

    // 3. Architecture matches SMOKE residual preset (oppEncoder: 29 -> 16 -> 16, head: 78 -> 32 ->
    // 32 -> 1 LINEAR residual on globalFeatures[16])
    run1.bestModel.selfDim shouldBe MultiplayerFeatures.SELF_DIM
    run1.bestModel.oppDim shouldBe MultiplayerFeatures.OPP_DIM
    run1.bestModel.globalDim shouldBe MultiplayerFeatures.GLOBAL_DIM
    run1.bestModel.embDim shouldBe 16
    run1.bestModel.oppEncoder.layers.map { it.outDim } shouldBe listOf(16, 16)
    run1.bestModel.valueHead.layers.map { it.outDim } shouldBe listOf(32, 32, 1)
    run1.bestModel.valueHead.layers.last().activation shouldBe Activation.LINEAR
    run1.bestModel.residualBaseGlobalIndex shouldBe
      MultiplayerFeatures.GLOBAL_INDEX_APPROX_TOP_HEAVY
    run1.finalModel.residualBaseGlobalIndex shouldBe
      MultiplayerFeatures.GLOBAL_INDEX_APPROX_TOP_HEAVY

    // 4. [Stage2-Init] baseline is logged before [Stage2a], bestValScore never regresses below
    // t = 0, and warm-start reduces BCE loss relative to initial zero-residual model
    val stage2InitIdx = logsRun1.indexOfFirst { it.startsWith("[Stage2-Init]") }
    val stage2aIdx = logsRun1.indexOfFirst { it.startsWith("[Stage2a]") }
    (stage2InitIdx >= 0 && stage2aIdx > stage2InitIdx).shouldBeTrue()
    val initCompositeMatch =
      Regex("composite=([0-9.]+)").find(logsRun1[stage2InitIdx]).shouldNotBeNull()
    val initComposite = initCompositeMatch.groupValues[1].toDouble()
    (run1.bestValScore >= initComposite - 1e-4).shouldBeTrue()

    val stage2aLog = logsRun1[stage2aIdx]
    val initBceMatch = Regex("initBce=([0-9.]+)").find(stage2aLog).shouldNotBeNull()
    val initBce = initBceMatch.groupValues[1].toDouble()
    run1.warmStartFinalBce shouldBeLessThan initBce

    // 5. ExpertModelFormat round-trip for both bestModel and finalModel
    val bestBytes = ExpertModelFormat.toBytes(run1.bestModel)
    val decodedBest = ExpertModelFormat.multiplayerFromBytes(bestBytes)
    decodedBest shouldBe run1.bestModel
    ExpertModelFormat.sha256Hex(ExpertModelFormat.toBytes(decodedBest)) shouldBe
      ExpertModelFormat.sha256Hex(bestBytes)

    val finalBytes = ExpertModelFormat.toBytes(run1.finalModel)
    val decodedFinal = ExpertModelFormat.multiplayerFromBytes(finalBytes)
    decodedFinal shouldBe run1.finalModel

    // 6. Bit-for-bit identical weights and metrics across two runs with the same seed
    val run2 = MultiplayerRlTrainer.train(soloModel, smokeConfig, logger = {})
    ExpertModelFormat.toBytes(run2.bestModel).contentEquals(bestBytes).shouldBeTrue()
    ExpertModelFormat.toBytes(run2.finalModel).contentEquals(finalBytes).shouldBeTrue()
    run2.bestIteration shouldBe run1.bestIteration
    run2.bestValScore.toBits() shouldBe run1.bestValScore.toBits()
    run2.warmStartFinalBce.toBits() shouldBe run1.warmStartFinalBce.toBits()
    run2.finalIterBce.toBits() shouldBe run1.finalIterBce.toBits()
    run2.totalGamesSimulated shouldBe run1.totalGamesSimulated
  }

  @Test
  fun capturedAfterstateFeaturesMatchBotMultiplayerFeaturesBitForBit() {
    val soloModel = createTestSoloModel(seed = 5050L)
    val multiModel = createTestMultiModel(seed = 6060L)
    val policies =
      listOf(
        SeatPolicy.LearnerMultiplayer(multiModel, soloModel),
        MixedOpponentPool.advancedPolicy(BotTemperament.BALANCED),
        SeatPolicy.SoloExpectedScore(soloModel, noiseStdPoints = 3f),
        MixedOpponentPool.intermediatePolicy(BotTemperament.CONSERVATIVE),
      )

    val setupPlayers =
      policies.indices.map { idx ->
        SetupPlayer(name = "P$idx", type = PlayerType.Bot(BotIntelligence.EXPERT), colorIndex = idx)
      }
    var engineState = YahtzeeRules.startNewGame(setupPlayers)
    val soloScratch = SoloEvalScratch(soloModel)

    // Expected captured afterstates keyed by (seatIndex, turnIndex).
    val expectedBySeatTurn =
      HashMap<Pair<Int, Int>, Triple<FloatArray, Array<FloatArray>, FloatArray>>()

    val listener =
      object : TurnStepListener {
        override fun onRoll(
          seatIndex: Int,
          round: Int,
          rollCount: Int,
          dice: IntArray,
          held: BooleanArray,
        ) {
          val rolled = ArrayDeque<Int>()
          for (i in 0 until YahtzeeRules.DICE_COUNT) {
            if (rollCount == 1 || !held[i]) rolled.addLast(dice[i])
          }
          engineState = YahtzeeRules.roll(engineState) { rolled.removeFirst() }
        }

        override fun onDecision(
          seatIndex: Int,
          round: Int,
          rollCount: Int,
          decision: BotDecision,
        ) {
          when (decision) {
            is BotDecision.HoldAndRoll -> {
              engineState = YahtzeeRules.setHeld(engineState, decision.targetHeld)
            }
            is BotDecision.Score -> {
              engineState = YahtzeeRules.scoreCategory(engineState, decision.category)
            }
          }
        }

        override fun onScored(
          seatIndex: Int,
          round: Int,
          category: YahtzeeCategory,
          points: Int,
          grandTotal: Int,
        ) {
          val me = engineState.players[seatIndex]
          val myMask = YahtzeeDiceMath.openMaskOf(me)
          val myUpper = YahtzeeDiceMath.cappedUpperOf(me)
          val myTotal = me.grandTotal
          val myTurnsLeft = YahtzeeDiceMath.openCountTable[myMask]
          val allOppDone =
            engineState.players.indices.all { j ->
              j == seatIndex || engineState.players[j].isComplete
            }
          if (myTurnsLeft == 0 && allOppDone) return

          val mySoloRem =
            ExpertTurnEvaluator.predictSoloRemaining(
              soloModel,
              myMask,
              myUpper,
              soloScratch.featureBuf,
              soloScratch.mlpScratchA,
              soloScratch.mlpScratchB,
            )
          val myProj = myTotal + mySoloRem
          val oppSnaps =
            engineState.players.indices
              .filter { it != seatIndex }
              .map { j ->
                val opp = engineState.players[j]
                val oppMask = YahtzeeDiceMath.openMaskOf(opp)
                val oppUpper = YahtzeeDiceMath.cappedUpperOf(opp)
                val oppRem =
                  ExpertTurnEvaluator.predictSoloRemaining(
                    soloModel,
                    oppMask,
                    oppUpper,
                    soloScratch.featureBuf,
                    soloScratch.mlpScratchA,
                    soloScratch.mlpScratchB,
                  )
                OpponentSnapshot(oppMask, oppUpper, opp.grandTotal, oppRem)
              }
              .toTypedArray()

          val selfFeat = FloatArray(MultiplayerFeatures.SELF_DIM)
          MultiplayerFeatures.fillSelf(myMask, myUpper, myTotal, mySoloRem, selfFeat)
          val oppFeats =
            Array(oppSnaps.size) { k ->
              FloatArray(MultiplayerFeatures.OPP_DIM).also { buf ->
                MultiplayerFeatures.fillOpponent(
                  oppSnaps[k],
                  myTotal,
                  myProj,
                  myTurnsLeft,
                  buf,
                )
              }
            }
          val globalFeat = FloatArray(MultiplayerFeatures.GLOBAL_DIM)
          MultiplayerFeatures.fillGlobal(
            policies.size,
            myTotal,
            myProj,
            myTurnsLeft,
            oppSnaps,
            oppSnaps.size,
            globalFeat,
          )
          expectedBySeatTurn[seatIndex to round] = Triple(selfFeat, oppFeats, globalFeat)
        }
      }

    val result =
      MultiplayerGameSimulator.simulateGameInternal(
        gameSeed = 61_234L,
        policies = policies,
        trackedSeats = BooleanArray(policies.size) { true },
        featureSoloModel = soloModel,
        listener = listener,
      )

    var checkedCount = 0
    for (traj in result.trajectories) {
      for (state in traj.afterstates) {
        val (expSelf, expOpps, expGlobal) =
          expectedBySeatTurn[traj.seatIndex to state.turnIndex].shouldNotBeNull()
        state.selfFeatures.contentEquals(expSelf).shouldBeTrue()
        state.globalFeatures.contentEquals(expGlobal).shouldBeTrue()
        state.oppCount shouldBe expOpps.size
        for (k in expOpps.indices) {
          state.oppFeatures[k].contentEquals(expOpps[k]).shouldBeTrue()
        }
        checkedCount += 1
      }
    }
    // 4P game: seats 0, 1, 2 have 13 afterstates; seat 3 has 12 -> 51 total.
    checkedCount shouldBe 51
  }

  @Test
  fun turnCachingMatchesFreshDecideMultiplayerBitForBit() {
    val soloModel = createTestSoloModel(seed = 7070L)
    val multiModel = createTestMultiModel(seed = 7071L)
    val policies =
      listOf(
        SeatPolicy.LearnerMultiplayer(multiModel, soloModel),
        SeatPolicy.LearnerMultiplayer(multiModel, soloModel),
        SeatPolicy.SoloExpectedScore(soloModel),
      )

    val setupPlayers =
      policies.indices.map { idx ->
        SetupPlayer(name = "P$idx", type = PlayerType.Bot(BotIntelligence.EXPERT), colorIndex = idx)
      }
    var engineState = YahtzeeRules.startNewGame(setupPlayers)
    val multiScratch = MultiplayerEvalScratch(soloModel, multiModel)
    val soloScratch = SoloEvalScratch(soloModel)
    val verifyRngs =
      Array(policies.size) { p ->
        DeterministicKotlinRandom(
          DeterministicRng(88_000L).derive(-0x61c8864680b583ebL + p.toLong()),
        )
      }
    var checkedRolls = 0

    val listener =
      object : TurnStepListener {
        override fun onRoll(
          seatIndex: Int,
          round: Int,
          rollCount: Int,
          dice: IntArray,
          held: BooleanArray,
        ) {
          val rolled = ArrayDeque<Int>()
          for (i in 0 until YahtzeeRules.DICE_COUNT) {
            if (rollCount == 1 || !held[i]) rolled.addLast(dice[i])
          }
          engineState = YahtzeeRules.roll(engineState) { rolled.removeFirst() }
        }

        override fun onDecision(
          seatIndex: Int,
          round: Int,
          rollCount: Int,
          decision: BotDecision,
        ) {
          if (policies[seatIndex] is SeatPolicy.LearnerMultiplayer) {
            val me = engineState.players[seatIndex]
            val oppSnaps =
              engineState.players.indices
                .filter { it != seatIndex }
                .map { j ->
                  val opp = engineState.players[j]
                  val mask = YahtzeeDiceMath.openMaskOf(opp)
                  val upper = YahtzeeDiceMath.cappedUpperOf(opp)
                  val rem =
                    ExpertTurnEvaluator.predictSoloRemaining(
                      soloModel,
                      mask,
                      upper,
                      soloScratch.featureBuf,
                      soloScratch.mlpScratchA,
                      soloScratch.mlpScratchB,
                    )
                  OpponentSnapshot(mask, upper, opp.grandTotal, rem)
                }
                .toTypedArray()
            val freshDecision =
              ExpertTurnEvaluator.decideMultiplayer(
                dice = engineState.dice,
                held = engineState.held,
                rollCount = rollCount,
                openMask = YahtzeeDiceMath.openMaskOf(me),
                cappedUpper = YahtzeeDiceMath.cappedUpperOf(me),
                grandTotal = me.grandTotal,
                opponents = oppSnaps,
                oppCount = oppSnaps.size,
                soloModel = soloModel,
                multiModel = multiModel,
                scratch = multiScratch,
                random = verifyRngs[seatIndex],
              )
            decision shouldBe freshDecision
            checkedRolls += 1
          }
          when (decision) {
            is BotDecision.HoldAndRoll -> {
              engineState = YahtzeeRules.setHeld(engineState, decision.targetHeld)
            }
            is BotDecision.Score -> {
              engineState = YahtzeeRules.scoreCategory(engineState, decision.category)
            }
          }
        }

        override fun onScored(
          seatIndex: Int,
          round: Int,
          category: YahtzeeCategory,
          points: Int,
          grandTotal: Int,
        ) = Unit
      }

    MultiplayerGameSimulator.simulateGameInternal(
      gameSeed = 88_000L,
      policies = policies,
      featureSoloModel = soloModel,
      listener = listener,
    )
    (checkedRolls >= 26).shouldBeTrue()
  }

  @Test
  fun buildTrainingSamplesMatchesTdLambdaAndMonteCarlo() {
    val soloModel = createTestSoloModel(seed = 9090L)
    val multiModel = createTestMultiModel(seed = 9091L)
    val result =
      MultiplayerGameSimulator.simulateGame(
        gameSeed = 91_000L,
        policies =
          listOf(
            SeatPolicy.LearnerMultiplayer(multiModel, soloModel),
            SeatPolicy.SoloExpectedScore(soloModel),
          ),
        trackedSeats = booleanArrayOf(true, true),
        featureSoloModel = soloModel,
      )

    val traj = result.trajectories[0]
    traj.afterstates shouldHaveSize 13

    // Pure MC (targetModel = null, lambda = 1.0f)
    val mcSamples =
      MultiplayerGameSimulator.buildTrainingSamples(
        trajectory = traj,
        targetModel = null,
        lambda = 1.0f,
      )
    mcSamples shouldHaveSize 13
    for (s in mcSamples) {
      s.target shouldBe traj.terminalReward
    }

    // TD(0.7) with targetModel
    val tdSamples =
      MultiplayerGameSimulator.buildTrainingSamples(
        trajectory = traj,
        targetModel = multiModel,
        lambda = 0.7f,
      )
    tdSamples shouldHaveSize 13

    val scratch = DeepSetsScratch(multiModel)
    val expectedBootstrapped =
      FloatArray(traj.afterstates.size) { t ->
        val a = traj.afterstates[t]
        multiModel.predictUtility(
          a.selfFeatures,
          a.oppFeatures,
          a.oppCount,
          a.globalFeatures,
          scratch,
        )
      }
    val expectedTargets = computeTdLambdaTargets(expectedBootstrapped, traj.terminalReward, 0.7f)
    for (t in tdSamples.indices) {
      tdSamples[t].target.toBits() shouldBe expectedTargets[t].toBits()
    }
  }

  @Test
  fun configRejectsInvalidHyperparameters() {
    shouldThrow<IllegalArgumentException> {
      MultiplayerRlConfig.SMOKE.copy(oppEncoderHiddenDims = emptyList())
    }
    shouldThrow<IllegalArgumentException> {
      MultiplayerRlConfig.SMOKE.copy(valPairedGames2p = 3)
    }
    shouldThrow<IllegalArgumentException> {
      MultiplayerRlConfig.SMOKE.copy(valPairedGames4p = 6)
    }
    shouldThrow<IllegalArgumentException> {
      MultiplayerRlConfig.SMOKE.copy(tdLambda = 1.5f)
    }
    shouldThrow<IllegalArgumentException> {
      MultiplayerRlConfig.SMOKE.copy(warmStartMinLr = 1e-2f, warmStartMaxLr = 1e-3f)
    }

    val thorough = MultiplayerRlConfig.THOROUGH
    thorough.oppEncoderHiddenDims shouldBe listOf(64, 64)
    thorough.headHiddenDims shouldBe listOf(160, 160)
    thorough.warmStartGames shouldBe 60_000
    thorough.warmStartEpochs shouldBe 10
    thorough.warmStartMaxLr shouldBe 6e-4f
    thorough.warmStartMinLr shouldBe 5e-5f
    thorough.rlIterations shouldBe 16
    thorough.gamesPerIteration shouldBe 16_000
    thorough.replayWindowIterations shouldBe 4
    thorough.epochsPerIteration shouldBe 3
    thorough.batchSize shouldBe 1024
    thorough.rlMaxLr shouldBe 2.5e-4f
    thorough.rlMinLr shouldBe 1.5e-5f
    thorough.weightDecay shouldBe 5e-4f
    thorough.maxGradNorm shouldBe 2.0f
    thorough.tdLambda shouldBe 0.85f
    thorough.initialExplorationNoise shouldBe 0.015f
    thorough.finalExplorationNoise shouldBe 0.002f
    thorough.initialEpsilonRandom shouldBe 0.02f
    thorough.finalEpsilonRandom shouldBe 0.002f
    thorough.valEveryIters shouldBe 4
    thorough.valPairedGames2p shouldBe 2_400
    thorough.valPairedGames4p shouldBe 1_600
    thorough.workerCount shouldBe Runtime.getRuntime().availableProcessors().coerceIn(1, 64)
  }

  @Test
  fun stage2aWarmStartSelectorMixesHalfCleanAndHalfExploredSolo() {
    val soloModel = createTestSoloModel(seed = 3131L)
    val cleanSolo = SeatPolicy.SoloExpectedScore(soloModel = soloModel, noiseStdPoints = 0f)
    val explored =
      Array(MultiplayerRlTrainer.WARMSTART_EXPLORE_NOISE_STDS.size) { idx ->
        SeatPolicy.SoloExpectedScore(
          soloModel = soloModel,
          noiseStdPoints = MultiplayerRlTrainer.WARMSTART_EXPLORE_NOISE_STDS[idx],
        )
      }
    val rng = DeterministicRng(777_123L)
    val n = 20_000
    var cleanCount = 0
    val countsByStd = LinkedHashMap<Float, Int>()
    for (i in 0 until n) {
      val picked =
        MultiplayerRlTrainer.selectWarmStartLearnerPolicy(rng, cleanSolo, explored)
          as SeatPolicy.SoloExpectedScore
      if (picked.noiseStdPoints == 0f) {
        cleanCount += 1
      } else {
        countsByStd[picked.noiseStdPoints] = (countsByStd[picked.noiseStdPoints] ?: 0) + 1
      }
    }
    (cleanCount.toDouble() / n) shouldBe (0.50 plusOrMinus 0.015)
    countsByStd.keys shouldBe setOf(4f, 8f, 14f)
    for (std in MultiplayerRlTrainer.WARMSTART_EXPLORE_NOISE_STDS) {
      (countsByStd.getValue(std).toDouble() / n) shouldBe ((0.50 / 3.0) plusOrMinus 0.015)
    }
  }

  @Test
  fun simulateBatchGamesTracksAllCurrentModelSeatsInSelfPlayAndOnlyLearnerSeatInWarmStart() {
    val soloModel = createTestSoloModel(seed = 4141L)
    val currentModel = createTestMultiModel(seed = 4142L)
    val leagueModel = createTestMultiModel(seed = 4143L)
    val soloPredTable = precomputeSoloPredTable(soloModel, workerCount = 2)

    val gameCount = 120
    val warmPool = MixedOpponentPool(soloModel = soloModel)
    val cleanSolo = SeatPolicy.SoloExpectedScore(soloModel = soloModel, noiseStdPoints = 0f)
    val warmSamples =
      MultiplayerRlTrainer.simulateBatchGames(
        gameCount = gameCount,
        baseSeed = 515_151L,
        pool = warmPool,
        learnerPolicy = cleanSolo,
        soloModel = soloModel,
        targetModel = null,
        tdLambda = 1.0f,
        workerCount = 2,
        executor = null,
        workerScratches = Array(2) { MultiplayerSimScratch() },
        soloPredTable = soloPredTable,
      )
    // Single tracked seat per game -> 12 or 13 afterstates per game.
    val warmSamplesPerGame = warmSamples.size.toDouble() / gameCount
    warmSamplesPerGame.shouldBeBetween(12.0, 13.0, 0.0)

    // Self-play with currentModel in MixedOpponentPool: tracks learnerSeat + every opponent seat
    // running currentModel (35% of avg 2.4 opponent seats -> ~1.84 seats/game -> ~23 samples/game).
    val rlPool =
      MixedOpponentPool(
        soloModel = soloModel,
        leagueCheckpoints = listOf(leagueModel),
        currentModel = currentModel,
      )
    val learnerPolicy =
      SeatPolicy.LearnerMultiplayer(
        multiModel = currentModel,
        soloModel = soloModel,
        explorationNoise = 0.01f,
        epsilonRandomAction = 0.01f,
      )
    val rlSamples =
      MultiplayerRlTrainer.simulateBatchGames(
        gameCount = gameCount,
        baseSeed = 515_151L,
        pool = rlPool,
        learnerPolicy = learnerPolicy,
        soloModel = soloModel,
        targetModel = currentModel,
        tdLambda = 0.85f,
        workerCount = 2,
        executor = null,
        workerScratches = Array(2) { MultiplayerSimScratch() },
        soloPredTable = soloPredTable,
      )
    val rlSamplesPerGame = rlSamples.size.toDouble() / gameCount
    (rlSamplesPerGame > 18.0).shouldBeTrue()
    (rlSamplesPerGame < 29.0).shouldBeTrue()

    // Also verify when targetModel != currentModel (different reference), only learnerSeat is
    // tracked (proving past league checkpoints are never erroneously tracked).
    val distinctTargetSamples =
      MultiplayerRlTrainer.simulateBatchGames(
        gameCount = gameCount,
        baseSeed = 515_151L,
        pool = rlPool,
        learnerPolicy = learnerPolicy,
        soloModel = soloModel,
        targetModel = leagueModel,
        tdLambda = 0.85f,
        workerCount = 2,
        executor = null,
        workerScratches = Array(2) { MultiplayerSimScratch() },
        soloPredTable = soloPredTable,
      )
    // leagueModel is sampled at 15% of opponent seats (~1.36 seats/game), strictly fewer than
    // currentModel's 35% (~1.84 seats/game).
    (distinctTargetSamples.size < rlSamples.size).shouldBeTrue()
  }

  @Test
  fun cleanLeagueGatingRejectsWeakCheckpointsAndFallsBackAtIter2WhenEmpty() {
    // Disabled league (maxLeagueSize == 0) always returns false.
    MultiplayerRlTrainer.shouldAddCheckpointToLeague(
        leagueSize = 0,
        maxLeagueSize = 0,
        iter = 0,
        lastLeagueAddIter = -3,
        leagueAddEveryIters = 3,
        val2pVsSolo = 0.60,
      )
      .shouldBeFalse()

    // Stage 2-Init (iter -1): rejected below 0.48, admitted at >= 0.48.
    MultiplayerRlTrainer.shouldAddCheckpointToLeague(
        leagueSize = 0,
        maxLeagueSize = 8,
        iter = -1,
        lastLeagueAddIter = -3,
        leagueAddEveryIters = 3,
        val2pVsSolo = 0.4799,
      )
      .shouldBeFalse()
    MultiplayerRlTrainer.shouldAddCheckpointToLeague(
        leagueSize = 0,
        maxLeagueSize = 8,
        iter = -1,
        lastLeagueAddIter = -3,
        leagueAddEveryIters = 3,
        val2pVsSolo = 0.48,
      )
      .shouldBeTrue()

    // Stage 2a warm-start (iter 0): rejected below 0.48, admitted at >= 0.48.
    MultiplayerRlTrainer.shouldAddCheckpointToLeague(
        leagueSize = 0,
        maxLeagueSize = 8,
        iter = 0,
        lastLeagueAddIter = -3,
        leagueAddEveryIters = 3,
        val2pVsSolo = 0.4799,
      )
      .shouldBeFalse()
    MultiplayerRlTrainer.shouldAddCheckpointToLeague(
        leagueSize = 0,
        maxLeagueSize = 8,
        iter = 0,
        lastLeagueAddIter = -3,
        leagueAddEveryIters = 3,
        val2pVsSolo = 0.48,
      )
      .shouldBeTrue()

    // Empty league at iter 1: only admitted if >= 0.48.
    MultiplayerRlTrainer.shouldAddCheckpointToLeague(
        leagueSize = 0,
        maxLeagueSize = 8,
        iter = 1,
        lastLeagueAddIter = -3,
        leagueAddEveryIters = 3,
        val2pVsSolo = 0.44,
      )
      .shouldBeFalse()
    MultiplayerRlTrainer.shouldAddCheckpointToLeague(
        leagueSize = 0,
        maxLeagueSize = 8,
        iter = 1,
        lastLeagueAddIter = -3,
        leagueAddEveryIters = 3,
        val2pVsSolo = 0.49,
      )
      .shouldBeTrue()

    // Empty league at iter >= 2: fallback admits even if < 0.48 so league is seeded.
    MultiplayerRlTrainer.shouldAddCheckpointToLeague(
        leagueSize = 0,
        maxLeagueSize = 8,
        iter = 2,
        lastLeagueAddIter = -3,
        leagueAddEveryIters = 3,
        val2pVsSolo = 0.41,
      )
      .shouldBeTrue()

    // Non-empty league: requires BOTH cadence (iter - lastLeagueAddIter >= leagueAddEveryIters)
    // AND val2pVsSolo >= 0.48.
    MultiplayerRlTrainer.shouldAddCheckpointToLeague(
        leagueSize = 1,
        maxLeagueSize = 8,
        iter = 2,
        lastLeagueAddIter = 0,
        leagueAddEveryIters = 3,
        val2pVsSolo = 0.55,
      )
      .shouldBeFalse()
    MultiplayerRlTrainer.shouldAddCheckpointToLeague(
        leagueSize = 1,
        maxLeagueSize = 8,
        iter = 4,
        lastLeagueAddIter = 0,
        leagueAddEveryIters = 3,
        val2pVsSolo = 0.47,
      )
      .shouldBeFalse()
    MultiplayerRlTrainer.shouldAddCheckpointToLeague(
        leagueSize = 1,
        maxLeagueSize = 8,
        iter = 4,
        lastLeagueAddIter = 0,
        leagueAddEveryIters = 3,
        val2pVsSolo = 0.48,
      )
      .shouldBeTrue()
  }

  @Test
  fun precomputedSoloPredTableMatchesDirectSoloModelBitForBitInSimulatorAndTrainer() {
    val soloModel = createTestSoloModel(seed = 12345L)
    val multiModel = createTestMultiModel(seed = 67890L)
    val soloPredTable = precomputeSoloPredTable(soloModel, workerCount = 4)

    // 1. Direct game simulation across 2P, 4P, and 6P with heterogeneous seat policies.
    val tables =
      listOf(
        listOf(
          SeatPolicy.LearnerMultiplayer(multiModel, soloModel, explorationNoise = 0.02f),
          SeatPolicy.SoloExpectedScore(soloModel, noiseStdPoints = 0f),
        ),
        listOf(
          SeatPolicy.LearnerMultiplayer(multiModel, soloModel, epsilonRandomAction = 0.05f),
          SeatPolicy.SoloExpectedScore(soloModel, noiseStdPoints = 8f),
          MixedOpponentPool.advancedPolicy(BotTemperament.BALANCED),
          SeatPolicy.SoloExpectedScore(soloModel, noiseStdPoints = 0f),
        ),
        listOf(
          SeatPolicy.LearnerMultiplayer(multiModel, soloModel),
          SeatPolicy.SoloExpectedScore(soloModel, noiseStdPoints = 3f),
          MixedOpponentPool.advancedPolicy(BotTemperament.AGGRESSIVE),
          MixedOpponentPool.intermediatePolicy(BotTemperament.CONSERVATIVE),
          MixedOpponentPool.BEGINNER_POLICY,
          MixedOpponentPool.MONKEY_POLICY,
        ),
      )

    for ((idx, policies) in tables.withIndex()) {
      val tracked = BooleanArray(policies.size) { true }
      val seed = 42_000L + idx
      val direct =
        MultiplayerGameSimulator.simulateGame(
          gameSeed = seed,
          policies = policies,
          trackedSeats = tracked,
          featureSoloModel = soloModel,
          soloPredTable = null,
        )
      val cached =
        MultiplayerGameSimulator.simulateGame(
          gameSeed = seed,
          policies = policies,
          trackedSeats = tracked,
          featureSoloModel = soloModel,
          soloPredTable = soloPredTable,
        )

      cached.finalScores.contentEquals(direct.finalScores).shouldBeTrue()
      cached.terminalRewards.contentEquals(direct.terminalRewards).shouldBeTrue()
      cached.trajectories.size shouldBe direct.trajectories.size
      for (t in direct.trajectories.indices) {
        val a = direct.trajectories[t]
        val b = cached.trajectories[t]
        b.seatIndex shouldBe a.seatIndex
        b.finalScore shouldBe a.finalScore
        b.terminalReward.toRawBits() shouldBe a.terminalReward.toRawBits()
        b.afterstates.size shouldBe a.afterstates.size
        for (s in a.afterstates.indices) {
          b.afterstates[s].selfFeatures.contentEquals(a.afterstates[s].selfFeatures).shouldBeTrue()
          b.afterstates[s]
            .globalFeatures
            .contentEquals(a.afterstates[s].globalFeatures)
            .shouldBeTrue()
          for (k in 0 until a.afterstates[s].oppCount) {
            b.afterstates[s]
              .oppFeatures[k]
              .contentEquals(a.afterstates[s].oppFeatures[k])
              .shouldBeTrue()
          }
        }
      }
    }

    // 2. Batch simulation and paired validation parity.
    val pool =
      MixedOpponentPool(
        soloModel = soloModel,
        leagueCheckpoints = listOf(createTestMultiModel(seed = 54321L)),
        currentModel = multiModel,
      )
    val learnerPolicy =
      SeatPolicy.LearnerMultiplayer(
        multiModel = multiModel,
        soloModel = soloModel,
        explorationNoise = 0.015f,
        epsilonRandomAction = 0.03f,
      )
    val directSamples =
      MultiplayerRlTrainer.simulateBatchGames(
        gameCount = 16,
        baseSeed = 808_080L,
        pool = pool,
        learnerPolicy = learnerPolicy,
        soloModel = soloModel,
        targetModel = multiModel,
        tdLambda = 0.7f,
        workerCount = 2,
        executor = null,
        workerScratches = Array(2) { MultiplayerSimScratch() },
        soloPredTable = null,
      )
    val tableSamples =
      MultiplayerRlTrainer.simulateBatchGames(
        gameCount = 16,
        baseSeed = 808_080L,
        pool = pool,
        learnerPolicy = learnerPolicy,
        soloModel = soloModel,
        targetModel = multiModel,
        tdLambda = 0.7f,
        workerCount = 2,
        executor = null,
        workerScratches = Array(2) { MultiplayerSimScratch() },
        soloPredTable = soloPredTable,
      )
    tableSamples.size shouldBe directSamples.size
    for (i in directSamples.indices) {
      tableSamples[i].target.toRawBits() shouldBe directSamples[i].target.toRawBits()
      tableSamples[i].selfFeatures.contentEquals(directSamples[i].selfFeatures).shouldBeTrue()
      tableSamples[i].globalFeatures.contentEquals(directSamples[i].globalFeatures).shouldBeTrue()
    }

    val valConfig = MultiplayerRlConfig.SMOKE.copy(workerCount = 2)
    val directVal =
      MultiplayerRlTrainer.evaluateValidation(
        candidateModel = multiModel,
        soloModel = soloModel,
        config = valConfig,
        executor = null,
        workerScratches = Array(2) { MultiplayerSimScratch() },
        soloPredTable = null,
      )
    val tableVal =
      MultiplayerRlTrainer.evaluateValidation(
        candidateModel = multiModel,
        soloModel = soloModel,
        config = valConfig,
        executor = null,
        workerScratches = Array(2) { MultiplayerSimScratch() },
        soloPredTable = soloPredTable,
      )
    tableVal.val2pVsSolo.toBits() shouldBe directVal.val2pVsSolo.toBits()
    tableVal.val4pVsSolo.toBits() shouldBe directVal.val4pVsSolo.toBits()
    tableVal.val2pVsAdv.toBits() shouldBe directVal.val2pVsAdv.toBits()
    tableVal.compositeScore.toBits() shouldBe directVal.compositeScore.toBits()
  }

  @Test
  fun leagueAdmissionEnforcesMaxLeagueSizeAcrossStage2InitStage2aAndStage2b() {
    val m0 = createTestMultiModel(seed = 10_001L)
    val m1 = createTestMultiModel(seed = 10_002L)
    val m2 = createTestMultiModel(seed = 10_003L)

    // 1. Direct FIFO eviction checks across maxLeagueSize = 0, 1, 2.
    val disabledLeague = ArrayDeque<DeepSetsValueModel>()
    MultiplayerRlTrainer.addCheckpointToLeague(disabledLeague, m0, maxLeagueSize = 0)
    disabledLeague.size shouldBe 0

    val capOneLeague = ArrayDeque<DeepSetsValueModel>()
    MultiplayerRlTrainer.addCheckpointToLeague(capOneLeague, m0, maxLeagueSize = 1)
    capOneLeague.toList() shouldBe listOf(m0)
    MultiplayerRlTrainer.addCheckpointToLeague(capOneLeague, m1, maxLeagueSize = 1)
    capOneLeague.toList() shouldBe listOf(m1)
    MultiplayerRlTrainer.addCheckpointToLeague(capOneLeague, m2, maxLeagueSize = 1)
    capOneLeague.toList() shouldBe listOf(m2)

    val capTwoLeague = ArrayDeque<DeepSetsValueModel>()
    MultiplayerRlTrainer.addCheckpointToLeague(capTwoLeague, m0, maxLeagueSize = 2)
    MultiplayerRlTrainer.addCheckpointToLeague(capTwoLeague, m1, maxLeagueSize = 2)
    MultiplayerRlTrainer.addCheckpointToLeague(capTwoLeague, m2, maxLeagueSize = 2)
    capTwoLeague.toList() shouldBe listOf(m1, m2)

    // 2. End-to-end tiny train run with maxLeagueSize = 1, leagueAddEveryIters = 1 across
    //    Stage 2-Init, Stage 2a, and Stage 2b: verify league size never exceeds maxLeagueSize.
    val soloModel = createTestSoloModel(seed = 8080L)
    val cappedConfig =
      MultiplayerRlConfig.SMOKE.copy(
        warmStartGames = 20,
        warmStartEpochs = 1,
        rlIterations = 2,
        gamesPerIteration = 16,
        epochsPerIteration = 1,
        maxLeagueSize = 1,
        leagueAddEveryIters = 1,
        valEveryIters = 1,
        valPairedGames2p = 10,
        valPairedGames4p = 8,
        seed = 20260202L,
        workerCount = 2,
      )
    val logs = mutableListOf<String>()
    val result = MultiplayerRlTrainer.train(soloModel, cappedConfig, logger = logs::add)
    result.config.maxLeagueSize shouldBe 1

    val leagueRegex = Regex("league=(\\d+)")
    val val2pRegex = Regex("val2pVsSolo=([0-9.]+)")
    val stage2InitLog = logs.single { it.startsWith("[Stage2-Init]") }
    val stage2aLog = logs.single { it.startsWith("[Stage2a]") }
    val stage2bLogs = logs.filter { it.startsWith("[Stage2b]") }
    stage2bLogs shouldHaveSize cappedConfig.rlIterations

    // Ensure Stage 2-Init admitted a checkpoint and Stage 2a qualified for admission too, so
    // Stage 2a's eviction loop is actively exercised with maxLeagueSize = 1.
    val initVal2p = val2pRegex.find(stage2InitLog).shouldNotBeNull().groupValues[1].toDouble()
    val stage2aVal2p = val2pRegex.find(stage2aLog).shouldNotBeNull().groupValues[1].toDouble()
    (initVal2p >= MultiplayerRlTrainer.LEAGUE_MIN_VAL_2P_VS_SOLO).shouldBeTrue()
    (stage2aVal2p >= MultiplayerRlTrainer.LEAGUE_MIN_VAL_2P_VS_SOLO).shouldBeTrue()
    leagueRegex.find(stage2InitLog).shouldNotBeNull().groupValues[1].toInt() shouldBe 1
    leagueRegex.find(stage2aLog).shouldNotBeNull().groupValues[1].toInt() shouldBe 1

    for (line in listOf(stage2InitLog, stage2aLog) + stage2bLogs) {
      val loggedLeagueSize = leagueRegex.find(line).shouldNotBeNull().groupValues[1].toInt()
      loggedLeagueSize shouldBeInRange 0..cappedConfig.maxLeagueSize
    }
  }
}
