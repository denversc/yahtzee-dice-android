package com.yahtzeedice.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yahtzeedice.app.ui.dice.DiceTrayShaderController
import com.yahtzeedice.app.ui.dice.DiePose
import com.yahtzeedice.app.ui.dice.Quat
import com.yahtzeedice.app.ui.theme.DieFinish
import kotlin.math.PI

/** Subtle dashed empty slot rendered on the tray before the first roll of a turn. */
@Composable
fun UnrolledDieSlot(modifier: Modifier = Modifier) {
  val fillColor = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.55f)
  val dashColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
  val glyphColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
  Box(contentAlignment = Alignment.Center, modifier = modifier) {
    Canvas(modifier = Modifier.fillMaxSize()) {
      val inset = 1.5.dp.toPx()
      val corner = CornerRadius(size.minDimension * 0.22f)
      val slotSize = Size(size.width - inset * 2f, size.height - inset * 2f)
      drawRoundRect(
        color = fillColor,
        topLeft = Offset(inset, inset),
        size = slotSize,
        cornerRadius = corner,
      )
      drawRoundRect(
        color = dashColor,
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
      color = glyphColor,
    )
  }
}

/** Compact primary-colored HELD badge placed under a held die slot. */
@Composable
fun HeldBadge(modifier: Modifier = Modifier) {
  Surface(
    shape = RoundedCornerShape(99.dp),
    color = MaterialTheme.colorScheme.primary,
    modifier = modifier.height(16.dp),
  ) {
    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 6.dp)) {
      Text(
        text = "HELD",
        color = MaterialTheme.colorScheme.onPrimary,
        fontSize = 9.sp,
        lineHeight = 11.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.6.sp,
      )
    }
  }
}

/**
 * Renders the 5 tilted preview dice on [SetupScreen] using a single shared AGSL ray-marched 3D
 * rounded cube shader matching the user's selected [dieFinish].
 */
@Composable
fun StaticDicePreviewRow(
  faces: List<Int>,
  tiltsDeg: List<Float>,
  dieFinish: DieFinish,
  modifier: Modifier = Modifier,
) {
  val density = LocalDensity.current
  val controller = remember { DiceTrayShaderController() }
  val brush = remember(controller) { ShaderBrush(controller.shader) }
  var boxSize by remember { mutableIntStateOf(0) }
  var measuredSize by remember { mutableIntStateOf(0) }

  // Extra vertical headroom so tilted corners and cast shadows never clip.
  val verticalPad = 14.dp
  val horizontalPad = 6.dp
  val spacing = 12.dp

  Box(
    modifier =
      modifier.fillMaxWidth().onSizeChanged { size: IntSize ->
        boxSize = size.width
        measuredSize = size.height
      },
  ) {
    // Invisible layout skeleton defining exact row height.
    Row(
      horizontalArrangement = Arrangement.spacedBy(spacing),
      modifier =
        Modifier.fillMaxWidth().padding(horizontal = horizontalPad, vertical = verticalPad),
    ) {
      faces.forEach { _ ->
        Box(modifier = Modifier.weight(1f).aspectRatio(1f))
      }
    }

    Canvas(modifier = Modifier.matchParentSize()) {
      // Read sizes so Compose re-draws cleanly when layout or finish changes.
      val w = size.width
      val h = size.height
      if (w <= 0f || h <= 0f || boxSize <= 0 || measuredSize <= 0) return@Canvas

      val hPadPx = with(density) { horizontalPad.toPx() }
      val spacingPx = with(density) { spacing.toPx() }
      val count = faces.size.coerceAtMost(5)
      val dieSizePx = ((w - hPadPx * 2f - spacingPx * (count - 1)) / count).coerceAtLeast(1f)
      val dieHalfPx = dieSizePx * 0.47f
      val centerY = h * 0.5f

      controller.setDieHalfPx(dieHalfPx)
      controller.setCameraZ(9.2f)
      controller.setFinish(dieFinish)

      for (i in 0..4) {
        if (i < count) {
          val yawRad = tiltsDeg.getOrElse(i) { 0f } * (PI.toFloat() / 180f)
          val slotX = hPadPx + i * (dieSizePx + spacingPx) + dieSizePx * 0.5f
          controller.updateDie(
            index = i,
            slotX = slotX,
            slotY = centerY,
            pose = DiePose(rotation = Quat.targetForFace(faces[i], yawRad)),
            scale = 1f,
          )
        } else {
          controller.setDieHidden(i)
        }
      }

      drawRect(brush = brush)
    }
  }
}
