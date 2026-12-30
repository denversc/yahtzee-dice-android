package com.yahtzeedice.app.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.yahtzeedice.app.data.GameStateStore
import com.yahtzeedice.app.data.GameStateStore.VibrationSettings
import com.yahtzeedice.app.engine.GamePhase
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeGameState
import com.yahtzeedice.app.engine.YahtzeeRules
import com.yahtzeedice.app.ui.theme.ThemeMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class YahtzeeUiState(
  val isLoaded: Boolean = false,
  val game: YahtzeeGameState = YahtzeeGameState(),
  val setupPlayerNames: List<String> = listOf("Player 1"),
  val canCancelSetup: Boolean = false,
  val showNewGameConfirm: Boolean = false,
  val themeMode: ThemeMode = ThemeMode.SYSTEM,
  val fullScreenEnabled: Boolean = true,
  val vibrationSettings: VibrationSettings = VibrationSettings(),
)

class YahtzeeViewModel(application: Application) : AndroidViewModel(application) {
  private val store = GameStateStore(application.applicationContext)

  private val _uiState = MutableStateFlow(YahtzeeUiState())
  val uiState: StateFlow<YahtzeeUiState> = _uiState.asStateFlow()

  init {
    viewModelScope.launch {
      val persisted = store.load()
      val initialNames =
        if (persisted.state.players.isNotEmpty()) {
          persisted.state.players.map { it.name }
        } else {
          persisted.lastPlayerNames
        }
      _uiState.value =
        YahtzeeUiState(
          isLoaded = true,
          game = persisted.state,
          setupPlayerNames = initialNames,
          canCancelSetup = false,
          themeMode = persisted.themeMode,
          fullScreenEnabled = persisted.fullScreenEnabled,
          vibrationSettings = persisted.vibrationSettings,
        )
    }
  }

  fun setThemeMode(mode: ThemeMode) {
    _uiState.update { it.copy(themeMode = mode) }
    viewModelScope.launch { store.saveThemeMode(mode) }
  }

  fun setFullScreenEnabled(enabled: Boolean) {
    _uiState.update { it.copy(fullScreenEnabled = enabled) }
    viewModelScope.launch { store.saveFullScreenEnabled(enabled) }
  }

  fun updateVibrationSettings(transform: (VibrationSettings) -> VibrationSettings) {
    var updated: VibrationSettings? = null
    _uiState.update { current ->
      val next = transform(current.vibrationSettings)
      updated = next
      current.copy(vibrationSettings = next)
    }
    updated?.let { settings -> viewModelScope.launch { store.saveVibrationSettings(settings) } }
  }

  fun updateSetupPlayerName(index: Int, name: String) {
    _uiState.update { current ->
      if (index !in current.setupPlayerNames.indices) return@update current
      val updated = current.setupPlayerNames.toMutableList().apply { this[index] = name.take(100) }
      current.copy(setupPlayerNames = updated)
    }
  }

  fun addSetupPlayer() {
    _uiState.update { current ->
      if (current.setupPlayerNames.size >= YahtzeeRules.MAX_PLAYERS) return@update current
      val nextNumber = current.setupPlayerNames.size + 1
      current.copy(setupPlayerNames = current.setupPlayerNames + "Player $nextNumber")
    }
  }

  fun removeSetupPlayer(index: Int) {
    _uiState.update { current ->
      if (current.setupPlayerNames.size <= YahtzeeRules.MIN_PLAYERS) return@update current
      if (index !in current.setupPlayerNames.indices) return@update current
      val updated = current.setupPlayerNames.toMutableList().apply { removeAt(index) }
      current.copy(setupPlayerNames = updated)
    }
  }

  fun startGameFromSetup() {
    val names = _uiState.value.setupPlayerNames
    val newGame = YahtzeeRules.startNewGame(names)
    val sanitizedNames = newGame.players.map { it.name }
    _uiState.update {
      it.copy(
        game = newGame,
        setupPlayerNames = sanitizedNames,
        canCancelSetup = false,
        showNewGameConfirm = false,
      )
    }
    viewModelScope.launch {
      store.saveLastPlayerNames(sanitizedNames)
      store.saveState(newGame)
    }
  }

  fun openNewGameSetup(requireConfirmIfActive: Boolean = true) {
    val current = _uiState.value
    val hasProgress =
      current.game.phase == GamePhase.PLAYING &&
        current.game.players.any { it.scores.isNotEmpty() || current.game.rollCount > 0 }
    if (requireConfirmIfActive && hasProgress) {
      _uiState.update { it.copy(showNewGameConfirm = true) }
      return
    }
    val names =
      current.game.players
        .map { it.name }
        .ifEmpty { current.setupPlayerNames.ifEmpty { listOf("Player 1") } }
    _uiState.update {
      it.copy(
        setupPlayerNames = names,
        game = it.game.copy(phase = GamePhase.SETUP),
        canCancelSetup =
          current.game.phase == GamePhase.PLAYING && current.game.players.isNotEmpty(),
        showNewGameConfirm = false,
      )
    }
  }

  fun dismissNewGameConfirm() {
    _uiState.update { it.copy(showNewGameConfirm = false) }
  }

  fun confirmOpenNewGameSetup() {
    openNewGameSetup(requireConfirmIfActive = false)
  }

  fun cancelSetup() {
    _uiState.update { current ->
      if (!current.canCancelSetup) return@update current
      val restoredPhase =
        if (current.game.players.all { it.isComplete }) GamePhase.GAME_OVER else GamePhase.PLAYING
      current.copy(
        game = current.game.copy(phase = restoredPhase),
        canCancelSetup = false,
      )
    }
  }

  fun playAgain() {
    val current = _uiState.value.game
    if (current.players.isEmpty()) return
    val newGame = YahtzeeRules.playAgain(current)
    _uiState.update { it.copy(game = newGame, canCancelSetup = false) }
    persistGame(newGame)
  }

  fun roll() {
    updateGame { YahtzeeRules.roll(it) }
  }

  fun toggleHold(index: Int) {
    updateGame { YahtzeeRules.toggleHold(it, index) }
  }

  fun scoreCategory(category: YahtzeeCategory) {
    updateGame { YahtzeeRules.scoreCategory(it, category) }
  }

  fun undoLastScore() {
    updateGame { YahtzeeRules.undoLastScore(it) }
  }

  private fun updateGame(transform: (YahtzeeGameState) -> YahtzeeGameState) {
    var updated: YahtzeeGameState? = null
    _uiState.update { current ->
      val next = transform(current.game)
      if (next === current.game) {
        current
      } else {
        updated = next
        current.copy(game = next)
      }
    }
    updated?.let(::persistGame)
  }

  private fun persistGame(game: YahtzeeGameState) {
    viewModelScope.launch { store.saveState(game) }
  }
}
