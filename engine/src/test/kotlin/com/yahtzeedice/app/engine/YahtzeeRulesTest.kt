package com.yahtzeedice.app.engine

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.Assert.assertSame
import org.junit.Test

class YahtzeeRulesTest {

  @Test
  fun upperSectionScoresMatchingFacesOnly() {
    val dice = listOf(1, 2, 2, 5, 6)
    YahtzeeRules.standardScore(dice, YahtzeeCategory.ONES) shouldBe 1
    YahtzeeRules.standardScore(dice, YahtzeeCategory.TWOS) shouldBe 4
    YahtzeeRules.standardScore(dice, YahtzeeCategory.THREES) shouldBe 0
    YahtzeeRules.standardScore(dice, YahtzeeCategory.FOURS) shouldBe 0
    YahtzeeRules.standardScore(dice, YahtzeeCategory.FIVES) shouldBe 5
    YahtzeeRules.standardScore(dice, YahtzeeCategory.SIXES) shouldBe 6
  }

  @Test
  fun threeAndFourOfAKindScoreSumWhenMatched() {
    YahtzeeRules.standardScore(listOf(3, 3, 3, 2, 5), YahtzeeCategory.THREE_OF_A_KIND) shouldBe 16
    YahtzeeRules.standardScore(listOf(3, 3, 3, 2, 5), YahtzeeCategory.FOUR_OF_A_KIND) shouldBe 0
    YahtzeeRules.standardScore(listOf(4, 4, 4, 4, 2), YahtzeeCategory.THREE_OF_A_KIND) shouldBe 18
    YahtzeeRules.standardScore(listOf(4, 4, 4, 4, 2), YahtzeeCategory.FOUR_OF_A_KIND) shouldBe 18
    YahtzeeRules.standardScore(listOf(6, 6, 6, 6, 6), YahtzeeCategory.FOUR_OF_A_KIND) shouldBe 30
  }

  @Test
  fun fullHouseRequiresExactThreeAndTwo() {
    YahtzeeRules.standardScore(listOf(2, 2, 5, 5, 5), YahtzeeCategory.FULL_HOUSE) shouldBe 25
    YahtzeeRules.standardScore(listOf(5, 5, 5, 5, 5), YahtzeeCategory.FULL_HOUSE) shouldBe 0
    YahtzeeRules.standardScore(listOf(2, 2, 2, 2, 5), YahtzeeCategory.FULL_HOUSE) shouldBe 0
  }

  @Test
  fun straightsHandleDuplicatesAndOutOfOrderDice() {
    YahtzeeRules.standardScore(listOf(4, 2, 3, 1, 2), YahtzeeCategory.SMALL_STRAIGHT) shouldBe 30
    YahtzeeRules.standardScore(listOf(4, 2, 3, 1, 2), YahtzeeCategory.LARGE_STRAIGHT) shouldBe 0
    YahtzeeRules.standardScore(listOf(6, 3, 5, 4, 3), YahtzeeCategory.SMALL_STRAIGHT) shouldBe 30
    YahtzeeRules.standardScore(listOf(6, 2, 5, 4, 3), YahtzeeCategory.SMALL_STRAIGHT) shouldBe 30
    YahtzeeRules.standardScore(listOf(6, 2, 5, 4, 3), YahtzeeCategory.LARGE_STRAIGHT) shouldBe 40
    YahtzeeRules.standardScore(listOf(1, 2, 4, 5, 6), YahtzeeCategory.SMALL_STRAIGHT) shouldBe 0
  }

  @Test
  fun yahtzeeAndChanceScoreCorrectly() {
    YahtzeeRules.standardScore(listOf(1, 1, 1, 1, 1), YahtzeeCategory.YAHTZEE) shouldBe
      YahtzeeRules.YAHTZEE_POINTS
    YahtzeeRules.standardScore(listOf(6, 6, 6, 6, 6), YahtzeeCategory.YAHTZEE) shouldBe
      YahtzeeRules.YAHTZEE_POINTS
    YahtzeeRules.standardScore(listOf(6, 6, 6, 6, 5), YahtzeeCategory.YAHTZEE) shouldBe 0

    YahtzeeRules.standardScore(listOf(1, 2, 3, 4, 5), YahtzeeCategory.CHANCE) shouldBe 15
    YahtzeeRules.standardScore(listOf(6, 6, 6, 6, 6), YahtzeeCategory.CHANCE) shouldBe 30
    YahtzeeRules.standardScore(listOf(1, 1, 1, 1, 1), YahtzeeCategory.CHANCE) shouldBe 5
  }

  @Test
  fun validateDiceRejectsInvalidCountsAndFaces() {
    shouldThrow<IllegalArgumentException> {
      YahtzeeRules.standardScore(emptyList(), YahtzeeCategory.CHANCE)
    }
    shouldThrow<IllegalArgumentException> {
      YahtzeeRules.standardScore(listOf(1, 2, 3, 4), YahtzeeCategory.CHANCE)
    }
    shouldThrow<IllegalArgumentException> {
      YahtzeeRules.standardScore(listOf(1, 2, 3, 4, 5, 6), YahtzeeCategory.CHANCE)
    }
    shouldThrow<IllegalArgumentException> {
      YahtzeeRules.standardScore(listOf(0, 2, 3, 4, 5), YahtzeeCategory.CHANCE)
    }
    shouldThrow<IllegalArgumentException> {
      YahtzeeRules.standardScore(listOf(1, 2, 3, 4, 7), YahtzeeCategory.CHANCE)
    }
    shouldThrow<IllegalArgumentException> {
      YahtzeeRules.eligibleScores(listOf(1, 2, 3), PlayerScorecard(name = "A"))
    }
    val playing = YahtzeeRules.startNewGame(listOf(SetupPlayer("Alice")))
    shouldThrow<IllegalArgumentException> { YahtzeeRules.roll(playing) { 0 } }
    shouldThrow<IllegalArgumentException> { YahtzeeRules.roll(playing) { 7 } }
  }

  @Test
  fun upperBonusAwards35AtExactly63() {
    val at62 =
      PlayerScorecard(
        name = "A",
        scores =
          mapOf(
            YahtzeeCategory.ONES to 2,
            YahtzeeCategory.TWOS to 6,
            YahtzeeCategory.THREES to 9,
            YahtzeeCategory.FOURS to 12,
            YahtzeeCategory.FIVES to 15,
            YahtzeeCategory.SIXES to 18,
          ),
      )
    at62.upperSubtotal shouldBe 62
    at62.upperBonus shouldBe 0
    at62.upperComplete shouldBe true

    val at63 = at62.copy(scores = at62.scores + (YahtzeeCategory.ONES to 3))
    at63.upperSubtotal shouldBe 63
    at63.upperBonus shouldBe 35
    at63.upperTotal shouldBe 98
    at63.lowerSubtotal shouldBe 0
    at63.grandTotal shouldBe 98
  }

  @Test
  fun subsequentYahtzeeAfter50UsesStandardScoringWithoutBonusOrJoker() {
    val alice =
      PlayerScorecard(
        name = "Alice",
        scores = mapOf(YahtzeeCategory.YAHTZEE to 50),
      )
    val dice = listOf(4, 4, 4, 4, 4)

    val eligible = YahtzeeRules.eligibleScores(dice, alice)
    eligible.size shouldBe 12
    eligible[YahtzeeCategory.FOURS] shouldBe 20
    eligible[YahtzeeCategory.THREE_OF_A_KIND] shouldBe 20
    eligible[YahtzeeCategory.FOUR_OF_A_KIND] shouldBe 20
    eligible[YahtzeeCategory.CHANCE] shouldBe 20
    eligible[YahtzeeCategory.FULL_HOUSE] shouldBe 0
    eligible[YahtzeeCategory.SMALL_STRAIGHT] shouldBe 0
    eligible[YahtzeeCategory.LARGE_STRAIGHT] shouldBe 0

    var state =
      YahtzeeGameState(
        phase = GamePhase.PLAYING,
        players = listOf(alice),
        currentPlayerIndex = 0,
        dice = dice,
        rollCount = 1,
      )
    state = YahtzeeRules.scoreCategory(state, YahtzeeCategory.FOURS)
    state.players[0].scores[YahtzeeCategory.FOURS] shouldBe 20
    state.players[0].grandTotal shouldBe 70
  }

  @Test
  fun startNewGameTrimsNamesFallsBackWhenBlankClampsMaxPlayersAndRejectsEmpty() {
    shouldThrow<IllegalArgumentException> { YahtzeeRules.startNewGame(emptyList()) }

    val state =
      YahtzeeRules.startNewGame(
        listOf("  Alice  ", "   ", "\tBob\n", "", "Eve", "Frank", "Grace", "Heidi")
          .map(::SetupPlayer),
      )
    state.phase shouldBe GamePhase.PLAYING
    state.players.map { it.name } shouldBe
      listOf("Alice", "Player 2", "Bob", "Player 4", "Eve", "Frank")
    state.currentPlayerIndex shouldBe 0
    state.dice shouldBe YahtzeeRules.INITIAL_DICE
    state.held shouldBe YahtzeeRules.INITIAL_HELD
    state.rollCount shouldBe 0
    state.rollSequence shouldBe 0
    state.lastScoreSnapshot shouldBe null
  }

  @Test
  fun playAgainResetsGameWhilePreservingPlayerNames() {
    var state = YahtzeeRules.startNewGame(listOf(SetupPlayer("Alice"), SetupPlayer("Bob")))
    val firstRoll = listOf(6, 6, 6, 6, 6).iterator()
    state = YahtzeeRules.roll(state) { firstRoll.next() }
    state = YahtzeeRules.scoreCategory(state, YahtzeeCategory.YAHTZEE)

    val restarted = YahtzeeRules.playAgain(state)
    restarted.phase shouldBe GamePhase.PLAYING
    restarted.players shouldBe
      listOf(PlayerScorecard(name = "Alice"), PlayerScorecard(name = "Bob"))
    restarted.currentPlayerIndex shouldBe 0
    restarted.dice shouldBe YahtzeeRules.INITIAL_DICE
    restarted.held shouldBe YahtzeeRules.INITIAL_HELD
    restarted.rollCount shouldBe 0
    restarted.rollSequence shouldBe 0
    restarted.lastScoreSnapshot shouldBe null
  }

  @Test
  fun rollHoldScoreAndUndoFlowWorksAcrossMultiplePlayers() {
    var state = YahtzeeRules.startNewGame(listOf(SetupPlayer("Alice"), SetupPlayer("Bob")))
    state.canRoll shouldBe true
    state.canHold shouldBe false
    state.canScore shouldBe false

    val firstRoll = listOf(2, 5, 3, 5, 1).iterator()
    state = YahtzeeRules.roll(state) { firstRoll.next() }
    state.rollCount shouldBe 1
    state.dice shouldBe listOf(2, 5, 3, 5, 1)
    state.canHold shouldBe true

    state = YahtzeeRules.toggleHold(state, 1)
    state = YahtzeeRules.toggleHold(state, 3)
    val secondRoll = listOf(5, 5, 5).iterator()
    state = YahtzeeRules.roll(state) { secondRoll.next() }
    state.dice shouldBe listOf(5, 5, 5, 5, 5)
    state.rollCount shouldBe 2

    state = YahtzeeRules.scoreCategory(state, YahtzeeCategory.YAHTZEE)
    state.currentPlayerIndex shouldBe 1
    state.rollCount shouldBe 0
    state.players[0].scores[YahtzeeCategory.YAHTZEE] shouldBe 50
    state.canUndo shouldBe true

    // Undo restores Alice's exact roll state so she can choose a different box, and disables
    // itself.
    state = YahtzeeRules.undoLastScore(state)
    state.currentPlayerIndex shouldBe 0
    state.rollCount shouldBe 2
    state.dice shouldBe listOf(5, 5, 5, 5, 5)
    state.players[0].scores.isEmpty() shouldBe true
    state.canUndo shouldBe false
  }

  @Test
  fun rollSequenceIncrementsOnRollAndIsPreservedAcrossScoreAndUndo() {
    var state = YahtzeeRules.startNewGame(listOf(SetupPlayer("Alice"), SetupPlayer("Bob")))
    state.rollSequence shouldBe 0

    state = YahtzeeRules.roll(state) { 2 }
    state.rollSequence shouldBe 1

    state = YahtzeeRules.roll(state) { 3 }
    state.rollSequence shouldBe 2

    state = YahtzeeRules.scoreCategory(state, YahtzeeCategory.THREES)
    state.rollSequence shouldBe 2

    state = YahtzeeRules.undoLastScore(state)
    state.rollSequence shouldBe 2

    state = YahtzeeRules.roll(state) { 4 }
    state.rollSequence shouldBe 3

    state = YahtzeeRules.scoreCategory(state, YahtzeeCategory.FOURS)
    state.rollSequence shouldBe 3

    state = YahtzeeRules.roll(state) { 5 }
    state.rollSequence shouldBe 4
  }

  @Test
  fun noOpGuardsReturnExactStateReference() {
    val setupState = YahtzeeGameState()
    assertSame(setupState, YahtzeeRules.roll(setupState) { 1 })
    assertSame(setupState, YahtzeeRules.toggleHold(setupState, 0))
    assertSame(setupState, YahtzeeRules.scoreCategory(setupState, YahtzeeCategory.ONES))
    assertSame(setupState, YahtzeeRules.undoLastScore(setupState))

    val freshPlaying = YahtzeeRules.startNewGame(listOf(SetupPlayer("Alice")))
    assertSame(freshPlaying, YahtzeeRules.toggleHold(freshPlaying, 0))
    assertSame(freshPlaying, YahtzeeRules.scoreCategory(freshPlaying, YahtzeeCategory.ONES))
    assertSame(freshPlaying, YahtzeeRules.undoLastScore(freshPlaying))

    var afterRoll1 = YahtzeeRules.roll(freshPlaying) { 3 }
    assertSame(afterRoll1, YahtzeeRules.toggleHold(afterRoll1, -1))
    assertSame(afterRoll1, YahtzeeRules.toggleHold(afterRoll1, YahtzeeRules.DICE_COUNT))
    assertSame(afterRoll1, YahtzeeRules.undoLastScore(afterRoll1))

    val afterRoll2 = YahtzeeRules.roll(afterRoll1) { 4 }
    val afterRoll3 = YahtzeeRules.roll(afterRoll2) { 5 }
    assertSame(afterRoll3, YahtzeeRules.roll(afterRoll3) { 6 })
    assertSame(afterRoll3, YahtzeeRules.toggleHold(afterRoll3, 0))

    val afterScoringOnes = YahtzeeRules.scoreCategory(afterRoll3, YahtzeeCategory.ONES)
    afterRoll1 = YahtzeeRules.roll(afterScoringOnes) { 1 }
    assertSame(afterRoll1, YahtzeeRules.scoreCategory(afterRoll1, YahtzeeCategory.ONES))

    val invalidPlayerIndex = afterRoll1.copy(currentPlayerIndex = 5)
    assertSame(
      invalidPlayerIndex,
      YahtzeeRules.scoreCategory(invalidPlayerIndex, YahtzeeCategory.TWOS),
    )

    val gameOver = afterRoll1.copy(phase = GamePhase.GAME_OVER)
    assertSame(gameOver, YahtzeeRules.roll(gameOver) { 2 })
    assertSame(gameOver, YahtzeeRules.toggleHold(gameOver, 0))
    assertSame(gameOver, YahtzeeRules.scoreCategory(gameOver, YahtzeeCategory.TWOS))
  }

  @Test
  fun scoreCategoryWrapsAroundAndSkipsCompletedPlayers() {
    val allScores = YahtzeeCategory.entries.associateWith { 10 }
    val almostDone = allScores - YahtzeeCategory.CHANCE
    val alice =
      PlayerScorecard(
        name = "Alice",
        scores = almostDone - YahtzeeCategory.ONES - YahtzeeCategory.TWOS,
      )
    val bob = PlayerScorecard(name = "Bob", scores = allScores)
    val carol = PlayerScorecard(name = "Carol", scores = almostDone)

    var state =
      YahtzeeGameState(
        phase = GamePhase.PLAYING,
        players = listOf(alice, bob, carol),
        currentPlayerIndex = 0,
        dice = listOf(1, 1, 2, 3, 4),
        rollCount = 1,
      )

    // Alice scores ONES -> skips completed Bob (index 1) and lands on Carol (index 2).
    state = YahtzeeRules.scoreCategory(state, YahtzeeCategory.ONES)
    state.phase shouldBe GamePhase.PLAYING
    state.currentPlayerIndex shouldBe 2

    // Carol scores her final category -> wraps around to Alice (index 0).
    state = YahtzeeRules.roll(state) { 5 }
    state = YahtzeeRules.scoreCategory(state, YahtzeeCategory.CHANCE)
    state.phase shouldBe GamePhase.PLAYING
    state.currentPlayerIndex shouldBe 0
    state.players[2].isComplete shouldBe true

    // Alice scores TWOS while Bob & Carol are complete -> wraps back to Alice (index 0).
    state = YahtzeeRules.roll(state) { 2 }
    state = YahtzeeRules.scoreCategory(state, YahtzeeCategory.TWOS)
    state.phase shouldBe GamePhase.PLAYING
    state.currentPlayerIndex shouldBe 0

    // Alice scores her final category -> all players complete -> GAME_OVER.
    state = YahtzeeRules.roll(state) { 6 }
    state = YahtzeeRules.scoreCategory(state, YahtzeeCategory.CHANCE)
    state.phase shouldBe GamePhase.GAME_OVER
    state.currentPlayerIndex shouldBe 0
    state.players.all { it.isComplete } shouldBe true
  }

  @Test
  fun undoIsDisabledAsSoonAsDiceAreRolledAgain() {
    var state = YahtzeeRules.startNewGame(listOf(SetupPlayer("Alice"), SetupPlayer("Bob")))
    state.canUndo shouldBe false

    val aliceRoll = listOf(1, 1, 1, 2, 3).iterator()
    state = YahtzeeRules.roll(state) { aliceRoll.next() }
    state = YahtzeeRules.scoreCategory(state, YahtzeeCategory.ONES)
    state.canUndo shouldBe true

    val bobRoll = listOf(2, 3, 4, 5, 6).iterator()
    state = YahtzeeRules.roll(state) { bobRoll.next() }
    state.canUndo shouldBe false
    state.lastScoreSnapshot shouldBe null
    assertSame(state, YahtzeeRules.undoLastScore(state))
  }

  @Test
  fun undoRemainsEnabledOnGameOverImmediatelyAfterFinalScore() {
    val almostDone =
      YahtzeeCategory.entries.filter { it != YahtzeeCategory.CHANCE }.associateWith { 10 }
    var state =
      YahtzeeGameState(
        phase = GamePhase.PLAYING,
        players = listOf(PlayerScorecard(name = "Alice", scores = almostDone)),
        currentPlayerIndex = 0,
        dice = listOf(3, 4, 5, 6, 6),
        rollCount = 2,
      )
    state = YahtzeeRules.scoreCategory(state, YahtzeeCategory.CHANCE)
    state.phase shouldBe GamePhase.GAME_OVER
    state.canUndo shouldBe true

    state = YahtzeeRules.undoLastScore(state)
    state.phase shouldBe GamePhase.PLAYING
    state.rollCount shouldBe 2
    state.dice shouldBe listOf(3, 4, 5, 6, 6)
    state.players[0].scores.containsKey(YahtzeeCategory.CHANCE) shouldBe false
    state.canUndo shouldBe false
  }

  @Test
  fun undoIsDisabledDuringSetupEvenWhenLastScoreSnapshotIsRetained() {
    var state = YahtzeeRules.startNewGame(listOf(SetupPlayer("Alice"), SetupPlayer("Bob")))
    val firstRoll = listOf(1, 1, 1, 2, 3).iterator()
    state = YahtzeeRules.roll(state) { firstRoll.next() }
    state = YahtzeeRules.scoreCategory(state, YahtzeeCategory.ONES)
    state.canUndo shouldBe true

    val setupWithSnapshot = state.copy(phase = GamePhase.SETUP)
    setupWithSnapshot.canUndo shouldBe false
    assertSame(setupWithSnapshot, YahtzeeRules.undoLastScore(setupWithSnapshot))
  }

  @Test
  fun categoriesExposeFullDisplayNamesAndOfficialSectionPartitions() {
    YahtzeeCategory.upperCategories shouldBe
      listOf(
        YahtzeeCategory.ONES,
        YahtzeeCategory.TWOS,
        YahtzeeCategory.THREES,
        YahtzeeCategory.FOURS,
        YahtzeeCategory.FIVES,
        YahtzeeCategory.SIXES,
      )
    YahtzeeCategory.lowerCategories shouldBe
      listOf(
        YahtzeeCategory.THREE_OF_A_KIND,
        YahtzeeCategory.FOUR_OF_A_KIND,
        YahtzeeCategory.FULL_HOUSE,
        YahtzeeCategory.SMALL_STRAIGHT,
        YahtzeeCategory.LARGE_STRAIGHT,
        YahtzeeCategory.YAHTZEE,
        YahtzeeCategory.CHANCE,
      )
    YahtzeeCategory.entries.map { it.displayName } shouldBe
      listOf(
        "Ones",
        "Twos",
        "Threes",
        "Fours",
        "Fives",
        "Sixes",
        "Three of a Kind",
        "Four of a Kind",
        "Full House",
        "Small Straight",
        "Large Straight",
        "Yahtzee",
        "Chance",
      )
  }

  @Test
  fun startNewGameAndPlayAgainPreserveBotTypesAndFallbackBlankBotNames() {
    val setup =
      listOf(
        SetupPlayer("  Alice ", PlayerType.Human),
        SetupPlayer("   ", PlayerType.Bot(BotIntelligence.MONKEY)),
        SetupPlayer("Robo", PlayerType.Bot(BotIntelligence.EXPERT)),
      )
    var state = YahtzeeRules.startNewGame(setup)
    state.hasBots shouldBe true
    state.isCurrentPlayerBot shouldBe false
    state.players shouldBe
      listOf(
        PlayerScorecard(name = "Alice", type = PlayerType.Human),
        PlayerScorecard(name = "Bot 2", type = PlayerType.Bot(BotIntelligence.MONKEY)),
        PlayerScorecard(name = "Robo", type = PlayerType.Bot(BotIntelligence.EXPERT)),
      )

    state = YahtzeeRules.roll(state) { 4 }
    state = YahtzeeRules.scoreCategory(state, YahtzeeCategory.FOURS)
    state.currentPlayerIndex shouldBe 1
    state.isCurrentPlayerBot shouldBe true

    val restarted = YahtzeeRules.playAgain(state)
    restarted.players shouldBe
      listOf(
        PlayerScorecard(name = "Alice", type = PlayerType.Human),
        PlayerScorecard(name = "Bot 2", type = PlayerType.Bot(BotIntelligence.MONKEY)),
        PlayerScorecard(name = "Robo", type = PlayerType.Bot(BotIntelligence.EXPERT)),
      )
    restarted.currentPlayerIndex shouldBe 0
    restarted.hasBots shouldBe true
  }

  @Test
  fun undoIsDisabledWheneverGameContainsAnyBot() {
    var state =
      YahtzeeRules.startNewGame(
        listOf(
          SetupPlayer("Alice", PlayerType.Human),
          SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.MONKEY)),
        ),
      )
    state = YahtzeeRules.roll(state) { 3 }
    state = YahtzeeRules.scoreCategory(state, YahtzeeCategory.THREES)

    state.hasBots shouldBe true
    state.lastScoreSnapshot shouldBe null
    state.canUndo shouldBe false
    assertSame(state, YahtzeeRules.undoLastScore(state))

    // Even if a TurnSnapshot is manually present on a bot game, canUndo remains false.
    val forcedSnapshot =
      state.copy(
        lastScoreSnapshot =
          TurnSnapshot(
            players = state.players,
            currentPlayerIndex = 0,
            dice = listOf(3, 3, 3, 3, 3),
            held = YahtzeeRules.INITIAL_HELD,
            rollCount = 1,
          ),
      )
    forcedSnapshot.canUndo shouldBe false
    assertSame(forcedSnapshot, YahtzeeRules.undoLastScore(forcedSnapshot))
  }

  @Test
  fun allBotGamesAreSupportedFromOneToSixBots() {
    val soloBot =
      YahtzeeRules.startNewGame(
        listOf(SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.BEGINNER))),
      )
    soloBot.hasBots shouldBe true
    soloBot.isCurrentPlayerBot shouldBe true
    soloBot.players.single().botIntelligence shouldBe BotIntelligence.BEGINNER

    val sixBots =
      YahtzeeRules.startNewGame(
        List(YahtzeeRules.MAX_PLAYERS) { idx ->
          SetupPlayer(
            name = "Bot ${idx + 1}",
            type = PlayerType.Bot(BotIntelligence.entries[idx % BotIntelligence.entries.size]),
          )
        },
      )
    sixBots.players.size shouldBe YahtzeeRules.MAX_PLAYERS
    sixBots.players.all { it.isBot } shouldBe true
    sixBots.isCurrentPlayerBot shouldBe true
  }

  @Test
  fun botScorePreservesFinalDiceAndHeldConfigurationUntilNextRoll() {
    var state =
      YahtzeeRules.startNewGame(
        listOf(
          SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.MONKEY)),
          SetupPlayer("Alice", PlayerType.Human),
        ),
      )
    state.showDiceBeforeRoll shouldBe false
    state.hasVisibleDice shouldBe false

    val faces = listOf(5, 2, 5, 4, 6).iterator()
    state = YahtzeeRules.roll(state) { faces.next() }
    state = YahtzeeRules.toggleHold(state, 0)
    state = YahtzeeRules.toggleHold(state, 2)
    val finalHeld = listOf(true, false, true, false, false)

    // Bot 1 scores -> preserves exact dice & held while advancing to Alice at rollCount = 0.
    state = YahtzeeRules.scoreCategory(state, YahtzeeCategory.FIVES)
    state.currentPlayerIndex shouldBe 1
    state.rollCount shouldBe 0
    state.dice shouldBe listOf(5, 2, 5, 4, 6)
    state.held shouldBe finalHeld
    state.showDiceBeforeRoll shouldBe true
    state.hasVisibleDice shouldBe true
    state.canRoll shouldBe true
    state.canHold shouldBe false
    state.canScore shouldBe false
    state.eligibleScores shouldBe emptyMap()

    // Alice rolls -> clears showDiceBeforeRoll, resets held, and rolls all 5 dice fresh.
    val aliceFaces = listOf(1, 2, 3, 4, 5).iterator()
    state = YahtzeeRules.roll(state) { aliceFaces.next() }
    state.rollCount shouldBe 1
    state.dice shouldBe listOf(1, 2, 3, 4, 5)
    state.held shouldBe YahtzeeRules.INITIAL_HELD
    state.showDiceBeforeRoll shouldBe false
    state.hasVisibleDice shouldBe true

    // Human scores -> clears dice back to INITIAL_DICE and hides dice until next roll.
    state = YahtzeeRules.scoreCategory(state, YahtzeeCategory.LARGE_STRAIGHT)
    state.currentPlayerIndex shouldBe 0
    state.rollCount shouldBe 0
    state.dice shouldBe YahtzeeRules.INITIAL_DICE
    state.held shouldBe YahtzeeRules.INITIAL_HELD
    state.showDiceBeforeRoll shouldBe false
    state.hasVisibleDice shouldBe false
  }

  @Test
  fun finalBotScoreOnGameOverClearsShowDiceBeforeRoll() {
    val almostComplete =
      YahtzeeCategory.entries.filter { it != YahtzeeCategory.CHANCE }.associateWith { 10 }
    var state =
      YahtzeeGameState(
        phase = GamePhase.PLAYING,
        players =
          listOf(
            PlayerScorecard(
              name = "Bot 1",
              scores = almostComplete,
              type = PlayerType.Bot(BotIntelligence.MONKEY),
            ),
          ),
        currentPlayerIndex = 0,
        dice = listOf(6, 6, 5, 4, 3),
        held = listOf(true, true, false, false, false),
        rollCount = 2,
      )
    state = YahtzeeRules.scoreCategory(state, YahtzeeCategory.CHANCE)
    state.phase shouldBe GamePhase.GAME_OVER
    state.showDiceBeforeRoll shouldBe false
    state.hasVisibleDice shouldBe false
    state.dice shouldBe YahtzeeRules.INITIAL_DICE
    state.held shouldBe YahtzeeRules.INITIAL_HELD
  }
}
