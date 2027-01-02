package com.yahtzeedice.app

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yahtzeedice.app.engine.GamePhase
import com.yahtzeedice.app.ui.GameScreen
import com.yahtzeedice.app.ui.YahtzeeViewModel
import com.yahtzeedice.app.ui.applyHideStatusBar
import com.yahtzeedice.app.ui.help.ScoringHelpScreen
import com.yahtzeedice.app.ui.horizontalParallaxTransition
import com.yahtzeedice.app.ui.settings.SettingsScreen
import com.yahtzeedice.app.ui.setup.SetupScreen
import com.yahtzeedice.app.ui.stats.StatsScreen
import com.yahtzeedice.app.ui.theme.YahtzeeTheme
import com.yahtzeedice.app.ui.theme.isDarkTheme

class MainActivity : ComponentActivity() {
  private var shouldHideStatusBar: Boolean = false

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    setContent {
      YahtzeeApp(
        onHideStatusBarChanged = { enabled ->
          shouldHideStatusBar = enabled
          window.applyHideStatusBar(enabled)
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
      window.applyHideStatusBar(enabled = shouldHideStatusBar)
    }
  }
}

private enum class AppOverlay {
  NONE,
  SETTINGS,
  HELP,
  STATS,
}

@Composable
private fun YahtzeeApp(
  onHideStatusBarChanged: (Boolean) -> Unit,
  onDarkThemeChanged: (Boolean) -> Unit,
  viewModel: YahtzeeViewModel =
    viewModel(factory = YahtzeeViewModel.factory(LocalContext.current.applicationContext)),
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  var activeOverlay by rememberSaveable { mutableStateOf(AppOverlay.NONE) }
  var isHelpSheetOpen by remember { mutableStateOf(false) }
  var isAppResumed by remember { mutableStateOf(false) }

  LifecycleResumeEffect(Unit) {
    isAppResumed = true
    onPauseOrDispose { isAppResumed = false }
  }

  val darkTheme = uiState.settings.themeMode.isDarkTheme()
  val shouldHideStatusBar =
    uiState.isLoaded &&
      uiState.settings.hideStatusBar &&
      activeOverlay == AppOverlay.NONE &&
      uiState.game.phase != GamePhase.SETUP
  val botExecutionActive = isAppResumed && activeOverlay == AppOverlay.NONE && !isHelpSheetOpen

  LaunchedEffect(shouldHideStatusBar) { onHideStatusBarChanged(shouldHideStatusBar) }
  LaunchedEffect(darkTheme) { onDarkThemeChanged(darkTheme) }
  LaunchedEffect(botExecutionActive) { viewModel.setBotExecutionActive(botExecutionActive) }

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
          horizontalParallaxTransition(entering = targetState != AppOverlay.NONE)
        },
        label = "root_screen",
      ) { overlay ->
        when (overlay) {
          AppOverlay.SETTINGS ->
            SettingsScreen(
              settings = uiState.settings,
              onUpdateSettings = viewModel::updateSettings,
              onNavigateBack = { activeOverlay = AppOverlay.NONE },
            )
          AppOverlay.HELP -> ScoringHelpScreen(onNavigateBack = { activeOverlay = AppOverlay.NONE })
          AppOverlay.STATS ->
            StatsScreen(
              repository = viewModel.statsRepository,
              onPlayMatchup = { matchup ->
                viewModel.startMatchup(matchup)
                activeOverlay = AppOverlay.NONE
              },
              onNavigateBack = { activeOverlay = AppOverlay.NONE },
            )
          AppOverlay.NONE ->
            when (uiState.game.phase) {
              GamePhase.SETUP ->
                SetupScreen(
                  players = uiState.setupPlayers,
                  activeProfiles = uiState.activeProfiles,
                  orderRandomized = uiState.orderRandomized,
                  defaultBotIntelligence = uiState.defaultBotIntelligence,
                  canCancel = uiState.canCancelSetup,
                  onOrderRandomizedChange = viewModel::setOrderRandomized,
                  onNameChange = viewModel::updateSetupPlayerName,
                  onBotIntelligenceChange = viewModel::updateSetupBotIntelligence,
                  onColorChange = viewModel::updateSetupPlayerColor,
                  onMovePlayer = viewModel::moveSetupPlayer,
                  onAddHuman = viewModel::addSetupHuman,
                  onAddBot = viewModel::addSetupBot,
                  onReplaceWithProfile = viewModel::replaceSetupPlayerWithProfile,
                  onCreateAndReplaceWithProfile = { index, name, colorIndex, onResult ->
                    viewModel.createAndReplaceSetupPlayerWithProfile(
                      index = index,
                      name = name,
                      colorIndex = colorIndex,
                      onResult = onResult,
                    )
                  },
                  onRemovePlayer = viewModel::removeSetupPlayer,
                  onStartGame = viewModel::startGameFromSetup,
                  onCancel = viewModel::cancelSetup,
                  onSettingsClick = { activeOverlay = AppOverlay.SETTINGS },
                )
              GamePhase.PLAYING,
              GamePhase.GAME_OVER ->
                GameScreen(
                  game = uiState.game,
                  settings = uiState.settings,
                  lastScoredCells = uiState.lastScoredCells,
                  scoreEventSequence = uiState.scoreEventSequence,
                  turnStartSequence = uiState.turnStartSequence,
                  onConsumeBotTurnSheen = viewModel::consumeBotTurnSheen,
                  botHandoffFeedbackSequence = uiState.botHandoffFeedbackSequence,
                  botStatusText = uiState.botStatusText,
                  botPlayByPlay = uiState.botPlayByPlay,
                  instantBotVisualState = uiState.instantBotVisualState,
                  onRoll = viewModel::roll,
                  onToggleHold = viewModel::toggleHold,
                  onScoreCategory = viewModel::scoreCategory,
                  onUndo = viewModel::undoLastScore,
                  onNewGameClick = viewModel::openNewGameSetup,
                  onPlayAgain = viewModel::playAgain,
                  onStatsClick = { activeOverlay = AppOverlay.STATS },
                  onHelpClick = { activeOverlay = AppOverlay.HELP },
                  onSettingsClick = { activeOverlay = AppOverlay.SETTINGS },
                  onRollAnimationSettled = viewModel::onRollAnimationSettled,
                  onHelpSheetVisibleChanged = { isHelpSheetOpen = it },
                )
            }
        }
      }
    }
  }
}
