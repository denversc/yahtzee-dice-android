package com.yahtzeedice.app.ui

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.yahtzeedice.app.bot.BotDecisionPacing
import com.yahtzeedice.app.bot.BotIntent
import com.yahtzeedice.app.bot.BotProfile
import com.yahtzeedice.app.bot.BotStrategies
import com.yahtzeedice.app.bot.BotStrategyResolver
import com.yahtzeedice.app.data.AppSettings
import com.yahtzeedice.app.data.GamePersistence
import com.yahtzeedice.app.data.GameSession
import com.yahtzeedice.app.data.GameStateStore
import com.yahtzeedice.app.data.LastScoredCell
import com.yahtzeedice.app.engine.BotIntelligence
import com.yahtzeedice.app.engine.GamePhase
import com.yahtzeedice.app.engine.PlayerScorecard
import com.yahtzeedice.app.engine.SetupPlayer
import com.yahtzeedice.app.engine.SetupPlayers
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeGameState
import com.yahtzeedice.app.engine.YahtzeeRules
import com.yahtzeedice.app.ui.bot.BotCommentaryState
import com.yahtzeedice.app.ui.bot.BotDecisionSnapshot
import com.yahtzeedice.app.ui.bot.BotIntentFormatter
import com.yahtzeedice.app.ui.bot.BotTurnRunner
import com.yahtzeedice.app.ui.bot.CuratedBotIntentFormatter
import com.yahtzeedice.app.ui.bot.InstantBotBatchResult
import com.yahtzeedice.app.ui.bot.InstantBotBatchSnapshot
import kotlin.random.Random
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Snappy step-by-step timing intervals governing animated bot turns. */
data class BotTurnTiming(
  val turnStartDelayMs: Long = 450L,
  val postSettleDelayMs: Long = 350L,
  val postSnappedRollDelayMs: Long = 500L,
  val betweenHoldTogglesDelayMs: Long = 100L,
  val afterHoldsBeforeRollDelayMs: Long = 250L,
  val moderateSuspenseDelayMs: Long = 250L,
  val highSuspenseDelayMs: Long = 400L,
  val peakSuspenseDelayMs: Long = 600L,
  val botToBotTurnStartDelayMs: Long = 850L,
) {
  fun suspenseDelayMs(pacing: BotDecisionPacing): Long =
    when (pacing) {
      BotDecisionPacing.ROUTINE -> 0L
      BotDecisionPacing.MODERATE -> moderateSuspenseDelayMs
      BotDecisionPacing.HIGH -> highSuspenseDelayMs
      BotDecisionPacing.PEAK -> peakSuspenseDelayMs
    }
}

/**
 * Visual presentation hint while instant bot turns (`animateTurns == false`) are computing
 * off-Main.
 */
enum class InstantBotVisualState {
  NONE,
  /** Hold the prior GameScreen steady while blocking interactive actions until commit. */
  HOLD_PREVIOUS,
  /** Show a neutral blank GameScreen (no bot chrome, no highlight, height-matched bottom space). */
  BLANK_BOARD,
}

data class YahtzeeUiState(
  val isLoaded: Boolean = false,
  val game: YahtzeeGameState = YahtzeeGameState(),
  val setupPlayers: List<SetupPlayer> = SetupPlayers.DEFAULT_PLAYERS,
  val defaultBotIntelligence: BotIntelligence? = null,
  val canCancelSetup: Boolean = false,
  val settings: AppSettings = AppSettings(),
  val lastScoredCells: List<LastScoredCell> = emptyList(),
  val scoreEventSequence: Int = 0,
  val turnStartSequence: Int = 0,
  val botHandoffFeedbackSequence: Int = 0,
  val botStatusText: String? = null,
  val instantBotVisualState: InstantBotVisualState = InstantBotVisualState.NONE,
) {
  val isSimulatingInstantBots: Boolean
    get() = instantBotVisualState != InstantBotVisualState.NONE
}

private data class PendingInstantBatch(
  val startGame: YahtzeeGameState,
  val startLastScoredCells: List<LastScoredCell>,
  val botProfiles: Map<Int, BotProfile>,
  val flushStartGameOnPause: Boolean,
  val isNewSession: Boolean,
)

class YahtzeeViewModel(
  private val persistence: GamePersistence,
  botTurnTiming: BotTurnTiming = BotTurnTiming(),
  private val botRandom: Random = Random.Default,
  botIntentFormatter: BotIntentFormatter = CuratedBotIntentFormatter,
  private val nextDie: () -> Int = { Random.nextInt(1, 7) },
  strategyResolver: BotStrategyResolver = BotStrategies,
  decisionDispatcher: CoroutineDispatcher = Dispatchers.Default,
  botDecisionRandom: Random = Random.Default,
) : ViewModel() {
  private val stateLock = Any()
  private val persistenceMutex = Mutex()
  private var latestSettings: AppSettings? = null
  private var latestSession: GameSession? = null
  private var lastPersistedSettings: AppSettings? = null
  private var lastPersistedSession: GameSession? = null
  private var isBotExecutionActive: Boolean = false
  private var botProfiles: Map<Int, BotProfile> = emptyMap()
  private var pendingInstantBatch: PendingInstantBatch? = null
  private var lastAddedBotIndex: Int? = null
  private var hasAddedBotInSetup: Boolean = false
  private var consumedBotTurnSheenSequence: Int = 0
  private val botCommentary = BotCommentaryState(formatter = botIntentFormatter, random = botRandom)

  private val _settledRollSequence = MutableStateFlow(0)
  private val _uiState = MutableStateFlow(YahtzeeUiState())
  val uiState: StateFlow<YahtzeeUiState> = _uiState.asStateFlow()

  private val botTurnRunner =
    BotTurnRunner(
      scope = viewModelScope,
      stateLock = stateLock,
      uiState = uiState,
      settledRollSequence = _settledRollSequence.asStateFlow(),
      timing = botTurnTiming,
      strategyResolver = strategyResolver,
      decisionDispatcher = decisionDispatcher,
      decisionRandom = botDecisionRandom,
      nextDie = nextDie,
      host =
        object : BotTurnRunner.Host {
          override fun shouldRunBotsLocked(): Boolean = shouldRunBotsLocked(_uiState.value)

          override fun captureDecisionSnapshotLocked(): BotDecisionSnapshot? {
            val currentGame = _uiState.value.game
            val tier = currentGame.currentPlayer?.botIntelligence ?: return null
            return BotDecisionSnapshot(
              game = currentGame,
              intelligence = tier,
              profile = botProfiles[currentGame.currentPlayerIndex],
            )
          }

          override fun captureInstantBatchSnapshotLocked(): InstantBotBatchSnapshot? {
            val pending = pendingInstantBatch
            if (pending != null) {
              return InstantBotBatchSnapshot(
                game = pending.startGame,
                lastScoredCells = pending.startLastScoredCells,
                botProfiles = pending.botProfiles,
              )
            }
            val current = _uiState.value
            if (current.game.phase != GamePhase.PLAYING || !current.game.isCurrentPlayerBot) {
              return null
            }
            return InstantBotBatchSnapshot(
              game = current.game,
              lastScoredCells = current.lastScoredCells,
              botProfiles = botProfiles.toMap(),
            )
          }

          override fun commitInstantBatch(
            expectedStartGame: YahtzeeGameState,
            result: InstantBotBatchResult,
            isCurrentJobLocked: () -> Boolean,
          ): Boolean =
            commitInstantBotBatch(
              expectedStartGame = expectedStartGame,
              result = result,
              isCurrentJobLocked = isCurrentJobLocked,
            )

          override fun publishBotIntent(intent: BotIntent?) {
            this@YahtzeeViewModel.publishBotIntent(intent)
          }

          override fun roll(): YahtzeeGameState? = performRoll(allowBot = true)

          override fun toggleHold(index: Int): YahtzeeGameState? =
            performToggleHold(index, allowBot = true, persist = false)

          override fun scoreCategory(category: YahtzeeCategory): YahtzeeGameState? =
            performScoreCategory(category, allowBot = true)
        },
    )

  init {
    viewModelScope.launch {
      persistenceMutex.withLock {
        val persisted = persistence.load()
        val session = persisted.session
        val initialPlayers =
          if (session.state.players.isNotEmpty()) {
            session.state.players.map(PlayerScorecard::toSetupPlayer)
          } else {
            session.lastPlayers
          }
        val resolvedProfiles =
          BotStrategies.assignProfiles(
            players = session.state.players,
            existing = session.botProfiles,
            random = botRandom,
          )
        val restoredIsSetupOpen = session.isSetupOpen
        val restoredCanCancel =
          restoredIsSetupOpen &&
            session.state.phase == GamePhase.PLAYING &&
            session.state.players.isNotEmpty()
        val restoredGame =
          if (restoredIsSetupOpen) {
            session.state.copy(phase = GamePhase.SETUP)
          } else {
            session.state
          }
        val restoredSetupPlayers =
          if (restoredIsSetupOpen) {
            val draft = session.draftSetupPlayers
            when {
              draft == null -> initialPlayers
              draft.isNotEmpty() -> draft
              session.state.players.isNotEmpty() -> initialPlayers
              else -> SetupPlayers.DEFAULT_PLAYERS
            }
          } else {
            initialPlayers
          }
        val restoredDefaultBotIntelligence =
          SetupPlayers.unanimousBotIntelligence(restoredSetupPlayers)
        lastPersistedSettings = persisted.settings
        lastPersistedSession = session.copy(lastPlayers = initialPlayers)
        synchronized(stateLock) {
          latestSession = session.copy(lastPlayers = initialPlayers)
          botProfiles = resolvedProfiles
          lastAddedBotIndex = null
          hasAddedBotInSetup = false
          consumedBotTurnSheenSequence = 0
          _settledRollSequence.value = session.state.rollSequence
          _uiState.value =
            YahtzeeUiState(
              isLoaded = true,
              game = restoredGame,
              setupPlayers = restoredSetupPlayers,
              defaultBotIntelligence = restoredDefaultBotIntelligence,
              canCancelSetup = restoredCanCancel,
              settings = persisted.settings,
              lastScoredCells = session.lastScoredCells,
              scoreEventSequence = 0,
              turnStartSequence = 0,
              botHandoffFeedbackSequence = 0,
            )
          botTurnRunner.sync()
        }
      }
    }
  }

  fun setBotExecutionActive(active: Boolean) {
    val shouldPersist =
      synchronized(stateLock) {
        if (isBotExecutionActive == active) return
        isBotExecutionActive = active
        val persisted =
          if (!active) {
            abortPendingInstantBatchLocked(clearBlankBoard = false)
          } else {
            false
          }
        botTurnRunner.sync()
        persisted
      }
    if (shouldPersist) {
      persistSession()
    }
  }

  fun onRollAnimationSettled(rollSequence: Int) {
    synchronized(stateLock) {
      if (rollSequence > _settledRollSequence.value) {
        _settledRollSequence.value = rollSequence
      }
    }
  }

  /**
   * Consumes [sequence] for the one-shot bot turn-start sheen so it plays once on every live bot
   * turn start (Human -> Bot, Bot -> Bot, or Turn 1 of a new game / Play Again) without replaying
   * on screen rotation, overlay returns, or cold app resume.
   */
  fun consumeBotTurnSheen(sequence: Int): Boolean =
    synchronized(stateLock) {
      if (sequence > 0 && sequence > consumedBotTurnSheenSequence) {
        consumedBotTurnSheenSequence = sequence
        true
      } else {
        false
      }
    }

  fun updateSettings(transform: (AppSettings) -> AppSettings) {
    var shouldPersistSession = false
    val changed =
      synchronized(stateLock) {
        val current = _uiState.value
        val nextSettings = transform(current.settings)
        if (nextSettings == current.settings) {
          false
        } else {
          val clearCommentary =
            !nextSettings.bots.commentaryEnabled || !nextSettings.bots.animateTurns
          if (clearCommentary) {
            botCommentary.clear()
          }
          if (nextSettings.bots.animateTurns && !current.settings.bots.animateTurns) {
            shouldPersistSession = abortPendingInstantBatchLocked(clearBlankBoard = true)
          }
          val latestUi = _uiState.value
          _uiState.value =
            latestUi.copy(
              settings = nextSettings,
              botStatusText = if (clearCommentary) null else latestUi.botStatusText,
            )
          latestSettings = nextSettings
          if (nextSettings.bots.animateTurns != current.settings.bots.animateTurns) {
            botTurnRunner.restart()
          }
          true
        }
      }
    if (changed) {
      persistSettings()
    }
    if (shouldPersistSession) {
      persistSession()
    }
  }

  fun updateSetupPlayerName(index: Int, name: String) {
    updateSetupPlayers { SetupPlayers.updateName(it, index, name) }
  }

  fun addSetupHuman() {
    updateSetupPlayers { SetupPlayers.addHuman(it) }
  }

  fun addSetupBot(intelligence: BotIntelligence) {
    val sessionChanged = synchronized(stateLock) { addSetupBotLocked(_uiState.value, intelligence) }
    if (sessionChanged) {
      persistSession()
    }
  }

  fun updateSetupBotIntelligence(index: Int, intelligence: BotIntelligence) {
    val sessionChanged =
      synchronized(stateLock) {
        val current = _uiState.value
        val updated = SetupPlayers.updateBotIntelligence(current.setupPlayers, index, intelligence)
        if (updated == current.setupPlayers) return@synchronized false

        val nextDefault =
          when {
            !hasAddedBotInSetup -> SetupPlayers.unanimousBotIntelligence(updated)
            index == lastAddedBotIndex -> intelligence
            else -> current.defaultBotIntelligence
          }
        applySetupPlayersLocked(
          current = current,
          updated = updated,
          defaultBotIntelligence = nextDefault,
        )
      }
    if (sessionChanged) {
      persistSession()
    }
  }

  fun updateSetupPlayerColor(index: Int, colorIndex: Int) {
    updateSetupPlayers { SetupPlayers.updateColor(it, index, colorIndex) }
  }

  fun moveSetupPlayer(fromIndex: Int, toIndex: Int) {
    val sessionChanged =
      synchronized(stateLock) {
        val current = _uiState.value
        val updated = SetupPlayers.movePlayer(current.setupPlayers, fromIndex, toIndex)
        if (updated == current.setupPlayers) return@synchronized false

        lastAddedBotIndex = lastAddedBotIndex?.let { tracked ->
          when {
            tracked == fromIndex -> toIndex
            fromIndex < tracked && toIndex >= tracked -> tracked - 1
            fromIndex > tracked && toIndex <= tracked -> tracked + 1
            else -> tracked
          }
        }
        applySetupPlayersLocked(
          current = current,
          updated = updated,
          defaultBotIntelligence = current.defaultBotIntelligence,
        )
      }
    if (sessionChanged) {
      persistSession()
    }
  }

  fun removeSetupPlayer(index: Int) {
    val sessionChanged =
      synchronized(stateLock) {
        val current = _uiState.value
        val updated = SetupPlayers.removePlayer(current.setupPlayers, index)
        if (updated == current.setupPlayers) return@synchronized false

        lastAddedBotIndex = lastAddedBotIndex?.let { tracked ->
          when {
            tracked == index -> null
            index < tracked -> tracked - 1
            else -> tracked
          }
        }
        val nextDefault =
          if (!hasAddedBotInSetup && updated.any { it.isBot }) {
            SetupPlayers.unanimousBotIntelligence(updated)
          } else {
            current.defaultBotIntelligence
          }
        applySetupPlayersLocked(
          current = current,
          updated = updated,
          defaultBotIntelligence = nextDefault,
        )
      }
    if (sessionChanged) {
      persistSession()
    }
  }

  private fun updateSetupPlayers(transform: (List<SetupPlayer>) -> List<SetupPlayer>) {
    val sessionChanged =
      synchronized(stateLock) {
        val current = _uiState.value
        applySetupPlayersLocked(
          current = current,
          updated = transform(current.setupPlayers),
          defaultBotIntelligence = current.defaultBotIntelligence,
        )
      }
    if (sessionChanged) {
      persistSession()
    }
  }

  private fun addSetupBotLocked(current: YahtzeeUiState, intelligence: BotIntelligence): Boolean {
    val updated = SetupPlayers.addBot(current.setupPlayers, intelligence)
    if (updated == current.setupPlayers) return false
    lastAddedBotIndex = updated.lastIndex
    hasAddedBotInSetup = true
    return applySetupPlayersLocked(
      current = current,
      updated = updated,
      defaultBotIntelligence = intelligence,
    )
  }

  private fun applySetupPlayersLocked(
    current: YahtzeeUiState,
    updated: List<SetupPlayer>,
    defaultBotIntelligence: BotIntelligence?,
  ): Boolean {
    if (
      updated == current.setupPlayers && defaultBotIntelligence == current.defaultBotIntelligence
    ) {
      return false
    }
    _uiState.value =
      current.copy(
        setupPlayers = updated,
        defaultBotIntelligence = defaultBotIntelligence,
      )
    val baseSession = latestSession
    return if (current.game.phase == GamePhase.SETUP && baseSession != null) {
      latestSession =
        baseSession.copy(
          isSetupOpen = true,
          draftSetupPlayers = updated,
        )
      true
    } else {
      false
    }
  }

  fun startGameFromSetup() {
    startSession(instantStartVisualState = InstantBotVisualState.BLANK_BOARD) { current ->
      if (current.setupPlayers.isEmpty()) null else YahtzeeRules.startNewGame(current.setupPlayers)
    }
  }

  fun openNewGameSetup() {
    synchronized(stateLock) {
      val pending = pendingInstantBatch
      pendingInstantBatch = null
      val current = _uiState.value
      val baseGame = pending?.takeIf { it.flushStartGameOnPause }?.startGame ?: current.game
      val baseCells =
        pending?.takeIf { it.flushStartGameOnPause }?.startLastScoredCells
          ?: current.lastScoredCells
      val roster =
        baseGame.players.map(PlayerScorecard::toSetupPlayer).ifEmpty {
          current.setupPlayers.ifEmpty { SetupPlayers.DEFAULT_PLAYERS }
        }
      val initialDefault = SetupPlayers.unanimousBotIntelligence(roster)
      lastAddedBotIndex = null
      hasAddedBotInSetup = false
      botCommentary.clear()
      val canCancel = baseGame.phase == GamePhase.PLAYING && baseGame.players.isNotEmpty()
      val baseSession =
        latestSession
          ?: GameSession(
            state = baseGame,
            lastScoredCells = baseCells,
            lastPlayers = roster,
            botProfiles = botProfiles,
          )
      latestSession =
        baseSession.copy(
          state = baseGame,
          lastScoredCells = baseCells,
          isSetupOpen = true,
          draftSetupPlayers = roster,
        )
      _uiState.value =
        current.copy(
          setupPlayers = roster,
          defaultBotIntelligence = initialDefault,
          game = baseGame.copy(phase = GamePhase.SETUP),
          canCancelSetup = canCancel,
          lastScoredCells = baseCells,
          botStatusText = null,
          instantBotVisualState = InstantBotVisualState.NONE,
        )
      botTurnRunner.sync()
    }
    persistSession()
  }

  fun cancelSetup() {
    val cancelled =
      synchronized(stateLock) {
        val current = _uiState.value
        if (!current.canCancelSetup) return@synchronized false
        lastAddedBotIndex = null
        hasAddedBotInSetup = false
        val baseSession = latestSession
        if (baseSession != null) {
          latestSession =
            baseSession.copy(
              isSetupOpen = false,
              draftSetupPlayers = null,
            )
        }
        _uiState.value =
          current.copy(
            game = current.game.copy(phase = GamePhase.PLAYING),
            defaultBotIntelligence = null,
            canCancelSetup = false,
          )
        botTurnRunner.sync()
        true
      }
    if (cancelled) {
      persistSession()
    }
  }

  fun playAgain() {
    startSession(instantStartVisualState = InstantBotVisualState.HOLD_PREVIOUS) { current ->
      if (current.game.players.isEmpty()) null else YahtzeeRules.playAgain(current.game)
    }
  }

  private fun startSession(
    instantStartVisualState: InstantBotVisualState,
    createGame: (YahtzeeUiState) -> YahtzeeGameState?,
  ) {
    val shouldPersist =
      synchronized(stateLock) {
        val current = _uiState.value
        if (pendingInstantBatch != null || current.isSimulatingInstantBots) {
          return@synchronized false
        }
        val newGame = createGame(current) ?: return@synchronized false
        val sanitizedPlayers = newGame.players.map(PlayerScorecard::toSetupPlayer)
        val dealtProfiles = BotStrategies.assignProfiles(newGame.players, random = botRandom)
        val isInstantBotStart =
          !current.settings.bots.animateTurns &&
            isBotExecutionActive &&
            newGame.phase == GamePhase.PLAYING &&
            newGame.isCurrentPlayerBot

        if (isInstantBotStart && instantStartVisualState == InstantBotVisualState.HOLD_PREVIOUS) {
          pendingInstantBatch =
            PendingInstantBatch(
              startGame = newGame,
              startLastScoredCells = emptyList(),
              botProfiles = dealtProfiles,
              flushStartGameOnPause = false,
              isNewSession = true,
            )
          _uiState.value = current.copy(instantBotVisualState = InstantBotVisualState.HOLD_PREVIOUS)
          botTurnRunner.restart()
          return@synchronized false
        }

        pendingInstantBatch = null
        botProfiles = dealtProfiles
        lastAddedBotIndex = null
        hasAddedBotInSetup = false
        _settledRollSequence.value = newGame.rollSequence
        botCommentary.clear()
        val nextTurnStartSeq =
          if (newGame.phase == GamePhase.PLAYING) {
            current.turnStartSequence + 1
          } else {
            current.turnStartSequence
          }
        val nextVisualState =
          if (isInstantBotStart) {
            instantStartVisualState
          } else {
            InstantBotVisualState.NONE
          }
        _uiState.value =
          current.copy(
            game = newGame,
            setupPlayers = sanitizedPlayers,
            defaultBotIntelligence = null,
            canCancelSetup = false,
            lastScoredCells = emptyList(),
            turnStartSequence = nextTurnStartSeq,
            botStatusText = null,
            instantBotVisualState = nextVisualState,
          )
        latestSession =
          GameSession(
            state = newGame,
            lastScoredCells = emptyList(),
            lastPlayers = sanitizedPlayers,
            botProfiles = dealtProfiles,
          )
        botTurnRunner.restart()
        true
      }
    if (shouldPersist) {
      persistSession()
    }
  }

  fun roll() {
    performRoll(allowBot = false)
  }

  fun toggleHold(index: Int) {
    performToggleHold(index, allowBot = false, persist = true)
  }

  fun scoreCategory(category: YahtzeeCategory) {
    performScoreCategory(category, allowBot = false)
  }

  fun undoLastScore() {
    updateGame(nextLastScoredCells = { _, _, _ -> emptyList() }) { YahtzeeRules.undoLastScore(it) }
  }

  private fun performRoll(allowBot: Boolean): YahtzeeGameState? =
    updateGame(
      allowBot = allowBot,
      nextLastScoredCells = { prev, _, currentCells ->
        if (prev.isCurrentPlayerBot) currentCells else emptyList()
      },
    ) {
      YahtzeeRules.roll(it, nextDie = nextDie)
    }

  private fun performToggleHold(
    index: Int,
    allowBot: Boolean,
    persist: Boolean = !allowBot,
  ): YahtzeeGameState? =
    updateGame(allowBot = allowBot, persist = persist) { YahtzeeRules.toggleHold(it, index) }

  private fun performScoreCategory(
    category: YahtzeeCategory,
    allowBot: Boolean,
  ): YahtzeeGameState? {
    if (!allowBot) {
      val atomicStarted = startAtomicHumanScoreToBots(category)
      if (atomicStarted != null) {
        return atomicStarted
      }
    }
    return updateGame(
      allowBot = allowBot,
      incrementScoreEvent = true,
      nextLastScoredCells = { prev, next, currentCells ->
        nextLastScoredCellsAfterScore(prev, next, currentCells, category)
      },
    ) {
      YahtzeeRules.scoreCategory(it, category)
    }
  }

  private fun startAtomicHumanScoreToBots(category: YahtzeeCategory): YahtzeeGameState? {
    val humanScored =
      synchronized(stateLock) {
        val current = _uiState.value
        if (
          current.game.isCurrentPlayerBot ||
            current.isSimulatingInstantBots ||
            pendingInstantBatch != null ||
            current.settings.bots.animateTurns ||
            !isBotExecutionActive
        ) {
          return@synchronized null
        }
        val scored = YahtzeeRules.scoreCategory(current.game, category)
        if (
          scored == current.game || scored.phase != GamePhase.PLAYING || !scored.isCurrentPlayerBot
        ) {
          return@synchronized null
        }
        val nextCells =
          nextLastScoredCellsAfterScore(current.game, scored, current.lastScoredCells, category)
        val players =
          scored.players.map(PlayerScorecard::toSetupPlayer).ifEmpty { current.setupPlayers }
        pendingInstantBatch =
          PendingInstantBatch(
            startGame = scored,
            startLastScoredCells = nextCells,
            botProfiles = botProfiles.toMap(),
            flushStartGameOnPause = true,
            isNewSession = false,
          )
        _uiState.value = current.copy(instantBotVisualState = InstantBotVisualState.HOLD_PREVIOUS)
        latestSession =
          GameSession(
            state = scored,
            lastScoredCells = nextCells,
            lastPlayers = players,
            botProfiles = botProfiles,
          )
        botTurnRunner.restart()
        scored
      }
    if (humanScored != null) {
      persistSession()
    }
    return humanScored
  }

  private fun updateGame(
    allowBot: Boolean = false,
    incrementScoreEvent: Boolean = false,
    persist: Boolean = true,
    nextLastScoredCells:
      ((YahtzeeGameState, YahtzeeGameState, List<LastScoredCell>) -> List<LastScoredCell>)? =
      null,
    transform: (YahtzeeGameState) -> YahtzeeGameState,
  ): YahtzeeGameState? {
    val updatedState =
      synchronized(stateLock) {
        val current = _uiState.value
        if (
          !allowBot &&
            (current.game.isCurrentPlayerBot ||
              current.isSimulatingInstantBots ||
              pendingInstantBatch != null)
        ) {
          return@synchronized null
        }
        val next = transform(current.game)
        if (next == current.game) {
          null
        } else {
          val nextCells =
            nextLastScoredCells?.invoke(current.game, next, current.lastScoredCells)
              ?: current.lastScoredCells
          val nextScoreEventSeq =
            if (incrementScoreEvent && next.phase != GamePhase.GAME_OVER) {
              current.scoreEventSequence + 1
            } else {
              current.scoreEventSequence
            }
          val nextTurnStartSeq =
            if (incrementScoreEvent && next.phase == GamePhase.PLAYING) {
              current.turnStartSequence + 1
            } else {
              current.turnStartSequence
            }
          val nextBotHandoffSeq =
            if (
              current.settings.bots.animateTurns &&
                shouldTriggerBotHandoff(current.game, next, incrementScoreEvent)
            ) {
              current.botHandoffFeedbackSequence + 1
            } else {
              current.botHandoffFeedbackSequence
            }
          val clearStatus = shouldClearBotStatus(current.game, next)
          if (clearStatus) {
            botCommentary.clear()
          }
          _uiState.value =
            current.copy(
              game = next,
              lastScoredCells = nextCells,
              scoreEventSequence = nextScoreEventSeq,
              turnStartSequence = nextTurnStartSeq,
              botHandoffFeedbackSequence = nextBotHandoffSeq,
              botStatusText = if (clearStatus) null else current.botStatusText,
            )
          if (persist) {
            val players =
              next.players.map(PlayerScorecard::toSetupPlayer).ifEmpty { current.setupPlayers }
            latestSession =
              GameSession(
                state = next,
                lastScoredCells = nextCells,
                lastPlayers = players,
                botProfiles = botProfiles,
              )
          }
          botTurnRunner.sync()
          next
        }
      }
    if (persist && updatedState != null) {
      persistSession()
    }
    return updatedState
  }

  private fun commitInstantBotBatch(
    expectedStartGame: YahtzeeGameState,
    result: InstantBotBatchResult,
    isCurrentJobLocked: () -> Boolean,
  ): Boolean {
    val committed =
      synchronized(stateLock) {
        val current = _uiState.value
        val pending = pendingInstantBatch
        val matchesExpected =
          if (pending != null) {
            pending.startGame == expectedStartGame
          } else {
            current.game == expectedStartGame
          }
        if (
          !isCurrentJobLocked() ||
            !shouldRunBotsLocked(current) ||
            current.settings.bots.animateTurns ||
            !matchesExpected
        ) {
          return@synchronized false
        }
        val next = result.game
        if (pending == null && next == current.game) {
          if (current.instantBotVisualState != InstantBotVisualState.NONE) {
            _uiState.value = current.copy(instantBotVisualState = InstantBotVisualState.NONE)
          }
          return@synchronized false
        }
        pendingInstantBatch = null
        if (pending != null && pending.isNewSession) {
          botProfiles = pending.botProfiles
          lastAddedBotIndex = null
          hasAddedBotInSetup = false
        }
        val hasScoreEvent =
          next.phase != GamePhase.GAME_OVER &&
            (result.botScoredCount > 0 || (pending != null && !pending.isNewSession))
        val nextScoreEventSeq =
          if (hasScoreEvent) {
            current.scoreEventSequence + 1
          } else {
            current.scoreEventSequence
          }
        val hasTurnStart =
          next.phase == GamePhase.PLAYING && (result.botScoredCount > 0 || pending != null)
        val nextTurnStartSeq =
          if (hasTurnStart) {
            current.turnStartSequence + 1
          } else {
            current.turnStartSequence
          }
        botCommentary.clear()
        if (pending != null && pending.isNewSession) {
          _settledRollSequence.value = next.rollSequence
        } else if (next.rollSequence > _settledRollSequence.value) {
          _settledRollSequence.value = next.rollSequence
        }
        val sanitizedPlayers =
          next.players.map(PlayerScorecard::toSetupPlayer).ifEmpty { current.setupPlayers }
        _uiState.value =
          current.copy(
            game = next,
            setupPlayers =
              if (pending != null && pending.isNewSession) {
                sanitizedPlayers
              } else {
                current.setupPlayers
              },
            defaultBotIntelligence =
              if (pending != null && pending.isNewSession) {
                null
              } else {
                current.defaultBotIntelligence
              },
            canCancelSetup =
              if (pending != null && pending.isNewSession) {
                false
              } else {
                current.canCancelSetup
              },
            lastScoredCells = result.lastScoredCells,
            scoreEventSequence = nextScoreEventSeq,
            turnStartSequence = nextTurnStartSeq,
            botStatusText = null,
            instantBotVisualState = InstantBotVisualState.NONE,
          )
        latestSession =
          GameSession(
            state = next,
            lastScoredCells = result.lastScoredCells,
            lastPlayers = sanitizedPlayers,
            botProfiles = botProfiles,
          )
        true
      }
    if (committed) {
      persistSession()
    }
    return committed
  }

  private fun abortPendingInstantBatchLocked(clearBlankBoard: Boolean): Boolean {
    val current = _uiState.value
    val pending = pendingInstantBatch
    pendingInstantBatch = null
    if (pending != null && pending.flushStartGameOnPause) {
      val next = pending.startGame
      val nextScoreEventSeq =
        if (next.phase != GamePhase.GAME_OVER) {
          current.scoreEventSequence + 1
        } else {
          current.scoreEventSequence
        }
      val nextTurnStartSeq =
        if (next.phase == GamePhase.PLAYING) {
          current.turnStartSequence + 1
        } else {
          current.turnStartSequence
        }
      val sanitizedPlayers =
        next.players.map(PlayerScorecard::toSetupPlayer).ifEmpty { current.setupPlayers }
      _uiState.value =
        current.copy(
          game = next,
          lastScoredCells = pending.startLastScoredCells,
          scoreEventSequence = nextScoreEventSeq,
          turnStartSequence = nextTurnStartSeq,
          botStatusText = null,
          instantBotVisualState = InstantBotVisualState.NONE,
        )
      latestSession =
        GameSession(
          state = next,
          lastScoredCells = pending.startLastScoredCells,
          lastPlayers = sanitizedPlayers,
          botProfiles = botProfiles,
        )
      return true
    }
    val shouldClearVisual =
      pending != null ||
        (clearBlankBoard && current.instantBotVisualState == InstantBotVisualState.BLANK_BOARD)
    if (shouldClearVisual && current.instantBotVisualState != InstantBotVisualState.NONE) {
      _uiState.value = current.copy(instantBotVisualState = InstantBotVisualState.NONE)
    }
    return false
  }

  private fun shouldRunBotsLocked(state: YahtzeeUiState): Boolean =
    isBotExecutionActive &&
      state.isLoaded &&
      (pendingInstantBatch != null ||
        (state.game.phase == GamePhase.PLAYING && state.game.isCurrentPlayerBot))

  private fun publishBotIntent(intent: BotIntent?) {
    synchronized(stateLock) {
      val current = _uiState.value
      if (!shouldRunBotsLocked(current) || !current.settings.bots.animateTurns) return
      val nextText =
        botCommentary.publish(
          intent = intent,
          commentaryEnabled = current.settings.bots.commentaryEnabled,
          currentStatusText = current.botStatusText,
        )
      if (nextText != current.botStatusText) {
        _uiState.value = current.copy(botStatusText = nextText)
      }
    }
  }

  private fun persistSettings() {
    viewModelScope.launch {
      persistenceMutex.withLock {
        val snapshot = synchronized(stateLock) { latestSettings } ?: return@withLock
        if (snapshot == lastPersistedSettings) return@withLock
        persistence.saveSettings(snapshot)
        lastPersistedSettings = snapshot
      }
    }
  }

  private fun persistSession() {
    viewModelScope.launch {
      persistenceMutex.withLock {
        val snapshot = synchronized(stateLock) { latestSession } ?: return@withLock
        if (snapshot == lastPersistedSession) return@withLock
        persistence.saveSession(snapshot)
        lastPersistedSession = snapshot
      }
    }
  }

  companion object {
    fun factory(context: Context): ViewModelProvider.Factory {
      val appContext = context.applicationContext
      return viewModelFactory {
        initializer { YahtzeeViewModel(GameStateStore.fromContext(appContext)) }
      }
    }
  }
}

internal fun nextLastScoredCellsAfterScore(
  previous: YahtzeeGameState,
  next: YahtzeeGameState,
  currentCells: List<LastScoredCell>,
  category: YahtzeeCategory,
): List<LastScoredCell> {
  if (next.phase == GamePhase.GAME_OVER) return emptyList()
  val clearIncomingHuman = !next.isCurrentPlayerBot
  val newCell = LastScoredCell(playerIndex = previous.currentPlayerIndex, category = category)
  return currentCells.filterNot {
    it.playerIndex == previous.currentPlayerIndex ||
      (clearIncomingHuman && it.playerIndex == next.currentPlayerIndex)
  } + newCell
}

private fun shouldTriggerBotHandoff(
  previous: YahtzeeGameState,
  next: YahtzeeGameState,
  incrementScoreEvent: Boolean,
): Boolean =
  incrementScoreEvent &&
    previous.isCurrentPlayerBot &&
    ((next.phase == GamePhase.PLAYING && !next.isCurrentPlayerBot) ||
      (next.phase == GamePhase.GAME_OVER && next.players.any { !it.isBot }))

private fun shouldClearBotStatus(
  previous: YahtzeeGameState,
  next: YahtzeeGameState,
): Boolean =
  next.phase != GamePhase.PLAYING ||
    !next.isCurrentPlayerBot ||
    next.currentPlayerIndex != previous.currentPlayerIndex ||
    next.rollCount == 0 ||
    (previous.rollCount == 0 && next.rollCount == 1)
