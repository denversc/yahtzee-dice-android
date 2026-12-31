package com.yahtzeedice.app.ui

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.yahtzeedice.app.bot.BeginnerPersonality
import com.yahtzeedice.app.bot.BotDecision
import com.yahtzeedice.app.bot.BotDecisionPacing
import com.yahtzeedice.app.bot.BotIntent
import com.yahtzeedice.app.bot.BotStrategies
import com.yahtzeedice.app.data.AppSettings
import com.yahtzeedice.app.data.GamePersistence
import com.yahtzeedice.app.data.GameStateStore
import com.yahtzeedice.app.data.LastScoredCell
import com.yahtzeedice.app.engine.BotIntelligence
import com.yahtzeedice.app.engine.GamePhase
import com.yahtzeedice.app.engine.PlayerType
import com.yahtzeedice.app.engine.SetupPlayer
import com.yahtzeedice.app.engine.SetupPlayers
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeGameState
import com.yahtzeedice.app.engine.YahtzeeRules
import com.yahtzeedice.app.ui.bot.BotIntentFormatter
import com.yahtzeedice.app.ui.bot.CuratedBotIntentFormatter
import kotlin.random.Random
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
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

data class YahtzeeUiState(
  val isLoaded: Boolean = false,
  val game: YahtzeeGameState = YahtzeeGameState(),
  val setupPlayers: List<SetupPlayer> = SetupPlayers.DEFAULT_PLAYERS,
  val canCancelSetup: Boolean = false,
  val settings: AppSettings = AppSettings(),
  val lastScoredCells: List<LastScoredCell> = emptyList(),
  val scoreEventSequence: Int = 0,
  val botHandoffFeedbackSequence: Int = 0,
  val botStatusText: String? = null,
)

class YahtzeeViewModel(
  private val persistence: GamePersistence,
  private val botTurnTiming: BotTurnTiming = BotTurnTiming(),
  private val botRandom: Random = Random.Default,
  private val botIntentFormatter: BotIntentFormatter = CuratedBotIntentFormatter,
  private val nextDie: () -> Int = { Random.nextInt(1, 7) },
) : ViewModel() {
  private data class SessionRecord(
    val state: YahtzeeGameState,
    val lastScoredCells: List<LastScoredCell>,
    val lastPlayers: List<SetupPlayer>,
    val botPersonalities: Map<Int, BeginnerPersonality> = emptyMap(),
  )

  private val stateLock = Any()
  private val persistenceMutex = Mutex()
  private var latestSettings: AppSettings? = null
  private var latestSession: SessionRecord? = null
  private var lastPersistedSettings: AppSettings? = null
  private var lastPersistedSession: SessionRecord? = null
  private var isBotExecutionActive: Boolean = false
  private var botRunnerJob: Job? = null
  private var botPersonalities: Map<Int, BeginnerPersonality> = emptyMap()
  private var activeBotIntent: BotIntent? = null
  private var lastPublishedBotStatusText: String? = null

  private val _settledRollSequence = MutableStateFlow(0)
  private val _uiState = MutableStateFlow(YahtzeeUiState())
  val uiState: StateFlow<YahtzeeUiState> = _uiState.asStateFlow()

  init {
    viewModelScope.launch {
      persistenceMutex.withLock {
        val persisted = persistence.load()
        val initialPlayers =
          if (persisted.state.players.isNotEmpty()) {
            persisted.state.players.map { SetupPlayer(name = it.name, type = it.type) }
          } else {
            persisted.lastPlayers
          }
        val resolvedPersonalities =
          BeginnerPersonality.assignForPlayers(
            players = persisted.state.players,
            existing = persisted.botPersonalities,
            random = botRandom,
          )
        lastPersistedSettings = persisted.settings
        lastPersistedSession =
          SessionRecord(
            state = persisted.state,
            lastScoredCells = persisted.lastScoredCells,
            lastPlayers = initialPlayers,
            botPersonalities = persisted.botPersonalities,
          )
        synchronized(stateLock) {
          botPersonalities = resolvedPersonalities
          _settledRollSequence.value = persisted.state.rollSequence
          _uiState.value =
            YahtzeeUiState(
              isLoaded = true,
              game = persisted.state,
              setupPlayers = initialPlayers,
              canCancelSetup = false,
              settings = persisted.settings,
              lastScoredCells = persisted.lastScoredCells,
              scoreEventSequence = 0,
              botHandoffFeedbackSequence = 0,
            )
          syncBotRunnerLocked()
        }
      }
    }
  }

  fun setBotExecutionActive(active: Boolean) {
    synchronized(stateLock) {
      if (isBotExecutionActive == active) return
      isBotExecutionActive = active
      syncBotRunnerLocked()
    }
  }

  fun onRollAnimationSettled(rollSequence: Int) {
    synchronized(stateLock) {
      if (rollSequence > _settledRollSequence.value) {
        _settledRollSequence.value = rollSequence
      }
    }
  }

  fun updateSettings(transform: (AppSettings) -> AppSettings) {
    val changed =
      synchronized(stateLock) {
        val current = _uiState.value
        val nextSettings = transform(current.settings)
        if (nextSettings == current.settings) {
          false
        } else {
          if (!nextSettings.botCommentaryEnabled) {
            activeBotIntent = null
          }
          _uiState.value =
            current.copy(
              settings = nextSettings,
              botStatusText =
                if (nextSettings.botCommentaryEnabled) current.botStatusText else null,
            )
          latestSettings = nextSettings
          true
        }
      }
    if (changed) {
      persistSettings()
    }
  }

  fun updateSetupPlayerName(index: Int, name: String) {
    synchronized(stateLock) {
      val current = _uiState.value
      val updated = SetupPlayers.updateName(current.setupPlayers, index, name)
      if (updated != current.setupPlayers) {
        _uiState.value = current.copy(setupPlayers = updated)
      }
    }
  }

  fun addSetupHuman() {
    synchronized(stateLock) {
      val current = _uiState.value
      val updated = SetupPlayers.addHuman(current.setupPlayers)
      if (updated != current.setupPlayers) {
        _uiState.value = current.copy(setupPlayers = updated)
      }
    }
  }

  fun addSetupBot(intelligence: BotIntelligence = SetupPlayers.DEFAULT_BOT_INTELLIGENCE) {
    synchronized(stateLock) {
      val current = _uiState.value
      val updated = SetupPlayers.addBot(current.setupPlayers, intelligence)
      if (updated != current.setupPlayers) {
        _uiState.value = current.copy(setupPlayers = updated)
      }
    }
  }

  fun updateSetupPlayerType(index: Int, type: PlayerType) {
    synchronized(stateLock) {
      val current = _uiState.value
      val updated = SetupPlayers.updateType(current.setupPlayers, index, type)
      if (updated != current.setupPlayers) {
        _uiState.value = current.copy(setupPlayers = updated)
      }
    }
  }

  fun removeSetupPlayer(index: Int) {
    synchronized(stateLock) {
      val current = _uiState.value
      val updated = SetupPlayers.removePlayer(current.setupPlayers, index)
      if (updated != current.setupPlayers) {
        _uiState.value = current.copy(setupPlayers = updated)
      }
    }
  }

  fun startGameFromSetup() {
    synchronized(stateLock) {
      val current = _uiState.value
      val roster = current.setupPlayers.ifEmpty { SetupPlayers.DEFAULT_PLAYERS }
      val newGame = YahtzeeRules.startNewGame(roster)
      val sanitizedPlayers = newGame.players.map { SetupPlayer(name = it.name, type = it.type) }
      val dealtPersonalities =
        BeginnerPersonality.assignForPlayers(newGame.players, random = botRandom)
      botPersonalities = dealtPersonalities
      _settledRollSequence.value = newGame.rollSequence
      activeBotIntent = null
      _uiState.value =
        current.copy(
          game = newGame,
          setupPlayers = sanitizedPlayers,
          canCancelSetup = false,
          lastScoredCells = emptyList(),
          botStatusText = null,
        )
      latestSession =
        SessionRecord(
          state = newGame,
          lastScoredCells = emptyList(),
          lastPlayers = sanitizedPlayers,
          botPersonalities = dealtPersonalities,
        )
      restartBotRunnerLocked()
    }
    persistSession()
  }

  fun openNewGameSetup() {
    synchronized(stateLock) {
      val current = _uiState.value
      val roster =
        current.game.players
          .map { SetupPlayer(name = it.name, type = it.type) }
          .ifEmpty { current.setupPlayers.ifEmpty { SetupPlayers.DEFAULT_PLAYERS } }
      activeBotIntent = null
      _uiState.value =
        current.copy(
          setupPlayers = roster,
          game = current.game.copy(phase = GamePhase.SETUP),
          canCancelSetup =
            current.game.phase == GamePhase.PLAYING && current.game.players.isNotEmpty(),
          botStatusText = null,
        )
      syncBotRunnerLocked()
    }
  }

  fun cancelSetup() {
    synchronized(stateLock) {
      val current = _uiState.value
      if (!current.canCancelSetup) return
      _uiState.value =
        current.copy(
          game = current.game.copy(phase = GamePhase.PLAYING),
          canCancelSetup = false,
        )
      syncBotRunnerLocked()
    }
  }

  fun playAgain() {
    synchronized(stateLock) {
      val current = _uiState.value
      if (current.game.players.isEmpty()) return
      val newGame = YahtzeeRules.playAgain(current.game)
      val players = newGame.players.map { SetupPlayer(name = it.name, type = it.type) }
      val dealtPersonalities =
        BeginnerPersonality.assignForPlayers(newGame.players, random = botRandom)
      botPersonalities = dealtPersonalities
      _settledRollSequence.value = newGame.rollSequence
      activeBotIntent = null
      _uiState.value =
        current.copy(
          game = newGame,
          setupPlayers = players,
          canCancelSetup = false,
          lastScoredCells = emptyList(),
          botStatusText = null,
        )
      latestSession =
        SessionRecord(
          state = newGame,
          lastScoredCells = emptyList(),
          lastPlayers = players,
          botPersonalities = dealtPersonalities,
        )
      restartBotRunnerLocked()
    }
    persistSession()
  }

  fun roll() {
    performRoll(allowBot = false)
  }

  fun toggleHold(index: Int) {
    performToggleHold(index, allowBot = false)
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

  private fun performToggleHold(index: Int, allowBot: Boolean): YahtzeeGameState? =
    updateGame(allowBot = allowBot) { YahtzeeRules.toggleHold(it, index) }

  private fun performScoreCategory(
    category: YahtzeeCategory,
    allowBot: Boolean,
  ): YahtzeeGameState? =
    updateGame(
      allowBot = allowBot,
      incrementScoreEvent = true,
      nextLastScoredCells = { prev, next, currentCells ->
        if (next.phase == GamePhase.GAME_OVER) {
          emptyList()
        } else {
          val clearIncomingHuman = !next.isCurrentPlayerBot
          val newCell = LastScoredCell(playerIndex = prev.currentPlayerIndex, category = category)
          currentCells.filterNot {
            it.playerIndex == prev.currentPlayerIndex ||
              (clearIncomingHuman && it.playerIndex == next.currentPlayerIndex)
          } + newCell
        }
      },
    ) {
      YahtzeeRules.scoreCategory(it, category)
    }

  private fun updateGame(
    allowBot: Boolean = false,
    incrementScoreEvent: Boolean = false,
    nextLastScoredCells:
      ((YahtzeeGameState, YahtzeeGameState, List<LastScoredCell>) -> List<LastScoredCell>)? =
      null,
    transform: (YahtzeeGameState) -> YahtzeeGameState,
  ): YahtzeeGameState? {
    val updatedState =
      synchronized(stateLock) {
        val current = _uiState.value
        if (!allowBot && current.game.isCurrentPlayerBot) {
          return@synchronized null
        }
        val next = transform(current.game)
        if (next == current.game) {
          null
        } else {
          val nextCells =
            if (nextLastScoredCells != null) {
              nextLastScoredCells(current.game, next, current.lastScoredCells)
            } else {
              current.lastScoredCells
            }
          val nextScoreEventSeq =
            if (incrementScoreEvent && next.phase != GamePhase.GAME_OVER) {
              current.scoreEventSequence + 1
            } else {
              current.scoreEventSequence
            }
          val shouldTriggerBotHandoff =
            incrementScoreEvent &&
              current.game.isCurrentPlayerBot &&
              ((next.phase == GamePhase.PLAYING && !next.isCurrentPlayerBot) ||
                (next.phase == GamePhase.GAME_OVER && next.players.any { !it.isBot }))
          val nextBotHandoffSeq =
            if (shouldTriggerBotHandoff) {
              current.botHandoffFeedbackSequence + 1
            } else {
              current.botHandoffFeedbackSequence
            }
          val players =
            next.players
              .map { SetupPlayer(name = it.name, type = it.type) }
              .ifEmpty { current.setupPlayers }
          val shouldClearBotStatus =
            incrementScoreEvent ||
              next.phase != GamePhase.PLAYING ||
              !next.isCurrentPlayerBot ||
              next.currentPlayerIndex != current.game.currentPlayerIndex ||
              next.rollCount == 0 ||
              (current.game.rollCount == 0 && next.rollCount == 1)
          if (shouldClearBotStatus) {
            activeBotIntent = null
          }
          val nextBotStatusText = if (shouldClearBotStatus) null else current.botStatusText
          _uiState.value =
            current.copy(
              game = next,
              lastScoredCells = nextCells,
              scoreEventSequence = nextScoreEventSeq,
              botHandoffFeedbackSequence = nextBotHandoffSeq,
              botStatusText = nextBotStatusText,
            )
          latestSession =
            SessionRecord(
              state = next,
              lastScoredCells = nextCells,
              lastPlayers = players,
              botPersonalities = botPersonalities,
            )
          syncBotRunnerLocked()
          next
        }
      }
    if (updatedState != null) {
      persistSession()
    }
    return updatedState
  }

  private fun shouldRunBotsLocked(state: YahtzeeUiState): Boolean =
    isBotExecutionActive &&
      state.isLoaded &&
      state.game.phase == GamePhase.PLAYING &&
      state.game.isCurrentPlayerBot

  private fun restartBotRunnerLocked() {
    botRunnerJob?.cancel()
    botRunnerJob = null
    syncBotRunnerLocked()
  }

  private fun syncBotRunnerLocked() {
    val shouldRun = shouldRunBotsLocked(_uiState.value)
    if (!shouldRun) {
      botRunnerJob?.cancel()
      botRunnerJob = null
    } else if (botRunnerJob?.isActive != true) {
      botRunnerJob = viewModelScope.launch { runBotTurnsLoop() }
    }
  }

  private suspend fun runBotTurnsLoop() {
    val currentJob = currentCoroutineContext()[Job]
    var completedBotTurnInLoop = false
    try {
      while (true) {
        val snapshot =
          synchronized(stateLock) {
            if (botRunnerJob !== currentJob || !shouldRunBotsLocked(_uiState.value)) return
            _uiState.value
          }
        val game = snapshot.game

        if (game.rollCount == 0) {
          val startDelayMs =
            if (completedBotTurnInLoop) {
              botTurnTiming.botToBotTurnStartDelayMs
            } else {
              botTurnTiming.turnStartDelayMs
            }
          delay(startDelayMs)
          performRoll(allowBot = true) ?: return
          continue
        }

        waitForRollVisualReadability(game.rollSequence)

        val (stateForDecision, intelligence, personality) =
          synchronized(stateLock) {
            if (botRunnerJob !== currentJob || !shouldRunBotsLocked(_uiState.value)) return
            val currentGame = _uiState.value.game
            val tier = currentGame.currentPlayer?.botIntelligence ?: return
            val assigned =
              botPersonalities[currentGame.currentPlayerIndex] ?: BeginnerPersonality.BALANCED
            Triple(currentGame, tier, assigned)
          }
        if (stateForDecision.rollCount <= 0) continue

        val strategy =
          BotStrategies.forIntelligence(intelligence, beginnerPersonality = personality)
        when (val decision = strategy.decide(stateForDecision, botRandom)) {
          is BotDecision.Score -> {
            val suspenseDelayMs = currentSuspenseDelayMs(decision.pacing)
            if (decision.intent != null) {
              publishBotIntent(decision.intent)
            } else if (suspenseDelayMs > 0L) {
              publishBotIntent(null)
            }
            if (suspenseDelayMs > 0L) {
              delay(suspenseDelayMs)
            }
            performScoreCategory(decision.category, allowBot = true) ?: return
            completedBotTurnInLoop = true
          }
          is BotDecision.HoldAndRoll -> {
            publishBotIntent(decision.intent)
            val unholdIndices =
              (0 until YahtzeeRules.DICE_COUNT).filter {
                stateForDecision.held[it] && !decision.targetHeld[it]
              }
            val holdIndices =
              (0 until YahtzeeRules.DICE_COUNT).filter {
                !stateForDecision.held[it] && decision.targetHeld[it]
              }
            val changedIndices = unholdIndices + holdIndices
            if (changedIndices.isNotEmpty()) {
              changedIndices.forEachIndexed { stepIdx, dieIdx ->
                if (stepIdx > 0) {
                  delay(botTurnTiming.betweenHoldTogglesDelayMs)
                }
                performToggleHold(dieIdx, allowBot = true) ?: return
              }
              delay(botTurnTiming.afterHoldsBeforeRollDelayMs)
            }
            val suspenseDelayMs = currentSuspenseDelayMs(decision.pacing)
            if (suspenseDelayMs > 0L) {
              delay(suspenseDelayMs)
            }
            performRoll(allowBot = true) ?: return
          }
        }
      }
    } finally {
      synchronized(stateLock) {
        if (botRunnerJob === currentJob) {
          botRunnerJob = null
        }
      }
    }
  }

  private fun publishBotIntent(intent: BotIntent?) {
    synchronized(stateLock) {
      val current = _uiState.value
      if (!shouldRunBotsLocked(current)) return
      if (intent == null || !current.settings.botCommentaryEnabled) {
        activeBotIntent = null
        if (current.botStatusText != null) {
          _uiState.value = current.copy(botStatusText = null)
        }
        return
      }
      if (intent == activeBotIntent && current.botStatusText != null) {
        return
      }
      val nextText =
        botIntentFormatter.format(
          intent = intent,
          previousText = lastPublishedBotStatusText,
          random = botRandom,
        )
      activeBotIntent = intent
      lastPublishedBotStatusText = nextText
      if (nextText != current.botStatusText) {
        _uiState.value = current.copy(botStatusText = nextText)
      }
    }
  }

  private fun currentSuspenseDelayMs(pacing: BotDecisionPacing): Long {
    val animEnabled = synchronized(stateLock) { _uiState.value.settings.rollAnimationEnabled }
    return if (animEnabled) botTurnTiming.suspenseDelayMs(pacing) else 0L
  }

  private suspend fun waitForRollVisualReadability(rollSequence: Int) {
    val animEnabled = synchronized(stateLock) { _uiState.value.settings.rollAnimationEnabled }
    if (animEnabled) {
      combine(_settledRollSequence, _uiState) { settledSeq, ui ->
          settledSeq >= rollSequence || !ui.settings.rollAnimationEnabled
        }
        .first { it }
    }
    val postDelay =
      synchronized(stateLock) {
        if (_uiState.value.settings.rollAnimationEnabled) {
          botTurnTiming.postSettleDelayMs
        } else {
          botTurnTiming.postSnappedRollDelayMs
        }
      }
    delay(postDelay)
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
        persistence.saveSession(
          snapshot.state,
          snapshot.lastScoredCells,
          snapshot.lastPlayers,
          snapshot.botPersonalities,
        )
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
