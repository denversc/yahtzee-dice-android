package com.yahtzeedice.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yahtzeedice.app.engine.GamePhase
import com.yahtzeedice.app.ui.GameScreen
import com.yahtzeedice.app.ui.SettingsScreen
import com.yahtzeedice.app.ui.SetupScreen
import com.yahtzeedice.app.ui.YahtzeeViewModel
import com.yahtzeedice.app.ui.theme.YahtzeeTheme

private const val SETTINGS_TRANSITION_MS = 280

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    hideSystemBars()
    setContent {
      YahtzeeTheme {
        Surface(modifier = Modifier.fillMaxSize()) {
          YahtzeeApp()
        }
      }
    }
  }

  override fun onWindowFocusChanged(hasFocus: Boolean) {
    super.onWindowFocusChanged(hasFocus)
    if (hasFocus) {
      hideSystemBars()
    }
  }

  private fun hideSystemBars() {
    val controller = WindowCompat.getInsetsController(window, window.decorView)
    controller.systemBarsBehavior =
      WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    controller.hide(WindowInsetsCompat.Type.systemBars())
  }
}

@Composable
private fun YahtzeeApp(viewModel: YahtzeeViewModel = viewModel()) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  var showSettings by remember { mutableStateOf(false) }

  if (!uiState.isLoaded) {
    Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
      CircularProgressIndicator()
    }
    return
  }

  AnimatedContent(
    targetState = showSettings,
    transitionSpec = {
      val enteringSettings = targetState
      val enter =
        slideInHorizontally(animationSpec = tween(SETTINGS_TRANSITION_MS)) { fullWidth ->
          if (enteringSettings) fullWidth else -fullWidth / 3
        } + fadeIn(animationSpec = tween(SETTINGS_TRANSITION_MS))
      val exit =
        slideOutHorizontally(animationSpec = tween(SETTINGS_TRANSITION_MS)) { fullWidth ->
          if (enteringSettings) -fullWidth / 3 else fullWidth
        } + fadeOut(animationSpec = tween(SETTINGS_TRANSITION_MS))
      enter togetherWith exit
    },
    label = "root_screen",
  ) { settingsVisible ->
    if (settingsVisible) {
      SettingsScreen(onNavigateBack = { showSettings = false })
    } else {
      when (uiState.game.phase) {
        GamePhase.SETUP ->
          SetupScreen(
            playerNames = uiState.setupPlayerNames,
            canCancel = uiState.canCancelSetup,
            onNameChange = viewModel::updateSetupPlayerName,
            onAddPlayer = viewModel::addSetupPlayer,
            onRemovePlayer = viewModel::removeSetupPlayer,
            onStartGame = viewModel::startGameFromSetup,
            onCancel = viewModel::cancelSetup,
          )
        GamePhase.PLAYING,
        GamePhase.GAME_OVER, ->
          GameScreen(
            game = uiState.game,
            showNewGameConfirm = uiState.showNewGameConfirm,
            onRoll = viewModel::roll,
            onToggleHold = viewModel::toggleHold,
            onScoreCategory = viewModel::scoreCategory,
            onUndo = viewModel::undoLastScore,
            onNewGameClick = { viewModel.openNewGameSetup(requireConfirmIfActive = true) },
            onDismissNewGameConfirm = viewModel::dismissNewGameConfirm,
            onConfirmNewGame = viewModel::confirmOpenNewGameSetup,
            onPlayAgain = viewModel::playAgain,
            onSettingsClick = { showSettings = true },
          )
      }
    }
  }
}
