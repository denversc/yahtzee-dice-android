package com.yahtzeedice.app.ui.dice

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import com.yahtzeedice.app.engine.YahtzeeGameState
import com.yahtzeedice.app.engine.YahtzeeRules
import com.yahtzeedice.app.ui.theme.LocalIsDarkTheme

/** Shared geometry constants kept in sync across [DiceTrayCard], `RollButton`, and spacer. */
internal object DiceTrayLayoutDefaults {
  val ScreenHorizontalPadding = 12.dp
  val TrayBottomGap = 8.dp
  val RollButtonBottomPadding = 12.dp
  val TrayHorizontalPadding = 12.dp
  val TrayTopPadding = 12.dp
  val TrayBottomPadding = 14.dp
  val HeaderDiceGap = 14.dp
  val DiceSpacing = 12.dp
  val TrayCornerRadius = 20.dp
  val RollButtonCornerRadius = 14.dp
  val RollButtonMinHeight = 52.dp
  val RollButtonVerticalPadding = 12.dp
}

@Composable
internal fun DiceTrayCard(
  game: YahtzeeGameState,
  rollAnimationEnabled: Boolean,
  onRollAnimationSettled: (Int) -> Unit,
  onToggleHold: (Int) -> Unit,
  modifier: Modifier = Modifier,
  canToggleHold: Boolean = game.canHold && !game.isCurrentPlayerBot,
  accentColor: Color = MaterialTheme.colorScheme.primary,
  onAccentColor: Color = MaterialTheme.colorScheme.onPrimary,
) {
  val isDark = LocalIsDarkTheme.current
  val onSurfaceColor = MaterialTheme.colorScheme.onSurface

  // Keep the compiled AGSL shader alive across turns (outside `if (game.hasVisibleDice)`).
  val shaderHandle = rememberDiceTrayShader()
  val slotGeometry = remember { DiceTraySlotGeometry() }
  val animState = remember { RollAnimationState(game.rollSequence, game.dice) }
  val transitionPlan =
    remember(game.rollSequence, game.rollCount, game.dice, rollAnimationEnabled) {
      animState.planTransition(
        rollSequence = game.rollSequence,
        rollCount = game.rollCount,
        dice = game.dice,
        held = game.held,
        rollAnimationEnabled = rollAnimationEnabled,
      )
    }

  var frameTick by remember { mutableIntStateOf(0) }
  val latestHeld by rememberUpdatedState(game.held)
  val latestDice by rememberUpdatedState(game.dice)
  val latestOnRollAnimationSettled by rememberUpdatedState(onRollAnimationSettled)

  // Commit t=0f or snapped poses synchronously before first draw so Roll 1 never flashes flat 1s.
  SideEffect {
    if (animState.applyPlan(transitionPlan)) {
      frameTick++
    }
  }

  // Keep State<Float> handles without reading `.value` here so hold springs only redraw Layer 1.
  val heldProgress: List<State<Float>> =
    List(YahtzeeRules.DICE_COUNT) { idx ->
      animateFloatAsState(
        targetValue = if (game.hasVisibleDice && game.held.getOrElse(idx) { false }) 1f else 0f,
        animationSpec = spring(),
        label = "held_progress_$idx",
      )
    }

  LaunchedEffect(transitionPlan) {
    if (animState.applyPlan(transitionPlan)) {
      frameTick++
    }
    val settledSequence = transitionPlan.rollSequence
    if (!transitionPlan.shouldAnimate) {
      latestOnRollAnimationSettled(settledSequence)
      return@LaunchedEffect
    }

    val startNanos = withFrameNanos { it }
    while (true) {
      val elapsedSec = withFrameNanos { now -> ((now - startNanos) / 1_000_000_000.0).toFloat() }
      val anyStillAnimating = animState.stepFrame(elapsedSec, latestDice, latestHeld)
      frameTick++
      if (!anyStillAnimating) break
    }

    latestOnRollAnimationSettled(settledSequence)
  }

  // Snap any die immediately flat when toggled to HELD mid-roll.
  LaunchedEffect(game.held) {
    if (animState.snapHeldFlat(latestDice, game.held)) {
      frameTick++
    }
  }

  Box(
    modifier = modifier.fillMaxWidth().onGloballyPositioned(slotGeometry::onTrayPositioned),
  ) {
    // Layer 1: Recessed DynamicSurface tray + dashed slot outlines + accent-colored held rings.
    DiceTrayBackgroundCanvas(
      isDark = isDark,
      isRolled = game.hasVisibleDice,
      accentColor = accentColor,
      heldProgress = heldProgress,
      slotGeometry = slotGeometry,
      modifier = Modifier.matchParentSize(),
    )

    // Layer 2: Single tray-wide AGSL ray-marched rounded 3D dice shader (PerDie centered camera).
    if (game.hasVisibleDice) {
      DiceTrayShaderCanvas(
        isDark = isDark,
        onSurfaceColor = onSurfaceColor,
        shaderHandle = shaderHandle,
        animState = animState,
        slotGeometry = slotGeometry,
        frameTickProvider = { frameTick },
        modifier = Modifier.matchParentSize(),
      )
    }

    // Layer 3: Header label, sound-gated hold touch targets, and bottom-straddling HELD pills.
    DiceTraySlotsOverlay(
      game = game,
      canToggleHold = canToggleHold,
      accentColor = accentColor,
      onAccentColor = onAccentColor,
      onToggleHold = onToggleHold,
      onSlotPositioned = slotGeometry::onSlotPositioned,
    )
  }
}

@Composable
private fun DiceTrayShaderCanvas(
  isDark: Boolean,
  onSurfaceColor: Color,
  shaderHandle: DiceTrayShaderHandle,
  animState: RollAnimationState,
  slotGeometry: DiceTraySlotGeometry,
  frameTickProvider: () -> Int,
  modifier: Modifier = Modifier,
) {
  Canvas(modifier = modifier) {
    // State reads guarantee Compose redraws the mutated RuntimeShader on every animation frame.
    frameTickProvider().let {}
    val slotSize = slotGeometry.slotSizePx
    if (slotSize <= 0f) return@Canvas

    // Settled dice fill the full slot (1.0x) to cover dashed outlines completely; held dice
    // stay at the exact same 1.0x size inside their OuterRing.
    val controller = shaderHandle.controller
    controller.setDieHalfPx(slotSize * 0.50f)
    controller.setCameraZ(9.0f)
    controller.applyTheme(isDark = isDark, onSurface = onSurfaceColor)

    val centers = slotGeometry.slotCenters
    for (i in 0 until YahtzeeRules.DICE_COUNT) {
      val center = centers[i]
      controller.updateDie(
        index = i,
        slotX = center.x,
        slotY = center.y,
        pose = animState.poseAt(i),
      )
    }

    drawRect(brush = shaderHandle.brush)
  }
}
