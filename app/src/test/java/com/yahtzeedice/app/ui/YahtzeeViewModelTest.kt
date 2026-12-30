package com.yahtzeedice.app.ui

import com.yahtzeedice.app.data.ActionFeedbackSettings
import com.yahtzeedice.app.data.AppSettings
import com.yahtzeedice.app.data.GamePersistence
import com.yahtzeedice.app.data.LastScoredCell
import com.yahtzeedice.app.data.PersistedData
import com.yahtzeedice.app.data.ThemeMode
import com.yahtzeedice.app.engine.GamePhase
import com.yahtzeedice.app.engine.PlayerScorecard
import com.yahtzeedice.app.engine.SetupPlayers
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeGameState
import com.yahtzeedice.app.engine.YahtzeeRules
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class YahtzeeViewModelTest {

  private val testDispatcher = StandardTestDispatcher()

  private data class SavedSessionCall(
    val state: YahtzeeGameState,
    val lastScored: LastScoredCell?,
    val lastPlayerNames: List<String>,
  )

  private class FakeGamePersistence(
    private val initialData: PersistedData = PersistedData(),
  ) : GamePersistence {
    val savedSettings = mutableListOf<AppSettings>()
    val savedSessions = mutableListOf<SavedSessionCall>()

    var activeWriteCount = 0
    var maxConcurrentWrites = 0
    var onBeforeSaveSession: (suspend (SavedSessionCall) -> Unit)? = null
    var onBeforeSaveSettings: (suspend (AppSettings) -> Unit)? = null

    override suspend fun load(): PersistedData = initialData

    override suspend fun saveSession(
      state: YahtzeeGameState,
      lastScored: LastScoredCell?,
      lastPlayerNames: List<String>,
    ) {
      val call = SavedSessionCall(state, lastScored, lastPlayerNames)
      activeWriteCount++
      maxConcurrentWrites = maxOf(maxConcurrentWrites, activeWriteCount)
      try {
        onBeforeSaveSession?.invoke(call)
        savedSessions.add(call)
      } finally {
        activeWriteCount--
      }
    }

    override suspend fun saveSettings(settings: AppSettings) {
      activeWriteCount++
      maxConcurrentWrites = maxOf(maxConcurrentWrites, activeWriteCount)
      try {
        onBeforeSaveSettings?.invoke(settings)
        savedSettings.add(settings)
      } finally {
        activeWriteCount--
      }
    }
  }

  @Before
  fun setUp() {
    Dispatchers.setMain(testDispatcher)
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  @Test
  fun hydratesPersistedStateAndSettingsOnStartup() = runTest {
    val persistedState =
      YahtzeeGameState(
        phase = GamePhase.PLAYING,
        players =
          listOf(
            PlayerScorecard(name = "Alice", scores = mapOf(YahtzeeCategory.ONES to 3)),
            PlayerScorecard(name = "Bob"),
          ),
        currentPlayerIndex = 1,
        rollCount = 0,
        rollSequence = 5,
      )
    val persistedSettings =
      AppSettings(
        themeMode = ThemeMode.DARK,
        fullScreenEnabled = false,
        rollAnimationEnabled = false,
        vibration = ActionFeedbackSettings(rollDice = false),
        sound = ActionFeedbackSettings(undoScore = false),
      )
    val lastScored = LastScoredCell(playerIndex = 0, category = YahtzeeCategory.ONES)
    val persistence =
      FakeGamePersistence(
        PersistedData(
          state = persistedState,
          lastPlayerNames = listOf("Old Name"),
          settings = persistedSettings,
          lastScored = lastScored,
        ),
      )

    val viewModel = YahtzeeViewModel(persistence)
    viewModel.uiState.value.isLoaded shouldBe false

    advanceUntilIdle()

    val ui = viewModel.uiState.value
    ui.isLoaded shouldBe true
    ui.game shouldBe persistedState
    ui.setupPlayerNames shouldBe listOf("Alice", "Bob")
    ui.canCancelSetup shouldBe false
    ui.settings shouldBe persistedSettings
    ui.lastScored shouldBe lastScored
  }

  @Test
  fun hydratesLastPlayerNamesWhenPersistedGameHasNoPlayers() = runTest {
    val persistence =
      FakeGamePersistence(
        PersistedData(
          state = YahtzeeGameState(phase = GamePhase.SETUP),
          lastPlayerNames = listOf("Dana", "Eli"),
        ),
      )
    val viewModel = YahtzeeViewModel(persistence)
    advanceUntilIdle()

    viewModel.uiState.value.setupPlayerNames shouldBe listOf("Dana", "Eli")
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
        fullScreenEnabled = false,
        vibration = it.vibration.copy(holdDie = false),
      )
    }
    advanceUntilIdle()

    val expected =
      AppSettings(
        themeMode = ThemeMode.LIGHT,
        fullScreenEnabled = false,
        vibration = ActionFeedbackSettings(holdDie = false),
      )
    viewModel.uiState.value.settings shouldBe expected
    persistence.savedSettings shouldBe listOf(expected)
  }

  @Test
  fun setupPlayerRosterDelegatesToSetupPlayersAndAvoidsCollidingNames() = runTest {
    val persistence = FakeGamePersistence()
    val viewModel = YahtzeeViewModel(persistence)
    advanceUntilIdle()

    viewModel.uiState.value.setupPlayerNames shouldBe listOf("Player 1")

    viewModel.addSetupPlayer()
    viewModel.addSetupPlayer()
    viewModel.uiState.value.setupPlayerNames shouldBe listOf("Player 1", "Player 2", "Player 3")

    // Remove middle player and re-add: Bug Fix #14b picks smallest unused ("Player 2"), not
    // duplicate "Player 3".
    viewModel.removeSetupPlayer(1)
    viewModel.uiState.value.setupPlayerNames shouldBe listOf("Player 1", "Player 3")

    viewModel.addSetupPlayer()
    viewModel.uiState.value.setupPlayerNames shouldBe listOf("Player 1", "Player 3", "Player 2")

    // Update name clamps to MAX_PLAYER_NAME_LENGTH and ignores out-of-bounds index.
    val longName = "X".repeat(SetupPlayers.MAX_PLAYER_NAME_LENGTH + 20)
    viewModel.updateSetupPlayerName(0, longName)
    viewModel.updateSetupPlayerName(99, "Ignored")
    viewModel.uiState.value.setupPlayerNames[0] shouldBe
      "X".repeat(SetupPlayers.MAX_PLAYER_NAME_LENGTH)

    // Respects MAX_PLAYERS and MIN_PLAYERS bounds.
    repeat(10) { viewModel.addSetupPlayer() }
    viewModel.uiState.value.setupPlayerNames.size shouldBe YahtzeeRules.MAX_PLAYERS

    repeat(10) { viewModel.removeSetupPlayer(0) }
    viewModel.uiState.value.setupPlayerNames.size shouldBe YahtzeeRules.MIN_PLAYERS
  }

  @Test
  fun openNewGameSetupDoesNotPersistSetupAndCancelRestoresPlayingOnly() = runTest {
    val persistence = FakeGamePersistence()
    val viewModel = YahtzeeViewModel(persistence)
    advanceUntilIdle()

    viewModel.updateSetupPlayerName(0, "  Alice  ")
    viewModel.addSetupPlayer()
    viewModel.startGameFromSetup()
    advanceUntilIdle()

    persistence.savedSessions.size shouldBe 1
    persistence.savedSessions.last().lastPlayerNames shouldBe listOf("Alice", "Player 1")
    viewModel.uiState.value.game.phase shouldBe GamePhase.PLAYING

    // Score a cell so we verify cancelSetup preserves lastScored.
    viewModel.roll()
    viewModel.scoreCategory(YahtzeeCategory.CHANCE)
    advanceUntilIdle()
    val expectedLastScored = LastScoredCell(playerIndex = 0, category = YahtzeeCategory.CHANCE)
    viewModel.uiState.value.lastScored shouldBe expectedLastScored
    val writesBeforeSetup = persistence.savedSessions.size

    viewModel.openNewGameSetup()
    advanceUntilIdle()

    viewModel.uiState.value.game.phase shouldBe GamePhase.SETUP
    viewModel.uiState.value.canCancelSetup shouldBe true
    viewModel.uiState.value.setupPlayerNames shouldBe listOf("Alice", "Player 1")
    // Opening New Game setup is strictly in-memory and must not overwrite saved game with SETUP.
    persistence.savedSessions.size shouldBe writesBeforeSetup

    viewModel.cancelSetup()
    advanceUntilIdle()

    viewModel.uiState.value.game.phase shouldBe GamePhase.PLAYING
    viewModel.uiState.value.canCancelSetup shouldBe false
    viewModel.uiState.value.lastScored shouldBe expectedLastScored
    persistence.savedSessions.size shouldBe writesBeforeSetup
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
          state = gameOverState,
          lastPlayerNames = listOf("Alice"),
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

    viewModel.updateSetupPlayerName(0, "Alice")
    viewModel.addSetupPlayer()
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

    // Roll -> hold -> score -> undo -> score -> next player rolls (clears lastScored).
    viewModel.roll()
    advanceUntilIdle()
    viewModel.uiState.value.game.rollCount shouldBe 1
    viewModel.uiState.value.game.rollSequence shouldBe 1
    viewModel.uiState.value.lastScored.shouldBeNull()

    viewModel.toggleHold(2)
    advanceUntilIdle()
    viewModel.uiState.value.game.held shouldBe listOf(false, false, true, false, false)

    viewModel.scoreCategory(YahtzeeCategory.CHANCE)
    advanceUntilIdle()
    viewModel.uiState.value.game.currentPlayerIndex shouldBe 1
    viewModel.uiState.value.lastScored shouldBe
      LastScoredCell(playerIndex = 0, category = YahtzeeCategory.CHANCE)
    persistence.savedSessions.last().lastScored shouldBe
      LastScoredCell(playerIndex = 0, category = YahtzeeCategory.CHANCE)

    viewModel.undoLastScore()
    advanceUntilIdle()
    viewModel.uiState.value.game.currentPlayerIndex shouldBe 0
    viewModel.uiState.value.game.rollCount shouldBe 1
    viewModel.uiState.value.lastScored.shouldBeNull()
    persistence.savedSessions.last().lastScored.shouldBeNull()

    viewModel.scoreCategory(YahtzeeCategory.CHANCE)
    advanceUntilIdle()
    viewModel.uiState.value.lastScored shouldBe
      LastScoredCell(playerIndex = 0, category = YahtzeeCategory.CHANCE)

    // Next roll clears lastScored.
    viewModel.roll()
    advanceUntilIdle()
    viewModel.uiState.value.lastScored.shouldBeNull()
    persistence.savedSessions.last().lastScored.shouldBeNull()

    // Play again resets scorecards and preserves player names.
    viewModel.playAgain()
    advanceUntilIdle()
    viewModel.uiState.value.game.phase shouldBe GamePhase.PLAYING
    viewModel.uiState.value.game.players.map { it.name } shouldBe listOf("Alice", "Bob")
    viewModel.uiState.value.game.players.all { it.scores.isEmpty() } shouldBe true
    viewModel.uiState.value.lastScored.shouldBeNull()
    persistence.savedSessions.last().lastPlayerNames shouldBe listOf("Alice", "Bob")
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
      FakeGamePersistence(PersistedData(state = state, lastPlayerNames = listOf("Solo")))
    val viewModel = YahtzeeViewModel(persistence)
    advanceUntilIdle()

    viewModel.scoreCategory(YahtzeeCategory.CHANCE)
    advanceUntilIdle()

    viewModel.uiState.value.game.phase shouldBe GamePhase.GAME_OVER
    viewModel.uiState.value.game.lastScoreSnapshot.shouldNotBeNull()
    viewModel.uiState.value.lastScored.shouldBeNull()
    persistence.savedSessions.last().state.phase shouldBe GamePhase.GAME_OVER
    persistence.savedSessions.last().lastScored.shouldBeNull()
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
}
