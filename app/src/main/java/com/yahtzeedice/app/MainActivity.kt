package com.yahtzeedice.app

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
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
import androidx.compose.runtime.LaunchedEffect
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
import com.yahtzeedice.app.ui.ScoringHelpScreen
import com.yahtzeedice.app.ui.SettingsScreen
import com.yahtzeedice.app.ui.SetupScreen
import com.yahtzeedice.app.ui.YahtzeeViewModel
import com.yahtzeedice.app.ui.theme.YahtzeeTheme
import com.yahtzeedice.app.ui.theme.isDarkTheme

private const val SETTINGS_TRANSITION_MS = 280

class MainActivity : ComponentActivity() {
  private var keepFullScreen: Boolean = false

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    setContent {
      YahtzeeApp(
        onFullScreenChanged = { enabled ->
          keepFullScreen = enabled
          applyFullScreen(enabled)
        },
        onDarkThemeChanged = { darkTheme ->
          val barStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { darkTheme }
          enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)
        },
      )
    }
  }

  override fun onWindowFocusChanged(hasFocus: Boolean) {
    super.onWindowFocusChanged(hasFocus)
    if (hasFocus) {
      applyFullScreen(enabled = keepFullScreen)
    }
  }

  private fun applyFullScreen(enabled: Boolean) {
    val controller = WindowCompat.getInsetsController(window, window.decorView)
    if (enabled) {
      controller.systemBarsBehavior =
        WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
      controller.hide(WindowInsetsCompat.Type.statusBars())
      controller.show(WindowInsetsCompat.Type.navigationBars())
    } else {
      controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
      controller.show(WindowInsetsCompat.Type.systemBars())
    }
  }
}

private enum class AppOverlay {
  NONE,
  SETTINGS,
  HELP,
}

@Composable
private fun YahtzeeApp(
  onFullScreenChanged: (Boolean) -> Unit,
  onDarkThemeChanged: (Boolean) -> Unit,
  viewModel: YahtzeeViewModel = viewModel(),
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  var activeOverlay by remember { mutableStateOf(AppOverlay.NONE) }
  val darkTheme = uiState.themeMode.isDarkTheme()
  val useImmersive =
    uiState.isLoaded &&
      uiState.fullScreenEnabled &&
      activeOverlay == AppOverlay.NONE &&
      uiState.game.phase != GamePhase.SETUP

  LaunchedEffect(useImmersive) { onFullScreenChanged(useImmersive) }
  LaunchedEffect(darkTheme) { onDarkThemeChanged(darkTheme) }

  YahtzeeTheme(darkTheme = darkTheme) {
    Surface(modifier = Modifier.fillMaxSize()) {
      if (!uiState.isLoaded) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
          CircularProgressIndicator()
        }
        return@Surface
      }

      AnimatedContent(
        targetState = activeOverlay,
        transitionSpec = {
          val enteringOverlay = targetState != AppOverlay.NONE
          val enter =
            slideInHorizontally(animationSpec = tween(SETTINGS_TRANSITION_MS)) { fullWidth ->
              if (enteringOverlay) fullWidth else -fullWidth / 3
            } + fadeIn(animationSpec = tween(SETTINGS_TRANSITION_MS))
          val exit =
            slideOutHorizontally(animationSpec = tween(SETTINGS_TRANSITION_MS)) { fullWidth ->
              if (enteringOverlay) -fullWidth / 3 else fullWidth
            } + fadeOut(animationSpec = tween(SETTINGS_TRANSITION_MS))
          enter togetherWith exit
        },
        label = "root_screen",
      ) { overlay ->
        when (overlay) {
          AppOverlay.SETTINGS ->
            SettingsScreen(
              themeMode = uiState.themeMode,
              fullScreenEnabled = uiState.fullScreenEnabled,
              rollAnimationEnabled = uiState.rollAnimationEnabled,
              vibrationSettings = uiState.vibrationSettings,
              soundSettings = uiState.soundSettings,
              onThemeModeSelected = viewModel::setThemeMode,
              onFullScreenChanged = viewModel::setFullScreenEnabled,
              onRollAnimationChanged = viewModel::setRollAnimationEnabled,
              onVibrationSettingsChanged = viewModel::updateVibrationSettings,
              onSoundSettingsChanged = viewModel::updateSoundSettings,
              onNavigateBack = { activeOverlay = AppOverlay.NONE },
            )
          AppOverlay.HELP -> ScoringHelpScreen(onNavigateBack = { activeOverlay = AppOverlay.NONE })
          AppOverlay.NONE ->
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
              GamePhase.GAME_OVER ->
                GameScreen(
                  game = uiState.game,
                  fullScreenEnabled = uiState.fullScreenEnabled,
                  rollAnimationEnabled = uiState.rollAnimationEnabled,
                  vibrationSettings = uiState.vibrationSettings,
                  soundSettings = uiState.soundSettings,
                  lastScored = uiState.lastScored,
                  onRoll = viewModel::roll,
                  onToggleHold = viewModel::toggleHold,
                  onScoreCategory = viewModel::scoreCategory,
                  onUndo = viewModel::undoLastScore,
                  onNewGameClick = viewModel::openNewGameSetup,
                  onPlayAgain = viewModel::playAgain,
                  onHelpClick = { activeOverlay = AppOverlay.HELP },
                  onSettingsClick = { activeOverlay = AppOverlay.SETTINGS },
                )
            }
        }
      }
    }
  }
}
