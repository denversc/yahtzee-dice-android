package com.yahtzeedice.app.ui

import com.yahtzeedice.app.data.ActionFeedbackSettings
import com.yahtzeedice.app.data.AppSettings
import com.yahtzeedice.app.data.GameSession
import com.yahtzeedice.app.data.LastScoredCell
import com.yahtzeedice.app.data.PersistedData
import com.yahtzeedice.app.data.ThemeMode
import com.yahtzeedice.app.data.VibrationSettings
import com.yahtzeedice.app.engine.BotIntelligence
import com.yahtzeedice.app.engine.GamePhase
import com.yahtzeedice.app.engine.PlayerScorecard
import com.yahtzeedice.app.engine.PlayerType
import com.yahtzeedice.app.engine.SetupPlayer
import com.yahtzeedice.app.engine.SetupPlayers
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeGameState
import com.yahtzeedice.app.engine.YahtzeeRules
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class YahtzeeViewModelTest {

  @get:Rule val mainDispatcherRule = MainDispatcherRule()

  @Test
  fun hydratesPersistedStateAndSettingsOnStartup() = runTest {
    val persistedState =
      YahtzeeGameState(
        phase = GamePhase.PLAYING,
        players =
          listOf(
            PlayerScorecard(name = "Alice", scores = mapOf(YahtzeeCategory.ONES to 3)),
            PlayerScorecard(name = "Bot 1", type = PlayerType.Bot(BotIntelligence.EXPERT)),
          ),
        currentPlayerIndex = 1,
        rollCount = 0,
        rollSequence = 5,
      )
    val persistedSettings =
      AppSettings(
        themeMode = ThemeMode.DARK,
        hideStatusBar = false,
        rollAnimationEnabled = false,
        vibration = VibrationSettings(actions = ActionFeedbackSettings(rollDice = false)),
        sound = ActionFeedbackSettings(undoScore = false),
      )
    val lastScored = LastScoredCell(playerIndex = 0, category = YahtzeeCategory.ONES)
    val persistence =
      FakeGamePersistence(
        PersistedData(
          session =
            GameSession(
              state = persistedState,
              lastScoredCells = listOf(lastScored),
              lastPlayers = listOf(SetupPlayer("Old Name")),
            ),
          settings = persistedSettings,
        ),
      )

    val viewModel = YahtzeeViewModel(persistence)
    viewModel.uiState.value.isLoaded shouldBe false

    advanceUntilIdle()

    val ui = viewModel.uiState.value
    ui.isLoaded shouldBe true
    ui.game shouldBe persistedState
    ui.setupPlayers shouldBe
      listOf(
        SetupPlayer("Alice", PlayerType.Human),
        SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.EXPERT)),
      )
    ui.canCancelSetup shouldBe false
    ui.settings shouldBe persistedSettings
    ui.lastScoredCells shouldBe listOf(lastScored)
    ui.scoreEventSequence shouldBe 0
  }

  @Test
  fun hydratesLastPlayersWhenPersistedGameHasNoPlayers() = runTest {
    val persistedRoster =
      listOf(
        SetupPlayer("Dana", PlayerType.Human),
        SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.MONKEY)),
      )
    val persistence =
      FakeGamePersistence(
        PersistedData(
          session =
            GameSession(
              state = YahtzeeGameState(phase = GamePhase.SETUP),
              lastPlayers = persistedRoster,
            ),
        ),
      )
    val viewModel = YahtzeeViewModel(persistence)
    advanceUntilIdle()

    viewModel.uiState.value.setupPlayers shouldBe persistedRoster
  }

  @Test
  fun updateSettingsUpdatesStateAndSkipsPersistenceOnNoOp() = runTest {
    val persistence = FakeGamePersistence()
    val viewModel = YahtzeeViewModel(persistence)
    advanceUntilIdle()

    viewModel.updateSettings { it }
    advanceUntilIdle()
    persistence.savedSettings.size shouldBe 0

    viewModel.updateSettings {
      it.copy(
        themeMode = ThemeMode.LIGHT,
        hideStatusBar = false,
        vibration = it.vibration.copy(actions = it.vibration.actions.copy(holdDie = false)),
      )
    }
    advanceUntilIdle()

    val expected =
      AppSettings(
        themeMode = ThemeMode.LIGHT,
        hideStatusBar = false,
        vibration = VibrationSettings(actions = ActionFeedbackSettings(holdDie = false)),
      )
    viewModel.uiState.value.settings shouldBe expected
    persistence.savedSettings shouldBe listOf(expected)
  }

  @Test
  fun setupPlayerRosterSupportsHumansBotsTierUpdatesAndBounds() = runTest {
    val persistence = FakeGamePersistence()
    val viewModel = YahtzeeViewModel(persistence)
    advanceUntilIdle()

    viewModel.uiState.value.setupPlayers shouldBe SetupPlayers.DEFAULT_PLAYERS

    viewModel.addSetupHuman()
    viewModel.addSetupBot(BotIntelligence.BEGINNER)
    viewModel.uiState.value.setupPlayers shouldBe
      listOf(
        SetupPlayer("Player 1", PlayerType.Human, colorIndex = 0),
        SetupPlayer("Player 2", PlayerType.Human, colorIndex = 1),
        SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.BEGINNER), colorIndex = 2),
      )

    // Updating a bot's tier keeps its name; updating a human slot is ignored.
    viewModel.updateSetupBotIntelligence(1, BotIntelligence.EXPERT)
    viewModel.uiState.value.setupPlayers[1] shouldBe
      SetupPlayer("Player 2", PlayerType.Human, colorIndex = 1)
    viewModel.updateSetupBotIntelligence(2, BotIntelligence.EXPERT)
    viewModel.uiState.value.setupPlayers[2] shouldBe
      SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.EXPERT), colorIndex = 2)

    // Remove middle player and add human -> picks smallest unused "Player 2".
    viewModel.removeSetupPlayer(1)
    viewModel.addSetupHuman()
    viewModel.uiState.value.setupPlayers.map { it.name } shouldBe
      listOf("Player 1", "Bot 1", "Player 2")

    // Update name clamps to MAX_PLAYER_NAME_LENGTH and ignores out-of-bounds index.
    val longName = "X".repeat(SetupPlayers.MAX_PLAYER_NAME_LENGTH + 20)
    viewModel.updateSetupPlayerName(0, longName)
    viewModel.updateSetupPlayerName(99, "Ignored")
    viewModel.uiState.value.setupPlayers[0].name shouldBe
      "X".repeat(SetupPlayers.MAX_PLAYER_NAME_LENGTH)

    // Respects MAX_PLAYERS bound and allows deleting down to zero players.
    repeat(10) { viewModel.addSetupBot(BotIntelligence.EXPERT) }
    viewModel.uiState.value.setupPlayers.size shouldBe YahtzeeRules.MAX_PLAYERS

    repeat(10) { viewModel.removeSetupPlayer(0) }
    viewModel.uiState.value.setupPlayers shouldBe emptyList()

    // Starting a game with no players is a no-op.
    viewModel.startGameFromSetup()
    advanceUntilIdle()
    viewModel.uiState.value.game.phase shouldBe GamePhase.SETUP
    viewModel.uiState.value.game.players shouldBe emptyList()
  }

  @Test
  fun addSetupBotTracksSessionDefaultAndMostRecentlyAddedBot() = runTest {
    val persistence = FakeGamePersistence()
    val viewModel = YahtzeeViewModel(persistence)
    advanceUntilIdle()

    // Fresh install with no bots has no default until the user chooses one.
    viewModel.uiState.value.defaultBotIntelligence shouldBe null

    // Explicit choice sets the session default for subsequent adds.
    viewModel.addSetupBot(BotIntelligence.BEGINNER)
    advanceUntilIdle()
    viewModel.uiState.value.defaultBotIntelligence shouldBe BotIntelligence.BEGINNER
    viewModel.uiState.value.setupPlayers.last() shouldBe
      SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.BEGINNER), colorIndex = 1)

    viewModel.addSetupBot(viewModel.uiState.value.defaultBotIntelligence!!)
    advanceUntilIdle()
    viewModel.uiState.value.setupPlayers.last() shouldBe
      SetupPlayer("Bot 2", PlayerType.Bot(BotIntelligence.BEGINNER), colorIndex = 2)

    // Changing the most-recently-added bot (index 2) updates the default.
    viewModel.updateSetupBotIntelligence(2, BotIntelligence.INTERMEDIATE)
    advanceUntilIdle()
    viewModel.uiState.value.defaultBotIntelligence shouldBe BotIntelligence.INTERMEDIATE

    // Changing an earlier bot (index 1) leaves the default unaffected.
    viewModel.updateSetupBotIntelligence(1, BotIntelligence.MONKEY)
    advanceUntilIdle()
    viewModel.uiState.value.defaultBotIntelligence shouldBe BotIntelligence.INTERMEDIATE

    // Reordering keeps tracking the same most-recently-added bot (index 2 -> index 0).
    viewModel.moveSetupPlayer(2, 0)
    viewModel.updateSetupBotIntelligence(0, BotIntelligence.EXPERT)
    advanceUntilIdle()
    viewModel.uiState.value.defaultBotIntelligence shouldBe BotIntelligence.EXPERT

    // Deleting all bots still remembers the session default for subsequent Add Bot taps.
    repeat(3) { viewModel.removeSetupPlayer(0) }
    advanceUntilIdle()
    viewModel.uiState.value.setupPlayers shouldBe emptyList()
    viewModel.uiState.value.defaultBotIntelligence shouldBe BotIntelligence.EXPERT

    // Reloading an empty draft with no active game falls back to DEFAULT_PLAYERS and prompts again.
    val reloadedEmpty =
      YahtzeeViewModel(
        FakeGamePersistence(PersistedData(session = persistence.savedSessions.last())),
      )
    advanceUntilIdle()
    reloadedEmpty.uiState.value.setupPlayers shouldBe SetupPlayers.DEFAULT_PLAYERS
    reloadedEmpty.uiState.value.defaultBotIntelligence shouldBe null

    // Adding a bot in-session still uses the remembered EXPERT default.
    viewModel.addSetupBot(viewModel.uiState.value.defaultBotIntelligence!!)
    advanceUntilIdle()
    viewModel.uiState.value.setupPlayers.single().botIntelligence shouldBe BotIntelligence.EXPERT

    // Reloading with unanimous persisted bots derives EXPERT as default.
    val reloadedUnanimous =
      YahtzeeViewModel(
        FakeGamePersistence(PersistedData(session = persistence.savedSessions.last())),
      )
    advanceUntilIdle()
    reloadedUnanimous.uiState.value.defaultBotIntelligence shouldBe BotIntelligence.EXPERT
  }

  @Test
  fun openNewGameSetupDerivesUnanimousBotDefaultAndPromptsWhenMixed() = runTest {
    val persistence = FakeGamePersistence()
    val viewModel = YahtzeeViewModel(persistence)
    advanceUntilIdle()

    // Start a game with two unanimous BEGINNER bots.
    viewModel.setOrderRandomized(false)
    viewModel.addSetupBot(BotIntelligence.BEGINNER)
    viewModel.addSetupBot(BotIntelligence.BEGINNER)
    viewModel.startGameFromSetup()
    advanceUntilIdle()

    // Opening New Game derives BEGINNER as default from the unanimous bots.
    viewModel.openNewGameSetup()
    advanceUntilIdle()
    viewModel.uiState.value.defaultBotIntelligence shouldBe BotIntelligence.BEGINNER

    // Before any Add Bot click, changing one bot breaks unanimity -> default becomes null (prompt).
    viewModel.updateSetupBotIntelligence(1, BotIntelligence.EXPERT)
    viewModel.uiState.value.defaultBotIntelligence shouldBe null

    // Making both bots EXPERT restores unanimity -> default becomes EXPERT.
    viewModel.updateSetupBotIntelligence(2, BotIntelligence.EXPERT)
    viewModel.uiState.value.defaultBotIntelligence shouldBe BotIntelligence.EXPERT

    // Now start a mixed game (BEGINNER + EXPERT) and reopen New Game -> default is null (prompt).
    viewModel.updateSetupBotIntelligence(1, BotIntelligence.BEGINNER)
    viewModel.startGameFromSetup()
    advanceUntilIdle()
    viewModel.openNewGameSetup()
    advanceUntilIdle()
    viewModel.uiState.value.defaultBotIntelligence shouldBe null
  }

  @Test
  fun openNewGameSetupPersistsSetupFlagAndDraftPlayersWhilePreservingPlayingState() = runTest {
    val persistence = FakeGamePersistence()
    val viewModel = YahtzeeViewModel(persistence)
    advanceUntilIdle()

    viewModel.setOrderRandomized(false)
    viewModel.updateSetupPlayerName(0, "  Alice  ")
    viewModel.addSetupHuman()
    viewModel.startGameFromSetup()
    advanceUntilIdle()

    persistence.savedSessions.size shouldBe 1
    persistence.savedSessions.last().lastPlayers shouldBe
      listOf(
        SetupPlayer("Alice", colorIndex = 0),
        SetupPlayer("Player 1", colorIndex = 1),
      )
    viewModel.uiState.value.game.phase shouldBe GamePhase.PLAYING

    // Score a cell so we verify cancelSetup preserves lastScoredCells.
    viewModel.roll()
    viewModel.scoreCategory(YahtzeeCategory.CHANCE)
    advanceUntilIdle()
    val expectedLastScored =
      listOf(LastScoredCell(playerIndex = 0, category = YahtzeeCategory.CHANCE))
    viewModel.uiState.value.lastScoredCells shouldBe expectedLastScored
    val writesBeforeSetup = persistence.savedSessions.size

    viewModel.openNewGameSetup()
    advanceUntilIdle()

    viewModel.uiState.value.game.phase shouldBe GamePhase.SETUP
    viewModel.uiState.value.canCancelSetup shouldBe true
    viewModel.uiState.value.setupPlayers shouldBe
      listOf(
        SetupPlayer("Alice", colorIndex = 0),
        SetupPlayer("Player 1", colorIndex = 1),
      )
    // Underlying saved game phase remains PLAYING while setup flag + draft players are persisted.
    persistence.savedSessions.size shouldBe writesBeforeSetup + 1
    val afterOpen = persistence.savedSessions.last()
    afterOpen.state.phase shouldBe GamePhase.PLAYING
    afterOpen.isSetupOpen shouldBe true
    afterOpen.draftSetupPlayers shouldBe
      listOf(
        SetupPlayer("Alice", colorIndex = 0),
        SetupPlayer("Player 1", colorIndex = 1),
      )

    // Draft edits persist and survive reloading the ViewModel.
    viewModel.addSetupBot(BotIntelligence.BEGINNER)
    advanceUntilIdle()
    val afterDraftEdit = persistence.savedSessions.last()
    afterDraftEdit.isSetupOpen shouldBe true
    afterDraftEdit.draftSetupPlayers?.size shouldBe 3

    val reloaded =
      YahtzeeViewModel(
        FakeGamePersistence(PersistedData(session = afterDraftEdit)),
      )
    advanceUntilIdle()
    reloaded.uiState.value.game.phase shouldBe GamePhase.SETUP
    reloaded.uiState.value.canCancelSetup shouldBe true
    reloaded.uiState.value.setupPlayers shouldBe afterDraftEdit.draftSetupPlayers

    viewModel.cancelSetup()
    advanceUntilIdle()

    viewModel.uiState.value.game.phase shouldBe GamePhase.PLAYING
    viewModel.uiState.value.canCancelSetup shouldBe false
    viewModel.uiState.value.lastScoredCells shouldBe expectedLastScored
    val afterCancel = persistence.savedSessions.last()
    afterCancel.state.phase shouldBe GamePhase.PLAYING
    afterCancel.isSetupOpen shouldBe false
    afterCancel.draftSetupPlayers shouldBe null
  }

  @Test
  fun openNewGameSetupFromGameOverCannotBeCancelled() = runTest {
    val completedScores = YahtzeeCategory.entries.associateWith { 10 }
    val gameOverState =
      YahtzeeGameState(
        phase = GamePhase.GAME_OVER,
        players = listOf(PlayerScorecard(name = "Alice", scores = completedScores)),
        currentPlayerIndex = 0,
      )
    val persistence =
      FakeGamePersistence(
        PersistedData(
          session =
            GameSession(
              state = gameOverState,
              lastPlayers = listOf(SetupPlayer("Alice")),
            ),
        ),
      )
    val viewModel = YahtzeeViewModel(persistence)
    advanceUntilIdle()

    viewModel.openNewGameSetup()
    viewModel.uiState.value.game.phase shouldBe GamePhase.SETUP
    viewModel.uiState.value.canCancelSetup shouldBe false

    viewModel.cancelSetup()
    viewModel.uiState.value.game.phase shouldBe GamePhase.SETUP
  }

  @Test
  fun fullTurnGameplayLastScoredLifecycleUndoGameOverAndPlayAgain() = runTest {
    val persistence = FakeGamePersistence()
    val viewModel = YahtzeeViewModel(persistence)
    advanceUntilIdle()

    viewModel.setOrderRandomized(false)
    viewModel.updateSetupPlayerName(0, "Alice")
    viewModel.addSetupHuman()
    viewModel.updateSetupPlayerName(1, "Bob")
    viewModel.startGameFromSetup()
    advanceUntilIdle()

    // No-ops before first roll should not persist.
    val savesAfterStart = persistence.savedSessions.size
    viewModel.toggleHold(0)
    viewModel.scoreCategory(YahtzeeCategory.ONES)
    viewModel.undoLastScore()
    advanceUntilIdle()
    persistence.savedSessions.size shouldBe savesAfterStart

    // Roll -> hold -> score -> undo -> score -> next player rolls (clears lastScoredCells).
    viewModel.roll()
    advanceUntilIdle()
    viewModel.uiState.value.game.rollCount shouldBe 1
    viewModel.uiState.value.game.rollSequence shouldBe 1
    viewModel.uiState.value.lastScoredCells shouldBe emptyList()

    viewModel.toggleHold(2)
    advanceUntilIdle()
    viewModel.uiState.value.game.held shouldBe listOf(false, false, true, false, false)

    viewModel.scoreCategory(YahtzeeCategory.CHANCE)
    advanceUntilIdle()
    viewModel.uiState.value.game.currentPlayerIndex shouldBe 1
    viewModel.uiState.value.scoreEventSequence shouldBe 1
    val aliceChance = listOf(LastScoredCell(playerIndex = 0, category = YahtzeeCategory.CHANCE))
    viewModel.uiState.value.lastScoredCells shouldBe aliceChance
    persistence.savedSessions.last().lastScoredCells shouldBe aliceChance

    viewModel.undoLastScore()
    advanceUntilIdle()
    viewModel.uiState.value.game.currentPlayerIndex shouldBe 0
    viewModel.uiState.value.game.rollCount shouldBe 1
    viewModel.uiState.value.lastScoredCells shouldBe emptyList()
    persistence.savedSessions.last().lastScoredCells shouldBe emptyList()

    viewModel.scoreCategory(YahtzeeCategory.CHANCE)
    advanceUntilIdle()
    viewModel.uiState.value.scoreEventSequence shouldBe 2
    viewModel.uiState.value.lastScoredCells shouldBe aliceChance

    // Next human roll clears lastScoredCells.
    viewModel.roll()
    advanceUntilIdle()
    viewModel.uiState.value.lastScoredCells shouldBe emptyList()
    persistence.savedSessions.last().lastScoredCells shouldBe emptyList()

    // Play again resets scorecards and preserves player names.
    viewModel.playAgain()
    advanceUntilIdle()
    viewModel.uiState.value.game.phase shouldBe GamePhase.PLAYING
    viewModel.uiState.value.game.players.map { it.name } shouldBe listOf("Alice", "Bob")
    viewModel.uiState.value.game.players.all { it.scores.isEmpty() } shouldBe true
    viewModel.uiState.value.lastScoredCells shouldBe emptyList()
    persistence.savedSessions.last().lastPlayers shouldBe
      listOf(
        SetupPlayer("Alice", colorIndex = 0),
        SetupPlayer("Bob", colorIndex = 1),
      )
  }

  @Test
  fun scoringFinalCategoryTransitionsToGameOverWithNullLastScored() = runTest {
    val almostComplete =
      YahtzeeCategory.entries.filter { it != YahtzeeCategory.CHANCE }.associateWith { 10 }
    val state =
      YahtzeeGameState(
        phase = GamePhase.PLAYING,
        players = listOf(PlayerScorecard(name = "Solo", scores = almostComplete)),
        currentPlayerIndex = 0,
        dice = listOf(3, 3, 3, 3, 3),
        held = YahtzeeRules.INITIAL_HELD,
        rollCount = 1,
        rollSequence = 13,
      )
    val persistence =
      FakeGamePersistence(
        PersistedData(
          session = GameSession(state = state, lastPlayers = listOf(SetupPlayer("Solo"))),
        ),
      )
    val viewModel = YahtzeeViewModel(persistence)
    advanceUntilIdle()

    viewModel.scoreCategory(YahtzeeCategory.CHANCE)
    advanceUntilIdle()

    viewModel.uiState.value.game.phase shouldBe GamePhase.GAME_OVER
    viewModel.uiState.value.game.lastScoreSnapshot.shouldNotBeNull()
    viewModel.uiState.value.lastScoredCells shouldBe emptyList()
    viewModel.uiState.value.scoreEventSequence shouldBe 0
    persistence.savedSessions.last().state.phase shouldBe GamePhase.GAME_OVER
    persistence.savedSessions.last().lastScoredCells shouldBe emptyList()
  }

  @Test
  fun serializesPersistenceWritesAndNeverPersistsSetupAfterImmediateOpenNewGame() = runTest {
    val firstWriteStarted = CompletableDeferred<Unit>()
    val allowFirstWriteToFinish = CompletableDeferred<Unit>()
    var writeNumber = 0

    val persistence = FakeGamePersistence()
    val viewModel = YahtzeeViewModel(persistence)
    advanceUntilIdle()

    viewModel.startGameFromSetup()
    advanceUntilIdle()
    persistence.savedSessions.clear()

    persistence.onBeforeSaveSession = {
      writeNumber++
      if (writeNumber == 1) {
        firstWriteStarted.complete(Unit)
        allowFirstWriteToFinish.await()
      }
    }

    // Trigger first write and let it enter saveSession and suspend.
    viewModel.roll()
    runCurrent()
    firstWriteStarted.isCompleted shouldBe true
    persistence.activeWriteCount shouldBe 1

    // While first write is suspended, trigger two more mutations.
    viewModel.toggleHold(0)
    viewModel.toggleHold(1)
    runCurrent()
    // Second coroutine must wait on persistenceMutex; zero overlapping writes!
    persistence.activeWriteCount shouldBe 1
    persistence.maxConcurrentWrites shouldBe 1

    // Release gate and drain all writes.
    allowFirstWriteToFinish.complete(Unit)
    advanceUntilIdle()

    persistence.maxConcurrentWrites shouldBe 1
    persistence.savedSessions.last().state shouldBe viewModel.uiState.value.game
    persistence.savedSessions.last().state.held shouldBe listOf(true, true, false, false, false)

    // Roll followed immediately by openNewGameSetup before persistence runs must persist PLAYING,
    // not SETUP.
    persistence.onBeforeSaveSession = null
    persistence.savedSessions.clear()

    viewModel.roll()
    val expectedPlayingState = viewModel.uiState.value.game
    viewModel.openNewGameSetup()
    advanceUntilIdle()

    viewModel.uiState.value.game.phase shouldBe GamePhase.SETUP
    persistence.savedSessions.size shouldBe 1
    persistence.savedSessions.single().state shouldBe expectedPlayingState
    persistence.savedSessions.single().state.phase shouldBe GamePhase.PLAYING
  }

  @Test
  fun turnStartSequenceAdvancesOnLiveTurnStartsAndConsumesOncePerTurn() = runTest {
    val persistence =
      FakeGamePersistence(
        PersistedData(
          session =
            GameSession(
              state = YahtzeeRules.startNewGame(listOf(SetupPlayer("Alice"))),
              lastPlayers = listOf(SetupPlayer("Alice")),
            ),
        ),
      )
    val viewModel = YahtzeeViewModel(persistence = persistence, nextDie = { 3 })
    advanceUntilIdle()

    // Cold restore does not trigger turn-start sheen.
    viewModel.uiState.value.turnStartSequence shouldBe 0
    viewModel.consumeBotTurnSheen(0) shouldBe false

    // Start new game increments turnStartSequence and consumes strictly once.
    viewModel.openNewGameSetup()
    viewModel.startGameFromSetup()
    advanceUntilIdle()
    viewModel.uiState.value.turnStartSequence shouldBe 1
    viewModel.consumeBotTurnSheen(1) shouldBe true
    viewModel.consumeBotTurnSheen(1) shouldBe false

    // Roll, hold, and cancelSetup do not advance turnStartSequence.
    viewModel.roll()
    viewModel.toggleHold(0)
    viewModel.openNewGameSetup()
    viewModel.cancelSetup()
    advanceUntilIdle()
    viewModel.uiState.value.turnStartSequence shouldBe 1

    // Scoring advances turnStartSequence; undo does not.
    viewModel.scoreCategory(YahtzeeCategory.THREES)
    advanceUntilIdle()
    viewModel.uiState.value.turnStartSequence shouldBe 2
    viewModel.consumeBotTurnSheen(2) shouldBe true
    viewModel.consumeBotTurnSheen(2) shouldBe false

    viewModel.undoLastScore()
    advanceUntilIdle()
    viewModel.uiState.value.turnStartSequence shouldBe 2

    // Play Again advances turnStartSequence.
    viewModel.playAgain()
    advanceUntilIdle()
    viewModel.uiState.value.turnStartSequence shouldBe 3
    viewModel.consumeBotTurnSheen(3) shouldBe true
    viewModel.consumeBotTurnSheen(3) shouldBe false
  }
}
