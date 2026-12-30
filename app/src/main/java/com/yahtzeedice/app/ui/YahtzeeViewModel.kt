package com.yahtzeedice.app.ui

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.yahtzeedice.app.data.AppSettings
import com.yahtzeedice.app.data.GamePersistence
import com.yahtzeedice.app.data.GameStateStore
import com.yahtzeedice.app.data.LastScoredCell
import com.yahtzeedice.app.engine.GamePhase
import com.yahtzeedice.app.engine.SetupPlayers
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeGameState
import com.yahtzeedice.app.engine.YahtzeeRules
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class YahtzeeUiState(
  val isLoaded: Boolean = false,
  val game: YahtzeeGameState = YahtzeeGameState(),
  val setupPlayerNames: List<String> = listOf("Player 1"),
  val canCancelSetup: Boolean = false,
  val settings: AppSettings = AppSettings(),
  val lastScored: LastScoredCell? = null,
)

class YahtzeeViewModel(
  private val persistence: GamePersistence,
) : ViewModel() {
  private data class SessionRecord(
    val state: YahtzeeGameState,
    val lastScored: LastScoredCell?,
    val lastPlayerNames: List<String>,
  )

  private val stateLock = Any()
  private val persistenceMutex = Mutex()
  private var latestSettings: AppSettings? = null
  private var latestSession: SessionRecord? = null
  private var lastPersistedSettings: AppSettings? = null
  private var lastPersistedSession: SessionRecord? = null

  private val _uiState = MutableStateFlow(YahtzeeUiState())
  val uiState: StateFlow<YahtzeeUiState> = _uiState.asStateFlow()

  init {
    viewModelScope.launch {
      persistenceMutex.withLock {
        val persisted = persistence.load()
        val initialNames =
          if (persisted.state.players.isNotEmpty()) {
            persisted.state.players.map { it.name }
          } else {
            persisted.lastPlayerNames
          }
        lastPersistedSettings = persisted.settings
        lastPersistedSession =
          SessionRecord(
            state = persisted.state,
            lastScored = persisted.lastScored,
            lastPlayerNames = initialNames,
          )
        synchronized(stateLock) {
          _uiState.value =
            YahtzeeUiState(
              isLoaded = true,
              game = persisted.state,
              setupPlayerNames = initialNames,
              canCancelSetup = false,
              settings = persisted.settings,
              lastScored = persisted.lastScored,
            )
        }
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
          _uiState.value = current.copy(settings = nextSettings)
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
      val updated = SetupPlayers.updateName(current.setupPlayerNames, index, name)
      if (updated != current.setupPlayerNames) {
        _uiState.value = current.copy(setupPlayerNames = updated)
      }
    }
  }

  fun addSetupPlayer() {
    synchronized(stateLock) {
      val current = _uiState.value
      val updated = SetupPlayers.addPlayer(current.setupPlayerNames)
      if (updated != current.setupPlayerNames) {
        _uiState.value = current.copy(setupPlayerNames = updated)
      }
    }
  }

  fun removeSetupPlayer(index: Int) {
    synchronized(stateLock) {
      val current = _uiState.value
      val updated = SetupPlayers.removePlayer(current.setupPlayerNames, index)
      if (updated != current.setupPlayerNames) {
        _uiState.value = current.copy(setupPlayerNames = updated)
      }
    }
  }

  fun startGameFromSetup() {
    synchronized(stateLock) {
      val current = _uiState.value
      val names = current.setupPlayerNames.ifEmpty { listOf("Player 1") }
      val newGame = YahtzeeRules.startNewGame(names)
      val sanitizedNames = newGame.players.map { it.name }
      _uiState.value =
        current.copy(
          game = newGame,
          setupPlayerNames = sanitizedNames,
          canCancelSetup = false,
          lastScored = null,
        )
      latestSession =
        SessionRecord(
          state = newGame,
          lastScored = null,
          lastPlayerNames = sanitizedNames,
        )
    }
    persistSession()
  }

  fun openNewGameSetup() {
    synchronized(stateLock) {
      val current = _uiState.value
      val names =
        current.game.players
          .map { it.name }
          .ifEmpty { current.setupPlayerNames.ifEmpty { listOf("Player 1") } }
      _uiState.value =
        current.copy(
          setupPlayerNames = names,
          game = current.game.copy(phase = GamePhase.SETUP),
          canCancelSetup =
            current.game.phase == GamePhase.PLAYING && current.game.players.isNotEmpty(),
        )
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
    }
  }

  fun playAgain() {
    val started =
      synchronized(stateLock) {
        val current = _uiState.value
        if (current.game.players.isEmpty()) return
        val newGame = YahtzeeRules.playAgain(current.game)
        val playerNames = newGame.players.map { it.name }
        _uiState.value =
          current.copy(
            game = newGame,
            setupPlayerNames = playerNames,
            canCancelSetup = false,
            lastScored = null,
          )
        latestSession =
          SessionRecord(
            state = newGame,
            lastScored = null,
            lastPlayerNames = playerNames,
          )
        true
      }
    if (started) {
      persistSession()
    }
  }

  fun roll() {
    updateGame(nextLastScored = { _, _ -> null }) { YahtzeeRules.roll(it) }
  }

  fun toggleHold(index: Int) {
    updateGame { YahtzeeRules.toggleHold(it, index) }
  }

  fun scoreCategory(category: YahtzeeCategory) {
    updateGame(
      nextLastScored = { prev, next ->
        if (next.phase == GamePhase.GAME_OVER) {
          null
        } else {
          LastScoredCell(playerIndex = prev.currentPlayerIndex, category = category)
        }
      },
    ) {
      YahtzeeRules.scoreCategory(it, category)
    }
  }

  fun undoLastScore() {
    updateGame(nextLastScored = { _, _ -> null }) { YahtzeeRules.undoLastScore(it) }
  }

  private fun updateGame(
    nextLastScored: ((YahtzeeGameState, YahtzeeGameState) -> LastScoredCell?)? = null,
    transform: (YahtzeeGameState) -> YahtzeeGameState,
  ) {
    val changed =
      synchronized(stateLock) {
        val current = _uiState.value
        val next = transform(current.game)
        if (next == current.game) {
          false
        } else {
          val nextLast =
            if (nextLastScored != null) {
              nextLastScored(current.game, next)
            } else {
              current.lastScored
            }
          val playerNames = next.players.map { it.name }.ifEmpty { current.setupPlayerNames }
          _uiState.value = current.copy(game = next, lastScored = nextLast)
          latestSession =
            SessionRecord(
              state = next,
              lastScored = nextLast,
              lastPlayerNames = playerNames,
            )
          true
        }
      }
    if (changed) {
      persistSession()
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
        persistence.saveSession(snapshot.state, snapshot.lastScored, snapshot.lastPlayerNames)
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
