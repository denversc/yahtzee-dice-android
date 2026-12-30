package com.yahtzeedice.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yahtzeedice.app.ui.dice.DiceTrayShaderController
import com.yahtzeedice.app.ui.dice.DiePose
import com.yahtzeedice.app.ui.dice.Quat
import com.yahtzeedice.app.ui.theme.LocalIsDarkTheme
import kotlin.math.PI

/** Compact primary-colored HELD badge overlapping the bottom edge of a held die slot. */
@Composable
fun HeldBadge(modifier: Modifier = Modifier) {
  // Keep badge label scaled to the die slot width so it never clips at large system font sizes.
  val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
  val badgeFontSize = (8.5f / fontScale).sp
  val badgeLineHeight = (10f / fontScale).sp
  Surface(
    shape = RoundedCornerShape(99.dp),
    color = MaterialTheme.colorScheme.primary,
    modifier = modifier.height(15.dp),
  ) {
    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 6.dp)) {
      Text(
        text = "HELD",
        color = MaterialTheme.colorScheme.onPrimary,
        fontSize = badgeFontSize,
        lineHeight = badgeLineHeight,
        fontWeight = FontWeight.Bold,
        letterSpacing = (0.6f / fontScale).sp,
        maxLines = 1,
        softWrap = false,
      )
    }
  }
}

/**
 * Renders the 5 tilted preview dice on [SetupScreen] using a single shared AGSL ray-marched 3D
 * rounded cube shader (glossy finish, matching the active theme).
 */
@Composable
fun StaticDicePreviewRow(
  faces: List<Int>,
  tiltsDeg: List<Float>,
  modifier: Modifier = Modifier,
) {
  val density = LocalDensity.current
  val isDark = LocalIsDarkTheme.current
  val onSurface = MaterialTheme.colorScheme.onSurface
  val controller = remember { DiceTrayShaderController() }
  val brush = remember(controller) { ShaderBrush(controller.shader) }
  var boxWidth by remember { mutableIntStateOf(0) }
  var boxHeight by remember { mutableIntStateOf(0) }

  // Extra vertical headroom so tilted corners and cast shadows never clip.
  val verticalPad = 14.dp
  val horizontalPad = 6.dp
  val spacing = 12.dp

  Box(
    modifier =
      modifier.fillMaxWidth().onSizeChanged { size: IntSize ->
        boxWidth = size.width
        boxHeight = size.height
      },
  ) {
    // Invisible layout skeleton defining exact row height.
    Row(
      horizontalArrangement = Arrangement.spacedBy(spacing),
      modifier =
        Modifier.fillMaxWidth().padding(horizontal = horizontalPad, vertical = verticalPad),
    ) {
      faces.forEach { _ -> Box(modifier = Modifier.weight(1f).aspectRatio(1f)) }
    }

    Canvas(modifier = Modifier.matchParentSize()) {
      val w = size.width
      val h = size.height
      if (w <= 0f || h <= 0f || boxWidth <= 0 || boxHeight <= 0) return@Canvas

      val hPadPx = with(density) { horizontalPad.toPx() }
      val spacingPx = with(density) { spacing.toPx() }
      val count = faces.size.coerceAtMost(5)
      val dieSizePx = ((w - hPadPx * 2f - spacingPx * (count - 1)) / count).coerceAtLeast(1f)
      val dieHalfPx = dieSizePx * 0.485f
      val centerY = h * 0.5f

      controller.setDieHalfPx(dieHalfPx)
      controller.setCameraZ(9.2f)
      controller.setDarkMode(isDark)
      if (isDark) {
        controller.setShadowColor(0.02f, 0.03f, 0.05f)
      } else {
        controller.setShadowColor(
          r = onSurface.red * 0.55f,
          g = onSurface.green * 0.55f,
          b = (onSurface.blue * 0.65f).coerceAtMost(1f),
        )
      }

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
