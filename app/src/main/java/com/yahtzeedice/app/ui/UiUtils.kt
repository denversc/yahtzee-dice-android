package com.yahtzeedice.app.ui

import android.view.Window
import android.view.WindowInsets
import android.view.WindowInsetsController
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope

fun Window.applyHideStatusBar(enabled: Boolean) {
  val controller = insetsController ?: return
  if (enabled) {
    controller.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    controller.hide(WindowInsets.Type.statusBars())
    controller.show(WindowInsets.Type.navigationBars())
  } else {
    controller.systemBarsBehavior = WindowInsetsController.BEHAVIOR_DEFAULT
    controller.show(WindowInsets.Type.systemBars())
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
