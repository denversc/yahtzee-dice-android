package com.yahtzeedice.app.bot

import com.yahtzeedice.app.bot.expert.Activation
import com.yahtzeedice.app.bot.expert.DeepSetsValueModel
import com.yahtzeedice.app.bot.expert.DenseLayer
import com.yahtzeedice.app.bot.expert.ExpertModelFormat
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
import com.yahtzeedice.app.engine.PlayerScorecard
import com.yahtzeedice.app.engine.PlayerType
import com.yahtzeedice.app.engine.SetupPlayer
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeGameState
import com.yahtzeedice.app.engine.YahtzeeRules
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.types.shouldBeInstanceOf
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.net.URLClassLoader
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random
import org.junit.Test

class ExpertBotStrategyTest {

  private fun dummySoloModel(
    inDim: Int = SoloFeatures.DIM,
    outDim: Int = 1,
  ): MlpModel =
    MlpModel(
      listOf(
        DenseLayer(
          inDim = inDim,
          outDim = outDim,
          weights = FloatArray(outDim * inDim) { 0.01f },
          biases = FloatArray(outDim) { 0.2f },
          activation = Activation.LINEAR,
        ),
      ),
    )

  private fun dummyMultiModel(
    selfDim: Int = MultiplayerFeatures.SELF_DIM,
    oppDim: Int = MultiplayerFeatures.OPP_DIM,
    globalDim: Int = MultiplayerFeatures.GLOBAL_DIM,
  ): DeepSetsValueModel {
    val embDim = 4
    return DeepSetsValueModel(
      oppEncoder =
        MlpModel(
          listOf(
            DenseLayer(
              inDim = oppDim,
              outDim = embDim,
              weights = FloatArray(embDim * oppDim) { 0.01f },
              biases = FloatArray(embDim),
              activation = Activation.SILU,
            ),
          ),
        ),
      valueHead =
        MlpModel(
          listOf(
            DenseLayer(
              inDim = selfDim + 2 * embDim + globalDim,
              outDim = 1,
              weights = FloatArray(selfDim + 2 * embDim + globalDim) { 0.01f },
              biases = floatArrayOf(0f),
              activation = Activation.SIGMOID,
            ),
          ),
        ),
      selfDim = selfDim,
      oppDim = oppDim,
      globalDim = globalDim,
    )
  }

  private fun loadPackagedSoloModel(): MlpModel =
    requireNotNull(
        ExpertBotStrategy::class
          .java
          .classLoader
          ?.getResourceAsStream(
            ExpertBotStrategy.SOLO_MODEL_RESOURCE_PATH,
          ),
      )
      .use(ExpertModelFormat::readSolo)

  private fun loadPackagedMultiModel(): DeepSetsValueModel =
    requireNotNull(
        ExpertBotStrategy::class
          .java
          .classLoader
          ?.getResourceAsStream(
            ExpertBotStrategy.MULTI_MODEL_RESOURCE_PATH,
          ),
      )
      .use(ExpertModelFormat::readMultiplayer)

  @Test
  fun modelsLoadLazilyAndIndependentlyPerMode() {
    val soloLoads = AtomicInteger(0)
    val multiLoads = AtomicInteger(0)
    val strategy =
      ExpertBotStrategy(
        soloModelLoader = {
          soloLoads.incrementAndGet()
          dummySoloModel()
        },
        multiModelLoader = {
          multiLoads.incrementAndGet()
          dummyMultiModel()
        },
      )

    // Constructing ExpertBotStrategy must not load either model.
    soloLoads.get() shouldBe 0
    multiLoads.get() shouldBe 0

    // Invalid state fails validation before touching either lazy model.
    val invalidState =
      playingState(dice = listOf(1, 2, 3, 4, 5), rollCount = 1).copy(phase = GamePhase.SETUP)
    shouldThrow<IllegalArgumentException> { strategy.decide(invalidState, Random(1)) }
    soloLoads.get() shouldBe 0
    multiLoads.get() shouldBe 0

    // 1-player decisions load ONLY soloModel once; multiModel remains unloaded.
    val soloState1 =
      playingState(
        dice = listOf(2, 3, 4, 5, 6),
        rollCount = 1,
        intelligence = BotIntelligence.EXPERT,
      )
    val soloState2 =
      playingState(
        dice = listOf(1, 1, 3, 4, 5),
        rollCount = 3,
        intelligence = BotIntelligence.EXPERT,
      )
    strategy.decide(soloState1, Random(2))
    soloLoads.get() shouldBe 1
    multiLoads.get() shouldBe 0

    strategy.decide(soloState2, Random(3))
    soloLoads.get() shouldBe 1
    multiLoads.get() shouldBe 0

    // 2-player and 4-player decisions load multiModel once (reusing soloModel).
    val twoPlayerState =
      YahtzeeGameState(
        phase = GamePhase.PLAYING,
        players =
          listOf(
            PlayerScorecard("Expert 1", type = PlayerType.Bot(BotIntelligence.EXPERT)),
            PlayerScorecard("Expert 2", type = PlayerType.Bot(BotIntelligence.EXPERT)),
          ),
        currentPlayerIndex = 0,
        dice = listOf(1, 2, 3, 4, 6),
        held = YahtzeeRules.INITIAL_HELD,
        rollCount = 1,
      )
    strategy.decide(twoPlayerState, Random(4))
    soloLoads.get() shouldBe 1
    multiLoads.get() shouldBe 1

    val fourPlayerState =
      twoPlayerState.copy(
        players =
          List(4) { idx ->
            PlayerScorecard("Bot ${idx + 1}", type = PlayerType.Bot(BotIntelligence.EXPERT))
          },
      )
    strategy.decide(fourPlayerState, Random(5))
    soloLoads.get() shouldBe 1
    multiLoads.get() shouldBe 1
  }

  @Test
  fun validatesModelSchemasResourcePresenceGitLfsPointersAndPlayerCount() {
    val badSoloStrategy =
      ExpertBotStrategy(
        soloModelLoader = { dummySoloModel(inDim = SoloFeatures.DIM - 1, outDim = 1) },
        multiModelLoader = { dummyMultiModel() },
      )
    shouldThrow<IllegalArgumentException> {
      badSoloStrategy.decide(playingState(listOf(1, 2, 3, 4, 5), rollCount = 1), Random(1))
    }

    val badMultiStrategy =
      ExpertBotStrategy(
        soloModelLoader = { dummySoloModel() },
        multiModelLoader = { dummyMultiModel(globalDim = MultiplayerFeatures.GLOBAL_DIM - 1) },
      )
    val twoPlayerState =
      YahtzeeGameState(
        phase = GamePhase.PLAYING,
        players =
          listOf(
            PlayerScorecard("P1", type = PlayerType.Bot(BotIntelligence.EXPERT)),
            PlayerScorecard("P2", type = PlayerType.Bot(BotIntelligence.EXPERT)),
          ),
        currentPlayerIndex = 0,
        dice = listOf(1, 2, 3, 4, 5),
        held = YahtzeeRules.INITIAL_HELD,
        rollCount = 1,
      )
    shouldThrow<IllegalArgumentException> { badMultiStrategy.decide(twoPlayerState, Random(1)) }

    // Missing resource stream throws IllegalStateException with Git LFS hint.
    val missingSolo =
      shouldThrow<IllegalStateException> {
        ExpertBotStrategy.loadSoloModelFromStream(ExpertBotStrategy.SOLO_MODEL_RESOURCE_PATH, null)
      }
    missingSolo.message.orEmpty() shouldContain ExpertBotStrategy.SOLO_MODEL_RESOURCE_PATH
    missingSolo.message.orEmpty() shouldContain "git lfs pull"

    val missingMulti =
      shouldThrow<IllegalStateException> {
        ExpertBotStrategy.loadMultiModelFromStream(
          ExpertBotStrategy.MULTI_MODEL_RESOURCE_PATH,
          null,
        )
      }
    missingMulti.message.orEmpty() shouldContain ExpertBotStrategy.MULTI_MODEL_RESOURCE_PATH
    missingMulti.message.orEmpty() shouldContain "git lfs pull"

    // Git LFS pointer stream throws IllegalStateException with Git LFS hint and closes stream.
    val lfsPointerBytes =
      "version https://git-lfs.github.com/spec/v1\noid sha256:827a9123\nsize 169016\n"
        .toByteArray(Charsets.US_ASCII)
    var closed = false
    val trackingStream =
      object : InputStream() {
        private val delegate = ByteArrayInputStream(lfsPointerBytes)

        override fun read(): Int = delegate.read()

        override fun read(b: ByteArray, off: Int, len: Int): Int = delegate.read(b, off, len)

        override fun close() {
          closed = true
          delegate.close()
        }
      }
    val lfsErr =
      shouldThrow<IllegalStateException> {
        ExpertBotStrategy.loadSoloModelFromStream(
          ExpertBotStrategy.SOLO_MODEL_RESOURCE_PATH,
          trackingStream,
        )
      }
    closed.shouldBeTrue()
    lfsErr.message.orEmpty() shouldContain "Git LFS pointer"
    lfsErr.message.orEmpty() shouldContain "git lfs pull"

    // More than MAX_PLAYERS (6) players is rejected cleanly.
    val sevenPlayers =
      twoPlayerState.copy(
        players =
          List(YahtzeeRules.MAX_PLAYERS + 1) { idx ->
            PlayerScorecard("P${idx + 1}", type = PlayerType.Bot(BotIntelligence.EXPERT))
          },
      )
    shouldThrow<IllegalArgumentException> {
      ExpertBotStrategy.DEFAULT.decide(sevenPlayers, Random(1))
    }
  }

  @Test
  fun cachedTurnDecisionsMatchUncachedEvaluatorBitForBitAcross1P2P4PAnd6P() {
    val soloModel = loadPackagedSoloModel()
    val multiModel = loadPackagedMultiModel()
    val uncachedSoloScratch = SoloEvalScratch(soloModel)
    val uncachedMultiScratch = MultiplayerEvalScratch(soloModel, multiModel)
    val strategy = ExpertBotStrategy.DEFAULT

    for (playerCount in listOf(1, 2, 4, 6)) {
      val players =
        List(playerCount) { idx ->
          SetupPlayer("Expert ${idx + 1}", PlayerType.Bot(BotIntelligence.EXPERT))
        }
      var state = YahtzeeRules.startNewGame(players)
      val rollRng = Random(10_000 + playerCount * 97)
      var turnsPlayed = 0
      var multiRollTurnsObserved = 0

      while (state.phase == GamePhase.PLAYING) {
        state = YahtzeeRules.roll(state) { rollRng.nextInt(1, 7) }
        val computationsBeforeTurn = strategy.outcomeTableComputationsOnCurrentThread()
        var rollsInTurn = 0
        var turnDone = false

        while (!turnDone) {
          rollsInTurn += 1
          val decisionSeed = (playerCount * 1_000_000) + (turnsPlayed * 10) + rollsInTurn
          val actual = strategy.decide(state, Random(decisionSeed))

          val player = requireNotNull(state.currentPlayer)
          val openMask = YahtzeeDiceMath.openMaskOf(player)
          val cappedUpper = YahtzeeDiceMath.cappedUpperOf(player)
          val expected =
            if (playerCount == 1) {
              ExpertTurnEvaluator.decideSolo(
                dice = state.dice,
                held = state.held,
                rollCount = state.rollCount,
                openMask = openMask,
                cappedUpper = cappedUpper,
                soloModel = soloModel,
                scratch = uncachedSoloScratch,
                random = Random(decisionSeed),
              )
            } else {
              val oppCount = playerCount - 1
              val opponents =
                Array(oppCount) { OpponentSnapshot(0, 0, 0, 0f) }
                  .also { arr ->
                    var oppIdx = 0
                    for (p in 0 until playerCount) {
                      if (p == state.currentPlayerIndex) continue
                      val opp = state.players[p]
                      val oppMask = YahtzeeDiceMath.openMaskOf(opp)
                      val oppUpper = YahtzeeDiceMath.cappedUpperOf(opp)
                      val oppRem =
                        ExpertTurnEvaluator.predictSoloRemaining(
                          soloModel = soloModel,
                          openMask = oppMask,
                          cappedUpper = oppUpper,
                          featureBuf = uncachedMultiScratch.soloFeatureBuf,
                          scratchA = uncachedMultiScratch.soloScratchA,
                          scratchB = uncachedMultiScratch.soloScratchB,
                        )
                      arr[oppIdx] = OpponentSnapshot(oppMask, oppUpper, opp.grandTotal, oppRem)
                      oppIdx += 1
                    }
                  }
              ExpertTurnEvaluator.decideMultiplayer(
                dice = state.dice,
                held = state.held,
                rollCount = state.rollCount,
                openMask = openMask,
                cappedUpper = cappedUpper,
                grandTotal = player.grandTotal,
                opponents = opponents,
                oppCount = oppCount,
                soloModel = soloModel,
                multiModel = multiModel,
                scratch = uncachedMultiScratch,
                random = Random(decisionSeed),
              )
            }

          when (expected) {
            is BotDecision.HoldAndRoll -> {
              val actualHold = actual.shouldBeInstanceOf<BotDecision.HoldAndRoll>()
              actualHold.targetHeld shouldBe expected.targetHeld
            }
            is BotDecision.Score -> {
              val actualScore = actual.shouldBeInstanceOf<BotDecision.Score>()
              actualScore.category shouldBe expected.category
            }
          }

          when (actual) {
            is BotDecision.HoldAndRoll -> {
              state = YahtzeeRules.setHeld(state, actual.targetHeld)
              state = YahtzeeRules.roll(state) { rollRng.nextInt(1, 7) }
            }
            is BotDecision.Score -> {
              state = YahtzeeRules.scoreCategory(state, actual.category)
              turnDone = true
            }
          }
        }

        // Regardless of whether the turn took 1, 2, or 3 rolls, the outcome table is computed at
        // most once for that turn (exact 1 computation on every distinct board state).
        val deltaComputations =
          strategy.outcomeTableComputationsOnCurrentThread() - computationsBeforeTurn
        deltaComputations shouldBe 1L
        if (rollsInTurn >= 2) {
          multiRollTurnsObserved += 1
        }
        turnsPlayed += 1
      }

      turnsPlayed shouldBe playerCount * YahtzeeCategory.entries.size
      (multiRollTurnsObserved > 0).shouldBeTrue()
    }
  }

  @Test
  fun full1PAnd2PGamesEmitIntentsOnEveryHoldAndElevatedSuspensePacing() {
    val strategy = ExpertBotStrategy.DEFAULT
    for (playerCount in listOf(1, 2)) {
      val players =
        List(playerCount) { idx ->
          SetupPlayer("Expert ${idx + 1}", PlayerType.Bot(BotIntelligence.EXPERT))
        }
      var decisionsChecked = 0
      var nonNullIntents = 0
      var elevatedPacingCount = 0
      val inspectingStrategy = BotStrategy { state, rng ->
        val decision = strategy.decide(state, rng)
        if (decision is BotDecision.HoldAndRoll) {
          decision.intent.shouldNotBeNull()
        }
        if (decision.intent != null) nonNullIntents += 1
        if (decision.pacing > BotDecisionPacing.ROUTINE) elevatedPacingCount += 1
        decisionsChecked += 1
        decision
      }
      val result = simulateBotGame(players, Random(777 + playerCount)) { inspectingStrategy }
      result.finalState.phase shouldBe GamePhase.GAME_OVER
      (decisionsChecked >= playerCount * YahtzeeCategory.entries.size).shouldBeTrue()
      (nonNullIntents > 0).shouldBeTrue()
      (elevatedPacingCount > 0).shouldBeTrue()
    }
  }

  @Test
  fun realWeightsImmediatelyScoreYahtzeeAndLargeStraightOnRoll1() {
    val strategy = ExpertBotStrategy.DEFAULT

    // 1P and 2P: Yahtzee [6, 6, 6, 6, 6] on Roll 1 when open -> immediate YAHTZEE (50).
    val soloYahtzee =
      playingState(
        dice = listOf(6, 6, 6, 6, 6),
        rollCount = 1,
        intelligence = BotIntelligence.EXPERT,
      )
    strategy.decide(soloYahtzee, Random(11)) shouldBe
      BotDecision.Score(YahtzeeCategory.YAHTZEE, BotDecisionPacing.PEAK, BotIntent.ScoreYahtzee)

    val twoPlayerYahtzee =
      YahtzeeGameState(
        phase = GamePhase.PLAYING,
        players =
          listOf(
            PlayerScorecard("Expert", type = PlayerType.Bot(BotIntelligence.EXPERT)),
            PlayerScorecard("Opp", type = PlayerType.Human),
          ),
        currentPlayerIndex = 0,
        dice = listOf(6, 6, 6, 6, 6),
        held = YahtzeeRules.INITIAL_HELD,
        rollCount = 1,
      )
    strategy.decide(twoPlayerYahtzee, Random(12)) shouldBe
      BotDecision.Score(YahtzeeCategory.YAHTZEE, BotDecisionPacing.PEAK, BotIntent.ScoreYahtzee)

    // 1P and 2P: Large Straight [2, 3, 4, 5, 6] on Roll 1 when open -> immediate LARGE_STRAIGHT.
    val soloLargeStraight =
      playingState(
        dice = listOf(2, 3, 4, 5, 6),
        rollCount = 1,
        intelligence = BotIntelligence.EXPERT,
      )
    strategy.decide(soloLargeStraight, Random(13)) shouldBe
      BotDecision.Score(
        YahtzeeCategory.LARGE_STRAIGHT,
        BotDecisionPacing.HIGH,
        BotIntent.ScoreLargeStraight,
      )

    val twoPlayerLargeStraight = twoPlayerYahtzee.copy(dice = listOf(2, 3, 4, 5, 6))
    strategy.decide(twoPlayerLargeStraight, Random(14)) shouldBe
      BotDecision.Score(
        YahtzeeCategory.LARGE_STRAIGHT,
        BotDecisionPacing.HIGH,
        BotIntent.ScoreLargeStraight,
      )
  }

  @Test
  fun realWeightsRound13TwoPlayerLocksGuaranteedWinAndBreaksFullHouseWhenTrailingBy28() {
    val strategy = ExpertBotStrategy.DEFAULT

    // Helper: 12-box scorecard with upper bonus already clinched (upperTotal = 98) and
    // grandTotal = 200, leaving only CHANCE open.
    val chanceOnlyAt200 =
      mapOf(
        YahtzeeCategory.ONES to 3,
        YahtzeeCategory.TWOS to 6,
        YahtzeeCategory.THREES to 9,
        YahtzeeCategory.FOURS to 12,
        YahtzeeCategory.FIVES to 15,
        YahtzeeCategory.SIXES to 18,
        YahtzeeCategory.THREE_OF_A_KIND to 18,
        YahtzeeCategory.FOUR_OF_A_KIND to 19,
        YahtzeeCategory.FULL_HOUSE to 25,
        YahtzeeCategory.SMALL_STRAIGHT to 0,
        YahtzeeCategory.LARGE_STRAIGHT to 40,
        YahtzeeCategory.YAHTZEE to 0,
      )
    val oppCompleteAt215 = chanceOnlyAt200 + (YahtzeeCategory.CHANCE to 15)

    // 1. Locks a guaranteed 1-point win immediately on Roll 1 instead of rerolling:
    //    Expert has 200 + Roll 1 [4, 4, 3, 3, 2] (Chance = 16) -> 216 > 215 (guaranteed win).
    val lockOnePointWinState =
      YahtzeeGameState(
        phase = GamePhase.PLAYING,
        players =
          listOf(
            PlayerScorecard(
              name = "Expert",
              scores = chanceOnlyAt200,
              type = PlayerType.Bot(BotIntelligence.EXPERT),
            ),
            PlayerScorecard(name = "Opp", scores = oppCompleteAt215, type = PlayerType.Human),
          ),
        currentPlayerIndex = 0,
        dice = listOf(4, 4, 3, 3, 2),
        held = YahtzeeRules.INITIAL_HELD,
        rollCount = 1,
      )
    lockOnePointWinState.players[0].grandTotal shouldBe 200
    lockOnePointWinState.players[1].grandTotal shouldBe 215
    lockOnePointWinState.players[1].isComplete shouldBe true
    strategy.decide(lockOnePointWinState, Random(21)) shouldBe
      BotDecision.Score(YahtzeeCategory.CHANCE, BotDecisionPacing.PEAK, BotIntent.SealWin)

    // 2. Round 13 (allOpponentsComplete) trailing by 28 with SIXES open and Full House [6,6,6,2,2]:
    //    Expert has grandTotal = 200 (upperSubtotal = 65 -> bonus already clinched), Opp complete
    //    at 228. Scoring Sixes = 18 loses (218 < 228); only five 6s (30 -> 230 > 228) wins.
    //    Must break [6, 6, 6, 2, 2] and hold [6, 6, 6].
    val sixesOnlyAt200 =
      mapOf(
        YahtzeeCategory.ONES to 4,
        YahtzeeCategory.TWOS to 8,
        YahtzeeCategory.THREES to 12,
        YahtzeeCategory.FOURS to 16,
        YahtzeeCategory.FIVES to 25,
        YahtzeeCategory.THREE_OF_A_KIND to 15,
        YahtzeeCategory.FOUR_OF_A_KIND to 20,
        YahtzeeCategory.FULL_HOUSE to 25,
        YahtzeeCategory.SMALL_STRAIGHT to 0,
        YahtzeeCategory.LARGE_STRAIGHT to 40,
        YahtzeeCategory.YAHTZEE to 0,
        YahtzeeCategory.CHANCE to 0,
      )
    val oppCompleteAt228 = chanceOnlyAt200 + (YahtzeeCategory.CHANCE to 28)
    val round13SixesTrailing28 =
      YahtzeeGameState(
        phase = GamePhase.PLAYING,
        players =
          listOf(
            PlayerScorecard(
              name = "Expert",
              scores = sixesOnlyAt200,
              type = PlayerType.Bot(BotIntelligence.EXPERT),
            ),
            PlayerScorecard(name = "Opp", scores = oppCompleteAt228, type = PlayerType.Human),
          ),
        currentPlayerIndex = 0,
        dice = listOf(6, 6, 6, 2, 2),
        held = YahtzeeRules.INITIAL_HELD,
        rollCount = 1,
      )
    round13SixesTrailing28.players[0].grandTotal shouldBe 200
    round13SixesTrailing28.players[1].grandTotal shouldBe 228
    val breakR13Decision =
      strategy
        .decide(round13SixesTrailing28, Random(22))
        .shouldBeInstanceOf<BotDecision.HoldAndRoll>()
    breakR13Decision.targetHeld shouldBe listOf(true, true, true, false, false)

    // 3. Also when both FULL_HOUSE (25) and SIXES are open on Roll 1 [6, 6, 6, 2, 2] while
    //    trailing by 28 (Expert at 172 with upperSubtotal = 42, needing 21 in Sixes for +35 bonus,
    //    Opp at 200 with 1 open category): Expert breaks the made Full House (25) and holds
    //    [6, 6, 6] to chase 24 + 35 = 59 in Sixes!
    val fhAndSixesOpenAt172 =
      mapOf(
        YahtzeeCategory.ONES to 2,
        YahtzeeCategory.TWOS to 6,
        YahtzeeCategory.THREES to 9,
        YahtzeeCategory.FOURS to 10,
        YahtzeeCategory.FIVES to 15,
        YahtzeeCategory.THREE_OF_A_KIND to 20,
        YahtzeeCategory.FOUR_OF_A_KIND to 20,
        YahtzeeCategory.SMALL_STRAIGHT to 30,
        YahtzeeCategory.LARGE_STRAIGHT to 40,
        YahtzeeCategory.YAHTZEE to 0,
        YahtzeeCategory.CHANCE to 20,
      )
    val trailing28WithFhOpen =
      YahtzeeGameState(
        phase = GamePhase.PLAYING,
        players =
          listOf(
            PlayerScorecard(
              name = "Expert",
              scores = fhAndSixesOpenAt172,
              type = PlayerType.Bot(BotIntelligence.EXPERT),
            ),
            PlayerScorecard(name = "Opp", scores = chanceOnlyAt200, type = PlayerType.Human),
          ),
        currentPlayerIndex = 0,
        dice = listOf(6, 6, 6, 2, 2),
        held = YahtzeeRules.INITIAL_HELD,
        rollCount = 1,
      )
    trailing28WithFhOpen.players[0].grandTotal shouldBe 172
    trailing28WithFhOpen.players[1].grandTotal shouldBe 200
    val breakFhDecision =
      strategy
        .decide(trailing28WithFhOpen, Random(23))
        .shouldBeInstanceOf<BotDecision.HoldAndRoll>()
    breakFhDecision.targetHeld shouldBe listOf(true, true, true, false, false)
    breakFhDecision.pacing shouldBe BotDecisionPacing.HIGH
    breakFhDecision.intent shouldBe BotIntent.BreakFullHouse(6)
  }

  @Test
  fun realWeightsRound13ThreePlayerPlaysForSecondPlaceWhenFirstIsUnreachable() {
    val strategy = ExpertBotStrategy.DEFAULT

    val expertChanceOnlyAt200 =
      mapOf(
        YahtzeeCategory.ONES to 3,
        YahtzeeCategory.TWOS to 6,
        YahtzeeCategory.THREES to 9,
        YahtzeeCategory.FOURS to 12,
        YahtzeeCategory.FIVES to 15,
        YahtzeeCategory.SIXES to 18,
        YahtzeeCategory.THREE_OF_A_KIND to 18,
        YahtzeeCategory.FOUR_OF_A_KIND to 19,
        YahtzeeCategory.FULL_HOUSE to 25,
        YahtzeeCategory.SMALL_STRAIGHT to 0,
        YahtzeeCategory.LARGE_STRAIGHT to 40,
        YahtzeeCategory.YAHTZEE to 0,
      )
    val leaderCompleteAt290 =
      mapOf(
        YahtzeeCategory.ONES to 4,
        YahtzeeCategory.TWOS to 8,
        YahtzeeCategory.THREES to 12,
        YahtzeeCategory.FOURS to 16,
        YahtzeeCategory.FIVES to 20,
        YahtzeeCategory.SIXES to 24,
        YahtzeeCategory.THREE_OF_A_KIND to 25,
        YahtzeeCategory.FOUR_OF_A_KIND to 26,
        YahtzeeCategory.FULL_HOUSE to 25,
        YahtzeeCategory.SMALL_STRAIGHT to 30,
        YahtzeeCategory.LARGE_STRAIGHT to 40,
        YahtzeeCategory.YAHTZEE to 0,
        YahtzeeCategory.CHANCE to 25,
      )
    val secondOppCompleteAt215 = expertChanceOnlyAt200 + (YahtzeeCategory.CHANCE to 15)

    // 1st place (290) is mathematically unreachable (max possible = 230).
    // Case A: Roll 1 [4, 4, 3, 3, 2] (Chance = 16 -> 216 > 215) guarantees outright 2nd place ->
    // locks CHANCE immediately on Roll 1 instead of rerolling!
    val lockSecondState =
      YahtzeeGameState(
        phase = GamePhase.PLAYING,
        players =
          listOf(
            PlayerScorecard(
              name = "Expert",
              scores = expertChanceOnlyAt200,
              type = PlayerType.Bot(BotIntelligence.EXPERT),
            ),
            PlayerScorecard(name = "Leader", scores = leaderCompleteAt290, type = PlayerType.Human),
            PlayerScorecard(
              name = "Rival",
              scores = secondOppCompleteAt215,
              type = PlayerType.Human,
            ),
          ),
        currentPlayerIndex = 0,
        dice = listOf(4, 4, 3, 3, 2),
        held = YahtzeeRules.INITIAL_HELD,
        rollCount = 1,
      )
    lockSecondState.players[0].grandTotal shouldBe 200
    lockSecondState.players[1].grandTotal shouldBe 290
    lockSecondState.players[2].grandTotal shouldBe 215
    strategy.decide(lockSecondState, Random(31)) shouldBe
      BotDecision.Score(YahtzeeCategory.CHANCE, BotDecisionPacing.MODERATE, BotIntent.ProtectLead)

    // Case B: Roll 1 [6, 6, 1, 1, 1] (Chance = 15 -> 215 == 215, tie for 2nd/3rd) -> refuses to
    // settle for a tie and holds [6, 6] to push for outright 2nd place over 3rd!
    val chaseSecondState = lockSecondState.copy(dice = listOf(6, 6, 1, 1, 1))
    val chaseSecondDecision =
      strategy.decide(chaseSecondState, Random(32)).shouldBeInstanceOf<BotDecision.HoldAndRoll>()
    chaseSecondDecision.targetHeld shouldBe listOf(true, true, false, false, false)
  }

  @Test
  fun concurrentMultiThreadedGamesMatchSingleThreadedResultsIdentically() {
    val strategy = ExpertBotStrategy.DEFAULT
    val soloPlayers = listOf(SetupPlayer("Expert 1", PlayerType.Bot(BotIntelligence.EXPERT)))
    val twoPlayers =
      listOf(
        SetupPlayer("Expert 1", PlayerType.Bot(BotIntelligence.EXPERT)),
        SetupPlayer("Expert 2", PlayerType.Bot(BotIntelligence.EXPERT)),
      )

    data class GameSpec(val players: List<SetupPlayer>, val seed: Int)

    val specs =
      listOf(
        GameSpec(soloPlayers, 101),
        GameSpec(twoPlayers, 202),
        GameSpec(soloPlayers, 303),
        GameSpec(twoPlayers, 404),
        GameSpec(soloPlayers, 505),
        GameSpec(twoPlayers, 606),
        GameSpec(soloPlayers, 707),
        GameSpec(twoPlayers, 808),
      )

    fun runSpec(spec: GameSpec): Pair<List<Int>, List<BotDecision>> {
      val decisions = mutableListOf<BotDecision>()
      val recording = BotStrategy { state, rng ->
        strategy.decide(state, rng).also(decisions::add)
      }
      val result = simulateBotGame(spec.players, Random(spec.seed)) { recording }
      return result.finalState.players.map { it.grandTotal } to decisions
    }

    val expectedResults = specs.map(::runSpec)

    val threadCount = 4
    val executor = Executors.newFixedThreadPool(threadCount)
    try {
      val readyLatch = CountDownLatch(threadCount)
      val startLatch = CountDownLatch(1)
      val futures =
        (0 until threadCount).map { workerIdx ->
          executor.submit(
            Callable {
              readyLatch.countDown()
              startLatch.await()
              listOf(
                workerIdx to runSpec(specs[workerIdx]),
                (workerIdx + threadCount) to runSpec(specs[workerIdx + threadCount]),
              )
            },
          )
        }
      readyLatch.await()
      startLatch.countDown()

      val concurrentResults = Array<Pair<List<Int>, List<BotDecision>>?>(specs.size) { null }
      for (future in futures) {
        for ((specIdx, outcome) in future.get()) {
          concurrentResults[specIdx] = outcome
        }
      }

      for (i in specs.indices) {
        concurrentResults[i] shouldBe expectedResults[i]
      }
    } finally {
      executor.shutdownNow()
    }
  }

  @Test
  fun counterfactualComputationsRemainZeroOnFastPathsEarlyGameAndSoloModelPlusBoardSkip() {
    val soloModel = loadPackagedSoloModel()
    val multiModel = loadPackagedMultiModel()
    fun newStrategy(): ExpertBotStrategy = ExpertBotStrategy({ soloModel }, { multiModel })

    // 1. Fast paths (JackpotFirst, HandPriority, BreakFullHouse, fast ChaseUpperBonus): both
    //    solo and clinched counterfactual counters stay 0.
    val fastPathStrategy = newStrategy()
    val yahtzeeAndChanceOpen =
      mapOf(
        YahtzeeCategory.ONES to 3,
        YahtzeeCategory.TWOS to 6,
        YahtzeeCategory.THREES to 9,
        YahtzeeCategory.FOURS to 12,
        YahtzeeCategory.FIVES to 15,
        YahtzeeCategory.SIXES to 18,
        YahtzeeCategory.THREE_OF_A_KIND to 20,
        YahtzeeCategory.FOUR_OF_A_KIND to 20,
        YahtzeeCategory.FULL_HOUSE to 25,
        YahtzeeCategory.SMALL_STRAIGHT to 30,
        YahtzeeCategory.LARGE_STRAIGHT to 40,
      )
    val oppBehindBy8 = yahtzeeAndChanceOpen + (YahtzeeCategory.FOUR_OF_A_KIND to 12)
    val oppAheadBy10 = yahtzeeAndChanceOpen + (YahtzeeCategory.FOUR_OF_A_KIND to 30)

    val fastPathStates =
      listOf(
        // 1P Yahtzee jackpot (Level 1 ScoreYahtzee)
        playingState(
          dice = listOf(6, 6, 6, 6, 6),
          rollCount = 1,
          intelligence = BotIntelligence.EXPERT,
        ),
        // 1P 3-sixes fast-path ChaseUpperBonus(6) (held >= 3 skips clinched counterfactual)
        playingState(
          dice = listOf(6, 6, 6, 2, 1),
          rollCount = 1,
          intelligence = BotIntelligence.EXPERT,
        ),
        // 2P late-game PROTECT_LEAD Yahtzee jackpot (Level 1 outranks Level 8 ModelPlusBoard)
        YahtzeeGameState(
          phase = GamePhase.PLAYING,
          players =
            listOf(
              PlayerScorecard(
                name = "Expert",
                scores = yahtzeeAndChanceOpen,
                type = PlayerType.Bot(BotIntelligence.EXPERT),
              ),
              PlayerScorecard(name = "Opp", scores = oppBehindBy8, type = PlayerType.Human),
            ),
          currentPlayerIndex = 0,
          dice = listOf(6, 6, 6, 6, 6),
          held = YahtzeeRules.INITIAL_HELD,
          rollCount = 1,
        ),
        // 2P late-game COMEBACK_SWING 4-of-a-kind (Level 2 HandPriority ChaseYahtzee outranks L4)
        YahtzeeGameState(
          phase = GamePhase.PLAYING,
          players =
            listOf(
              PlayerScorecard(
                name = "Expert",
                scores = yahtzeeAndChanceOpen,
                type = PlayerType.Bot(BotIntelligence.EXPERT),
              ),
              PlayerScorecard(name = "Opp", scores = oppAheadBy10, type = PlayerType.Human),
            ),
          currentPlayerIndex = 0,
          dice = listOf(6, 6, 6, 6, 2),
          held = YahtzeeRules.INITIAL_HELD,
          rollCount = 1,
        ),
        // 2P late-game BreakFullHouse(6) (Level 1 outranks Level 4 ModelPlusBoard & Level 5)
        YahtzeeGameState(
          phase = GamePhase.PLAYING,
          players =
            listOf(
              PlayerScorecard(
                name = "Expert",
                scores =
                  mapOf(
                    YahtzeeCategory.ONES to 2,
                    YahtzeeCategory.TWOS to 6,
                    YahtzeeCategory.THREES to 9,
                    YahtzeeCategory.FOURS to 10,
                    YahtzeeCategory.FIVES to 15,
                    YahtzeeCategory.THREE_OF_A_KIND to 20,
                    YahtzeeCategory.FOUR_OF_A_KIND to 20,
                    YahtzeeCategory.SMALL_STRAIGHT to 30,
                    YahtzeeCategory.LARGE_STRAIGHT to 40,
                    YahtzeeCategory.YAHTZEE to 0,
                    YahtzeeCategory.CHANCE to 20,
                  ),
                type = PlayerType.Bot(BotIntelligence.EXPERT),
              ),
              PlayerScorecard(
                name = "Opp",
                scores =
                  mapOf(
                    YahtzeeCategory.ONES to 3,
                    YahtzeeCategory.TWOS to 6,
                    YahtzeeCategory.THREES to 9,
                    YahtzeeCategory.FOURS to 12,
                    YahtzeeCategory.FIVES to 15,
                    YahtzeeCategory.SIXES to 18,
                    YahtzeeCategory.THREE_OF_A_KIND to 18,
                    YahtzeeCategory.FOUR_OF_A_KIND to 19,
                    YahtzeeCategory.FULL_HOUSE to 25,
                    YahtzeeCategory.SMALL_STRAIGHT to 0,
                    YahtzeeCategory.LARGE_STRAIGHT to 40,
                    YahtzeeCategory.YAHTZEE to 0,
                  ),
                type = PlayerType.Human,
              ),
            ),
          currentPlayerIndex = 0,
          dice = listOf(6, 6, 6, 2, 2),
          held = YahtzeeRules.INITIAL_HELD,
          rollCount = 1,
        ),
      )

    for ((idx, state) in fastPathStates.withIndex()) {
      val actual = fastPathStrategy.decide(state, Random(500 + idx))
      val expected = newStrategy().decide(state, Random(500 + idx))
      actual shouldBe expected
      fastPathStrategy.soloCounterfactualComputationsOnCurrentThread() shouldBe 0L
      fastPathStrategy.clinchedCounterfactualComputationsOnCurrentThread() shouldBe 0L
    }

    // 2. Full 1P game: soloCounterfactualComputations stays 0 across every turn and decision
    //    (1P skips ModelPlusBoard and reuses the primary solo outcome table directly).
    val soloStrategy = newStrategy()
    val soloPlayers = listOf(SetupPlayer("Expert 1", PlayerType.Bot(BotIntelligence.EXPERT)))
    var soloDecisions = 0
    val soloResult =
      simulateBotGame(soloPlayers, Random(2027)) {
        BotStrategy { state, rng ->
          val seed = rng.nextInt()
          val actual = soloStrategy.decide(state, Random(seed))
          val expected = newStrategy().decide(state, Random(seed))
          actual shouldBe expected
          soloStrategy.soloCounterfactualComputationsOnCurrentThread() shouldBe 0L
          soloDecisions += 1
          actual
        }
      }
    soloResult.finalState.phase shouldBe GamePhase.GAME_OVER
    (soloDecisions >= YahtzeeCategory.entries.size).shouldBeTrue()
    soloStrategy.soloCounterfactualComputationsOnCurrentThread() shouldBe 0L

    // 3. Early-game 2P rounds (openCount > 4, Rounds 1–9): soloCounterfactualComputations stays 0
    //    throughout all early-game turns for both seats.
    val twoPlayerStrategy = newStrategy()
    val twoPlayers =
      listOf(
        SetupPlayer("Expert 1", PlayerType.Bot(BotIntelligence.EXPERT)),
        SetupPlayer("Expert 2", PlayerType.Bot(BotIntelligence.EXPERT)),
      )
    var earlyGameTwoPlayerDecisions = 0
    val twoPlayerResult =
      simulateBotGame(twoPlayers, Random(2028)) {
        BotStrategy { state, rng ->
          val openCount = requireNotNull(state.currentPlayer).openCategories.size
          val decision = twoPlayerStrategy.decide(state, rng)
          if (openCount > 4) {
            twoPlayerStrategy.soloCounterfactualComputationsOnCurrentThread() shouldBe 0L
            earlyGameTwoPlayerDecisions += 1
          }
          decision
        }
      }
    twoPlayerResult.finalState.phase shouldBe GamePhase.GAME_OVER
    (earlyGameTwoPlayerDecisions >= 2 * 9).shouldBeTrue()
  }

  @Test
  fun counterfactualTablesComputeOnceAndReuseAcrossRollsOfSameTurn() {
    val soloModel = loadPackagedSoloModel()
    val multiModel = loadPackagedMultiModel()
    fun newStrategy(): ExpertBotStrategy = ExpertBotStrategy({ soloModel }, { multiModel })

    // 1. ModelPlusBoard (V_solo): 2P late-game PROTECT_LEAD with upper bonus already clinched
    //    (upperSubtotal = 66, open = {SIXES, CHANCE}). Every roll (Roll 1 hold, Roll 2 hold, Roll
    //    3 score) genuinely queries V_solo on an uncached instance, yet a single cached strategy
    //    computes V_solo exactly once and reuses it across Rolls 1 -> 2 -> 3.
    val clinchedSixesChanceScores =
      mapOf(
        YahtzeeCategory.ONES to 5,
        YahtzeeCategory.TWOS to 10,
        YahtzeeCategory.THREES to 15,
        YahtzeeCategory.FOURS to 16,
        YahtzeeCategory.FIVES to 20,
        YahtzeeCategory.THREE_OF_A_KIND to 20,
        YahtzeeCategory.FOUR_OF_A_KIND to 20,
        YahtzeeCategory.FULL_HOUSE to 25,
        YahtzeeCategory.SMALL_STRAIGHT to 30,
        YahtzeeCategory.LARGE_STRAIGHT to 40,
        YahtzeeCategory.YAHTZEE to 0,
      )
    val oppSameOpenBehind8 = clinchedSixesChanceScores + (YahtzeeCategory.FOUR_OF_A_KIND to 12)
    val protectPlayers =
      listOf(
        PlayerScorecard(
          name = "Expert",
          scores = clinchedSixesChanceScores,
          type = PlayerType.Bot(BotIntelligence.EXPERT),
        ),
        PlayerScorecard(name = "Opp", scores = oppSameOpenBehind8, type = PlayerType.Human),
      )

    val modelBoardStrategy = newStrategy()
    val protectR1State =
      YahtzeeGameState(
        phase = GamePhase.PLAYING,
        players = protectPlayers,
        currentPlayerIndex = 0,
        dice = listOf(6, 6, 1, 2, 4),
        held = YahtzeeRules.INITIAL_HELD,
        rollCount = 1,
      )
    BotScoreboardAnalyzer.analyze(protectR1State).mode shouldBe ScoreboardMode.PROTECT_LEAD

    val freshR1 = newStrategy()
    val expectedR1 = freshR1.decide(protectR1State, Random(601))
    val expectedR1Hold = expectedR1.shouldBeInstanceOf<BotDecision.HoldAndRoll>()
    freshR1.soloCounterfactualComputationsOnCurrentThread() shouldBe 1L
    freshR1.clinchedCounterfactualComputationsOnCurrentThread() shouldBe 0L

    modelBoardStrategy.decide(protectR1State, Random(601)) shouldBe expectedR1
    modelBoardStrategy.outcomeTableComputationsOnCurrentThread() shouldBe 1L
    modelBoardStrategy.soloCounterfactualComputationsOnCurrentThread() shouldBe 1L
    modelBoardStrategy.clinchedCounterfactualComputationsOnCurrentThread() shouldBe 0L

    val protectR2State =
      protectR1State.copy(
        dice = listOf(6, 6, 1, 3, 4),
        held = expectedR1Hold.targetHeld,
        rollCount = 2,
      )
    val freshR2 = newStrategy()
    val expectedR2 = freshR2.decide(protectR2State, Random(602))
    val expectedR2Hold = expectedR2.shouldBeInstanceOf<BotDecision.HoldAndRoll>()
    freshR2.soloCounterfactualComputationsOnCurrentThread() shouldBe 1L
    freshR2.clinchedCounterfactualComputationsOnCurrentThread() shouldBe 0L

    modelBoardStrategy.decide(protectR2State, Random(602)) shouldBe expectedR2
    modelBoardStrategy.outcomeTableComputationsOnCurrentThread() shouldBe 1L
    modelBoardStrategy.soloCounterfactualComputationsOnCurrentThread() shouldBe 1L
    modelBoardStrategy.clinchedCounterfactualComputationsOnCurrentThread() shouldBe 0L

    val protectR3State =
      protectR2State.copy(
        dice = listOf(6, 6, 5, 4, 3),
        held = expectedR2Hold.targetHeld,
        rollCount = 3,
      )
    val freshR3 = newStrategy()
    val expectedR3 = freshR3.decide(protectR3State, Random(603))
    expectedR3.shouldBeInstanceOf<BotDecision.Score>()
    freshR3.soloCounterfactualComputationsOnCurrentThread() shouldBe 1L
    freshR3.clinchedCounterfactualComputationsOnCurrentThread() shouldBe 0L

    modelBoardStrategy.decide(protectR3State, Random(603)) shouldBe expectedR3
    modelBoardStrategy.outcomeTableComputationsOnCurrentThread() shouldBe 1L
    modelBoardStrategy.soloCounterfactualComputationsOnCurrentThread() shouldBe 1L
    modelBoardStrategy.clinchedCounterfactualComputationsOnCurrentThread() shouldBe 0L

    // 2. HybridBonus (V_solo(openMask, 63)): 1P state at par (upperSubtotal = 51, parDelta = 0,
    //    open = {FOURS, CHANCE}). Roll 1 and Roll 2 holding [4, 4] each trigger the lazy clinched
    //    counterfactual on an uncached strategy, yet the cached strategy computes it once and
    //    reuses it across Rolls 1 -> 2 -> 3 while keeping solo counterfactual at 0.
    val atParFoursChanceScores =
      mapOf(
        YahtzeeCategory.ONES to 3,
        YahtzeeCategory.TWOS to 6,
        YahtzeeCategory.THREES to 9,
        YahtzeeCategory.FIVES to 15,
        YahtzeeCategory.SIXES to 18,
        YahtzeeCategory.THREE_OF_A_KIND to 20,
        YahtzeeCategory.FOUR_OF_A_KIND to 20,
        YahtzeeCategory.FULL_HOUSE to 25,
        YahtzeeCategory.SMALL_STRAIGHT to 30,
        YahtzeeCategory.LARGE_STRAIGHT to 40,
        YahtzeeCategory.YAHTZEE to 0,
      )
    val hybridBonusStrategy = newStrategy()
    val soloBonusR1 =
      YahtzeeGameState(
        phase = GamePhase.PLAYING,
        players =
          listOf(
            PlayerScorecard(
              name = "Expert",
              scores = atParFoursChanceScores,
              type = PlayerType.Bot(BotIntelligence.EXPERT),
            ),
          ),
        currentPlayerIndex = 0,
        dice = listOf(4, 4, 1, 2, 6),
        held = YahtzeeRules.INITIAL_HELD,
        rollCount = 1,
      )
    val freshBonusR1 = newStrategy()
    val expectedBonusR1 = freshBonusR1.decide(soloBonusR1, Random(701))
    val expectedBonusR1Hold = expectedBonusR1.shouldBeInstanceOf<BotDecision.HoldAndRoll>()
    freshBonusR1.soloCounterfactualComputationsOnCurrentThread() shouldBe 0L
    freshBonusR1.clinchedCounterfactualComputationsOnCurrentThread() shouldBe 1L

    hybridBonusStrategy.decide(soloBonusR1, Random(701)) shouldBe expectedBonusR1
    hybridBonusStrategy.outcomeTableComputationsOnCurrentThread() shouldBe 1L
    hybridBonusStrategy.soloCounterfactualComputationsOnCurrentThread() shouldBe 0L
    hybridBonusStrategy.clinchedCounterfactualComputationsOnCurrentThread() shouldBe 1L

    val soloBonusR2 =
      soloBonusR1.copy(
        dice = listOf(4, 4, 1, 3, 5),
        held = expectedBonusR1Hold.targetHeld,
        rollCount = 2,
      )
    val freshBonusR2 = newStrategy()
    val expectedBonusR2 = freshBonusR2.decide(soloBonusR2, Random(702))
    val expectedBonusR2Hold = expectedBonusR2.shouldBeInstanceOf<BotDecision.HoldAndRoll>()
    freshBonusR2.soloCounterfactualComputationsOnCurrentThread() shouldBe 0L
    freshBonusR2.clinchedCounterfactualComputationsOnCurrentThread() shouldBe 1L

    hybridBonusStrategy.decide(soloBonusR2, Random(702)) shouldBe expectedBonusR2
    hybridBonusStrategy.outcomeTableComputationsOnCurrentThread() shouldBe 1L
    hybridBonusStrategy.soloCounterfactualComputationsOnCurrentThread() shouldBe 0L
    hybridBonusStrategy.clinchedCounterfactualComputationsOnCurrentThread() shouldBe 1L

    val soloBonusR3 =
      soloBonusR2.copy(
        dice = listOf(4, 4, 2, 3, 5),
        held = expectedBonusR2Hold.targetHeld,
        rollCount = 3,
      )
    val expectedBonusR3 = newStrategy().decide(soloBonusR3, Random(703))
    expectedBonusR3.shouldBeInstanceOf<BotDecision.Score>()

    hybridBonusStrategy.decide(soloBonusR3, Random(703)) shouldBe expectedBonusR3
    hybridBonusStrategy.outcomeTableComputationsOnCurrentThread() shouldBe 1L
    hybridBonusStrategy.soloCounterfactualComputationsOnCurrentThread() shouldBe 0L
    hybridBonusStrategy.clinchedCounterfactualComputationsOnCurrentThread() shouldBe 1L
  }

  @Test
  fun counterfactualCachesInvalidateCleanlyAcrossTurnChangeSeatChangeAnd1P2PSwitch() {
    val soloModel = loadPackagedSoloModel()
    val multiModel = loadPackagedMultiModel()
    fun newStrategy(): ExpertBotStrategy = ExpertBotStrategy({ soloModel }, { multiModel })

    val strategy = newStrategy()

    // Base scorecards at upper par (parDelta = 0) so holding [4, 4] reaches HybridBonus
    // clinched counterfactual whenever ModelPlusBoard does not short-circuit.
    val turnAScores =
      mapOf(
        YahtzeeCategory.ONES to 3,
        YahtzeeCategory.TWOS to 6,
        YahtzeeCategory.THREES to 9,
        YahtzeeCategory.FIVES to 15,
        YahtzeeCategory.THREE_OF_A_KIND to 20,
        YahtzeeCategory.FOUR_OF_A_KIND to 20,
        YahtzeeCategory.FULL_HOUSE to 25,
        YahtzeeCategory.SMALL_STRAIGHT to 30,
        YahtzeeCategory.LARGE_STRAIGHT to 40,
        YahtzeeCategory.YAHTZEE to 0,
      ) // open = {FOURS, SIXES, CHANCE}, upperSubtotal = 33, parDelta = 0
    val turnAOppScores = turnAScores + (YahtzeeCategory.FOUR_OF_A_KIND to 12) // 8 pts behind

    val turnBScores = turnAScores + (YahtzeeCategory.SIXES to 18) // open = {FOURS, CHANCE}
    // Give Seat 1 a distinct openMask ({FIVES, CHANCE}, upperSubtotal = 48, parDelta = 0) while
    // trailing Seat 0 by 8 projected points so Seat 0 is PROTECT_LEAD and Seat 1 is COMEBACK_SWING
    // and stale counterfactual tables from Seat 0 would be invalid for Seat 1's categories.
    val turnBSeat1Scores =
      mapOf(
        YahtzeeCategory.ONES to 3,
        YahtzeeCategory.TWOS to 6,
        YahtzeeCategory.THREES to 9,
        YahtzeeCategory.FOURS to 12,
        YahtzeeCategory.SIXES to 18,
        YahtzeeCategory.THREE_OF_A_KIND to 20,
        YahtzeeCategory.FOUR_OF_A_KIND to 13,
        YahtzeeCategory.FULL_HOUSE to 25,
        YahtzeeCategory.SMALL_STRAIGHT to 30,
        YahtzeeCategory.LARGE_STRAIGHT to 40,
        YahtzeeCategory.YAHTZEE to 0,
      ) // open = {FIVES, CHANCE}, upperSubtotal = 48, parDelta = 0

    var expectedOutcomeCount = 0L
    var expectedSoloCfCount = 0L
    var expectedClinchedCfCount = 0L

    fun assertStep(
      state: YahtzeeGameState,
      seed: Int,
      expectCacheMiss: Boolean,
      expectSoloCfOnFresh: Boolean? = null,
      expectClinchedCfOnFresh: Boolean? = null,
    ): BotDecision {
      val fresh = newStrategy()
      val uncachedDecision = fresh.decide(state, Random(seed))
      val freshSoloCf = fresh.soloCounterfactualComputationsOnCurrentThread()
      val freshClinchedCf = fresh.clinchedCounterfactualComputationsOnCurrentThread()
      if (expectSoloCfOnFresh != null) {
        freshSoloCf shouldBe if (expectSoloCfOnFresh) 1L else 0L
      }
      if (expectClinchedCfOnFresh != null) {
        freshClinchedCf shouldBe if (expectClinchedCfOnFresh) 1L else 0L
      }

      val cachedDecision = strategy.decide(state, Random(seed))
      // Full BotDecision equality verifies exact targetHeld/category, pacing, and intent parity.
      cachedDecision shouldBe uncachedDecision

      if (expectCacheMiss) {
        expectedOutcomeCount += 1L
        expectedSoloCfCount += freshSoloCf
        expectedClinchedCfCount += freshClinchedCf
      }
      strategy.outcomeTableComputationsOnCurrentThread() shouldBe expectedOutcomeCount
      strategy.soloCounterfactualComputationsOnCurrentThread() shouldBe expectedSoloCfCount
      strategy.clinchedCounterfactualComputationsOnCurrentThread() shouldBe expectedClinchedCfCount
      return cachedDecision
    }

    // 1. Initial 2P Turn A (Seat 0, PROTECT_LEAD, open = {FOURS, SIXES, CHANCE}):
    //    Roll 1 populates primary, V_solo, and V_solo(openMask, 63); Roll 2 reuses all three.
    val turnAR1 =
      YahtzeeGameState(
        phase = GamePhase.PLAYING,
        players =
          listOf(
            PlayerScorecard(
              name = "Expert 0",
              scores = turnAScores,
              type = PlayerType.Bot(BotIntelligence.EXPERT),
            ),
            PlayerScorecard(
              name = "Expert 1",
              scores = turnAOppScores,
              type = PlayerType.Bot(BotIntelligence.EXPERT),
            ),
          ),
        currentPlayerIndex = 0,
        dice = listOf(4, 4, 1, 2, 5),
        held = YahtzeeRules.INITIAL_HELD,
        rollCount = 1,
      )
    BotScoreboardAnalyzer.analyze(turnAR1).mode shouldBe ScoreboardMode.PROTECT_LEAD
    val turnAR1Hold =
      assertStep(
          state = turnAR1,
          seed = 801,
          expectCacheMiss = true,
          expectSoloCfOnFresh = true,
          expectClinchedCfOnFresh = true,
        )
        .shouldBeInstanceOf<BotDecision.HoldAndRoll>()
    assertStep(
      state =
        turnAR1.copy(dice = listOf(4, 4, 1, 3, 5), held = turnAR1Hold.targetHeld, rollCount = 2),
      seed = 802,
      expectCacheMiss = false,
      expectSoloCfOnFresh = true,
      expectClinchedCfOnFresh = true,
    )

    // 2. Turn change (same Seat 0, same 2P, scorecard advances to Turn B: open = {FOURS, CHANCE}):
    //    Must invalidate primary + both counterfactual caches and recompute on Roll 1, then reuse
    //    on Roll 2.
    val turnBPlayers =
      listOf(
        PlayerScorecard(
          name = "Expert 0",
          scores = turnBScores,
          type = PlayerType.Bot(BotIntelligence.EXPERT),
        ),
        PlayerScorecard(
          name = "Expert 1",
          scores = turnBSeat1Scores,
          type = PlayerType.Bot(BotIntelligence.EXPERT),
        ),
      )
    val turnBR1 =
      YahtzeeGameState(
        phase = GamePhase.PLAYING,
        players = turnBPlayers,
        currentPlayerIndex = 0,
        dice = listOf(4, 4, 1, 2, 6),
        held = YahtzeeRules.INITIAL_HELD,
        rollCount = 1,
      )
    BotScoreboardAnalyzer.analyze(turnBR1).mode shouldBe ScoreboardMode.PROTECT_LEAD
    val turnBR1Hold =
      assertStep(
          state = turnBR1,
          seed = 803,
          expectCacheMiss = true,
          expectSoloCfOnFresh = true,
          expectClinchedCfOnFresh = true,
        )
        .shouldBeInstanceOf<BotDecision.HoldAndRoll>()
    assertStep(
      state =
        turnBR1.copy(dice = listOf(4, 4, 1, 3, 5), held = turnBR1Hold.targetHeld, rollCount = 2),
      seed = 804,
      expectCacheMiss = false,
      expectSoloCfOnFresh = true,
      expectClinchedCfOnFresh = true,
    )

    // 3. Seat change (exact same 2P players list, currentPlayerIndex 0 -> 1 where Seat 1 has a
    //    distinct openMask {FIVES, CHANCE} and trails Seat 0 -> COMEBACK_SWING): must invalidate
    //    and recompute on Roll 1, then reuse on Roll 2.
    val seat1R1 = turnBR1.copy(currentPlayerIndex = 1, dice = listOf(5, 5, 1, 2, 6), rollCount = 1)
    BotScoreboardAnalyzer.analyze(seat1R1).mode shouldBe ScoreboardMode.COMEBACK_SWING
    val seat1R1Hold =
      assertStep(
          state = seat1R1,
          seed = 805,
          expectCacheMiss = true,
          expectSoloCfOnFresh = true,
        )
        .shouldBeInstanceOf<BotDecision.HoldAndRoll>()
    assertStep(
      state =
        seat1R1.copy(dice = listOf(5, 5, 1, 3, 6), held = seat1R1Hold.targetHeld, rollCount = 2),
      seed = 806,
      expectCacheMiss = false,
      expectSoloCfOnFresh = true,
    )

    // Return to Seat 0 in 2P before the 2P -> 1P switch so Player 0's scorecard, openMask,
    // cappedUpper, grandTotal, and currentPlayerIndex == 0 are identical across the 2P <-> 1P
    // boundary (only playerCount & isMultiplayer change!).
    assertStep(
      state = turnBR1,
      seed = 807,
      expectCacheMiss = true,
      expectSoloCfOnFresh = true,
      expectClinchedCfOnFresh = true,
    )

    // 4. 2P -> 1P switch on the same thread with identical Player 0 scorecard & seat 0:
    //    Primary and clinched counterfactual MUST invalidate & recompute; solo counterfactual
    //    MUST NOT increment in 1P! Roll 2 reuses the 1P caches.
    val soloSwitchR1 =
      YahtzeeGameState(
        phase = GamePhase.PLAYING,
        players = listOf(turnBPlayers[0]),
        currentPlayerIndex = 0,
        dice = listOf(4, 4, 1, 2, 6),
        held = YahtzeeRules.INITIAL_HELD,
        rollCount = 1,
      )
    val soloSwitchR1Hold =
      assertStep(
          state = soloSwitchR1,
          seed = 808,
          expectCacheMiss = true,
          expectSoloCfOnFresh = false,
          expectClinchedCfOnFresh = true,
        )
        .shouldBeInstanceOf<BotDecision.HoldAndRoll>()
    assertStep(
      state =
        soloSwitchR1.copy(
          dice = listOf(4, 4, 1, 3, 5),
          held = soloSwitchR1Hold.targetHeld,
          rollCount = 2,
        ),
      seed = 809,
      expectCacheMiss = false,
      expectSoloCfOnFresh = false,
      expectClinchedCfOnFresh = true,
    )

    // 5. 1P -> 2P switch right back on the same thread with identical Player 0 scorecard & seat 0:
    //    Primary, V_solo, and V_solo(openMask, 63) MUST all invalidate & recompute on Roll 1,
    //    then reuse cleanly on Roll 2, with exact (pacing, intent) parity against fresh instances.
    val backTo2pR1Hold =
      assertStep(
          state = turnBR1,
          seed = 810,
          expectCacheMiss = true,
          expectSoloCfOnFresh = true,
          expectClinchedCfOnFresh = true,
        )
        .shouldBeInstanceOf<BotDecision.HoldAndRoll>()
    assertStep(
      state =
        turnBR1.copy(
          dice = listOf(4, 4, 1, 3, 5),
          held = backTo2pR1Hold.targetHeld,
          rollCount = 2,
        ),
      seed = 811,
      expectCacheMiss = false,
      expectSoloCfOnFresh = true,
      expectClinchedCfOnFresh = true,
    )

    // 6. Mode flip with diverging decision/pacing/intent on identical active scorecard & dice:
    //    3P Round 13 ProtectLead early-stop (Score CHANCE, MODERATE, ProtectLead; soloCf = 1) ->
    //    1P on exact same scorecard & dice (HoldAndRoll; soloCf = 0) -> back to 3P (ProtectLead).
    val chanceOnlyAt200 =
      mapOf(
        YahtzeeCategory.ONES to 3,
        YahtzeeCategory.TWOS to 6,
        YahtzeeCategory.THREES to 9,
        YahtzeeCategory.FOURS to 12,
        YahtzeeCategory.FIVES to 15,
        YahtzeeCategory.SIXES to 18,
        YahtzeeCategory.THREE_OF_A_KIND to 18,
        YahtzeeCategory.FOUR_OF_A_KIND to 19,
        YahtzeeCategory.FULL_HOUSE to 25,
        YahtzeeCategory.SMALL_STRAIGHT to 0,
        YahtzeeCategory.LARGE_STRAIGHT to 40,
        YahtzeeCategory.YAHTZEE to 0,
      )
    val leaderCompleteAt290 =
      mapOf(
        YahtzeeCategory.ONES to 4,
        YahtzeeCategory.TWOS to 8,
        YahtzeeCategory.THREES to 12,
        YahtzeeCategory.FOURS to 16,
        YahtzeeCategory.FIVES to 20,
        YahtzeeCategory.SIXES to 24,
        YahtzeeCategory.THREE_OF_A_KIND to 25,
        YahtzeeCategory.FOUR_OF_A_KIND to 26,
        YahtzeeCategory.FULL_HOUSE to 25,
        YahtzeeCategory.SMALL_STRAIGHT to 30,
        YahtzeeCategory.LARGE_STRAIGHT to 40,
        YahtzeeCategory.YAHTZEE to 0,
        YahtzeeCategory.CHANCE to 25,
      )
    val rivalCompleteAt215 = chanceOnlyAt200 + (YahtzeeCategory.CHANCE to 15)
    val expertChanceCard =
      PlayerScorecard(
        name = "Expert",
        scores = chanceOnlyAt200,
        type = PlayerType.Bot(BotIntelligence.EXPERT),
      )
    val multiProtectStopState =
      YahtzeeGameState(
        phase = GamePhase.PLAYING,
        players =
          listOf(
            expertChanceCard,
            PlayerScorecard(name = "Leader", scores = leaderCompleteAt290, type = PlayerType.Human),
            PlayerScorecard(name = "Rival", scores = rivalCompleteAt215, type = PlayerType.Human),
          ),
        currentPlayerIndex = 0,
        dice = listOf(4, 4, 3, 3, 2),
        held = YahtzeeRules.INITIAL_HELD,
        rollCount = 1,
      )
    val soloSameCardState = multiProtectStopState.copy(players = listOf(expertChanceCard))

    assertStep(
      state = multiProtectStopState,
      seed = 812,
      expectCacheMiss = true,
      expectSoloCfOnFresh = true,
      expectClinchedCfOnFresh = false,
    ) shouldBe
      BotDecision.Score(YahtzeeCategory.CHANCE, BotDecisionPacing.MODERATE, BotIntent.ProtectLead)

    assertStep(
        state = soloSameCardState,
        seed = 813,
        expectCacheMiss = true,
        expectSoloCfOnFresh = false,
        expectClinchedCfOnFresh = false,
      )
      .shouldBeInstanceOf<BotDecision.HoldAndRoll>()

    assertStep(
      state = multiProtectStopState,
      seed = 814,
      expectCacheMiss = true,
      expectSoloCfOnFresh = true,
      expectClinchedCfOnFresh = false,
    ) shouldBe
      BotDecision.Score(YahtzeeCategory.CHANCE, BotDecisionPacing.MODERATE, BotIntent.ProtectLead)
  }

  @Test
  fun initializingDefaultInstanceDoesNotTouchDiceMathOrExpertModels() {
    val botClassesUrl = ExpertBotStrategy::class.java.protectionDomain.codeSource.location
    val forbiddenPrefixes =
      listOf(
        YahtzeeDiceMath::class.java.name,
        OpponentSnapshot::class.java.name,
        SoloFeatures::class.java.name,
        MultiplayerFeatures::class.java.name,
        ExpertModelFormat::class.java.name,
        ExpertTurnEvaluator::class.java.name,
        ExpertDecisionAnnotator::class.java.name,
      )
    val loadedBotClasses = mutableSetOf<String>()

    val isolatedLoader =
      object : URLClassLoader(arrayOf(botClassesUrl), ExpertBotStrategy::class.java.classLoader) {
        override fun loadClass(name: String, resolve: Boolean): Class<*> {
          if (name.startsWith("com.yahtzeedice.app.bot.")) {
            loadedBotClasses.add(name)
            for (forbidden in forbiddenPrefixes) {
              if (name == forbidden || name.startsWith("$forbidden$")) {
                throw AssertionError(
                  "ExpertBotStrategy initialization must not touch $name synchronously",
                )
              }
            }
            val alreadyLoaded = findLoadedClass(name)
            val clazz = alreadyLoaded ?: findClass(name)
            if (resolve) {
              resolveClass(clazz)
            }
            return clazz
          }
          return super.loadClass(name, resolve)
        }
      }

    isolatedLoader.use { loader ->
      val strategyClass = Class.forName(ExpertBotStrategy::class.java.name, true, loader)
      val companion = strategyClass.getField("Companion").get(null).shouldNotBeNull()
      val defaultInstance = companion.javaClass.getMethod("getDEFAULT").invoke(companion)
      defaultInstance.shouldNotBeNull()
      strategyClass.getDeclaredConstructor().newInstance().shouldNotBeNull()
    }

    (ExpertBotStrategy::class.java.name in loadedBotClasses).shouldBeTrue()
  }
}
