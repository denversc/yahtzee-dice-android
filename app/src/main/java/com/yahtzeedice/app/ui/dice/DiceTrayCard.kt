package com.yahtzeedice.app.ui.dice

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yahtzeedice.app.engine.YahtzeeGameState
import com.yahtzeedice.app.engine.YahtzeeRules
import com.yahtzeedice.app.ui.diceTrayHeaderText
import com.yahtzeedice.app.ui.dieContentDescription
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

private class RollAnimationState(initialSeq: Int, initialDice: List<Int>) {
  var lastAnimatedSeq: Int = initialSeq
  var pendingRollSeq: Int = -1
  val trajectories: Array<DieRollTrajectory?> = arrayOfNulls(YahtzeeRules.DICE_COUNT)
  val poses: Array<DiePose> =
    Array(YahtzeeRules.DICE_COUNT) { idx ->
      DiePose(rotation = Quat.targetForFace(initialDice.getOrElse(idx) { 1 }))
    }

  fun snapAllFlat(dice: List<Int>) {
    for (i in 0 until YahtzeeRules.DICE_COUNT) {
      trajectories[i] = null
      poses[i] = DiePose(rotation = Quat.targetForFace(dice.getOrElse(i) { 1 }))
    }
  }

  fun finishRoll(dice: List<Int>) {
    pendingRollSeq = -1
    snapAllFlat(dice)
  }

  /**
   * Immediately snaps any currently held die flat and clears its in-flight trajectory so unholding
   * it mid-roll keeps it flat instead of teleporting back into mid-air.
   */
  fun snapHeldFlat(dice: List<Int>, held: List<Boolean>): Boolean {
    var anySnapped = false
    for (i in 0 until YahtzeeRules.DICE_COUNT) {
      if (held.getOrElse(i) { false }) {
        if (trajectories[i] != null) {
          trajectories[i] = null
          anySnapped = true
        }
        poses[i] = DiePose(rotation = Quat.targetForFace(dice.getOrElse(i) { 1 }))
      }
    }
    return anySnapped
  }

  /**
   * Prepares per-die poses synchronously before the first drawn frame so Roll 1 never flashes five
   * flat `1`s while waiting for [withFrameNanos]. Returns `true` when an animation loop should run.
   */
  fun prepareForState(
    rollSequence: Int,
    rollCount: Int,
    dice: List<Int>,
    held: List<Boolean>,
    rollAnimationEnabled: Boolean,
  ): Boolean {
    if (rollCount <= 0 || !rollAnimationEnabled) {
      lastAnimatedSeq = rollSequence
      finishRoll(dice)
      return false
    }

    if (rollSequence == lastAnimatedSeq) {
      if (pendingRollSeq != rollSequence) {
        snapAllFlat(dice)
        return false
      }
      return true
    }

    lastAnimatedSeq = rollSequence
    val plan =
      DieRollTrajectory.createTrayPlan(
        diceValues = dice,
        held = held,
        rollSequence = rollSequence,
      )
    var hasActiveTrajectory = false
    for (i in 0 until YahtzeeRules.DICE_COUNT) {
      val traj = plan.getOrNull(i)
      trajectories[i] = traj
      if (traj != null) {
        hasActiveTrajectory = true
        poses[i] = traj.evaluate(0f)
      } else {
        poses[i] = DiePose(rotation = Quat.targetForFace(dice.getOrElse(i) { 1 }))
      }
    }
    pendingRollSeq = if (hasActiveTrajectory) rollSequence else -1
    return hasActiveTrajectory
  }
}

@Composable
internal fun DiceTrayCard(
  game: YahtzeeGameState,
  rollAnimationEnabled: Boolean,
  onRollAnimationSettled: (Int) -> Unit,
  onToggleHold: (Int) -> Unit,
  modifier: Modifier = Modifier,
) {
  val isDark = LocalIsDarkTheme.current
  val onSurfaceColor = MaterialTheme.colorScheme.onSurface

  // Keep the compiled AGSL shader alive across turns (outside `if (game.rollCount > 0)`).
  val shaderController = remember { DiceTrayShaderController() }
  val shaderBrush = remember(shaderController) { ShaderBrush(shaderController.shader) }

  var trayRootOffset by remember { mutableStateOf(Offset.Zero) }
  val slotCentersInRoot = remember {
    mutableStateListOf(Offset.Zero, Offset.Zero, Offset.Zero, Offset.Zero, Offset.Zero)
  }
  var slotSizePx by remember { mutableFloatStateOf(0f) }

  val animState = remember { RollAnimationState(game.rollSequence, game.dice) }
  val hasPendingAnimation =
    remember(game.rollSequence, game.rollCount, game.dice, rollAnimationEnabled) {
      animState.prepareForState(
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

  // Keep State<Float> handles without reading `.value` here so hold springs only redraw Layer 1.
  val heldProgress: List<State<Float>> =
    List(YahtzeeRules.DICE_COUNT) { idx ->
      animateFloatAsState(
        targetValue = if (game.hasVisibleDice && game.held.getOrElse(idx) { false }) 1f else 0f,
        animationSpec = spring(),
        label = "held_progress_$idx",
      )
    }

  LaunchedEffect(game.rollSequence, game.rollCount, game.dice, rollAnimationEnabled) {
    val settledSequence = game.rollSequence
    if (!hasPendingAnimation) {
      animState.finishRoll(latestDice)
      frameTick++
      latestOnRollAnimationSettled(settledSequence)
      return@LaunchedEffect
    }

    frameTick++
    val startNanos = withFrameNanos { it }
    while (true) {
      val elapsedSec = withFrameNanos { now -> ((now - startNanos) / 1_000_000_000.0).toFloat() }
      var anyStillAnimating = false
      for (i in 0 until YahtzeeRules.DICE_COUNT) {
        if (latestHeld.getOrElse(i) { false }) {
          animState.trajectories[i] = null
        }
        val traj = animState.trajectories[i]
        if (traj != null && elapsedSec < traj.finishTimeSec) {
          animState.poses[i] = traj.evaluate(elapsedSec)
          anyStillAnimating = true
        } else {
          animState.trajectories[i] = null
          animState.poses[i] = DiePose(rotation = Quat.targetForFace(latestDice.getOrElse(i) { 1 }))
        }
      }
      frameTick++
      if (!anyStillAnimating) break
    }

    animState.finishRoll(latestDice)
    frameTick++
    latestOnRollAnimationSettled(settledSequence)
  }

  // Snap any die immediately flat when toggled to HELD mid-roll.
  LaunchedEffect(game.held) {
    if (animState.snapHeldFlat(latestDice, game.held)) {
      frameTick++
    }
  }

  Box(
    modifier =
      modifier.fillMaxWidth().onGloballyPositioned { coords ->
        val pos = coords.positionInRoot()
        if (trayRootOffset != pos) {
          trayRootOffset = pos
        }
      },
  ) {
    // Layer 1: Recessed DynamicSurface tray + dashed slot outlines + Primary held rings.
    DiceTrayBackgroundCanvas(
      isDark = isDark,
      isRolled = game.hasVisibleDice,
      heldProgress = heldProgress,
      slotCentersInRoot = slotCentersInRoot,
      slotSizePxProvider = { slotSizePx },
      trayRootOffsetProvider = { trayRootOffset },
      modifier = Modifier.matchParentSize(),
    )

    // Layer 2: Single tray-wide AGSL ray-marched rounded 3D dice shader (PerDie centered camera).
    if (game.hasVisibleDice) {
      DiceTrayShaderCanvas(
        isDark = isDark,
        onSurfaceColor = onSurfaceColor,
        shaderController = shaderController,
        shaderBrush = shaderBrush,
        diePoses = animState.poses,
        slotCentersInRoot = slotCentersInRoot,
        frameTickProvider = { frameTick },
        slotSizePxProvider = { slotSizePx },
        trayRootOffsetProvider = { trayRootOffset },
        modifier = Modifier.matchParentSize(),
      )
    }

    // Layer 3: Header label, sound-gated hold touch targets, and bottom-straddling HELD pills.
    DiceTraySlotsOverlay(
      game = game,
      onToggleHold = onToggleHold,
      onSlotPositioned = { index, widthPx, centerInRoot ->
        if (slotSizePx != widthPx) {
          slotSizePx = widthPx
        }
        if (slotCentersInRoot[index] != centerInRoot) {
          slotCentersInRoot[index] = centerInRoot
        }
      },
    )
  }
}

@Composable
private fun DiceTrayBackgroundCanvas(
  isDark: Boolean,
  isRolled: Boolean,
  heldProgress: List<State<Float>>,
  slotCentersInRoot: List<Offset>,
  slotSizePxProvider: () -> Float,
  trayRootOffsetProvider: () -> Offset,
  modifier: Modifier = Modifier,
) {
  val trayTopColor = MaterialTheme.colorScheme.surfaceContainerHighest
  val trayBottomColor = MaterialTheme.colorScheme.surfaceContainerHigh
  val trayBorderColor = MaterialTheme.colorScheme.outlineVariant
  val dashedOutlineColor =
    MaterialTheme.colorScheme.outline.copy(alpha = if (isDark) 0.62f else 0.55f)
  val heldRingColor = MaterialTheme.colorScheme.primary

  Spacer(
    modifier =
      modifier.drawWithCache {
        val cornerPx = DiceTrayLayoutDefaults.TrayCornerRadius.toPx()
        val corner = CornerRadius(cornerPx, cornerPx)
        val trayPath =
          Path().apply { addRoundRect(RoundRect(0f, 0f, size.width, size.height, corner)) }
        val trayGradient =
          Brush.verticalGradient(
            colors = listOf(trayTopColor, trayBottomColor),
            startY = 0f,
            endY = size.height,
          )
        val shadowHeightPx = 10.dp.toPx()
        val topShadowBrush =
          Brush.verticalGradient(
            colors =
              listOf(
                Color.Black.copy(alpha = if (isDark) 0.12f else 0.03f),
                Color.Transparent,
              ),
            startY = 0f,
            endY = shadowHeightPx,
          )
        val catchlightColor = Color.White.copy(alpha = if (isDark) 0.06f else 0.45f)
        val catchlightY = size.height - 1.dp.toPx()
        val catchlightStrokePx = 1.dp.toPx()
        val dashInsetPx = 1.5.dp.toPx()
        val dashStroke =
          Stroke(
            width = 1.25.dp.toPx(),
            pathEffect =
              PathEffect.dashPathEffect(
                floatArrayOf(3.5.dp.toPx(), 2.75.dp.toPx()),
                0f,
              ),
          )
        val ringOutsetPx = 3.dp.toPx()
        val ringStroke = Stroke(width = 2.5.dp.toPx())
        val borderStroke = Stroke(width = 1.dp.toPx())

        onDrawBehind {
          val slotSize = slotSizePxProvider()
          val rootOffset = trayRootOffsetProvider()

          // DynamicSurface tonal gradient (recessed slightly toward top).
          drawRoundRect(
            brush = trayGradient,
            size = size,
            cornerRadius = corner,
          )

          clipPath(trayPath) {
            // Gentle top inner shadow (kept subtle so it doesn't muddy the Roll header).
            drawRect(
              brush = topShadowBrush,
              size = Size(size.width, shadowHeightPx),
            )

            // Subtle 1.dp bottom-edge catchlight matching the overhead light direction.
            drawLine(
              color = catchlightColor,
              start = Offset(cornerPx * 0.7f, catchlightY),
              end = Offset(size.width - cornerPx * 0.7f, catchlightY),
              strokeWidth = catchlightStrokePx,
            )

            // Dashed outlines slightly inset behind resting dice so settled dice completely cover
            // them, while unrolled or airborne dice reveal the subtle empty slot underneath.
            if (slotSize > 0f) {
              val dashSizePx = (slotSize - dashInsetPx * 2f).coerceAtLeast(1f)
              val slotCorner = CornerRadius(dashSizePx * 0.095f)
              val outlineSize = Size(dashSizePx, dashSizePx)
              for (i in 0 until YahtzeeRules.DICE_COUNT) {
                val hp = heldProgress[i].value
                val center = slotCentersInRoot[i]
                val cx = center.x - rootOffset.x
                val cy = center.y - rootOffset.y
                if (hp < 0.99f) {
                  drawRoundRect(
                    color = dashedOutlineColor.copy(alpha = dashedOutlineColor.alpha * (1f - hp)),
                    topLeft = Offset(cx - dashSizePx * 0.5f, cy - dashSizePx * 0.5f),
                    size = outlineSize,
                    cornerRadius = slotCorner,
                    style = dashStroke,
                  )
                }
              }
            }

            // OuterRing: solid Primary outline positioned slightly outside the full 1.0x held die.
            if (isRolled && slotSize > 0f) {
              val ringSize = slotSize + ringOutsetPx * 2f
              val ringCorner = CornerRadius(slotSize * 0.095f + ringOutsetPx)
              val ringSizeObj = Size(ringSize, ringSize)
              for (i in 0 until YahtzeeRules.DICE_COUNT) {
                val hp = heldProgress[i].value
                if (hp > 0.01f) {
                  val center = slotCentersInRoot[i]
                  val cx = center.x - rootOffset.x
                  val cy = center.y - rootOffset.y
                  drawRoundRect(
                    color = heldRingColor.copy(alpha = hp),
                    topLeft = Offset(cx - ringSize * 0.5f, cy - ringSize * 0.5f),
                    size = ringSizeObj,
                    cornerRadius = ringCorner,
                    style = ringStroke,
                  )
                }
              }
            }
          }

          // Hairline outer tray border.
          drawRoundRect(
            color = trayBorderColor,
            size = size,
            cornerRadius = corner,
            style = borderStroke,
          )
        }
      },
  )
}

@Composable
private fun DiceTrayShaderCanvas(
  isDark: Boolean,
  onSurfaceColor: Color,
  shaderController: DiceTrayShaderController,
  shaderBrush: ShaderBrush,
  diePoses: Array<DiePose>,
  slotCentersInRoot: List<Offset>,
  frameTickProvider: () -> Int,
  slotSizePxProvider: () -> Float,
  trayRootOffsetProvider: () -> Offset,
  modifier: Modifier = Modifier,
) {
  Canvas(modifier = modifier) {
    // State reads guarantee Compose redraws the mutated RuntimeShader on every animation frame.
    val tick = frameTickProvider()
    val slotSize = slotSizePxProvider()
    val rootOffset = trayRootOffsetProvider()
    if (tick < 0 || slotSize <= 0f) return@Canvas

    // Settled dice fill the full slot (1.0x) to cover dashed outlines completely; held dice
    // stay at the exact same 1.0x size inside their OuterRing.
    shaderController.setDieHalfPx(slotSize * 0.50f)
    shaderController.setCameraZ(9.0f)
    shaderController.applyTheme(
      isDark = isDark,
      onSurfaceRed = onSurfaceColor.red,
      onSurfaceGreen = onSurfaceColor.green,
      onSurfaceBlue = onSurfaceColor.blue,
    )

    for (i in 0 until YahtzeeRules.DICE_COUNT) {
      val center = slotCentersInRoot[i]
      shaderController.updateDie(
        index = i,
        slotX = center.x - rootOffset.x,
        slotY = center.y - rootOffset.y,
        pose = diePoses[i],
      )
    }

    drawRect(brush = shaderBrush)
  }
}

@Composable
private fun DiceTraySlotsOverlay(
  game: YahtzeeGameState,
  onToggleHold: (Int) -> Unit,
  onSlotPositioned: (Int, Float, Offset) -> Unit,
) {
  val rollDotActiveColor = MaterialTheme.colorScheme.primary
  val rollDotInactiveColor = MaterialTheme.colorScheme.outlineVariant
  val rollHeaderColor = MaterialTheme.colorScheme.onSurface
  val latestOnToggleHold by rememberUpdatedState(onToggleHold)

  Column(
    horizontalAlignment = Alignment.CenterHorizontally,
    modifier =
      Modifier.fillMaxWidth()
        .padding(
          start = DiceTrayLayoutDefaults.TrayHorizontalPadding,
          end = DiceTrayLayoutDefaults.TrayHorizontalPadding,
          top = DiceTrayLayoutDefaults.TrayTopPadding,
          bottom = DiceTrayLayoutDefaults.TrayBottomPadding,
        ),
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.Center,
      modifier = Modifier.fillMaxWidth(),
    ) {
      if (game.rollCount > 0) {
        repeat(YahtzeeRules.MAX_ROLLS_PER_TURN) { idx ->
          val used = idx < game.rollCount
          Box(
            modifier =
              Modifier.size(9.dp)
                .clip(CircleShape)
                .background(if (used) rollDotActiveColor else rollDotInactiveColor),
          )
          if (idx < YahtzeeRules.MAX_ROLLS_PER_TURN - 1) {
            Spacer(modifier = Modifier.width(5.dp))
          }
        }
        Spacer(modifier = Modifier.width(8.dp))
      } else if (game.isCurrentPlayerBot) {
        Icon(
          imageVector = Icons.Rounded.SmartToy,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.primary,
          modifier = Modifier.size(16.dp),
        )
        Spacer(modifier = Modifier.width(6.dp))
      }
      Text(
        text = diceTrayHeaderText(game),
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
        color = rollHeaderColor,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }

    Spacer(modifier = Modifier.height(DiceTrayLayoutDefaults.HeaderDiceGap))

    Row(
      horizontalArrangement = Arrangement.spacedBy(DiceTrayLayoutDefaults.DiceSpacing),
      modifier = Modifier.fillMaxWidth(),
    ) {
      val hasVisibleDice = game.hasVisibleDice
      val canHumanHold = game.canHold && !game.isCurrentPlayerBot
      game.dice.forEachIndexed { index, value ->
        val isHeld = game.held[index]
        val description =
          dieContentDescription(
            index = index,
            face = value,
            isHeld = isHeld,
            isRolled = hasVisibleDice,
          )

        // Use pointerInput instead of clickable so holding/unholding skips system click sounds.
        Box(
          modifier =
            Modifier.weight(1f)
              .aspectRatio(1f)
              .semantics {
                contentDescription = description
                role = Role.Checkbox
                toggleableState = ToggleableState(isHeld)
                if (!canHumanHold) {
                  disabled()
                } else {
                  onClick {
                    latestOnToggleHold(index)
                    true
                  }
                }
              }
              .pointerInput(canHumanHold, index) {
                if (canHumanHold) {
                  detectTapGestures { latestOnToggleHold(index) }
                }
              }
              .onGloballyPositioned { coords ->
                val pos = coords.positionInRoot()
                onSlotPositioned(
                  index,
                  coords.size.width.toFloat(),
                  Offset(
                    pos.x + coords.size.width * 0.5f,
                    pos.y + coords.size.height * 0.5f,
                  ),
                )
              },
        ) {
          if (hasVisibleDice && isHeld) {
            HeldBadge(modifier = Modifier.align(Alignment.BottomCenter).offset(y = 10.dp))
          }
        }
      }
    }
  }
}
