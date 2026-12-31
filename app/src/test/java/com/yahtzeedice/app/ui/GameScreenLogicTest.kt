package com.yahtzeedice.app.ui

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

          // Clamping in dp before dividing by fontScale guarantees bonus progress never exceeds
          // regular score text even at 2.0x fontScale.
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
    compactSolo2x.bonusProgressFontSizeSp shouldBeLessThanOrEqual compactSolo2x.cellFontSizeSp
    (compactSolo2x.bonusProgressFontSizeSp * 2.0f) shouldBe 13f
  }

  @Test
  fun computeScorecardMetricsTreatsSubUnityFontScaleSameAsNormalScale() {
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
  fun rollPreviewStateHidesRoll1UntilSettledAndKeepsPriorScoresOnRolls2And3() {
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
  fun rollPreviewStateRevealsImmediatelyWhenRollAnimationDisabledOrToggledOffMidRoll() {
    val start = YahtzeeRules.startNewGame(listOf(SetupPlayer("Alice")))
    val roll1 = rollWithFaces(start, listOf(5, 5, 5, 2, 3))

    val noAnim = RollPreviewState.initial(start).onGameChanged(roll1, rollAnimationEnabled = false)
    noAnim.isRolling.shouldBeFalse()
    noAnim.displayedEligibleScores shouldBe roll1.eligibleScores

    val midRoll = RollPreviewState.initial(start).onGameChanged(roll1, rollAnimationEnabled = true)
    val settledByToggle = midRoll.onGameChanged(roll1, rollAnimationEnabled = false)
    settledByToggle.isRolling.shouldBeFalse()
    settledByToggle.displayedEligibleScores shouldBe roll1.eligibleScores
  }

  @Test
  fun rollPreviewStateRevealsImmediatelyWhenAllFiveDiceHeld() {
    val start = YahtzeeRules.startNewGame(listOf(SetupPlayer("Alice")))
    val roll1 = rollWithFaces(start, listOf(5, 5, 5, 2, 3))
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
  }

  @Test
  fun rollPreviewStateStaysRollingWithEmptyScoresOnRapidRerollBeforeRoll1Settles() {
    val start = YahtzeeRules.startNewGame(listOf(SetupPlayer("Alice")))
    val roll1 = rollWithFaces(start, listOf(5, 5, 5, 2, 3))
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
  }

  @Test
  fun rollPreviewStateClearsOnScoreAndSkipsAnimationOnUndo() {
    val start = YahtzeeRules.startNewGame(listOf(SetupPlayer("Alice")))
    val roll1 = rollWithFaces(start, listOf(4, 4, 4, 4, 4))
    val settled = RollPreviewState.initial(start).onGameChanged(roll1, false)

    val scored = YahtzeeRules.scoreCategory(roll1, YahtzeeCategory.CHANCE)
    val afterScore = settled.onGameChanged(scored, rollAnimationEnabled = true)
    afterScore.isRolling.shouldBeFalse()
    afterScore.displayedEligibleScores shouldBe emptyMap()

    val undone = YahtzeeRules.undoLastScore(scored)
    undone.rollSequence shouldBe roll1.rollSequence
    val afterUndo = afterScore.onGameChanged(undone, rollAnimationEnabled = true)
    afterUndo.isRolling.shouldBeFalse()
    afterUndo.displayedEligibleScores shouldBe undone.eligibleScores
  }

  @Test
  fun rollPreviewStateShortCircuitsBotTurnsWithoutExposingEligibleScores() {
    val botGame =
      YahtzeeRules.startNewGame(
        listOf(
          SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.EXPERT)),
          SetupPlayer("Alice", PlayerType.Human),
        ),
      )
    val botRoll1 = rollWithFaces(botGame, listOf(6, 6, 6, 5, 5))

    // Initial state on an already-rolled bot turn never computes or exposes eligible scores.
    val initialOnBotRoll = RollPreviewState.initial(botRoll1)
    initialOnBotRoll.isRolling.shouldBeFalse()
    initialOnBotRoll.displayedEligibleScores shouldBe emptyMap()

    // Live bot roll and settle stay non-rolling with empty scores while tracking rollSequence.
    var preview = RollPreviewState.initial(botGame)
    preview = preview.onGameChanged(botRoll1, rollAnimationEnabled = true)
    preview.isRolling.shouldBeFalse()
    preview.displayedEligibleScores shouldBe emptyMap()
    preview.lastSeenRollSeq shouldBe botRoll1.rollSequence

    preview = preview.onRollSettled(botRoll1)
    preview.isRolling.shouldBeFalse()
    preview.displayedEligibleScores shouldBe emptyMap()

    // Handing off from bot to human resumes normal animated preview behavior on human Roll 1.
    val afterBotScores = YahtzeeRules.scoreCategory(botRoll1, YahtzeeCategory.FULL_HOUSE)
    preview = preview.onGameChanged(afterBotScores, rollAnimationEnabled = true)
    preview.isRolling.shouldBeFalse()
    preview.displayedEligibleScores shouldBe emptyMap()

    val humanRoll1 = rollWithFaces(afterBotScores, listOf(1, 2, 3, 4, 5))
    preview = preview.onGameChanged(humanRoll1, rollAnimationEnabled = true)
    preview.isRolling.shouldBeTrue()
    preview.displayedEligibleScores shouldBe emptyMap()

    preview = preview.onRollSettled(humanRoll1)
    preview.isRolling.shouldBeFalse()
    preview.displayedEligibleScores shouldBe humanRoll1.eligibleScores
  }

  @Test
  fun detectNewUpperBonusPlayerFiresOnlyOnLiveZeroToPositiveTransition() {
    val withBonus = scorecardWithUpperBonus("Alice")
    val bobWithBonus = scorecardWithUpperBonus("Bob")

    detectNewUpperBonusPlayer(listOf(0), listOf(withBonus)) shouldBe 0
    detectNewUpperBonusPlayer(listOf(35, 0), listOf(withBonus, bobWithBonus)) shouldBe 1
  }

  @Test
  fun detectNewUpperBonusPlayerIgnoresInitialLoadUndoPlayerCountChangeAndRestart() {
    val noBonus = PlayerScorecard(name = "Alice", scores = mapOf(YahtzeeCategory.SIXES to 30))
    val withBonus = scorecardWithUpperBonus("Alice")
    val bobNoBonus = PlayerScorecard(name = "Bob")

    // Initial load (already had bonus).
    detectNewUpperBonusPlayer(listOf(35), listOf(withBonus)).shouldBeNull()
    // Undo (35 -> 0).
    detectNewUpperBonusPlayer(listOf(35), listOf(noBonus)).shouldBeNull()
    // Player count change.
    detectNewUpperBonusPlayer(listOf(0), listOf(withBonus, bobNoBonus)).shouldBeNull()
    detectNewUpperBonusPlayer(listOf(0, 0), listOf(withBonus)).shouldBeNull()
    // Restart / Play Again (all reset to 0).
    detectNewUpperBonusPlayer(listOf(35, 35), listOf(PlayerScorecard("Alice"), bobNoBonus))
      .shouldBeNull()
  }

  @Test
  fun detectNewUpperBonusPlayerSkipsBotsWhenIncludeBotsIsFalseWhileKeepingHumans() {
    val botWithBonus =
      scorecardWithUpperBonus("Bot 1").copy(type = PlayerType.Bot(BotIntelligence.INTERMEDIATE))
    val aliceWithBonus = scorecardWithUpperBonus("Alice")

    // Bot earning upper bonus fires when includeBots = true, skipped when includeBots = false.
    detectNewUpperBonusPlayer(listOf(0), listOf(botWithBonus), includeBots = true) shouldBe 0
    detectNewUpperBonusPlayer(listOf(0), listOf(botWithBonus), includeBots = false).shouldBeNull()

    // When both a bot (index 0) and a human (index 1) transition 0 -> 35 together while
    // includeBots = false, the human still celebrates instead of being blocked by the bot.
    detectNewUpperBonusPlayer(
      previousBonuses = listOf(0, 0),
      players = listOf(botWithBonus, aliceWithBonus),
      includeBots = false,
    ) shouldBe 1
  }

  @Test
  fun highlightedPlayerIndicesIsEmptyInSoloAndSetupPhases() {
    val soloPlaying = YahtzeeRules.startNewGame(listOf(SetupPlayer("Solo")))
    val multiSetup =
      YahtzeeGameState(
        phase = GamePhase.SETUP,
        players = listOf(PlayerScorecard("A"), PlayerScorecard("B")),
        currentPlayerIndex = 0,
      )

    highlightedPlayerIndices(soloPlaying) shouldBe emptySet()
    highlightedPlayerIndices(soloPlaying.copy(phase = GamePhase.GAME_OVER)) shouldBe emptySet()
    highlightedPlayerIndices(multiSetup) shouldBe emptySet()
  }

  @Test
  fun highlightedPlayerIndicesHighlightsActivePlayerInMultiplayerPlaying() {
    val multiPlaying =
      YahtzeeGameState(
        phase = GamePhase.PLAYING,
        players = listOf(PlayerScorecard("A"), PlayerScorecard("B"), PlayerScorecard("C")),
        currentPlayerIndex = 1,
      )

    highlightedPlayerIndices(multiPlaying) shouldBe setOf(1)
    highlightedPlayerIndices(multiPlaying, isBlankInstantStart = true) shouldBe emptySet()
  }

  @Test
  fun highlightedPlayerIndicesHighlightsWinnersAndClearsAllWayTieOnGameOver() {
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

    highlightedPlayerIndices(singleWinner) shouldBe setOf(1)
    highlightedPlayerIndices(twoOfThreeTie) shouldBe setOf(0, 2)
    highlightedPlayerIndices(allTied) shouldBe emptySet()
  }

  @Test
  fun gameTopBarModelShowsFallbackTitleWhenNoPlayersExist() {
    gameTopBarModel(YahtzeeGameState()) shouldBe
      GameTopBarModel(
        title = GameTopBarTitle.Yahtzee,
        botTier = null,
        showBotChrome = false,
      )
  }

  @Test
  fun gameTopBarModelShowsHumanPlayerNameWithoutBotChrome() {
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
  }

  @Test
  fun gameTopBarModelShowsBotChromeWithTierDuringSoloAndMultiplayerBotTurns() {
    val soloBot =
      YahtzeeRules.startNewGame(
        listOf(SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.MONKEY))),
      )
    val multiBotTurn =
      YahtzeeRules.startNewGame(
          listOf(
            SetupPlayer("Alice", PlayerType.Human),
            SetupPlayer("Bot 2", PlayerType.Bot(BotIntelligence.EXPERT)),
          ),
        )
        .copy(currentPlayerIndex = 1)

    gameTopBarModel(soloBot) shouldBe
      GameTopBarModel(
        title = GameTopBarTitle.Player("Monkey 1"),
        botTier = BotIntelligence.MONKEY,
        showBotChrome = true,
      )
    gameTopBarModel(soloBot.copy(phase = GamePhase.GAME_OVER)) shouldBe
      GameTopBarModel(
        title = GameTopBarTitle.Player("Monkey 1"),
        botTier = BotIntelligence.MONKEY,
        showBotChrome = true,
      )
    val multiAdvancedTurn =
      YahtzeeRules.startNewGame(
          listOf(
            SetupPlayer("Alice", PlayerType.Human),
            SetupPlayer("Bot 2", PlayerType.Bot(BotIntelligence.ADVANCED)),
          ),
        )
        .copy(currentPlayerIndex = 1)

    gameTopBarModel(multiBotTurn) shouldBe
      GameTopBarModel(
        title = GameTopBarTitle.Player("Expert 1"),
        botTier = BotIntelligence.EXPERT,
        showBotChrome = true,
      )
    gameTopBarModel(multiAdvancedTurn) shouldBe
      GameTopBarModel(
        title = GameTopBarTitle.Player("Advanced 1"),
        botTier = BotIntelligence.ADVANCED,
        showBotChrome = true,
      )
    gameTopBarModel(multiAdvancedTurn, isBlankInstantStart = true) shouldBe
      GameTopBarModel(
        title = GameTopBarTitle.Yahtzee,
        botTier = null,
        showBotChrome = false,
      )
  }

  @Test
  fun gameTopBarModelShowsFinalScoresWithoutBotChromeOnMultiplayerGameOver() {
    val multiHumanGameOver =
      YahtzeeRules.startNewGame(listOf(SetupPlayer("Alice"), SetupPlayer("Bob")))
        .copy(phase = GamePhase.GAME_OVER)
    val multiBotGameOver =
      YahtzeeRules.startNewGame(
          listOf(
            SetupPlayer("Alice", PlayerType.Human),
            SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.INTERMEDIATE)),
          ),
        )
        .copy(currentPlayerIndex = 1, phase = GamePhase.GAME_OVER)

    val expected =
      GameTopBarModel(
        title = GameTopBarTitle.FinalScores,
        botTier = null,
        showBotChrome = false,
      )
    gameTopBarModel(multiHumanGameOver) shouldBe expected
    gameTopBarModel(multiBotGameOver) shouldBe expected
  }

  @Test
  fun rollButtonLabelMapsRollCountsToTypedLabels() {
    val solo = YahtzeeRules.startNewGame(listOf(SetupPlayer("Alice")))

    rollButtonLabel(solo.copy(rollCount = 0)) shouldBe RollButtonLabel.RollDice
    rollButtonLabel(solo.copy(rollCount = 1)) shouldBe RollButtonLabel.RollAgain
    rollButtonLabel(solo.copy(rollCount = 2)) shouldBe RollButtonLabel.RollAgain
    rollButtonLabel(solo.copy(rollCount = 3)) shouldBe RollButtonLabel.ChooseCategory
  }

  @Test
  fun botStatusLabelUsesCustomTextWhenPresentAndFallsBackToPlaying() {
    val botGame =
      YahtzeeRules.startNewGame(
        listOf(SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.BEGINNER))),
      )

    botStatusLabel(botGame) shouldBe BotStatusLabel.Playing("Beginner 1")
    botStatusLabel(botGame, botStatusText = "   ") shouldBe BotStatusLabel.Playing("Beginner 1")
    botStatusLabel(botGame, botStatusText = "Chasing Full House") shouldBe
      BotStatusLabel.Custom("Chasing Full House")
    botStatusLabel(YahtzeeGameState()) shouldBe BotStatusLabel.Playing("")
  }

  @Test
  fun multiplayerHeaderLabelsUsesFullNamesForTwoPlayersAndCompactLabelsForThreeOrMore() {
    multiplayerHeaderLabels(
      listOf(
        PlayerScorecard("Alice", type = PlayerType.Human),
        PlayerScorecard("Bot 1", type = PlayerType.Bot(BotIntelligence.MONKEY)),
      ),
    ) shouldBe listOf("Alice", "Bot 1")

    multiplayerHeaderLabels(
      listOf(
        PlayerScorecard("Alice", type = PlayerType.Human),
        PlayerScorecard("Bot 1", type = PlayerType.Bot(BotIntelligence.MONKEY)),
        PlayerScorecard("Bob", type = PlayerType.Human),
        PlayerScorecard("Bot 2", type = PlayerType.Bot(BotIntelligence.EXPERT)),
      ),
    ) shouldBe listOf("P1", "B1", "P2", "B2")

    multiplayerHeaderLabels(
      listOf(
        PlayerScorecard("Alpha", type = PlayerType.Bot(BotIntelligence.MONKEY)),
        PlayerScorecard("Beta", type = PlayerType.Bot(BotIntelligence.BEGINNER)),
        PlayerScorecard("Gamma", type = PlayerType.Bot(BotIntelligence.EXPERT)),
      ),
    ) shouldBe listOf("B1", "B2", "B3")
  }

  @Test
  fun shouldStackGameOverBannerTriggersOnNarrowWidthOrLargeFontScale() {
    shouldStackGameOverBanner(maxWidthDp = 339f, fontScale = 1.0f).shouldBeTrue()
    shouldStackGameOverBanner(maxWidthDp = 340f, fontScale = 1.0f).shouldBeFalse()
    shouldStackGameOverBanner(maxWidthDp = 420f, fontScale = 1.35f).shouldBeTrue()
    shouldStackGameOverBanner(maxWidthDp = 420f, fontScale = 1.34f).shouldBeFalse()
  }

  private fun scorecardWithUpperBonus(name: String): PlayerScorecard =
    PlayerScorecard(
      name = name,
      scores =
        mapOf(
          YahtzeeCategory.FOURS to 16,
          YahtzeeCategory.FIVES to 20,
          YahtzeeCategory.SIXES to 30,
        ),
    )

  private fun rollWithFaces(state: YahtzeeGameState, faces: List<Int>): YahtzeeGameState {
    var idx = 0
    return YahtzeeRules.roll(state) { faces[idx++] }
  }
}
