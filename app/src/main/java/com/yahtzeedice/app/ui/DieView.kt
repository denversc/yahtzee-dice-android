package com.yahtzeedice.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yahtzeedice.app.ui.theme.DiePipAceRed
import com.yahtzeedice.app.ui.theme.DiePipDark
import com.yahtzeedice.app.ui.theme.DiePipInnerShadow
import com.yahtzeedice.app.ui.theme.DiePipRimHighlight
import com.yahtzeedice.app.ui.theme.FeltTrayOnText
import com.yahtzeedice.app.ui.theme.HeldAccentGold
import com.yahtzeedice.app.ui.theme.HeldAccentOnGold
import com.yahtzeedice.app.ui.theme.IvoryDieBorder
import com.yahtzeedice.app.ui.theme.IvoryDieEdge
import com.yahtzeedice.app.ui.theme.IvoryDieEdgeDeep
import com.yahtzeedice.app.ui.theme.IvoryDieFaceLight
import com.yahtzeedice.app.ui.theme.IvoryDieFaceMid
import com.yahtzeedice.app.ui.theme.IvoryDieHighlight
import kotlin.random.Random
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Renders a single ivory 6-sided die with a 2.5D beveled edge, recessed pips, dynamic contact
 * shadow, fixed slot layout, held state indicator, and a staggered 3D-perspective tumble animation
 * triggered when [rollSequence] advances for unheld dice.
 */
@Composable
fun DieView(
  value: Int,
  isRolled: Boolean,
  isHeld: Boolean,
  canToggleHold: Boolean,
  rollSequence: Int,
  index: Int,
  onToggleHold: () -> Unit,
  modifier: Modifier = Modifier,
  onSettled: () -> Unit = {},
) {
  val density = LocalDensity.current
  var displayValue by remember { mutableIntStateOf(value) }
  var lastAnimatedSequence by remember { mutableIntStateOf(rollSequence) }
  val rotX = remember { Animatable(0f) }
  val rotY = remember { Animatable(0f) }
  val rotZ = remember { Animatable(0f) }
  val hopDp = remember { Animatable(0f) }
  val jitterXDp = remember { Animatable(0f) }

  LaunchedEffect(rollSequence, value, isRolled, isHeld) {
    if (!isRolled) {
      displayValue = value
      lastAnimatedSequence = rollSequence
      rotX.snapTo(0f)
      rotY.snapTo(0f)
      rotZ.snapTo(0f)
      hopDp.snapTo(0f)
      jitterXDp.snapTo(0f)
      return@LaunchedEffect
    }
    if (rollSequence != lastAnimatedSequence && !isHeld) {
      lastAnimatedSequence = rollSequence
      val rng = Random(rollSequence * 31 + index * 97 + value * 13)
      val startDelayMs = index * 28L + rng.nextLong(0L, 26L)
      val spinDirX = if (rng.nextBoolean()) 1f else -1f
      val spinDirY = if (rng.nextBoolean()) 1f else -1f
      val tiltDirZ = if (index % 2 == 0) 1f else -1f
      val maxHopDp = 18f + rng.nextFloat() * 8f
      val jitterPeakDp = (3.5f + rng.nextFloat() * 3.5f) * (if (rng.nextBoolean()) 1f else -1f)
      val flipCount = 3
      val startOnX = (index + rollSequence) % 2 == 0

      if (startDelayMs > 0L) {
        delay(startDelayMs)
      }

      coroutineScope {
        val hopJob = launch {
          // Interrupt-safe: animate from current hop value rather than snapping back to 0.
          hopDp.animateTo(
            targetValue = -maxHopDp,
            animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
          )
          hopDp.animateTo(
            targetValue = 0f,
            animationSpec =
              spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessMediumLow,
              ),
          )
        }

        val jitterJob = launch {
          jitterXDp.animateTo(
            targetValue = jitterPeakDp,
            animationSpec = tween(durationMillis = 140, easing = FastOutSlowInEasing),
          )
          jitterXDp.animateTo(
            targetValue = 0f,
            animationSpec =
              spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessMedium,
              ),
          )
        }

        val tiltZJob = launch {
          rotZ.animateTo(
            targetValue = (11f + rng.nextFloat() * 7f) * tiltDirZ,
            animationSpec = tween(durationMillis = 120, easing = FastOutSlowInEasing),
          )
          rotZ.animateTo(
            targetValue = (-7f - rng.nextFloat() * 5f) * tiltDirZ,
            animationSpec = tween(durationMillis = 135, easing = FastOutSlowInEasing),
          )
          rotZ.animateTo(
            targetValue = 0f,
            animationSpec =
              spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessMedium,
              ),
          )
        }

        val flipJob = launch {
          // Ease quickly back toward neutral if interrupted mid-tumble.
          if (rotX.value != 0f || rotY.value != 0f) {
            coroutineScope {
              launch { rotX.animateTo(0f, tween(durationMillis = 45)) }
              launch { rotY.animateTo(0f, tween(durationMillis = 45)) }
            }
          }

          val halfDurationsMs = intArrayOf(68, 86, 108)
          repeat(flipCount) { beat ->
            val useX = (beat % 2 == 0) == startOnX
            val axis = if (useX) rotX else rotY
            val dir = if (useX) spinDirX else spinDirY
            val halfMs = halfDurationsMs[beat]
            val isFinalBeat = beat == flipCount - 1

            axis.animateTo(
              targetValue = 90f * dir,
              animationSpec = tween(durationMillis = halfMs, easing = FastOutLinearInEasing),
            )
            displayValue = if (isFinalBeat) value else nextFaceExcept(displayValue, rng)
            axis.snapTo(-90f * dir)
            if (isFinalBeat) {
              axis.animateTo(
                targetValue = 0f,
                animationSpec =
                  spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessMedium,
                  ),
              )
            } else {
              axis.animateTo(
                targetValue = 0f,
                animationSpec = tween(durationMillis = halfMs, easing = LinearOutSlowInEasing),
              )
            }
          }
        }

        hopJob.join()
        jitterJob.join()
        tiltZJob.join()
        flipJob.join()
      }
      displayValue = value
      onSettled()
    } else {
      displayValue = value
      lastAnimatedSequence = rollSequence
      // Ensure any interrupted transform settles cleanly to rest.
      coroutineScope {
        launch { rotX.animateTo(0f, spring(stiffness = Spring.StiffnessMedium)) }
        launch { rotY.animateTo(0f, spring(stiffness = Spring.StiffnessMedium)) }
        launch { rotZ.animateTo(0f, spring(stiffness = Spring.StiffnessMedium)) }
        launch { hopDp.animateTo(0f, spring(stiffness = Spring.StiffnessMedium)) }
        launch { jitterXDp.animateTo(0f, spring(stiffness = Spring.StiffnessMedium)) }
      }
    }
  }

  val scale by
    animateFloatAsState(
      targetValue = if (isHeld) 0.94f else 1f,
      animationSpec = spring(stiffness = Spring.StiffnessMedium),
      label = "die_scale",
    )
  val heldShiftDp by
    animateDpAsState(
      targetValue = if (isHeld) 3.dp else 0.dp,
      animationSpec = spring(stiffness = Spring.StiffnessMedium),
      label = "die_held_shift",
    )

  val heldBorderColor = HeldAccentGold
  val liftFraction = (-hopDp.value / 24f).coerceIn(0f, 1f)

  val description =
    if (!isRolled) {
      "Die ${index + 1}, not rolled yet"
    } else if (isHeld) {
      "Die ${index + 1}, showing $value, held"
    } else {
      "Die ${index + 1}, showing $value"
    }

  Column(
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Top,
    modifier =
      modifier
        .semantics { contentDescription = description }
        .clickable(
          enabled = canToggleHold,
          role = Role.Checkbox,
          interactionSource = remember { MutableInteractionSource() },
          indication = null,
          onClick = onToggleHold,
        ),
  ) {
    Box(
      contentAlignment = Alignment.Center,
      modifier = Modifier.fillMaxWidth().aspectRatio(1f),
    ) {
      if (isRolled) {
        DieContactShadow(
          liftFraction = liftFraction,
          isHeld = isHeld,
          horizontalOffsetPx = with(density) { jitterXDp.value.dp.toPx() },
          modifier = Modifier.fillMaxSize().offset { IntOffset(0, heldShiftDp.roundToPx()) },
        )
      }
      Box(
        contentAlignment = Alignment.Center,
        modifier =
          Modifier.fillMaxSize().graphicsLayer {
            cameraDistance = 12f * density.density
            scaleX = scale
            scaleY = scale
            rotationX = rotX.value
            rotationY = rotY.value
            rotationZ = rotZ.value
            translationX = jitterXDp.value.dp.toPx()
            translationY = (hopDp.value.dp + heldShiftDp).toPx()
          },
      ) {
        if (isRolled) {
          DieFace25D(
            face = displayValue,
            isHeld = isHeld,
            heldRingColor = heldBorderColor,
            modifier = Modifier.fillMaxSize(),
          )
        } else {
          UnrolledDieSlot(modifier = Modifier.fillMaxSize())
        }
      }
    }
    Spacer(modifier = Modifier.height(4.dp))
    Box(modifier = Modifier.height(16.dp), contentAlignment = Alignment.Center) {
      if (isHeld) {
        Surface(
          shape = RoundedCornerShape(99.dp),
          color = HeldAccentGold,
        ) {
          Text(
            text = "HELD",
            color = HeldAccentOnGold,
            fontSize = 9.sp,
            lineHeight = 11.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.6.sp,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
          )
        }
      }
    }
  }
}

@Composable
fun StaticDiePreview(face: Int, modifier: Modifier = Modifier) {
  Box(modifier = modifier.aspectRatio(1f)) {
    DieFace25D(
      face = face,
      isHeld = false,
      heldRingColor = Color.Transparent,
      modifier = Modifier.fillMaxSize(),
    )
  }
}

private fun nextFaceExcept(current: Int, rng: Random): Int {
  val candidate = rng.nextInt(1, 6)
  return if (candidate >= current) candidate + 1 else candidate
}

@Composable
private fun DieContactShadow(
  liftFraction: Float,
  isHeld: Boolean,
  horizontalOffsetPx: Float,
  modifier: Modifier = Modifier,
) {
  Canvas(modifier = modifier) {
    val w = size.width
    val h = size.height
    val baseAlpha = if (isHeld) 0.24f else 0.42f
    val alpha = baseAlpha * (1f - liftFraction * 0.68f)
    val scaleFactor = if (isHeld) 0.90f else (1f - liftFraction * 0.30f)
    val shadowCenterX = w * 0.5f + horizontalOffsetPx * 0.6f
    val shadowCenterY = h * (if (isHeld) 0.94f else 0.97f + liftFraction * 0.04f)
    val radiusX = w * 0.48f * scaleFactor
    val radiusY = h * 0.12f * scaleFactor

    scale(
      scaleX = 1f,
      scaleY = (radiusY / radiusX).coerceAtLeast(0.1f),
      pivot = Offset(shadowCenterX, shadowCenterY),
    ) {
      drawCircle(
        brush =
          Brush.radialGradient(
            colors = listOf(Color.Black.copy(alpha = alpha), Color.Transparent),
            center = Offset(shadowCenterX, shadowCenterY),
            radius = radiusX,
          ),
        radius = radiusX,
        center = Offset(shadowCenterX, shadowCenterY),
      )
    }
  }
}

@Composable
private fun UnrolledDieSlot(modifier: Modifier = Modifier) {
  Box(contentAlignment = Alignment.Center, modifier = modifier) {
    Canvas(modifier = Modifier.fillMaxSize()) {
      val inset = 1.5.dp.toPx()
      val corner = CornerRadius(size.minDimension * 0.22f)
      val slotSize = Size(size.width - inset * 2f, size.height - inset * 2f)
      drawRoundRect(
        color = Color.Black.copy(alpha = 0.16f),
        topLeft = Offset(inset, inset),
        size = slotSize,
        cornerRadius = corner,
      )
      drawRoundRect(
        color = FeltTrayOnText.copy(alpha = 0.28f),
        topLeft = Offset(inset, inset),
        size = slotSize,
        cornerRadius = corner,
        style =
          Stroke(
            width = 1.25.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f),
          ),
      )
    }
    Text(
      text = "?",
      style = MaterialTheme.typography.titleLarge,
      fontWeight = FontWeight.Medium,
      color = FeltTrayOnText.copy(alpha = 0.45f),
    )
  }
}

@Composable
private fun DieFace25D(
  face: Int,
  isHeld: Boolean,
  heldRingColor: Color,
  modifier: Modifier = Modifier,
) {
  Canvas(modifier = modifier) {
    val w = size.width
    val h = size.height
    val borderStroke = if (isHeld) 2.5.dp.toPx() else 1.dp.toPx()
    val inset = borderStroke / 2f
    val cornerRadiusPx = size.minDimension * 0.22f
    val corner = CornerRadius(cornerRadiusPx, cornerRadiusPx)
    val lipHeight = (h * (if (isHeld) 0.065f else 0.095f)).coerceAtLeast(2.dp.toPx())

    val outerTopLeft = Offset(inset, inset)
    val outerSize = Size((w - inset * 2f).coerceAtLeast(1f), (h - inset * 2f).coerceAtLeast(1f))
    val faceHeight = (outerSize.height - lipHeight).coerceAtLeast(1f)
    val faceSize = Size(outerSize.width, faceHeight)

    // 1. Lower 3D edge/lip showing physical thickness.
    drawRoundRect(
      brush =
        Brush.verticalGradient(
          colors = listOf(IvoryDieEdge, IvoryDieEdgeDeep),
          startY = outerTopLeft.y + faceHeight * 0.65f,
          endY = outerTopLeft.y + outerSize.height,
        ),
      topLeft = outerTopLeft,
      size = outerSize,
      cornerRadius = corner,
    )

    // 2. Top convex ivory face with directional lighting from top-left.
    drawRoundRect(
      brush =
        Brush.linearGradient(
          colors = listOf(IvoryDieFaceLight, IvoryDieFaceMid),
          start = outerTopLeft,
          end = Offset(outerTopLeft.x + faceSize.width, outerTopLeft.y + faceSize.height),
        ),
      topLeft = outerTopLeft,
      size = faceSize,
      cornerRadius = corner,
    )

    // 3. Soft radial specular sheen across the upper-left corner.
    drawRoundRect(
      brush =
        Brush.radialGradient(
          colors =
            listOf(
              IvoryDieHighlight.copy(alpha = if (isHeld) 0.28f else 0.52f),
              Color.Transparent,
            ),
          center =
            Offset(
              outerTopLeft.x + faceSize.width * 0.24f,
              outerTopLeft.y + faceSize.height * 0.2f,
            ),
          radius = size.minDimension * 0.68f,
        ),
      topLeft = outerTopLeft,
      size = faceSize,
      cornerRadius = corner,
    )

    // 4. Crisp inner highlight along the top bevel.
    val bevelInset = inset + 0.9.dp.toPx()
    val bevelCorner = CornerRadius((cornerRadiusPx - 0.9.dp.toPx()).coerceAtLeast(1f))
    drawRoundRect(
      brush =
        Brush.verticalGradient(
          colors = listOf(IvoryDieHighlight.copy(alpha = 0.85f), Color.Transparent),
          startY = bevelInset,
          endY = bevelInset + faceHeight * 0.45f,
        ),
      topLeft = Offset(bevelInset, bevelInset),
      size =
        Size(
          (w - bevelInset * 2f).coerceAtLeast(1f),
          (faceHeight - 0.9.dp.toPx()).coerceAtLeast(1f),
        ),
      cornerRadius = bevelCorner,
      style = Stroke(width = 1.dp.toPx()),
    )

    // 5. Recessed pips centered in the top face area.
    drawRecessedPips(
      face = face,
      faceRect = Rect(outerTopLeft, faceSize),
    )

    // 6. Outer edge definition or held lock ring.
    drawRoundRect(
      color = if (isHeld) heldRingColor else IvoryDieBorder,
      topLeft = outerTopLeft,
      size = outerSize,
      cornerRadius = corner,
      style = Stroke(width = borderStroke),
    )
  }
}

private fun DrawScope.drawRecessedPips(face: Int, faceRect: Rect) {
  val padX = faceRect.width * 0.14f
  val padY = faceRect.height * 0.14f
  val innerLeft = faceRect.left + padX
  val innerRight = faceRect.right - padX
  val innerTop = faceRect.top + padY
  val innerBottom = faceRect.bottom - padY

  val left = innerLeft + (innerRight - innerLeft) * 0.14f
  val center = (innerLeft + innerRight) * 0.5f
  val right = innerRight - (innerRight - innerLeft) * 0.14f
  val top = innerTop + (innerBottom - innerTop) * 0.14f
  val middle = (innerTop + innerBottom) * 0.5f
  val bottom = innerBottom - (innerBottom - innerTop) * 0.14f

  val baseRadius = minOf(faceRect.width, faceRect.height) * 0.105f
  val radius = if (face == 1) baseRadius * 1.18f else baseRadius
  val pipBaseColor = if (face == 1) DiePipAceRed else DiePipDark

  val positions =
    when (face) {
      1 -> listOf(Offset(center, middle))
      2 -> listOf(Offset(left, top), Offset(right, bottom))
      3 -> listOf(Offset(left, top), Offset(center, middle), Offset(right, bottom))
      4 ->
        listOf(
          Offset(left, top),
          Offset(right, top),
          Offset(left, bottom),
          Offset(right, bottom),
        )
      5 ->
        listOf(
          Offset(left, top),
          Offset(right, top),
          Offset(center, middle),
          Offset(left, bottom),
          Offset(right, bottom),
        )
      6 ->
        listOf(
          Offset(left, top),
          Offset(right, top),
          Offset(left, middle),
          Offset(right, middle),
          Offset(left, bottom),
          Offset(right, bottom),
        )
      else -> emptyList()
    }

  positions.forEach { pos ->
    // Faint lower-right rim catchlight where light hits the far edge of the dimple.
    drawCircle(
      color = DiePipRimHighlight.copy(alpha = 0.72f),
      radius = radius * 1.03f,
      center = Offset(pos.x + radius * 0.1f, pos.y + radius * 0.12f),
    )

    // Base recessed pip gradient (darker near top-left wall, warmer/lighter near bottom-right).
    drawCircle(
      brush =
        Brush.linearGradient(
          colors =
            listOf(
              if (face == 1) Color(0xFF7B1F16) else DiePipInnerShadow,
              pipBaseColor,
              pipBaseColor.copy(alpha = 0.92f),
            ),
          start = Offset(pos.x - radius, pos.y - radius),
          end = Offset(pos.x + radius, pos.y + radius),
        ),
      radius = radius,
      center = pos,
    )

    // Inner shadow arc inside top-left rim of the pip.
    val pipPath =
      Path().apply {
        addOval(Rect(center = pos, radius = radius))
      }
    clipPath(pipPath) {
      drawCircle(
        color = Color.Black.copy(alpha = 0.35f),
        radius = radius * 1.05f,
        center = Offset(pos.x - radius * 0.18f, pos.y - radius * 0.22f),
        style = Stroke(width = radius * 0.26f),
      )
    }
  }
}
