package com.yahtzeedice.app.ui

import com.yahtzeedice.app.bot.BeginnerPersonality
import com.yahtzeedice.app.bot.BotIntent
import com.yahtzeedice.app.bot.BotProfile
import com.yahtzeedice.app.data.ActionFeedbackSettings
import com.yahtzeedice.app.data.AppSettings
import com.yahtzeedice.app.data.BotSettings
import com.yahtzeedice.app.data.DefaultBotIntelligenceSetting
import com.yahtzeedice.app.data.GamePersistence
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
import com.yahtzeedice.app.ui.bot.CuratedBotIntentFormatter
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlin.random.Random
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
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

  private class FakeGamePersistence(
    private val initialData: PersistedData = PersistedData(),
  ) : GamePersistence {
    val savedSettings = mutableListOf<AppSettings>()
    val savedSessions = mutableListOf<GameSession>()

    var activeWriteCount = 0
    var maxConcurrentWrites = 0
    var onBeforeSaveSession: (suspend (GameSession) -> Unit)? = null
    var onBeforeSaveSettings: (suspend (AppSettings) -> Unit)? = null

    override suspend fun load(): PersistedData = initialData

    override suspend fun saveSession(session: GameSession) {
      activeWriteCount++
      maxConcurrentWrites = maxOf(maxConcurrentWrites, activeWriteCount)
      try {
        onBeforeSaveSession?.invoke(session)
        savedSessions.add(session)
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

  /** Deterministic Random feeding queued `nextInt(bound)` outcomes. */
  private class ScriptedRandom(
    private val ints: ArrayDeque<Int> = ArrayDeque(),
  ) : Random() {
    override fun nextBits(bitCount: Int): Int = 0

    override fun nextInt(until: Int): Int =
      if (ints.isNotEmpty()) ints.removeFirst().coerceIn(0, until - 1) else 0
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
  fun setupPlayerRosterSupportsHumansBotsTypeSwitchingAndBounds() = runTest {
    val persistence = FakeGamePersistence()
    val viewModel = YahtzeeViewModel(persistence)
    advanceUntilIdle()

    viewModel.uiState.value.setupPlayers shouldBe SetupPlayers.DEFAULT_PLAYERS

    viewModel.addSetupHuman()
    viewModel.addSetupBot()
    viewModel.uiState.value.setupPlayers shouldBe
      listOf(
        SetupPlayer("Player 1", PlayerType.Human),
        SetupPlayer("Player 2", PlayerType.Human),
        SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.BEGINNER)),
      )

    // Switch Player 2 -> Bot auto-swaps default name to "Bot 2"; switching tier keeps name.
    viewModel.updateSetupPlayerType(1, PlayerType.Bot(BotIntelligence.MONKEY))
    viewModel.uiState.value.setupPlayers[1] shouldBe
      SetupPlayer("Bot 2", PlayerType.Bot(BotIntelligence.MONKEY))
    viewModel.updateSetupPlayerType(1, PlayerType.Bot(BotIntelligence.EXPERT))
    viewModel.uiState.value.setupPlayers[1] shouldBe
      SetupPlayer("Bot 2", PlayerType.Bot(BotIntelligence.EXPERT))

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

    // Respects MAX_PLAYERS and MIN_PLAYERS bounds.
    repeat(10) { viewModel.addSetupBot() }
    viewModel.uiState.value.setupPlayers.size shouldBe YahtzeeRules.MAX_PLAYERS

    repeat(10) { viewModel.removeSetupPlayer(0) }
    viewModel.uiState.value.setupPlayers.size shouldBe YahtzeeRules.MIN_PLAYERS
  }

  @Test
  fun addSetupBotOnFreshInstallUsesBeginnerAndRecordsLastUsedIntelligence() = runTest {
    val persistence = FakeGamePersistence()
    val viewModel = YahtzeeViewModel(persistence)
    advanceUntilIdle()

    viewModel.uiState.value.settings.bots.defaultIntelligence shouldBe
      DefaultBotIntelligenceSetting.LAST_USED
    viewModel.uiState.value.settings.bots.lastUsedIntelligence shouldBe null

    viewModel.addSetupBot()
    advanceUntilIdle()

    viewModel.uiState.value.setupPlayers.last() shouldBe
      SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.BEGINNER))
    viewModel.uiState.value.settings.bots.lastUsedIntelligence shouldBe BotIntelligence.BEGINNER
    persistence.savedSettings.size shouldBe 1
    persistence.savedSettings.last().bots.lastUsedIntelligence shouldBe BotIntelligence.BEGINNER

    // Adding another bot with the same tier does not redundantly persist settings.
    viewModel.addSetupBot()
    advanceUntilIdle()
    viewModel.uiState.value.setupPlayers.last() shouldBe
      SetupPlayer("Bot 2", PlayerType.Bot(BotIntelligence.BEGINNER))
    persistence.savedSettings.size shouldBe 1

    // Filling to MAX_PLAYERS and calling addSetupBot(EXPERT) as a no-op must not update settings.
    repeat(YahtzeeRules.MAX_PLAYERS) { viewModel.addSetupHuman() }
    advanceUntilIdle()
    viewModel.uiState.value.setupPlayers.size shouldBe YahtzeeRules.MAX_PLAYERS
    viewModel.addSetupBot(BotIntelligence.EXPERT)
    advanceUntilIdle()
    viewModel.uiState.value.settings.bots.lastUsedIntelligence shouldBe BotIntelligence.BEGINNER
    persistence.savedSettings.size shouldBe 1
  }

  @Test
  fun changingBotTierUpdatesLastUsedIntelligenceForSubsequentAddSetupBot() = runTest {
    val persistence = FakeGamePersistence()
    val viewModel = YahtzeeViewModel(persistence)
    advanceUntilIdle()

    viewModel.addSetupBot()
    advanceUntilIdle()
    viewModel.uiState.value.setupPlayers[1].type shouldBe PlayerType.Bot(BotIntelligence.BEGINNER)

    // Changing an existing bot's tier updates lastUsedIntelligence so the next addSetupBot uses it.
    viewModel.updateSetupPlayerType(1, PlayerType.Bot(BotIntelligence.INTERMEDIATE))
    advanceUntilIdle()
    viewModel.uiState.value.settings.bots.lastUsedIntelligence shouldBe BotIntelligence.INTERMEDIATE
    persistence.savedSettings.last().bots.lastUsedIntelligence shouldBe BotIntelligence.INTERMEDIATE

    viewModel.addSetupBot()
    advanceUntilIdle()
    viewModel.uiState.value.setupPlayers[2] shouldBe
      SetupPlayer("Bot 2", PlayerType.Bot(BotIntelligence.INTERMEDIATE))

    // Switching a seat back to Human leaves lastUsedIntelligence untouched and skips persistence.
    val savesBeforeHuman = persistence.savedSettings.size
    viewModel.updateSetupPlayerType(2, PlayerType.Human)
    advanceUntilIdle()
    viewModel.uiState.value.settings.bots.lastUsedIntelligence shouldBe BotIntelligence.INTERMEDIATE
    persistence.savedSettings.size shouldBe savesBeforeHuman

    // Explicit addSetupBot(EXPERT) also updates lastUsedIntelligence.
    viewModel.addSetupBot(BotIntelligence.EXPERT)
    advanceUntilIdle()
    viewModel.uiState.value.setupPlayers.last() shouldBe
      SetupPlayer("Bot 2", PlayerType.Bot(BotIntelligence.EXPERT))
    viewModel.uiState.value.settings.bots.lastUsedIntelligence shouldBe BotIntelligence.EXPERT
  }

  @Test
  fun explicitDefaultBotIntelligenceOverridesLastUsedIntelligence() = runTest {
    val persistence =
      FakeGamePersistence(
        PersistedData(
          settings =
            AppSettings(
              bots =
                BotSettings(
                  defaultIntelligence = DefaultBotIntelligenceSetting.EXPERT,
                  lastUsedIntelligence = BotIntelligence.MONKEY,
                ),
            ),
        ),
      )
    val viewModel = YahtzeeViewModel(persistence)
    advanceUntilIdle()

    viewModel.addSetupBot()
    advanceUntilIdle()
    viewModel.uiState.value.setupPlayers.last() shouldBe
      SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.EXPERT))

    // Even after changing a seat to MONKEY, an explicit default still adds EXPERT.
    viewModel.updateSetupPlayerType(1, PlayerType.Bot(BotIntelligence.MONKEY))
    advanceUntilIdle()
    viewModel.uiState.value.settings.bots.lastUsedIntelligence shouldBe BotIntelligence.MONKEY

    viewModel.addSetupBot()
    advanceUntilIdle()
    viewModel.uiState.value.setupPlayers.last() shouldBe
      SetupPlayer("Bot 2", PlayerType.Bot(BotIntelligence.EXPERT))
  }

  @Test
  fun openNewGameSetupDoesNotPersistSetupAndCancelRestoresPlayingOnly() = runTest {
    val persistence = FakeGamePersistence()
    val viewModel = YahtzeeViewModel(persistence)
    advanceUntilIdle()

    viewModel.updateSetupPlayerName(0, "  Alice  ")
    viewModel.addSetupHuman()
    viewModel.startGameFromSetup()
    advanceUntilIdle()

    persistence.savedSessions.size shouldBe 1
    persistence.savedSessions.last().lastPlayers shouldBe
      listOf(SetupPlayer("Alice"), SetupPlayer("Player 1"))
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
      listOf(SetupPlayer("Alice"), SetupPlayer("Player 1"))
    // Opening New Game setup is strictly in-memory and must not overwrite saved game with SETUP.
    persistence.savedSessions.size shouldBe writesBeforeSetup

    viewModel.cancelSetup()
    advanceUntilIdle()

    viewModel.uiState.value.game.phase shouldBe GamePhase.PLAYING
    viewModel.uiState.value.canCancelSetup shouldBe false
    viewModel.uiState.value.lastScoredCells shouldBe expectedLastScored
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
      listOf(SetupPlayer("Alice"), SetupPlayer("Bob"))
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
  fun humanInputIsLockedOutDuringBotTurn() = runTest {
    val botGame =
      YahtzeeRules.startNewGame(
        listOf(
          SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.MONKEY)),
          SetupPlayer("Alice", PlayerType.Human),
        ),
      )
    val persistence = FakeGamePersistence(PersistedData(session = GameSession(state = botGame)))
    val viewModel = YahtzeeViewModel(persistence)
    advanceUntilIdle()

    // Bot execution is paused (inactive), and human calls must all no-op.
    val before = viewModel.uiState.value.game
    viewModel.roll()
    viewModel.toggleHold(0)
    viewModel.scoreCategory(YahtzeeCategory.CHANCE)
    advanceUntilIdle()

    viewModel.uiState.value.game shouldBe before
    persistence.savedSessions.size shouldBe 0
  }

  @Test
  fun botTurnFollowsSnappyTimingAnimationSettlementAndSequentialHolds() = runTest {
    val timing = BotTurnTiming()
    // After Roll 1: nextInt(3)=1 (continue), nextInt(31)=0b10101 (holds = [T, F, T, F, T]).
    // After Roll 2: nextInt(2)=0 (stop & score), nextInt(n)=0 (pick first >0 category).
    val scriptedRandom =
      ScriptedRandom(
        ints = ArrayDeque(listOf(1, 0b10101, 0, 0)),
      )
    val botGame =
      YahtzeeRules.startNewGame(
        listOf(
          SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.MONKEY)),
          SetupPlayer("Alice", PlayerType.Human),
        ),
      )
    val persistence =
      FakeGamePersistence(
        PersistedData(
          session = GameSession(state = botGame),
          settings = AppSettings(rollAnimationEnabled = true),
        ),
      )
    val viewModel =
      YahtzeeViewModel(
        persistence = persistence,
        botTurnTiming = timing,
        botDecisionRandom = scriptedRandom,
        decisionDispatcher = testDispatcher,
        nextDie = { 4 },
      )
    advanceUntilIdle()

    viewModel.setBotExecutionActive(true)
    runCurrent()

    // Before 450 ms turn-start delay, Roll 1 has not occurred.
    advanceTimeBy(timing.turnStartDelayMs - 1)
    runCurrent()
    viewModel.uiState.value.game.rollCount shouldBe 0

    // At 450 ms, Bot 1 rolls Roll 1 (rollSequence = 1).
    advanceTimeBy(1)
    runCurrent()
    viewModel.uiState.value.game.rollCount shouldBe 1
    viewModel.uiState.value.game.rollSequence shouldBe 1

    // Bot waits indefinitely until DiceTrayCard reports rollSequence 1 settled.
    advanceTimeBy(2_000)
    runCurrent()
    viewModel.uiState.value.game.held shouldBe YahtzeeRules.INITIAL_HELD

    // Roll 1 settles -> waits 350 ms post-settle delay before first hold toggle.
    viewModel.onRollAnimationSettled(1)
    advanceTimeBy(timing.postSettleDelayMs - 1)
    runCurrent()
    viewModel.uiState.value.game.held shouldBe YahtzeeRules.INITIAL_HELD

    // At +350 ms: die 0 toggled immediately.
    advanceTimeBy(1)
    runCurrent()
    viewModel.uiState.value.game.held shouldBe listOf(true, false, false, false, false)

    // At +100 ms: die 2 toggled.
    advanceTimeBy(timing.betweenHoldTogglesDelayMs)
    runCurrent()
    viewModel.uiState.value.game.held shouldBe listOf(true, false, true, false, false)

    // At +100 ms: die 4 toggled.
    advanceTimeBy(timing.betweenHoldTogglesDelayMs)
    runCurrent()
    viewModel.uiState.value.game.held shouldBe listOf(true, false, true, false, true)

    // Pause 250 ms before Roll 2.
    advanceTimeBy(timing.afterHoldsBeforeRollDelayMs - 1)
    runCurrent()
    viewModel.uiState.value.game.rollCount shouldBe 1

    advanceTimeBy(1)
    runCurrent()
    viewModel.uiState.value.game.rollCount shouldBe 2
    viewModel.uiState.value.game.rollSequence shouldBe 2

    // Roll 2 settles -> after 350 ms, Bot 1 scores and hands turn to Alice!
    viewModel.onRollAnimationSettled(2)
    advanceTimeBy(timing.postSettleDelayMs)
    runCurrent()

    viewModel.uiState.value.game.currentPlayerIndex shouldBe 1
    viewModel.uiState.value.game.rollCount shouldBe 0
    viewModel.uiState.value.game.showDiceBeforeRoll shouldBe true
    viewModel.uiState.value.game.dice shouldBe listOf(4, 4, 4, 4, 4)
    viewModel.uiState.value.game.held shouldBe listOf(true, false, true, false, true)
    viewModel.uiState.value.game.players[0].scores.size shouldBe 1
    viewModel.uiState.value.lastScoredCells.size shouldBe 1
    viewModel.uiState.value.lastScoredCells.single().playerIndex shouldBe 0
    viewModel.uiState.value.scoreEventSequence shouldBe 1
    viewModel.uiState.value.game.canUndo shouldBe false
  }

  @Test
  fun botTurnUsesPacedDelayWithoutWaitingForAnimationWhenDiceAnimationIsOff() = runTest {
    val timing = BotTurnTiming()
    // Stop on Roll 1 (nextInt(3)=0), pick first >0 category (nextInt(n)=0).
    val scriptedRandom = ScriptedRandom(ints = ArrayDeque(listOf(0, 0)))
    val botGame =
      YahtzeeRules.startNewGame(
        listOf(
          SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.MONKEY)),
          SetupPlayer("Alice", PlayerType.Human),
        ),
      )
    val persistence =
      FakeGamePersistence(
        PersistedData(
          session = GameSession(state = botGame),
          settings = AppSettings(rollAnimationEnabled = false),
        ),
      )
    val viewModel =
      YahtzeeViewModel(
        persistence = persistence,
        botTurnTiming = timing,
        botDecisionRandom = scriptedRandom,
        decisionDispatcher = testDispatcher,
        nextDie = { 5 },
      )
    advanceUntilIdle()

    viewModel.setBotExecutionActive(true)
    advanceTimeBy(timing.turnStartDelayMs)
    runCurrent()
    viewModel.uiState.value.game.rollCount shouldBe 1

    // Without calling onRollAnimationSettled, bot waits 500 ms (postSnappedRollDelayMs) and scores.
    advanceTimeBy(timing.postSnappedRollDelayMs - 1)
    runCurrent()
    viewModel.uiState.value.game.currentPlayerIndex shouldBe 0

    advanceTimeBy(1)
    runCurrent()
    viewModel.uiState.value.game.currentPlayerIndex shouldBe 1
    viewModel.uiState.value.game.players[0].scores.size shouldBe 1
  }

  @Test
  fun pauseAndResumeHaltsMidTurnAndResumesCleanly() = runTest {
    val timing = BotTurnTiming()
    val scriptedRandom = ScriptedRandom(ints = ArrayDeque(listOf(0, 0)))
    val botGame =
      YahtzeeRules.startNewGame(
        listOf(
          SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.MONKEY)),
          SetupPlayer("Alice", PlayerType.Human),
        ),
      )
    val persistence =
      FakeGamePersistence(
        PersistedData(
          session = GameSession(state = botGame),
          settings = AppSettings(rollAnimationEnabled = false),
        ),
      )
    val viewModel =
      YahtzeeViewModel(
        persistence = persistence,
        botTurnTiming = timing,
        botDecisionRandom = scriptedRandom,
        decisionDispatcher = testDispatcher,
        nextDie = { 6 },
      )
    advanceUntilIdle()

    viewModel.setBotExecutionActive(true)
    advanceTimeBy(timing.turnStartDelayMs)
    runCurrent()
    viewModel.uiState.value.game.rollCount shouldBe 1

    // Pause mid-turn (e.g., Settings opened or app backgrounded).
    viewModel.setBotExecutionActive(false)
    advanceTimeBy(10_000)
    runCurrent()
    // Must not have advanced at all while paused.
    viewModel.uiState.value.game.currentPlayerIndex shouldBe 0
    viewModel.uiState.value.game.rollCount shouldBe 1
    viewModel.uiState.value.game.players[0].scores.isEmpty() shouldBe true

    // Resume -> waits post-snapped-roll delay and completes the turn cleanly.
    viewModel.setBotExecutionActive(true)
    advanceTimeBy(timing.postSnappedRollDelayMs)
    runCurrent()
    viewModel.uiState.value.game.currentPlayerIndex shouldBe 1
    viewModel.uiState.value.game.players[0].scores.size shouldBe 1
  }

  @Test
  fun allBotGamePlaysToCompletionAndPlayAgainStartsFreshBotGame() = runTest {
    val rng = Random(12345)
    val persistence =
      FakeGamePersistence(
        PersistedData(
          session =
            GameSession(
              state =
                YahtzeeRules.startNewGame(
                  listOf(
                    SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.MONKEY)),
                    SetupPlayer("Bot 2", PlayerType.Bot(BotIntelligence.EXPERT)),
                  ),
                ),
            ),
          settings = AppSettings(rollAnimationEnabled = false),
        ),
      )
    val viewModel =
      YahtzeeViewModel(
        persistence = persistence,
        botTurnTiming = BotTurnTiming(1L, 1L, 1L, 1L, 1L),
        botRandom = rng,
        botDecisionRandom = Random(54321),
        decisionDispatcher = testDispatcher,
        nextDie = { rng.nextInt(1, 7) },
      )
    advanceUntilIdle()

    viewModel.setBotExecutionActive(true)
    advanceUntilIdle()

    val finished = viewModel.uiState.value
    finished.game.phase shouldBe GamePhase.GAME_OVER
    finished.game.players.all { it.isComplete } shouldBe true
    finished.lastScoredCells shouldBe emptyList()
    finished.game.canUndo shouldBe false
    // All-bot game never triggers human post-bot handoff vibration.
    finished.botHandoffFeedbackSequence shouldBe 0

    // Play Again preserves bots and automatically plays a fresh game to GAME_OVER.
    viewModel.playAgain()
    advanceUntilIdle()

    val replayed = viewModel.uiState.value
    replayed.game.phase shouldBe GamePhase.GAME_OVER
    replayed.game.players.map { it.type } shouldBe
      listOf(
        PlayerType.Bot(BotIntelligence.MONKEY),
        PlayerType.Bot(BotIntelligence.EXPERT),
      )
    replayed.game.players.all { it.isComplete } shouldBe true
  }

  @Test
  fun lastScoredCellsAccumulateAcrossBotTurnsAndClearOnlyOnHumanRoll() = runTest {
    val timing = BotTurnTiming()
    // Bot 1 stops on roll 1 (0) and picks first positive category (0).
    // Bot 2 stops on roll 1 (0) and picks first positive category (0).
    val scriptedRandom = ScriptedRandom(ints = ArrayDeque(listOf(0, 0, 0, 0)))
    val game =
      YahtzeeRules.startNewGame(
        listOf(
          SetupPlayer("Alice", PlayerType.Human),
          SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.MONKEY)),
          SetupPlayer("Bot 2", PlayerType.Bot(BotIntelligence.BEGINNER)),
        ),
      )
    val persistence =
      FakeGamePersistence(
        PersistedData(
          session = GameSession(state = game),
          settings = AppSettings(rollAnimationEnabled = false),
        ),
      )
    val viewModel =
      YahtzeeViewModel(
        persistence = persistence,
        botTurnTiming = timing,
        botDecisionRandom = scriptedRandom,
        decisionDispatcher = testDispatcher,
        nextDie = { 6 },
      )
    advanceUntilIdle()
    viewModel.setBotExecutionActive(true)

    // Alice rolls and scores SIXES -> no bot handoff vibration.
    viewModel.roll()
    viewModel.scoreCategory(YahtzeeCategory.SIXES)
    runCurrent()
    val aliceCell = LastScoredCell(playerIndex = 0, category = YahtzeeCategory.SIXES)
    viewModel.uiState.value.lastScoredCells shouldBe listOf(aliceCell)
    viewModel.uiState.value.botHandoffFeedbackSequence shouldBe 0

    // Bot 1 rolls -> Alice's pill stays visible.
    advanceTimeBy(timing.turnStartDelayMs)
    runCurrent()
    viewModel.uiState.value.game.currentPlayerIndex shouldBe 1
    viewModel.uiState.value.game.rollCount shouldBe 1
    viewModel.uiState.value.lastScoredCells shouldBe listOf(aliceCell)

    // Bot 1 scores -> hands off to Bot 2 (no vibration), accumulates pills, preserves dice.
    advanceTimeBy(timing.postSnappedRollDelayMs)
    runCurrent()
    viewModel.uiState.value.game.currentPlayerIndex shouldBe 2
    viewModel.uiState.value.game.showDiceBeforeRoll shouldBe true
    viewModel.uiState.value.lastScoredCells.map { it.playerIndex } shouldBe listOf(0, 1)
    viewModel.uiState.value.botHandoffFeedbackSequence shouldBe 0

    // Bot 2 waits the longer bot-to-bot TurnBeat (850 ms) before rolling Roll 1.
    advanceTimeBy(timing.turnStartDelayMs)
    runCurrent()
    viewModel.uiState.value.game.currentPlayerIndex shouldBe 2
    viewModel.uiState.value.game.rollCount shouldBe 0

    // Bot 2 rolls -> Alice + Bot 1 pills STILL visible.
    advanceTimeBy(timing.botToBotTurnStartDelayMs - timing.turnStartDelayMs)
    runCurrent()
    viewModel.uiState.value.game.currentPlayerIndex shouldBe 2
    viewModel.uiState.value.game.rollCount shouldBe 1
    viewModel.uiState.value.lastScoredCells.map { it.playerIndex } shouldBe listOf(0, 1)

    // Bot 2 scores -> hands off to Alice (triggers botHandoffFeedbackSequence!), clears Alice's
    // stale pill from the previous round while keeping both bots' pills visible.
    advanceTimeBy(timing.postSnappedRollDelayMs)
    runCurrent()
    viewModel.uiState.value.game.currentPlayerIndex shouldBe 0
    viewModel.uiState.value.game.showDiceBeforeRoll shouldBe true
    viewModel.uiState.value.game.dice shouldBe listOf(6, 6, 6, 6, 6)
    viewModel.uiState.value.lastScoredCells.map { it.playerIndex } shouldBe listOf(1, 2)
    viewModel.uiState.value.botHandoffFeedbackSequence shouldBe 1

    // Alice rolls -> clears ALL accumulated bot pills and clears showDiceBeforeRoll.
    viewModel.roll()
    runCurrent()
    viewModel.uiState.value.lastScoredCells shouldBe emptyList()
    viewModel.uiState.value.game.showDiceBeforeRoll shouldBe false
  }

  @Test
  fun humanVsBotClearsHumansOldPillWhenHumansTurnBegins() = runTest {
    val timing = BotTurnTiming()
    // Bot stops on roll 1 (0) and picks first positive category (0).
    val scriptedRandom = ScriptedRandom(ints = ArrayDeque(listOf(0, 0)))
    val game =
      YahtzeeRules.startNewGame(
        listOf(
          SetupPlayer("Alice", PlayerType.Human),
          SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.MONKEY)),
        ),
      )
    val persistence =
      FakeGamePersistence(
        PersistedData(
          session = GameSession(state = game),
          settings = AppSettings(rollAnimationEnabled = false),
        ),
      )
    val viewModel =
      YahtzeeViewModel(
        persistence = persistence,
        botTurnTiming = timing,
        botDecisionRandom = scriptedRandom,
        decisionDispatcher = testDispatcher,
        nextDie = { 6 },
      )
    advanceUntilIdle()
    viewModel.setBotExecutionActive(true)

    // Alice rolls and scores SIXES -> Alice's pill stays visible during Bot 1's turn.
    viewModel.roll()
    viewModel.scoreCategory(YahtzeeCategory.SIXES)
    runCurrent()
    val aliceCell = LastScoredCell(playerIndex = 0, category = YahtzeeCategory.SIXES)
    viewModel.uiState.value.lastScoredCells shouldBe listOf(aliceCell)

    advanceTimeBy(timing.turnStartDelayMs)
    runCurrent()
    viewModel.uiState.value.game.currentPlayerIndex shouldBe 1
    viewModel.uiState.value.lastScoredCells shouldBe listOf(aliceCell)

    // Bot 1 scores -> hands off to Alice; Alice's stale pill clears so only Bot 1's pill remains.
    advanceTimeBy(timing.postSnappedRollDelayMs)
    runCurrent()
    viewModel.uiState.value.game.currentPlayerIndex shouldBe 0
    viewModel.uiState.value.lastScoredCells.map { it.playerIndex } shouldBe listOf(1)

    // Alice rolls -> clears Bot 1's pill.
    viewModel.roll()
    runCurrent()
    viewModel.uiState.value.lastScoredCells shouldBe emptyList()
  }

  @Test
  fun mixedHumansAndBotKeepsOtherHumansPillWhenHandingOffToNextHuman() = runTest {
    val timing = BotTurnTiming()
    // Bot stops on roll 1 (0) and picks first positive category (0).
    val scriptedRandom = ScriptedRandom(ints = ArrayDeque(listOf(0, 0)))
    val game =
      YahtzeeRules.startNewGame(
        listOf(
          SetupPlayer("Alice", PlayerType.Human),
          SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.MONKEY)),
          SetupPlayer("Bob", PlayerType.Human),
        ),
      )
    val persistence =
      FakeGamePersistence(
        PersistedData(
          session = GameSession(state = game),
          settings = AppSettings(rollAnimationEnabled = false),
        ),
      )
    val viewModel =
      YahtzeeViewModel(
        persistence = persistence,
        botTurnTiming = timing,
        botDecisionRandom = scriptedRandom,
        decisionDispatcher = testDispatcher,
        nextDie = { 6 },
      )
    advanceUntilIdle()
    viewModel.setBotExecutionActive(true)

    // Alice scores SIXES -> hands off to Bot 1.
    viewModel.roll()
    viewModel.scoreCategory(YahtzeeCategory.SIXES)
    runCurrent()

    // Bot 1 rolls and scores -> hands off to Bob; both Alice's and Bot 1's pills stay visible
    // for Bob because neither belongs to Bob.
    advanceTimeBy(timing.turnStartDelayMs + timing.postSnappedRollDelayMs)
    runCurrent()
    viewModel.uiState.value.game.currentPlayerIndex shouldBe 2
    viewModel.uiState.value.lastScoredCells.map { it.playerIndex } shouldBe listOf(0, 1)

    // Bob rolls -> clears both pills.
    viewModel.roll()
    runCurrent()
    viewModel.uiState.value.lastScoredCells shouldBe emptyList()
  }

  @Test
  fun soloHumanKeepsOwnJustScoredPillUntilNextRoll() = runTest {
    val game = YahtzeeRules.startNewGame(listOf(SetupPlayer("Solo", PlayerType.Human)))
    val viewModel =
      YahtzeeViewModel(FakeGamePersistence(PersistedData(session = GameSession(state = game))))
    advanceUntilIdle()

    viewModel.roll()
    viewModel.scoreCategory(YahtzeeCategory.CHANCE)
    advanceUntilIdle()

    viewModel.uiState.value.game.currentPlayerIndex shouldBe 0
    viewModel.uiState.value.lastScoredCells shouldBe
      listOf(LastScoredCell(playerIndex = 0, category = YahtzeeCategory.CHANCE))

    viewModel.roll()
    advanceUntilIdle()
    viewModel.uiState.value.lastScoredCells shouldBe emptyList()
  }

  @Test
  fun allBotGameReplacesEachBotsPreviousPillPerRound() = runTest {
    val timing = BotTurnTiming()
    // 3 bot turns: each stops on roll 1 (0) and picks first positive category (0).
    val scriptedRandom = ScriptedRandom(ints = ArrayDeque(listOf(0, 0, 0, 0, 0, 0)))
    val game =
      YahtzeeRules.startNewGame(
        listOf(
          SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.MONKEY)),
          SetupPlayer("Bot 2", PlayerType.Bot(BotIntelligence.EXPERT)),
        ),
      )
    val persistence =
      FakeGamePersistence(
        PersistedData(
          session = GameSession(state = game),
          settings = AppSettings(rollAnimationEnabled = false),
        ),
      )
    val viewModel =
      YahtzeeViewModel(
        persistence = persistence,
        botTurnTiming = timing,
        botDecisionRandom = scriptedRandom,
        decisionDispatcher = testDispatcher,
        nextDie = { 3 },
      )
    advanceUntilIdle()
    viewModel.setBotExecutionActive(true)

    val firstBotTurnMs = timing.turnStartDelayMs + timing.postSnappedRollDelayMs
    val consecutiveBotTurnMs = timing.botToBotTurnStartDelayMs + timing.postSnappedRollDelayMs

    // Round 1, Bot 1 scores -> [Bot 1].
    advanceTimeBy(firstBotTurnMs)
    runCurrent()
    val bot1Round1 = viewModel.uiState.value.lastScoredCells.single()
    bot1Round1.playerIndex shouldBe 0

    // Round 1, Bot 2 scores -> [Bot 1, Bot 2].
    advanceTimeBy(consecutiveBotTurnMs)
    runCurrent()
    val afterRound1 = viewModel.uiState.value.lastScoredCells
    afterRound1.map { it.playerIndex } shouldBe listOf(0, 1)
    val bot2Round1 = afterRound1[1]

    // Round 2, Bot 1 scores -> replaces Bot 1's old pill -> [Bot 2 (R1), Bot 1 (R2)].
    advanceTimeBy(consecutiveBotTurnMs)
    runCurrent()
    val afterBot1Round2 = viewModel.uiState.value.lastScoredCells
    afterBot1Round2.size shouldBe 2
    afterBot1Round2[0] shouldBe bot2Round1
    afterBot1Round2[1].playerIndex shouldBe 0
    (afterBot1Round2[1].category != bot1Round1.category) shouldBe true
    viewModel.uiState.value.botHandoffFeedbackSequence shouldBe 0
  }

  @Test
  fun botFinalTurnEndingGameWithHumanTriggersHandoffVibration() = runTest {
    val timing = BotTurnTiming()
    val allScores = YahtzeeCategory.entries.associateWith { 10 }
    val almostComplete = allScores - YahtzeeCategory.CHANCE
    val state =
      YahtzeeGameState(
        phase = GamePhase.PLAYING,
        players =
          listOf(
            PlayerScorecard(name = "Alice", scores = allScores, type = PlayerType.Human),
            PlayerScorecard(
              name = "Bot 1",
              scores = almostComplete,
              type = PlayerType.Bot(BotIntelligence.MONKEY),
            ),
          ),
        currentPlayerIndex = 1,
        rollCount = 0,
      )
    val scriptedRandom = ScriptedRandom(ints = ArrayDeque(listOf(0, 0)))
    val persistence =
      FakeGamePersistence(
        PersistedData(
          session = GameSession(state = state),
          settings = AppSettings(rollAnimationEnabled = false),
        ),
      )
    val viewModel =
      YahtzeeViewModel(
        persistence = persistence,
        botTurnTiming = timing,
        botDecisionRandom = scriptedRandom,
        decisionDispatcher = testDispatcher,
        nextDie = { 5 },
      )
    advanceUntilIdle()
    viewModel.uiState.value.botHandoffFeedbackSequence shouldBe 0

    viewModel.setBotExecutionActive(true)
    advanceTimeBy(timing.turnStartDelayMs + timing.postSnappedRollDelayMs)
    runCurrent()

    viewModel.uiState.value.game.phase shouldBe GamePhase.GAME_OVER
    viewModel.uiState.value.botHandoffFeedbackSequence shouldBe 1
  }

  @Test
  fun botTurnUnholdsBeforeHoldingWhenPivotingAndSkipsRedundantDuplicateToggles() = runTest {
    val timing = BotTurnTiming()
    // Roll 1: [6, 2, 1, 6, 2]? Use [1, 2, 6, 4, 2] -> pair of 2s at indices 1, 4 (no 3-straight).
    // Roll 2 (rerolling indices 0, 2, 3): rolls 3, 4, 5 -> [3, 2, 4, 5, 2] -> pivots to 2-3-4-5
    //   at [T, T, T, T, F] (unholds 4 FIRST, then holds 0, 2, 3 — never all 5 held at once!).
    // Roll 3 (rerolling index 4): rolls 2 -> [3, 2, 4, 5, 2] -> scores Small Straight.
    val rolls = ArrayDeque(listOf(1, 2, 6, 4, 2, 3, 4, 5, 2))
    val botGame =
      YahtzeeRules.startNewGame(
        listOf(
          SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.BEGINNER)),
          SetupPlayer("Alice", PlayerType.Human),
        ),
      )
    val persistence =
      FakeGamePersistence(
        PersistedData(
          session =
            GameSession(
              state = botGame,
              botProfiles = mapOf(0 to BotProfile.Beginner(BeginnerPersonality.BALANCED)),
            ),
          settings = AppSettings(rollAnimationEnabled = false),
        ),
      )
    val viewModel =
      YahtzeeViewModel(
        persistence = persistence,
        botTurnTiming = timing,
        decisionDispatcher = testDispatcher,
        nextDie = { rolls.removeFirst() },
      )
    advanceUntilIdle()

    viewModel.setBotExecutionActive(true)

    // Roll 1 lands after turnStartDelayMs -> [1, 2, 6, 4, 2].
    advanceTimeBy(timing.turnStartDelayMs)
    runCurrent()
    viewModel.uiState.value.game.dice shouldBe listOf(1, 2, 6, 4, 2)

    // After postSnappedRollDelayMs: holds index 1, then +100ms holds index 4 -> [F, T, F, F, T].
    advanceTimeBy(timing.postSnappedRollDelayMs)
    runCurrent()
    viewModel.uiState.value.game.held shouldBe listOf(false, true, false, false, false)

    advanceTimeBy(timing.betweenHoldTogglesDelayMs)
    runCurrent()
    viewModel.uiState.value.game.held shouldBe listOf(false, true, false, false, true)

    // Roll 2 lands after afterHoldsBeforeRollDelayMs -> [3, 2, 4, 5, 2].
    advanceTimeBy(timing.afterHoldsBeforeRollDelayMs)
    runCurrent()
    viewModel.uiState.value.game.rollCount shouldBe 2
    viewModel.uiState.value.game.dice shouldBe listOf(3, 2, 4, 5, 2)

    // Pivot to 2-3-4-5 ([T, T, T, T, F]) must UNHOLD index 4 first before holding 0, 2, 3.
    advanceTimeBy(timing.postSnappedRollDelayMs)
    runCurrent()
    viewModel.uiState.value.game.held shouldBe listOf(false, true, false, false, false)

    advanceTimeBy(timing.betweenHoldTogglesDelayMs)
    runCurrent()
    viewModel.uiState.value.game.held shouldBe listOf(true, true, false, false, false)

    advanceTimeBy(timing.betweenHoldTogglesDelayMs)
    runCurrent()
    viewModel.uiState.value.game.held shouldBe listOf(true, true, true, false, false)

    advanceTimeBy(timing.betweenHoldTogglesDelayMs)
    runCurrent()
    viewModel.uiState.value.game.held shouldBe listOf(true, true, true, true, false)

    // Roll 3 lands -> scores Small Straight (30) and hands off to Alice.
    advanceTimeBy(timing.afterHoldsBeforeRollDelayMs + timing.postSnappedRollDelayMs)
    runCurrent()
    viewModel.uiState.value.game.currentPlayerIndex shouldBe 1
    viewModel.uiState.value.game.players[0].scores[YahtzeeCategory.SMALL_STRAIGHT] shouldBe 30
  }

  @Test
  fun beginnerStickyHoldSkipsToggleDelaysWhenRerollProducesDuplicateFace() = runTest {
    val timing = BotTurnTiming()
    // Roll 1: [1, 5, 3, 4, 6] -> holds 3-4-5-6 at [F, T, T, T, T].
    // Roll 2 (rerolling index 0): rolls 3 -> [3, 5, 3, 4, 6].
    //   Sticky keeps [F, T, T, T, T] (0 changed indices) and immediately rolls Roll 3 with no
    //   hold-toggle or afterHoldsBeforeRollDelayMs wait!
    // Roll 3 (rerolling index 0): rolls 1 -> [1, 5, 3, 4, 6] -> scores Small Straight.
    val rolls = ArrayDeque(listOf(1, 5, 3, 4, 6, 3, 1))
    val botGame =
      YahtzeeRules.startNewGame(
        listOf(
          SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.BEGINNER)),
          SetupPlayer("Alice", PlayerType.Human),
        ),
      )
    val persistence =
      FakeGamePersistence(
        PersistedData(
          session =
            GameSession(
              state = botGame,
              botProfiles = mapOf(0 to BotProfile.Beginner(BeginnerPersonality.BALANCED)),
            ),
          settings = AppSettings(rollAnimationEnabled = false),
        ),
      )
    val viewModel =
      YahtzeeViewModel(
        persistence = persistence,
        botTurnTiming = timing,
        decisionDispatcher = testDispatcher,
        nextDie = { rolls.removeFirst() },
      )
    advanceUntilIdle()

    viewModel.setBotExecutionActive(true)

    // Roll 1 + 4 hold toggles (indices 1, 2, 3, 4 -> 3 inter-toggle gaps) + afterHolds -> Roll 2.
    advanceTimeBy(
      timing.turnStartDelayMs +
        timing.postSnappedRollDelayMs +
        timing.betweenHoldTogglesDelayMs * 3 +
        timing.afterHoldsBeforeRollDelayMs,
    )
    runCurrent()
    viewModel.uiState.value.game.rollCount shouldBe 2
    viewModel.uiState.value.game.dice shouldBe listOf(3, 5, 3, 4, 6)
    viewModel.uiState.value.game.held shouldBe listOf(false, true, true, true, true)

    // After postSnappedRollDelayMs ONLY, Sticky produces 0 changes so Roll 3 fires immediately!
    advanceTimeBy(timing.postSnappedRollDelayMs)
    runCurrent()
    viewModel.uiState.value.game.rollCount shouldBe 3
    viewModel.uiState.value.game.held shouldBe listOf(false, true, true, true, true)
  }

  @Test
  fun beginnerSuspenseDelaysAnimatedNearYahtzeeStickyRollAndJackpotScore() = runTest {
    val timing = BotTurnTiming()
    // Roll 1: [6, 6, 6, 6, 2] -> holds 4 sixes + HIGH suspense (+400 ms) before Roll 2.
    // Roll 2 (rerolling index 4): rolls 1 -> [6, 6, 6, 6, 1] -> Sticky 0 toggles + PEAK (+600 ms)
    //   before Roll 3.
    // Roll 3 (rerolling index 4): rolls 6 -> [6, 6, 6, 6, 6] -> PEAK (+600 ms) before scoring 50.
    val rolls = ArrayDeque(listOf(6, 6, 6, 6, 2, 1, 6))
    val botGame =
      YahtzeeRules.startNewGame(
        listOf(
          SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.BEGINNER)),
          SetupPlayer("Alice", PlayerType.Human),
        ),
      )
    val persistence =
      FakeGamePersistence(
        PersistedData(
          session = GameSession(state = botGame),
          settings = AppSettings(rollAnimationEnabled = true),
        ),
      )
    val viewModel =
      YahtzeeViewModel(
        persistence = persistence,
        botTurnTiming = timing,
        decisionDispatcher = testDispatcher,
        nextDie = { rolls.removeFirst() },
      )
    advanceUntilIdle()

    viewModel.setBotExecutionActive(true)
    advanceTimeBy(timing.turnStartDelayMs)
    runCurrent()
    viewModel.uiState.value.game.rollCount shouldBe 1
    viewModel.uiState.value.game.dice shouldBe listOf(6, 6, 6, 6, 2)

    // Roll 1 settles -> 350 ms + 4 hold toggles (3 gaps * 100 ms) + 250 ms post-hold wait.
    viewModel.onRollAnimationSettled(1)
    advanceTimeBy(
      timing.postSettleDelayMs +
        timing.betweenHoldTogglesDelayMs * 3 +
        timing.afterHoldsBeforeRollDelayMs,
    )
    runCurrent()
    viewModel.uiState.value.game.held shouldBe listOf(true, true, true, true, false)
    viewModel.uiState.value.game.rollCount shouldBe 1

    // Must wait full HIGH suspense delay (+400 ms) before Roll 2 fires.
    advanceTimeBy(timing.highSuspenseDelayMs - 1)
    runCurrent()
    viewModel.uiState.value.game.rollCount shouldBe 1

    advanceTimeBy(1)
    runCurrent()
    viewModel.uiState.value.game.rollCount shouldBe 2
    viewModel.uiState.value.game.dice shouldBe listOf(6, 6, 6, 6, 1)

    // Roll 2 settles -> 0 hold toggles, but must wait postSettle + PEAK (+600 ms) before Roll 3.
    viewModel.onRollAnimationSettled(2)
    advanceTimeBy(timing.postSettleDelayMs + timing.peakSuspenseDelayMs - 1)
    runCurrent()
    viewModel.uiState.value.game.rollCount shouldBe 2

    advanceTimeBy(1)
    runCurrent()
    viewModel.uiState.value.game.rollCount shouldBe 3
    viewModel.uiState.value.game.dice shouldBe listOf(6, 6, 6, 6, 6)

    // Roll 3 settles -> must wait postSettle + PEAK (+600 ms) before committing Yahtzee (50).
    viewModel.onRollAnimationSettled(3)
    advanceTimeBy(timing.postSettleDelayMs + timing.peakSuspenseDelayMs - 1)
    runCurrent()
    viewModel.uiState.value.game.currentPlayerIndex shouldBe 0

    advanceTimeBy(1)
    runCurrent()
    viewModel.uiState.value.game.currentPlayerIndex shouldBe 1
    viewModel.uiState.value.game.players[0].scores[YahtzeeCategory.YAHTZEE] shouldBe 50
  }

  @Test
  fun beginnerSuspenseDelaysAnimatedForcedZeroScratchBeforeScoring() = runTest {
    val timing = BotTurnTiming()
    val allExceptYahtzee =
      (YahtzeeCategory.entries.toSet() - YahtzeeCategory.YAHTZEE).associateWith { 5 }
    val state =
      YahtzeeGameState(
        phase = GamePhase.PLAYING,
        players =
          listOf(
            PlayerScorecard(
              name = "Bot 1",
              scores = allExceptYahtzee,
              type = PlayerType.Bot(BotIntelligence.BEGINNER),
            ),
            PlayerScorecard(name = "Alice", type = PlayerType.Human),
          ),
        currentPlayerIndex = 0,
        dice = listOf(1, 2, 3, 5, 6),
        rollCount = 3,
        rollSequence = 3,
      )
    val persistence =
      FakeGamePersistence(
        PersistedData(
          session = GameSession(state = state),
          settings = AppSettings(rollAnimationEnabled = true),
        ),
      )
    val viewModel =
      YahtzeeViewModel(
        persistence = persistence,
        botTurnTiming = timing,
        decisionDispatcher = testDispatcher,
      )
    advanceUntilIdle()

    viewModel.setBotExecutionActive(true)
    runCurrent()
    viewModel.onRollAnimationSettled(3)

    // Forced zero scratch on YAHTZEE has HIGH pacing (+400 ms on top of 350 ms postSettleDelayMs).
    advanceTimeBy(timing.postSettleDelayMs + timing.highSuspenseDelayMs - 1)
    runCurrent()
    viewModel.uiState.value.game.currentPlayerIndex shouldBe 0

    advanceTimeBy(1)
    runCurrent()
    viewModel.uiState.value.game.currentPlayerIndex shouldBe 1
    viewModel.uiState.value.game.players[0].scores[YahtzeeCategory.YAHTZEE] shouldBe 0
  }

  @Test
  fun beginnerSuspenseIsSkippedWhenRollAnimationsAreDisabled() = runTest {
    val timing = BotTurnTiming()
    // Roll 1 lands Yahtzee (PEAK pacing), but rollAnimationEnabled = false -> KeepSnappy skips
    // the +600 ms suspense delay completely.
    val botGame =
      YahtzeeRules.startNewGame(
        listOf(
          SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.BEGINNER)),
          SetupPlayer("Alice", PlayerType.Human),
        ),
      )
    val persistence =
      FakeGamePersistence(
        PersistedData(
          session = GameSession(state = botGame),
          settings = AppSettings(rollAnimationEnabled = false),
        ),
      )
    val viewModel =
      YahtzeeViewModel(
        persistence = persistence,
        botTurnTiming = timing,
        decisionDispatcher = testDispatcher,
        nextDie = { 5 },
      )
    advanceUntilIdle()

    viewModel.setBotExecutionActive(true)
    advanceTimeBy(timing.turnStartDelayMs + timing.postSnappedRollDelayMs)
    runCurrent()

    viewModel.uiState.value.game.currentPlayerIndex shouldBe 1
    viewModel.uiState.value.game.players[0].scores[YahtzeeCategory.YAHTZEE] shouldBe 50
  }

  @Test
  fun beginnerTelegraphReusesSamePhraseWhenIntentPersistsAcrossRollsAndUpdatesOnChange() = runTest {
    val timing = BotTurnTiming()
    // Roll 1: [6, 6, 6, 6, 2] -> ChaseYahtzee phrase #1, persists during Roll 2 tumble!
    // Roll 2: [6, 6, 6, 6, 1] -> still ChaseYahtzee -> reuses exact same phrase #1!
    // Roll 3: [6, 6, 6, 6, 6] -> intent changes to ScoreYahtzee during PEAK pause, then clears!
    val rolls = ArrayDeque(listOf(6, 6, 6, 6, 2, 1, 6))
    val botGame =
      YahtzeeRules.startNewGame(
        listOf(
          SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.BEGINNER)),
          SetupPlayer("Alice", PlayerType.Human),
        ),
      )
    val persistence =
      FakeGamePersistence(
        PersistedData(
          session = GameSession(state = botGame),
          settings =
            AppSettings(
              rollAnimationEnabled = true,
              bots = BotSettings(commentaryEnabled = true),
            ),
        ),
      )
    val viewModel =
      YahtzeeViewModel(
        persistence = persistence,
        botTurnTiming = timing,
        botRandom = Random(42),
        decisionDispatcher = testDispatcher,
        nextDie = { rolls.removeFirst() },
      )
    advanceUntilIdle()

    viewModel.setBotExecutionActive(true)
    advanceTimeBy(timing.turnStartDelayMs)
    runCurrent()
    // Before Roll 1 settles, no Telegraph phrase yet.
    viewModel.uiState.value.botStatusText shouldBe null

    // Roll 1 settles -> ChaseYahtzee phrase published before holds begin.
    viewModel.onRollAnimationSettled(1)
    advanceTimeBy(timing.postSettleDelayMs)
    runCurrent()
    val roll1Phrase = requireNotNull(viewModel.uiState.value.botStatusText)
    (roll1Phrase in CuratedBotIntentFormatter.phrasesFor(BotIntent.ChaseYahtzee)) shouldBe true

    // Roll 2 fires and is tumbling -> KeepDuringRoll preserves roll1Phrase!
    advanceTimeBy(
      timing.betweenHoldTogglesDelayMs * 3 +
        timing.afterHoldsBeforeRollDelayMs +
        timing.highSuspenseDelayMs,
    )
    runCurrent()
    viewModel.uiState.value.game.rollCount shouldBe 2
    viewModel.uiState.value.botStatusText shouldBe roll1Phrase

    // Roll 2 settles -> still ChaseYahtzee, so it reuses the exact same phrase!
    viewModel.onRollAnimationSettled(2)
    advanceTimeBy(timing.postSettleDelayMs)
    runCurrent()
    viewModel.uiState.value.botStatusText shouldBe roll1Phrase

    // Roll 3 fires and is tumbling -> still roll1Phrase!
    advanceTimeBy(timing.peakSuspenseDelayMs)
    runCurrent()
    viewModel.uiState.value.game.rollCount shouldBe 3
    viewModel.uiState.value.botStatusText shouldBe roll1Phrase

    // Roll 3 settles -> intent changes to ScoreYahtzee, updates phrase during PEAK pause!
    viewModel.onRollAnimationSettled(3)
    advanceTimeBy(timing.postSettleDelayMs)
    runCurrent()
    val jackpotPhrase = requireNotNull(viewModel.uiState.value.botStatusText)
    (jackpotPhrase in CuratedBotIntentFormatter.phrasesFor(BotIntent.ScoreYahtzee)) shouldBe true

    // After PEAK pause, score commits and botStatusText clears.
    advanceTimeBy(timing.peakSuspenseDelayMs)
    runCurrent()
    viewModel.uiState.value.game.currentPlayerIndex shouldBe 1
    viewModel.uiState.value.botStatusText shouldBe null
  }

  @Test
  fun telegraphRespectsBotCommentarySettingAndClearsWhenDisabled() = runTest {
    val timing = BotTurnTiming()
    val rolls = ArrayDeque(listOf(6, 6, 6, 6, 2, 1, 3))
    val botGame =
      YahtzeeRules.startNewGame(
        listOf(
          SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.BEGINNER)),
          SetupPlayer("Alice", PlayerType.Human),
        ),
      )
    val persistence =
      FakeGamePersistence(
        PersistedData(
          session = GameSession(state = botGame),
          settings =
            AppSettings(
              rollAnimationEnabled = true,
              bots = BotSettings(commentaryEnabled = false),
            ),
        ),
      )
    val viewModel =
      YahtzeeViewModel(
        persistence = persistence,
        botTurnTiming = timing,
        decisionDispatcher = testDispatcher,
        nextDie = { rolls.removeFirst() },
      )
    advanceUntilIdle()

    viewModel.setBotExecutionActive(true)
    advanceTimeBy(timing.turnStartDelayMs)
    runCurrent()
    viewModel.onRollAnimationSettled(1)
    advanceTimeBy(timing.postSettleDelayMs)
    runCurrent()
    // Commentary disabled -> stays null throughout Beginner's decision.
    viewModel.uiState.value.botStatusText shouldBe null

    // Enabling commentary mid-turn populates on next decision; disabling clears immediately.
    viewModel.updateSettings { it.copy(bots = it.bots.copy(commentaryEnabled = true)) }
    advanceTimeBy(
      timing.betweenHoldTogglesDelayMs * 3 +
        timing.afterHoldsBeforeRollDelayMs +
        timing.highSuspenseDelayMs,
    )
    runCurrent()
    viewModel.onRollAnimationSettled(2)
    advanceTimeBy(timing.postSettleDelayMs)
    runCurrent()
    (viewModel.uiState.value.botStatusText != null) shouldBe true

    viewModel.updateSettings { it.copy(bots = it.bots.copy(commentaryEnabled = false)) }
    viewModel.uiState.value.botStatusText shouldBe null
  }

  @Test
  fun beginnerPersonalitiesAreDealtUniquelyPersistedAndHonoredAcrossRestartAndPlayAgain() =
    runTest {
      val timing = BotTurnTiming()
      val persistence = FakeGamePersistence()
      val viewModel =
        YahtzeeViewModel(
          persistence = persistence,
          botTurnTiming = timing,
          botRandom = Random(1234),
        )
      advanceUntilIdle()

      // Configure 6 Beginner bots in Setup and start a game.
      viewModel.updateSetupPlayerType(0, PlayerType.Bot(BotIntelligence.BEGINNER))
      repeat(YahtzeeRules.MAX_PLAYERS - 1) {
        viewModel.addSetupBot(BotIntelligence.BEGINNER)
      }
      viewModel.startGameFromSetup()
      advanceUntilIdle()

      val dealtAtStart = persistence.savedSessions.last().botProfiles
      dealtAtStart.keys shouldBe (0 until YahtzeeRules.MAX_PLAYERS).toSet()
      dealtAtStart.values.toSet() shouldBe
        BeginnerPersonality.entries.map(BotProfile::Beginner).toSet()

      // Play Again deals a fresh unique set of personalities and persists them.
      viewModel.playAgain()
      advanceUntilIdle()
      val dealtAfterPlayAgain = persistence.savedSessions.last().botProfiles
      dealtAfterPlayAgain.keys shouldBe (0 until YahtzeeRules.MAX_PLAYERS).toSet()
      dealtAfterPlayAgain.values.toSet() shouldBe
        BeginnerPersonality.entries.map(BotProfile::Beginner).toSet()

      // Restoring a persisted SAFE_SCORER bot honors its quirk (early-stops on Small Straight even
      // while Large Straight is open) and preserves the persisted personality on subsequent saves.
      val restoredGame =
        YahtzeeRules.startNewGame(
          listOf(
            SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.BEGINNER)),
            SetupPlayer("Alice", PlayerType.Human),
          ),
        )
      val rolls = ArrayDeque(listOf(2, 3, 4, 5, 5))
      val safeScorerProfile = BotProfile.Beginner(BeginnerPersonality.SAFE_SCORER)
      val restoredPersistence =
        FakeGamePersistence(
          PersistedData(
            session =
              GameSession(
                state = restoredGame,
                botProfiles = mapOf(0 to safeScorerProfile),
              ),
            settings = AppSettings(rollAnimationEnabled = false),
          ),
        )
      val restoredVm =
        YahtzeeViewModel(
          persistence = restoredPersistence,
          botTurnTiming = timing,
          decisionDispatcher = testDispatcher,
          nextDie = { rolls.removeFirst() },
        )
      advanceUntilIdle()

      restoredVm.setBotExecutionActive(true)
      advanceTimeBy(timing.turnStartDelayMs + timing.postSnappedRollDelayMs)
      runCurrent()

      // SAFE_SCORER banks Small Straight (30) immediately on Roll 1 instead of chasing Large
      // Straight.
      restoredVm.uiState.value.game.currentPlayerIndex shouldBe 1
      restoredVm.uiState.value.game.players[0].scores[YahtzeeCategory.SMALL_STRAIGHT] shouldBe 30
      restoredPersistence.savedSessions.last().botProfiles shouldBe mapOf(0 to safeScorerProfile)
    }

  @Test
  fun playAgainAndStartGameFromSetupMidBotSuspenseDelayRestartBotRunnerCleanly() = runTest {
    val timing = BotTurnTiming()
    // Roll 1 in game 1 rolls Yahtzee -> enters PEAK suspense delay before scoring.
    // Roll 1 in game 2 (after playAgain) and game 3 (after startGameFromSetup) also roll Yahtzee.
    val rolls = ArrayDeque(listOf(6, 6, 6, 6, 6, 5, 5, 5, 5, 5, 4, 4, 4, 4, 4))
    val botGame =
      YahtzeeRules.startNewGame(
        listOf(
          SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.BEGINNER)),
          SetupPlayer("Alice", PlayerType.Human),
        ),
      )
    val persistence =
      FakeGamePersistence(
        PersistedData(
          session =
            GameSession(
              state = botGame,
              botProfiles = mapOf(0 to BotProfile.Beginner(BeginnerPersonality.BALANCED)),
            ),
          settings = AppSettings(rollAnimationEnabled = true),
        ),
      )
    val viewModel =
      YahtzeeViewModel(
        persistence = persistence,
        botTurnTiming = timing,
        decisionDispatcher = testDispatcher,
        nextDie = { rolls.removeFirst() },
      )
    advanceUntilIdle()

    viewModel.setBotExecutionActive(true)
    advanceTimeBy(timing.turnStartDelayMs)
    runCurrent()
    viewModel.uiState.value.game.rollCount shouldBe 1
    // Settle Roll 1 and advance 100 ms into game 1's PEAK suspense delay (before scoring).
    viewModel.onRollAnimationSettled(1)
    advanceTimeBy(timing.postSettleDelayMs + 100L)
    runCurrent()
    viewModel.uiState.value.game.rollCount shouldBe 1
    viewModel.uiState.value.game.players[0].scores.isEmpty() shouldBe true

    // Resetting mid-suspense via playAgain() cancels the stale coroutine and starts game 2 cleanly.
    viewModel.playAgain()
    advanceTimeBy(timing.turnStartDelayMs)
    runCurrent()
    viewModel.uiState.value.game.rollCount shouldBe 1
    viewModel.uiState.value.game.dice shouldBe listOf(5, 5, 5, 5, 5)
    viewModel.onRollAnimationSettled(1)
    advanceTimeBy(timing.postSettleDelayMs + 100L)
    runCurrent()
    viewModel.uiState.value.game.players[0].scores.isEmpty() shouldBe true

    // Resetting mid-suspense via startGameFromSetup() also restarts cleanly and completes the turn.
    viewModel.startGameFromSetup()
    advanceTimeBy(timing.turnStartDelayMs)
    runCurrent()
    viewModel.uiState.value.game.rollCount shouldBe 1
    viewModel.uiState.value.game.dice shouldBe listOf(4, 4, 4, 4, 4)
    viewModel.onRollAnimationSettled(1)
    advanceTimeBy(timing.postSettleDelayMs + timing.peakSuspenseDelayMs)
    runCurrent()
    viewModel.uiState.value.game.currentPlayerIndex shouldBe 1
    viewModel.uiState.value.game.players[0].scores[YahtzeeCategory.YAHTZEE] shouldBe 50
  }
}
