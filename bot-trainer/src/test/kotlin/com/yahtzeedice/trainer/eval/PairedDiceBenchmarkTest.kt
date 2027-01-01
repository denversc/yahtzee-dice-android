package com.yahtzeedice.trainer.eval

import com.yahtzeedice.app.bot.AdvancedBotStrategy
import com.yahtzeedice.app.bot.BeginnerBotStrategy
import com.yahtzeedice.app.bot.BotDecision
import com.yahtzeedice.app.bot.BotStrategy
import com.yahtzeedice.app.bot.IntermediateBotStrategy
import com.yahtzeedice.app.bot.expert.Activation
import com.yahtzeedice.app.bot.expert.DeepSetsValueModel
import com.yahtzeedice.app.bot.expert.DenseLayer
import com.yahtzeedice.app.bot.expert.ExpertTurnEvaluator
import com.yahtzeedice.app.bot.expert.MlpModel
import com.yahtzeedice.app.bot.expert.MultiplayerEvalScratch
import com.yahtzeedice.app.bot.expert.MultiplayerFeatures
import com.yahtzeedice.app.bot.expert.OpponentSnapshot
import com.yahtzeedice.app.bot.expert.SoloEvalScratch
import com.yahtzeedice.app.bot.expert.SoloFeatures
import com.yahtzeedice.app.bot.expert.YahtzeeDiceMath
import com.yahtzeedice.app.engine.BotIntelligence
import com.yahtzeedice.app.engine.GamePhase
import com.yahtzeedice.app.engine.PlayerType
import com.yahtzeedice.app.engine.SetupPlayer
import com.yahtzeedice.app.engine.YahtzeeRules
import com.yahtzeedice.trainer.nn.DeterministicRng
import com.yahtzeedice.trainer.nn.TrainableDeepSets
import com.yahtzeedice.trainer.nn.TrainableMlp
import com.yahtzeedice.trainer.solo.precomputeSoloPredTable
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.doubles.shouldBeGreaterThan
import io.kotest.matchers.doubles.shouldBeLessThan
import io.kotest.matchers.doubles.shouldBeWithinPercentageOf
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.longs.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlin.math.abs
import kotlin.random.Random
import org.junit.Test

class PairedDiceBenchmarkTest {

  @Test
  fun selfPlayMirrorHasExactZeroBiasAcrossTwoThreeFourAndSixPlayerTables() {
    data class Case(
      val label: String,
      val playerCount: Int,
      val candidateSeats: Int,
      val pairedDeals: Int,
      val expectedGamesPerDeal: Int,
    )

    val cases =
      listOf(
        Case(
          "2P 1v1 self-play",
          playerCount = 2,
          candidateSeats = 1,
          pairedDeals = 25,
          expectedGamesPerDeal = 2,
        ),
        Case(
          "3P 1v2 self-play",
          playerCount = 3,
          candidateSeats = 1,
          pairedDeals = 20,
          expectedGamesPerDeal = 3,
        ),
        Case(
          "4P 2v2 self-play",
          playerCount = 4,
          candidateSeats = 2,
          pairedDeals = 20,
          expectedGamesPerDeal = 2,
        ),
        Case(
          "4P 1v3 self-play",
          playerCount = 4,
          candidateSeats = 1,
          pairedDeals = 15,
          expectedGamesPerDeal = 4,
        ),
        Case(
          "5P 2v3 self-play",
          playerCount = 5,
          candidateSeats = 2,
          pairedDeals = 10,
          expectedGamesPerDeal = 5,
        ),
        Case(
          "6P 1v5 self-play",
          playerCount = 6,
          candidateSeats = 1,
          pairedDeals = 8,
          expectedGamesPerDeal = 6,
        ),
      )

    for (tc in cases) {
      val metrics =
        PairedDiceBenchmark.evaluateMatchup(
          label = tc.label,
          playerCount = tc.playerCount,
          candidateSeats = tc.candidateSeats,
          candidateFactory = { BeginnerBotStrategy },
          baselineFactory = { BeginnerBotStrategy },
          pairedDeals = tc.pairedDeals,
          seed = 12345L + tc.playerCount * 100L + tc.candidateSeats,
          workerCount = 4,
        )

      metrics.totalGames shouldBe tc.pairedDeals * tc.expectedGamesPerDeal
      metrics.topHeavyDelta shouldBe 0.0
      metrics.topHeavyDeltaStdError shouldBe 0.0
      metrics.topHeavyZScore shouldBe 0.0
      metrics.candidateAvgTopHeavy shouldBe metrics.baselineAvgTopHeavy
      metrics.candidateAvgRank shouldBe metrics.baselineAvgRank
      metrics.candidateAvgScore shouldBe metrics.baselineAvgScore
      // Average finishing rank in any N-player self-play table is exact (N + 1) / 2.
      val expectedMeanRank = (tc.playerCount + 1) / 2.0
      (abs(metrics.candidateAvgRank - expectedMeanRank) < 1e-12).shouldBeTrue()
      if (tc.playerCount == 2) {
        val reconstructedTopHeavy = metrics.candidateOutrightFirstRate + 0.5 * metrics.tieFirstRate
        (abs(reconstructedTopHeavy - metrics.candidateAvgTopHeavy) < 1e-12).shouldBeTrue()
        metrics.candidateAvgTopHeavy shouldBe 0.5
      }
    }
  }

  @Test
  fun soloPairedSelfPlayProducesExactEqualAverages() {
    val metrics =
      PairedDiceBenchmark.evaluateSolo(
        strategyFactory = { BeginnerBotStrategy },
        advancedFactory = { BeginnerBotStrategy },
        games = 40,
        seed = 777L,
        workerCount = 4,
      )

    metrics.games shouldBe 40
    metrics.seed shouldBe 777L
    metrics.avgGrandTotal shouldBe metrics.advancedAvgGrandTotal
    metrics.stdError shouldBeGreaterThan 0.0
    (metrics.upperBonusRate in 0.0..1.0).shouldBeTrue()
    metrics.avgChance shouldBeGreaterThan 0.0
    (metrics.avgZeros in 0.0..13.0).shouldBeTrue()
  }

  @Test
  fun advancedDecisivelySeparatesFromIntermediateInTwoPlayerAndFourPlayer2v2() {
    val twoPlayer =
      PairedDiceBenchmark.evaluateMatchup(
        label = "2P Advanced vs Intermediate (1v1)",
        playerCount = 2,
        candidateSeats = 1,
        candidateFactory = { AdvancedBotStrategy.DEFAULT },
        baselineFactory = { IntermediateBotStrategy.DEFAULT },
        pairedDeals = 200,
        seed = 202602L,
        workerCount = 4,
      )

    twoPlayer.totalGames shouldBe 400
    twoPlayer.topHeavyDelta shouldBeGreaterThan 0.0
    twoPlayer.topHeavyZScore shouldBeGreaterThan 2.0
    twoPlayer.candidateAvgTopHeavy shouldBeGreaterThan twoPlayer.baselineAvgTopHeavy
    twoPlayer.candidateAvgScore shouldBeGreaterThan twoPlayer.baselineAvgScore
    twoPlayer.candidateAvgRank shouldBeLessThan twoPlayer.baselineAvgRank
    val reconstructed2pTopHeavy =
      twoPlayer.candidateOutrightFirstRate + 0.5 * twoPlayer.tieFirstRate
    (abs(reconstructed2pTopHeavy - twoPlayer.candidateAvgTopHeavy) < 1e-12).shouldBeTrue()

    val fourPlayer2v2 =
      PairedDiceBenchmark.evaluateMatchup(
        label = "4P Advanced vs Intermediate (2v2)",
        playerCount = 4,
        candidateSeats = 2,
        candidateFactory = { AdvancedBotStrategy.DEFAULT },
        baselineFactory = { IntermediateBotStrategy.DEFAULT },
        pairedDeals = 100,
        seed = 202604L,
        workerCount = 4,
      )

    fourPlayer2v2.totalGames shouldBe 200
    fourPlayer2v2.topHeavyDelta shouldBeGreaterThan 0.0
    fourPlayer2v2.topHeavyZScore shouldBeGreaterThan 2.0
    fourPlayer2v2.candidateAvgTopHeavy shouldBeGreaterThan fourPlayer2v2.baselineAvgTopHeavy
    fourPlayer2v2.candidateAvgScore shouldBeGreaterThan fourPlayer2v2.baselineAvgScore
    fourPlayer2v2.candidateAvgRank shouldBeLessThan fourPlayer2v2.baselineAvgRank
  }

  @Test
  fun soloBenchmarkSeparatesAdvancedFromIntermediate() {
    val metrics =
      PairedDiceBenchmark.evaluateSolo(
        strategyFactory = { IntermediateBotStrategy.DEFAULT },
        advancedFactory = { AdvancedBotStrategy.DEFAULT },
        games = 120,
        seed = 202601L,
        workerCount = 4,
      )

    metrics.advancedAvgGrandTotal shouldBeGreaterThan (metrics.avgGrandTotal + 15.0)
    metrics.stdError shouldBeGreaterThan 0.0
  }

  @Test
  fun singleThreadAndMultiThreadProduceBitIdenticalMetrics() {
    val matchup2pSingle =
      PairedDiceBenchmark.evaluateMatchup(
        label = "2P determinism",
        playerCount = 2,
        candidateSeats = 1,
        candidateFactory = { AdvancedBotStrategy.DEFAULT },
        baselineFactory = { IntermediateBotStrategy.DEFAULT },
        pairedDeals = 40,
        seed = 9001L,
        workerCount = 1,
      )
    val matchup2pMulti =
      PairedDiceBenchmark.evaluateMatchup(
        label = "2P determinism",
        playerCount = 2,
        candidateSeats = 1,
        candidateFactory = { AdvancedBotStrategy.DEFAULT },
        baselineFactory = { IntermediateBotStrategy.DEFAULT },
        pairedDeals = 40,
        seed = 9001L,
        workerCount = 4,
      )
    matchup2pMulti shouldBe matchup2pSingle

    val matchup3pSingle =
      PairedDiceBenchmark.evaluateMatchup(
        label = "3P Latin determinism",
        playerCount = 3,
        candidateSeats = 1,
        candidateFactory = { AdvancedBotStrategy.DEFAULT },
        baselineFactory = { BeginnerBotStrategy },
        pairedDeals = 20,
        seed = 9002L,
        workerCount = 1,
      )
    val matchup3pMulti =
      PairedDiceBenchmark.evaluateMatchup(
        label = "3P Latin determinism",
        playerCount = 3,
        candidateSeats = 1,
        candidateFactory = { AdvancedBotStrategy.DEFAULT },
        baselineFactory = { BeginnerBotStrategy },
        pairedDeals = 20,
        seed = 9002L,
        workerCount = 4,
      )
    matchup3pMulti shouldBe matchup3pSingle

    val soloSingle =
      PairedDiceBenchmark.evaluateSolo(
        strategyFactory = { IntermediateBotStrategy.DEFAULT },
        advancedFactory = { AdvancedBotStrategy.DEFAULT },
        games = 50,
        seed = 9003L,
        workerCount = 1,
      )
    val soloMulti =
      PairedDiceBenchmark.evaluateSolo(
        strategyFactory = { IntermediateBotStrategy.DEFAULT },
        advancedFactory = { AdvancedBotStrategy.DEFAULT },
        games = 50,
        seed = 9003L,
        workerCount = 4,
      )
    soloMulti shouldBe soloSingle
  }

  @Test
  fun soloAndMultiplayerModelStrategiesMatchDirectEvaluatorAndHitOneTurnCache() {
    val soloModel = buildTinySoloModel(seed = 101L)
    val multiModel = buildTinyMultiModel(seed = 202L)

    // 1. SoloModelStrategy parity + cache verification across a complete 13-round game.
    val cachedSolo = SoloModelStrategy(soloModel)
    val directScratch = SoloEvalScratch(soloModel)
    var soloState =
      YahtzeeRules.startNewGame(
        listOf(SetupPlayer("Solo", PlayerType.Bot(BotIntelligence.EXPERT))),
      )
    val diceRng = Random(31415)
    var decisionSeed = 1000L
    var totalSoloDecisions = 0

    while (soloState.phase == GamePhase.PLAYING) {
      soloState = YahtzeeRules.roll(soloState) { diceRng.nextInt(1, 7) }
      while (true) {
        val seed = decisionSeed++
        val player = checkNotNull(soloState.currentPlayer)
        val cachedDecision = cachedSolo.decide(soloState, Random(seed))
        val directDecision =
          ExpertTurnEvaluator.decideSolo(
            dice = soloState.dice,
            held = soloState.held,
            rollCount = soloState.rollCount,
            openMask = YahtzeeDiceMath.openMaskOf(player),
            cappedUpper = YahtzeeDiceMath.cappedUpperOf(player),
            soloModel = soloModel,
            scratch = directScratch,
            random = Random(seed),
          )
        cachedDecision shouldBe directDecision
        totalSoloDecisions += 1

        when (cachedDecision) {
          is BotDecision.HoldAndRoll -> {
            soloState = YahtzeeRules.setHeld(soloState, cachedDecision.targetHeld)
            soloState = YahtzeeRules.roll(soloState) { diceRng.nextInt(1, 7) }
          }
          is BotDecision.Score -> {
            soloState = YahtzeeRules.scoreCategory(soloState, cachedDecision.category)
            break
          }
        }
      }
    }
    totalSoloDecisions shouldBeGreaterThan YahtzeeDiceMath.CATEGORY_COUNT
    cachedSolo.outcomeTableComputations shouldBe YahtzeeDiceMath.CATEGORY_COUNT.toLong()

    // 2. MultiplayerModelStrategy parity + cache verification across a 3-player game.
    val cachedMulti = MultiplayerModelStrategy(soloModel, multiModel)
    val directMultiScratch = MultiplayerEvalScratch(soloModel, multiModel)
    val oppScratch = Array(2) { OpponentSnapshot(0, 0, 0, 0f) }
    var multiState =
      YahtzeeRules.startNewGame(
        listOf(
          SetupPlayer("P1", PlayerType.Bot(BotIntelligence.EXPERT)),
          SetupPlayer("P2", PlayerType.Bot(BotIntelligence.EXPERT)),
          SetupPlayer("P3", PlayerType.Bot(BotIntelligence.EXPERT)),
        ),
      )
    val multiDiceRng = Random(27182)
    var multiDecisionSeed = 5000L
    var totalMultiDecisions = 0
    val totalTurns = 3 * YahtzeeDiceMath.CATEGORY_COUNT

    while (multiState.phase == GamePhase.PLAYING) {
      multiState = YahtzeeRules.roll(multiState) { multiDiceRng.nextInt(1, 7) }
      while (true) {
        val seed = multiDecisionSeed++
        val player = checkNotNull(multiState.currentPlayer)
        var oppIdx = 0
        for (p in multiState.players.indices) {
          if (p == multiState.currentPlayerIndex) continue
          val opp = multiState.players[p]
          val oppMask = YahtzeeDiceMath.openMaskOf(opp)
          val oppUpper = YahtzeeDiceMath.cappedUpperOf(opp)
          val oppSoloRem =
            ExpertTurnEvaluator.predictSoloRemaining(
              soloModel = soloModel,
              openMask = oppMask,
              cappedUpper = oppUpper,
              featureBuf = directMultiScratch.soloFeatureBuf,
              scratchA = directMultiScratch.soloScratchA,
              scratchB = directMultiScratch.soloScratchB,
            )
          oppScratch[oppIdx++] = OpponentSnapshot(oppMask, oppUpper, opp.grandTotal, oppSoloRem)
        }

        val cachedDecision = cachedMulti.decide(multiState, Random(seed))
        val directDecision =
          ExpertTurnEvaluator.decideMultiplayer(
            dice = multiState.dice,
            held = multiState.held,
            rollCount = multiState.rollCount,
            openMask = YahtzeeDiceMath.openMaskOf(player),
            cappedUpper = YahtzeeDiceMath.cappedUpperOf(player),
            grandTotal = player.grandTotal,
            opponents = oppScratch,
            oppCount = 2,
            soloModel = soloModel,
            multiModel = multiModel,
            scratch = directMultiScratch,
            random = Random(seed),
          )
        cachedDecision shouldBe directDecision
        totalMultiDecisions += 1

        when (cachedDecision) {
          is BotDecision.HoldAndRoll -> {
            multiState = YahtzeeRules.setHeld(multiState, cachedDecision.targetHeld)
            multiState = YahtzeeRules.roll(multiState) { multiDiceRng.nextInt(1, 7) }
          }
          is BotDecision.Score -> {
            multiState = YahtzeeRules.scoreCategory(multiState, cachedDecision.category)
            break
          }
        }
      }
    }
    totalMultiDecisions shouldBeGreaterThan totalTurns
    cachedMulti.outcomeTableComputations shouldBeLessThanOrEqual totalTurns.toLong()

    // 3. MultiplayerModelStrategy solo fallback matches SoloModelStrategy bit-for-bit.
    val soloViaMulti =
      PairedDiceBenchmark.evaluateSolo(
        strategyFactory =
          PairedDiceBenchmark.multiplayerModelStrategyFactory(soloModel, multiModel),
        advancedFactory = PairedDiceBenchmark.soloModelStrategyFactory(soloModel),
        games = 5,
        seed = 4242L,
        workerCount = 2,
      )
    soloViaMulti.avgGrandTotal shouldBe soloViaMulti.advancedAvgGrandTotal
  }

  @Test
  fun evaluateSuiteAndProvenanceManifestRoundTripJsonWithTrailingNewline() {
    val soloModel = buildTinySoloModel(seed = 303L)
    val multiModel = buildTinyMultiModel(seed = 404L)

    val suite =
      PairedDiceBenchmark.evaluateSuite(
        soloModel = soloModel,
        multiModel = multiModel,
        soloGames = 4,
        pairedDeals2p = 2,
        pairedDeals3p = 2,
        pairedDeals4p = 2,
        pairedDeals6p = 1,
        seed = 55555L,
        workerCount = 2,
      )

    suite.soloStats.games shouldBe 4
    suite.twoPlayerVsAdvanced.totalGames shouldBe 4
    suite.twoPlayerMultiVsSolo.totalGames shouldBe 4
    suite.threePlayerMultiVsSolo.totalGames shouldBe 6
    suite.fourPlayer2v2VsAdvanced.totalGames shouldBe 4
    suite.fourPlayerMultiVsSolo.totalGames shouldBe 8
    suite.sixPlayerMultiVsSolo.totalGames shouldBe 6

    val manifest =
      ExpertProvenanceManifest(
        soloModelPath = ExpertProvenanceManifest.DEFAULT_SOLO_MODEL_PATH,
        multiplayerModelPath = ExpertProvenanceManifest.DEFAULT_MULTIPLAYER_MODEL_PATH,
        exactDpBaseline =
          ExactDpSummary(
            optimalStartValue = 248.44,
            reachableStates = 413_184,
            solveMillis = 12_345L,
          ),
        soloModel =
          SoloModelSummary(
            sha256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
            bytes = 123_456L,
            parameterCount = soloModel.parameterCount,
            hiddenDims = listOf(128, 128),
            epochs = 80,
            seed = 42L,
            exactPolicyScore = 248.21,
            dpGap = 0.23,
            weightedRmsePoints = 0.41,
            uniformRmsePoints = 0.89,
            bestEpoch = 74,
            trainMillis = 45_000L,
          ),
        multiplayerModel =
          MultiplayerModelSummary(
            sha256 = "fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210",
            bytes = 234_567L,
            parameterCount = multiModel.parameterCount,
            oppEncoderHiddenDims = listOf(64, 32),
            headHiddenDims = listOf(128, 64),
            warmStartGames = 50_000,
            rlIterations = 25,
            gamesPerIteration = 10_000,
            totalGamesSimulated = 300_000L,
            tdLambda = 0.8,
            seed = 1337L,
            bestIteration = 22,
            warmStartBce = 0.342,
            finalBce = 0.318,
            trainMillis = 180_000L,
          ),
        benchmarks = suite,
      )

    val encoded = ExpertProvenanceManifest.encodeJson(manifest)
    encoded.endsWith("\n").shouldBeTrue()
    encoded.endsWith("\n\n").shouldBeFalse()
    encoded shouldContain "\"schemaVersion\": 1"
    encoded shouldContain
      "\"soloModelPath\": \"${ExpertProvenanceManifest.DEFAULT_SOLO_MODEL_PATH}\""

    val decoded = ExpertProvenanceManifest.decodeJson(encoded)
    decoded shouldBe manifest
    ExpertProvenanceManifest.encodeJson(decoded) shouldBe encoded
  }

  @Test
  fun singleDealAndSingleGameHaveZeroStandardErrorAndValidationGuardsRejectInvalidInputs() {
    val singleDeal =
      PairedDiceBenchmark.evaluateMatchup(
        label = "single deal",
        playerCount = 2,
        candidateSeats = 1,
        candidateFactory = { AdvancedBotStrategy.DEFAULT },
        baselineFactory = { IntermediateBotStrategy.DEFAULT },
        pairedDeals = 1,
        seed = 1L,
        workerCount = 2,
      )
    singleDeal.totalGames shouldBe 2
    singleDeal.topHeavyDeltaStdError shouldBe 0.0
    singleDeal.topHeavyZScore shouldBe 0.0

    val singleSolo =
      PairedDiceBenchmark.evaluateSolo(
        strategyFactory = { BeginnerBotStrategy },
        advancedFactory = { AdvancedBotStrategy.DEFAULT },
        games = 1,
        seed = 1L,
        workerCount = 2,
      )
    singleSolo.stdError shouldBe 0.0

    shouldThrow<IllegalArgumentException> {
      PairedDiceBenchmark.evaluateMatchup(
        label = " ",
        playerCount = 2,
        candidateSeats = 1,
        candidateFactory = { BeginnerBotStrategy },
        baselineFactory = { BeginnerBotStrategy },
        pairedDeals = 1,
        seed = 1L,
      )
    }
    shouldThrow<IllegalArgumentException> {
      PairedDiceBenchmark.evaluateMatchup(
        label = "bad players",
        playerCount = 1,
        candidateSeats = 1,
        candidateFactory = { BeginnerBotStrategy },
        baselineFactory = { BeginnerBotStrategy },
        pairedDeals = 1,
        seed = 1L,
      )
    }
    shouldThrow<IllegalArgumentException> {
      PairedDiceBenchmark.evaluateMatchup(
        label = "bad seats",
        playerCount = 4,
        candidateSeats = 4,
        candidateFactory = { BeginnerBotStrategy },
        baselineFactory = { BeginnerBotStrategy },
        pairedDeals = 1,
        seed = 1L,
      )
    }
    shouldThrow<IllegalArgumentException> {
      PairedDiceBenchmark.evaluateSolo(
        strategyFactory = { BeginnerBotStrategy },
        games = 0,
        seed = 1L,
      )
    }

    val wrongSoloModel =
      MlpModel(listOf(DenseLayer(10, 1, FloatArray(10), FloatArray(1), Activation.LINEAR)))
    shouldThrow<IllegalArgumentException> {
      PairedDiceBenchmark.soloModelStrategyFactory(wrongSoloModel)
    }

    shouldThrow<IllegalArgumentException> {
      ExactDpSummary(optimalStartValue = Double.NaN, reachableStates = 1, solveMillis = 0L)
    }
    // bestIteration == -1 is valid (t = 0 zero-residual baseline selected); -2 is rejected.
    MultiplayerModelSummary(
        sha256 = "0".repeat(64),
        bytes = 100L,
        parameterCount = 10,
        oppEncoderHiddenDims = listOf(8),
        headHiddenDims = listOf(8),
        warmStartGames = 10,
        rlIterations = 0,
        gamesPerIteration = 10,
        totalGamesSimulated = 10L,
        tdLambda = 0.85,
        seed = 1L,
        bestIteration = -1,
        warmStartBce = 0.5,
        finalBce = 0.5,
        trainMillis = 10L,
      )
      .bestIteration shouldBe -1
    shouldThrow<IllegalArgumentException> {
      MultiplayerModelSummary(
        sha256 = "0".repeat(64),
        bytes = 100L,
        parameterCount = 10,
        oppEncoderHiddenDims = listOf(8),
        headHiddenDims = listOf(8),
        warmStartGames = 10,
        rlIterations = 0,
        gamesPerIteration = 10,
        totalGamesSimulated = 10L,
        tdLambda = 0.85,
        seed = 1L,
        bestIteration = -2,
        warmStartBce = 0.5,
        finalBce = 0.5,
        trainMillis = 10L,
      )
    }
    shouldThrow<IllegalArgumentException> {
      PairedMatchupMetrics(
        label = "bad tie rate",
        playerCount = 2,
        candidateSeats = 1,
        pairedDeals = 1,
        totalGames = 2,
        seed = 1L,
        candidateWinOrFirstRate = 0.2,
        tieFirstRate = 0.5,
        candidateAvgRank = 1.5,
        baselineAvgRank = 1.5,
        candidateAvgTopHeavy = 0.5,
        baselineAvgTopHeavy = 0.5,
        topHeavyDelta = 0.0,
        topHeavyDeltaStdError = 0.0,
        topHeavyZScore = 0.0,
        candidateAvgScore = 200.0,
        baselineAvgScore = 200.0,
      )
    }
  }

  @Test
  fun parallelWorkerExceptionPropagatesCleanlyAndDrainsPool() {
    val failingStrategy = BotStrategy { _, _ -> error("synthetic worker failure") }

    val ex =
      shouldThrow<IllegalStateException> {
        PairedDiceBenchmark.evaluateMatchup(
          label = "worker failure",
          playerCount = 2,
          candidateSeats = 1,
          candidateFactory = { failingStrategy },
          baselineFactory = { BeginnerBotStrategy },
          pairedDeals = 16,
          seed = 88L,
          workerCount = 4,
        )
      }
    ex.message shouldBe "synthetic worker failure"

    // Confirm stdError calculation matches known paired-difference variance closely for 2P vs
    // Beginner (sanity check on SE scale).
    val sanity =
      PairedDiceBenchmark.evaluateMatchup(
        label = "2P Advanced vs Beginner",
        playerCount = 2,
        candidateSeats = 1,
        candidateFactory = { AdvancedBotStrategy.DEFAULT },
        baselineFactory = { BeginnerBotStrategy },
        pairedDeals = 40,
        seed = 89L,
        workerCount = 4,
      )
    sanity.topHeavyDelta shouldBeGreaterThan 0.4
    sanity.topHeavyZScore.shouldBeWithinPercentageOf(
      sanity.topHeavyDelta / sanity.topHeavyDeltaStdError,
      1e-9,
    )
  }

  @Test
  fun precomputedSoloPredTableStrategiesMatchDirectStrategiesBitForBit() {
    val soloModel = buildTinySoloModel(seed = 505L)
    val multiModel = buildTinyMultiModel(seed = 606L)
    val soloPredTable = precomputeSoloPredTable(soloModel, workerCount = 4)

    // 1. SoloModelStrategy with soloPredTable matches direct SoloModelStrategy bit-for-bit.
    val soloDirect =
      PairedDiceBenchmark.evaluateSolo(
        strategyFactory = PairedDiceBenchmark.soloModelStrategyFactory(soloModel),
        games = 12,
        seed = 7777L,
        workerCount = 2,
      )
    val soloTable =
      PairedDiceBenchmark.evaluateSolo(
        strategyFactory = PairedDiceBenchmark.soloModelStrategyFactory(soloModel, soloPredTable),
        games = 12,
        seed = 7777L,
        workerCount = 2,
      )
    soloTable shouldBe soloDirect

    // 2. MultiplayerModelStrategy solo fallback with soloPredTable matches direct fallback.
    val soloFallbackDirect =
      PairedDiceBenchmark.evaluateSolo(
        strategyFactory =
          PairedDiceBenchmark.multiplayerModelStrategyFactory(soloModel, multiModel),
        games = 8,
        seed = 8888L,
        workerCount = 2,
      )
    val soloFallbackTable =
      PairedDiceBenchmark.evaluateSolo(
        strategyFactory =
          PairedDiceBenchmark.multiplayerModelStrategyFactory(soloModel, multiModel, soloPredTable),
        games = 8,
        seed = 8888L,
        workerCount = 2,
      )
    soloFallbackTable shouldBe soloFallbackDirect

    // 3. Multiplayer matchup with soloPredTable matches direct matchup bit-for-bit.
    val matchupDirect =
      PairedDiceBenchmark.evaluateMatchup(
        label = "3P Multi vs Solo (1v2)",
        playerCount = 3,
        candidateSeats = 1,
        candidateFactory =
          PairedDiceBenchmark.multiplayerModelStrategyFactory(soloModel, multiModel),
        baselineFactory = PairedDiceBenchmark.soloModelStrategyFactory(soloModel),
        pairedDeals = 6,
        seed = 9999L,
        workerCount = 2,
      )
    val matchupTable =
      PairedDiceBenchmark.evaluateMatchup(
        label = "3P Multi vs Solo (1v2)",
        playerCount = 3,
        candidateSeats = 1,
        candidateFactory =
          PairedDiceBenchmark.multiplayerModelStrategyFactory(soloModel, multiModel, soloPredTable),
        baselineFactory = PairedDiceBenchmark.soloModelStrategyFactory(soloModel, soloPredTable),
        pairedDeals = 6,
        seed = 9999L,
        workerCount = 2,
      )
    matchupTable shouldBe matchupDirect

    // 4. evaluateSuite with precomputed table matches evaluateSuite auto-precompute bit-for-bit.
    val suiteAuto =
      PairedDiceBenchmark.evaluateSuite(
        soloModel = soloModel,
        multiModel = multiModel,
        soloGames = 4,
        pairedDeals2p = 2,
        pairedDeals3p = 2,
        pairedDeals4p = 2,
        pairedDeals6p = 1,
        seed = 112233L,
        workerCount = 2,
      )
    val suitePassed =
      PairedDiceBenchmark.evaluateSuite(
        soloModel = soloModel,
        multiModel = multiModel,
        soloGames = 4,
        pairedDeals2p = 2,
        pairedDeals3p = 2,
        pairedDeals4p = 2,
        pairedDeals6p = 1,
        seed = 112233L,
        workerCount = 2,
        soloPredTable = soloPredTable,
      )
    suitePassed shouldBe suiteAuto

    // 5. Invalid soloPredTable length rejected eagerly by factories and strategies.
    shouldThrow<IllegalArgumentException> {
      PairedDiceBenchmark.soloModelStrategyFactory(soloModel, FloatArray(16))
    }
    shouldThrow<IllegalArgumentException> {
      PairedDiceBenchmark.multiplayerModelStrategyFactory(soloModel, multiModel, FloatArray(16))
    }
    shouldThrow<IllegalArgumentException> {
      PairedDiceBenchmark.evaluateSuite(
        soloModel = soloModel,
        multiModel = multiModel,
        soloGames = 1,
        pairedDeals2p = 1,
        pairedDeals3p = 1,
        pairedDeals4p = 1,
        pairedDeals6p = 1,
        soloPredTable = FloatArray(16),
      )
    }
  }

  private fun buildTinySoloModel(seed: Long): MlpModel =
    TrainableMlp.init(
        layerDims = intArrayOf(SoloFeatures.DIM, 8, 1),
        hiddenActivation = Activation.SILU,
        outputActivation = Activation.LINEAR,
        rng = DeterministicRng(seed),
      )
      .toMlpModel()

  private fun buildTinyMultiModel(seed: Long): DeepSetsValueModel =
    TrainableDeepSets.init(
        selfDim = MultiplayerFeatures.SELF_DIM,
        oppDim = MultiplayerFeatures.OPP_DIM,
        globalDim = MultiplayerFeatures.GLOBAL_DIM,
        oppEncoderHiddenDims = intArrayOf(8),
        embDim = 4,
        valueHeadHiddenDims = intArrayOf(8),
        hiddenActivation = Activation.SILU,
        outputActivation = Activation.SIGMOID,
        rng = DeterministicRng(seed),
      )
      .toDeepSetsValueModel()
}
