package com.yahtzeedice.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yahtzeedice.app.ui.theme.DiePipAceRed
import com.yahtzeedice.app.ui.theme.DiePipDark
import com.yahtzeedice.app.ui.theme.DiePipInnerShadow
import com.yahtzeedice.app.ui.theme.DiePipRimHighlight
import com.yahtzeedice.app.ui.theme.FeltTrayOnText
import com.yahtzeedice.app.ui.theme.IvoryDieBorder
import com.yahtzeedice.app.ui.theme.IvoryDieEdge
import com.yahtzeedice.app.ui.theme.IvoryDieEdgeDeep
import com.yahtzeedice.app.ui.theme.IvoryDieFaceLight
import com.yahtzeedice.app.ui.theme.IvoryDieFaceMid
import com.yahtzeedice.app.ui.theme.IvoryDieHighlight
import kotlin.random.Random
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Renders a single ivory 6-sided die with a 2.5D beveled edge, recessed pips, fixed slot layout,
 * held state indicator, and a tumble animation triggered when [rollSequence] advances for unheld
 * dice.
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
) {
  var displayValue by remember { mutableIntStateOf(value) }
  var lastAnimatedSequence by remember { mutableIntStateOf(rollSequence) }
  val rotation = remember { Animatable(0f) }
  val hopOffset = remember { Animatable(0f) }

  LaunchedEffect(rollSequence, value, isRolled, isHeld) {
    if (!isRolled) {
      displayValue = value
      lastAnimatedSequence = rollSequence
      rotation.snapTo(0f)
      hopOffset.snapTo(0f)
      return@LaunchedEffect
    }
    if (rollSequence != lastAnimatedSequence && !isHeld) {
      lastAnimatedSequence = rollSequence
      val tiltDir = if (index % 2 == 0) 1f else -1f
      val tumbleJob = launch {
        rotation.snapTo(0f)
        rotation.animateTo(
          targetValue = 16f * tiltDir,
          animationSpec = tween(durationMillis = 100),
        )
        rotation.animateTo(
          targetValue = -12f * tiltDir,
          animationSpec = tween(durationMillis = 110),
        )
        rotation.animateTo(
          targetValue = 0f,
          animationSpec =
            spring(
              dampingRatio = Spring.DampingRatioMediumBouncy,
              stiffness = Spring.StiffnessMedium,
            ),
        )
      }
      val hopJob = launch {
        hopOffset.snapTo(0f)
        hopOffset.animateTo(targetValue = -18f, animationSpec = tween(durationMillis = 110))
        hopOffset.animateTo(
          targetValue = 0f,
          animationSpec =
            spring(
              dampingRatio = Spring.DampingRatioMediumBouncy,
              stiffness = Spring.StiffnessMediumLow,
            ),
        )
      }
      val shuffleFrames = 4 + (index % 2)
      repeat(shuffleFrames) {
        displayValue = Random.nextInt(1, 7)
        delay(48L)
      }
      displayValue = value
      tumbleJob.join()
      hopJob.join()
    } else {
      displayValue = value
      lastAnimatedSequence = rollSequence
    }
  }

  val scale by
    animateFloatAsState(
      targetValue = if (isHeld) 0.93f else 1f,
      animationSpec = spring(stiffness = Spring.StiffnessMedium),
      label = "die_scale",
    )

  val heldBorderColor = MaterialTheme.colorScheme.primary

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
      modifier =
        Modifier.fillMaxWidth().aspectRatio(1f).graphicsLayer {
          scaleX = scale
          scaleY = scale
          rotationZ = rotation.value
          translationY = hopOffset.value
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
    Spacer(modifier = Modifier.height(4.dp))
    Box(modifier = Modifier.height(16.dp), contentAlignment = Alignment.Center) {
      if (isHeld) {
        Surface(
          shape = RoundedCornerShape(99.dp),
          color = MaterialTheme.colorScheme.primary,
        ) {
          Text(
            text = "HELD",
            color = MaterialTheme.colorScheme.onPrimary,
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
          center = Offset(outerTopLeft.x + faceSize.width * 0.24f, outerTopLeft.y + faceSize.height * 0.2f),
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
    val pipPath = Path().apply {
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
