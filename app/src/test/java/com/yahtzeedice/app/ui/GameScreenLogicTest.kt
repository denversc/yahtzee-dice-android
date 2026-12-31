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
          metrics.bonusProgressFontSizeSp shouldBeLessThanOrEqual metrics.cellFontSizeSp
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
    compactSolo2x.bonusProgressFontSizeSp shouldBeLessThanOrEqual compactSolo2x.cellFontSizeSp
    (compactSolo2x.bonusProgressFontSizeSp * 2.0f) shouldBe 13f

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

    gameTopBarModel(solo) shouldBe
      GameTopBarModel(
        title = GameTopBarTitle.Player("Alice"),
        botTier = null,
        showBotChrome = false,
      )
    gameTopBarModel(solo.copy(phase = GamePhase.GAME_OVER)) shouldBe
      GameTopBarModel(
        title = GameTopBarTitle.Player("Alice"),
        botTier = null,
        showBotChrome = false,
      )
    gameTopBarModel(multi) shouldBe
      GameTopBarModel(
        title = GameTopBarTitle.Player("Alice"),
        botTier = null,
        showBotChrome = false,
      )
    gameTopBarModel(multi.copy(phase = GamePhase.GAME_OVER)) shouldBe
      GameTopBarModel(
        title = GameTopBarTitle.FinalScores,
        botTier = null,
        showBotChrome = false,
      )
    gameTopBarModel(YahtzeeGameState()) shouldBe
      GameTopBarModel(
        title = GameTopBarTitle.Yahtzee,
        botTier = null,
        showBotChrome = false,
      )

    rollButtonLabel(solo.copy(rollCount = 0)) shouldBe RollButtonLabel.RollDice
    rollButtonLabel(solo.copy(rollCount = 1)) shouldBe RollButtonLabel.RollAgain
    rollButtonLabel(solo.copy(rollCount = 2)) shouldBe RollButtonLabel.RollAgain
    rollButtonLabel(solo.copy(rollCount = 3)) shouldBe RollButtonLabel.ChooseCategory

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

    // Solo bot copy.
    botStatusLabel(soloBot.copy(rollCount = 0)) shouldBe BotStatusLabel.Playing("Bot 1")
    botStatusLabel(soloBot.copy(rollCount = 3)) shouldBe BotStatusLabel.Playing("Bot 1")
    gameTopBarModel(soloBot) shouldBe
      GameTopBarModel(
        title = GameTopBarTitle.Player("Bot 1"),
        botTier = BotIntelligence.MONKEY,
        showBotChrome = true,
      )
    gameTopBarModel(soloBot.copy(phase = GamePhase.GAME_OVER)) shouldBe
      GameTopBarModel(
        title = GameTopBarTitle.Player("Bot 1"),
        botTier = BotIntelligence.MONKEY,
        showBotChrome = true,
      )

    // Multiplayer bot turn copy.
    val onBotTurn = mixedMulti.copy(currentPlayerIndex = 1, rollCount = 0)
    botStatusLabel(onBotTurn) shouldBe BotStatusLabel.Playing("Bot 1")
    botStatusLabel(onBotTurn, botStatusText = "Chasing Full House") shouldBe
      BotStatusLabel.Custom("Chasing Full House")
    botStatusLabel(onBotTurn, botStatusText = "   ") shouldBe BotStatusLabel.Playing("Bot 1")
    gameTopBarModel(onBotTurn) shouldBe
      GameTopBarModel(
        title = GameTopBarTitle.Player("Bot 1"),
        botTier = BotIntelligence.MONKEY,
        showBotChrome = true,
      )
    gameTopBarModel(onBotTurn.copy(phase = GamePhase.GAME_OVER)) shouldBe
      GameTopBarModel(
        title = GameTopBarTitle.FinalScores,
        botTier = null,
        showBotChrome = false,
      )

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

  private fun rollWithFaces(state: YahtzeeGameState, faces: List<Int>): YahtzeeGameState {
    var idx = 0
    return YahtzeeRules.roll(state) { faces[idx++] }
  }
}
