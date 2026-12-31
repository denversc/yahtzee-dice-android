package com.yahtzeedice.app.ui

import android.view.Window
import android.view.WindowInsets as AndroidWindowInsets
import android.view.WindowInsetsController
import androidx.activity.compose.BackHandler
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.yahtzeedice.app.R
import kotlinx.coroutines.CoroutineScope

fun Window.applyHideStatusBar(enabled: Boolean) {
  val controller = insetsController ?: return
  if (enabled) {
    controller.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    controller.hide(AndroidWindowInsets.Type.statusBars())
    controller.show(AndroidWindowInsets.Type.navigationBars())
  } else {
    controller.systemBarsBehavior = WindowInsetsController.BEHAVIOR_DEFAULT
    controller.show(AndroidWindowInsets.Type.systemBars())
  }
}

fun horizontalParallaxTransition(
  entering: Boolean,
  durationMs: Int = 280,
): ContentTransform {
  val enter =
    slideInHorizontally(animationSpec = tween(durationMs)) { fullWidth ->
      if (entering) fullWidth else -fullWidth / 3
    } + fadeIn(animationSpec = tween(durationMs))
  val exit =
    slideOutHorizontally(animationSpec = tween(durationMs)) { fullWidth ->
      if (entering) -fullWidth / 3 else fullWidth
    } + fadeOut(animationSpec = tween(durationMs))
  return enter togetherWith exit
}

/**
 * Shared edge-to-edge overlay scaffold for full-screen secondary routes (`SettingsScreen`,
 * `ScoringHelpScreen`) that transition out of immersive [GameScreen] without double inset padding.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun OverlayScreenScaffold(
  title: String,
  onNavigateBack: () -> Unit,
  content: @Composable (PaddingValues) -> Unit,
) {
  BackHandler(onBack = onNavigateBack)

  Scaffold(
    modifier = Modifier.fillMaxSize().safeDrawingPadding(),
    contentWindowInsets = WindowInsets(0),
    topBar = {
      TopAppBar(
        windowInsets = WindowInsets(0),
        title = { Text(text = title) },
        navigationIcon = {
          IconButton(onClick = onNavigateBack) {
            Icon(
              imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
              contentDescription = stringResource(R.string.navigate_back),
            )
          }
        },
      )
    },
    content = content,
  )
}

/**
 * Runs [block] only when [sequence] strictly advances past the last observed value, skipping
 * initial composition, overlay returns, configuration changes, and sequence resets (`<= lastSeen`).
 */
@Composable
internal fun LaunchedSequenceEffect(
  sequence: Int,
  block: suspend CoroutineScope.() -> Unit,
) {
  var lastSeenSequence by remember { mutableIntStateOf(sequence) }
  val latestBlock by rememberUpdatedState(block)
  LaunchedEffect(sequence) {
    if (sequence <= lastSeenSequence) {
      lastSeenSequence = sequence
      return@LaunchedEffect
    }
    lastSeenSequence = sequence
    latestBlock()
  }
}
