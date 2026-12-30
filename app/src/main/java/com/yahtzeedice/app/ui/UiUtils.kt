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
