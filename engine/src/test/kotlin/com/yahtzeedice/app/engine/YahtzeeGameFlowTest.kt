package com.yahtzeedice.app.engine

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.Assert.assertSame
import org.junit.Test

class YahtzeeGameFlowTest {

  private fun rollFaces(state: YahtzeeGameState, vararg faces: Int): YahtzeeGameState {
    val iterator = faces.iterator()
    return YahtzeeRules.roll(state) { iterator.nextInt() }
  }

  @Test
  fun startNewGameTrimsAndClampsNamesFallsBackWhenBlankClampsMaxPlayersAndRejectsEmpty() {
    shouldThrow<IllegalArgumentException> { YahtzeeRules.startNewGame(emptyList()) }

    val oversized = "  ${"a".repeat(SetupPlayers.MAX_PLAYER_NAME_LENGTH + 20)}  "
    val state =
      YahtzeeRules.startNewGame(
        listOf(oversized, "   ", "\tBob\n", "", "Eve", "Frank", "Grace", "Heidi")
          .map(::SetupPlayer),
      )
    state.phase shouldBe GamePhase.PLAYING
    state.players.map { it.name } shouldBe
      listOf(
        "a".repeat(SetupPlayers.MAX_PLAYER_NAME_LENGTH),
        "Player 2",
        "Bob",
        "Player 4",
        "Eve",
        "Frank",
      )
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
    state = rollFaces(state, 6, 6, 6, 6, 6)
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
    state.rollsRemaining shouldBe YahtzeeRules.MAX_ROLLS_PER_TURN

    state = rollFaces(state, 2, 5, 3, 5, 1)
    state.rollCount shouldBe 1
    state.rollsRemaining shouldBe 2
    state.dice shouldBe listOf(2, 5, 3, 5, 1)
    state.canHold shouldBe true

    state = YahtzeeRules.toggleHold(state, 1)
    state = YahtzeeRules.toggleHold(state, 3)
    state = rollFaces(state, 5, 5, 5)
    state.dice shouldBe listOf(5, 5, 5, 5, 5)
    state.rollCount shouldBe 2
    state.rollsRemaining shouldBe 1

    state = YahtzeeRules.scoreCategory(state, YahtzeeCategory.YAHTZEE)
    state.currentPlayerIndex shouldBe 1
    state.rollCount shouldBe 0
    state.rollsRemaining shouldBe YahtzeeRules.MAX_ROLLS_PER_TURN
    state.players[0].scores[YahtzeeCategory.YAHTZEE] shouldBe 50
    state.canUndo shouldBe true

    // Undo restores Alice's exact roll state so she can choose a different box, and disables
    // itself.
    state = YahtzeeRules.undoLastScore(state)
    state.currentPlayerIndex shouldBe 0
    state.rollCount shouldBe 2
    state.rollsRemaining shouldBe 1
    state.dice shouldBe listOf(5, 5, 5, 5, 5)
    state.players[0].scores.isEmpty() shouldBe true
    state.canUndo shouldBe false
  }

  @Test
  fun rollRejectsInvalidDieFacesFromGenerator() {
    val playing = YahtzeeRules.startNewGame(listOf(SetupPlayer("Alice")))
    shouldThrow<IllegalArgumentException> { YahtzeeRules.roll(playing) { 0 } }
    shouldThrow<IllegalArgumentException> { YahtzeeRules.roll(playing) { 7 } }
  }

  @Test
  fun setHeldAppliesBatchFlagsCopiesDefensivelyValidatesSizeAndNoOpsWhenAppropriate() {
    val setupState = YahtzeeGameState()
    assertSame(setupState, YahtzeeRules.setHeld(setupState, listOf(true, false, true, false, true)))

    val freshPlaying = YahtzeeRules.startNewGame(listOf(SetupPlayer("Alice")))
    assertSame(
      freshPlaying,
      YahtzeeRules.setHeld(freshPlaying, listOf(true, false, false, false, false)),
    )

    val afterRoll1 = rollFaces(freshPlaying, 1, 2, 3, 4, 5)
    assertSame(afterRoll1, YahtzeeRules.setHeld(afterRoll1, YahtzeeRules.INITIAL_HELD))

    val callerMutable = mutableListOf(true, false, true, false, true)
    val heldState = YahtzeeRules.setHeld(afterRoll1, callerMutable)
    callerMutable[0] = false
    heldState.held shouldBe listOf(true, false, true, false, true)
    assertSame(heldState, YahtzeeRules.setHeld(heldState, listOf(true, false, true, false, true)))

    shouldThrow<IllegalArgumentException> { YahtzeeRules.setHeld(afterRoll1, emptyList()) }
    shouldThrow<IllegalArgumentException> {
      YahtzeeRules.setHeld(afterRoll1, listOf(true, false, true, false))
    }
    shouldThrow<IllegalArgumentException> {
      YahtzeeRules.setHeld(afterRoll1, listOf(true, false, true, false, true, false))
    }

    val afterRoll2 = YahtzeeRules.roll(heldState) { 6 }
    val allHeld = List(YahtzeeRules.DICE_COUNT) { true }
    YahtzeeRules.setHeld(afterRoll2, allHeld).held shouldBe allHeld

    val afterRoll3 = YahtzeeRules.roll(afterRoll2) { 4 }
    assertSame(afterRoll3, YahtzeeRules.setHeld(afterRoll3, allHeld))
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
    assertSame(
      setupState,
      YahtzeeRules.setHeld(setupState, listOf(true, false, false, false, false)),
    )
    assertSame(setupState, YahtzeeRules.scoreCategory(setupState, YahtzeeCategory.ONES))
    assertSame(setupState, YahtzeeRules.undoLastScore(setupState))

    val freshPlaying = YahtzeeRules.startNewGame(listOf(SetupPlayer("Alice")))
    assertSame(freshPlaying, YahtzeeRules.toggleHold(freshPlaying, 0))
    assertSame(
      freshPlaying,
      YahtzeeRules.setHeld(freshPlaying, listOf(true, false, false, false, false)),
    )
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
    assertSame(
      afterRoll3,
      YahtzeeRules.setHeld(afterRoll3, listOf(true, false, false, false, false)),
    )

    val afterScoringOnes = YahtzeeRules.scoreCategory(afterRoll3, YahtzeeCategory.ONES)
    afterRoll1 = YahtzeeRules.roll(afterScoringOnes) { 1 }
    assertSame(afterRoll1, YahtzeeRules.scoreCategory(afterRoll1, YahtzeeCategory.ONES))

    val invalidPlayerIndex = afterRoll1.copy(currentPlayerIndex = 5)
    assertSame(invalidPlayerIndex, YahtzeeRules.roll(invalidPlayerIndex) { 2 })
    assertSame(invalidPlayerIndex, YahtzeeRules.toggleHold(invalidPlayerIndex, 0))
    assertSame(
      invalidPlayerIndex,
      YahtzeeRules.setHeld(invalidPlayerIndex, listOf(true, false, false, false, false)),
    )
    assertSame(
      invalidPlayerIndex,
      YahtzeeRules.scoreCategory(invalidPlayerIndex, YahtzeeCategory.TWOS),
    )

    val gameOver = afterRoll1.copy(phase = GamePhase.GAME_OVER)
    assertSame(gameOver, YahtzeeRules.roll(gameOver) { 2 })
    assertSame(gameOver, YahtzeeRules.toggleHold(gameOver, 0))
    assertSame(gameOver, YahtzeeRules.setHeld(gameOver, listOf(true, false, false, false, false)))
    assertSame(gameOver, YahtzeeRules.scoreCategory(gameOver, YahtzeeCategory.TWOS))
  }

  @Test
  fun guardPropertiesAndRollsRemainingEnforcePhasePlayerAndRollCountInvariants() {
    val setup = YahtzeeGameState()
    setup.canRoll shouldBe false
    setup.canHold shouldBe false
    setup.canScore shouldBe false
    setup.rollsRemaining shouldBe 0
    setup.eligibleScores shouldBe emptyMap()

    val base = YahtzeeRules.startNewGame(listOf(SetupPlayer("Alice")))

    // rollCount = 0
    base.canRoll shouldBe true
    base.canHold shouldBe false
    base.canScore shouldBe false
    base.rollsRemaining shouldBe 3
    base.eligibleScores shouldBe emptyMap()

    // rollCount = 1
    val roll1 = base.copy(rollCount = 1, dice = listOf(1, 2, 3, 4, 5))
    roll1.canRoll shouldBe true
    roll1.canHold shouldBe true
    roll1.canScore shouldBe true
    roll1.rollsRemaining shouldBe 2
    roll1.eligibleScores.size shouldBe YahtzeeCategory.entries.size

    // rollCount = 2
    val roll2 = roll1.copy(rollCount = 2)
    roll2.canRoll shouldBe true
    roll2.canHold shouldBe true
    roll2.canScore shouldBe true
    roll2.rollsRemaining shouldBe 1
    roll2.eligibleScores.size shouldBe YahtzeeCategory.entries.size

    // rollCount = 3 (max rolls reached)
    val roll3 = roll1.copy(rollCount = 3)
    roll3.canRoll shouldBe false
    roll3.canHold shouldBe false
    roll3.canScore shouldBe true
    roll3.rollsRemaining shouldBe 0
    roll3.eligibleScores.size shouldBe YahtzeeCategory.entries.size

    // Out-of-range rollCounts (-1 and 4) are rejected by all guards.
    for (invalidRollCount in listOf(-1, YahtzeeRules.MAX_ROLLS_PER_TURN + 1)) {
      val invalid = roll1.copy(rollCount = invalidRollCount)
      invalid.canRoll shouldBe false
      invalid.canHold shouldBe false
      invalid.canScore shouldBe false
      invalid.rollsRemaining shouldBe 0
      invalid.eligibleScores shouldBe emptyMap()
    }

    // Missing currentPlayer disables all turn actions even during PLAYING.
    for (missingPlayer in
      listOf(
        roll1.copy(players = emptyList()),
        roll1.copy(currentPlayerIndex = -1),
        roll1.copy(currentPlayerIndex = 2),
      )) {
      missingPlayer.canRoll shouldBe false
      missingPlayer.canHold shouldBe false
      missingPlayer.canScore shouldBe false
      missingPlayer.rollsRemaining shouldBe 0
      missingPlayer.eligibleScores shouldBe emptyMap()
    }

    // GAME_OVER disables roll, hold, score, rollsRemaining, and eligibleScores.
    val gameOver = roll1.copy(phase = GamePhase.GAME_OVER)
    gameOver.canRoll shouldBe false
    gameOver.canHold shouldBe false
    gameOver.canScore shouldBe false
    gameOver.rollsRemaining shouldBe 0
    gameOver.eligibleScores shouldBe emptyMap()
  }

  @Test
  fun scoreCategoryValidatesDiceEvenWhenCategoryAlreadyScored() {
    val alreadyScoredOnes =
      YahtzeeGameState(
        phase = GamePhase.PLAYING,
        players = listOf(PlayerScorecard("Alice", scores = mapOf(YahtzeeCategory.ONES to 3))),
        currentPlayerIndex = 0,
        dice = listOf(0, 2, 3, 4, 5),
        rollCount = 1,
      )
    shouldThrow<IllegalArgumentException> {
      YahtzeeRules.scoreCategory(alreadyScoredOnes, YahtzeeCategory.ONES)
    }
    shouldThrow<IllegalArgumentException> {
      YahtzeeRules.scoreCategory(alreadyScoredOnes, YahtzeeCategory.TWOS)
    }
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

    state = rollFaces(state, 1, 1, 1, 2, 3)
    state = YahtzeeRules.scoreCategory(state, YahtzeeCategory.ONES)
    state.canUndo shouldBe true

    state = rollFaces(state, 2, 3, 4, 5, 6)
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
    state = rollFaces(state, 1, 1, 1, 2, 3)
    state = YahtzeeRules.scoreCategory(state, YahtzeeCategory.ONES)
    state.canUndo shouldBe true

    val setupWithSnapshot = state.copy(phase = GamePhase.SETUP)
    setupWithSnapshot.canUndo shouldBe false
    assertSame(setupWithSnapshot, YahtzeeRules.undoLastScore(setupWithSnapshot))
  }

  @Test
  fun startNewGameAndPlayAgainPreserveBotTypesAndAssignTierNames() {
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
        PlayerScorecard(name = "Monkey 1", type = PlayerType.Bot(BotIntelligence.MONKEY)),
        PlayerScorecard(name = "Expert 1", type = PlayerType.Bot(BotIntelligence.EXPERT)),
      )

    state = YahtzeeRules.roll(state) { 4 }
    state = YahtzeeRules.scoreCategory(state, YahtzeeCategory.FOURS)
    state.currentPlayerIndex shouldBe 1
    state.isCurrentPlayerBot shouldBe true

    val restarted = YahtzeeRules.playAgain(state)
    restarted.players shouldBe
      listOf(
        PlayerScorecard(name = "Alice", type = PlayerType.Human),
        PlayerScorecard(name = "Monkey 1", type = PlayerType.Bot(BotIntelligence.MONKEY)),
        PlayerScorecard(name = "Expert 1", type = PlayerType.Bot(BotIntelligence.EXPERT)),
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
  fun startNewGameAssignsPerTierNumberedNamesToBots() {
    val game =
      YahtzeeRules.startNewGame(
        listOf(
          SetupPlayer("Alice", PlayerType.Human),
          SetupPlayer("Ignored 1", PlayerType.Bot(BotIntelligence.BEGINNER)),
          SetupPlayer("Ignored 2", PlayerType.Bot(BotIntelligence.EXPERT)),
          SetupPlayer("Ignored 3", PlayerType.Bot(BotIntelligence.BEGINNER)),
        ),
      )

    game.players.map { it.name } shouldBe listOf("Alice", "Beginner 1", "Expert 1", "Beginner 2")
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

    state = rollFaces(state, 5, 2, 5, 4, 6)
    val finalHeld = listOf(true, false, true, false, false)
    state = YahtzeeRules.setHeld(state, finalHeld)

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
    state = rollFaces(state, 1, 2, 3, 4, 5)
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
