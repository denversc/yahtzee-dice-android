package com.yahtzeedice.app.ui

import com.yahtzeedice.app.engine.BotIntelligence
import com.yahtzeedice.app.engine.GamePhase
import com.yahtzeedice.app.engine.PlayerScorecard
import com.yahtzeedice.app.engine.PlayerType
import com.yahtzeedice.app.engine.ScoringHelpTarget
import com.yahtzeedice.app.engine.SetupPlayer
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeGameState
import com.yahtzeedice.app.engine.YahtzeeRules
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.floats.shouldBeGreaterThanOrEqual
import io.kotest.matchers.floats.shouldBeLessThanOrEqual
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.Test

class GameScreenLogicTest {

  @Test
  fun computeScorecardMetricsKeepsBonusProgressAtOrBelowCellFontAcrossPlayersViewportsAndFontScales() {
    val viewports =
      listOf(
        320f to 260f, // compact phone landscape / split-screen
        360f to 420f, // compact phone portrait
        412f to 640f, // standard phone portrait
        840f to 900f, // tablet portrait
      )
    val fontScales = listOf(0.85f, 1.0f, 1.5f, 2.0f)

    for (playerCount in YahtzeeRules.MIN_PLAYERS..YahtzeeRules.MAX_PLAYERS) {
      for ((widthDp, heightDp) in viewports) {
        for (fontScale in fontScales) {
          val metrics =
            computeScorecardMetrics(
              maxWidthDp = widthDp,
              maxHeightDp = heightDp,
              playerCount = playerCount,
              fontScale = fontScale,
            )

          // Bug Fix #8: clamping in dp before dividing by fontScale guarantees bonus progress
          // never exceeds regular score text even at 2.0x fontScale.
          metrics.soloBonusProgressFontSizeSp shouldBeLessThanOrEqual metrics.cellFontSizeSp
          metrics.multiBonusProgressFontSizeSp shouldBeLessThanOrEqual metrics.cellFontSizeSp
          metrics.iconSizeDp shouldBeGreaterThanOrEqual 21f
          metrics.iconColWidthDp shouldBeGreaterThanOrEqual MIN_ICON_COLUMN_WIDTH_DP
          metrics.minRowHeightDp shouldBeGreaterThanOrEqual MIN_ROW_HEIGHT_DP
          metrics.pillWidthDp shouldBeGreaterThanOrEqual 42f
          metrics.pillHeightDp shouldBeGreaterThanOrEqual 28f
        }
      }
    }
  }

  @Test
  fun computeScorecardMetricsFixesSoloBonusOverflowAt2xFontScaleInCompactViewport() {
    val compactSolo2x =
      computeScorecardMetrics(
        maxWidthDp = 360f,
        maxHeightDp = 250f,
        playerCount = 1,
        fontScale = 2.0f,
      )
    compactSolo2x.useScroll.shouldBeTrue()
    // Rendered dp sizes = sp * fontScale; regular score is ~20.16dp and bonus progress is 13dp.
    compactSolo2x.soloBonusProgressFontSizeSp shouldBeLessThanOrEqual compactSolo2x.cellFontSizeSp
    (compactSolo2x.soloBonusProgressFontSizeSp * 2.0f) shouldBe 13f

    val tallSolo1x =
      computeScorecardMetrics(
        maxWidthDp = 412f,
        maxHeightDp = 640f,
        playerCount = 1,
        fontScale = 1.0f,
      )
    val tallSoloSmallFont =
      computeScorecardMetrics(
        maxWidthDp = 412f,
        maxHeightDp = 640f,
        playerCount = 1,
        fontScale = 0.85f,
      )
    tallSolo1x.useScroll.shouldBeFalse()
    tallSoloSmallFont shouldBe tallSolo1x
  }

  @Test
  fun rollPreviewStateHandlesRoll1AfterSettleAndRolls2To3KeepUntilSettled() {
    val initialGame = YahtzeeRules.startNewGame(listOf(SetupPlayer("Alice")))
    var preview = RollPreviewState.initial(initialGame)
    preview.isRolling.shouldBeFalse()
    preview.displayedEligibleScores shouldBe emptyMap()

    // Roll 1 (AfterSettle): hides eligible scores until animation settles.
    val roll1 = rollWithFaces(initialGame, listOf(1, 2, 3, 4, 5))
    preview = preview.onGameChanged(roll1, rollAnimationEnabled = true)
    preview.isRolling.shouldBeTrue()
    preview.displayedEligibleScores shouldBe emptyMap()
    preview.lastSeenRollSeq shouldBe roll1.rollSequence

    // Holding a single die mid-roll keeps rolling state and hidden previews.
    val roll1PartialHold = YahtzeeRules.toggleHold(roll1, 0)
    preview = preview.onGameChanged(roll1PartialHold, rollAnimationEnabled = true)
    preview.isRolling.shouldBeTrue()
    preview.displayedEligibleScores shouldBe emptyMap()

    // Roll 1 settles -> reveals Roll 1 eligible scores.
    preview = preview.onRollSettled(roll1PartialHold)
    preview.isRolling.shouldBeFalse()
    preview.displayedEligibleScores shouldBe roll1PartialHold.eligibleScores

    // Roll 2 (KeepUntilSettled): retains Roll 1 scores until Roll 2 settles.
    val roll2 = rollWithFaces(roll1PartialHold, listOf(6, 6, 6, 6))
    preview = preview.onGameChanged(roll2, rollAnimationEnabled = true)
    preview.isRolling.shouldBeTrue()
    preview.displayedEligibleScores shouldBe roll1PartialHold.eligibleScores

    preview = preview.onRollSettled(roll2)
    preview.isRolling.shouldBeFalse()
    preview.displayedEligibleScores shouldBe roll2.eligibleScores

    // Roll 3 (KeepUntilSettled): retains Roll 2 scores until Roll 3 settles.
    val roll3 = rollWithFaces(roll2, listOf(2, 2, 2, 2))
    preview = preview.onGameChanged(roll3, rollAnimationEnabled = true)
    preview.isRolling.shouldBeTrue()
    preview.displayedEligibleScores shouldBe roll2.eligibleScores

    preview = preview.onRollSettled(roll3)
    preview.isRolling.shouldBeFalse()
    preview.displayedEligibleScores shouldBe roll3.eligibleScores
  }

  @Test
  fun rollPreviewStateHandlesAllFiveHeldAnimationDisabledRapidRerollAndUndo() {
    val start = YahtzeeRules.startNewGame(listOf(SetupPlayer("Alice")))
    val roll1 = rollWithFaces(start, listOf(5, 5, 5, 2, 3))

    // Animation disabled reveals immediately on Roll 1 without entering rolling state.
    val noAnim = RollPreviewState.initial(start).onGameChanged(roll1, rollAnimationEnabled = false)
    noAnim.isRolling.shouldBeFalse()
    noAnim.displayedEligibleScores shouldBe roll1.eligibleScores

    // All 5 held on Roll 2 skips rolling state and reveals immediately.
    val allHeldRoll1 =
      (0 until YahtzeeRules.DICE_COUNT).fold(roll1) { state, idx ->
        YahtzeeRules.toggleHold(state, idx)
      }
    val allHeldRoll2 = YahtzeeRules.roll(allHeldRoll1)
    val allHeldPreview =
      RollPreviewState.initial(allHeldRoll1)
        .onGameChanged(allHeldRoll2, rollAnimationEnabled = true)
    allHeldPreview.isRolling.shouldBeFalse()
    allHeldPreview.displayedEligibleScores shouldBe allHeldRoll2.eligibleScores

    // Rapid re-roll (Roll 1 -> Roll 2 before Roll 1 settles) stays rolling with empty scores.
    var rapid = RollPreviewState.initial(start).onGameChanged(roll1, rollAnimationEnabled = true)
    rapid.isRolling.shouldBeTrue()
    rapid.displayedEligibleScores shouldBe emptyMap()
    val rapidRoll2 = rollWithFaces(roll1, listOf(4, 4, 4, 4, 4))
    rapid = rapid.onGameChanged(rapidRoll2, rollAnimationEnabled = true)
    rapid.isRolling.shouldBeTrue()
    rapid.displayedEligibleScores shouldBe emptyMap()
    rapid = rapid.onRollSettled(rapidRoll2)
    rapid.isRolling.shouldBeFalse()
    rapid.displayedEligibleScores shouldBe rapidRoll2.eligibleScores

    // Scoring ends turn (rollCount = 0), and Undo keeps rollSequence unchanged -> no roll
    // animation.
    val scored = YahtzeeRules.scoreCategory(rapidRoll2, YahtzeeCategory.CHANCE)
    var afterScore = rapid.onGameChanged(scored, rollAnimationEnabled = true)
    afterScore.isRolling.shouldBeFalse()
    afterScore.displayedEligibleScores shouldBe emptyMap()

    val undone = YahtzeeRules.undoLastScore(scored)
    undone.rollSequence shouldBe rapidRoll2.rollSequence
    afterScore = afterScore.onGameChanged(undone, rollAnimationEnabled = true)
    afterScore.isRolling.shouldBeFalse()
    afterScore.displayedEligibleScores shouldBe undone.eligibleScores

    // Disabling animation mid-roll settles immediately.
    val midRoll = RollPreviewState.initial(start).onGameChanged(roll1, rollAnimationEnabled = true)
    val settledByToggle = midRoll.onGameChanged(roll1, rollAnimationEnabled = false)
    settledByToggle.isRolling.shouldBeFalse()
    settledByToggle.displayedEligibleScores shouldBe roll1.eligibleScores
  }

  @Test
  fun detectNewUpperBonusPlayerFiresOnlyOnLiveZeroToPositiveTransition() {
    val noBonus = PlayerScorecard(name = "Alice", scores = mapOf(YahtzeeCategory.SIXES to 30))
    val withBonus =
      PlayerScorecard(
        name = "Alice",
        scores =
          mapOf(
            YahtzeeCategory.FOURS to 16,
            YahtzeeCategory.FIVES to 20,
            YahtzeeCategory.SIXES to 30,
          ),
      )
    val bobNoBonus = PlayerScorecard(name = "Bob")
    val bobWithBonus = withBonus.copy(name = "Bob")

    // Live 0 -> 35 transition fires for transitioning player.
    detectNewUpperBonusPlayer(listOf(0), listOf(withBonus)) shouldBe 0
    detectNewUpperBonusPlayer(listOf(35, 0), listOf(withBonus, bobWithBonus)) shouldBe 1

    // Initial load (already had bonus) does not fire.
    detectNewUpperBonusPlayer(listOf(35), listOf(withBonus)).shouldBeNull()

    // Undo (35 -> 0) does not fire.
    detectNewUpperBonusPlayer(listOf(35), listOf(noBonus)).shouldBeNull()

    // Player count change does not fire.
    detectNewUpperBonusPlayer(listOf(0), listOf(withBonus, bobNoBonus)).shouldBeNull()
    detectNewUpperBonusPlayer(listOf(0, 0), listOf(withBonus)).shouldBeNull()

    // Restart / Play Again (all reset to 0) does not fire.
    detectNewUpperBonusPlayer(listOf(35, 35), listOf(PlayerScorecard("Alice"), bobNoBonus))
      .shouldBeNull()
  }

  @Test
  fun willScoringFinishGameDetectsFinalOpenSlotOnly() {
    val twelveScores =
      YahtzeeCategory.entries.filter { it != YahtzeeCategory.CHANCE }.associateWith { 10 }
    val elevenScores =
      YahtzeeCategory.entries
        .filter { it != YahtzeeCategory.CHANCE && it != YahtzeeCategory.YAHTZEE }
        .associateWith { 10 }
    val completeScores = YahtzeeCategory.entries.associateWith { 10 }

    val soloFinalTurn =
      YahtzeeGameState(
        phase = GamePhase.PLAYING,
        players = listOf(PlayerScorecard("Solo", scores = twelveScores)),
        currentPlayerIndex = 0,
        rollCount = 1,
      )
    willScoringFinishGame(soloFinalTurn, YahtzeeCategory.CHANCE).shouldBeTrue()
    willScoringFinishGame(soloFinalTurn, YahtzeeCategory.ONES).shouldBeFalse()

    val soloNotFinal =
      soloFinalTurn.copy(players = listOf(PlayerScorecard("Solo", scores = elevenScores)))
    willScoringFinishGame(soloNotFinal, YahtzeeCategory.CHANCE).shouldBeFalse()

    val multiFinalTurn =
      YahtzeeGameState(
        phase = GamePhase.PLAYING,
        players =
          listOf(
            PlayerScorecard("Alice", scores = completeScores),
            PlayerScorecard("Bob", scores = twelveScores),
          ),
        currentPlayerIndex = 1,
        rollCount = 1,
      )
    willScoringFinishGame(multiFinalTurn, YahtzeeCategory.CHANCE).shouldBeTrue()

    val multiSecondToLast =
      multiFinalTurn.copy(
        players =
          listOf(
            PlayerScorecard("Alice", scores = twelveScores),
            PlayerScorecard("Bob", scores = twelveScores),
          ),
        currentPlayerIndex = 0,
      )
    willScoringFinishGame(multiSecondToLast, YahtzeeCategory.CHANCE).shouldBeFalse()
  }

  @Test
  fun highlightedPlayerIndicesCoversPlayingSingleWinnerPartialTieAndAllTie() {
    // Single player never highlights columns.
    val soloPlaying = YahtzeeRules.startNewGame(listOf(SetupPlayer("Solo")))
    highlightedPlayerIndices(soloPlaying) shouldBe emptySet()
    highlightedPlayerIndices(soloPlaying.copy(phase = GamePhase.GAME_OVER)) shouldBe emptySet()

    // PLAYING multiplayer highlights only current player.
    val multiPlaying =
      YahtzeeGameState(
        phase = GamePhase.PLAYING,
        players = listOf(PlayerScorecard("A"), PlayerScorecard("B"), PlayerScorecard("C")),
        currentPlayerIndex = 1,
      )
    highlightedPlayerIndices(multiPlaying) shouldBe setOf(1)

    // GAME_OVER single winner.
    val singleWinner =
      YahtzeeGameState(
        phase = GamePhase.GAME_OVER,
        players =
          listOf(
            PlayerScorecard("A", mapOf(YahtzeeCategory.CHANCE to 15)),
            PlayerScorecard("B", mapOf(YahtzeeCategory.CHANCE to 28)),
            PlayerScorecard("C", mapOf(YahtzeeCategory.CHANCE to 20)),
          ),
      )
    highlightedPlayerIndices(singleWinner) shouldBe setOf(1)

    // GAME_OVER 2-of-3 tie highlights the two tied winners.
    val twoOfThreeTie =
      YahtzeeGameState(
        phase = GamePhase.GAME_OVER,
        players =
          listOf(
            PlayerScorecard("A", mapOf(YahtzeeCategory.CHANCE to 25)),
            PlayerScorecard("B", mapOf(YahtzeeCategory.CHANCE to 18)),
            PlayerScorecard("C", mapOf(YahtzeeCategory.CHANCE to 25)),
          ),
      )
    highlightedPlayerIndices(twoOfThreeTie) shouldBe setOf(0, 2)

    // GAME_OVER all-tied returns emptySet().
    val allTied =
      YahtzeeGameState(
        phase = GamePhase.GAME_OVER,
        players =
          listOf(
            PlayerScorecard("A", mapOf(YahtzeeCategory.CHANCE to 22)),
            PlayerScorecard("B", mapOf(YahtzeeCategory.CHANCE to 22)),
            PlayerScorecard("C", mapOf(YahtzeeCategory.CHANCE to 22)),
          ),
      )
    highlightedPlayerIndices(allTied) shouldBe emptySet()

    // SETUP never highlights.
    highlightedPlayerIndices(multiPlaying.copy(phase = GamePhase.SETUP)) shouldBe emptySet()
  }

  @Test
  fun presentationHelpersAndScoringHelpTargetCodecBehaveAsExpected() {
    val solo = YahtzeeRules.startNewGame(listOf(SetupPlayer("Alice")))
    val multi = YahtzeeRules.startNewGame(listOf(SetupPlayer("Alice"), SetupPlayer("Bob")))

    gameTopBarTitle(solo) shouldBe "Alice"
    gameTopBarTitle(solo.copy(phase = GamePhase.GAME_OVER)) shouldBe "Alice"
    gameTopBarTitle(multi) shouldBe "Alice"
    gameTopBarTitle(multi.copy(phase = GamePhase.GAME_OVER)) shouldBe "Final Scores"
    gameTopBarTitle(YahtzeeGameState()) shouldBe "Yahtzee"

    rollButtonLabel(solo.copy(rollCount = 0)) shouldBe "Roll Dice"
    rollButtonLabel(solo.copy(rollCount = 1)) shouldBe "Roll Again"
    rollButtonLabel(solo.copy(rollCount = 2)) shouldBe "Roll Again"
    rollButtonLabel(solo.copy(rollCount = 3)) shouldBe "Pick a box to score"

    diceTrayHeaderText(solo.copy(rollCount = 0)) shouldBe "Roll to start turn"
    diceTrayHeaderText(multi.copy(rollCount = 0)) shouldBe "Your turn, Alice"
    diceTrayHeaderText(solo.copy(rollCount = 1)) shouldBe "Roll 1 of 3"
    diceTrayHeaderText(solo.copy(rollCount = 2)) shouldBe "Roll 2 of 3"
    diceTrayHeaderText(solo.copy(rollCount = 3)) shouldBe "Roll 3 of 3"

    dieContentDescription(index = 0, face = 1, isHeld = false, isRolled = false) shouldBe
      "Die 1, not rolled yet"
    dieContentDescription(index = 2, face = 5, isHeld = false) shouldBe "Die 3, showing 5"
    dieContentDescription(index = 4, face = 6, isHeld = true) shouldBe "Die 5, showing 6, held"

    shouldStackGameOverBanner(maxWidthDp = 339f, fontScale = 1.0f).shouldBeTrue()
    shouldStackGameOverBanner(maxWidthDp = 340f, fontScale = 1.0f).shouldBeFalse()
    shouldStackGameOverBanner(maxWidthDp = 420f, fontScale = 1.35f).shouldBeTrue()
    shouldStackGameOverBanner(maxWidthDp = 420f, fontScale = 1.34f).shouldBeFalse()

    encodeScoringHelpTarget(null).shouldBeNull()
    decodeScoringHelpTarget(null).shouldBeNull()
    decodeScoringHelpTarget("UNKNOWN").shouldBeNull()
    decodeScoringHelpTarget("CAT:NO_SUCH_CATEGORY").shouldBeNull()

    val encodedBonus = encodeScoringHelpTarget(ScoringHelpTarget.UpperBonus)
    encodedBonus shouldBe "UPPER_BONUS"
    decodeScoringHelpTarget(encodedBonus) shouldBe ScoringHelpTarget.UpperBonus

    for (category in YahtzeeCategory.entries) {
      val target = ScoringHelpTarget.Category(category)
      val encoded = encodeScoringHelpTarget(target)
      encoded shouldBe "CAT:${category.name}"
      decodeScoringHelpTarget(encoded) shouldBe target
    }
  }

  @Test
  fun botPresentationHelpersHeaderLabelsAndSetupStackingBehaveAsExpected() {
    val soloBot =
      YahtzeeRules.startNewGame(
        listOf(SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.MONKEY))),
      )
    val mixedMulti =
      YahtzeeRules.startNewGame(
        listOf(
          SetupPlayer("Alice", PlayerType.Human),
          SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.MONKEY)),
          SetupPlayer("Bob", PlayerType.Human),
          SetupPlayer("Bot 2", PlayerType.Bot(BotIntelligence.EXPERT)),
        ),
      )

    // Solo bot before Roll 1 uses "<Bot Name>'s turn" instead of "Roll to start turn".
    diceTrayHeaderText(soloBot.copy(rollCount = 0)) shouldBe "Bot 1's turn"
    diceTrayHeaderText(soloBot.copy(rollCount = 2)) shouldBe "Roll 2 of 3"
    rollButtonLabel(soloBot.copy(rollCount = 0)) shouldBe "Bot 1 is playing..."
    rollButtonLabel(soloBot.copy(rollCount = 3)) shouldBe "Bot 1 is playing..."
    gameTopBarTitle(soloBot) shouldBe "Bot 1"
    gameTopBarTitle(soloBot.copy(phase = GamePhase.GAME_OVER)) shouldBe "Bot 1"

    // Multiplayer bot turn copy.
    val onBotTurn = mixedMulti.copy(currentPlayerIndex = 1, rollCount = 0)
    diceTrayHeaderText(onBotTurn) shouldBe "Bot 1's turn"
    rollButtonLabel(onBotTurn) shouldBe "Bot 1 is playing..."
    rollButtonLabel(onBotTurn, botStatusText = "Chasing Full House") shouldBe "Chasing Full House"
    rollButtonLabel(onBotTurn, botStatusText = "   ") shouldBe "Bot 1 is playing..."
    gameTopBarTitle(onBotTurn) shouldBe "Bot 1"
    gameTopBarTitle(onBotTurn.copy(phase = GamePhase.GAME_OVER)) shouldBe "Final Scores"

    // 2-player headers keep full names; 3-6 player headers use per-type P1/P2 & B1/B2.
    multiplayerHeaderLabels(
      listOf(
        PlayerScorecard("Alice", type = PlayerType.Human),
        PlayerScorecard("Bot 1", type = PlayerType.Bot(BotIntelligence.MONKEY)),
      ),
    ) shouldBe listOf("Alice", "Bot 1")
    multiplayerHeaderLabels(mixedMulti.players) shouldBe listOf("P1", "B1", "P2", "B2")
    multiplayerHeaderLabels(
      listOf(
        PlayerScorecard("Alpha", type = PlayerType.Bot(BotIntelligence.MONKEY)),
        PlayerScorecard("Beta", type = PlayerType.Bot(BotIntelligence.BEGINNER)),
        PlayerScorecard("Gamma", type = PlayerType.Bot(BotIntelligence.EXPERT)),
      ),
    ) shouldBe listOf("B1", "B2", "B3")

    // Setup adaptive stacking threshold.
    shouldStackSetupControls(maxWidthDp = 299f, fontScale = 1.0f).shouldBeTrue()
    shouldStackSetupControls(maxWidthDp = 300f, fontScale = 1.0f).shouldBeFalse()
    shouldStackSetupControls(maxWidthDp = 360f, fontScale = 1.35f).shouldBeTrue()
    shouldStackSetupControls(maxWidthDp = 360f, fontScale = 1.34f).shouldBeFalse()
  }

  @Test
  fun borderTraceRibbonEnvelopeFadesSmoothlyAcrossHeadAndTail() {
    borderTraceRibbonEnvelope(0f) shouldBe 1f
    borderTraceRibbonEnvelope(BORDER_TRACE_HEAD_SPAN) shouldBe 0f
    borderTraceRibbonEnvelope(-BORDER_TRACE_TAIL_SPAN) shouldBe 0f
    borderTraceRibbonEnvelope(0.4f) shouldBe 0f
    borderTraceRibbonEnvelope(-0.4f) shouldBe 0f
    (borderTraceRibbonEnvelope(-0.14f) > borderTraceRibbonEnvelope(-0.24f)).shouldBeTrue()
    (borderTraceRibbonEnvelope(0.05f) > borderTraceRibbonEnvelope(0.11f)).shouldBeTrue()
    // Tail fades more gently than the leading edge at equal absolute distance from peak.
    (borderTraceRibbonEnvelope(-0.10f) > borderTraceRibbonEnvelope(0.10f)).shouldBeTrue()
  }

  @Test
  fun borderTraceStartOffsetMsResumesAndWrapsCleanly() {
    borderTraceStartOffsetMs(0f, durationMs = 5_000) shouldBe 0
    borderTraceStartOffsetMs(0.5f, durationMs = 5_000) shouldBe 2_500
    borderTraceStartOffsetMs(1f, durationMs = 5_000) shouldBe 0
    borderTraceStartOffsetMs(1.25f, durationMs = 5_000) shouldBe 1_250
    borderTraceStartOffsetMs(-0.25f, durationMs = 5_000) shouldBe 3_750
    borderTraceStartOffsetMs(0.9999f, durationMs = 5_000) shouldBe 4_999
  }

  @Test
  fun surfaceSweepStartsAndEndsCompletelyOffCardWithSymmetricBellStops() {
    val width = 380f
    val height = 56f
    val corners = listOf(0f to 0f, width to 0f, 0f to height, width to height)

    fun gradientProjection(
      start: androidx.compose.ui.geometry.Offset,
      end: androidx.compose.ui.geometry.Offset,
      x: Float,
      y: Float,
    ): Float {
      val vx = end.x - start.x
      val vy = end.y - start.y
      return ((x - start.x) * vx + (y - start.y) * vy) / (vx * vx + vy * vy)
    }

    val (start0, end0) = surfaceSweepGradientEndpoints(width, height, progress = 0f)
    for ((x, y) in corners) {
      (gradientProjection(start0, end0, x, y) >= 0.9999f).shouldBeTrue()
    }

    val (startMid, endMid) = surfaceSweepGradientEndpoints(width, height, progress = 0.5f)
    val midProj = gradientProjection(startMid, endMid, width * 0.5f, height * 0.5f)
    (kotlin.math.abs(midProj - 0.5f) < 0.0001f).shouldBeTrue()

    val (start1, end1) = surfaceSweepGradientEndpoints(width, height, progress = 1f)
    for ((x, y) in corners) {
      (gradientProjection(start1, end1, x, y) <= 0.0001f).shouldBeTrue()
    }

    val stops = surfaceSweepColorStops(androidx.compose.ui.graphics.Color.White, peakAlpha = 0.2f)
    stops.first().first shouldBe 0f
    stops.first().second.alpha shouldBe 0f
    stops.last().first shouldBe 1f
    stops.last().second.alpha shouldBe 0f
    stops[4].first shouldBe 0.5f
    (kotlin.math.abs(stops[4].second.alpha - 0.2f) < 0.0001f).shouldBeTrue()
    // Symmetric bell curve around center.
    (kotlin.math.abs(stops[2].second.alpha - stops[6].second.alpha) < 0.0001f).shouldBeTrue()
    (stops[4].second.alpha > stops[3].second.alpha).shouldBeTrue()
    (stops[3].second.alpha > stops[2].second.alpha).shouldBeTrue()
    (stops[2].second.alpha > stops[1].second.alpha).shouldBeTrue()
  }

  private fun rollWithFaces(state: YahtzeeGameState, faces: List<Int>): YahtzeeGameState {
    var idx = 0
    return YahtzeeRules.roll(state) { faces[idx++] }
  }
}
