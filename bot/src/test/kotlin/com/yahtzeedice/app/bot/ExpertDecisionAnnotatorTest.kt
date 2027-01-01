package com.yahtzeedice.app.bot

import com.yahtzeedice.app.bot.expert.ExpertTurnEvaluator
import com.yahtzeedice.app.bot.expert.ExpertTurnScratch
import com.yahtzeedice.app.bot.expert.OpponentSnapshot
import com.yahtzeedice.app.bot.expert.YahtzeeDiceMath
import com.yahtzeedice.app.engine.BotIntelligence
import com.yahtzeedice.app.engine.GamePhase
import com.yahtzeedice.app.engine.PlayerScorecard
import com.yahtzeedice.app.engine.PlayerType
import com.yahtzeedice.app.engine.SetupPlayer
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeGameState
import com.yahtzeedice.app.engine.YahtzeeRules
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlin.random.Random
import org.junit.Test

class ExpertDecisionAnnotatorTest {

  private fun expertCard(
    name: String = "Expert",
    scores: Map<YahtzeeCategory, Int> = emptyMap(),
    type: PlayerType = PlayerType.Bot(BotIntelligence.EXPERT),
  ): PlayerScorecard = PlayerScorecard(name = name, scores = scores, type = type)

  private fun gameState(
    players: List<PlayerScorecard>,
    dice: List<Int>,
    rollCount: Int,
    currentPlayerIndex: Int = 0,
    held: List<Boolean> = YahtzeeRules.INITIAL_HELD,
  ): YahtzeeGameState =
    YahtzeeGameState(
      phase = GamePhase.PLAYING,
      players = players,
      currentPlayerIndex = currentPlayerIndex,
      dice = dice,
      held = held,
      rollCount = rollCount,
    )

  /** Builds a complete 13-box scorecard with exact [grandTotal]. */
  private fun completeCardAt(
    grandTotal: Int,
    name: String = "Opponent",
  ): PlayerScorecard {
    require(grandTotal in 0..375) { "grandTotal must be in 0..375, got $grandTotal" }
    val scores = LinkedHashMap<YahtzeeCategory, Int>()
    var remaining = grandTotal
    // Use upper bonus (+35) when grandTotal >= 98 so we can easily cover totals up to 375.
    if (remaining >= 98) {
      scores[YahtzeeCategory.ONES] = 3
      scores[YahtzeeCategory.TWOS] = 6
      scores[YahtzeeCategory.THREES] = 9
      scores[YahtzeeCategory.FOURS] = 12
      scores[YahtzeeCategory.FIVES] = 15
      scores[YahtzeeCategory.SIXES] = 18
      remaining -= 98
    } else {
      for (cat in YahtzeeCategory.upperCategories) {
        scores[cat] = 0
      }
    }
    val lowerCaps =
      listOf(
        YahtzeeCategory.YAHTZEE to 50,
        YahtzeeCategory.LARGE_STRAIGHT to 40,
        YahtzeeCategory.SMALL_STRAIGHT to 30,
        YahtzeeCategory.FULL_HOUSE to 25,
        YahtzeeCategory.THREE_OF_A_KIND to 30,
        YahtzeeCategory.FOUR_OF_A_KIND to 30,
        YahtzeeCategory.CHANCE to 30,
      )
    for ((cat, cap) in lowerCaps) {
      val assign =
        when (cat) {
          YahtzeeCategory.YAHTZEE,
          YahtzeeCategory.LARGE_STRAIGHT,
          YahtzeeCategory.SMALL_STRAIGHT,
          YahtzeeCategory.FULL_HOUSE -> if (remaining >= cap) cap else 0
          else -> remaining.coerceAtMost(cap)
        }
      scores[cat] = assign
      remaining -= assign
    }
    // Distribute any leftover points into upper categories (which already exceed 63).
    if (remaining > 0) {
      val extras =
        listOf(
          YahtzeeCategory.SIXES to 12,
          YahtzeeCategory.FIVES to 10,
          YahtzeeCategory.FOURS to 8,
          YahtzeeCategory.THREES to 6,
          YahtzeeCategory.TWOS to 4,
          YahtzeeCategory.ONES to 2,
        )
      for ((cat, room) in extras) {
        val add = remaining.coerceAtMost(room)
        scores[cat] = scores.getValue(cat) + add
        remaining -= add
      }
    }
    val card = PlayerScorecard(name = name, scores = scores, type = PlayerType.Human)
    card.isComplete shouldBe true
    card.grandTotal shouldBe grandTotal
    return card
  }

  /**
   * Builds a 12-box scorecard with only [openCategory] open, optional [upperSubtotal] (default 63
   * so upper bonus is clinched), and exact [grandTotal].
   */
  private fun singleOpenCard(
    openCategory: YahtzeeCategory,
    grandTotal: Int,
    upperSubtotal: Int = 63,
    name: String = "Expert",
  ): PlayerScorecard {
    val scores = LinkedHashMap<YahtzeeCategory, Int>()
    val closedUppers = YahtzeeCategory.upperCategories.filter { it != openCategory }
    var upperLeft = upperSubtotal
    for (cat in closedUppers) {
      val maxForCat = 5 * requireNotNull(cat.faceValue)
      val pts = upperLeft.coerceAtMost(maxForCat)
      scores[cat] = pts
      upperLeft -= pts
    }
    require(upperLeft == 0) { "Could not allocate upperSubtotal=$upperSubtotal into $closedUppers" }

    val bonus = if (upperSubtotal >= YahtzeeRules.UPPER_BONUS_THRESHOLD) 35 else 0
    var lowerLeft = grandTotal - upperSubtotal - bonus
    require(lowerLeft >= 0) {
      "grandTotal=$grandTotal smaller than upperSubtotal+bonus=${upperSubtotal + bonus}"
    }
    val lowerOrder =
      listOf(
        YahtzeeCategory.YAHTZEE,
        YahtzeeCategory.LARGE_STRAIGHT,
        YahtzeeCategory.SMALL_STRAIGHT,
        YahtzeeCategory.FULL_HOUSE,
        YahtzeeCategory.THREE_OF_A_KIND,
        YahtzeeCategory.FOUR_OF_A_KIND,
        YahtzeeCategory.CHANCE,
      )
    val closedLowers = lowerOrder.filter { it != openCategory }
    for (cat in closedLowers) {
      val pts =
        when (cat) {
          YahtzeeCategory.YAHTZEE -> if (lowerLeft >= 50) 50 else 0
          YahtzeeCategory.LARGE_STRAIGHT -> if (lowerLeft >= 40) 40 else 0
          YahtzeeCategory.SMALL_STRAIGHT -> if (lowerLeft >= 30) 30 else 0
          YahtzeeCategory.FULL_HOUSE -> if (lowerLeft >= 25) 25 else 0
          else -> lowerLeft.coerceAtMost(30)
        }
      scores[cat] = pts
      lowerLeft -= pts
    }
    require(lowerLeft == 0) {
      "Could not allocate remaining lower points ($lowerLeft) for grandTotal=$grandTotal"
    }
    val card =
      PlayerScorecard(
        name = name,
        scores = scores,
        type = PlayerType.Bot(BotIntelligence.EXPERT),
      )
    card.openCategories shouldBe listOf(openCategory)
    card.upperSubtotal shouldBe upperSubtotal
    card.grandTotal shouldBe grandTotal
    return card
  }

  private fun outcomeTable(
    defaultValue: Float = 0f,
    configure: (FloatArray) -> Unit = {},
  ): FloatArray =
    FloatArray(YahtzeeDiceMath.CATEGORY_COUNT * YahtzeeDiceMath.MAX_SCORE_SLOTS) { defaultValue }
      .apply(configure)

  private fun FloatArray.setOutcome(
    category: YahtzeeCategory,
    score: Int,
    value: Float,
  ) {
    val slot = YahtzeeDiceMath.categoryAchievableScores(category.ordinal).indexOf(score)
    require(slot >= 0) { "Score $score is not achievable in $category" }
    this[category.ordinal * YahtzeeDiceMath.MAX_SCORE_SLOTS + slot] = value
  }

  private fun terminalOutcomesFor(state: YahtzeeGameState): FloatArray {
    val current = requireNotNull(state.currentPlayer)
    val opps =
      state.players.indices
        .filter { it != state.currentPlayerIndex }
        .map { idx ->
          val opp = state.players[idx]
          OpponentSnapshot(
            openMask = YahtzeeDiceMath.openMaskOf(opp),
            cappedUpper = YahtzeeDiceMath.cappedUpperOf(opp),
            grandTotal = opp.grandTotal,
            soloExpectedRemaining = 0f,
          )
        }
        .toTypedArray()
    val out = outcomeTable()
    return ExpertTurnEvaluator.multiplayerOutcomeTable(
      openMask = YahtzeeDiceMath.openMaskOf(current),
      cappedUpper = YahtzeeDiceMath.cappedUpperOf(current),
      grandTotal = current.grandTotal,
      opponents = opps,
      oppCount = opps.size,
      outcomeValues = out,
      soloAfterstateValue = { _, _ -> error("Terminal Round 13 must not query solo model") },
      multiAfterstateUtility = { _, _, _, _ ->
        error("Terminal Round 13 must not query multi model")
      },
    )
  }

  private fun annotateScoreDirect(
    state: YahtzeeGameState,
    category: YahtzeeCategory,
    primaryOutcomeValues: FloatArray = outcomeTable(),
    soloOutcomeValues: (() -> FloatArray)? = null,
  ): BotDecision.Score {
    val context = validateTurnContext(state)
    val openMask = YahtzeeDiceMath.openMaskOf(context.player)
    return ExpertDecisionAnnotator.annotateScore(
      state = state,
      context = context,
      decision = BotDecision.Score(category),
      openMask = openMask,
      primaryOutcomeValues = primaryOutcomeValues,
      counterfactualScratch = {
        if (soloOutcomeValues == null) {
          throw AssertionError("counterfactualScratch must not be invoked")
        }
        ExpertTurnScratch()
      },
      soloOutcomeValues =
        soloOutcomeValues ?: { throw AssertionError("soloOutcomeValues must not be invoked") },
    )
  }

  private fun annotateHoldDirect(
    state: YahtzeeGameState,
    targetHeld: List<Boolean>,
    cappedUpperOverride: Int? = null,
    soloOutcomeValues: (() -> FloatArray)? = null,
    clinchedSoloOutcomeValues: (() -> FloatArray)? = null,
  ): BotDecision.HoldAndRoll {
    val context = validateTurnContext(state)
    val openMask = YahtzeeDiceMath.openMaskOf(context.player)
    val cappedUpper = cappedUpperOverride ?: YahtzeeDiceMath.cappedUpperOf(context.player)
    return ExpertDecisionAnnotator.annotateHold(
      state = state,
      context = context,
      decision = BotDecision.HoldAndRoll(targetHeld),
      openMask = openMask,
      cappedUpper = cappedUpper,
      counterfactualScratch = {
        if (soloOutcomeValues == null && clinchedSoloOutcomeValues == null) {
          throw AssertionError("counterfactualScratch must not be invoked")
        }
        ExpertTurnScratch()
      },
      soloOutcomeValues =
        soloOutcomeValues ?: { throw AssertionError("soloOutcomeValues must not be invoked") },
      clinchedSoloOutcomeValues =
        clinchedSoloOutcomeValues
          ?: {
            throw AssertionError("clinchedSoloOutcomeValues must not be invoked")
          },
    )
  }

  /**
   * Builds a 2-player late-game state (only [SIXES] and [CHANCE] open, upper bonus already clinched
   * at 63) configured to land cleanly in [ScoreboardMode.PROTECT_LEAD],
   * [ScoreboardMode.COMEBACK_SWING], or [ScoreboardMode.NEUTRAL] under `DEFAULT_SCOREBOARD_CONFIG`.
   */
  private fun lateGameTwoPlayerState(
    mode: ScoreboardMode,
    dice: List<Int>,
    rollCount: Int,
    openCategories: Set<YahtzeeCategory> = setOf(YahtzeeCategory.SIXES, YahtzeeCategory.CHANCE),
  ): YahtzeeGameState {
    val baseClosed =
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
        YahtzeeCategory.YAHTZEE to 0,
        YahtzeeCategory.CHANCE to 12,
      )
    val myScores = baseClosed.filterKeys { it !in openCategories }
    // Ensure upper bonus is already clinched on myCard unless SIXES is open and we bump FIVES.
    val adjustedMyScores =
      if (YahtzeeCategory.SIXES in openCategories) {
        myScores +
          mapOf(
            YahtzeeCategory.ONES to 5,
            YahtzeeCategory.TWOS to 10,
            YahtzeeCategory.THREES to 15,
            YahtzeeCategory.FOURS to 16,
            YahtzeeCategory.FIVES to 20,
          )
      } else {
        myScores
      }
    val myCard = expertCard("Expert", scores = adjustedMyScores)
    val myProj = BotScoreboardAnalyzer.projectTypicalFinish(myCard)
    val myCeiling = BotScoreboardAnalyzer.projectUpsideCeiling(myCard)

    val oppCard =
      when (mode) {
        ScoreboardMode.PROTECT_LEAD -> {
          // Give the challenger the same open boxes at 8 pts behind so projection diff stays in
          // 1..15 and challenger's upside ceiling >= myCard.grandTotal.
          val sameOpenOpp =
            adjustedMyScores.toMutableMap().apply {
              val closedLower =
                YahtzeeCategory.lowerCategories.first {
                  it !in openCategories && getValue(it) >= 10
                }
              put(closedLower, getValue(closedLower) - 8)
            }
          PlayerScorecard(name = "Challenger", scores = sameOpenOpp, type = PlayerType.Human)
        }
        ScoreboardMode.COMEBACK_SWING -> {
          // Complete opponent sitting strictly ahead by >= 6 pts and <= myUpsideCeiling.
          val target = ((myProj + 8).coerceAtMost(myCeiling)).coerceAtLeast(myProj + 6)
          completeCardAt(target, name = "Leader")
        }
        ScoreboardMode.NEUTRAL -> {
          // Complete opponent far behind with zero threat (ceiling < myCurrentScore).
          completeCardAt(80, name = "FarBehind")
        }
      }

    val state = gameState(players = listOf(myCard, oppCard), dice = dice, rollCount = rollCount)
    BotScoreboardAnalyzer.analyze(state).mode shouldBe mode
    return state
  }

  // ---------------------------------------------------------------------------
  // Top-level dispatcher
  // ---------------------------------------------------------------------------

  @Test
  fun annotateDispatchesBothScoreAndHoldDecisions() {
    val yahtzeeState =
      gameState(
        players = listOf(expertCard()),
        dice = listOf(5, 5, 5, 5, 5),
        rollCount = 1,
      )
    val yahtzeeCtx = validateTurnContext(yahtzeeState)
    val yahtzeeMask = YahtzeeDiceMath.openMaskOf(yahtzeeCtx.player)
    ExpertDecisionAnnotator.annotate(
      state = yahtzeeState,
      context = yahtzeeCtx,
      rawDecision = BotDecision.Score(YahtzeeCategory.YAHTZEE),
      openMask = yahtzeeMask,
      cappedUpper = 0,
      primaryOutcomeValues = outcomeTable(),
      counterfactualScratch = { throw AssertionError("scratch must not be requested") },
      soloOutcomeValues = { throw AssertionError("soloOutcomeValues must not be requested") },
      clinchedSoloOutcomeValues = {
        throw AssertionError("clinchedSoloOutcomeValues must not be requested")
      },
    ) shouldBe
      BotDecision.Score(
        category = YahtzeeCategory.YAHTZEE,
        pacing = BotDecisionPacing.PEAK,
        intent = BotIntent.ScoreYahtzee,
      )

    val holdState =
      gameState(
        players = listOf(expertCard()),
        dice = listOf(6, 6, 6, 2, 2),
        rollCount = 1,
      )
    val holdCtx = validateTurnContext(holdState)
    val holdMask = YahtzeeDiceMath.openMaskOf(holdCtx.player)
    ExpertDecisionAnnotator.annotate(
      state = holdState,
      context = holdCtx,
      rawDecision = BotDecision.HoldAndRoll(listOf(true, true, true, false, false)),
      openMask = holdMask,
      cappedUpper = 0,
      primaryOutcomeValues = outcomeTable(),
      counterfactualScratch = { throw AssertionError("scratch must not be requested") },
      soloOutcomeValues = { throw AssertionError("soloOutcomeValues must not be requested") },
      clinchedSoloOutcomeValues = {
        throw AssertionError("clinchedSoloOutcomeValues must not be requested")
      },
    ) shouldBe
      BotDecision.HoldAndRoll(
        targetHeld = listOf(true, true, true, false, false),
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.BreakFullHouse(6),
      )
  }

  // ---------------------------------------------------------------------------
  // Scoring precedence (JackpotFirst, SealWin, ClinchUpperBonus, ScoreFullHouse)
  // ---------------------------------------------------------------------------

  @Test
  fun scorePrecedenceJackpotFirstOutranksSealWinOnRound13() {
    // Round 13 winning Yahtzee (200 + 50 = 250 > 220) -> ScoreYahtzee (PEAK), NOT SealWin.
    val yahtzeeWinState =
      gameState(
        players =
          listOf(
            singleOpenCard(YahtzeeCategory.YAHTZEE, grandTotal = 200),
            completeCardAt(220),
          ),
        dice = listOf(4, 4, 4, 4, 4),
        rollCount = 2,
      )
    annotateScoreDirect(
      state = yahtzeeWinState,
      category = YahtzeeCategory.YAHTZEE,
      primaryOutcomeValues = terminalOutcomesFor(yahtzeeWinState),
    ) shouldBe
      BotDecision.Score(
        category = YahtzeeCategory.YAHTZEE,
        pacing = BotDecisionPacing.PEAK,
        intent = BotIntent.ScoreYahtzee,
      )

    // Round 13 winning Large Straight (200 + 40 = 240 > 220) -> ScoreLargeStraight (HIGH), NOT
    // SealWin.
    val largeStraightWinState =
      gameState(
        players =
          listOf(
            singleOpenCard(YahtzeeCategory.LARGE_STRAIGHT, grandTotal = 200),
            completeCardAt(220),
          ),
        dice = listOf(1, 2, 3, 4, 5),
        rollCount = 1,
      )
    annotateScoreDirect(
      state = largeStraightWinState,
      category = YahtzeeCategory.LARGE_STRAIGHT,
      primaryOutcomeValues = terminalOutcomesFor(largeStraightWinState),
    ) shouldBe
      BotDecision.Score(
        category = YahtzeeCategory.LARGE_STRAIGHT,
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.ScoreLargeStraight,
      )
  }

  @Test
  fun scorePrecedenceSealWinOutranksClinchBonusFullHouseVictoryLapZeroAndOrdinaryWins() {
    // 1. SealWin beats ClinchUpperBonus — including when the +35 bonus delta itself is what puts
    //    myFinalTotal strictly ahead of the opponent (200 + 12 + 35 = 247 > 240, while 200 + 12 =
    //    212 < 240).
    val clinchWinState =
      gameState(
        players =
          listOf(
            singleOpenCard(YahtzeeCategory.SIXES, grandTotal = 200, upperSubtotal = 51),
            completeCardAt(240),
          ),
        dice = listOf(6, 6, 2, 3, 1),
        rollCount = 1,
      )
    annotateScoreDirect(
      state = clinchWinState,
      category = YahtzeeCategory.SIXES,
      primaryOutcomeValues = terminalOutcomesFor(clinchWinState),
    ) shouldBe
      BotDecision.Score(
        category = YahtzeeCategory.SIXES,
        pacing = BotDecisionPacing.PEAK,
        intent = BotIntent.SealWin,
      )

    // 2. SealWin beats ScoreFullHouse (PEAK instead of MODERATE).
    val fhWinState =
      gameState(
        players =
          listOf(
            singleOpenCard(YahtzeeCategory.FULL_HOUSE, grandTotal = 200),
            completeCardAt(220),
          ),
        dice = listOf(3, 3, 3, 5, 5),
        rollCount = 2,
      )
    annotateScoreDirect(
      state = fhWinState,
      category = YahtzeeCategory.FULL_HOUSE,
      primaryOutcomeValues = terminalOutcomesFor(fhWinState),
    ) shouldBe
      BotDecision.Score(
        category = YahtzeeCategory.FULL_HOUSE,
        pacing = BotDecisionPacing.PEAK,
        intent = BotIntent.SealWin,
      )

    // 3. Victory-lap 0 in YAHTZEE when already strictly ahead (230 + 0 > 210) -> SealWin (PEAK),
    //    NOT ScratchZero and NOT QuietFinish!
    val victoryLapZeroState =
      gameState(
        players =
          listOf(
            singleOpenCard(YahtzeeCategory.YAHTZEE, grandTotal = 230),
            completeCardAt(210),
          ),
        dice = listOf(1, 2, 3, 4, 6),
        rollCount = 1,
      )
    annotateScoreDirect(
      state = victoryLapZeroState,
      category = YahtzeeCategory.YAHTZEE,
      primaryOutcomeValues = terminalOutcomesFor(victoryLapZeroState),
    ) shouldBe
      BotDecision.Score(
        category = YahtzeeCategory.YAHTZEE,
        pacing = BotDecisionPacing.PEAK,
        intent = BotIntent.SealWin,
      )

    // 4. Ordinary winning score (CHANCE = 16 -> 216 > 215) beats ProtectLead (even when the
    //    scoreboard mode is PROTECT_LEAD and Roll 1 early stop would otherwise query V_solo) and
    //    works when Expert is at a non-zero seat index in a 3-player table.
    val threePlayerSeat2Win =
      gameState(
        players =
          listOf(
            completeCardAt(215, name = "Alice"),
            completeCardAt(190, name = "Bob"),
            singleOpenCard(YahtzeeCategory.CHANCE, grandTotal = 200, name = "Expert"),
          ),
        currentPlayerIndex = 2,
        dice = listOf(4, 4, 3, 3, 2),
        rollCount = 1,
      )
    BotScoreboardAnalyzer.analyze(threePlayerSeat2Win).mode shouldBe ScoreboardMode.PROTECT_LEAD
    annotateScoreDirect(
      state = threePlayerSeat2Win,
      category = YahtzeeCategory.CHANCE,
      primaryOutcomeValues = terminalOutcomesFor(threePlayerSeat2Win),
    ) shouldBe
      BotDecision.Score(
        category = YahtzeeCategory.CHANCE,
        pacing = BotDecisionPacing.PEAK,
        intent = BotIntent.SealWin,
      )
  }

  @Test
  fun scoreSealWinGuardsDoNotFireWhenIncompleteSoloMultiBoxTyingOrTrailing() {
    // 1. Opponent still unfinished (!allOpponentsComplete) in 3P (one complete, one incomplete).
    val unfinishedOppState =
      gameState(
        players =
          listOf(
            singleOpenCard(YahtzeeCategory.CHANCE, grandTotal = 220),
            completeCardAt(210, name = "Done"),
            singleOpenCard(YahtzeeCategory.CHANCE, grandTotal = 180, name = "StillPlaying"),
          ),
        dice = listOf(5, 5, 5, 4, 4),
        rollCount = 3,
      )
    annotateScoreDirect(state = unfinishedOppState, category = YahtzeeCategory.CHANCE) shouldBe
      BotDecision.Score(YahtzeeCategory.CHANCE, BotDecisionPacing.ROUTINE, null)

    // 2. Solo game on Round 13.
    val soloR13State =
      gameState(
        players = listOf(singleOpenCard(YahtzeeCategory.CHANCE, grandTotal = 220)),
        dice = listOf(5, 5, 5, 4, 4),
        rollCount = 3,
      )
    annotateScoreDirect(state = soloR13State, category = YahtzeeCategory.CHANCE) shouldBe
      BotDecision.Score(YahtzeeCategory.CHANCE, BotDecisionPacing.ROUTINE, null)

    // 3. openCount > 1 (all opponents complete, already strictly ahead, but 2 boxes still open).
    val twoOpenCard =
      expertCard(
        scores =
          completeCardAt(240).scores.filterKeys {
            it != YahtzeeCategory.CHANCE && it != YahtzeeCategory.ONES
          },
      )
    val twoOpenState =
      gameState(
        players = listOf(twoOpenCard, completeCardAt(150)),
        dice = listOf(5, 5, 5, 4, 4),
        rollCount = 3,
      )
    annotateScoreDirect(state = twoOpenState, category = YahtzeeCategory.CHANCE) shouldBe
      BotDecision.Score(YahtzeeCategory.CHANCE, BotDecisionPacing.ROUTINE, null)

    // 4. Exact tie (200 + 15 == 215): NOT SealWin (falls back to routine/ProtectLead; here Roll 3
    //    with only CHANCE open -> ROUTINE null).
    val exactTieState =
      gameState(
        players =
          listOf(
            singleOpenCard(YahtzeeCategory.CHANCE, grandTotal = 200),
            completeCardAt(215),
          ),
        dice = listOf(3, 3, 3, 3, 3),
        rollCount = 3,
      )
    val tieOutcomes = terminalOutcomesFor(exactTieState)
    annotateScoreDirect(
      state = exactTieState,
      category = YahtzeeCategory.CHANCE,
      primaryOutcomeValues = tieOutcomes,
      soloOutcomeValues = { outcomeTable(defaultValue = 20f) },
    ) shouldBe BotDecision.Score(YahtzeeCategory.CHANCE, BotDecisionPacing.ROUTINE, null)

    // 5. Ahead of Opp 1 (190) but behind Opp 2 (250) on Round 13 -> NOT SealWin!
    //    With Full House (25 -> 225), falls through to ScoreFullHouse (MODERATE).
    val beatOneBehindAnotherState =
      gameState(
        players =
          listOf(
            singleOpenCard(YahtzeeCategory.FULL_HOUSE, grandTotal = 200),
            completeCardAt(190, name = "Behind"),
            completeCardAt(250, name = "Leader"),
          ),
        dice = listOf(4, 4, 4, 2, 2),
        rollCount = 3,
      )
    annotateScoreDirect(
      state = beatOneBehindAnotherState,
      category = YahtzeeCategory.FULL_HOUSE,
      primaryOutcomeValues = terminalOutcomesFor(beatOneBehindAnotherState),
    ) shouldBe
      BotDecision.Score(
        YahtzeeCategory.FULL_HOUSE,
        BotDecisionPacing.MODERATE,
        BotIntent.ScoreFullHouse,
      )
  }

  @Test
  fun scoreClinchUpperBonusFiresInSoloAndMultiplayerAndOutranksSmartDumpAndProtectLead() {
    // 1. Solo game clinching +35 on SIXES (51 + 12 = 63) -> ClinchUpperBonus (HIGH).
    val soloClinchCard =
      expertCard(
        scores =
          mapOf(
            YahtzeeCategory.ONES to 3,
            YahtzeeCategory.TWOS to 6,
            YahtzeeCategory.THREES to 9,
            YahtzeeCategory.FOURS to 16,
            YahtzeeCategory.FIVES to 17,
          ),
      )
    val soloClinchState =
      gameState(players = listOf(soloClinchCard), dice = listOf(6, 6, 2, 3, 4), rollCount = 2)
    annotateScoreDirect(state = soloClinchState, category = YahtzeeCategory.SIXES) shouldBe
      BotDecision.Score(
        YahtzeeCategory.SIXES,
        BotDecisionPacing.HIGH,
        BotIntent.ClinchUpperBonus,
      )

    // 2. Multiplayer Round 13 where clinching +35 still loses (200 + 12 + 35 = 247 < 260) ->
    //    SealWin does not fire, ClinchUpperBonus (HIGH) fires and skips QuietFinish!
    val multiLosingClinchState =
      gameState(
        players =
          listOf(
            singleOpenCard(YahtzeeCategory.SIXES, grandTotal = 200, upperSubtotal = 51),
            completeCardAt(260),
          ),
        dice = listOf(6, 6, 2, 3, 1),
        rollCount = 3,
      )
    annotateScoreDirect(
      state = multiLosingClinchState,
      category = YahtzeeCategory.SIXES,
      primaryOutcomeValues = terminalOutcomesFor(multiLosingClinchState),
    ) shouldBe
      BotDecision.Score(
        YahtzeeCategory.SIXES,
        BotDecisionPacing.HIGH,
        BotIntent.ClinchUpperBonus,
      )

    // 3. ClinchUpperBonus outranks SmartDump: ONES = 1 (< Chance = 24) clinches 62 + 1 = 63!
    val clinchOverSmartDumpCard =
      expertCard(
        scores =
          mapOf(
            YahtzeeCategory.TWOS to 6,
            YahtzeeCategory.THREES to 9,
            YahtzeeCategory.FOURS to 12,
            YahtzeeCategory.FIVES to 15,
            YahtzeeCategory.SIXES to 20,
          ),
      )
    val clinchOverSmartDumpState =
      gameState(
        players = listOf(clinchOverSmartDumpCard),
        dice = listOf(1, 5, 6, 6, 6),
        rollCount = 3,
      )
    annotateScoreDirect(state = clinchOverSmartDumpState, category = YahtzeeCategory.ONES) shouldBe
      BotDecision.Score(
        YahtzeeCategory.ONES,
        BotDecisionPacing.HIGH,
        BotIntent.ClinchUpperBonus,
      )

    // 4. ClinchUpperBonus outranks ProtectLead in late-game multiplayer (counterfactual lambda
    //    never invoked).
    val protectClinchMyCard =
      expertCard(
        scores =
          mapOf(
            YahtzeeCategory.ONES to 3,
            YahtzeeCategory.TWOS to 6,
            YahtzeeCategory.THREES to 9,
            YahtzeeCategory.FOURS to 12,
            YahtzeeCategory.FIVES to 15,
            YahtzeeCategory.THREE_OF_A_KIND to 20,
            YahtzeeCategory.FOUR_OF_A_KIND to 20,
            YahtzeeCategory.FULL_HOUSE to 25,
            YahtzeeCategory.SMALL_STRAIGHT to 30,
            YahtzeeCategory.LARGE_STRAIGHT to 40,
            YahtzeeCategory.YAHTZEE to 0,
          ),
      )
    val protectClinchOppCard =
      PlayerScorecard(
        name = "Challenger",
        scores = protectClinchMyCard.scores + (YahtzeeCategory.FOUR_OF_A_KIND to 14),
        type = PlayerType.Human,
      )
    val protectClinchState =
      gameState(
        players = listOf(protectClinchMyCard, protectClinchOppCard),
        dice = listOf(6, 6, 6, 2, 1),
        rollCount = 1,
      )
    BotScoreboardAnalyzer.analyze(protectClinchState).mode shouldBe ScoreboardMode.PROTECT_LEAD
    annotateScoreDirect(state = protectClinchState, category = YahtzeeCategory.SIXES) shouldBe
      BotDecision.Score(
        YahtzeeCategory.SIXES,
        BotDecisionPacing.HIGH,
        BotIntent.ClinchUpperBonus,
      )

    // 5. Does NOT fire if already clinched (upperSubtotal >= 63) or falling 1 point short (62).
    val alreadyClinchedState =
      gameState(
        players =
          listOf(singleOpenCard(YahtzeeCategory.SIXES, grandTotal = 200, upperSubtotal = 63)),
        dice = listOf(6, 6, 6, 2, 1),
        rollCount = 3,
      )
    annotateScoreDirect(state = alreadyClinchedState, category = YahtzeeCategory.SIXES) shouldBe
      BotDecision.Score(YahtzeeCategory.SIXES, BotDecisionPacing.ROUTINE, null)

    val oneShortState =
      gameState(
        players =
          listOf(singleOpenCard(YahtzeeCategory.SIXES, grandTotal = 160, upperSubtotal = 50)),
        dice = listOf(6, 6, 2, 3, 4),
        rollCount = 3,
      )
    annotateScoreDirect(state = oneShortState, category = YahtzeeCategory.SIXES) shouldBe
      BotDecision.Score(YahtzeeCategory.SIXES, BotDecisionPacing.ROUTINE, null)
  }

  @Test
  fun scoreFullHouseFiresModerateAndFallsThroughOnZero() {
    val fhState =
      gameState(players = listOf(expertCard()), dice = listOf(4, 4, 4, 2, 2), rollCount = 2)
    annotateScoreDirect(state = fhState, category = YahtzeeCategory.FULL_HOUSE) shouldBe
      BotDecision.Score(
        YahtzeeCategory.FULL_HOUSE,
        BotDecisionPacing.MODERATE,
        BotIntent.ScoreFullHouse,
      )

    // Scoring 0 in FULL_HOUSE does not emit ScoreFullHouse (falls through to SmartDump since
    // other boxes score > 0).
    val fhZeroState =
      gameState(players = listOf(expertCard()), dice = listOf(1, 2, 3, 4, 6), rollCount = 3)
    annotateScoreDirect(state = fhZeroState, category = YahtzeeCategory.FULL_HOUSE) shouldBe
      BotDecision.Score(
        YahtzeeCategory.FULL_HOUSE,
        BotDecisionPacing.MODERATE,
        BotIntent.SmartDump(YahtzeeCategory.FULL_HOUSE),
      )
  }

  // ---------------------------------------------------------------------------
  // QuietFinish vs active Round 13 ScratchZero
  // ---------------------------------------------------------------------------

  @Test
  fun scoreQuietFinishSuppressesSettledTerminalLossAndLockedRankButActiveMissStillScratches() {
    // 1. 2P mathematically settled loss on Round 13 (Expert 200 + max 50 = 250 < Opp 290):
    //    Scoring 0 in YAHTZEE or LARGE_STRAIGHT emits ROUTINE + null (NOT ScratchZero!).
    val settled2pYahtzeeLoss =
      gameState(
        players =
          listOf(
            singleOpenCard(YahtzeeCategory.YAHTZEE, grandTotal = 200),
            completeCardAt(290),
          ),
        dice = listOf(1, 2, 3, 4, 6),
        rollCount = 3,
      )
    annotateScoreDirect(
      state = settled2pYahtzeeLoss,
      category = YahtzeeCategory.YAHTZEE,
      primaryOutcomeValues = terminalOutcomesFor(settled2pYahtzeeLoss),
    ) shouldBe BotDecision.Score(YahtzeeCategory.YAHTZEE, BotDecisionPacing.ROUTINE, null)

    val settled2pLargeLoss =
      gameState(
        players =
          listOf(
            singleOpenCard(YahtzeeCategory.LARGE_STRAIGHT, grandTotal = 200),
            completeCardAt(290),
          ),
        dice = listOf(1, 1, 3, 4, 6),
        rollCount = 3,
      )
    annotateScoreDirect(
      state = settled2pLargeLoss,
      category = YahtzeeCategory.LARGE_STRAIGHT,
      primaryOutcomeValues = terminalOutcomesFor(settled2pLargeLoss),
    ) shouldBe BotDecision.Score(YahtzeeCategory.LARGE_STRAIGHT, BotDecisionPacing.ROUTINE, null)

    // 2. 4P mathematically locked-in-3rd finish (Opp1=300, Opp2=280, Expert=200 + max 50 = 250,
    //    Opp3=140): every slot earns identical 3rd-place reward -> ROUTINE + null even on 0!
    val locked4pThird =
      gameState(
        players =
          listOf(
            completeCardAt(300, name = "First"),
            completeCardAt(280, name = "Second"),
            singleOpenCard(YahtzeeCategory.YAHTZEE, grandTotal = 200, name = "Expert"),
            completeCardAt(140, name = "Fourth"),
          ),
        currentPlayerIndex = 2,
        dice = listOf(1, 2, 3, 4, 6),
        rollCount = 3,
      )
    annotateScoreDirect(
      state = locked4pThird,
      category = YahtzeeCategory.YAHTZEE,
      primaryOutcomeValues = terminalOutcomesFor(locked4pThird),
    ) shouldBe BotDecision.Score(YahtzeeCategory.YAHTZEE, BotDecisionPacing.ROUTINE, null)

    // 3. Active Round 13 Roll 3 miss where winning WAS achievable (Expert 200 + 50 = 250 > 230 ->
    //    maxOutcome - minOutcome = 1.0f > TIE_EPSILON): STILL emits ScratchZero(YAHTZEE) HIGH!
    val active2pMiss =
      gameState(
        players =
          listOf(
            singleOpenCard(YahtzeeCategory.YAHTZEE, grandTotal = 200),
            completeCardAt(230),
          ),
        dice = listOf(6, 6, 6, 6, 2),
        rollCount = 3,
      )
    annotateScoreDirect(
      state = active2pMiss,
      category = YahtzeeCategory.YAHTZEE,
      primaryOutcomeValues = terminalOutcomesFor(active2pMiss),
    ) shouldBe
      BotDecision.Score(
        YahtzeeCategory.YAHTZEE,
        BotDecisionPacing.HIGH,
        BotIntent.ScratchZero(YahtzeeCategory.YAHTZEE),
      )

    // 4. Active 4P Round 13 Roll 3 miss where rank upgrade (3rd -> 2nd) WAS achievable
    //    (Opp1=300, Opp2=235, Expert=200 + 40 = 240 > 235, Opp3=140): emits ScratchZero HIGH!
    val active4pUpgradeMiss =
      gameState(
        players =
          listOf(
            completeCardAt(300, name = "First"),
            completeCardAt(235, name = "Second"),
            singleOpenCard(YahtzeeCategory.LARGE_STRAIGHT, grandTotal = 200, name = "Expert"),
            completeCardAt(140, name = "Fourth"),
          ),
        currentPlayerIndex = 2,
        dice = listOf(1, 2, 3, 4, 4),
        rollCount = 3,
      )
    annotateScoreDirect(
      state = active4pUpgradeMiss,
      category = YahtzeeCategory.LARGE_STRAIGHT,
      primaryOutcomeValues = terminalOutcomesFor(active4pUpgradeMiss),
    ) shouldBe
      BotDecision.Score(
        YahtzeeCategory.LARGE_STRAIGHT,
        BotDecisionPacing.HIGH,
        BotIntent.ScratchZero(YahtzeeCategory.LARGE_STRAIGHT),
      )

    // 5. Exact TIE_EPSILON boundary on primaryOutcomeValues.
    val withinEpsilon =
      outcomeTable().apply {
        setOutcome(YahtzeeCategory.YAHTZEE, 0, 0.25f)
        setOutcome(YahtzeeCategory.YAHTZEE, 50, 0.25f + ExpertTurnEvaluator.TIE_EPSILON * 0.5f)
      }
    annotateScoreDirect(
      state = active2pMiss,
      category = YahtzeeCategory.YAHTZEE,
      primaryOutcomeValues = withinEpsilon,
    ) shouldBe BotDecision.Score(YahtzeeCategory.YAHTZEE, BotDecisionPacing.ROUTINE, null)

    val aboveEpsilon =
      outcomeTable().apply {
        setOutcome(YahtzeeCategory.YAHTZEE, 0, 0.25f)
        setOutcome(YahtzeeCategory.YAHTZEE, 50, 0.25f + 1e-4f)
      }
    annotateScoreDirect(
      state = active2pMiss,
      category = YahtzeeCategory.YAHTZEE,
      primaryOutcomeValues = aboveEpsilon,
    ) shouldBe
      BotDecision.Score(
        YahtzeeCategory.YAHTZEE,
        BotDecisionPacing.HIGH,
        BotIntent.ScratchZero(YahtzeeCategory.YAHTZEE),
      )

    // 6. QuietFinish does NOT fire in solo or when an opponent is still unfinished.
    val soloMiss =
      gameState(
        players = listOf(singleOpenCard(YahtzeeCategory.YAHTZEE, grandTotal = 200)),
        dice = listOf(1, 2, 3, 4, 6),
        rollCount = 3,
      )
    annotateScoreDirect(
      state = soloMiss,
      category = YahtzeeCategory.YAHTZEE,
      primaryOutcomeValues = outcomeTable(defaultValue = 0f),
    ) shouldBe
      BotDecision.Score(
        YahtzeeCategory.YAHTZEE,
        BotDecisionPacing.HIGH,
        BotIntent.ScratchZero(YahtzeeCategory.YAHTZEE),
      )

    val unfinishedOppMiss =
      gameState(
        players =
          listOf(
            singleOpenCard(YahtzeeCategory.YAHTZEE, grandTotal = 200),
            singleOpenCard(YahtzeeCategory.CHANCE, grandTotal = 290, name = "Unfinished"),
          ),
        dice = listOf(1, 2, 3, 4, 6),
        rollCount = 3,
      )
    annotateScoreDirect(
      state = unfinishedOppMiss,
      category = YahtzeeCategory.YAHTZEE,
      primaryOutcomeValues = outcomeTable(defaultValue = 0f),
    ) shouldBe
      BotDecision.Score(
        YahtzeeCategory.YAHTZEE,
        BotDecisionPacing.HIGH,
        BotIntent.ScratchZero(YahtzeeCategory.YAHTZEE),
      )
  }

  // ---------------------------------------------------------------------------
  // SmartDump boundaries & unavoidable all-zero ScratchZero fallback
  // ---------------------------------------------------------------------------

  @Test
  fun scoreSmartDumpHandlesStrategicZerosLowUpperBoundariesAndUnavoidableAllZeroFallback() {
    // 1. Strategic zero (points == 0 && maxRawPoints > 0): HIGH for YAHTZEE & LARGE_STRAIGHT,
    //    MODERATE for all other categories.
    val openAllState =
      gameState(players = listOf(expertCard()), dice = listOf(1, 2, 3, 5, 6), rollCount = 3)
    annotateScoreDirect(state = openAllState, category = YahtzeeCategory.YAHTZEE) shouldBe
      BotDecision.Score(
        YahtzeeCategory.YAHTZEE,
        BotDecisionPacing.HIGH,
        BotIntent.SmartDump(YahtzeeCategory.YAHTZEE),
      )
    annotateScoreDirect(state = openAllState, category = YahtzeeCategory.LARGE_STRAIGHT) shouldBe
      BotDecision.Score(
        YahtzeeCategory.LARGE_STRAIGHT,
        BotDecisionPacing.HIGH,
        BotIntent.SmartDump(YahtzeeCategory.LARGE_STRAIGHT),
      )
    annotateScoreDirect(state = openAllState, category = YahtzeeCategory.FOUR_OF_A_KIND) shouldBe
      BotDecision.Score(
        YahtzeeCategory.FOUR_OF_A_KIND,
        BotDecisionPacing.MODERATE,
        BotIntent.SmartDump(YahtzeeCategory.FOUR_OF_A_KIND),
      )
    annotateScoreDirect(state = openAllState, category = YahtzeeCategory.FOURS) shouldBe
      BotDecision.Score(
        YahtzeeCategory.FOURS,
        BotDecisionPacing.MODERATE,
        BotIntent.SmartDump(YahtzeeCategory.FOURS),
      )

    // 2. Cheap low-upper dumps with points < maxRawPoints:
    //    ONES: 1..2 -> SmartDump; 3 -> NOT SmartDump.
    annotateScoreDirect(
      state = gameState(listOf(expertCard()), dice = listOf(1, 3, 4, 5, 6), rollCount = 3),
      category = YahtzeeCategory.ONES,
    ) shouldBe
      BotDecision.Score(
        YahtzeeCategory.ONES,
        BotDecisionPacing.MODERATE,
        BotIntent.SmartDump(YahtzeeCategory.ONES),
      )
    annotateScoreDirect(
      state = gameState(listOf(expertCard()), dice = listOf(1, 1, 4, 5, 6), rollCount = 3),
      category = YahtzeeCategory.ONES,
    ) shouldBe
      BotDecision.Score(
        YahtzeeCategory.ONES,
        BotDecisionPacing.MODERATE,
        BotIntent.SmartDump(YahtzeeCategory.ONES),
      )
    annotateScoreDirect(
      state = gameState(listOf(expertCard()), dice = listOf(1, 1, 1, 5, 6), rollCount = 3),
      category = YahtzeeCategory.ONES,
    ) shouldBe BotDecision.Score(YahtzeeCategory.ONES, BotDecisionPacing.ROUTINE, null)

    //    TWOS: 2 & 4 (in 1..4) -> SmartDump; 6 -> NOT SmartDump.
    annotateScoreDirect(
      state = gameState(listOf(expertCard()), dice = listOf(2, 3, 4, 5, 6), rollCount = 3),
      category = YahtzeeCategory.TWOS,
    ) shouldBe
      BotDecision.Score(
        YahtzeeCategory.TWOS,
        BotDecisionPacing.MODERATE,
        BotIntent.SmartDump(YahtzeeCategory.TWOS),
      )
    annotateScoreDirect(
      state = gameState(listOf(expertCard()), dice = listOf(2, 2, 4, 5, 6), rollCount = 3),
      category = YahtzeeCategory.TWOS,
    ) shouldBe
      BotDecision.Score(
        YahtzeeCategory.TWOS,
        BotDecisionPacing.MODERATE,
        BotIntent.SmartDump(YahtzeeCategory.TWOS),
      )
    annotateScoreDirect(
      state = gameState(listOf(expertCard()), dice = listOf(2, 2, 2, 5, 6), rollCount = 3),
      category = YahtzeeCategory.TWOS,
    ) shouldBe BotDecision.Score(YahtzeeCategory.TWOS, BotDecisionPacing.ROUTINE, null)

    //    THREES: == 3 -> SmartDump; 6 -> NOT SmartDump.
    annotateScoreDirect(
      state = gameState(listOf(expertCard()), dice = listOf(3, 1, 4, 5, 6), rollCount = 3),
      category = YahtzeeCategory.THREES,
    ) shouldBe
      BotDecision.Score(
        YahtzeeCategory.THREES,
        BotDecisionPacing.MODERATE,
        BotIntent.SmartDump(YahtzeeCategory.THREES),
      )
    annotateScoreDirect(
      state = gameState(listOf(expertCard()), dice = listOf(3, 3, 4, 5, 6), rollCount = 3),
      category = YahtzeeCategory.THREES,
    ) shouldBe BotDecision.Score(YahtzeeCategory.THREES, BotDecisionPacing.ROUTINE, null)

    //    FOURS/FIVES/SIXES/CHANCE with points < maxRawPoints -> NOT SmartDump.
    annotateScoreDirect(
      state = gameState(listOf(expertCard()), dice = listOf(4, 1, 2, 5, 6), rollCount = 3),
      category = YahtzeeCategory.FOURS,
    ) shouldBe BotDecision.Score(YahtzeeCategory.FOURS, BotDecisionPacing.ROUTINE, null)
    annotateScoreDirect(
      state = gameState(listOf(expertCard()), dice = listOf(6, 1, 2, 3, 5), rollCount = 3),
      category = YahtzeeCategory.SIXES,
    ) shouldBe BotDecision.Score(YahtzeeCategory.SIXES, BotDecisionPacing.ROUTINE, null)

    //    Boundary: ONES = 2 when maxRawPoints == 2 (points == maxRawPoints) -> NOT SmartDump.
    val onesAndYahtzeeOnly =
      expertCard(
        scores =
          YahtzeeCategory.entries
            .filter { it != YahtzeeCategory.ONES && it != YahtzeeCategory.YAHTZEE }
            .associateWith { 5 },
      )
    annotateScoreDirect(
      state = gameState(listOf(onesAndYahtzeeOnly), dice = listOf(1, 1, 2, 4, 6), rollCount = 3),
      category = YahtzeeCategory.ONES,
    ) shouldBe BotDecision.Score(YahtzeeCategory.ONES, BotDecisionPacing.ROUTINE, null)

    // 3. Unavoidable all-zero (maxRawPoints == 0): NOT SmartDump, falls back to ScratchZero.
    val zeroOnlyCard =
      expertCard(
        scores =
          YahtzeeCategory.entries
            .filter { it != YahtzeeCategory.YAHTZEE && it != YahtzeeCategory.LARGE_STRAIGHT }
            .associateWith { 5 },
      )
    val allZeroState = gameState(listOf(zeroOnlyCard), dice = listOf(1, 1, 3, 5, 6), rollCount = 3)
    annotateScoreDirect(state = allZeroState, category = YahtzeeCategory.YAHTZEE) shouldBe
      BotDecision.Score(
        YahtzeeCategory.YAHTZEE,
        BotDecisionPacing.HIGH,
        BotIntent.ScratchZero(YahtzeeCategory.YAHTZEE),
      )

    val allZeroOnesState =
      gameState(
        players = listOf(singleOpenCard(YahtzeeCategory.ONES, grandTotal = 180)),
        dice = listOf(2, 3, 4, 5, 6),
        rollCount = 3,
      )
    annotateScoreDirect(state = allZeroOnesState, category = YahtzeeCategory.ONES) shouldBe
      BotDecision.Score(
        YahtzeeCategory.ONES,
        BotDecisionPacing.MODERATE,
        BotIntent.ScratchZero(YahtzeeCategory.ONES),
      )
  }

  // ---------------------------------------------------------------------------
  // ModelPlusBoard ProtectLead on Score
  // ---------------------------------------------------------------------------

  @Test
  fun scoreProtectLeadFiresOnSoloEarlyStopAndRoll3CategorySwitchDivergence() {
    val openTwo = setOf(YahtzeeCategory.SIXES, YahtzeeCategory.CHANCE)
    val dice = listOf(6, 6, 5, 4, 3) // SIXES = 12, CHANCE = 24
    val diceIdx = YahtzeeDiceMath.diceToIndex(dice)

    // 1. Roll 1 & Roll 2 early stop where V_solo prefers rolling on (bestHoldEv > stopVal + 0.25f).
    val roll1Protect =
      lateGameTwoPlayerState(ScoreboardMode.PROTECT_LEAD, dice, rollCount = 1, openTwo)
    val roll2Protect =
      lateGameTwoPlayerState(ScoreboardMode.PROTECT_LEAD, dice, rollCount = 2, openTwo)
    val openMask = YahtzeeDiceMath.openMaskOf(roll2Protect.currentPlayer!!)

    // Solo table: current stopVal = 24f (CHANCE=24), while rolling for SIXES>=18 pays 40f ->
    // holding [6, 6] has EV well above 24.25f!
    val soloRollOnTable =
      outcomeTable(defaultValue = 20f).apply {
        setOutcome(YahtzeeCategory.CHANCE, 24, 24f)
        setOutcome(YahtzeeCategory.SIXES, 18, 40f)
        setOutcome(YahtzeeCategory.SIXES, 24, 46f)
        setOutcome(YahtzeeCategory.SIXES, 30, 52f)
      }
    val cfRoll2 =
      ExpertTurnEvaluator.evaluateScoreCounterfactual(
        diceIndex = diceIdx,
        rollCount = 2,
        openMask = openMask,
        chosenCategoryOrdinal = YahtzeeCategory.CHANCE.ordinal,
        outcomeValues = soloRollOnTable,
        scratch = ExpertTurnScratch(),
      )
    (cfRoll2.bestHoldEv > cfRoll2.stopVal + ExpertDecisionAnnotator.SOLO_STOP_DIVERGENCE_MIN_PTS)
      .shouldBeTrue()

    annotateScoreDirect(
      state = roll1Protect,
      category = YahtzeeCategory.CHANCE,
      soloOutcomeValues = { soloRollOnTable },
    ) shouldBe
      BotDecision.Score(YahtzeeCategory.CHANCE, BotDecisionPacing.MODERATE, BotIntent.ProtectLead)
    annotateScoreDirect(
      state = roll2Protect,
      category = YahtzeeCategory.CHANCE,
      soloOutcomeValues = { soloRollOnTable },
    ) shouldBe
      BotDecision.Score(YahtzeeCategory.CHANCE, BotDecisionPacing.MODERATE, BotIntent.ProtectLead)

    // 2. Roll 2 early stop where V_solo agrees or gap <= 0.25f -> NOT ProtectLead (ROUTINE null).
    //    If all outcomes == 24f except CHANCE(24) = 24f and SIXES(30) = 24.5f, bestHoldEv barely
    //    exceeds 24f (by ~0.04f <= 0.25f).
    val soloNearlyAgreesStop =
      outcomeTable(defaultValue = 24f).apply {
        setOutcome(YahtzeeCategory.SIXES, 30, 24.5f)
      }
    val cfSmallGap =
      ExpertTurnEvaluator.evaluateScoreCounterfactual(
        diceIndex = diceIdx,
        rollCount = 2,
        openMask = openMask,
        chosenCategoryOrdinal = YahtzeeCategory.CHANCE.ordinal,
        outcomeValues = soloNearlyAgreesStop,
        scratch = ExpertTurnScratch(),
      )
    (cfSmallGap.bestHoldEv > cfSmallGap.stopVal).shouldBeTrue()
    (cfSmallGap.bestHoldEv <=
        cfSmallGap.stopVal + ExpertDecisionAnnotator.SOLO_STOP_DIVERGENCE_MIN_PTS)
      .shouldBeTrue()
    annotateScoreDirect(
      state = roll2Protect,
      category = YahtzeeCategory.CHANCE,
      soloOutcomeValues = { soloNearlyAgreesStop },
    ) shouldBe BotDecision.Score(YahtzeeCategory.CHANCE, BotDecisionPacing.ROUTINE, null)

    // 3. Roll 3 category switch: Expert takes CHANCE (24) over SIXES (12), while V_solo prefers
    //    SIXES by > 1.0f AND points (24) > soloBestCatPoints (12) -> ProtectLead (MODERATE)!
    val roll3Protect =
      lateGameTwoPlayerState(ScoreboardMode.PROTECT_LEAD, dice, rollCount = 3, openTwo)
    val soloPrefersSixesBy2 =
      outcomeTable(defaultValue = 10f).apply {
        setOutcome(YahtzeeCategory.CHANCE, 24, 30f)
        setOutcome(YahtzeeCategory.SIXES, 12, 32.5f)
      }
    annotateScoreDirect(
      state = roll3Protect,
      category = YahtzeeCategory.CHANCE,
      soloOutcomeValues = { soloPrefersSixesBy2 },
    ) shouldBe
      BotDecision.Score(YahtzeeCategory.CHANCE, BotDecisionPacing.MODERATE, BotIntent.ProtectLead)

    // 4. Roll 3 non-triggers:
    //    4a) V_solo agrees on CHANCE.
    val soloAgreesChance =
      outcomeTable(defaultValue = 10f).apply {
        setOutcome(YahtzeeCategory.CHANCE, 24, 35f)
        setOutcome(YahtzeeCategory.SIXES, 12, 30f)
      }
    annotateScoreDirect(
      state = roll3Protect,
      category = YahtzeeCategory.CHANCE,
      soloOutcomeValues = { soloAgreesChance },
    ) shouldBe BotDecision.Score(YahtzeeCategory.CHANCE, BotDecisionPacing.ROUTINE, null)

    //    4b) V_solo prefers SIXES by <= 1.0f (0.9f) -> below SOLO_DIVERGENCE_MIN_PTS.
    val soloPrefersSixesBelowThreshold =
      outcomeTable(defaultValue = 10f).apply {
        setOutcome(YahtzeeCategory.CHANCE, 24, 30f)
        setOutcome(YahtzeeCategory.SIXES, 12, 30.9f)
      }
    annotateScoreDirect(
      state = roll3Protect,
      category = YahtzeeCategory.CHANCE,
      soloOutcomeValues = { soloPrefersSixesBelowThreshold },
    ) shouldBe BotDecision.Score(YahtzeeCategory.CHANCE, BotDecisionPacing.ROUTINE, null)

    //    4c) V_solo prefers CHANCE (24) over SIXES (12) by > 1.0f, Expert chose SIXES (12):
    //        points (12) <= soloBestCatPoints (24) -> NOT taking higher immediate points!
    val soloPrefersChanceBy5 =
      outcomeTable(defaultValue = 10f).apply {
        setOutcome(YahtzeeCategory.CHANCE, 24, 35f)
        setOutcome(YahtzeeCategory.SIXES, 12, 29f)
      }
    annotateScoreDirect(
      state = roll3Protect,
      category = YahtzeeCategory.SIXES,
      soloOutcomeValues = { soloPrefersChanceBy5 },
    ) shouldBe BotDecision.Score(YahtzeeCategory.SIXES, BotDecisionPacing.ROUTINE, null)

    // 5. Non-PROTECT_LEAD guards must NOT even invoke soloOutcomeValues:
    //    NEUTRAL, COMEBACK_SWING, solo, and openCount == 5 (> lateGameActivationTurns = 4).
    val neutralState = lateGameTwoPlayerState(ScoreboardMode.NEUTRAL, dice, rollCount = 2, openTwo)
    annotateScoreDirect(state = neutralState, category = YahtzeeCategory.CHANCE) shouldBe
      BotDecision.Score(YahtzeeCategory.CHANCE, BotDecisionPacing.ROUTINE, null)

    val comebackState =
      lateGameTwoPlayerState(ScoreboardMode.COMEBACK_SWING, dice, rollCount = 2, openTwo)
    annotateScoreDirect(state = comebackState, category = YahtzeeCategory.CHANCE) shouldBe
      BotDecision.Score(YahtzeeCategory.CHANCE, BotDecisionPacing.ROUTINE, null)

    val soloState = gameState(players = listOf(roll2Protect.players[0]), dice = dice, rollCount = 2)
    annotateScoreDirect(state = soloState, category = YahtzeeCategory.CHANCE) shouldBe
      BotDecision.Score(YahtzeeCategory.CHANCE, BotDecisionPacing.ROUTINE, null)

    val fiveOpen =
      setOf(
        YahtzeeCategory.SIXES,
        YahtzeeCategory.CHANCE,
        YahtzeeCategory.THREE_OF_A_KIND,
        YahtzeeCategory.FOUR_OF_A_KIND,
        YahtzeeCategory.YAHTZEE,
      )
    val earlyGameCard =
      expertCard(scores = roll2Protect.players[0].scores.filterKeys { it !in fiveOpen })
    val earlyGameState =
      gameState(
        players = listOf(earlyGameCard, earlyGameCard.copy(name = "Opp", type = PlayerType.Human)),
        dice = dice,
        rollCount = 2,
      )
    annotateScoreDirect(state = earlyGameState, category = YahtzeeCategory.CHANCE) shouldBe
      BotDecision.Score(YahtzeeCategory.CHANCE, BotDecisionPacing.ROUTINE, null)
  }

  @Test
  fun scoreProtectLeadFiresOnRoll1AndRoll2CategorySwitchDivergenceAndRespectsGuards() {
    val openTwo = setOf(YahtzeeCategory.SIXES, YahtzeeCategory.CHANCE)
    val dice = listOf(6, 6, 5, 4, 3) // SIXES = 12, CHANCE = 24
    val diceIdx = YahtzeeDiceMath.diceToIndex(dice)
    val roll1Protect =
      lateGameTwoPlayerState(ScoreboardMode.PROTECT_LEAD, dice, rollCount = 1, openTwo)
    val roll2Protect =
      lateGameTwoPlayerState(ScoreboardMode.PROTECT_LEAD, dice, rollCount = 2, openTwo)
    val openMask = YahtzeeDiceMath.openMaskOf(roll1Protect.currentPlayer!!)

    // 1. Roll 1 & Roll 2: V_solo wants to stop early on SIXES (bestHoldEv <= stopVal, so
    //    earlyStopDiverged is false), while Expert stops early on CHANCE (24 > 12) sacrificing
    //    2.5 pts (> 1.0f) of solo EV -> ProtectLead (MODERATE).
    val soloStopsOnSixes =
      outcomeTable(defaultValue = 10f).apply {
        setOutcome(YahtzeeCategory.CHANCE, 24, 30f)
        setOutcome(YahtzeeCategory.SIXES, 12, 32.5f)
      }
    for (state in listOf(roll1Protect, roll2Protect)) {
      val cf =
        ExpertTurnEvaluator.evaluateScoreCounterfactual(
          diceIndex = diceIdx,
          rollCount = state.rollCount,
          openMask = openMask,
          chosenCategoryOrdinal = YahtzeeCategory.CHANCE.ordinal,
          outcomeValues = soloStopsOnSixes,
          scratch = ExpertTurnScratch(),
        )
      (cf.bestHoldEv <= cf.stopVal).shouldBeTrue()
      cf.bestCatOrdinal shouldBe YahtzeeCategory.SIXES.ordinal
      (cf.bestCatEv > cf.chosenCatEv + ExpertDecisionAnnotator.SOLO_DIVERGENCE_MIN_PTS)
        .shouldBeTrue()

      annotateScoreDirect(
        state = state,
        category = YahtzeeCategory.CHANCE,
        soloOutcomeValues = { soloStopsOnSixes },
      ) shouldBe
        BotDecision.Score(YahtzeeCategory.CHANCE, BotDecisionPacing.MODERATE, BotIntent.ProtectLead)
    }

    // 2. Roll 1 & Roll 2: V_solo prefers rolling on by <= 0.25f (so earlyStopDiverged is false),
    //    while best immediate category is SIXES (12) at 33.0f vs chosen CHANCE (24) at 30.0f
    //    (> 1.0f solo-EV sacrifice with strictly higher raw points) -> ProtectLead (MODERATE).
    val soloBarelyRollsFromSixes =
      outcomeTable(defaultValue = 32.5f).apply {
        setOutcome(YahtzeeCategory.CHANCE, 24, 30f)
        setOutcome(YahtzeeCategory.SIXES, 12, 33.0f)
        setOutcome(YahtzeeCategory.SIXES, 18, 33.3f)
        setOutcome(YahtzeeCategory.SIXES, 24, 33.3f)
        setOutcome(YahtzeeCategory.SIXES, 30, 33.3f)
      }
    for (state in listOf(roll1Protect, roll2Protect)) {
      val cf =
        ExpertTurnEvaluator.evaluateScoreCounterfactual(
          diceIndex = diceIdx,
          rollCount = state.rollCount,
          openMask = openMask,
          chosenCategoryOrdinal = YahtzeeCategory.CHANCE.ordinal,
          outcomeValues = soloBarelyRollsFromSixes,
          scratch = ExpertTurnScratch(),
        )
      (cf.bestHoldEv > cf.stopVal).shouldBeTrue()
      (cf.bestHoldEv <= cf.stopVal + ExpertDecisionAnnotator.SOLO_STOP_DIVERGENCE_MIN_PTS)
        .shouldBeTrue()
      cf.bestCatOrdinal shouldBe YahtzeeCategory.SIXES.ordinal
      (cf.bestCatEv > cf.chosenCatEv + ExpertDecisionAnnotator.SOLO_DIVERGENCE_MIN_PTS)
        .shouldBeTrue()

      annotateScoreDirect(
        state = state,
        category = YahtzeeCategory.CHANCE,
        soloOutcomeValues = { soloBarelyRollsFromSixes },
      ) shouldBe
        BotDecision.Score(YahtzeeCategory.CHANCE, BotDecisionPacing.MODERATE, BotIntent.ProtectLead)
    }

    // 3. Negative guards on Roll 1 & Roll 2 when earlyStopDiverged is false:
    //    3a) Exact <= 1.0f solo-EV sacrifice (31.0f - 30.0f == 1.0f) -> ROUTINE null.
    val soloAtOnePointBoundary =
      outcomeTable(defaultValue = 10f).apply {
        setOutcome(YahtzeeCategory.CHANCE, 24, 30.0f)
        setOutcome(YahtzeeCategory.SIXES, 12, 31.0f)
      }
    for (state in listOf(roll1Protect, roll2Protect)) {
      val cf =
        ExpertTurnEvaluator.evaluateScoreCounterfactual(
          diceIndex = diceIdx,
          rollCount = state.rollCount,
          openMask = openMask,
          chosenCategoryOrdinal = YahtzeeCategory.CHANCE.ordinal,
          outcomeValues = soloAtOnePointBoundary,
          scratch = ExpertTurnScratch(),
        )
      (cf.bestHoldEv <= cf.stopVal + ExpertDecisionAnnotator.SOLO_STOP_DIVERGENCE_MIN_PTS)
        .shouldBeTrue()
      (cf.bestCatEv <= cf.chosenCatEv + ExpertDecisionAnnotator.SOLO_DIVERGENCE_MIN_PTS)
        .shouldBeTrue()

      annotateScoreDirect(
        state = state,
        category = YahtzeeCategory.CHANCE,
        soloOutcomeValues = { soloAtOnePointBoundary },
      ) shouldBe BotDecision.Score(YahtzeeCategory.CHANCE, BotDecisionPacing.ROUTINE, null)
    }

    //    3b) Strictly lower raw points (SIXES = 12 < CHANCE = 24) even at > 1.0f sacrifice ->
    //        ROUTINE null.
    val soloStopsOnChance =
      outcomeTable(defaultValue = 10f).apply {
        setOutcome(YahtzeeCategory.CHANCE, 24, 35.0f)
        setOutcome(YahtzeeCategory.SIXES, 12, 29.0f)
      }
    for (state in listOf(roll1Protect, roll2Protect)) {
      val cf =
        ExpertTurnEvaluator.evaluateScoreCounterfactual(
          diceIndex = diceIdx,
          rollCount = state.rollCount,
          openMask = openMask,
          chosenCategoryOrdinal = YahtzeeCategory.SIXES.ordinal,
          outcomeValues = soloStopsOnChance,
          scratch = ExpertTurnScratch(),
        )
      (cf.bestHoldEv <= cf.stopVal).shouldBeTrue()
      cf.bestCatOrdinal shouldBe YahtzeeCategory.CHANCE.ordinal
      (cf.bestCatEv > cf.chosenCatEv + ExpertDecisionAnnotator.SOLO_DIVERGENCE_MIN_PTS)
        .shouldBeTrue()

      annotateScoreDirect(
        state = state,
        category = YahtzeeCategory.SIXES,
        soloOutcomeValues = { soloStopsOnChance },
      ) shouldBe BotDecision.Score(YahtzeeCategory.SIXES, BotDecisionPacing.ROUTINE, null)
    }

    //    3c) Equal raw points (dice [6, 6, 6, 6, 6] with YAHTZEE closed: SIXES = 30 == CHANCE = 30)
    //        even at > 1.0f sacrifice -> ROUTINE null across Rolls 1, 2, and 3.
    val equalPtsDice = listOf(6, 6, 6, 6, 6)
    val equalPtsDiceIdx = YahtzeeDiceMath.diceToIndex(equalPtsDice)
    val soloEqualPtsPrefersSixes =
      outcomeTable(defaultValue = 10f).apply {
        setOutcome(YahtzeeCategory.CHANCE, 30, 30.0f)
        setOutcome(YahtzeeCategory.SIXES, 30, 35.0f)
      }
    for (roll in 1..YahtzeeRules.MAX_ROLLS_PER_TURN) {
      val equalState =
        lateGameTwoPlayerState(ScoreboardMode.PROTECT_LEAD, equalPtsDice, rollCount = roll, openTwo)
      val cf =
        ExpertTurnEvaluator.evaluateScoreCounterfactual(
          diceIndex = equalPtsDiceIdx,
          rollCount = roll,
          openMask = openMask,
          chosenCategoryOrdinal = YahtzeeCategory.CHANCE.ordinal,
          outcomeValues = soloEqualPtsPrefersSixes,
          scratch = ExpertTurnScratch(),
        )
      (cf.bestHoldEv <= cf.stopVal).shouldBeTrue()
      cf.bestCatOrdinal shouldBe YahtzeeCategory.SIXES.ordinal
      YahtzeeDiceMath.score(equalPtsDiceIdx, cf.bestCatOrdinal) shouldBe 30
      (cf.bestCatEv > cf.chosenCatEv + ExpertDecisionAnnotator.SOLO_DIVERGENCE_MIN_PTS)
        .shouldBeTrue()

      annotateScoreDirect(
        state = equalState,
        category = YahtzeeCategory.CHANCE,
        soloOutcomeValues = { soloEqualPtsPrefersSixes },
      ) shouldBe BotDecision.Score(YahtzeeCategory.CHANCE, BotDecisionPacing.ROUTINE, null)
    }
  }

  // ---------------------------------------------------------------------------
  // Holding precedence: BreakFullHouse, HandPriority, BreakSmallStraight
  // ---------------------------------------------------------------------------

  @Test
  fun holdBreakFullHouseFiresOnSingleFaceHoldsAndRespectsClosedAndMultiFaceGuards() {
    val openFhState =
      gameState(players = listOf(expertCard()), dice = listOf(6, 6, 6, 2, 2), rollCount = 1)

    // Keeping triple face (3 dice, 2 dice, or 1 die) -> BreakFullHouse(6) HIGH.
    annotateHoldDirect(openFhState, listOf(true, true, true, false, false)) shouldBe
      BotDecision.HoldAndRoll(
        listOf(true, true, true, false, false),
        BotDecisionPacing.HIGH,
        BotIntent.BreakFullHouse(6),
      )
    annotateHoldDirect(openFhState, listOf(true, true, false, false, false)) shouldBe
      BotDecision.HoldAndRoll(
        listOf(true, true, false, false, false),
        BotDecisionPacing.HIGH,
        BotIntent.BreakFullHouse(6),
      )

    // Keeping pair face (2 dice or 1 die) -> BreakFullHouse(2) HIGH.
    annotateHoldDirect(openFhState, listOf(false, false, false, true, true)) shouldBe
      BotDecision.HoldAndRoll(
        listOf(false, false, false, true, true),
        BotDecisionPacing.HIGH,
        BotIntent.BreakFullHouse(2),
      )
    annotateHoldDirect(openFhState, listOf(false, false, false, true, false)) shouldBe
      BotDecision.HoldAndRoll(
        listOf(false, false, false, true, false),
        BotDecisionPacing.HIGH,
        BotIntent.BreakFullHouse(2),
      )

    // Non-single-face holds do NOT fire BreakFullHouse:
    //   Empty hold (RerollAll) -> RerollAll ROUTINE.
    annotateHoldDirect(openFhState, YahtzeeRules.INITIAL_HELD) shouldBe
      BotDecision.HoldAndRoll(
        YahtzeeRules.INITIAL_HELD,
        BotDecisionPacing.ROUTINE,
        BotIntent.RerollAll,
      )
    //   3+1 multi-face hold -> ChaseFullHouse MODERATE (Roll 1).
    annotateHoldDirect(openFhState, listOf(true, true, true, true, false)) shouldBe
      BotDecision.HoldAndRoll(
        listOf(true, true, true, true, false),
        BotDecisionPacing.MODERATE,
        BotIntent.ChaseFullHouse,
      )

    // Closed Full House -> does NOT fire BreakFullHouse (falls through to ChaseUpperBonus(6)
    // because 3 sixes with bonus alive triggers fast upper bonus).
    val closedFhState =
      gameState(
        players = listOf(expertCard(scores = mapOf(YahtzeeCategory.FULL_HOUSE to 25))),
        dice = listOf(6, 6, 6, 2, 2),
        rollCount = 1,
      )
    annotateHoldDirect(closedFhState, listOf(true, true, true, false, false)) shouldBe
      BotDecision.HoldAndRoll(
        listOf(true, true, true, false, false),
        BotDecisionPacing.ROUTINE,
        BotIntent.ChaseUpperBonus(6),
      )
  }

  @Test
  fun holdHandPriorityKeepsHighDramaChasesAboveStrategicAndStraightBreakCues() {
    // 1. ChaseYahtzee beats ComebackSwing, ProtectLead, and ChaseUpperBonus (HIGH Roll 1, PEAK Roll
    // 2).
    val openYahtzeeSixes = setOf(YahtzeeCategory.YAHTZEE, YahtzeeCategory.SIXES)
    val comebackYahtzeeR1 =
      lateGameTwoPlayerState(
        ScoreboardMode.COMEBACK_SWING,
        dice = listOf(6, 6, 6, 6, 2),
        rollCount = 1,
        openCategories = openYahtzeeSixes,
      )
    val protectYahtzeeR2 =
      lateGameTwoPlayerState(
        ScoreboardMode.PROTECT_LEAD,
        dice = listOf(6, 6, 6, 6, 2),
        rollCount = 2,
        openCategories = openYahtzeeSixes,
      )
    annotateHoldDirect(comebackYahtzeeR1, listOf(true, true, true, true, false)) shouldBe
      BotDecision.HoldAndRoll(
        listOf(true, true, true, true, false),
        BotDecisionPacing.HIGH,
        BotIntent.ChaseYahtzee,
      )
    annotateHoldDirect(protectYahtzeeR2, listOf(true, true, true, true, false)) shouldBe
      BotDecision.HoldAndRoll(
        listOf(true, true, true, true, false),
        BotDecisionPacing.PEAK,
        BotIntent.ChaseYahtzee,
      )
    // Also beats ChaseUpperBonus(6) when Upper Bonus is unclinched and behind par!
    val bonusAliveYahtzeeR1 =
      gameState(
        players = listOf(expertCard(scores = mapOf(YahtzeeCategory.ONES to 1))),
        dice = listOf(6, 6, 6, 6, 2),
        rollCount = 1,
      )
    annotateHoldDirect(bonusAliveYahtzeeR1, listOf(true, true, true, true, false)) shouldBe
      BotDecision.HoldAndRoll(
        listOf(true, true, true, true, false),
        BotDecisionPacing.HIGH,
        BotIntent.ChaseYahtzee,
      )

    // 2. ChaseLargeStraight (4-die draw off a made Small Straight!) stays above BreakSmallStraight,
    //    ComebackSwing, and ProtectLead (HIGH Roll 1, PEAK Roll 2).
    val openStraights = setOf(YahtzeeCategory.SMALL_STRAIGHT, YahtzeeCategory.LARGE_STRAIGHT)
    val straightComebackR1 =
      lateGameTwoPlayerState(
        ScoreboardMode.COMEBACK_SWING,
        dice = listOf(2, 3, 4, 5, 5),
        rollCount = 1,
        openCategories = openStraights,
      )
    val straightProtectR2 =
      lateGameTwoPlayerState(
        ScoreboardMode.PROTECT_LEAD,
        dice = listOf(2, 3, 4, 5, 5),
        rollCount = 2,
        openCategories = openStraights,
      )
    annotateHoldDirect(straightComebackR1, listOf(true, true, true, true, false)) shouldBe
      BotDecision.HoldAndRoll(
        listOf(true, true, true, true, false),
        BotDecisionPacing.HIGH,
        BotIntent.ChaseLargeStraight,
      )
    annotateHoldDirect(straightProtectR2, listOf(true, true, true, true, false)) shouldBe
      BotDecision.HoldAndRoll(
        listOf(true, true, true, true, false),
        BotDecisionPacing.PEAK,
        BotIntent.ChaseLargeStraight,
      )

    // 3. 1-die-away ChaseFullHouse (2+2 Two Pair or 3+1) stays above ComebackSwing & ProtectLead
    //    (MODERATE Roll 1, HIGH Roll 2).
    val openFhChance = setOf(YahtzeeCategory.FULL_HOUSE, YahtzeeCategory.CHANCE)
    val twoPairComebackR1 =
      lateGameTwoPlayerState(
        ScoreboardMode.COMEBACK_SWING,
        dice = listOf(3, 3, 5, 5, 1),
        rollCount = 1,
        openCategories = openFhChance,
      )
    val threePlusOneProtectR2 =
      lateGameTwoPlayerState(
        ScoreboardMode.PROTECT_LEAD,
        dice = listOf(3, 3, 3, 5, 1),
        rollCount = 2,
        openCategories = openFhChance,
      )
    annotateHoldDirect(twoPairComebackR1, listOf(true, true, true, true, false)) shouldBe
      BotDecision.HoldAndRoll(
        listOf(true, true, true, true, false),
        BotDecisionPacing.MODERATE,
        BotIntent.ChaseFullHouse,
      )
    annotateHoldDirect(threePlusOneProtectR2, listOf(true, true, true, true, false)) shouldBe
      BotDecision.HoldAndRoll(
        listOf(true, true, true, true, false),
        BotDecisionPacing.HIGH,
        BotIntent.ChaseFullHouse,
      )

    // 4. Contrast: 2-die-away ChaseFullHouse (holding only a pair with only FULL_HOUSE open has
    //    base.pacing == ROUTINE) does NOT short-circuit HandPriority, so ComebackSwing can
    //    override it when V_solo diverges!
    val routineFhComeback =
      lateGameTwoPlayerState(
        ScoreboardMode.COMEBACK_SWING,
        dice = listOf(4, 4, 1, 2, 6),
        rollCount = 2,
        openCategories = setOf(YahtzeeCategory.FULL_HOUSE, YahtzeeCategory.LARGE_STRAIGHT),
      )
    // Solo table strongly prefers Large Straight (400f) over Full House (10f) -> holding [1,2,4]
    // beats holding [4, 4] by far more than 1.0f!
    val soloPrefersStraight =
      outcomeTable(defaultValue = 10f).apply {
        setOutcome(YahtzeeCategory.LARGE_STRAIGHT, 40, 400f)
      }
    annotateHoldDirect(
      state = routineFhComeback,
      targetHeld = listOf(true, true, false, false, false),
      soloOutcomeValues = { soloPrefersStraight },
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(true, true, false, false, false),
        BotDecisionPacing.HIGH,
        BotIntent.ComebackSwing,
      )
  }

  @Test
  fun holdBreakSmallStraightFiresForNonStraightHoldsOnlyAndRespectsGuards() {
    val openAllMadeSmall =
      gameState(players = listOf(expertCard()), dice = listOf(3, 4, 5, 6, 6), rollCount = 1)

    // 1. Non-straight holds off a made open Small Straight fire BreakSmallStraight (HIGH):
    //    - Holding pair [6, 6] (even with Sixes open and upper bonus alive!)
    annotateHoldDirect(openAllMadeSmall, listOf(false, false, false, true, true)) shouldBe
      BotDecision.HoldAndRoll(
        listOf(false, false, false, true, true),
        BotDecisionPacing.HIGH,
        BotIntent.BreakSmallStraight,
      )
    //    - Holding single die [6]
    annotateHoldDirect(openAllMadeSmall, listOf(false, false, false, false, true)) shouldBe
      BotDecision.HoldAndRoll(
        listOf(false, false, false, false, true),
        BotDecisionPacing.HIGH,
        BotIntent.BreakSmallStraight,
      )
    //    - Holding RerollAll (empty hold)
    annotateHoldDirect(openAllMadeSmall, YahtzeeRules.INITIAL_HELD) shouldBe
      BotDecision.HoldAndRoll(
        YahtzeeRules.INITIAL_HELD,
        BotDecisionPacing.HIGH,
        BotIntent.BreakSmallStraight,
      )
    //    - Holding [5, 6] with Chance open (base.intent == ChaseChance != ChaseStraight)
    annotateHoldDirect(openAllMadeSmall, listOf(false, false, true, true, false)) shouldBe
      BotDecision.HoldAndRoll(
        listOf(false, false, true, true, false),
        BotDecisionPacing.HIGH,
        BotIntent.BreakSmallStraight,
      )
    //    - Also outranks late-game ComebackSwing (counterfactual lambda never called!)
    val comebackMadeSmall =
      lateGameTwoPlayerState(
        ScoreboardMode.COMEBACK_SWING,
        dice = listOf(3, 4, 5, 6, 6),
        rollCount = 2,
        openCategories = setOf(YahtzeeCategory.SMALL_STRAIGHT, YahtzeeCategory.SIXES),
      )
    annotateHoldDirect(comebackMadeSmall, listOf(false, false, false, true, true)) shouldBe
      BotDecision.HoldAndRoll(
        listOf(false, false, false, true, true),
        BotDecisionPacing.HIGH,
        BotIntent.BreakSmallStraight,
      )

    // 2. Does NOT fire on straight holds:
    //    - 4 straight dice with Large Straight open -> ChaseLargeStraight (Step 2)
    annotateHoldDirect(openAllMadeSmall, listOf(true, true, true, true, false)) shouldBe
      BotDecision.HoldAndRoll(
        listOf(true, true, true, true, false),
        BotDecisionPacing.HIGH,
        BotIntent.ChaseLargeStraight,
      )
    //    - 4 straight dice with Large Straight closed -> base.intent == ChaseStraight (NOT
    // BreakSmallStraight!)
    val smallOnlyClosedLarge =
      gameState(
        players = listOf(expertCard(scores = mapOf(YahtzeeCategory.LARGE_STRAIGHT to 40))),
        dice = listOf(3, 4, 5, 6, 6),
        rollCount = 1,
      )
    annotateHoldDirect(smallOnlyClosedLarge, listOf(true, true, true, true, false)) shouldBe
      BotDecision.HoldAndRoll(
        listOf(true, true, true, true, false),
        BotDecisionPacing.ROUTINE,
        BotIntent.ChaseStraight,
      )
    //    - 3 straight dice [3, 4, 5] -> ChaseStraight
    annotateHoldDirect(openAllMadeSmall, listOf(true, true, true, false, false)) shouldBe
      BotDecision.HoldAndRoll(
        listOf(true, true, true, false, false),
        BotDecisionPacing.ROUTINE,
        BotIntent.ChaseStraight,
      )
    //    - 2 straight dice [3, 4] -> ChaseStraight
    annotateHoldDirect(openAllMadeSmall, listOf(true, true, false, false, false)) shouldBe
      BotDecision.HoldAndRoll(
        listOf(true, true, false, false, false),
        BotDecisionPacing.ROUTINE,
        BotIntent.ChaseStraight,
      )

    // 3. Does NOT fire when Small Straight is closed or dice don't form a Small Straight.
    val closedSmallState =
      gameState(
        players =
          listOf(
            expertCard(
              scores =
                mapOf(
                  YahtzeeCategory.SMALL_STRAIGHT to 30,
                  YahtzeeCategory.SIXES to 18,
                ),
            ),
          ),
        dice = listOf(3, 4, 5, 6, 6),
        rollCount = 1,
      )
    annotateHoldDirect(closedSmallState, listOf(false, false, false, true, true)) shouldBe
      BotDecision.HoldAndRoll(
        listOf(false, false, false, true, true),
        BotDecisionPacing.ROUTINE,
        BotIntent.KeepFace(6),
      )

    val noSmallStraightDice =
      gameState(
        players = listOf(expertCard(scores = mapOf(YahtzeeCategory.SIXES to 18))),
        dice = listOf(1, 2, 4, 6, 6),
        rollCount = 1,
      )
    annotateHoldDirect(noSmallStraightDice, listOf(false, false, false, true, true)) shouldBe
      BotDecision.HoldAndRoll(
        listOf(false, false, false, true, true),
        BotDecisionPacing.ROUTINE,
        BotIntent.KeepFace(6),
      )
  }

  // ---------------------------------------------------------------------------
  // ModelPlusBoard holds (ComebackSwing & ProtectLead)
  // ---------------------------------------------------------------------------

  @Test
  fun holdModelPlusBoardComebackSwingAndProtectLeadDivergenceAndGuards() {
    val openTwo = setOf(YahtzeeCategory.SIXES, YahtzeeCategory.CHANCE)
    val dice = listOf(6, 6, 5, 4, 3) // sum = 24
    val diceIdx = YahtzeeDiceMath.diceToIndex(dice)
    val holdSixesMask = listOf(true, true, false, false, false)
    val holdSixesIdx = YahtzeeDiceMath.holdToIndex(dice, holdSixesMask)

    val comebackR1 = lateGameTwoPlayerState(ScoreboardMode.COMEBACK_SWING, dice, 1, openTwo)
    val comebackR2 = lateGameTwoPlayerState(ScoreboardMode.COMEBACK_SWING, dice, 2, openTwo)
    val protectR2 = lateGameTwoPlayerState(ScoreboardMode.PROTECT_LEAD, dice, 2, openTwo)
    val openMask = YahtzeeDiceMath.openMaskOf(comebackR2.currentPlayer!!)

    // 1. Divergence via soloWantedEarlyStop (stopVal >= bestHoldEv - tol && stopVal > chosen +
    // 0.25f):
    //    CHANCE(24) = 100f, all other outcomes = 90f -> solo stops immediately at 100f while
    //    holding [6, 6] has EV ~91f (gap ~9 pts > 0.25f).
    val soloStopsTable =
      outcomeTable(defaultValue = 90f).apply {
        setOutcome(YahtzeeCategory.CHANCE, 24, 100f)
      }
    val cfStop =
      ExpertTurnEvaluator.evaluateHoldCounterfactual(
        diceIndex = diceIdx,
        rollCount = 2,
        openMask = openMask,
        chosenHoldIndex = holdSixesIdx,
        outcomeValues = soloStopsTable,
        scratch = ExpertTurnScratch(),
      )
    (cfStop.stopVal >= cfStop.bestHoldEv - ExpertTurnEvaluator.tieTolerance(cfStop.bestHoldEv))
      .shouldBeTrue()
    (cfStop.stopVal > cfStop.chosenHoldEv + ExpertDecisionAnnotator.SOLO_STOP_DIVERGENCE_MIN_PTS)
      .shouldBeTrue()

    // Roll 1 -> ComebackSwing MODERATE; Roll 2 -> ComebackSwing HIGH; ProtectLead -> ROUTINE.
    annotateHoldDirect(
      state = comebackR1,
      targetHeld = holdSixesMask,
      soloOutcomeValues = { soloStopsTable },
    ) shouldBe
      BotDecision.HoldAndRoll(holdSixesMask, BotDecisionPacing.MODERATE, BotIntent.ComebackSwing)
    annotateHoldDirect(
      state = comebackR2,
      targetHeld = holdSixesMask,
      soloOutcomeValues = { soloStopsTable },
    ) shouldBe
      BotDecision.HoldAndRoll(holdSixesMask, BotDecisionPacing.HIGH, BotIntent.ComebackSwing)
    annotateHoldDirect(
      state = protectR2,
      targetHeld = holdSixesMask,
      soloOutcomeValues = { soloStopsTable },
    ) shouldBe
      BotDecision.HoldAndRoll(holdSixesMask, BotDecisionPacing.ROUTINE, BotIntent.ProtectLead)

    // 2. Divergence via soloPreferredOtherHold (bestHoldEv > chosenHoldEv + 1.0f):
    //    Reward CHANCE >= 26 at 120f and everything else at 100f -> holding [6, 6, 5, 4] has far
    //    higher EV than holding [6, 6] or empty RerollAll, while solo wants to roll (stopVal=100f).
    val soloOtherHoldTable =
      outcomeTable(defaultValue = 100f).apply {
        for (s in 26..30) {
          setOutcome(YahtzeeCategory.CHANCE, s, 120f)
        }
      }
    val cfOtherHold =
      ExpertTurnEvaluator.evaluateHoldCounterfactual(
        diceIndex = diceIdx,
        rollCount = 2,
        openMask = openMask,
        chosenHoldIndex = holdSixesIdx,
        outcomeValues = soloOtherHoldTable,
        scratch = ExpertTurnScratch(),
      )
    (cfOtherHold.bestHoldEv >
        cfOtherHold.chosenHoldEv + ExpertDecisionAnnotator.SOLO_DIVERGENCE_MIN_PTS)
      .shouldBeTrue()
    (cfOtherHold.stopVal < cfOtherHold.bestHoldEv).shouldBeTrue()

    annotateHoldDirect(
      state = comebackR1,
      targetHeld = holdSixesMask,
      soloOutcomeValues = { soloOtherHoldTable },
    ) shouldBe
      BotDecision.HoldAndRoll(holdSixesMask, BotDecisionPacing.MODERATE, BotIntent.ComebackSwing)
    annotateHoldDirect(
      state = comebackR2,
      targetHeld = holdSixesMask,
      soloOutcomeValues = { soloOtherHoldTable },
    ) shouldBe
      BotDecision.HoldAndRoll(holdSixesMask, BotDecisionPacing.HIGH, BotIntent.ComebackSwing)
    // ComebackSwing ALSO fires on empty RerollAll hold!
    annotateHoldDirect(
      state = comebackR2,
      targetHeld = YahtzeeRules.INITIAL_HELD,
      soloOutcomeValues = { soloOtherHoldTable },
    ) shouldBe
      BotDecision.HoldAndRoll(
        YahtzeeRules.INITIAL_HELD,
        BotDecisionPacing.HIGH,
        BotIntent.ComebackSwing,
      )
    annotateHoldDirect(
      state = protectR2,
      targetHeld = holdSixesMask,
      soloOutcomeValues = { soloOtherHoldTable },
    ) shouldBe
      BotDecision.HoldAndRoll(holdSixesMask, BotDecisionPacing.ROUTINE, BotIntent.ProtectLead)

    // 3. ProtectLead NEVER fires on empty RerollAll hold and must NOT invoke soloOutcomeValues!
    annotateHoldDirect(
      state = protectR2,
      targetHeld = YahtzeeRules.INITIAL_HELD,
    ) shouldBe
      BotDecision.HoldAndRoll(
        YahtzeeRules.INITIAL_HELD,
        BotDecisionPacing.ROUTINE,
        BotIntent.RerollAll,
      )

    // 4. Below noise floors -> does NOT fire ComebackSwing or ProtectLead (falls through to
    // KeepFace):
    //    4a) soloWantedEarlyStop gap <= 0.25f (stopVal = 100.20f vs chosen ~100.02f -> gap ~0.18f).
    val tinyStopGapTable =
      outcomeTable(defaultValue = 100f).apply {
        setOutcome(YahtzeeCategory.CHANCE, 24, 100.20f)
      }
    val cfTinyStop =
      ExpertTurnEvaluator.evaluateHoldCounterfactual(
        diceIndex = diceIdx,
        rollCount = 2,
        openMask = openMask,
        chosenHoldIndex = holdSixesIdx,
        outcomeValues = tinyStopGapTable,
        scratch = ExpertTurnScratch(),
      )
    (cfTinyStop.stopVal >=
        cfTinyStop.bestHoldEv - ExpertTurnEvaluator.tieTolerance(cfTinyStop.bestHoldEv))
      .shouldBeTrue()
    (cfTinyStop.stopVal - cfTinyStop.chosenHoldEv <=
        ExpertDecisionAnnotator.SOLO_STOP_DIVERGENCE_MIN_PTS)
      .shouldBeTrue()
    annotateHoldDirect(
      state = comebackR2,
      targetHeld = holdSixesMask,
      soloOutcomeValues = { tinyStopGapTable },
    ) shouldBe
      BotDecision.HoldAndRoll(holdSixesMask, BotDecisionPacing.ROUTINE, BotIntent.KeepFace(6))
    annotateHoldDirect(
      state = protectR2,
      targetHeld = holdSixesMask,
      soloOutcomeValues = { tinyStopGapTable },
    ) shouldBe
      BotDecision.HoldAndRoll(holdSixesMask, BotDecisionPacing.ROUTINE, BotIntent.KeepFace(6))

    //    4b) soloPreferredOtherHold gap <= 1.0f AND stopVal > chosen + 0.25f yet solo did NOT want
    //        to stop (stopVal < bestHoldEv - tol): proves both clauses of soloWantedEarlyStop!
    val subtleHoldGapTable =
      outcomeTable(defaultValue = 100f).apply {
        setOutcome(YahtzeeCategory.CHANCE, 24, 100.60f)
        setOutcome(YahtzeeCategory.CHANCE, 27, 104.50f)
      }
    val cfSubtle =
      ExpertTurnEvaluator.evaluateHoldCounterfactual(
        diceIndex = diceIdx,
        rollCount = 2,
        openMask = openMask,
        chosenHoldIndex = holdSixesIdx,
        outcomeValues = subtleHoldGapTable,
        scratch = ExpertTurnScratch(),
      )
    (cfSubtle.stopVal >
        cfSubtle.chosenHoldEv + ExpertDecisionAnnotator.SOLO_STOP_DIVERGENCE_MIN_PTS)
      .shouldBeTrue()
    (cfSubtle.stopVal < cfSubtle.bestHoldEv - ExpertTurnEvaluator.tieTolerance(cfSubtle.bestHoldEv))
      .shouldBeTrue()
    (cfSubtle.bestHoldEv - cfSubtle.chosenHoldEv <= ExpertDecisionAnnotator.SOLO_DIVERGENCE_MIN_PTS)
      .shouldBeTrue()
    annotateHoldDirect(
      state = comebackR2,
      targetHeld = holdSixesMask,
      soloOutcomeValues = { subtleHoldGapTable },
    ) shouldBe
      BotDecision.HoldAndRoll(holdSixesMask, BotDecisionPacing.ROUTINE, BotIntent.KeepFace(6))

    // 5. ComebackSwing beats ChaseUpperBonus (and never invokes clinchedSoloOutcomeValues).
    val unclinchedComebackCard =
      expertCard(
        scores =
          mapOf(
            YahtzeeCategory.ONES to 3,
            YahtzeeCategory.TWOS to 6,
            YahtzeeCategory.THREES to 9,
            YahtzeeCategory.FOURS to 12,
            YahtzeeCategory.FIVES to 15,
            YahtzeeCategory.THREE_OF_A_KIND to 20,
            YahtzeeCategory.FOUR_OF_A_KIND to 20,
            YahtzeeCategory.FULL_HOUSE to 25,
            YahtzeeCategory.SMALL_STRAIGHT to 30,
            YahtzeeCategory.LARGE_STRAIGHT to 40,
            YahtzeeCategory.YAHTZEE to 0,
          ),
      )
    val unclinchedProj = BotScoreboardAnalyzer.projectTypicalFinish(unclinchedComebackCard)
    val unclinchedCeiling = BotScoreboardAnalyzer.projectUpsideCeiling(unclinchedComebackCard)
    val unclinchedComebackState =
      gameState(
        players =
          listOf(
            unclinchedComebackCard,
            completeCardAt((unclinchedProj + 10).coerceAtMost(unclinchedCeiling)),
          ),
        dice = listOf(6, 6, 6, 3, 2),
        rollCount = 2,
      )
    BotScoreboardAnalyzer.analyze(unclinchedComebackState).mode shouldBe
      ScoreboardMode.COMEBACK_SWING
    // Hold [6, 6, 6] would fast-trigger ChaseUpperBonus(6) in Step 5, but Step 4 ComebackSwing
    // wins!
    annotateHoldDirect(
      state = unclinchedComebackState,
      targetHeld = listOf(true, true, true, false, false),
      soloOutcomeValues = {
        outcomeTable(defaultValue = 100f).apply {
          setOutcome(YahtzeeCategory.CHANCE, 23, 120f)
        }
      },
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(true, true, true, false, false),
        BotDecisionPacing.HIGH,
        BotIntent.ComebackSwing,
      )

    // 6. Non-triggering guards (solo, openCount > 4, NEUTRAL) never invoke soloOutcomeValues.
    val neutralState = lateGameTwoPlayerState(ScoreboardMode.NEUTRAL, dice, 2, openTwo)
    annotateHoldDirect(state = neutralState, targetHeld = holdSixesMask) shouldBe
      BotDecision.HoldAndRoll(holdSixesMask, BotDecisionPacing.ROUTINE, BotIntent.KeepFace(6))

    val soloState = gameState(players = listOf(comebackR2.players[0]), dice = dice, rollCount = 2)
    annotateHoldDirect(state = soloState, targetHeld = holdSixesMask) shouldBe
      BotDecision.HoldAndRoll(holdSixesMask, BotDecisionPacing.ROUTINE, BotIntent.KeepFace(6))

    val fiveOpen =
      setOf(
        YahtzeeCategory.SIXES,
        YahtzeeCategory.CHANCE,
        YahtzeeCategory.THREE_OF_A_KIND,
        YahtzeeCategory.FOUR_OF_A_KIND,
        YahtzeeCategory.YAHTZEE,
      )
    val fiveOpenCard =
      expertCard(scores = comebackR2.players[0].scores.filterKeys { it !in fiveOpen })
    val fiveOpenState =
      gameState(
        players = listOf(fiveOpenCard, completeCardAt(260)),
        dice = dice,
        rollCount = 2,
      )
    annotateHoldDirect(state = fiveOpenState, targetHeld = holdSixesMask) shouldBe
      BotDecision.HoldAndRoll(holdSixesMask, BotDecisionPacing.ROUTINE, BotIntent.KeepFace(6))
  }

  // ---------------------------------------------------------------------------
  // HybridBonus (ChaseUpperBonus): fast triggers, counterfactual pivot, guards
  // ---------------------------------------------------------------------------

  @Test
  fun holdHybridBonusChaseUpperBonusFastTriggersCounterfactualPivotAndGuards() {
    // --- Fast trigger A: held dice already clinch +35 (upperSubtotal 56 + two 4s = 64 >= 63,
    //     even though parDelta >= 0 and heldCount == 2). Counterfactual lambda NOT called!
    val clinchHoldCard =
      expertCard(
        scores =
          mapOf(
            YahtzeeCategory.ONES to 4,
            YahtzeeCategory.TWOS to 8,
            YahtzeeCategory.THREES to 9,
            YahtzeeCategory.FIVES to 15,
            YahtzeeCategory.SIXES to 20,
          ),
      )
    UpperBonusPace.analyze(clinchHoldCard).let { pace ->
      pace.currentUpperSubtotal shouldBe 56
      (pace.parDelta >= 0).shouldBeTrue()
      pace.wouldClinch(YahtzeeCategory.FOURS, 8).shouldBeTrue()
    }
    annotateHoldDirect(
      state = gameState(listOf(clinchHoldCard), dice = listOf(4, 4, 1, 2, 6), rollCount = 1),
      targetHeld = listOf(true, true, false, false, false),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(true, true, false, false, false),
        BotDecisionPacing.ROUTINE,
        BotIntent.ChaseUpperBonus(4),
      )

    // --- Fast trigger B: heldCount >= 3 matching open upper dice while bonus alive (even face < 4
    //     and parDelta == 0 and doesn't clinch yet). Counterfactual lambda NOT called!
    val freshCard = expertCard()
    annotateHoldDirect(
      state = gameState(listOf(freshCard), dice = listOf(2, 2, 2, 5, 6), rollCount = 1),
      targetHeld = listOf(true, true, true, false, false),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(true, true, true, false, false),
        BotDecisionPacing.ROUTINE,
        BotIntent.ChaseUpperBonus(2),
      )

    // --- Fast trigger C: face >= 4 && parDelta < 0 (even holding 1 or 2 dice!).
    //     Counterfactual lambda NOT called!
    val behindParCard = expertCard(scores = mapOf(YahtzeeCategory.ONES to 1))
    UpperBonusPace.analyze(behindParCard).parDelta shouldBe -2
    annotateHoldDirect(
      state = gameState(listOf(behindParCard), dice = listOf(4, 4, 1, 2, 6), rollCount = 1),
      targetHeld = listOf(true, true, false, false, false),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(true, true, false, false, false),
        BotDecisionPacing.ROUTINE,
        BotIntent.ChaseUpperBonus(4),
      )
    annotateHoldDirect(
      state = gameState(listOf(behindParCard), dice = listOf(5, 1, 2, 3, 6), rollCount = 1),
      targetHeld = listOf(true, false, false, false, false),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(true, false, false, false, false),
        BotDecisionPacing.ROUTINE,
        BotIntent.ChaseUpperBonus(5),
      )

    // --- Counterfactual V_solo(openMask, 63) pivot ---
    // Case 1: face == 4, parDelta == 0, heldCount == 2 (not fast-triggered -> queries clinched!).
    // Case 2: face == 3, parDelta < 0, heldCount == 2 (face < 4 so not fast-triggered -> queries!).
    val atParCard =
      expertCard(
        scores =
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
          ),
      ) // open: FOURS, CHANCE; upperSubtotal = 51, parDelta = 0 (needs 12 in Fours -> realistic!).
    UpperBonusPace.analyze(atParCard).let { pace ->
      pace.parDelta shouldBe 0
      pace.isRealisticallyReachable.shouldBeTrue()
      pace.wouldClinch(YahtzeeCategory.FOURS, 8).shouldBeFalse()
    }
    val pivotDice = listOf(4, 4, 6, 5, 2) // sum = 21
    val pivotDiceIdx = YahtzeeDiceMath.diceToIndex(pivotDice)
    val holdFoursMask = listOf(true, true, false, false, false)
    val holdFoursIdx = YahtzeeDiceMath.holdToIndex(pivotDice, holdFoursMask)
    val pivotState = gameState(listOf(atParCard), dice = pivotDice, rollCount = 2)
    val pivotMask = YahtzeeDiceMath.openMaskOf(atParCard)

    //   Pivot triggered via clinched bestHoldEv > chosenHoldEv + 0.5f (under clinched bonus,
    //   holding [6, 5] for Chance beats holding [4, 4] by > 0.5f!).
    val clinchedPrefersChanceHold =
      outcomeTable(defaultValue = 15f).apply {
        for (s in 22..30) {
          setOutcome(YahtzeeCategory.CHANCE, s, 30f)
        }
      }
    val cfClinchedHold =
      ExpertTurnEvaluator.evaluateHoldCounterfactual(
        diceIndex = pivotDiceIdx,
        rollCount = 2,
        openMask = pivotMask,
        chosenHoldIndex = holdFoursIdx,
        outcomeValues = clinchedPrefersChanceHold,
        scratch = ExpertTurnScratch(),
      )
    (maxOf(cfClinchedHold.stopVal, cfClinchedHold.bestHoldEv) >
        cfClinchedHold.chosenHoldEv + ExpertDecisionAnnotator.BONUS_PIVOT_MIN_PTS)
      .shouldBeTrue()
    var clinchedCalls = 0
    annotateHoldDirect(
      state = pivotState,
      targetHeld = holdFoursMask,
      clinchedSoloOutcomeValues = {
        clinchedCalls += 1
        clinchedPrefersChanceHold
      },
    ) shouldBe
      BotDecision.HoldAndRoll(
        holdFoursMask,
        BotDecisionPacing.ROUTINE,
        BotIntent.ChaseUpperBonus(4),
      )
    clinchedCalls shouldBe 1

    //   Pivot triggered via clinched stopVal > chosenHoldEv + 0.5f (under clinched bonus, stopping
    //   on CHANCE = 21 beats holding [4, 4] by > 0.5f!).
    val clinchedPrefersStop =
      outcomeTable(defaultValue = 15f).apply {
        setOutcome(YahtzeeCategory.CHANCE, 21, 25f)
      }
    annotateHoldDirect(
      state = pivotState,
      targetHeld = holdFoursMask,
      clinchedSoloOutcomeValues = { clinchedPrefersStop },
    ) shouldBe
      BotDecision.HoldAndRoll(
        holdFoursMask,
        BotDecisionPacing.ROUTINE,
        BotIntent.ChaseUpperBonus(4),
      )

    //   Below BONUS_PIVOT_MIN_PTS (0.5f) -> stays KeepFace(4)!
    val clinchedAgreesTable =
      outcomeTable(defaultValue = 15f).apply {
        setOutcome(YahtzeeCategory.CHANCE, 21, 15.30f)
      }
    val cfClinchedSmall =
      ExpertTurnEvaluator.evaluateHoldCounterfactual(
        diceIndex = pivotDiceIdx,
        rollCount = 2,
        openMask = pivotMask,
        chosenHoldIndex = holdFoursIdx,
        outcomeValues = clinchedAgreesTable,
        scratch = ExpertTurnScratch(),
      )
    (maxOf(cfClinchedSmall.stopVal, cfClinchedSmall.bestHoldEv) <=
        cfClinchedSmall.chosenHoldEv + ExpertDecisionAnnotator.BONUS_PIVOT_MIN_PTS)
      .shouldBeTrue()
    annotateHoldDirect(
      state = pivotState,
      targetHeld = holdFoursMask,
      clinchedSoloOutcomeValues = { clinchedAgreesTable },
    ) shouldBe
      BotDecision.HoldAndRoll(holdFoursMask, BotDecisionPacing.ROUTINE, BotIntent.KeepFace(4))

    //   Also verify face == 3 && parDelta < 0 (heldCount == 2) does NOT fast-trigger and DOES
    //   use counterfactual pivot (triggering when clinched diverges, staying KeepFace when not).
    val behindParThreesState =
      gameState(listOf(behindParCard), dice = listOf(3, 3, 1, 5, 6), rollCount = 2)
    var threesCalls = 0
    annotateHoldDirect(
      state = behindParThreesState,
      targetHeld = listOf(true, true, false, false, false),
      clinchedSoloOutcomeValues = {
        threesCalls += 1
        outcomeTable(defaultValue = 15f)
      },
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(true, true, false, false, false),
        BotDecisionPacing.ROUTINE,
        BotIntent.KeepFace(3),
      )
    threesCalls shouldBe 1

    // --- Guards (clinchedSoloOutcomeValues must NOT be invoked!) ---
    // 1. Bonus already clinched (upperSubtotal >= 63).
    val clinchedCard =
      expertCard(
        scores =
          mapOf(
            YahtzeeCategory.ONES to 5,
            YahtzeeCategory.TWOS to 10,
            YahtzeeCategory.THREES to 15,
            YahtzeeCategory.FOURS to 16,
            YahtzeeCategory.FIVES to 20,
          ),
      ) // upperSubtotal = 66 >= 63, SIXES open
    annotateHoldDirect(
      state = gameState(listOf(clinchedCard), dice = listOf(6, 6, 6, 2, 1), rollCount = 1),
      targetHeld = listOf(true, true, true, false, false),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(true, true, true, false, false),
        BotDecisionPacing.ROUTINE,
        BotIntent.KeepFace(6),
      )

    // 2. Bonus mathematically unreachable (upperSubtotal = 20, only SIXES open -> max 50 < 63).
    val mathUnreachableCard =
      expertCard(
        scores =
          mapOf(
            YahtzeeCategory.ONES to 0,
            YahtzeeCategory.TWOS to 2,
            YahtzeeCategory.THREES to 3,
            YahtzeeCategory.FOURS to 5,
            YahtzeeCategory.FIVES to 10,
          ),
      )
    UpperBonusPace.analyze(mathUnreachableCard).isMathematicallyReachable.shouldBeFalse()
    annotateHoldDirect(
      state = gameState(listOf(mathUnreachableCard), dice = listOf(6, 6, 6, 2, 1), rollCount = 1),
      targetHeld = listOf(true, true, true, false, false),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(true, true, true, false, false),
        BotDecisionPacing.ROUTINE,
        BotIntent.KeepFace(6),
      )

    // 3. Bonus mathematically reachable (5 sixes = 30 -> 65 >= 63) but NOT realistically reachable
    //    (realistic 4 sixes = 24 -> 59 < 63).
    val unrealisticallyReachableCard =
      expertCard(
        scores =
          mapOf(
            YahtzeeCategory.ONES to 0,
            YahtzeeCategory.TWOS to 2,
            YahtzeeCategory.THREES to 6,
            YahtzeeCategory.FOURS to 12,
            YahtzeeCategory.FIVES to 15,
          ),
      ) // upperSubtotal = 35, needs 28, maxRemaining = 30, realisticRemaining = 24.
    UpperBonusPace.analyze(unrealisticallyReachableCard).let { pace ->
      pace.isMathematicallyReachable.shouldBeTrue()
      pace.isRealisticallyReachable.shouldBeFalse()
    }
    annotateHoldDirect(
      state =
        gameState(
          listOf(unrealisticallyReachableCard),
          dice = listOf(6, 6, 6, 2, 1),
          rollCount = 1,
        ),
      targetHeld = listOf(true, true, true, false, false),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(true, true, true, false, false),
        BotDecisionPacing.ROUTINE,
        BotIntent.KeepFace(6),
      )

    // 4. Upper category for held face is closed (SIXES closed, bonus still alive on other faces).
    val closedSixesCard = expertCard(scores = mapOf(YahtzeeCategory.SIXES to 18))
    annotateHoldDirect(
      state = gameState(listOf(closedSixesCard), dice = listOf(6, 6, 6, 2, 1), rollCount = 1),
      targetHeld = listOf(true, true, true, false, false),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(true, true, true, false, false),
        BotDecisionPacing.ROUTINE,
        BotIntent.KeepFace(6),
      )

    // 5. Dropping a matching die (totalOfFaceInDice > heldCount): dice [6, 6, 6, 6, 2], holding
    //    only 3 sixes -> base classifies as ChaseFullHouse (ROUTINE), NOT ChaseUpperBonus(6)!
    annotateHoldDirect(
      state = gameState(listOf(freshCard), dice = listOf(6, 6, 6, 6, 2), rollCount = 1),
      targetHeld = listOf(true, true, true, false, false),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(true, true, true, false, false),
        BotDecisionPacing.ROUTINE,
        BotIntent.ChaseFullHouse,
      )

    // 6. Defensive cappedUpper == UPPER_BONUS_CAP guard skips counterfactual and returns KeepFace.
    annotateHoldDirect(
      state = pivotState,
      targetHeld = holdFoursMask,
      cappedUpperOverride = YahtzeeDiceMath.UPPER_BONUS_CAP,
    ) shouldBe
      BotDecision.HoldAndRoll(holdFoursMask, BotDecisionPacing.ROUTINE, BotIntent.KeepFace(4))
  }

  // ---------------------------------------------------------------------------
  // Real-model integration smoke test
  // ---------------------------------------------------------------------------

  @Test
  fun realModelSimulatedSoloAndMultiplayerGamesEmitDiverseValidIntentsWithoutErrors() {
    val strategy = ExpertBotStrategy.DEFAULT
    val soloIntents = LinkedHashMap<String, Int>()
    val multiIntents = LinkedHashMap<String, Int>()
    val allPacing = LinkedHashMap<BotDecisionPacing, Int>()
    var totalDecisions = 0

    fun intentBucket(intent: BotIntent): String =
      when (intent) {
        is BotIntent.KeepFace -> "KeepFace"
        is BotIntent.ChaseUpperBonus -> "ChaseUpperBonus"
        is BotIntent.ScratchZero -> "ScratchZero"
        is BotIntent.SmartDump -> "SmartDump"
        is BotIntent.BreakFullHouse -> "BreakFullHouse"
        else -> intent::class.simpleName.orEmpty()
      }

    fun inspectDecision(
      state: YahtzeeGameState,
      decision: BotDecision,
      counts: MutableMap<String, Int>,
    ) {
      totalDecisions += 1
      allPacing[decision.pacing] = (allPacing[decision.pacing] ?: 0) + 1
      val intent = decision.intent
      if (decision is BotDecision.HoldAndRoll) {
        intent.shouldNotBeNull()
      }
      if (intent != null) {
        val key = intentBucket(intent)
        counts[key] = (counts[key] ?: 0) + 1
      }

      // Structural pacing & precondition invariants on every live decision.
      when (intent) {
        BotIntent.ScoreYahtzee -> decision.pacing shouldBe BotDecisionPacing.PEAK
        BotIntent.ScoreLargeStraight -> decision.pacing shouldBe BotDecisionPacing.HIGH
        BotIntent.ScoreFullHouse -> decision.pacing shouldBe BotDecisionPacing.MODERATE
        BotIntent.ClinchUpperBonus -> decision.pacing shouldBe BotDecisionPacing.HIGH
        BotIntent.BreakSmallStraight -> decision.pacing shouldBe BotDecisionPacing.HIGH
        is BotIntent.BreakFullHouse -> decision.pacing shouldBe BotDecisionPacing.HIGH
        is BotIntent.ChaseUpperBonus -> decision.pacing shouldBe BotDecisionPacing.ROUTINE
        BotIntent.SealWin -> {
          decision.pacing shouldBe BotDecisionPacing.PEAK
          val score = decision as BotDecision.Score
          (state.players.size >= 2).shouldBeTrue()
          val current = requireNotNull(state.currentPlayer)
          current.openCategories.size shouldBe 1
          state.players.indices
            .filter { it != state.currentPlayerIndex }
            .all { state.players[it].isComplete }
            .shouldBeTrue()
          val pts = state.eligibleScores.getValue(score.category)
          val bonusDelta =
            if (UpperBonusPace.analyze(current).wouldClinch(score.category, pts)) 35 else 0
          val myFinal = current.grandTotal + pts + bonusDelta
          val maxOpp =
            state.players.indices
              .filter { it != state.currentPlayerIndex }
              .maxOf { state.players[it].grandTotal }
          (myFinal > maxOpp).shouldBeTrue()
        }
        BotIntent.ChaseYahtzee,
        BotIntent.ChaseLargeStraight ->
          (decision.pacing == BotDecisionPacing.HIGH || decision.pacing == BotDecisionPacing.PEAK)
            .shouldBeTrue()
        else -> Unit
      }
    }

    // 30 deterministic Solo games.
    val soloPlayers = listOf(SetupPlayer("Expert 1", PlayerType.Bot(BotIntelligence.EXPERT)))
    val soloRng = Random(2027_01)
    repeat(30) {
      val inspecting = BotStrategy { state, rng ->
        strategy.decide(state, rng).also { inspectDecision(state, it, soloIntents) }
      }
      val result = simulateBotGame(soloPlayers, soloRng) { inspecting }
      result.finalState.phase shouldBe GamePhase.GAME_OVER
    }

    // 20 deterministic 2P games + 20 deterministic 4P games (40 multiplayer games total).
    val twoPlayers =
      listOf(
        SetupPlayer("Expert 1", PlayerType.Bot(BotIntelligence.EXPERT)),
        SetupPlayer("Expert 2", PlayerType.Bot(BotIntelligence.EXPERT)),
      )
    val fourPlayers =
      List(4) { idx -> SetupPlayer("Expert ${idx + 1}", PlayerType.Bot(BotIntelligence.EXPERT)) }
    val multiRng = Random(2027_02)
    repeat(20) {
      val inspecting = BotStrategy { state, rng ->
        strategy.decide(state, rng).also { inspectDecision(state, it, multiIntents) }
      }
      val result = simulateBotGame(twoPlayers, multiRng) { inspecting }
      result.finalState.phase shouldBe GamePhase.GAME_OVER
    }
    repeat(20) {
      val inspecting = BotStrategy { state, rng ->
        strategy.decide(state, rng).also { inspectDecision(state, it, multiIntents) }
      }
      val result = simulateBotGame(fourPlayers, multiRng) { inspecting }
      result.finalState.phase shouldBe GamePhase.GAME_OVER
    }

    val combined = LinkedHashMap<String, Int>(soloIntents)
    for ((k, v) in multiIntents) {
      combined[k] = (combined[k] ?: 0) + v
    }

    // Solo must never emit multiplayer-only intents.
    (soloIntents["SealWin"] ?: 0) shouldBe 0
    (soloIntents["ComebackSwing"] ?: 0) shouldBe 0
    (soloIntents["ProtectLead"] ?: 0) shouldBe 0

    // Diverse real intents actually fire in live Solo & Multiplayer games.
    for (expectedKey in
      listOf(
        "KeepFace",
        "ChaseUpperBonus",
        "ChaseYahtzee",
        "ChaseLargeStraight",
        "ChaseFullHouse",
        "ChaseStraight",
        "RerollAll",
        "ClinchUpperBonus",
        "SmartDump",
        "ScoreFullHouse",
        "ScoreLargeStraight",
      )) {
      ((combined[expectedKey] ?: 0) > 0).shouldBeTrue()
    }
    ((multiIntents["SealWin"] ?: 0) > 0).shouldBeTrue()
    ((multiIntents["ComebackSwing"] ?: 0) > 0 || (multiIntents["ProtectLead"] ?: 0) > 0)
      .shouldBeTrue()

    // All four pacing levels are exercised across real games.
    for (pacing in BotDecisionPacing.entries) {
      ((allPacing[pacing] ?: 0) > 0).shouldBeTrue()
    }
    (totalDecisions > 2_000).shouldBeTrue()
  }
}
